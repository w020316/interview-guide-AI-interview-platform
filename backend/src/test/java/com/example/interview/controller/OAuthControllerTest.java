package com.example.interview.controller;

import com.example.interview.entity.UserEntity;
import com.example.interview.interceptor.RateLimitInterceptor;
import com.example.interview.security.JwtUtil;
import com.example.interview.service.GithubOAuthService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GitHub OAuth 端点契约测试（v1.105.x，缺失功能 #3）。
 *
 * <p>网络层（code 换 token）在 service 层与真实 GitHub 交互，不在切片里测；
 * 这里锁住：enabled 分流、成功签发 token 与登录态一致、限流/校验分支。
 */
@WebMvcTest(controllers = OAuthController.class,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration")
@DisplayName("GitHub OAuth 登录端点（v1.105.x #3）")
class OAuthControllerTest {

    private static final String USER_ID = "1";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean private GithubOAuthService githubOAuthService;
    @MockitoBean private JwtUtil jwtUtil;
    @MockitoBean private RateLimitInterceptor rateLimitInterceptor;

    @BeforeEach
    void setUp() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(USER_ID, null, List.of()));
        when(rateLimitInterceptor.preHandle(any(), any(), any())).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("未配置 → enabled:false 且无 authorizeUrl（前端隐藏入口）")
    void url_disabled_returnsEnabledFalse() throws Exception {
        when(githubOAuthService.enabled()).thenReturn(false);

        mockMvc.perform(get("/api/auth/oauth/github/url"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.authorizeUrl").doesNotExist());

        verify(githubOAuthService, never()).issueState();
    }

    @Test
    @DisplayName("已配置 → enabled:true + authorizeUrl")
    void url_enabled_returnsAuthorizeUrl() throws Exception {
        when(githubOAuthService.enabled()).thenReturn(true);
        when(githubOAuthService.issueState()).thenReturn("st123");
        when(githubOAuthService.buildAuthorizeUrl("st123"))
                .thenReturn("https://github.com/login/oauth/authorize?client_id=cid&state=st123");

        mockMvc.perform(get("/api/auth/oauth/github/url"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true))
                .andExpect(jsonPath("$.data.authorizeUrl").value(
                        "https://github.com/login/oauth/authorize?client_id=cid&state=st123"));
    }

    @Test
    @DisplayName("未配置时回调 → 400「未配置」，不触达 service")
    void callback_disabled_returns400() throws Exception {
        when(githubOAuthService.enabled()).thenReturn(false);

        mockMvc.perform(post("/api/auth/oauth/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"c\",\"state\":\"s\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(githubOAuthService, never()).exchange(any());
    }

    @Test
    @DisplayName("合法回调 → 签发平台 JWT，返回 token+username")
    void callback_ok_issuesPlatformJwt() throws Exception {
        when(githubOAuthService.enabled()).thenReturn(true);
        UserEntity user = UserEntity.builder().id(7L).username("gh-user").build();
        when(githubOAuthService.exchange("abc123")).thenReturn(
                new GithubOAuthService.GithubProfile("10001", "gh-user", "a@x.com"));
        when(githubOAuthService.findOrCreateUser(any(GithubOAuthService.GithubProfile.class)))
                .thenReturn(user);
        when(jwtUtil.generateToken("7", "gh-user", 1)).thenReturn("platform.jwt.token");

        mockMvc.perform(post("/api/auth/oauth/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"abc123\",\"state\":\"st\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.token").value("platform.jwt.token"))
                .andExpect(jsonPath("$.data.username").value("gh-user"));

        verify(githubOAuthService).consumeState("st");
    }

    @Test
    @DisplayName("state 无效（service 抛 OAuthExchangeException）→ 400，不签发 token")
    void callback_badState_returns400() throws Exception {
        when(githubOAuthService.enabled()).thenReturn(true);
        org.mockito.Mockito.doThrow(new GithubOAuthService.OAuthExchangeException("state 无效或已使用"))
                .when(githubOAuthService).consumeState("stale");

        mockMvc.perform(post("/api/auth/oauth/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"c\",\"state\":\"stale\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("state")));
    }

    @Test
    @DisplayName("code 换 token 失败（网络/无效码）→ 400 带上游原因摘要")
    void callback_exchangeFails_returns400() throws Exception {
        when(githubOAuthService.enabled()).thenReturn(true);
        when(githubOAuthService.exchange(eq("bad-code")))
                .thenThrow(new GithubOAuthService.OAuthExchangeException("GitHub 授权码无效或已过期"));

        mockMvc.perform(post("/api/auth/oauth/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"bad-code\",\"state\":\"st\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("授权码")));
    }

    @Test
    @DisplayName("code 或 state 缺失 → 400（控制器参数门卫，不打 service）")
    void callback_missingParams_returns400() throws Exception {
        when(githubOAuthService.enabled()).thenReturn(true);

        mockMvc.perform(post("/api/auth/oauth/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"state\":\"st\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.data.reason").value("STATE_INVALID"));

        mockMvc.perform(post("/api/auth/oauth/github")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"c\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.data.reason").value("STATE_INVALID"));

        verify(githubOAuthService, never()).consumeState(any());
        verify(githubOAuthService, never()).exchange(any());
    }
}
