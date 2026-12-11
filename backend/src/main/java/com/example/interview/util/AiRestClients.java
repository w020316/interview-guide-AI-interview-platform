package com.example.interview.util;

import org.springframework.boot.web.client.ClientHttpRequestFactories;
import org.springframework.boot.web.client.ClientHttpRequestFactorySettings;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * AI 客户端（RestClient）传输层超时与单节点重试的统一出口（v1.66.1 · R10-F01 / v1.91.5）。
 *
 * <p><b>为什么必须显式设超时</b>：{@code OpenAiApi} / {@code OpenAiChatModel} 在**不注入**
 * {@code restClientBuilder} 时会退回 Spring AI 默认的 RestClient —— 该默认**不设任何连接/读超时**。
 *
 * <p>平台降级链（{@code AiConfig}）一直显式设了 10s/60s，但「**用户自持 AI Key**」这条链路的
 * {@code baseUrl} 是**运行期由用户填写的任意公网地址**：一旦指向「能建连但永不响应」的地址，
 * 调用会**无限期挂起**。而所有 AI 调用都在 {@code AiConcurrencyGuard} 的**全局许可（仅 5 个）**内执行，
 * 因此**单个用户即可用 5 个挂起请求把全站 AI 功能打满**（其余用户拿到的是「排队超时」的快速失败）。
 * 这与 {@code ResumeImageOcrService} 曾因「无超时占用 AI 许可」被修（B-02）是**同一类缺陷**。
 *
 * <p><b>超时值可用系统属性覆盖</b>，便于测试用极短超时验证「快速失败」：
 * {@code -Dapp.ai.self-key.connect-timeout-seconds=1 -Dapp.ai.self-key.read-timeout-seconds=1}。
 * （每次调用读取而非静态缓存，故测试可在运行期注入。）
 *
 * <p><b>单节点重试（v1.91.5）——与超时同源的第二类「隐性长时间占用」</b>：
 * {@code OpenAiChatModel.builder()} 不注入 {@code retryTemplate} 时，Spring AI 退回
 * {@code RetryUtils.DEFAULT_RETRY_TEMPLATE}：<b>10 次尝试 + 指数退避（2s→10s→50s→…，封顶 180s）</b>。
 * 也就是「一个节点不可用」会被放大成<b>单次调用约 20 分钟</b>。实测证据：本地全量测试中
 * {@code AiConfigFallbackTest.emptyChain_aiCallFailsAsBusinessException}（指向 127.0.0.1:1 的必然失败）
 * 单例跑了 32 分钟仍未返回（jstack 停在 {@code ExponentialBackOffPolicy.backOff → Thread.sleep}）。
 *
 * <p>线上后果比测试更严重：重试发生在<b>节点内部</b>，因此
 * <ul>
 *   <li>{@code FallbackChatModel} 精心实现的「1302/429 退避重试本节点、1305 立即换节点」分流
 *       <b>根本轮不到执行</b>——用户要等 20 分钟才看到「AI 服务暂时不可用」；</li>
 *   <li>请求会先被前端 90s AI 超时放弃，但服务端线程仍在退避睡眠，并<b>持续占用
 *       {@code AiConcurrencyGuard} 的全局许可（仅 5 个）</b> → 一个坏节点即可让全站 AI 功能雪崩；</li>
 *   <li>与 R10-F01（无超时挂起）是同一类缺陷：那次修的是「等多久」，这次修的是「试几次」。</li>
 * </ul>
 * 因此所有 ChatModel 构造点统一注入本模板：<b>节点层只兜真正的瞬时抖动（1 次重试 / 500ms），
 * 重试与降级策略归 {@code FallbackChatModel} 所有</b>（它已实现退避、节点切换与错误分类）。
 */
public final class AiRestClients {

    /** 默认连接超时（秒） */
    public static final long DEFAULT_CONNECT_TIMEOUT_SECONDS = 10L;

    /** 默认读超时（秒）。远大于实测的 AI 单次耗时，只兜底真正的挂起。 */
    public static final long DEFAULT_READ_TIMEOUT_SECONDS = 60L;

    private static final String CONNECT_TIMEOUT_PROPERTY = "app.ai.self-key.connect-timeout-seconds";
    private static final String READ_TIMEOUT_PROPERTY = "app.ai.self-key.read-timeout-seconds";
    private static final String NODE_MAX_ATTEMPTS_PROPERTY = "app.ai.node-max-attempts";
    private static final String NODE_BACKOFF_PROPERTY = "app.ai.node-retry-backoff-ms";

