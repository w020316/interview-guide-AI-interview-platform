package com.example.interview.ai;

import com.example.interview.common.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.chat.prompt.ChatOptions;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.LongSupplier;

/**
 * 多模型降级链 ChatModel
 *
 * 按 chain 顺序调用；主模型失败（超时/限流/5xx/网络异常）时自动降级到下一个模型，
 * 保证 AI 功能在单厂商故障时仍可用。
 *
 * 同时实现 call()（同步，面试题生成/评估/岗位分析等）与 stream()（SSE 流式问答）。
 *
 * <h2>v1.48.0（第六轮 P1）：按厂商 RPM 令牌桶 + 区分错误码语义</h2>
 *
 * <p>此前本类对所有失败一律「换下一节点」，且不限制 RPM。实测暴露两个问题：
 * <ol>
 *   <li>无 RPM 闸门 → 突发并发把 Agnes 免费档（20 RPM）打到 429（响应体为空，无法诊断）；</li>
 *   <li>把「账户级速率限制」（智谱 1302 / HTTP 429）与「平台全局过载」（智谱 1305）
 *       同等对待——前者等待后重试本节点可能成功，后者重试本节点毫无意义（与本账户无关）。</li>
 * </ol>
 *
 * <p>现在每个节点在调用前先过本地 {@link AiRateLimiter} 令牌桶（预防性限流，触顶即降级）；
 * 调用失败时按 {@link FailureKind} 分流：
 * <ul>
 *   <li>{@code ACCOUNT_RATE_LIMIT}（1302 / 429）：指数退避（1s / 2s，最多 2 次）+ 抖动后
 *       <b>重试本节点</b>；退避重试耗尽或退避期间本地桶触顶才降级。</li>
 *   <li>{@code PLATFORM_OVERLOAD}（1305）：<b>立即换下一节点</b>（全局过载，重试本节点无意义）。</li>
 *   <li>{@code QUOTA_EXHAUSTED}（免费档额度耗尽，v1.92.1）：<b>不重试</b>、立即降级，
 *       并对该节点置一段冷却期，冷却期内整段跳过。</li>
 *   <li>其它（超时 / 5xx / 网络 / 空正文）：换下一节点（保持既有行为）。</li>
 * </ul>
 *
 * <h2>v1.92.1（2026-12-12）：区分「瞬时限流」与「额度耗尽」</h2>
 *
 * <p>线上日志里 Agnes 反复返回 {@code You've reached the API rate limit for free users}。
 * 该文案原先被泛化的 {@code rate limit} 关键字判成 {@code ACCOUNT_RATE_LIMIT}，于是对同一个
 * 已耗尽额度的节点做 2 次退避重试（约 1s + 2s，外加 2 次额外往返）——**每次都是为了一个
 * 不可能成功的调用白等 5~8 秒**，然后才交给 NVIDIA。
 *
 * <p>2026-12-12 用同一厂商做定量探测（37 次调用：极简 / 真实体量 1.9K token / 9.7K token /
 * 5 并发 ×2 轮）全部 200、且响应头**没有** {@code x-ratelimit-*}，说明限流不在厂商侧，
 * 而在账号额度侧 —— 这种 429 不会因为等 1~2 秒而恢复，退避重试纯属放大延迟。
 *
 * <p>因此把该文案单列为 {@link FailureKind#QUOTA_EXHAUSTED}：不重试，并把该节点冷却
 * {@code quotaCooldownMillis}（默认 60s，配置项 {@code app.ai.rate-limit.quota-cooldown-seconds}）。
 * 冷却到期后仍会再试一次——若额度已重置则自动恢复，若仍耗尽则只花一次快速失败的代价。
 * 智谱 1302 这类「等待即可恢复」的账户级限流保持原有退避语义，不受影响。
 */
public class FallbackChatModel implements ChatModel {

    private static final Logger log = LoggerFactory.getLogger(FallbackChatModel.class);

    /** 退避基数：1s，第 n 次重试等待约 {@code base << n}（1s / 2s） */
    private static final long BACKOFF_BASE_MILLIS = 1000L;

    /** 抖动幅度：在基础等待上叠加 0~30% 的随机量，避免多实例/多请求同步重试形成尖峰 */
    private static final double BACKOFF_JITTER_RATIO = 0.3;

    private final List<ChatModel> delegates;
    private final List<String> names;

