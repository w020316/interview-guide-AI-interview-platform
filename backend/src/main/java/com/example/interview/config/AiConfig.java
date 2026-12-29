package com.example.interview.config;

import com.example.interview.ai.AiRateLimiter;
import com.example.interview.ai.FallbackChatModel;
import com.example.interview.util.AiRestClients;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Spring AI ChatClient 配置
 *
 * v1.22.0：聊天模型切换为多厂商降级链（app.ai.chain），v1.113.8 当前链路：
 * 1. Agnes AI · agnes-3.0-flash（主力，免费额度耗尽时冷却跳过）
 * 2. Cloudflare Workers AI · @cf/zai-org/glm-4.7-flash（新增免费高速节点，配置 AI_CF_API_KEY 后启用）
 * 3. 智谱 · glm-4.7-flash（1305 过载时立即降级）
 * 4. 智谱 · glm-4-flash-250414（稳定末位保险）
 * 5. NVIDIA · nemotron-3.5-bolt-e4b（跨厂商最后保险）
 *
 * v1.33.0（P1-03）：为每个提供方显式配置 HTTP 超时——此前未定制任何超时，一旦 AI 网关
 * 建连后挂起，同步调用永久阻塞，AiConcurrencyGuard 的 5 个许可被无限期占住。
 * 读超时（默认 240s）需大于最慢的合法生成（UI 宣称出题 2-3 分钟），
 * 且大于闸门排队超时（30s），保证许可必然在有限时间内释放。
 *
 * 不设置硬编码的岗位默认 system prompt，由各业务 Service 根据岗位动态生成，
 * 避免默认 "Java 后端" 与实际岗位冲突（支持全行业岗位）。
 *
 * 注意：Embedding 不走本链，仍由 spring.ai.openai.*（Agnes，text-embedding-3-small）驱动，
 * 用于知识库 RAG 向量化。
 */
@Configuration
@EnableConfigurationProperties(AiProviderProperties.class)
public class AiConfig {

    private static final Logger log = LoggerFactory.getLogger(AiConfig.class);

    /**
     * 上游响应诊断（S4，2026-12-11）：
     *
     * <p>1.x 时代靠 {@code RestClient} 的 {@code ClientHttpRequestInterceptor} 抓 401 响应体；
     * 2.0 传输层换成官方 OpenAI SDK 内部的 OkHttp，原拦截器已退场，
     * 改为 OkHttp {@code Interceptor}（{@code AiResponseDiagnosticInterceptor}），
     * 由 {@code AiRestClients} 在建客户端时统一挂载——所有 AI 链路（降级链节点、兜底模型、
     * Embedding、用户自持 Key）因此自动获得诊断能力，且不会重复挂载。
     */

