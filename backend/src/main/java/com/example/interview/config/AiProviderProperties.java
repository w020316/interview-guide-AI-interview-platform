package com.example.interview.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * AI 模型降级链配置（app.ai.*）
 *
 * v1.22.0 起聊天模型切换为多厂商降级链，当前链路：
 * 1. Agnes AI · agnes-3.0-flash（主力）
 * 2. NVIDIA · nvidia/nemotron-3.5-bolt-e4b（跨厂商兜底）
 * 3. 智谱 · glm-4.7-flash（质量优先尝试，1305 时自动降级）
 * 4. 智谱 · glm-4-flash-250414（稳定末位保险）
 *
 * 链条中 api-key 为空的提供方会被跳过（如未配置 AI_NVIDIA_API_KEY 时跳过 NVIDIA 节点）。
 * Embedding 仍走 spring.ai.openai.*（Agnes，text-embedding-3-small），不受本链影响。
 */
@ConfigurationProperties(prefix = "app.ai")
public class AiProviderProperties {

    /** 降级链，按顺序尝试 */
    private List<Provider> chain = new ArrayList<>();

    public List<Provider> getChain() {
        return chain;
    }

    public void setChain(List<Provider> chain) {
        this.chain = chain;
    }

    public static class Provider {

        /** OpenAI 兼容协议 Base URL（不带 /v1 后缀，Spring AI 自动拼接） */
        private String baseUrl;

        /** API Key，为空则跳过该提供方 */
        private String apiKey;

        /** 模型名 */
        private String model;

        /** 默认温度（业务 Service 可覆盖） */
        private Double temperature = 0.7;

        /** 提供方名称（用于日志） */
        private String name;

        /**
         * 该厂商的每分钟请求上限（RPM）。0 或 null 表示不限制（只走并发闸门）。
         *
         * <p>v1.48.0（第六轮 P1）新增：与 {@code AiConcurrencyGuard} 的 Semaphore 叠加，
         * 按厂商端点聚合成令牌桶。实测 Agnes 免费档 20 RPM、NVIDIA 40 RPM，
         * 默认对二者留余量分别设为 15 / 30；智谱限流以并发为核心，默认不限 RPM。
         *
         * <p>同一 base-url 的多个节点（如两个智谱节点）**共用**一个桶——账户级配额本就共享。
         */
        private Integer rpm;

        public Integer getRpm() {
            return rpm;
        }

        public void setRpm(Integer rpm) {
            this.rpm = rpm;
        }

        /**
         * 是否在请求体中显式关闭「思考模式」（{@code thinking:{"type":"disabled"}}）。
         *
         * <p><b>为什么需要（2026-09-26 线上实测）</b>：智谱 GLM 系列默认开启思考模式，
         * {@code reasoning_content} 会吃光输出预算，导致**HTTP 200 但正文为空**
         * （实测 {@code glm-4.7-flash}：{@code content=0}、{@code reasoning_content=358}、
         * {@code finish_reason=length}）。本项目 {@code FallbackChatModel} 会把「空正文」
         * 判为该节点不可用并继续降级，于是**兜底节点每次都被静默跳过**，
        * 跨厂商容灾退化为单点，且每次主模型故障都要白撞一次（多 4.25s 与一次免费额度）。
         *
         * <p>实测关闭思考后的效果（同一问题）：{@code glm-4.7-flash} 由 4.25s/空内容
         * 变为 **1.38s/正常内容**；另外三个智谱免费模型也都接受该字段且返回正常内容，
         * 因此可以安全地对整个智谱厂商统一开启。
         *
         * <p>缺省为 {@code null}（不下发该字段）——不改变任何现有厂商的请求体。
         */
        private Boolean thinkingDisabled;

        /**
         * 是否强制 JSON 输出模式（请求体下发 {@code response_format:{"type":"json_object"}}）。
         *
         * <p>v1.113.6 新增：智谱 glm-4-flash-250414 在普通模式下偶发输出「合法 JSON 后再跟一段
         * 多余括号残尾」或括号不闭合，开启 JSON mode 后实测 4/4 严格合法。仅对明确支持该参数的
         * OpenAI 兼容节点开启；缺省 null 不影响其他厂商。
         */
        private Boolean responseJson;

        /**
         * 任意自定义请求体字段（合并进官方 SDK 的 extraBody，v1.113.8 新增）。
         *
         * <p>典型场景：Cloudflare Workers AI 托管的 GLM-4.7-Flash 只认
         * {@code chat_template_kwargs.enable_thinking=false} 来关闭思考（不认智谱原生
         * 的 {@code thinking:{type:disabled}}）。通过该通用配置即可接入，无需改 Java 代码。
         * 键名含下划线时建议在 YAML 用方括号写法 {@code "[chat_template_kwargs]"} 防绑定改名。
         */
        private java.util.Map<String, Object> extraBody;

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public Double getTemperature() {
            return temperature;
        }

        public void setTemperature(Double temperature) {
            this.temperature = temperature;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public Boolean getThinkingDisabled() {
            return thinkingDisabled;
        }

        public void setThinkingDisabled(Boolean thinkingDisabled) {
            this.thinkingDisabled = thinkingDisabled;
        }

        public Boolean getResponseJson() {
            return responseJson;
        }

        public void setResponseJson(Boolean responseJson) {
            this.responseJson = responseJson;
        }

        public java.util.Map<String, Object> getExtraBody() {
            return extraBody;
        }

        public void setExtraBody(java.util.Map<String, Object> extraBody) {
            this.extraBody = extraBody;
        }
    }
}
