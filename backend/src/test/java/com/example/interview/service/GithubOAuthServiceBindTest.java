package com.example.interview.service;

import com.example.interview.common.BusinessException;
import com.example.interview.entity.UserEntity;
import com.example.interview.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("GithubOAuthService 绑定/解绑测试（M-04）")
class GithubOAuthServiceBindTest {

    @Mock private UserRepository userRepository;
    @Mock private PasswordEncoder passwordEncoder;

    private GithubOAuthService service() {
        return new GithubOAuthService(userRepository, passwordEncoder, "cid", "secret", "https://offergo.pages.dev/oauth/github");
    }

    @Test
    @DisplayName("绑定 state 与当前用户绑定，他人使用或重复使用均拒绝")
    void bindStateBoundToUser() {
        var svc = service();
        String state = svc.issueBindState("42");
        svc.consumeBindState(state, "42");
        assertThatThrownBy(() -> svc.consumeBindState(state, "42"))
                .isInstanceOf(GithubOAuthService.OAuthExchangeException.class);

        String state2 = svc.issueBindState("42");
        assertThatThrownBy(() -> svc.consumeBindState(state2, "99"))
                .isInstanceOf(GithubOAuthService.OAuthExchangeException.class);
    }

    @Test
    @DisplayName("bindCurrentUser：将 GitHub 账号绑定到当前用户")
    void bindCurrentUser() {
        var svc = spy(service());
        doReturn(new GithubOAuthService.GithubProfile("7777", "alice-gh", "a@example.com"))
                .when(svc).exchange("code-1");
        when(userRepository.findByGithubId("7777")).thenReturn(Optional.empty());
        var user = UserEntity.builder().id(42L).username("alice").build();
        when(userRepository.findById(42L)).thenReturn(Optional.of(user));
        when(userRepository.save(user)).thenReturn(user);

        var saved = svc.bindCurrentUser("42", "code-1");
        assertThat(saved.getGithubId()).isEqualTo("7777");
        assertThat(saved.getEmail()).isEqualTo("a@example.com");
        assertThat(saved.getEmailVerified()).isTrue();
    }

    @Test
    @DisplayName("bindCurrentUser：该 GitHub 账号已被他人绑定则拒绝")
    void bindCurrentUser_conflict() {
        var svc = spy(service());
        doReturn(new GithubOAuthService.GithubProfile("7777", "alice-gh", null))
                .when(svc).exchange("code-2");
        when(userRepository.findByGithubId("7777")).thenReturn(Optional.of(
                UserEntity.builder().id(99L).username("bob").githubId("7777").build()));
        assertThatThrownBy(() -> svc.bindCurrentUser("42", "code-2"))
                .isInstanceOf(GithubOAuthService.OAuthExchangeException.class)
                .hasMessageContaining("已绑定其他用户");
    }

    @Test
    @DisplayName("unbindCurrentUser：OAuth-only 账号必须先设置密码")
    void unbindCurrentUser_guard() {
        var svc = service();
        when(userRepository.findById(42L)).thenReturn(Optional.of(
                UserEntity.builder().id(42L).username("gh-user").githubId("7777").githubOnly(true).build()));
        assertThatThrownBy(() -> svc.unbindCurrentUser("42"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("先");
    }

    @Test
    @DisplayName("unbindCurrentUser：普通绑定账号可解绑")
    void unbindCurrentUser_ok() {
        var svc = service();
        var user = UserEntity.builder().id(42L).username("alice").githubId("7777").githubOnly(false).build();
        when(userRepository.findById(42L)).thenReturn(Optional.of(user));
        when(userRepository.save(user)).thenReturn(user);
        svc.unbindCurrentUser("42");
        assertThat(user.getGithubId()).isNull();
        assertThat(user.getGithubOnly()).isFalse();
    }
}