    /**
     * 单节点最大尝试次数（含首次调用）。2 = 失败后只重试 1 次。
     *
     * <p>刻意不设大：真正的重试/降级决策在 {@code FallbackChatModel}（按错误码分流），
     * 节点层重试只是为了吸收偶发的一次抖动。
     */
    public static final int DEFAULT_NODE_MAX_ATTEMPTS = 2;

    /** 单节点重试固定退避（毫秒）。 */
    public static final long DEFAULT_NODE_BACKOFF_MILLIS = 500L;

    private AiRestClients() {
    }

    /** 连接超时（秒）：系统属性优先，非法/缺失时取默认值。 */
    public static long connectTimeoutSeconds() {
        return positiveOr(Long.getLong(CONNECT_TIMEOUT_PROPERTY), DEFAULT_CONNECT_TIMEOUT_SECONDS);
    }

    /** 读超时（秒）：系统属性优先，非法/缺失时取默认值。 */
    public static long readTimeoutSeconds() {
        return positiveOr(Long.getLong(READ_TIMEOUT_PROPERTY), DEFAULT_READ_TIMEOUT_SECONDS);
    }

    /** 带默认超时的 {@link RestClient.Builder}，供 {@code OpenAiApi.builder().restClientBuilder(...)} 使用。 */
    public static RestClient.Builder withTimeouts() {
        return withTimeouts(Duration.ofSeconds(connectTimeoutSeconds()),
                Duration.ofSeconds(readTimeoutSeconds()));
    }

    /** 带指定超时的 {@link RestClient.Builder}。 */
    public static RestClient.Builder withTimeouts(Duration connectTimeout, Duration readTimeout) {
        ClientHttpRequestFactorySettings settings = ClientHttpRequestFactorySettings.DEFAULTS
                .withConnectTimeout(connectTimeout)
                .withReadTimeout(readTimeout);
        return RestClient.builder().requestFactory(ClientHttpRequestFactories.get(settings));
    }

    private static long positiveOr(Long value, long fallback) {
        return value != null && value > 0 ? value : fallback;
    }

    /** 单节点最大尝试次数：系统属性优先，非法/缺失时取默认值。 */
    public static int nodeMaxAttempts() {
        Long v = Long.getLong(NODE_MAX_ATTEMPTS_PROPERTY);
        return (int) positiveOr(v, DEFAULT_NODE_MAX_ATTEMPTS);
    }

    /** 单节点重试退避（毫秒）：系统属性优先，非法/缺失时取默认值。 */
    public static long nodeBackoffMillis() {
        return positiveOr(Long.getLong(NODE_BACKOFF_PROPERTY), DEFAULT_NODE_BACKOFF_MILLIS);
    }

    /**
     * 给 {@code OpenAiChatModel.builder().retryTemplate(...)} 用的<b>有界</b>重试模板。
     *
     * <p>不注入即等于接受 Spring AI 的 10 次 / 指数退避至 180s（单次调用约 20 分钟），
     * 详见类注释。所有 ChatModel 构造点（平台降级链节点、spring.ai 兜底、用户自持 Key、
     * 自持 Key 连通性测试）都必须走这里，避免出现「有的链路快速失败、有的链路挂 20 分钟」。
     *
     * <p><b>{@code retryOn(TransientAiException.class)} 必须保留</b>——这不是可选装饰：
     * Spring AI 的默认模板（{@code RetryUtils.DEFAULT_RETRY_TEMPLATE}）就带这一条，语义是
     * 「只重试 429/5xx/传输中断这类瞬时故障，4xx（401 密钥失效、400 参数错、403 无权限）
     * 一次都不重试」。若只写 {@code maxAttempts + fixedBackoff} 而漏掉 {@code retryOn}，
     * {@link org.springframework.retry.support.RetryTemplate} 的默认策略会重试<b>所有</b>异常，
     * 于是「密钥写错」这种确定性问题也会被重试一次，白烧一次配额与 500ms。
     * 该差异由 {@code AiChainRequestWiringTest.diagnosticInterceptorInvocationCount} 守住
     * （断言上游 401 时诊断拦截器恰好被调用 1 次）。
     */
    public static RetryTemplate nodeRetryTemplate() {
        return RetryTemplate.builder()
                .maxAttempts(nodeMaxAttempts())
                .retryOn(org.springframework.ai.retry.TransientAiException.class)
                .fixedBackoff(nodeBackoffMillis())
                .build();
    }
}
