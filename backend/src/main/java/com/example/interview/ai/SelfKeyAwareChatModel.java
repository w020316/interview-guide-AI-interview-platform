package com.example.interview.ai;

import com.example.interview.common.BusinessException;
import com.example.interview.service.UserAiKeyService;
import com.example.interview.util.HashUtil;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import reactor.core.publisher.Flux;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 按用户路由的 ChatModel（第四批 · 竞品清单 #15 用户自持 AI Key）。
 *
 * <p>当前用户配置了自持 Key 时，AI 调用走其自有的 OpenAI 兼容端点（消耗其自身额度）；
 * 否则回落到平台的降级链。**自持 Key 的调用失败不回落平台模型**——那会静默消耗平台额度、
 * 掩盖 Key 配置问题；改为抛出带明确文案的业务异常（全局映射 503，提示用户检查/清除配置）。
 *
 * <p><b>安全性</b>：本类是唯一解密用户 Key 的 AI 调用点。路由判定的**非配置类异常**
 * （无认证上下文、反射/类加载失败等）一律回落平台模型 —— 本包装层绝不能成为 AI 功能的故障点。
 * 但**配置本身损坏**（如密文解密失败，v1.66.1 · R10-F03）必须抛业务异常让用户知道：
 * 若把它当成「未配置」静默回落，用户会以为在用自己的 Key、实际每轮都在消耗平台额度。
 * 定时任务等无认证上下文的调用一律走平台链。功能默认关闭（不配置自持 Key 时行为与 1.51.x 完全一致）。
 *
 * <p>集成点：AiConfig 把平台 FallbackChatModel 包在本类里作为 @Primary ChatModel，
 * 下游的 ChatClient（Agent/求职信/故事库/定制简历）与 JobClassifyService 自动生效。
 * call(Prompt) 与 stream(Prompt) 都按同一规则路由（P1-05：流式链路此前被漏掉，
 * 导致「实时面试提问」「AI 助手」两条主链路完全不读用户 Key）。
 *
 * <p><b>线程上下文前提</b>：路由依赖 {@code SecurityContextHolder}。SSE 场景在
 * 虚拟线程 / Reactor 线程里执行，必须由调用方显式传播上下文
 * （见 AgentController / InterviewController 的 {@code DelegatingSecurityContextExecutorService}，
 * 以及 AgentService.runStream 的上下文恢复），否则这里只会看到匿名上下文。
 */
public class SelfKeyAwareChatModel implements ChatModel {

