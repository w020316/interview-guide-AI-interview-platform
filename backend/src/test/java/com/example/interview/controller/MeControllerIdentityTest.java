package com.example.interview.controller;

import com.example.interview.common.BusinessException;
import com.example.interview.entity.NotificationPreferenceEntity;
import com.example.interview.entity.UserEntity;
import com.example.interview.interceptor.RateLimitInterceptor;
import com.example.interview.repository.UserRepository;
import com.example.interview.security.JwtUtil;
import com.example.interview.service.BackupService;
import com.example.interview.service.GithubOAuthService;
import com.example.interview.service.MailService;
import com.example.interview.service.NotificationPreferenceService;
import com.example.interview.service.PasswordResetCodeService;
import com.example.interview.service.UserAiKeyService;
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
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = MeController.class,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration")
@DisplayName("MeController 身份绑定/邮箱验证/通知偏好测试（M-04/05/06）")
class MeControllerIdentityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean private BackupService backupService;
    @MockitoBean private UserAiKeyService userAiKeyService;
    @MockitoBean private JwtUtil jwtUtil;
    @MockitoBean private RateLimitInterceptor rateLimitInterceptor;
    @MockitoBean private UserRepository userRepository;
    @MockitoBean private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;
    @MockitoBean private GithubOAuthService githubOAuthService;
    @MockitoBean private MailService mailService;
    @MockitoBean private PasswordResetCodeService resetCodeService;
    @MockitoBean private NotificationPreferenceService notificationPreferenceService;
    @MockitoBean private com.example.interview.service.AccountDeletionService accountDeletionService;
    @MockitoBean private com.example.interview.service.AutoBackupService autoBackupService;

    @BeforeEach
    void setUp() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("1", null, List.of()));
        when(rateLimitInterceptor.preHandle(any(), any(), any())).thenReturn(true);
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("GET /api/me/identity 返回邮箱与 GitHub 绑定状态")
    void identity() throws Exception {
        when(userRepository.findById(1L)).thenReturn(Optional.of(UserEntity.builder()
                .id(1L).username("alice").email("alice@example.com")
                .emailVerified(true).githubId("12345").githubOnly(false).build()));
        when(githubOAuthService.enabled()).thenReturn(true);
        when(mailService.enabled()).thenReturn(true);

        mockMvc.perform(get("/api/me/identity"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.emailVerified").value(true))
                .andExpect(jsonPath("$.data.githubBound").value(true))
                .andExpect(jsonPath("$.data.githubOnly").value(false))
                .andExpect(jsonPath("$.data.mailEnabled").value(true));
    }

    @Test
    @DisplayName("GitHub 绑定授权地址与解绑")
    void githubBindAndUnbind() throws Exception {
        when(githubOAuthService.enabled()).thenReturn(true);
        when(githubOAuthService.issueBindState("1")).thenReturn("state-1");
        when(githubOAuthService.buildAuthorizeUrl("state-1")).thenReturn("https://github.com/login/oauth/authorize?state=state-1");

        mockMvc.perform(get("/api/me/oauth/github/bind-url"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.authorizeUrl").value("https://github.com/login/oauth/authorize?state=state-1"));

        mockMvc.perform(delete("/api/me/oauth/github"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.githubBound").value(false));
        verify(githubOAuthService).unbindCurrentUser("1");
    }

    @Test
    @DisplayName("解绑被 OAuth-only 守卫拒绝时透传 400 文案")
    void unbindRejected() throws Exception {
        when(githubOAuthService.enabled()).thenReturn(true);
        doThrow(new BusinessException(400, "请先设置密码后再解绑"))
                .when(githubOAuthService).unbindCurrentUser("1");
        mockMvc.perform(delete("/api/me/oauth/github"))
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("请先设置密码后再解绑"));
    }

    @Test
    @DisplayName("邮箱验证码发送与核验换绑")
    void emailCodeAndVerify() throws Exception {
        when(mailService.enabled()).thenReturn(true);
        when(userRepository.findByEmail("new@example.com")).thenReturn(Optional.empty());
        when(resetCodeService.issue("email:1")).thenReturn(true);
        when(resetCodeService.peek("email:1")).thenReturn("123456");

        mockMvc.perform(post("/api/me/email/code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@example.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sent").value(true));
        verify(mailService).sendVerificationCode("new@example.com", "123456");

        when(resetCodeService.verify("email:1", "123456")).thenReturn(true);
        when(userRepository.findById(1L)).thenReturn(Optional.of(UserEntity.builder().id(1L).username("alice").build()));
        mockMvc.perform(post("/api/me/email/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"new@example.com\",\"code\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.emailVerified").value(true));
    }

    @Test
    @DisplayName("通知偏好 GET/PUT 与非法天数 400")
    void notificationPreferences() throws Exception {
        var pref = NotificationPreferenceEntity.builder()
                .userId("1").inAppEnabled(true).deadlineReminder(true).deadlineDays(10)
                .eventReminder(true).applicationReminder(true).dndEnabled(false)
                .dndStartHour(23).dndEndHour(7).build();
        when(notificationPreferenceService.getOrDefault("1")).thenReturn(pref);
        mockMvc.perform(get("/api/me/notification-preferences"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deadlineDays").value(10));

        when(notificationPreferenceService.save(eq("1"), any())).thenReturn(pref);
        mockMvc.perform(put("/api/me/notification-preferences")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deadlineDays\":10}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deadlineDays").value(10));

        when(notificationPreferenceService.save(eq("1"), any()))
                .thenThrow(new BusinessException(400, "截止提醒提前天数需为 1–30 之间的整数"));
        mockMvc.perform(put("/api/me/notification-preferences")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deadlineDays\":99}"))
                .andExpect(jsonPath("$.code").value(400));
    }
}
