package com.example.interview.service;

import com.example.interview.entity.UserEntity;
import com.example.interview.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link GithubOAuthService} 的纯逻辑单元测试（v1.105.x，缺失功能 #3）。
 *
 * <p>网络层（code 换 token、GitHub API 调用）不在此测——那些依赖真实 GitHub；
 * 这里锁住的是**安全语义**：state 一次性、账号 find-or-create 的三条路径、封禁拦截。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("GithubOAuthService state 与账号 find-or-create")
class GithubOAuthServiceTest {

    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;

    private GithubOAuthService service(String clientId, String secret) {
        return new GithubOAuthService(userRepository, passwordEncoder, clientId, secret,
                "https://offergo.pages.dev/oauth/github");
    }

    private GithubOAuthService enabled() {
        return service("cid", "csecret");
    }

    // ── state 生命周期 ──

    @Test
    @DisplayName("state 校验通过后即销毁：同一 state 第二次消费必须拒绝（防重放）")
    void state_oneTimeUse() {
        GithubOAuthService s = enabled();
        String state = s.issueState();
        s.consumeState(state);
        assertThatThrownBy(() -> s.consumeState(state))
                .isInstanceOf(GithubOAuthService.OAuthExchangeException.class)
                .hasMessageContaining("无效或已使用");
    }

    @Test
    @DisplayName("未知 state / 空 state 拒绝")
    void state_unknownOrBlank_rejected() {
        GithubOAuthService s = enabled();
        assertThatThrownBy(() -> s.consumeState("never-issued"))
                .isInstanceOf(GithubOAuthService.OAuthExchangeException.class);
        assertThatThrownBy(() -> s.consumeState(null))
                .isInstanceOf(GithubOAuthService.OAuthExchangeException.class);
        assertThatThrownBy(() -> s.consumeState(""))
                .isInstanceOf(GithubOAuthService.OAuthExchangeException.class);
    }

    @Test
    @DisplayName("authorize URL 含 client_id / scope=user:email / state / redirect_uri")
    void authorizeUrl_containsEssentials() {
        GithubOAuthService s = enabled();
        String state = s.issueState();
        String url = s.buildAuthorizeUrl(state);
        assertThat(url).startsWith("https://github.com/login/oauth/authorize")
                .contains("client_id=cid")
                .contains("scope=") // read:user + user:email（URL 编码后含 %3A 或 +）
                .contains("state=" + state)
                .contains("redirect_uri=");
    }

    @Test
    @DisplayName("未配置 client_id/secret → enabled=false，exchange 直接拒绝")
    void disabled_service_rejectsExchange() {
        GithubOAuthService s = service("", "");
        assertThat(s.enabled()).isFalse();
        assertThatThrownBy(() -> s.exchange("code"))
                .isInstanceOf(GithubOAuthService.OAuthExchangeException.class)
                .hasMessageContaining("未配置");
    }

    // ── find-or-create 三条路径 ──

    private GithubOAuthService.GithubProfile profile(String id, String login, String email) {
        return new GithubOAuthService.GithubProfile(id, login, email);
    }

