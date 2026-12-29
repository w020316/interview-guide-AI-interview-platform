package com.example.interview.controller;

import com.example.interview.common.RateLimitExceededException;
import com.example.interview.common.Result;
import com.example.interview.service.InterviewService;
import com.example.interview.util.HashUtil;
import com.example.interview.util.ImageTypeValidator;
import com.example.interview.util.PromptSanitizer;
import com.example.interview.util.RequestFieldUtil;
import com.example.interview.util.SseConcurrencyGuard;
import com.example.interview.util.SsrUrlValidator;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import reactor.core.Disposable;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * AI 模拟面试接口
 */
@RestController
@RequestMapping("/api/interview")
public class InterviewController {

    private static final Logger log = LoggerFactory.getLogger(InterviewController.class);

    @Autowired
    private InterviewService interviewService;

    @Autowired
    private ChatClient chatClient;

    @Autowired
    private com.example.interview.service.SupabaseStorageService supabaseStorageService;

    /** 关键 AI 生成接口按用户限流：防自动化刷额度；30 次/分钟/用户，基本不影响人工使用（v1.31.4 B-10） */
    private final com.example.interview.util.PerUserRateLimiter aiLimiter =
            new com.example.interview.util.PerUserRateLimiter(30, 60 * 1000L);

    /**
     * v1.11 起：注入 MeterRegistry，将 SSE 限流指标暴露到 actuator metrics
     * - sse.max.concurrent：限流上限（容量）
     * - sse.active.count：当前活跃流式连接数（已用许可 = max - available）
     */
    @Autowired(required = false)
    private MeterRegistry meterRegistry;

    /**
     * SSE 推送使用虚拟线程池，避免阻塞 Tomcat 工作线程。
     *
     * <p><b>P1-05（2026-10-30 质量循环）</b>：裸虚拟线程不继承 {@code SecurityContext}，
     * 任务内 {@code chatClient.stream()} 走 {@code SelfKeyAwareChatModel} 时取不到当前用户，
     * 自持 Key 永不生效。用 Spring Security 的委托装饰器在提交时捕获上下文。
     */
    private final ExecutorService sseExecutor =
            new org.springframework.security.concurrent.DelegatingSecurityContextExecutorService(
                    Executors.newVirtualThreadPerTaskExecutor());

    /** 心跳调度器：定期发送注释行，避免反向代理/浏览器超时断开 */
    private final ScheduledExecutorService heartbeat = new ScheduledThreadPoolExecutor(1);

    /**
     * SSE 并发限流：双层保护——全局上限（app.sse.max-concurrent，默认 20）防止虚拟线程池
     * 无界扩张导致 OOM；每用户上限（app.sse.max-per-user，默认 1）防止单个用户占满全部
     * 全局槽位拒绝其他用户服务（P1-01）。超出则返回错误事件，前端提示用户稍后重试
     */
    @Value("${app.sse.max-concurrent:20}")
    private int sseMaxConcurrent;

    @Value("${app.sse.max-per-user:1}")
    private int sseMaxPerUser;

    private SseConcurrencyGuard sseGuard;

    @PostConstruct
    private void initSemaphore() {
        this.sseGuard = new SseConcurrencyGuard(sseMaxConcurrent, sseMaxPerUser);
        log.info("SSE 并发限流初始化: max-concurrent={}, max-per-user={}", sseMaxConcurrent, sseMaxPerUser);
        // v1.11：注册 actuator gauge，便于监控 SSE 并发水位
        // 测试环境（无 actuator）meterRegistry 为 null，@Autowired(required=false) 兜底
        if (meterRegistry != null) {
            meterRegistry.gauge("sse.max.concurrent", sseGuard, SseConcurrencyGuard::globalMax);
            meterRegistry.gauge("sse.active.count", sseGuard, SseConcurrencyGuard::activeCount);
        }
    }