    /** 与 {@link #delegates} 平行：每个节点的厂商限流 key（可为 null 表示该节点不限流） */
    private final List<String> rateLimitKeys;

    /** 按厂商 RPM 令牌桶；null 或 disabled 表示不限流 */
    private final AiRateLimiter rateLimiter;

    /** 退避等待实现（可注入，便于单测免真实等待） */
    private final Sleeper sleeper;

    /** 账户级限流（1302/429）时对同一节点的最大重试次数 */
    private final int maxRateLimitRetries;

    /** 额度耗尽（{@link FailureKind#QUOTA_EXHAUSTED}）后该节点的冷却时长；≤0 表示不冷却 */
    private final long quotaCooldownMillis;

    /** 各节点的冷却截止时间戳（与 {@link #delegates} 平行）；0 表示未冷却 */
    private final AtomicLongArray cooldownUntil;

    /** 可注入时钟（单测免真实等待） */
    private final LongSupplier clock;

    /**
     * 额度耗尽的识别特征（v1.113.2）：厂商免费档文案，出现即视为「短时等几秒不会恢复」，
     * 立即冷却该节点并降级到下一厂商，不做 1s/2s 退避重试。
     *
     * <p>2026-12-28 线上实测 Agnes 免费档当日额度用尽后改为返回
     * {@code 429 {"error":{"code":"rate_limit_exceeded","message":"You have used up today's text
     * quota and are now limited to 1 request every 5 minutes. Try again after HH:MM:SS."}}}，
     * 旧标记未命中导致每请求白等 3~8s 重试。
     */
    private static final String[] QUOTA_EXHAUSTED_MARKERS = {
            "rate limit for free users",
            "rate_limit_exceeded",
            "used up today's text quota",
            "limited to 1 request every",
    };