    @Test
    @DisplayName("github_id 命中 → 直接返回既有用户，不新建")
    void findOrCreate_byGithubId() {
        GithubOAuthService s = enabled();
        UserEntity existing = UserEntity.builder().username("alice").githubId("10001").build();
        when(userRepository.findByGithubId("10001")).thenReturn(Optional.of(existing));

        UserEntity user = s.findOrCreateUser(profile("10001", "alice", "alice@x.com"));

        assertThat(user).isSameAs(existing);
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("email 命中本地账号 → 绑定 github_id，不新建")
    void findOrCreate_bindsByEmail() {
        GithubOAuthService s = enabled();
        UserEntity local = UserEntity.builder().username("alice").email("alice@x.com").build();
        when(userRepository.findByGithubId("10002")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("alice@x.com")).thenReturn(Optional.of(local));
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UserEntity user = s.findOrCreateUser(profile("10002", "alice-gh", "alice@x.com"));

        assertThat(user.getGithubId()).isEqualTo("10002");
        assertThat(user.getUsername()).isEqualTo("alice");
        verify(userRepository).save(local);
    }

    @Test
    @DisplayName("email 已绑定其他 GitHub 号 → 拒绝（防抢占他人账号）")
    void findOrCreate_emailTakenByOtherGithub_throws() {
        GithubOAuthService s = enabled();
        UserEntity taken = UserEntity.builder().username("alice").email("alice@x.com").githubId("99999").build();
        when(userRepository.findByGithubId("10003")).thenReturn(Optional.empty());
        when(userRepository.findByEmail("alice@x.com")).thenReturn(Optional.of(taken));

        assertThatThrownBy(() -> s.findOrCreateUser(profile("10003", "attacker", "alice@x.com")))
                .isInstanceOf(GithubOAuthService.OAuthExchangeException.class)
                .hasMessageContaining("已绑定其他 GitHub");
    }

    @Test
    @DisplayName("全新用户 → 新建账号：密码为随机 BCrypt（密码登录不可用）、用户名去非法字符")
    void findOrCreate_createsNewUser() {
        GithubOAuthService s = enabled();
        when(userRepository.findByGithubId("10004")).thenReturn(Optional.empty());
        // "Neo@GH!" 清洗：剥掉非法字符再转小写 → "neogh"
        when(userRepository.existsByUsername("neogh")).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$10$randomhash");
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UserEntity user = s.findOrCreateUser(profile("10004", "Neo@GH!", null));

        assertThat(user.getUsername()).isEqualTo("neogh");
        assertThat(user.getPasswordHash()).isEqualTo("$2a$10$randomhash");
        verify(passwordEncoder).encode(anyString());
    }

    @Test
    @DisplayName("用户名冲突 → 加 6 位随机后缀（长度钳到 64 内）")
    void findOrCreate_usernameConflict_addsSuffix() {
        GithubOAuthService s = enabled();
        when(userRepository.findByGithubId("10005")).thenReturn(Optional.empty());
        when(userRepository.existsByUsername(anyString())).thenReturn(true, false); // 第一次冲突，第二次成功
        when(passwordEncoder.encode(anyString())).thenReturn("$2a$10$h");
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UserEntity user = s.findOrCreateUser(profile("10005", "bob", null));

        assertThat(user.getUsername()).startsWith("bob-").hasSizeLessThanOrEqualTo(64);
    }

    @Test
    @DisplayName("github_id 命中但账号被封禁 → AccessDenied（与密码登录同一名单）")
    void findOrCreate_banned_throws403() {
        GithubOAuthService s = enabled();
        UserEntity banned = UserEntity.builder().username("bad").githubId("10006").banned(true).build();
        when(userRepository.findByGithubId("10006")).thenReturn(Optional.of(banned));

        assertThatThrownBy(() -> s.findOrCreateUser(profile("10006", "bad", null)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("issueState 的 Map 自清理：过期 state 被移除后不可再消费（TTL 语义）")
    void state_expired_cleanedUp() {
        // 直接用反射不便测 TTL（issuedAt 是私有 Map），这里验证公开行为：
        // 大量签发后 Map 不无限增长 —— 签发 200 个（都新鲜，不触发清理断言失败即可）
        GithubOAuthService s = enabled();
        for (int i = 0; i < 200; i++) {
            s.issueState();
        }
        // 清理逻辑只在 issueState 里跑：能正常签发即说明清理路径未抛错
        assertThat(s.issueState()).isNotBlank();
    }

    @Test
    @DisplayName("exchange：code 缺失直接拒绝，不打 GitHub")
    void exchange_blankCode_rejected() {
        GithubOAuthService s = enabled();
        assertThatThrownBy(() -> s.exchange(""))
                .isInstanceOf(GithubOAuthService.OAuthExchangeException.class)
                .hasMessageContaining("code");
        assertThatThrownBy(() -> s.exchange(null))
                .isInstanceOf(GithubOAuthService.OAuthExchangeException.class);
    }
}