    /**
     * 多厂商降级链 ChatModel（主 Bean）
     * - api-key 为空的提供方自动跳过（如未配置 AI_NVIDIA_API_KEY 时跳过该兜底节点）
     * - 标记 @Primary 避免与 spring.ai 自动装配的 OpenAiChatModel（Agnes，Embedding 用）注入歧义
     */
    @Bean
    @Primary
    public ChatModel fallbackChatModel(
            AiProviderProperties props,
            @Value("${app.ai.connect-timeout-seconds:10}") long connectTimeoutSeconds,
            @Value("${app.ai.read-timeout-seconds:240}") long readTimeoutSeconds,
            @Value("${app.ai.rate-limit.enabled:true}") boolean rateLimitEnabled,
            @Value("${app.ai.rate-limit.max-retries:2}") int rateLimitMaxRetries,
            @Value("${app.ai.rate-limit.quota-cooldown-seconds:60}") long quotaCooldownSeconds,
            @Value("${spring.ai.openai.base-url:https://apihub.agnes-ai.com}") String springAiBaseUrl,
            @Value("${spring.ai.openai.api-key:sk-placeholder}") String springAiApiKey,
            @Value("${spring.ai.openai.chat.options.model:agnes-3.0-flash}") String springAiModel,
            com.example.interview.service.UserAiKeyService userAiKeyService) {
        // 同步调用：连接 10s + 读超时兜底，保证闸门许可有限时间内释放。
        // Spring AI 2.0（2026-12-11）：RestClient/WebClient 与 RetryTemplate 已从 ChatModel 构造中移除，
        // 超时、有界重试与诊断拦截器统一由 AiRestClients.openAiClient(...) 在官方 SDK 上设置。
        // 原先为此保留的 RestClient.Builder / WebClient.Builder 入参已无任何使用点，一并删除。


        List<ChatModel> delegates = new ArrayList<>();
        List<String> names = new ArrayList<>();
        // v1.48.0（第六轮 P1）：按厂商端点聚合的 RPM 令牌桶。key 用规范化 base-url，
        // 使同一账户的多个节点（如两个智谱节点）共用一个桶；rateLimitKeys 与 delegates 平行。
        Map<String, Integer> rpmByKey = new java.util.LinkedHashMap<>();
        List<String> rateLimitKeys = new ArrayList<>();
        for (AiProviderProperties.Provider p : props.getChain()) {
            if (p.getBaseUrl() == null || p.getBaseUrl().isBlank()
                    || p.getModel() == null || p.getModel().isBlank()
                    || p.getApiKey() == null || p.getApiKey().isBlank()) {
                continue;
            }
            String nodeBaseUrl = toOpenAiCompatibleBaseUrl(p.getBaseUrl());
            // 同 base-url 多节点取最大 RPM，避免「后一个节点把前一个的额度调低」
            if (p.getRpm() != null && p.getRpm() > 0) {
                rpmByKey.merge(nodeBaseUrl, p.getRpm(), Math::max);
            }
            rateLimitKeys.add(nodeBaseUrl);
            // Spring AI 2.0：baseUrl 必须自带版本段（SDK 直接拼 /chat/completions）；
            // 「多拼 /v1」的老问题从根上消失，VersionPathRewriteInterceptor 不再需要。
            // 关闭厂商思考模式改用 options.extraBody（2.0 原生支持），DisableThinkingInterceptor 退场。
            OpenAiChatOptions.Builder nodeOptions = OpenAiChatOptions.builder()
                    .model(p.getModel())
                    // 2.0 即使注入了预先构造好的 client，Builder.build() 仍会校验 options 里的凭据，
                    // 缺省即抛「At least one credential source must be specified」，故此处必须同步带上
                    .apiKey(() -> p.getApiKey())
                    .temperature(p.getTemperature() == null ? 0.7 : p.getTemperature());
            Map<String, Object> extraBody = new java.util.LinkedHashMap<>();
            if (Boolean.TRUE.equals(p.getThinkingDisabled())) {
                extraBody.put("thinking", Map.of("type", "disabled"));
            }
            if (Boolean.TRUE.equals(p.getResponseJson())) {
                // v1.113.6：强制 JSON mode，避免免费模型在完整 JSON 后再吐多余括号残尾导致解析失败
                extraBody.put("response_format", Map.of("type", "json_object"));
            }
            if (p.getExtraBody() != null && !p.getExtraBody().isEmpty()) {
                extraBody.putAll(p.getExtraBody());
            }
            if (!extraBody.isEmpty()) {
                nodeOptions.extraBody(extraBody);
            }
            OpenAiChatModel model = OpenAiChatModel.builder()
                    .openAiClient(AiRestClients.openAiClient(versionedBaseUrl(p.getBaseUrl()), p.getApiKey(),
                            Duration.ofSeconds(connectTimeoutSeconds), Duration.ofSeconds(readTimeoutSeconds)))
                    // P0（2026-12-12）：stream() 走 openAiClientAsync——不注入时 Spring AI 从 options
                    // 自建默认 async client（options 无 baseUrl，回落 api.openai.com），导致
                    // 「AI 实时提示」所有流式请求打到 OpenAI 官方端点而持续失败。必须配对注入。
                    .openAiClientAsync(AiRestClients.openAiClientAsync(versionedBaseUrl(p.getBaseUrl()), p.getApiKey(),
                            Duration.ofSeconds(connectTimeoutSeconds), Duration.ofSeconds(readTimeoutSeconds)))
                    .options(nodeOptions.build())
                    .build();
            delegates.add(model);
            names.add((p.getName() == null || p.getName().isBlank() ? p.getBaseUrl() : p.getName())
                    + "/" + p.getModel());
        }
        if (delegates.isEmpty()) {
            // P0-01 修复（v1.33.1 / 2026-09-19）：此前此处直接抛 IllegalStateException，导致 **整个 Spring 上下文
            // 启动失败**——不只是 AI 不可用，登录/注册/健康检查等与 AI 完全无关的功能一并不可用。
            // 在 Render 免费层上的表现为：健康检查持续失败 → 实例反复重启 → 站点永远"冷启动"，
            // 与「登录界面加载停滞、认证过程无响应」的现象完全一致。
            //
            // 修正为与类注释一致的行为：链条无可用节点时回退 spring.ai.openai.*（Agnes）构造单节点模型，
            // 保证应用**始终可启动**；该提供方也失败时，由 FallbackChatModel 在调用阶段统一转为
            // BusinessException（全局映射 503 + 可读文案），仅 AI 功能降级。
            log.error("app.ai.chain 未解析出任何可用 AI 提供方（各节点 api-key 均为空），"
                    + "已回退 spring.ai.openai.*（base-url={}, model={}）。"
                    + "请检查 AI_API_KEY / AI_EMBEDDING_* 等环境变量是否注入。", springAiBaseUrl, springAiModel);
            delegates.add(buildSpringAiFallbackModel(springAiBaseUrl, springAiApiKey, springAiModel));
            names.add("spring-ai-openai/" + (springAiModel == null || springAiModel.isBlank()
                    ? "agnes-3.0-flash" : springAiModel.trim()));
            rateLimitKeys.add(normalizeOpenAiBaseUrl(springAiBaseUrl));
        }
        AiRateLimiter rateLimiter = AiRateLimiter.disabled();
        if (rateLimitEnabled && !rpmByKey.isEmpty()) {
            rateLimiter = new AiRateLimiter(rpmByKey);
            log.info("AI 厂商 RPM 令牌桶已启用：{}（账户级限流 1302/429 最多退避重试 {} 次）",
                    rpmByKey, Math.max(0, rateLimitMaxRetries));
        }
        // 第四批（竞品清单 #15）：包一层「按用户路由」的 ChatModel —— 配置了自持 Key 的用户
        // 走其自有 OpenAI 兼容端点（消耗其自身额度），其余回落平台降级链。
        // 集成点唯一：ChatClient 构建在本 Bean 之上，所有 AI 功能（Agent/求职信/故事库/定制简历/
        // 岗位分类）自动生效。**路由异常一律回落平台模型**，本包装层不能成为 AI 的故障点。
        return new com.example.interview.ai.SelfKeyAwareChatModel(
                new FallbackChatModel(delegates, names, rateLimitKeys, rateLimiter,
                        Thread::sleep, Math.max(0, rateLimitMaxRetries),
                        Math.max(0L, quotaCooldownSeconds) * 1000L, System::currentTimeMillis),
                userAiKeyService);
    }

