package com.example.interview.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("自持 AI Key 测试连接：参数预检与中文错误归因")
class UserAiKeyTestCallTest {

    @Test
    @DisplayName("friendlyTestError 覆盖 401/403/404/429/超时/连接失败/其他七类")
    void friendlyErrorsMapped() {
        assertThat(UserAiKeyService.friendlyTestError("401 Unauthorized")).contains("API Key 无效");
        assertThat(UserAiKeyService.friendlyTestError("invalid_api_key")).contains("API Key 无效");
        assertThat(UserAiKeyService.friendlyTestError("403 Forbidden")).contains("无权访问");
        assertThat(UserAiKeyService.friendlyTestError("model not found 404")).contains("不存在");
        assertThat(UserAiKeyService.friendlyTestError("429 rate limit")).contains("限流");
        assertThat(UserAiKeyService.friendlyTestError("Read timed out")).contains("超时");
        assertThat(UserAiKeyService.friendlyTestError("Connection refused")).contains("无法连接");
        assertThat(UserAiKeyService.friendlyTestError("custom biz error")).isEqualTo("custom biz error");
        assertThat(UserAiKeyService.friendlyTestError(null)).isEqualTo("");
    }

    @Test
    @DisplayName("testCall 预检：全空无已存配置 → 抛参数异常；短 key / http 地址 → ok:false 不发真实网络请求")
    void testCallPreValidation() {
        var repo = org.mockito.Mockito.mock(com.example.interview.repository.UserAiSettingRepository.class);
        org.mockito.Mockito.when(repo.findById(org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(java.util.Optional.empty());
        UserAiKeyService svc = new UserAiKeyService(repo, null);
        assertThatThrownBy(() -> svc.testCall("u1", null, null, null))
                .isInstanceOf(IllegalArgumentException.class);

        Map<String, Object> r1 = svc.testCall("u1", "short", "https://api.example.com/v1", "m1");
        assertThat(r1.get("ok")).isEqualTo(false);
        assertThat(String.valueOf(r1.get("message"))).contains("至少");

        Map<String, Object> r2 = svc.testCall("u1", "k".repeat(24), "http://api.example.com/v1", "m1");
        assertThat(r2.get("ok")).isEqualTo(false);
        assertThat(String.valueOf(r2.get("message"))).contains("https://");
    }
}
