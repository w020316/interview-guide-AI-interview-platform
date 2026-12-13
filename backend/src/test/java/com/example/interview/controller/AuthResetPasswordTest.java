package com.example.interview.controller;

import com.example.interview.entity.UserEntity;
import com.example.interview.repository.UserRepository;
import com.example.interview.security.JwtUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

/**
 * {@code POST /api/auth/reset-password} 回归测试（v1.91.4，安全审计"测试缺口"一节）。
 *
 * <p><b>为什么这些用例比功能用例更值钱</b>：本接口这一轮改的全是
 * 「看起来对、重构时极易退化」的控制流 —— 校验与限流的先后、双维度阈值、
 * 时序拉平、log-only 分支。功能用例只证明「现在能用」，
 * 下面几条锁的是「为什么必须这么写」。
 *
 * <p>⚠️ 每个用例使用**不同的用户名**：失败计数是进程内状态、跨用例共享，
 * 复用同一个名字会让「上一个用例打满的桶」污染下一个用例。
 */
@WebMvcTest(controllers = AuthController.class,
        properties = {
                "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,"
                        + "org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration",
                "app.auth.register-limit-per-hour=1000",
                // 本类专注账号维度，IP 维度放到很大的值，避免互相干扰
                "app.auth.reset-password-limit-per-hour=1000",
                "app.auth.reset-username-max-fail=5",
                "app.auth.reset-username-lock-seconds=900"
        })
class AuthResetPasswordTest {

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

    @BeforeEach
    void resetIpTrustState() {
        // 全局静态状态：其它测试类可能把它改过，这里显式复位（本类只关心账号维度）
        com.example.interview.util.ClientIpUtil.setBehindTrustedEdge(false);
        com.example.interview.util.ClientIpUtil.setExtraTrustedPrefixes(null);
    }

    private ResultActions reset(Map<String, String> body) throws Exception {
        return mockMvc.perform(post("/api/auth/reset-password")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private Map<String, String> req(String username, String email, String newPassword) {
        return Map.of("username", username, "email", email, "newPassword", newPassword);
    }

    private UserEntity user(long id, String username, String email, String hash) {
        UserEntity u = new UserEntity();
        u.setId(id);
        u.setUsername(username);
        u.setEmail(email);
        u.setPasswordHash(hash);
        return u;
    }

    @Test
    @DisplayName("同一用户名连续 5 次邮箱不匹配后，第 6 次返回 429（账号维度锁定）")
    void locksAfterFiveFailures() throws Exception {
        when(userRepository.findByUsername("lock_user"))
                .thenReturn(Optional.of(user(101L, "lock_user", "lock@x.com", "$2a$hash")));

        for (int i = 0; i < 5; i++) {
            reset(req("lock_user", "wrong@x.com", "Str0ng#Pass1"))
                    .andExpect(jsonPath("$.code").value(400));
        }
        reset(req("lock_user", "lock@x.com", "Str0ng#Pass1"))
                .andExpect(jsonPath("$.code").value(429));
    }

    @Test
    @DisplayName("不存在的用户名同样会触发 429 —— 不允许「状态码」变成用户名存在性探针")
    void nonexistentUsernameAlsoLocks() throws Exception {
        // 关键：锁定判定在 DB 查询之前。若对不存在的用户名跳过计数，
        // 攻击者只看「会不会出现 429」就能全速枚举用户名（文案统一了、状态码没统一）。
        when(userRepository.findByUsername("ghost_user")).thenReturn(Optional.empty());

        for (int i = 0; i < 5; i++) {
            reset(req("ghost_user", "any@x.com", "Str0ng#Pass1"))
                    .andExpect(jsonPath("$.code").value(400));
        }
        reset(req("ghost_user", "any@x.com", "Str0ng#Pass1"))
                .andExpect(jsonPath("$.code").value(429));
    }

    @Test
    @DisplayName("「用户不存在」与「邮箱不匹配」返回完全一致的 code 与 message")
    void failureResponsesAreIndistinguishable() throws Exception {
        when(userRepository.findByUsername("enum_user"))
                .thenReturn(Optional.of(user(102L, "enum_user", "enum@x.com", "$2a$hash")));
        when(userRepository.findByUsername("nobody_user")).thenReturn(Optional.empty());

        String body1 = reset(req("enum_user", "wrong@x.com", "Str0ng#Pass1"))
                .andReturn().getResponse().getContentAsString();
        String body2 = reset(req("nobody_user", "wrong@x.com", "Str0ng#Pass1"))
                .andReturn().getResponse().getContentAsString();

        // 只比 code + message：timestamp 天然不同，整串比较没有意义
        JsonNode a = objectMapper.readTree(body1);
        JsonNode b = objectMapper.readTree(body2);
        assertEquals(a.get("code").asInt(), b.get("code").asInt());
        assertEquals(a.get("message").asText(), b.get("message").asText(),
                "两条失败路径的文案必须一致，否则可据此判定用户名是否存在");
    }

    @Test
    @DisplayName("核验通过后重置成功，并使该用户全部旧 token 失效")
    void successBumpsTokenVersion() throws Exception {
        when(userRepository.findByUsername("ok_user"))
                .thenReturn(Optional.of(user(103L, "ok_user", "ok@x.com", "$2a$old")));
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$new");
        // 新旧密码不同 → matches 返回 false
        when(passwordEncoder.matches(anyString(), eq("$2a$old"))).thenReturn(false);

        reset(req("ok_user", "ok@x.com", "Str0ng#Pass1"))
                .andExpect(jsonPath("$.code").value(200));

        verify(userRepository).saveAndFlush(any(UserEntity.class));
        verify(userRepository).incrementTokenVersion(103L);
    }

    @Test
    @DisplayName("成功重置会清空该账号的失败计数，不会让正常用户被前几次手滑拖住")
    void successClearsFailureBucket() throws Exception {
        when(userRepository.findByUsername("slide_user"))
                .thenReturn(Optional.of(user(104L, "slide_user", "slide@x.com", "$2a$old")));
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$new");
        when(passwordEncoder.matches(anyString(), eq("$2a$old"))).thenReturn(false);

        // 先手滑 4 次（未达阈值）
        for (int i = 0; i < 4; i++) {
            reset(req("slide_user", "wrong@x.com", "Str0ng#Pass1"))
                    .andExpect(jsonPath("$.code").value(400));
        }
        // 再成功一次 → 计数清零
        reset(req("slide_user", "slide@x.com", "Str0ng#Pass1")).andExpect(jsonPath("$.code").value(200));
        // 之后又手滑 4 次：若计数没清零，累计已 8 次 → 必然 429
        for (int i = 0; i < 4; i++) {
            reset(req("slide_user", "wrong@x.com", "Str0ng#Pass1"))
                    .andExpect(jsonPath("$.code").value(400));
        }
    }

    @Test
    @DisplayName("账号已禁用时拒绝重置（与登录保持一致，避免「能改密码但登不进去」）")
    void bannedUserCannotReset() throws Exception {
        when(userRepository.findByUsername("banned_user"))
                .thenReturn(Optional.of(user(105L, "banned_user", "banned@x.com", "$2a$old")));
        when(userBanRegistry.isBanned(anyLong())).thenReturn(true);

        reset(req("banned_user", "banned@x.com", "Str0ng#Pass1"))
                .andExpect(jsonPath("$.code").value(403));

        verify(userRepository, never()).saveAndFlush(any(UserEntity.class));
        verify(passwordEncoder, never()).encode(anyString());
    }
}
