package com.example.interview.controller;

import com.example.interview.common.Result;
import com.example.interview.entity.UserEntity;
import com.example.interview.repository.UserRepository;
import com.example.interview.service.MailService;
import com.example.interview.service.PasswordResetCodeService;
import com.example.interview.service.UserBanRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 找回密码「不假成功」回归（QA P1：不存在的用户名返回 sent:true / a***@***）。
 */
@DisplayName("忘记密码发码：真实反馈与邮件服务前置能力查询")
class AuthForgotCodeHonestyTest {

    private AuthController newController(MailService mail, PasswordResetCodeService codes,
                                         UserRepository users, UserBanRegistry bans) {
        AuthController c = new AuthController();
        ReflectionTestUtils.setField(c, "mailService", mail);
        ReflectionTestUtils.setField(c, "resetCodeService", codes);
        ReflectionTestUtils.setField(c, "userRepository", users);
        ReflectionTestUtils.setField(c, "userBanRegistry", bans);
        ReflectionTestUtils.setField(c, "resetCodeLimitPerHour", 100);
        c.initResetCodeLimiter();
        return c;
    }

    private UserEntity verifiedUser(String name, String email) {
        UserEntity u = new UserEntity();
        u.setId(7L);
        u.setUsername(name);
        u.setEmail(email);
        u.setEmailVerified(true);
        return u;
    }

    @Test
    @DisplayName("mail-capability 如实返回邮件服务开关")
    void mailCapability_returnsFlag() {
        MailService mail = mock(MailService.class);
        when(mail.enabled()).thenReturn(true, false);
        AuthController c = newController(mail, null, null, null);
        assertThat(c.mailCapability().data().get("enabled")).isEqualTo(true);
        assertThat(c.mailCapability().data().get("enabled")).isEqualTo(false);
    }

    @Test
    @DisplayName("用户名空/超长 → 400")
    void blankOrTooLongUsername_400() {
        AuthController c = newController(mock(MailService.class), mock(PasswordResetCodeService.class),
                mock(UserRepository.class), mock(UserBanRegistry.class));
        assertThat(c.sendResetCode(Map.of("username", "  ")).code()).isEqualTo(400);
        assertThat(c.sendResetCode(Map.of("username", "x".repeat(65))).code()).isEqualTo(400);
    }

    @Test
    @DisplayName("邮件服务未配置 → 503 明确提示并引导备用方式，绝不返回假掩码成功")
    void mailDisabled_503NotFakeSuccess() {
        MailService mail = mock(MailService.class);
        when(mail.enabled()).thenReturn(false);
        UserRepository users = mock(UserRepository.class);
        AuthController c = newController(mail, mock(PasswordResetCodeService.class), users, mock(UserBanRegistry.class));

        Result<Map<String, Object>> r = c.sendResetCode(Map.of("username", "ghost_user_xyz"));
        assertThat(r.code()).isEqualTo(503);
        assertThat(r.message()).contains("邮件服务暂未配置").contains("备用方式");
        assertThat(r.data()).isNull();
        verify(users, never()).findByUsername(anyString());
    }

    @Test
    @DisplayName("用户不存在 → 404 明确提示，不返回 a***@***")
    void userNotFound_404() {
        MailService mail = mock(MailService.class);
        when(mail.enabled()).thenReturn(true);
        UserRepository users = mock(UserRepository.class);
        when(users.findByUsername("no_such_u1")).thenReturn(Optional.empty());
        AuthController c = newController(mail, mock(PasswordResetCodeService.class), users, mock(UserBanRegistry.class));

        Result<Map<String, Object>> r = c.sendResetCode(Map.of("username", "no_such_u1"));
        assertThat(r.code()).isEqualTo(404);
        assertThat(r.message()).contains("未找到该用户名");
        assertThat(r.data()).isNull();
    }

    @Test
    @DisplayName("未绑定邮箱 / 邮箱未验证 / 账号封禁 → 各自明确原因")
    void unboundUnverifiedBanned_distinctMessages() {
        MailService mail = mock(MailService.class);
        when(mail.enabled()).thenReturn(true);
        UserRepository users = mock(UserRepository.class);
        UserBanRegistry bans = mock(UserBanRegistry.class);
        PasswordResetCodeService codes = mock(PasswordResetCodeService.class);
        AuthController c = newController(mail, codes, users, bans);

        UserEntity noEmail = verifiedUser("u_noemail", null);
        when(users.findByUsername("u_noemail")).thenReturn(Optional.of(noEmail));
        assertThat(c.sendResetCode(Map.of("username", "u_noemail")).message()).contains("未绑定邮箱");

        UserEntity unverified = verifiedUser("u_unver", "u@example.com");
        unverified.setEmailVerified(false);
        when(users.findByUsername("u_unver")).thenReturn(Optional.of(unverified));
        Result<Map<String, Object>> ru = c.sendResetCode(Map.of("username", "u_unver"));
        assertThat(ru.code()).isEqualTo(400);
        assertThat(ru.message()).contains("尚未完成验证");

        UserEntity banned = verifiedUser("u_ban", "b@example.com");
        when(users.findByUsername("u_ban")).thenReturn(Optional.of(banned));
        when(bans.isBanned(7L)).thenReturn(true);
        assertThat(c.sendResetCode(Map.of("username", "u_ban")).code()).isEqualTo(403);
    }

    @Test
    @DisplayName("真实可发账号：发送成功回显真实掩码与域名；冷却期返回 cooldown:true 不谎称新发")
    void happyAndCooldown_honestPayload() throws Exception {
        MailService mail = mock(MailService.class);
        when(mail.enabled()).thenReturn(true);
        UserRepository users = mock(UserRepository.class);
        PasswordResetCodeService codes = mock(PasswordResetCodeService.class);
        AuthController c = newController(mail, codes, users, mock(UserBanRegistry.class));

        UserEntity u = verifiedUser("alice01", "alice@example.com");
        when(users.findByUsername("alice01")).thenReturn(Optional.of(u));
        when(codes.issue("alice01")).thenReturn(true, false);
        when(codes.peek("alice01")).thenReturn("123456");

        Result<Map<String, Object>> r1 = c.sendResetCode(Map.of("username", "alice01"));
        assertThat(r1.code()).isEqualTo(200);
        assertThat(r1.data()).containsEntry("sent", true);
        assertThat(r1.data().get("emailMasked")).isEqualTo("al***@example.com");
        assertThat(r1.data()).doesNotContainKey("cooldown");
        verify(mail).sendVerificationCode("alice@example.com", "123456");

        Result<Map<String, Object>> r2 = c.sendResetCode(Map.of("username", "alice01"));
        assertThat(r2.data()).containsEntry("cooldown", true);
        verify(mail, org.mockito.Mockito.times(1)).sendVerificationCode(anyString(), anyString());
    }
}