    /** 退避等待的可注入抽象（默认 {@link Thread#sleep}） */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }

    /** 失败语义分类（决定「重试本节点」还是「换下一节点」） */
    enum FailureKind {
        /** 账户级速率限制（智谱 1302 / HTTP 429）——等待后重试本节点可能成功 */
        ACCOUNT_RATE_LIMIT,
        /** 平台全局过载（智谱 1305）——与本账户无关，重试本节点无意义 */
        PLATFORM_OVERLOAD,
        /** 免费档额度已耗尽（Agnes「rate limit for free users」）——等待不会恢复，需冷却 */
        QUOTA_EXHAUSTED,
        /** 其它失败（超时 / 5xx / 网络 / 密钥失效等） */
        OTHER
    }

    /**
     * 便捷构造（无 RPM 限流、无退避重试）——等价于本类改造前的行为。
     *
     * <p>仅用于测试与「不装配策略」的场景；生产由 {@code AiConfig} 走带策略的重载。
     */
    public FallbackChatModel(List<ChatModel> delegates, List<String> names) {
        this(delegates, names, null, null, Thread::sleep, 0);
    }

    /**
     * 带限流与退避策略的构造。
     *
     * @param rateLimitKeys     与 {@code delegates} 平行的厂商限流 key（可 null）
     * @param rateLimiter       按厂商 RPM 令牌桶（可 null）
     * @param sleeper           退避等待实现（null 时用 {@link Thread#sleep}）
     * @param maxRateLimitRetries 账户级限流时对同一节点的最大重试次数（≤0 表示不重试）
     */
    public FallbackChatModel(List<ChatModel> delegates, List<String> names,
                             List<String> rateLimitKeys, AiRateLimiter rateLimiter,
                             Sleeper sleeper, int maxRateLimitRetries) {
        this(delegates, names, rateLimitKeys, rateLimiter, sleeper, maxRateLimitRetries, 0L, null);
    }

    /**
     * 带限流、退避与「额度耗尽冷却」策略的构造。
     *
     * @param quotaCooldownMillis 节点判定额度耗尽后的冷却时长（毫秒，≤0 表示不冷却）；
     *                            冷却期内该节点被整段跳过，不再付出 429 往返与退避等待
     * @param clock               冷却计时用的时钟（null 时用 {@link System#currentTimeMillis()}）
     */
    public FallbackChatModel(List<ChatModel> delegates, List<String> names,
                             List<String> rateLimitKeys, AiRateLimiter rateLimiter,
                             Sleeper sleeper, int maxRateLimitRetries,
                             long quotaCooldownMillis, LongSupplier clock) {
        if (delegates == null || delegates.isEmpty()) {
            throw new IllegalArgumentException("AI 模型降级链不能为空");
        }
        this.delegates = delegates;
        this.names = names;
        this.rateLimitKeys = rateLimitKeys;
        this.rateLimiter = rateLimiter;
        this.sleeper = sleeper == null ? Thread::sleep : sleeper;
        this.maxRateLimitRetries = Math.max(0, maxRateLimitRetries);
        this.quotaCooldownMillis = Math.max(0L, quotaCooldownMillis);
        this.clock = clock == null ? System::currentTimeMillis : clock;
        this.cooldownUntil = new AtomicLongArray(delegates.size());
    }

    /** 第 {@code i} 个节点是否仍在「额度耗尽」冷却期内 */
    private boolean inCooldown(int i) {
        if (quotaCooldownMillis <= 0) {
            return false;
        }
        return cooldownUntil.get(i) > clock.getAsLong();
    }

    /** 给第 {@code i} 个节点置冷却（冷却时长为 0 时不生效） */
    private void startCooldown(int i) {
        if (quotaCooldownMillis <= 0) {
            return;
        }
        cooldownUntil.set(i, clock.getAsLong() + quotaCooldownMillis);
    }

    /** 第 {@code i} 个节点的厂商限流 key（越界或未配置返回 null） */
    private String rateLimitKey(int i) {
        if (rateLimitKeys == null || i < 0 || i >= rateLimitKeys.size()) {
            return null;
        }
        return rateLimitKeys.get(i);
    }

    /**
     * 把调用方 Prompt 里的「通用选项」改写为目标节点自己类型的选项。
     *
     * <h2>为什么必须做这一步（v1.92.0，2026-12-12 线上事故）</h2>
     *
     * <p>Spring AI 2.0 的 {@code OpenAiChatModel.createRequest(Prompt, boolean)} 里是
     * <b>无条件强转</b>：{@code (OpenAiChatOptions) prompt.getOptions()}（已用字节码核实），
     * 而同版本的 {@code ChatClient} 在没有显式设置模型选项时，塞进 Prompt 的是
     * {@code DefaultChatOptions}。两者相遇就是
     * {@code ClassCastException: DefaultChatOptions cannot be cast to OpenAiChatOptions}。
     *
     * <p>1.x 时代这个转换由框架内部的 {@code ModelOptionsUtils.copyToTarget} 兜住，
     * 2.0 已经删掉这条兼容路径（{@code ModelOptionsUtils} 只剩 {@code mergeOption}），
     * 于是「所有走 ChatClient 的 AI 功能」在升级后**全军覆没**：降级链 4 个节点逐个抛同一个
     * ClassCastException，最终统一返回 503「AI 服务暂时不可用」。单测全部用 mock ChatModel，
     * 不经过真实的 OpenAiChatModel，所以全量回归是绿的——这条只有真机调用能暴露。
     *
     * <h2>适配规则</h2>
     *
     * <ul>
     *   <li>节点默认选项用 {@code mutate()} 派生同类型的 Builder：OpenAiChatOptions 的
     *       apiKey / model / extraBody 等节点专属字段天然保留（apiKey 丢了会直接报
     *       「At least one credential source must be specified」）。</li>
     *   <li>只从调用方选项里搬运「与厂商无关的通用采样参数」（temperature / maxTokens / topP /
     *       topK / 惩罚项 / stop）。</li>
     *   <li><b>刻意不搬运 model</b>：每个节点本来就是不同厂商的不同模型，若把调用方的
     *       model 透传下去，降级链会全部打到同一个模型名上（这是比崩溃更隐蔽的错误）。</li>
     * </ul>
     *
     * @param delegate 本轮的候选节点
     * @param prompt   调用方原始 Prompt（可能带 DefaultChatOptions）
     * @return 选项类型与节点匹配的 Prompt；无法判定时原样返回，绝不因此抛错
     */
    static Prompt promptFor(ChatModel delegate, Prompt prompt) {
        if (prompt == null) {
            return null;
        }
        ChatOptions runtime = prompt.getOptions();
        ChatOptions nodeDefaults;
        try {
            nodeDefaults = delegate.getDefaultOptions();
        } catch (RuntimeException e) {
            // 取默认选项属于「优化路径」，失败时退回原始 Prompt，不能成为新的故障点
            return prompt;
        }
        if (runtime == null || nodeDefaults == null || nodeDefaults.getClass().isInstance(runtime)) {
            return prompt;
        }
        ChatOptions.Builder<?> builder = nodeDefaults.mutate();
        if (runtime.getTemperature() != null) {
            builder.temperature(runtime.getTemperature());
        }
        if (runtime.getMaxTokens() != null) {
            builder.maxTokens(runtime.getMaxTokens());
        }
        if (runtime.getTopP() != null) {
            builder.topP(runtime.getTopP());
        }
        if (runtime.getTopK() != null) {
            builder.topK(runtime.getTopK());
        }
        if (runtime.getFrequencyPenalty() != null) {
            builder.frequencyPenalty(runtime.getFrequencyPenalty());
        }
        if (runtime.getPresencePenalty() != null) {
            builder.presencePenalty(runtime.getPresencePenalty());
        }
        if (runtime.getStopSequences() != null && !runtime.getStopSequences().isEmpty()) {
            builder.stopSequences(runtime.getStopSequences());
        }
        return new Prompt(prompt.getInstructions(), builder.build());
    }

    /**
     * 整条降级链的总耗时上限（秒，v1.113.3）。
     *
     * <p>Cloudflare 边缘代理对单个 HTTP 响应有 ~60s 的空闲窗口，上游超时过长会让
     * 浏览器收到 TLS 重置而后端仍在空转（实测 /api/job/analyze 每 60s 断连）。
     * 配合单节点读超时 40s，保证任何一次同步 AI 调用都能在网关窗口内收敛并给出可读结果。
     */
    @org.springframework.beans.factory.annotation.Value("${app.ai.chain-timeout-seconds:40}")
    private long chainTimeoutSeconds = 40;

    /**
     * 单节点单次尝试的最大等待（秒，v1.113.6 默认 30s，覆盖长 JSON ~26s 生成）。
     * 防止首个慢节点无限期挂死，同时给长输出留足完整生成时间。
     */
    @org.springframework.beans.factory.annotation.Value("${app.ai.node-budget-seconds:30}")
    private long nodeBudgetSeconds = 30;

    private static final AtomicLong THREAD_SEQ = new AtomicLong(1);

    /**
     * 执行单次节点同步调用的守护线程池（v1.113.5）。
     *
     * <p>官方 OpenAI SDK 的超时与隐式重试都在客户端内部，仅靠 {@link Future#get(long, TimeUnit)}
     * 才能硬性在链/节点预算耗尽时把控制权还给请求线程。守护线程不阻止 JVM 退出，空闲 60s 自动回收。
     */
    private final ExecutorService nodeExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "ai-chain-node-" + THREAD_SEQ.incrementAndGet());
        t.setDaemon(true);
        return t;
    });

    private static final class NodeAttemptTimeoutException extends Exception {
        NodeAttemptTimeoutException(String message) {
            super(message);
        }
    }

    /** 在守护线程池里执行节点调用，并用 Future.get 硬限制本次等待时长（v1.113.5）。 */
    private ChatResponse invokeNode(int nodeIdx, Prompt prompt, long timeoutMs) throws Exception {
        Prompt nodePrompt = promptFor(delegates.get(nodeIdx), prompt);
        Future<ChatResponse> future = nodeExecutor.submit(() -> delegates.get(nodeIdx).call(nodePrompt));
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new NodeAttemptTimeoutException("单节点等待超过 "
                    + String.format("%.1f", timeoutMs / 1000.0) + "s 预算，主动切断并降级");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception ex) {
                throw ex;
            }
            throw new RuntimeException(cause != null ? cause : e);
        }
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        Exception last = null;
        String lastDetail = null;
        List<String> failures = new ArrayList<>();
        long budgetMillis = Math.max(1, chainTimeoutSeconds) * 1000L;
        long startNanos = System.nanoTime();
        long clockDeadline = clock.getAsLong() + budgetMillis;
        nodeLoop:
        for (int i = 0; i < delegates.size(); i++) {
            long remainingMs = (budgetMillis - (System.nanoTime() - startNanos) / 1_000_000L);
            if (i > 0 && (clock.getAsLong() >= clockDeadline || remainingMs <= 0)) {
                log.warn("AI 降级链总耗时已超过 {}s，停止尝试后续节点", chainTimeoutSeconds);
                lastDetail = "降级链总耗时超过 " + chainTimeoutSeconds + "s";
                failures.add(lastDetail);
                break;
            }
            String name = names.get(i);
            String key = rateLimitKey(i);

            // ⓪ 额度耗尽冷却期：该节点上一轮已被判定「免费档额度用完」，
            //    此时任何调用都只是白付一次往返与退避等待 → 整段跳过。
            if (inCooldown(i)) {
                log.warn("AI 模型 {} 处于额度耗尽冷却期，跳过并降级", name);
                lastDetail = name + " → 额度耗尽冷却中，跳过";
                failures.add(lastDetail);
                continue;
            }

            // ① 本地 RPM 令牌桶（预防性限流）：触顶说明该厂商这一分钟已饱和，
            //    直接降级到下一节点（不同厂商、独立配额），而不是原地阻塞等待——
            //    RPM=15 时补 1 个令牌需 4s，等待收益极低，反而叠加延迟。
            if (rateLimiter != null && key != null && !rateLimiter.tryAcquire(key)) {
                lastDetail = name + " → 本地 RPM 令牌桶触顶（rpm=" + rateLimiter.rpmOf(key) + "），跳过";
                log.warn("AI 模型 {} 本地 RPM 令牌桶触顶（rpm={}），跳过并降级",
                        name, rateLimiter.rpmOf(key));
                failures.add(lastDetail);
                continue;
            }

            int attempt = 0;
            while (true) {
                long remainBeforeAttemptMs = budgetMillis - (System.nanoTime() - startNanos) / 1_000_000L;
                if (remainBeforeAttemptMs <= 0) {
                    lastDetail = name + " → 链预算已耗尽，停止调用";
                    failures.add(lastDetail);
                    break nodeLoop;
                }
                long attemptBudgetMs = Math.min(remainBeforeAttemptMs,
                        Math.max(500L, nodeBudgetSeconds * 1000L));
                try {
                    ChatResponse resp = invokeNode(i, prompt, attemptBudgetMs);
                    // P1（2026-09-20 免费模型实测发现）：把「HTTP 200 但正文为空」判定为失败并继续降级。
                    //
                    // 背景：智谱 glm-4.7-flash / glm-4.5-flash 默认开启思考模式，reasoning_content
                    // 会吃光 max_tokens，导致 content 返回空字符串。此时 HTTP 200、usage 正常，
                    // Spring AI 不抛异常 —— 若照原样返回，用户会拿到一个**成功状态下的空白答案**，
                    // 比直接报错更糟（前端无法区分"没答"与"答了但空"）。
                    //
                    // 这里主动拦截：正文为空即视为该节点不可用，降级到下一顺位。
                    // 若全部节点都空，则走下方统一失败路径（503 + 可读文案），而不是返回空答案。
                    if (!hasUsableContent(resp)) {
                        String detail = "返回内容为空（疑似思考模式耗尽 max_tokens）";
                        log.warn("AI 模型 {} 判定不可用：{}", name, detail);
                        lastDetail = name + " → " + detail;
                        failures.add(lastDetail);
                        break;
                    }
                    if (i > 0) {
                        log.warn("已降级到第 {} 顺位模型 {}", i + 1, name);
                    }
                    return resp;
                } catch (Exception e) {
                    last = e;
                    if (e instanceof InterruptedException) {
                        lastDetail = name + " → 请求线程被中断";
                        failures.add(lastDetail);
                        break nodeLoop;
                    }
                    String detail = describeFailure(e);
                    lastDetail = name + " → " + detail;
                    if (e instanceof NodeAttemptTimeoutException) {
                        log.warn("AI 模型 {} 单节点超时切断：{}", name, detail);
                        failures.add(lastDetail);
                        break;
                    }
                    FailureKind kind = classifyFailure(e);

                    // ② 账户级限流（1302 / 429）：退避后重试**本节点**（但不能睡过链总预算）
                    if (kind == FailureKind.ACCOUNT_RATE_LIMIT && attempt < maxRateLimitRetries) {
                        long delay = backoffMillis(attempt);
                        long remainMs = budgetMillis - (System.nanoTime() - startNanos) / 1_000_000L;
                        if (remainMs < delay + 800L) {
                            log.warn("AI 模型 {} 剩余链预算（{}ms）不足以完成限流退避（{}ms），放弃本节点重试",
                                    name, remainMs, delay);
                            failures.add(lastDetail + "（剩余预算不足，未退避重试）");
                            break;
                        }
                        log.warn("AI 模型 {} 触发账户级限流（1302/429），第 {}/{} 次退避重试，等待约 {}ms：{}",
                                name, attempt + 1, maxRateLimitRetries, delay, detail);
                        sleepQuietly(delay);
                        attempt++;
                        // 退避期间本地桶可能已被其它请求吃空：此时再重试本节点已无意义，直接降级
                        if (rateLimiter != null && key != null && !rateLimiter.tryAcquire(key)) {
                            log.warn("AI 模型 {} 退避期间本地 RPM 令牌桶触顶，放弃重试并降级", name);
                            failures.add(lastDetail + "（退避后 RPM 触顶）");
                            break;
                        }
                        continue;
                    }

                    failures.add(lastDetail);
                    // ③ 额度耗尽：等待不会恢复，立即换下一节点并置冷却
                    if (kind == FailureKind.QUOTA_EXHAUSTED) {
                        startCooldown(i);
                        log.warn("AI 模型 {} 免费档额度已耗尽，不重试，冷却 {}s 后降级：{}",
                                name, quotaCooldownMillis / 1000, detail);
                    } else if (kind == FailureKind.PLATFORM_OVERLOAD) {
                        // 平台全局过载（1305）：立即换下一节点（重试本节点无意义）
                        log.warn("AI 模型 {} 平台服务过载（1305），立即降级：{}", name, detail);
                    } else {
                        log.warn("AI 模型 {} 调用失败，尝试降级：{}", name, detail);
                    }
                    break;
                }
            }
        }
        // U1：降级链全失败属于"AI 服务暂不可用"的可重试业务故障，以 BusinessException 承载
        // 明确文案（全局处理器映射 503），替代此前语义混淆的 IllegalStateException→500"服务器内部错误"
        //
        // P2（2026-09-19 真机验证发现）：此前无论失败原因是什么，用户都只看到「AI 服务暂时不可用」，
        // 运维在日志里也只能看到「Error while extracting response ...」这种被 Spring 包装后的
        // 无信息量文案，完全无法区分「密钥失效」「模型名写错」「额度耗尽」这三类需要人工介入的
        // 配置故障与真正的「上游临时抖动」。
        // 典型来源：上游以 HTTP 200 返回 {"error":{"message":"Invalid token"}}（而非 401），
        // Spring AI 拿 200 去反序列化 ChatCompletion 结构失败，抛出的异常消息里不含上游原文。
        // 现把每个节点的失败摘要拼进日志（v1.113.5 起真正收集全部节点而非只留最后一个），
        // 并通过 cause 携带完整摘要（GlobalExceptionHandler 只透出面向用户的 message，不泄露内部细节）。
        String summary = failures.isEmpty() ? String.valueOf(lastDetail) : String.join(" | ", failures);
        log.error("AI 降级链全部失败（共 {} 个节点）。失败摘要：{}", delegates.size(), summary);
        throw new BusinessException("AI 服务暂时不可用，请稍后重试",
                new IllegalStateException("全链失败摘要: " + summary, last));
    }

    /**
     * 退避等待（指数 + 抖动）。第 {@code attempt} 次重试的基础等待为
     * {@code BACKOFF_BASE_MILLIS << attempt}（1s / 2s），再叠加 0~30% 随机抖动，
     * 避免多个请求同步重试形成尖峰。
     */
    private static long backoffMillis(int attempt) {
        long base = BACKOFF_BASE_MILLIS << Math.min(attempt, 3);
        long jitter = (long) (base * BACKOFF_JITTER_RATIO * ThreadLocalRandom.current().nextDouble());
        return base + jitter;
    }

    private void sleepQuietly(long millis) {
        try {
            sleeper.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("退避等待被中断，提前结束");
        }
    }

    /**
     * 按上游错误码区分失败语义（沿 cause 链查找）。
     *
     * <ul>
     *   <li>智谱 {@code 1305} = 平台服务过载（全局，与本账户无关）→ {@link FailureKind#PLATFORM_OVERLOAD}</li>
     *   <li>免费档额度耗尽文案（{@code rate limit for free users}）→
     *       {@link FailureKind#QUOTA_EXHAUSTED}（等待不会恢复，需冷却节点）</li>
     *   <li>智谱 {@code 1302} = 账户速率限制；HTTP {@code 429} = 免费档 RPM 超限 →
     *       {@link FailureKind#ACCOUNT_RATE_LIMIT}</li>
     *   <li>其余 → {@link FailureKind#OTHER}</li>
     * </ul>
     *
     * <p>1305 优先于 429：智谱的「访问量过大」可能同时以 429 返回，但语义是全局过载，
     * 必须立即换节点而非退避重试。
     *
     * <p>额度耗尽优先于账户限流：该文案本身含 {@code rate limit}，若先按 429 处理就会退避重试
     * 一个注定失败的节点（每次白等 5~8s），故必须先行判定。
     */
    static FailureKind classifyFailure(Throwable e) {
        Throwable cur = e;
        int depth = 0;
        boolean rateLimit = false;
        boolean quotaExhausted = false;
        while (cur != null && depth < 8) {
            String msg = cur.getMessage();
            if (msg != null) {
                if (msg.contains("1305")) {
                    return FailureKind.PLATFORM_OVERLOAD;
                }
                String lower = msg.toLowerCase();
                for (String marker : QUOTA_EXHAUSTED_MARKERS) {
                    if (lower.contains(marker)) {
                        quotaExhausted = true;
                        break;
                    }
                }
                if (msg.contains("1302")
                        || msg.contains("429")
                        || msg.contains("Too Many Requests")
                        || lower.contains("rate limit")) {
                    rateLimit = true;
                }
            }
            if (cur instanceof org.springframework.web.client.RestClientResponseException rce
                    && rce.getStatusCode().value() == 429) {
                rateLimit = true;
            }
            cur = cur.getCause();
            depth++;
        }
        if (quotaExhausted) {
            return FailureKind.QUOTA_EXHAUSTED;
        }
        return rateLimit ? FailureKind.ACCOUNT_RATE_LIMIT : FailureKind.OTHER;
    }

    /**
     * 判断一次响应是否含可用正文。
     *
     * <p>用于拦截「HTTP 200 + 空 content」这种**假成功**：模型返回了响应对象、usage 也正常，
     * 但真正给用户看的正文是空的（典型成因是思考模式的 reasoning_content 占满输出预算）。
     * 这种情况必须继续降级，绝不能把空答案当成功返回给业务层。
     *
     * <p>空值处理：响应结构任一层为 null（无 result / 无 output / 无 message）一律判为不可用。
     */
    static boolean hasUsableContent(ChatResponse resp) {
        if (resp == null || resp.getResult() == null || resp.getResult().getOutput() == null) {
            return false;
        }
        String text = resp.getResult().getOutput().getText();
        return text != null && !text.isBlank();
    }

    /**
     * 提取可诊断的失败原因。
     *
     * <p>Spring AI 对「HTTP 200 + {"error":{...}}」这类非标准错误响应，会抛出
     * {@code RestClientException: Error while extracting response ...}，异常消息本身不含上游原文；
     * 真实原因藏在 {@code HttpMessageNotReadableException} 的 cause 里（Jackson 解析错误会带上
     * 原始 JSON 片段）。这里沿 cause 链向下找，把最有信息量的一层提取出来，
     * 使「Invalid token」「model not found」「insufficient quota」等配置类故障直接可见。
     */
    static String describeFailure(Throwable e) {
        String best = null;
        Throwable cur = e;
        int depth = 0;
        while (cur != null && depth < 8) {
            String msg = cur.getMessage();
            if (msg != null && !msg.isBlank()) {
                // 优先选择包含上游错误关键字的层——这些才是有诊断价值的
                if (msg.contains("Invalid token") || msg.contains("invalid_api_key")
                        || msg.contains("model") || msg.contains("quota") || msg.contains("balance")
                        || msg.contains("Unauthorized") || msg.contains("rate limit")
                        || msg.contains("error\":")) {
                    best = msg;
                    break;
                }
                if (best == null) {
                    best = msg;
                }
            }
            cur = cur.getCause();
            depth++;
        }
        if (best == null) {
            return e.getClass().getSimpleName();
        }
        // 截断超长消息，避免日志被大段 JSON 淹没
        return best.length() > 500 ? best.substring(0, 500) + "..." : best;
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return Flux.defer(() -> streamFrom(0, prompt,
                new AtomicBoolean(false), new java.util.concurrent.atomic.AtomicReference<>()));
    }

    /**
     * 从第 {@code idx} 个节点起尝试流式输出，支持两级降级。
     *
     * <p><b>降级条件（两者都要求「尚未向下游发出任何可用 token」）</b>：
     * <ol>
     *   <li>订阅时抛错（网络/限流/5xx）→ 换下一节点；</li>
     *   <li><b>流正常结束但没有任何可用正文</b>（HTTP 200 + 空 content 的假成功）→ 换下一节点。</li>
     * </ol>
     *
     * <p>第 2 条是 v1.34.1 修复：此前只有 {@link #call} 路径做了空正文判定，
     * {@code stream} 路径会把空正文当成功返回，用户拿到「成功状态下的空白回答」且无任何错误提示，
     * 比直接报错更糟。两条路径的判据现统一为 {@link #hasUsableContent}。
     *
     * <p><b>不降级的场景</b>：已向下游发出可用 token 后中途失败——此时切换模型会导致
     * 新旧模型内容拼接错乱（v1.23.1 修复的既有行为，此处保持）。
     *
     * @param tokenSent 是否已向下游发出可用正文（跨节点共享，用于判断能否安全降级）
     * @param lastError 最近一次真实异常，用于在降级链耗尽时保留原始错误语义
     */
    private Flux<ChatResponse> streamFrom(int idx, Prompt prompt, AtomicBoolean tokenSent,
                                          java.util.concurrent.atomic.AtomicReference<Throwable> lastError) {
        if (idx >= delegates.size()) {
            // 降级链耗尽：优先抛出最后一个节点的真实异常（保持既有测试与诊断语义），
            // 若为「全部节点都返回空正文」则抛出可重试的业务异常
            Throwable err = lastError.get();
            return err != null ? Flux.error(err)
                    : Flux.error(new BusinessException("AI 服务暂时不可用，请稍后重试"));
        }

        // 本地 RPM 令牌桶：触顶则流式跳过本节点（预防性限流；流式路径不做退避重试，
        // 避免首字节延迟被放大——退避重试只在同步 call 路径生效）。
        if (inCooldown(idx)) {
            log.warn("AI 模型 {} 处于额度耗尽冷却期，流式跳过并降级", names.get(idx));
            return streamFrom(idx + 1, prompt, tokenSent, lastError);
        }
        String key = rateLimitKey(idx);
        if (rateLimiter != null && key != null && !rateLimiter.tryAcquire(key)) {
            log.warn("AI 模型 {} 本地 RPM 令牌桶触顶（rpm={}），流式跳过并降级",
                    names.get(idx), rateLimiter.rpmOf(key));
            return streamFrom(idx + 1, prompt, tokenSent, lastError);
        }

        // 过滤空正文 chunk：既避免下游把空白 token 推给用户，也让「全空正文流」自然退化为
        // empty，从而被 switchIfEmpty 捕获并触发降级
        Flux<ChatResponse> current = Flux.defer(() -> delegates.get(idx).stream(promptFor(delegates.get(idx), prompt)))
                .filter(FallbackChatModel::hasUsableContent)
                .doOnNext(resp -> tokenSent.set(true));

        return current
                .switchIfEmpty(Flux.defer(() -> {
                    if (tokenSent.get()) {
                        // 已发出过正文，后续为空 → 正常结束，不降级
                        return Flux.empty();
                    }
                    log.warn("AI 模型 {} 流式返回空正文（HTTP 200 假成功，疑似思考模式耗尽 max_tokens），尝试降级",
                            names.get(idx));
                    return streamFrom(idx + 1, prompt, tokenSent, lastError);
                }))
                .onErrorResume(e -> {
                    if (tokenSent.get()) {
                        log.warn("AI 模型 {} 流式输出中途失败（已发出 token，不降级）：{}",
                                names.get(idx), describeFailure(e));
                        return Flux.error(e);
                    }
                    log.warn("AI 模型 {} 流式调用失败（未发出 token），尝试降级：{}",
                            names.get(idx), describeFailure(e));
                    if (classifyFailure(e) == FailureKind.QUOTA_EXHAUSTED) {
                        startCooldown(idx);
                        log.warn("AI 模型 {} 免费档额度已耗尽，冷却 {}s 内不再尝试",
                                names.get(idx), quotaCooldownMillis / 1000);
                    }
                    lastError.set(e);
                    return streamFrom(idx + 1, prompt, tokenSent, lastError);
                });
    }

    @Override
    public ChatOptions getDefaultOptions() {
        return delegates.get(0).getDefaultOptions();
    }

    @Override
    public String toString() {
        return "FallbackChatModel" + names;
    }
}
