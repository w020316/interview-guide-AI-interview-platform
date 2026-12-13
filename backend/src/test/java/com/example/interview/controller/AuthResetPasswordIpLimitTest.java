package com.example.interview.controller;

import com.example.interview.entity.UserEntity;
import com.example.interview.repository.UserRepository;
import com.example.interview.security.JwtUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Map;
import java.util.Optional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * {@code /api/auth/reset-password} 的 IP 维度行为（v1.91.4，安全审计 S2 / F-01）。
 *
 * <p>本类把 IP 配额压到 <b>1 次/小时</b>，用来验证两条「防退化」契约：
 * <ol>
 *   <li><b>空 body 不得消耗配额</b>（S2）：限流必须在校验之后，
 *       否则任何人发几个 {@code {}} 就能把全站配额烧光。</li>
 *   <li><b>IP 解析不可靠时只记录、不拦截</b>（F-01 / log-only）：
 *       全站共用一个桶时，拦截等于把「一人锁全站」做成功能。</li>
 * </ol>
 */
@WebMvcTest(controllers = AuthController.class,
        properties = {
                "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration",
                "app.auth.register-limit-per-hour=1000",
                "app.auth.reset-password-limit-per-hour=1",
                "app.auth.reset-username-max-fail=1000",
                "app.auth.reset-username-lock-seconds=900"
        })
class AuthResetPasswordIpLimitTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private JwtUtil jwtUtil;

    @MockitoBean
    private com.example.interview.service.UserBanRegistry userBanRegistry;

    @MockitoBean
    private com.example.interview.security.TokenVersionCache tokenVersionCache;

    /** v1.104.0：邮箱验证码链路新增依赖 */
    @MockitoBean
    private com.example.interview.service.MailService mailService;

    @MockitoBean
    private com.example.interview.service.PasswordResetCodeService resetCodeService;

    @AfterEach
    void resetIpTrustState() {
        com.example.interview.util.ClientIpUtil.setBehindTrustedEdge(false);
        com.example.interview.util.ClientIpUtil.setExtraTrustedPrefixes(null);
    }

    private ResultActions reset(String body, String forwardedFor) throws Exception {
        return mockMvc.perform(post("/api/auth/reset-password")
                .header("X-Forwarded-For", forwardedFor)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    @Test
    @DisplayName("空 body 不消耗 IP 配额；合法请求才计入（限流必须在校验之后）")
    void emptyBodiesDoNotConsumeQuota() throws Exception {
        com.example.interview.util.ClientIpUtil.setBehindTrustedEdge(true);
        whenUser("alice");
        String ip = "203.0.113.7"; // 独占一个 IP，避免与其它用例共享桶

        // 5 个空 body：全部是入参校验失败，不该计入配额
        for (int i = 0; i < 5; i++) {
            reset("{}", ip).andExpect(jsonPath("$.code").value(400));
        }

        // 配额 1 次/小时：若空 body 消耗了配额，这里必然 429
        String valid = objectMapper.writeValueAsString(
                Map.of("username", "alice", "email", "wrong@x.com", "newPassword", "Str0ng#Pass1"));
        reset(valid, ip).andExpect(jsonPath("$.code").value(400));

        // 再发一次 → 说明配额确实被上一条消耗掉了，限流本身是生效的
        reset(valid, ip).andExpect(jsonPath("$.code").value(429));
    }

    @Test
    @DisplayName("IP 解析不可靠（全站共用桶）时只记录不拦截，绝不返回 429")
    void unreliableIpIsLogOnly() throws Exception {
        com.example.interview.util.ClientIpUtil.setBehindTrustedEdge(false);
        com.example.interview.util.ClientIpUtil.setExtraTrustedPrefixes(null);
        whenUser("carol");

        String valid = objectMapper.writeValueAsString(
                Map.of("username", "carol", "email", "wrong@x.com", "newPassword", "Str0ng#Pass1"));

        // 配额 1 次/小时，连发 3 次：桶早已超限，但 IP 不可靠 → 不得拦截
        for (int i = 0; i < 3; i++) {
            reset(valid, "198.51.100.9").andExpect(jsonPath("$.code").value(400));
        }
    }

    private void whenUser(String username) {
        UserEntity u = new UserEntity();
        u.setId(7L);
        u.setUsername(username);
        u.setEmail(username + "@x.com");
        u.setPasswordHash("$2a$hash");
        org.mockito.Mockito.when(userRepository.findByUsername(username)).thenReturn(Optional.of(u));
    }
}