    /**
     * 构造 spring.ai.openai.* 兜底模型（降级链为空时使用）。
     *
     * <p>与 {@link #openAiEmbeddingModel} 一致：base-url 统一经
     * {@link #versionedBaseUrl(String)} 补/保留版本段（2.0 的 SDK 直接拼 {@code /chat/completions}）。
     * api-key 缺失时使用占位符——只保证应用可启动，调用时由 AI 提供方返回 401 并转为友好文案。
     */
    private OpenAiChatModel buildSpringAiFallbackModel(String baseUrl, String apiKey, String model) {
        String useBaseUrl = normalizeOpenAiBaseUrl(baseUrl);
        String useApiKey = (apiKey == null || apiKey.isBlank()) ? "sk-placeholder" : apiKey.trim();
        String useModel = (model == null || model.isBlank()) ? "agnes-3.0-flash" : model.trim();

        // Spring AI 2.0：构造方式与降级链节点一致，超时/重试由 AiRestClients 统一设置
        return OpenAiChatModel.builder()
                .openAiClient(AiRestClients.openAiClient(versionedBaseUrl(useBaseUrl), useApiKey))
                // P0（2026-12-12）：stream() 必须配对注入 async client，否则回落 api.openai.com
                .openAiClientAsync(AiRestClients.openAiClientAsync(versionedBaseUrl(useBaseUrl), useApiKey))
                .options(OpenAiChatOptions.builder().model(useModel).temperature(0.7)
                        .apiKey(() -> useApiKey).build())
                .build();
    }