    private final ChatModel platformModel;
    private final UserAiKeyService userAiKeyService;
    /**
     * 每用户一个 OpenAI 兼容客户端，键为 {@code userId}、值为「配置指纹 + 客户端」。
     * 用户改 Key/端点/模型时指纹变化即重建实例，旧实例随之被淘汰。
     *
     * <p><b>安全与内存</b>：旧实现以 {@code userId|baseUrl|model|apiKey} 为键（含<b>明文 Key</b>）
     * 且永不淘汰——改配置即新增条目，明文 Key 常驻堆内存。现改为
     * ①键内<b>绝不含明文 Key</b>（指纹只取 {@link HashUtil#sha256Short} 摘要）；
     * ②有界 LRU（上限 {@value #MAX_CACHED_USERS}），防止无界膨胀。
     */
    private final Map<String, CachedModel> userModels =
            Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedModel> eldest) {
                    return size() > MAX_CACHED_USERS;
                }
            });

    /** 客户端缓存上限（LRU 淘汰）。量级应远大于同时在线的「自持 Key」用户数，仅作安全兜底。 */
    private static final int MAX_CACHED_USERS = 512;

    /** 缓存条目：配置指纹（不含明文 Key）+ 构建好的客户端。 */
    private record CachedModel(String fingerprint, ChatModel model) {}

    public SelfKeyAwareChatModel(ChatModel platformModel, UserAiKeyService userAiKeyService) {
        this.platformModel = platformModel;
        this.userAiKeyService = userAiKeyService;
    }

    /**
     * AI 用量记录器（v1.101.0，管理端用量看板）。
     *
     * <p>{@code @Autowired(required=false)} 字段注入：本类由 AiConfig 手工 {@code new} 后经
     * {@code @Bean} 注册，注解处理依然生效；纯单测直接 {@code new} 时为 null，所有记录点须判空。
     * 记录是<b>旁路</b>——记录器自身吞掉一切异常，本类也不因记录失败改变任何调用语义。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.interview.service.AiUsageRecorder usageRecorder;

    @Override
    public ChatResponse call(Prompt prompt) {
        long start = System.currentTimeMillis();
        String userId = currentUserIdOrNull();
        ChatModel user = userChatModelOrNull();
        try {
            ChatResponse resp;
            if (user == null) {
                resp = platformModel.call(prompt);
            } else {
                // 与平台链同一口径：ChatClient 传下来的是 DefaultChatOptions，
                // 直接交给 OpenAiChatModel 会 ClassCastException（见 FallbackChatModel#promptFor）
                resp = user.call(FallbackChatModel.promptFor(user, prompt));
            }
            recordUsage(userId, true, start, resp);
            return resp;
        } catch (Exception e) {
            com.example.interview.service.AiUsageRecorder r = usageRecorder;
            if (r != null) {
                r.recordFailure(userId, start);
            }
            if (user == null) {
                throw e;
            }
            // 自持 Key 失败**不回落平台链**（会静默消耗平台额度、掩盖配置问题），
            // 转为可读的业务异常（503）：用户能明确知道是自己的 Key 出了问题
            throw userKeyFailure(e);
        }
    }

    /** 从响应元数据提取 usage token（上游未返回时对应位置为 null，绝不估算） */
    private void recordUsage(String userId, boolean success, long start, ChatResponse resp) {
        com.example.interview.service.AiUsageRecorder r = usageRecorder;
        if (r == null) {
            return;
        }
        Long prompt = null;
        Long completion = null;
        try {
            if (resp != null && resp.getMetadata() != null
                    && resp.getMetadata().getUsage() != null) {
                var usage = resp.getMetadata().getUsage();
                // 该版本 Usage 返回 Integer（可为 null），统一转 Long 存储
                prompt = usage.getPromptTokens() == null ? null : usage.getPromptTokens().longValue();
                completion = usage.getCompletionTokens() == null ? null : usage.getCompletionTokens().longValue();
            }
        } catch (Exception ignore) {
            // usage 元数据形态异常：留 null，不影响记录主流程
        }
        r.record(userId, success, start, prompt, completion);
    }

    /** 取当前认证用户 ID；无认证上下文 / 匿名 / 异常 → null（与路由判定同一口径） */
    private static String currentUserIdOrNull() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !auth.isAuthenticated()) {
                return null;
            }
            String userId = String.valueOf(auth.getPrincipal());
            if (userId == null || userId.isBlank() || "anonymousUser".equals(userId)) {
                return null;
            }
            return userId;
        } catch (Exception e) {
            return null;
        }
    }

    /** 解析当前用户的自持配置并返回其 ChatModel；未配置/无认证上下文/路由异常 → null（走平台链） */
    private ChatModel userChatModelOrNull() {
        try {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !auth.isAuthenticated()) {
                return null;
            }
            String userId = String.valueOf(auth.getPrincipal());
            if (userId == null || userId.isBlank() || "anonymousUser".equals(userId)) {
                return null;
            }
            return userAiKeyService.settingOf(userId)
                    .map(s -> modelFor(userId, s))
                    .orElse(null);
        } catch (BusinessException e) {
            // R10-F03：**配置本身损坏**（如解密失败）必须让用户知道，不能当成「未配置」静默回落平台链
            // ——否则用户以为在用自己的 Key，实际每轮都在消耗平台额度。
            throw e;
        } catch (Exception e) {
            // 路由判定本身的异常（无认证上下文/反射类失败等）绝不外抛：回落平台链
            return null;
        }
    }

    /**
     * 取（或重建）该用户自持配置对应的 ChatModel。
     *
     * <p>用 {@code synchronized(userModels)} 手工同步而非 {@code computeIfAbsent}：
     * access-order 的 {@link LinkedHashMap} 在 {@code computeIfAbsent} 内部会因访问而重排节点
     * （结构性修改），触发 {@link java.util.ConcurrentModificationException}。手工同步后
     * 「读旧值 → 比对指纹 → 写新值」在同一把锁内完成，安全。
     */
    private ChatModel modelFor(String userId, UserAiKeyService.Setting s) {
        String fingerprint = HashUtil.sha256Short(
                s.baseUrl() + "|" + s.model() + "|" + s.apiKey());
        synchronized (userModels) {
            CachedModel cached = userModels.get(userId);
            if (cached != null && cached.fingerprint().equals(fingerprint)) {
                return cached.model();
            }
            ChatModel built = buildUserModel(s);
            userModels.put(userId, new CachedModel(fingerprint, built));
            return built;
        }
    }

    /**
     * 用用户的自持配置构建 OpenAI 兼容客户端（与 AiConfig 的构造保持一致）。
     *
     * <p><b>必须注入带超时的 restClientBuilder</b>（v1.66.1 · R10-F01）：不注入时 Spring AI 退回
     * 的默认 RestClient **不设任何连接/读超时**，而这里的 {@code baseUrl} 是用户运行期填写的
     * 任意公网地址。一旦指向「能建连但永不响应」的地址，调用会无限期挂起并**长期占用
     * {@link AiConcurrencyGuard} 的全局许可（仅 5 个）** → 单个用户即可打满全站 AI 功能。
     * 与 B-02（OCR 无超时占用许可）同类，故统一走 {@link AiRestClients}。
     */
    private static ChatModel buildUserModel(UserAiKeyService.Setting s) {
        // Spring AI 2.0：改用官方 SDK 客户端；超时与「节点层最多重试 1 次」由 AiRestClients 统一设置，
        // 避免用户填错地址/Key 时被 SDK 默认重试放大成分钟级挂起（原 v1.91.5 缺陷的等价保护）。
        return org.springframework.ai.openai.OpenAiChatModel.builder()
                .openAiClient(com.example.interview.util.AiRestClients.openAiClient(
                        com.example.interview.util.AiRestClients.versionedBaseUrl(s.baseUrl()), s.apiKey()))
                // P0（2026-12-12）：stream() 必须配对注入 async client，否则 Spring AI 从 options
                // 自建默认 async client 回落 api.openai.com，自持 Key 用户的流式请求全部打到 OpenAI 官方
                .openAiClientAsync(com.example.interview.util.AiRestClients.openAiClientAsync(
                        com.example.interview.util.AiRestClients.versionedBaseUrl(s.baseUrl()), s.apiKey()))
                .options(org.springframework.ai.openai.OpenAiChatOptions.builder()
                        .model(s.model())
                        // 2.0 的 Builder 在 build() 时会校验 options 中的凭据，缺省直接抛异常
                        .apiKey(() -> s.apiKey())
                        .temperature(0.7)
                        .build())
                .build();
    }

    /**
     * 流式调用（P1-05，2026-10-30 质量循环）。
     *
     * <p><b>此前这里是空的</b>：直接 {@code return platformModel.stream(prompt)}，
     * 注释写「后端没有流式 AI 调用（已核实）」。但「实时面试提问」
     * （{@code /api/interview/ask/stream}）与「AI 助手」（{@code /api/agent/chat/stream}）
     * 走的恰恰是 {@code ChatClient...stream()} —— 也就是说两条主链路上，用户配置的自持 Key
     * 从来不生效，每一轮都在消耗平台额度，而用户完全无从感知。
     *
     * <p>现在与 {@link #call(Prompt)} 对称：解析到用户模型就走用户模型；
     * 用户侧流失败同样**不回落平台链**（否则会静默消耗平台额度、掩盖 Key 配置问题）。
     */
    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        long start = System.currentTimeMillis();
        String userId = currentUserIdOrNull();
        ChatModel user = userChatModelOrNull();
        Flux<ChatResponse> flux;
        if (user == null) {
            flux = platformModel.stream(prompt);
        } else {
            flux = user.stream(FallbackChatModel.promptFor(user, prompt))
                    .onErrorMap(e -> userKeyFailure(e));
        }
        return instrumentStream(userId, start, flux);
    }

    /**
     * 流式用量观测（v1.101.0）：OpenAI 兼容端点的 usage 在最后一个分块上，逐块捕获、
     * 完成时落一条记录。取消/异常记失败。纯透传语义——不缓冲、不改序、不改错误类型。
     */
    private Flux<ChatResponse> instrumentStream(String userId, long start, Flux<ChatResponse> flux) {
        com.example.interview.service.AiUsageRecorder r = usageRecorder;
        if (r == null) {
            return flux;
        }
        java.util.concurrent.atomic.AtomicReference<Object> lastUsage =
                new java.util.concurrent.atomic.AtomicReference<>(null);
        return flux
                .doOnNext(resp -> {
                    try {
                        if (resp.getMetadata() != null && resp.getMetadata().getUsage() != null
                                && resp.getMetadata().getUsage().getTotalTokens() > 0) {
                            lastUsage.set(resp.getMetadata().getUsage());
                        }
                    } catch (Exception ignore) {
                        // usage 元数据形态异常：跳过该块，继续透传
                    }
                })
                .doOnComplete(() -> {
                    Object u = lastUsage.get();
                    Long prompt = null;
                    Long completion = null;
                    if (u instanceof org.springframework.ai.chat.metadata.Usage usage) {
                        prompt = usage.getPromptTokens() == null ? null : usage.getPromptTokens().longValue();
                        completion = usage.getCompletionTokens() == null ? null : usage.getCompletionTokens().longValue();
                    }
                    r.record(userId, true, start, prompt, completion);
                })
                .doOnError(e -> r.recordFailure(userId, start))
                .doOnCancel(() -> r.recordFailure(userId, start));
    }

    /** 把自持 Key 的失败包装成带明确文案的业务异常（流式与非流式共用同一口径） */
    private static BusinessException userKeyFailure(Throwable e) {
        if (e instanceof BusinessException be) {
            return be;
        }
        String msg = String.valueOf(e.getMessage() == null ? e : e.getMessage());
        return new BusinessException(
                "自持 AI Key 调用失败，请检查 Key/端点/模型配置，或在「个人中心 → AI 设置」清除后重试："
                        + msg.substring(0, Math.min(160, msg.length())), e);
    }

    @Override
    public org.springframework.ai.chat.prompt.ChatOptions getDefaultOptions() {
        return platformModel.getDefaultOptions();
    }

    /** 透传内部模型的描述（既有测试断言 toString 含降级链节点名，包装层不能破坏该口径） */
    @Override
    public String toString() {
        return "SelfKeyAwareChatModel{" + platformModel + "}";
    }
}
