package com.example.interview.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AiRestClients 的配置契约（Spring AI 2.0 适配版）。
 *
 * <p>1.x 时代这里验证「RestClient 读超时会让黑洞地址快速失败」；2.0 传输层换成官方 SDK 的 OkHttp，
 * 超时改由 {@code ClientOptions.timeout(...)} 生效，原来的 RestClient 断言已不适用。
 * 现在守住两件真正容易回归的事：
 * <ol>
 *   <li>超时/重试的系统属性可覆盖、非法值回落默认（与平台链同口径）；</li>
 *   <li>baseUrl 的版本段拼接规则（标准厂商补 {@code /v1}，智谱这类 {@code /vN} 原样保留）。</li>
 * </ol>
 */
@DisplayName("AiRestClients 配置契约（超时 + baseUrl 版本段）")
class AiRestClientsTest {

    private static final String CONNECT_PROP = "app.ai.self-key.connect-timeout-seconds";
    private static final String READ_PROP = "app.ai.self-key.read-timeout-seconds";

    @Test
    @DisplayName("默认超时：连接 10s / 读 60s（与平台链 AiConfig 同口径）")
    void defaults() {
        System.clearProperty(CONNECT_PROP);
        System.clearProperty(READ_PROP);

        assertThat(AiRestClients.connectTimeoutSeconds()).isEqualTo(10L);
        assertThat(AiRestClients.readTimeoutSeconds()).isEqualTo(60L);
    }

    @Test
    @DisplayName("系统属性可覆盖，非法值回落默认")
    void overridable() {
        System.setProperty(CONNECT_PROP, "3");
        System.setProperty(READ_PROP, "0");     // 非法（<=0）→ 回落默认 60
        try {
            assertThat(AiRestClients.connectTimeoutSeconds()).isEqualTo(3L);
            assertThat(AiRestClients.readTimeoutSeconds()).isEqualTo(60L);
        } finally {
            System.clearProperty(CONNECT_PROP);
            System.clearProperty(READ_PROP);
        }
    }

    @Test
    @DisplayName("节点层默认不做 SDK 隐式重试（v1.113.5：避免单节点超时翻倍饿死后续降级节点）")
    void nodeMaxAttemptsDefaultsToOneAttempt() {
        String prev = System.getProperty("app.ai.node-max-attempts");
        System.clearProperty("app.ai.node-max-attempts");
        try {
            assertThat(AiRestClients.nodeMaxAttempts()).isEqualTo(1);
            System.setProperty("app.ai.node-max-attempts", "2");
            assertThat(AiRestClients.nodeMaxAttempts()).isEqualTo(2);
        } finally {
            if (prev != null) {
                System.setProperty("app.ai.node-max-attempts", prev);
            } else {
                System.clearProperty("app.ai.node-max-attempts");
            }
        }
    }

    @Test
    @DisplayName("标准 OpenAI 兼容厂商：baseUrl 补 /v1")
    void versionedBaseUrl_appendsV1ForStandardProvider() {
        assertThat(AiRestClients.versionedBaseUrl("https://apihub.agnes-ai.com"))
                .isEqualTo("https://apihub.agnes-ai.com/v1");
        // 重复的 /v1 不会被叠加成 /v1/v1
        assertThat(AiRestClients.versionedBaseUrl("https://apihub.agnes-ai.com/v1"))
                .isEqualTo("https://apihub.agnes-ai.com/v1");
    }

    @Test
    @DisplayName("非 v1 版本段厂商（智谱 /api/paas/v4）：原样保留，不补 /v1")
    void versionedBaseUrl_keepsVendorVersionSegment() {
        assertThat(AiRestClients.versionedBaseUrl("https://open.bigmodel.cn/api/paas/v4"))
                .isEqualTo("https://open.bigmodel.cn/api/paas/v4");
    }

    @Test
    @DisplayName("空值回落默认厂商地址并补版本段")
    void versionedBaseUrl_blankFallsBackToDefault() {
        assertThat(AiRestClients.versionedBaseUrl(null))
                .isEqualTo("https://apihub.agnes-ai.com/v1");
        assertThat(AiRestClients.versionedBaseUrl("  "))
                .isEqualTo("https://apihub.agnes-ai.com/v1");
    }
}