    /**
     * 给官方 SDK 用的 base-url：必须在末尾自带版本段。
     *
     * <p>官方 SDK 直接拼 {@code /chat/completions}，不再像 1.x 的 {@code OpenAiApi} 那样硬编码 {@code /v1}。
     * 因此：标准 OpenAI 兼容厂商补 {@code /v1}；已经是 {@code /vN}（N≠1，如智谱 {@code /api/paas/v4}）的原样保留。
     * 1.x 时代「智谱被多拼一层 /v1 导致 404」的路径重写补丁因此彻底退场。
     */
    static String versionedBaseUrl(String baseUrl) {
        return AiRestClients.versionedBaseUrl(baseUrl);
    }

    /**
     * 把任意厂商的 OpenAI 兼容 base-url 规范化，供**限流 key** 使用（同账户多节点共用一个令牌桶）。
     *
     * <p>P0-05 背景（2026-09-20）：1.x 的 {@code OpenAiApi} 内部**硬编码**拼接
     * {@code /v1/chat/completions}，因此智谱 {@code /api/paas/v4} 会被拼成
     * {@code /api/paas/v4/v1/chat/completions} 而必然 404，历史上靠路径重写拦截器绕过。
     * 2.0 改为「base-url 自带版本段」（见 {@link #versionedBaseUrl(String)}），该补丁已删除；
     * 本方法只剩「去掉误带的 /v1 与尾斜杠」这一职责，用于生成稳定的限流 key。
     */
    static String toOpenAiCompatibleBaseUrl(String baseUrl) {
        return normalizeOpenAiBaseUrl(baseUrl);
    }

