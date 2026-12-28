package com.example.interview.util;

import com.example.interview.ai.AiResponseDiagnosticInterceptor;
import com.openai.client.OpenAIClient;
import com.openai.client.OpenAIClientImpl;
import com.openai.core.ClientOptions;
import com.openai.core.Timeout;
import okhttp3.Interceptor;
import org.springframework.ai.openai.http.okhttp.SpringAiOpenAiHttpClient;

import java.time.Duration;

/**
 * AI 传输层的唯一出口（Spring AI 2.0 适配版，2026-12-11）。
 *
 * <p><b>为什么重写</b>：Spring AI 1.x 的 {@code OpenAiApi.builder().restClientBuilder(...)}
 * 与 {@code OpenAiChatModel.builder().retryTemplate(...)} 在 2.0 已被移除——2.0 改为
 * 官方 OpenAI Java SDK（内部 OkHttp），只能通过 {@code openAiClient(OpenAIClient)} 注入。
 * 因此超时与重试的落点从「RestClient + RetryTemplate」变成「ClientOptions + Timeout」。
 *
 * <p><b>仍然必须显式设超时与重试上限</b>（原两条缺陷的同类问题，不能因为换实现而丢掉）：
 * <ul>
 *   <li>用户自持 Key 的 baseUrl 是运行期填写的任意公网地址，「能建连但永不响应」会让请求无限挂起；</li>
 *   <li>所有 AI 调用都在 {@code AiConcurrencyGuard} 的全局许可（仅 5 个）内执行，
 *       单用户挂起 5 个请求即可打满全站 AI。</li>
 * </ul>
     * 所以这里的 {@code maxRetries} 取 {@link #nodeMaxAttempts()} - 1（v1.113.5 起默认 0 次），
     * 真正的降级与退避决策仍归 {@code FallbackChatModel}。
     *
     * <p>v1.113.5 教训：SDK 层默认重试 1 次会让「单节点 25s 读超时」放大成「50s 双次超时」，
     * 直接吃光整条链预算，导致后续健康的智谱兜底节点根本轮不到（线上实测 52.5s 后 503）。
 *
 * <p><b>baseUrl 约定</b>：官方 SDK 在 baseUrl 后直接拼 {@code /chat/completions}，
 * 因此传入值必须自带版本段（标准厂商 {@code .../v1}，智谱这类 {@code .../api/paas/v4}）。
 * 规范化由 {@code AiConfig#versionedBaseUrl} 负责，这里不做猜测。
 */
public final class AiRestClients {

    /** 默认连接超时（秒） */
    public static final long DEFAULT_CONNECT_TIMEOUT_SECONDS = 10L;

    /** 默认读超时（秒）。远大于实测的 AI 单次耗时，只兜底真正的挂起。 */
    public static final long DEFAULT_READ_TIMEOUT_SECONDS = 60L;

    /**
     * 上游响应诊断拦截器（全进程共用一个实例，无状态）。
     *
     * <p>挂在**工厂内部**而不是各调用点：降级链节点、spring-ai 兜底模型、Embedding、
     * 用户自持 Key、Key 连通性测试五条链路都从这里建客户端，统一挂载才能保证
     * 「换了调用点也不会漏诊断」，同时避免历史上「同一请求被记录两次」的重复挂载问题
     * （由 {@code AiChainRequestWiringTest} 断言恰好 1 次）。
     */
    private static final Interceptor DIAGNOSTIC = new AiResponseDiagnosticInterceptor();

    private static final String CONNECT_TIMEOUT_PROPERTY = "app.ai.self-key.connect-timeout-seconds";
    private static final String READ_TIMEOUT_PROPERTY = "app.ai.self-key.read-timeout-seconds";
    private static final String NODE_MAX_ATTEMPTS_PROPERTY = "app.ai.node-max-attempts";

    /**
     * 单节点最大尝试次数（含首次调用）。1 = 不重试，由 {@code FallbackChatModel} 统一决策。
     *
     * <p>刻意默认为 1：SDK 内部对 429/超时自动重试会叠加不可控延迟与配额消耗。
     */
    public static final int DEFAULT_NODE_MAX_ATTEMPTS = 1;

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

    /** 单节点最大尝试次数：系统属性优先，其次环境变量 APP_AI_NODE_MAX_ATTEMPTS，缺失取默认值。 */
    public static int nodeMaxAttempts() {
        Long v = Long.getLong(NODE_MAX_ATTEMPTS_PROPERTY);
        if (v == null) {
            String env = System.getenv("APP_AI_NODE_MAX_ATTEMPTS");
            if (env != null && !env.isBlank()) {
                try {
                    v = Long.parseLong(env.trim());
                } catch (NumberFormatException ignored) {
                    v = null;
                }
            }
        }
        return (int) positiveOr(v, DEFAULT_NODE_MAX_ATTEMPTS);
    }

    private static long positiveOr(Long value, long fallback) {
        return value != null && value > 0 ? value : fallback;
    }

    /**
     * 给官方 SDK 用的 base-url：末尾必须自带版本段（SDK 直接拼 {@code /chat/completions}）。
     *
     * <ul>
     *   <li>标准 OpenAI 兼容厂商（如 Agnes）：补 {@code /v1}</li>
     *   <li>已带 {@code /vN} 且 N≠1（如智谱 {@code /api/paas/v4}）：原样保留，避免 1.x 时代「多拼 /v1 导致 404」的老问题</li>
     * </ul>
     */
    public static String versionedBaseUrl(String baseUrl) {
        String use = normalizeBaseUrl(baseUrl);
        if (needsV1Stripping(use)) {
            return use;
        }
        return use.endsWith("/v1") ? use : use + "/v1";
    }

