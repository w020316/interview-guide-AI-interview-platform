package com.example.interview.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("PasswordResetCodeService 单元测试（v1.104.0 · 密码重置验证码）")
class PasswordResetCodeServiceTest {

    private PasswordResetCodeService newService() {
        return new PasswordResetCodeService();
    }

    @Test
    @DisplayName("签发：6 位数字码可校验通过且一次性消费")
    void issueAndVerify_oneTimeConsumption() {
        PasswordResetCodeService s = newService();
        assertThat(s.issue("alice")).isTrue();

        String code = s.peek("alice");
        assertThat(code).matches("\\d{6}");

        assertThat(s.verify("alice", code)).isTrue();
        // 一次性：消费后再验失败
        assertThat(s.verify("alice", code)).isFalse();
    }

    @Test
    @DisplayName("重发冷却：60 秒内再次 issue 返回 false")
    void issue_resendCooldown() {
        PasswordResetCodeService s = newService();
        assertThat(s.issue("bob")).isTrue();
        assertThat(s.issue("bob")).isFalse(); // 冷却期内
        assertThat(s.issue("carol")).isTrue(); // 其他账号不受影响
    }

    @Test
    @DisplayName("过期：模拟超时后校验失败")
    void verify_expiredCode() {
        PasswordResetCodeService s = newService();
        ReflectionTestUtils.setField(s, "ttlMinutes", 0);
        s.issue("alice");
        String code = s.peek("alice");
        try {
            Thread.sleep(10);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        assertThat(s.verify("alice", code)).isFalse();
    }

    @Test
    @DisplayName("防爆破：连续 5 次错码后当前码作废")
    void verify_maxAttemptsInvalidates() {
        PasswordResetCodeService s = newService();
        s.issue("alice");
        String code = s.peek("alice");

        for (int i = 0; i < PasswordResetCodeService.MAX_VERIFY_ATTEMPTS; i++) {
            assertThat(s.verify("alice", "000000")).isFalse();
        }
        // 即使随后输入正确码也失败（已作废）
        assertThat(s.verify("alice", code)).isFalse();
        assertThat(s.size()).isZero();
    }

    @Test
    @DisplayName("格式守卫：非 6 位数字直接判失败，不消耗尝试次数")
    void verify_rejectsBadFormat() {
        PasswordResetCodeService s = newService();
        s.issue("alice");
        assertThat(s.verify("alice", "abc123")).isFalse();
        assertThat(s.verify("alice", "12345")).isFalse();
        assertThat(s.verify("alice", "1234567")).isFalse();
        assertThat(s.peek("alice")).isNotNull(); // 码仍在
        assertThat(s.verify("alice", s.peek("alice"))).isTrue();
    }

    @Test
    @DisplayName("大小写归一：Alice 与 alice 同键")
    void caseInsensitiveKey() {
        PasswordResetCodeService s = newService();
        s.issue("Alice");
        String code = s.peek("ALICE");
        assertThat(code).isNotNull();
        assertThat(s.verify("alice", code)).isTrue();
    }
}