    /**
     * 判断该 base-url 是否需要剥掉 Spring AI 多拼的 {@code /v1}。
     *
     * <p>特征：路径以 {@code /vN}（N 为数字且 N≠1）结尾，说明厂商用自己的版本号，
     * Spring AI 追加的 {@code /v1} 会导致 404。
     *
     * <p>例：{@code https://open.bigmodel.cn/api/paas/v4} → true（需重写）
     *        {@code https://apihub.agnes-ai.com} → false（标准 OpenAI 协议）
     */
    static boolean needsV1Stripping(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return false;
        }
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
        // 形如 v4 / v2 / v3；v1 是标准 OpenAI 版本段，无需重写
        return last.matches("v[0-9]+") && !last.equals("v1");
    }

    /**
     * 规范化 OpenAI 兼容 base-url（Agnes 等标准 OpenAI 协议厂商）。
     *
     * <p>配置值若误带 {@code /v1} 后缀会与 {@link #versionedBaseUrl(String)} 的补全逻辑叠加，
     * 产生 {@code /v1/v1/...} 404，此处统一剥离末尾 {@code /v1} 与尾斜杠。
     *
     * <p>注意：智谱 {@code /api/paas/v4} 这类**非 v1 版本段**不走剥离逻辑（它本来就需要保留 v4）。
     */
    static String normalizeOpenAiBaseUrl(String baseUrl) {
        String useBaseUrl = (baseUrl == null || baseUrl.isBlank())
                ? "https://apihub.agnes-ai.com" : baseUrl.trim();
        if (useBaseUrl.endsWith("/v1")) {
            useBaseUrl = useBaseUrl.substring(0, useBaseUrl.length() - 3);
        }
        if (useBaseUrl.endsWith("/")) {
            useBaseUrl = useBaseUrl.substring(0, useBaseUrl.length() - 1);
        }
        return useBaseUrl;
    }

    @Bean
    public ChatClient chatClient(ChatModel fallbackChatModel) {
        return ChatClient.builder(fallbackChatModel).build();
    }

    /**
     * P0-02 后续（2026-09-19）：显式装配 Embedding 模型，覆盖 spring.ai 自动装配。
     * 问题：自动装配的 OpenAiEmbeddingModel 使用默认 RestClient（无超时）+ 默认重试模板
     * （指数退避 10 次，累计约 5 分钟），embedding 端点不可用时知识导入请求挂起约 5 分钟
     * 才失败，期间占用请求线程与 AI 闸门许可。
     * 修复：连接 10s + 读 60s 显式超时，最多重试 1 次（间隔 0.5s），快速失败后由
     * RagSearchService 转为「AI 服务暂时不可用」业务文案（U1）。
     */
    @Bean
    public OpenAiEmbeddingModel openAiEmbeddingModel(
            @Value("${spring.ai.openai.api-key}") String apiKey,
            @Value("${spring.ai.openai.base-url}") String baseUrl,
            @Value("${spring.ai.openai.embedding.options.model:text-embedding-3-small}") String embeddingModel,
            @Value("${app.ai.embedding.base-url:}") String embeddingBaseUrlOverride,
            @Value("${app.ai.embedding.api-key:}") String embeddingApiKeyOverride,
            @Value("${spring.ai.vectorstore.pgvector.dimensions:1536}") int embeddingDimensions) {
        // P2-06 后续（2026-09-19）：embedding 提供方可插拔——Agnes 已下线全部 embedding 模型，
        // 通过 AI_EMBEDDING_BASE_URL / AI_EMBEDDING_API_KEY 指向第三方（如硅基流动 bge-m3），
        // 未配置时回退 spring.ai.openai.*（保持向后兼容）
        boolean override = embeddingBaseUrlOverride != null && !embeddingBaseUrlOverride.isBlank()
                && embeddingApiKeyOverride != null && !embeddingApiKeyOverride.isBlank();
        String useBaseUrl = override ? normalizeOpenAiBaseUrl(embeddingBaseUrlOverride) : normalizeOpenAiBaseUrl(baseUrl);
        String useApiKey = override ? embeddingApiKeyOverride : apiKey;

        // P1-01 后续（2026-09-19）：Embedding 配置一致性体检（只告警，不阻断启动）。
        // 典型误配：只改了 AI_EMBEDDING_BASE_URL/API_KEY，忘记同步 AI_EMBEDDING_DIMENSIONS，
        // 使 pgvector 列维度（默认 1536）与实际输出维度（如 bge-m3 = 1024）不一致，
        // 表现为「知识库导入 500 · 向量维度不匹配」，而启动日志看不出任何线索。
        if (override) {
            log.info("Embedding 使用第三方提供方：baseUrl={}, model={}, dimensions={}",
                    useBaseUrl, embeddingModel, embeddingDimensions);
            if (embeddingDimensions == 1536 && !embeddingModel.contains("text-embedding-3")) {
                log.warn("Embedding 维度可能不匹配：模型 {} 通常不是 1536 维，但 "
                        + "spring.ai.vectorstore.pgvector.dimensions={}。"
                        + "请同步设置 AI_EMBEDDING_DIMENSIONS（如 bge-m3 为 1024）并按该维度重建向量表，"
                        + "否则知识导入会因维度不一致失败。", embeddingModel, embeddingDimensions);
            }
        } else {
            log.info("Embedding 使用默认 spring.ai.openai.* 提供方：baseUrl={}, model={}, dimensions={}",
                    useBaseUrl, embeddingModel, embeddingDimensions);
        }

        // Spring AI 2.0：Embedding 同样走官方 SDK 客户端；版本段由 versionedBaseUrl 直接算进 baseUrl，
        // 「非 v1 厂商被多拼 /v1」的问题从根上消失，不再需要 VersionPathRewriteInterceptor。
        // P2-09（2026-09-20）：维度透传保留——embeddingDimensions<=0 时不设置，避免个别提供方拒绝该参数。
        OpenAiEmbeddingOptions.Builder embeddingOptionsBuilder =
                OpenAiEmbeddingOptions.builder().model(embeddingModel);
        if (embeddingDimensions > 0) {
            embeddingOptionsBuilder.dimensions(embeddingDimensions);
        }
        return OpenAiEmbeddingModel.builder()
                .openAiClient(AiRestClients.openAiClient(versionedBaseUrl(useBaseUrl), useApiKey))
                .metadataMode(org.springframework.ai.document.MetadataMode.EMBED)
                .options(embeddingOptionsBuilder.build())
                .build();
    }
}
