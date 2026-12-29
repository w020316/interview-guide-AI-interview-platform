package com.example.interview.service;

import com.example.interview.common.GlobalExceptionHandler;
import com.example.interview.common.Result;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("GitHub OAuth 异常分类与处理指引")
class OAuthFailureReasonTest {

    @Test
    @DisplayName("按消息自动归类：state 过期 / state 无效 / 账号冲突 / 授权码 / 未配置 / 网络异常")
    void inferReasons() {
        var E = GithubOAuthService.OAuthExchangeException.class;
        assertThat(new GithubOAuthService.OAuthExchangeException("state 已过期，请重新发起登录").getReason())
                .isEqualTo(GithubOAuthService.OAuthFailReason.STATE_EXPIRED);
        assertThat(new GithubOAuthService.OAuthExchangeException("state 无效或已使用").getReason())
                .isEqualTo(GithubOAuthService.OAuthFailReason.STATE_INVALID);
        assertThat(new GithubOAuthService.OAuthExchangeException("该 GitHub 账号已绑定其他用户").getReason())
                .isEqualTo(GithubOAuthService.OAuthFailReason.ACCOUNT_CONFLICT);
        assertThat(new GithubOAuthService.OAuthExchangeException("GitHub 授权码无效或已过期").getReason())
                .isEqualTo(GithubOAuthService.OAuthFailReason.CODE_INVALID);
        assertThat(new GithubOAuthService.OAuthExchangeException("GitHub 登录未配置").getReason())
                .isEqualTo(GithubOAuthService.OAuthFailReason.DISABLED);
        assertThat(new GithubOAuthService.OAuthExchangeException("网络异常，请稍后重试").getReason())
                .isEqualTo(GithubOAuthService.OAuthFailReason.UPSTREAM_ERROR);
    }

    @Test
    @DisplayName("7 类 hint 均给出具体可执行指引；全局异常处理器返回 reason + hint 到 data")
    @SuppressWarnings("unchecked")
    void hintsAndGlobalHandlerPayload() {
        var types = GithubOAuthService.OAuthFailReason.values();
        for (var t : types) {
            var ex = new GithubOAuthService.OAuthExchangeException("测试失败", t);
            assertThat(ex.getReason()).isEqualTo(t);
            assertThat(ex.hint()).hasSizeGreaterThan(10);
        }
        var ex = new GithubOAuthService.OAuthExchangeException("该邮箱已绑定其他 GitHub 账号");
        Result<Map<String, Object>> r = new GlobalExceptionHandler().handleOAuthExchange(ex);
        assertThat(r.code()).isEqualTo(400);
        assertThat(r.data().get("reason")).isEqualTo("ACCOUNT_CONFLICT");
        assertThat(String.valueOf(r.data().get("hint"))).contains("个人中心");
    }
}