    /** 去掉末尾 {@code /v1} 与斜杠（版本段由 {@link #versionedBaseUrl} 统一决定）。 */
    private static String normalizeBaseUrl(String baseUrl) {
        String use = (baseUrl == null || baseUrl.isBlank()) ? "https://apihub.agnes-ai.com" : baseUrl.trim();
        if (use.endsWith("/v1")) {
            use = use.substring(0, use.length() - 3);
        }
        if (use.endsWith("/")) {
            use = use.substring(0, use.length() - 1);
        }
        return use;
    }

    /** 路径是否以 {@code vN}（N≠1）结尾，即厂商用自己的版本段。 */
    private static boolean needsV1Stripping(String baseUrl) {
        String path = baseUrl;
        int schemeIdx = path.indexOf("://");
        if (schemeIdx >= 0) {
            int slash = path.indexOf('/', schemeIdx + 3);
            path = slash >= 0 ? path.substring(slash) : "";
        }
        if (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        int lastSlash = path.lastIndexOf('/');
        if (lastSlash < 0) {
            return false;
        }
        String last = path.substring(lastSlash + 1);
        return last.matches("v[0-9]+") && !last.equals("v1");
    }

    /** 用默认超时构造 OpenAI 客户端。 */
    public static OpenAIClient openAiClient(String baseUrl, String apiKey) {
        return openAiClient(baseUrl, apiKey,
                Duration.ofSeconds(connectTimeoutSeconds()),
                Duration.ofSeconds(readTimeoutSeconds()));
    }

    /** 用默认超时构造 OpenAI 异步客户端（stream() 路径专用，见类注释「async client 缺陷」）。 */
    public static com.openai.client.OpenAIClientAsync openAiClientAsync(String baseUrl, String apiKey) {
        return openAiClientAsync(baseUrl, apiKey,
                Duration.ofSeconds(connectTimeoutSeconds()),
                Duration.ofSeconds(readTimeoutSeconds()));
    }

    /**
     * 构造 OpenAI 客户端（官方 SDK，OkHttp 传输，带超时与有界重试）。
     *
     * @param baseUrl        必须自带版本段（见类注释）
     * @param apiKey         为空时用占位符，只保证应用能启动（调用时由上游返回 401）
     * @param connectTimeout 连接超时
     * @param readTimeout    读超时
     */
    public static OpenAIClient openAiClient(String baseUrl, String apiKey,
                                           Duration connectTimeout, Duration readTimeout) {
        return new OpenAIClientImpl(clientOptions(baseUrl, apiKey, connectTimeout, readTimeout));
    }

    /**
     * 构造 OpenAI 异步客户端（官方 SDK）。
     *
     * <p><b>为什么必须存在（P0，2026-12-12）</b>：Spring AI 2.0 的 {@code OpenAiChatModel}
     * 的 {@code stream()} 走的是 {@code openAiClientAsync}——若 builder 只注入 blocking
     * client，Spring AI 会从 options **自建默认 async client**，而 options 里没有 baseUrl，
     * 默认回落 {@code https://api.openai.com/v1}：所有流式请求（面试「AI 实时提示」）
     * 实际打到了 OpenAI 官方端点，第三方 key 全部 401，表现为 stream 持续失败而 call 正常。
     * 因此凡 {@code .openAiClient(...)} 必须配对 {@code .openAiClientAsync(...)}。
     *
     * @param baseUrl        必须自带版本段（见类注释）
     * @param apiKey         为空时用占位符，只保证应用能启动（调用时由上游返回 401）
     * @param connectTimeout 连接超时
     * @param readTimeout    读超时
     */
    public static com.openai.client.OpenAIClientAsync openAiClientAsync(String baseUrl, String apiKey,
                                                                        Duration connectTimeout, Duration readTimeout) {
        return new com.openai.client.OpenAIClientAsyncImpl(
                clientOptions(baseUrl, apiKey, connectTimeout, readTimeout));
    }

    /** 统一构建 ClientOptions（同步/异步客户端共用同一套超时、重试与诊断拦截器）。 */
    private static ClientOptions clientOptions(String baseUrl, String apiKey,
                                               Duration connectTimeout, Duration readTimeout) {
        String useApiKey = (apiKey == null || apiKey.isBlank()) ? "sk-placeholder" : apiKey.trim();
        SpringAiOpenAiHttpClient httpClient = SpringAiOpenAiHttpClient.builder()
                .timeout(readTimeout)
                // 401/错误体诊断（S4）：2.0 的传输层是 OkHttp，诊断只能挂在这里
                .interceptor(DIAGNOSTIC)
                .build();
        ClientOptions options = ClientOptions.builder()
                .apiKey(useApiKey)
                .baseUrl(baseUrl)
                .httpClient(httpClient)
                // 节点层最多重试 1 次；退避与换节点由 FallbackChatModel 负责
                .maxRetries(Math.max(0, nodeMaxAttempts() - 1))
                .timeout(Timeout.builder().connect(connectTimeout).read(readTimeout).build())
                .build();
        return options;
    }
}