    /**
     * 生成面试题（支持跨场自适应出题）
     * POST /api/interview/questions
     * Body: {"resumeText": "...", "jobDescription": "...", "count": 5,
     *        "difficulty": "EASY|MEDIUM|HARD"(可选), "focusCategories": "技术基础,项目深挖"(可选)}
     */
    @PostMapping("/questions")
    public Result<String> generateQuestions(@RequestBody Map<String, Object> request) {
        // 第六轮 P1-03：此前 (String) request.get(...) 对数字/布尔/数组/对象强转抛
        // ClassCastException → 500。类型错误应返回 400（与 MethodArgumentTypeMismatch 对齐）。
        RequestFieldUtil.TextField rt = RequestFieldUtil.text(request, "resumeText");
        RequestFieldUtil.TextField jd = RequestFieldUtil.text(request, "jobDescription");
        if (rt.hasTypeError()) {
            return Result.error(400, RequestFieldUtil.typeError("resumeText"));
        }
        if (jd.hasTypeError()) {
            return Result.error(400, RequestFieldUtil.typeError("jobDescription"));
        }
        String resumeText = rt.value();
        String jobDescription = jd.value();
        // 安全类型转换：避免 ClassCastException
        int count = 5;
        Object countObj = request.get("count");
        if (countObj instanceof Number n) {
            count = n.intValue();
        }
        // 范围校验
        if (count < 1) count = 1;
        if (count > 20) count = 20;

        if (resumeText == null || jobDescription == null) {
            return Result.error(400, "简历和岗位描述不能为空");
        }
        String jobTopicErr = com.example.interview.util.JobTargetValidator.validateTopicError(jobDescription);
        if (jobTopicErr != null) {
            return Result.error(400, jobTopicErr);
        }

        // v1.31.4（B-10）：AI 出题接口按用户限流，防自动化刷额度
        if (!aiLimiter.allow(currentUserId())) {
            throw new RateLimitExceededException("操作过于频繁，请稍后再试");
        }

        // 跨场自适应：难度偏置 + 弱项聚焦（可选，空则走默认）
        String difficulty = request.get("difficulty") == null ? "" : request.get("difficulty").toString();
        String focusCategories = request.get("focusCategories") == null ? "" : request.get("focusCategories").toString();
        String language = request.get("language") == null ? "zh-CN" : request.get("language").toString();

        String userId = currentUserId();
        // P1-3：显式「重新生成」必须跳过 InterviewService 的内容缓存，否则同步链路照样返回旧题
        String result = interviewService.generateQuestions(
                userId, resumeText, jobDescription, count, difficulty, focusCategories,
                RequestFieldUtil.isTrue(request, "regenerate"), language);
        return Result.success(result);
    }

