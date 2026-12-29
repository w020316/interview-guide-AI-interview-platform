package com.example.interview.service;

import com.example.interview.service.job.SourceErrorFormatter;
import com.example.interview.util.TestAccountMatcher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SourceErrorAndTestMatcherTest {

    @Test
    @DisplayName("P3-10：各类上游异常映射为运营可读文案，不暴露内部域名、异常类名或配置键")
    void sourceErrorFormatterMappings() {
        assertThat(SourceErrorFormatter.toReadable(
                "I/O error on GET request for \"https://svc.eleduck.com/api/v1/posts\": Connection refused (connect failed)"))
                .contains("上游服务暂时连接失败").doesNotContain("eleduck").doesNotContain("svc.");
        assertThat(SourceErrorFormatter.toReadable("SocketTimeoutException: Read timed out"))
                .contains("响应超时");
        assertThat(SourceErrorFormatter.toReadable("429 Too Many Requests"))
                .contains("429");
        assertThat(SourceErrorFormatter.toReadable("HTTP 403 Forbidden"))
                .contains("拒绝访问");
        assertThat(SourceErrorFormatter.toReadable("404 Not Found"))
                .contains("404");
        assertThat(SourceErrorFormatter.toReadable("入库失败：duplicate key"))
                .contains("入库异常");
        assertThat(SourceErrorFormatter.toReadable("org.springframework.web.client.UnknownThing at line 1"))
                .contains("自动重试").doesNotContain("springframework");
        assertThat(SourceErrorFormatter.toReadable(null)).contains("自动重试");
    }

    @Test
    @DisplayName("P3-11：测试账号前缀识别覆盖 QA 实测账号，不误伤真实账号")
    void testAccountMatcherPrefixes() {
        assertThat(TestAccountMatcher.isTestUsername("uxaudit_20261229")).isTrue();
        assertThat(TestAccountMatcher.isTestUsername("qa_audit_20261229")).isTrue();
        assertThat(TestAccountMatcher.isTestUsername("qa_offergo_test_20261229")).isTrue();
        assertThat(TestAccountMatcher.isTestUsername("e2e_probe_1228b")).isTrue();
        assertThat(TestAccountMatcher.isTestUsername("audit_probe_1228")).isTrue();
        assertThat(TestAccountMatcher.isTestUsername("testuser_20261218")).isTrue();
        assertThat(TestAccountMatcher.isTestUsername("diagtest133730")).isTrue();
        assertThat(TestAccountMatcher.isTestUsername("小吴同学")).isFalse();
        assertThat(TestAccountMatcher.isTestUsername(null)).isFalse();
    }
}