    /** 从 SecurityContext 获取当前登录用户 ID（JWT subject） */
    private String currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getPrincipal() == null) {
            throw new IllegalStateException("未认证用户");
        }
        return auth.getPrincipal().toString();
    }

    /**
     * 取消仍在调度的心跳任务，并标记「客户端已离开」。
     *
     * <p>⚠️ v1.66.1（R10-02）：此前只取消 holder 里的 future。但 {@code heartbeatHolder[0]}
     * 是在**异步任务体内**才被赋值的，而三个回调在 {@code submit} 之前就已注册 —— 若客户端在
     * executor 任务真正开跑前断开（线程池排队时完全可能），此处拿到的是 {@code null}，
     * 取消变成空操作；随后任务仍会 {@code scheduleAtFixedRate} 出一个**无人取消的 15s 周期任务**，
     * 永久驻留调度池（任务体内只是 {@code return} 空转，**不会自我取消**）。
     * 这正是 B-03 想根治的同一类泄漏。
     *
     * <p>现在改为「双保险」：① 置 {@code clientGone} 标志，任务体在调度前与每次触发时都自检；
     * ② 能取消就顺手取消。
     */
    private static void cancelHeartbeat(java.util.concurrent.ScheduledFuture<?>[] holder,
                                        java.util.concurrent.atomic.AtomicBoolean clientGone) {
        clientGone.set(true);
        if (holder[0] != null) {
            holder[0].cancel(false);
        }
    }

    /**
     * Prompt 注入防御：委托 {@link PromptSanitizer#sanitize(String)}
     * v1.9 起统一使用工具类，消除 9 处重复 private 方法
     */
    private String sanitizePromptInput(String input) {
        return PromptSanitizer.sanitize(input);
    }

    /**
     * 评估用户回答（v1.30.0 起支持可选 imageUrl 多模态）
     * POST /api/interview/evaluate
     * Body: {"question": "...", "userAnswer": "...", "referenceAnswer": "...", "imageUrl": "..."（可选）}
     */
    @PostMapping("/evaluate")
    public Result<String> evaluateAnswer(@RequestBody Map<String, String> request) {
        String question = request.get("question");
        String userAnswer = request.get("userAnswer");
        String referenceAnswer = request.getOrDefault("referenceAnswer", "");
        String imageUrl = request.get("imageUrl"); // 可选：用户作答附图（代码截图/草图/证书）

        if (question == null || userAnswer == null) {
            return Result.error(400, "问题和回答不能为空");
        }

        // v1.31.4 安全加固（B-07）：imageUrl 将由 AI 后端服务端抓取，强制 SSRF 校验，防止访问内网/元数据
        if (imageUrl != null && !imageUrl.isBlank()) {
            SsrUrlValidator.Result valid = SsrUrlValidator.validate(imageUrl);
            if (!valid.ok) {
                return Result.error(400, "图片地址无效：" + valid.message);
            }
            // P1-08：进一步限制为本系统 Supabase 存储域（upload-image 返回的 URL 形态）。
            // SsrUrlValidator 是一次性校验，存在 DNS 重绑定 TOCTOU 与重定向残余面；
            // 限本系统存储域后，抓取目标无法被指向攻击者控制的域名/内网地址。
            if (!supabaseStorageService.isOwnPublicUrl(imageUrl)) {
                return Result.error(400, "图片地址无效：仅支持系统存储域的图片");
            }
        }

        // v1.31.4（B-10）：AI 评分接口按用户限流，防自动化刷额度
        if (!aiLimiter.allow(currentUserId())) {
            throw new RateLimitExceededException("操作过于频繁，请稍后再试");
        }

        // P2-06：bucket 转私有后公开 URL 将 404——服务端换签 10 分钟短时效签名 URL 供 AI 下载。
        // 签发失败自动回退原公开 URL（bucket 公读期间无缝过渡），URL 形态变化不影响 SSRF 校验
        //（校验在换签前完成，换签仅在本系统存储域内进行）。
        if (imageUrl != null && !imageUrl.isBlank()) {
            imageUrl = supabaseStorageService.createSignedUrl(imageUrl, 600);
        }

        String result = interviewService.evaluateAnswerWithImage(question, userAnswer, referenceAnswer, imageUrl);
        return Result.success(result);
    }

    /**
     * 上传作答附图（v1.30.0 多模态：代码截图/白板草图/证书）
     * POST /api/interview/upload-image
     * Form-data: file=<图片>
     * 返回：{"url": "https://.../public/.../xxx.png"}
     */
    @PostMapping("/upload-image")
    public Result<java.util.Map<String, String>> uploadImage(
            @RequestParam("file") org.springframework.web.multipart.MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return Result.error(400, "请上传图片");
        }
        if (file.getSize() > 5 * 1024 * 1024) {
            return Result.error(400, "图片大小不能超过 5MB");
        }
        String contentType = file.getContentType();
        // P1/B-12（升格，2026-09-20）：改为白名单校验，image/svg+xml 一律拒绝——
        // SVG 是文本型 XML 可内嵌脚本，落到 bucket 即成存储型 XSS
        if (!ImageTypeValidator.isAllowed(contentType)) {
            return Result.error(400, "仅支持图片文件（jpg/png/webp/gif）");
        }
        // magic bytes 校验：内容必须与声明的类型一致，防伪装文件（改 Content-Type 即可绕过初筛）
        byte[] header;
        try (var in = file.getInputStream()) {
            header = in.readNBytes(ImageTypeValidator.HEADER_LENGTH);
        } catch (IOException e) {
            log.warn("作答附图读取文件头失败：{}", e.getMessage());
            return Result.error(400, "图片读取失败，请重试");
        }
        String suffix = ImageTypeValidator.resolveExtension(contentType, header);
        if (suffix == null) {
            return Result.error(400, "文件内容与图片格式不符，已拒绝");
        }
        try {
            // v1.31.4 安全修复（B-08）：命名空间一律取自 JWT 当前用户，禁止客户端指定 userId，
            // 杜绝向任意他人命名空间写图的越权/污染
            String uid = HashUtil.sha256Short(currentUserId());
            String fileName = "interview/" + uid + "/" + System.currentTimeMillis() + suffix;
            String publicUrl = supabaseStorageService.upload(file, fileName);
            // P2-06：bucket 转私有后公开 URL 无法直接预览——附赠 1 小时签名 URL 供前端预览；
            // 提交评估时仍传 url（公开 URL 形态），服务端评估前换签短时效签名 URL
            String previewSignedUrl = supabaseStorageService.createSignedUrl(publicUrl, 3600);
            java.util.Map<String, String> result = new java.util.LinkedHashMap<>();
            result.put("url", publicUrl);
            result.put("signedUrl", previewSignedUrl);
            return Result.success(result);
        } catch (Exception e) {
            log.error("作答附图上传失败", e);
            // 区分三类失败，给出**可执行**的指引（2026-09-26 第三轮 P3-07）：
            //   未配置      → 部署问题，让用户找管理员
            //   配置有误    → 例如地址末尾多一个换行导致 DNS 必失败；**重试永远不会成功**，
            //                此前却统一回「请稍后重试」，用户会反复重试
            //   上游错误    → 才引导重试
            // 上游的具体原因（状态码 / 响应体）仍写入 lastError 并暴露在 /api/health/detail
            // 的 storage 区块，修复者不必靠猜。
            if (!supabaseStorageService.isConfigured()) {
                return Result.error(503, "图片存储服务未配置，请联系管理员");
            }
            if (supabaseStorageService.getLastFailureKind()
                    == com.example.interview.service.SupabaseStorageService.FailureKind.CONFIG_INVALID) {
                return Result.error(503, "图片存储服务配置有误，请联系管理员（重试无效）");
            }
            return Result.error(502, "图片上传失败，请稍后重试");
        }
    }

    /**
     * 针对性追问（v1.28.0 追问链加深）
     * POST /api/interview/followup
     * Body: {"question": "...", "userAnswer": "...", "resumeText": "..."}
     * 基于回答+简历生成一道深挖细节/盲区的追问。
     */
    @PostMapping("/followup")
    public Result<String> followUp(@RequestBody Map<String, String> request) {
        String question = request.getOrDefault("question", "");
        String userAnswer = request.getOrDefault("userAnswer", "");
        String resumeText = request.getOrDefault("resumeText", "");
        if (question.isBlank()) {
            return Result.error(400, "question 不能为空");
        }
        // v1.31.4（B-10）：AI 追问接口按用户限流，防自动化刷额度
        if (!aiLimiter.allow(currentUserId())) {
            throw new RateLimitExceededException("操作过于频繁，请稍后再试");
        }
        return Result.success(interviewService.generateFollowUp(question, userAnswer, resumeText));
    }

    /**
     * SSE 流式回答面试问题（优化版）
     * POST /api/interview/ask/stream
     * Body: {"question": "...", "context": "..."}
     *
     * 优化点：
     * 1. 精简 prompt，减少输入 token 数，加快首 token 响应
     * 2. 心跳保活：每 15s 发送注释行，避免 Vercel/Nginx 60s 超时断开
     * 3. 立即发送开始事件，让前端有即时反馈
     * 4. 限制最大 token 数，避免过长回答拖慢整体速度
     */
    @PostMapping(value = "/ask/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamAnswer(@RequestBody Map<String, String> request) {
        String question = request.get("question");
        String context = request.getOrDefault("context", "");

        if (question == null || question.isBlank()) {
            SseEmitter err = new SseEmitter(0L);
            try {
                err.send(SseEmitter.event().name("error").data("question 不能为空"));
            } catch (IOException ignored) {
            }
            err.complete();
            return err;
        }

        // 超时 120 秒
        SseEmitter emitter = new SseEmitter(120_000L);
        AtomicBoolean heartbeatRunning = new AtomicBoolean(false);
        // 保存 Disposable 以便客户端断开时取消订阅，防止资源泄漏
        final Disposable[] disposableHolder = new Disposable[1];
        // 心跳 future 句柄：客户端断开/超时/错误时需取消，否则 15s 周期任务在调度池中空跑
        final java.util.concurrent.ScheduledFuture<?>[] heartbeatHolder = new java.util.concurrent.ScheduledFuture<?>[1];
        // R10-02：「客户端已离开」标志。回调在 submit 之前注册，而 holder 在任务体内才赋值——
        // 中间窗口内 cancel 是空操作。故用独立标志让异步任务在调度前先自检。
        final java.util.concurrent.atomic.AtomicBoolean clientGone = new java.util.concurrent.atomic.AtomicBoolean(false);

        // 双层并发令牌：全局上限 + 每用户上限，超出则返回错误事件
        String userId = currentUserId();
        SseConcurrencyGuard.Result acquire = sseGuard.tryAcquire(userId);
        if (acquire != SseConcurrencyGuard.Result.ACQUIRED) {
            // 注意：此处未注册 onCompletion，emitter.complete() 不会触发 release；
            // guard.tryAcquire 失败时不占用任何资源，无需回滚
            String tip = acquire == SseConcurrencyGuard.Result.USER_LIMIT
                    ? "您已有一个回答正在进行，请稍候"
                    : "当前在线用户较多，请稍后重试";
            try {
                emitter.send(SseEmitter.event().name("error").data(tip));
            } catch (IOException ignored) {
            }
            emitter.complete();
            return emitter;
        }

        // 客户端断开或超时时取消 AI 订阅并释放令牌（仅在成功获取令牌后注册）
        // v1.23.1 修复：仅在 onCompletion 释放。此前 onError/onTimeout 也释放，
        // 而容器超时/错误路径会先 onError 再 onCompletion，导致信号量重复释放、
        // 可用许可只增不减，SSE 并发上限逐渐失效
        emitter.onCompletion(() -> {
            heartbeatRunning.set(false);
            cancelHeartbeat(heartbeatHolder, clientGone);
            sseGuard.release(userId);
            if (disposableHolder[0] != null && !disposableHolder[0].isDisposed()) {
                disposableHolder[0].dispose();
            }
        });
        emitter.onTimeout(() -> {
            heartbeatRunning.set(false);
            cancelHeartbeat(heartbeatHolder, clientGone);
            if (disposableHolder[0] != null && !disposableHolder[0].isDisposed()) {
                disposableHolder[0].dispose();
            }
            emitter.complete();
        });
        emitter.onError(e -> {
            heartbeatRunning.set(false);
            cancelHeartbeat(heartbeatHolder, clientGone);
            if (disposableHolder[0] != null && !disposableHolder[0].isDisposed()) {
                disposableHolder[0].dispose();
            }
        });

        sseExecutor.submit(() -> {
            try {
                // R10-02：客户端可能在任务真正开跑前就断开了（回调已置 clientGone）——
                // 此时绝不能再置 heartbeatRunning=true 或起心跳，否则会留下无人取消的周期任务
                if (clientGone.get()) {
                    return;
                }
                // 立即发送开始事件，给前端即时反馈
                emitter.send(SseEmitter.event().name("start").data(""));
                heartbeatRunning.set(true);

                // 启动心跳：每 15s 发送注释行，防止代理超时
                var heartbeatFuture = heartbeat.scheduleAtFixedRate(() -> {
                    // R10-02：自检——一旦已停止（客户端离开 / 发送失败），**自行取消**，不再空转。
                    // 此前只 `return`，任务会永远留在调度池里每 15s 触发一次。
                    if (!heartbeatRunning.get()) {
                        var self = heartbeatHolder[0];
                        if (self != null) {
                            self.cancel(false);
                        }
                        return;
                    }
                    try {
                        emitter.send(SseEmitter.event().comment("ping"));
                    } catch (IOException e) {
                        heartbeatRunning.set(false);
                    }
                }, 15, 15, TimeUnit.SECONDS);
                heartbeatHolder[0] = heartbeatFuture;

                // 构建 prompt：精简，聚焦问题本身，加快响应；用户输入经 sanitize 防注入
                String safeQuestion = sanitizePromptInput(question);
                String safeContext = context == null ? "" : sanitizePromptInput(context);
                String prompt;
                if (safeContext.isBlank()) {
                    prompt = "请简洁回答以下面试题，控制在 300 字以内，突出要点：\n\n" + safeQuestion;
                } else {
                    prompt = "请简洁回答以下面试题，控制在 300 字以内，突出要点：\n\n"
                            + "【背景】" + safeContext + "\n\n【问题】" + safeQuestion;
                }

                // 使用 Spring AI stream() 逐 token 推送，保存 Disposable 以便取消
                disposableHolder[0] = chatClient.prompt()
                        .user(prompt)
                        .stream()
                        .content()
                        .doOnError(e -> {
                            log.warn("SSE 流式生成失败：{}", e.getMessage());
                            heartbeatRunning.set(false);
                            heartbeatFuture.cancel(false);
                            // v1.16：发送 error 事件后 complete()，避免 completeWithError 导致
                            // asyncDispatch 返回 500，前端 EventSource 无法读取错误内容
                            try {
                                emitter.send(SseEmitter.event().name("error").data("AI 服务异常，请重试"));
                            } catch (IOException ignored) {
                            }
                            emitter.complete();
                        })
                        .doOnComplete(() -> {
                            heartbeatRunning.set(false);
                            heartbeatFuture.cancel(false);
                            try {
                                emitter.send(SseEmitter.event().name("done").data("[DONE]"));
                            } catch (IOException ignored) {
                            }
                            emitter.complete();
                        })
                        .subscribe(token -> {
                            try {
                                emitter.send(SseEmitter.event().name("token").data(token));
                            } catch (IOException e) {
                                heartbeatRunning.set(false);
                                heartbeatFuture.cancel(false);
                                emitter.completeWithError(e);
                            }
                        }, error -> {
                            // doOnError 已发送 error 事件并 complete()，
                            // 此处仅消费错误避免 Reactor 抛 ErrorCallbackNotImplemented
                            log.debug("SSE 流式订阅错误已由 doOnError 处理：{}", error.getMessage());
                        });
            } catch (Exception e) {
                log.error("SSE 流式回答异常 question='{}'", question, e);
                heartbeatRunning.set(false);
                try {
                    emitter.send(SseEmitter.event().name("error").data("AI 服务异常，请重试"));
                } catch (IOException ignored) {
                }
                emitter.completeWithError(e);
            }
        });

        return emitter;
    }
}
