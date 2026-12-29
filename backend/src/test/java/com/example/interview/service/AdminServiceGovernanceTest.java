package com.example.interview.service;

import com.example.interview.entity.UserEntity;
import com.example.interview.repository.AiUsageLogRepository;
import com.example.interview.repository.JobPostingRepository;
import com.example.interview.repository.UserRepository;
import com.example.interview.service.job.JobAgentService;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminServiceGovernanceTest {

    @Mock private JobPostingRepository jobPostingRepository;
    @Mock private UserRepository userRepository;
    @Mock private JobAgentService jobAgentService;
    @Mock private UserBanRegistry userBanRegistry;
    @Mock private AiUsageLogRepository aiUsageLogRepository;
    @Mock private AccountDeletionService accountDeletionService;

    private AdminService service;

    @BeforeEach
    void setUp() {
        service = new AdminService(jobPostingRepository, userRepository, jobAgentService, userBanRegistry,
                new SimpleMeterRegistry());
        ReflectionTestUtils.setField(service, "adminUsernames", "boss");
        ReflectionTestUtils.setField(service, "aiUsageLogRepository", aiUsageLogRepository);
        ReflectionTestUtils.setField(service, "accountDeletionService", accountDeletionService);
    }

    private UserEntity user(Long id, String name) {
        UserEntity u = new UserEntity();
        u.setId(id);
        u.setUsername(name);
        u.setPasswordHash("hash");
        return u;
    }

    @Test
    @DisplayName("P3-11：管理员删除测试账号需完全匹配确认名，级联清理业务数据与 AI 用量日志")
    void deleteUserByAdminSuccess() {
        UserEntity target = user(8L, "qa_audit_1");
        when(userRepository.findById(8L)).thenReturn(Optional.of(target));
        when(accountDeletionService.deleteAccount("8")).thenReturn(Map.of("deleted", 1));

        Map<String, Object> res = service.deleteUserByAdmin(8L, 1L, " qa_audit_1 ");

        assertThat(res.get("deleted")).isEqualTo(1);
        verify(aiUsageLogRepository).deleteByUserId("8");
        verify(accountDeletionService).deleteAccount("8");
    }

    @Test
    @DisplayName("P3-11：删除自己、删除管理员、确认用户名不一致均被拦截")
    void deleteUserGuards() {
        UserEntity target = user(8L, "test_user_x");
        when(userRepository.findById(8L)).thenReturn(Optional.of(target));

        // 确认名不一致
        assertThatThrownBy(() -> service.deleteUserByAdmin(8L, 1L, "wrong-name"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("不一致");

        // 删除自己
        when(userRepository.findById(1L)).thenReturn(Optional.of(user(1L, "test_self")));
        assertThatThrownBy(() -> service.deleteUserByAdmin(1L, 1L, "test_self"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("当前登录的管理员");

        // 删除管理员名单账号
        when(userRepository.findById(9L)).thenReturn(Optional.of(user(9L, "boss")));
        assertThatThrownBy(() -> service.deleteUserByAdmin(9L, 1L, "boss"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("管理员名单");

        verify(accountDeletionService, never()).deleteAccount(any());
    }

    @Test
    @DisplayName("P3-11：aiUsage excludeTest=true 走排除查询并返回排除说明")
    void aiUsageWithExcludeTest() {
        UserEntity t = user(8L, "qa_audit_1");
        when(userRepository.findAll(any(org.springframework.data.jpa.domain.Specification.class)))
                .thenReturn(List.of(t));
        when(userRepository.count(any(org.springframework.data.jpa.domain.Specification.class)))
                .thenReturn(3L);
        when(aiUsageLogRepository.summaryExcluding(any(LocalDateTime.class), anyCollection()))
                .thenReturn(List.<Object[]>of(new Object[]{10L, 9L, 500L, 800.0, 2L}));
        when(aiUsageLogRepository.leaderboardExcluding(any(LocalDateTime.class), anyCollection(), any(Pageable.class)))
                .thenReturn(List.<Object[]>of(new Object[]{"3", 6L, 6L, 300L, 700.0}));
        when(userRepository.findById(3L)).thenReturn(Optional.of(user(3L, "realUser")));
        when(aiUsageLogRepository.rowsForTrendExcluding(any(LocalDateTime.class), anyCollection()))
                .thenReturn(List.of());

        Map<String, Object> res = service.aiUsage(30, true);

        assertThat(res.get("excludeTest")).isEqualTo(true);
        assertThat(res.get("excludedTestAccounts")).isEqualTo(3L);
        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) res.get("summary");
        assertThat(summary.get("totalRequests")).isEqualTo(10L);
        assertThat(summary.get("activeUsers")).isEqualTo(2L);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> board = (List<Map<String, Object>>) res.get("leaderboard");
        assertThat(board).hasSize(1);
        assertThat(board.get(0).get("username")).isEqualTo("realUser");
    }

    @Test
    @DisplayName("P3-12：metrics 返回实例启动时间、运行秒数与进程内口径说明")
    void metricsHasScopeInfo() {
        Map<String, Object> m = service.metrics();
        assertThat(m.get("scopeNote")).asString().contains("自本实例启动以来");
        assertThat(m.get("startedAt")).isNotNull();
        assertThat(m.get("uptimeSeconds")).isInstanceOf(Long.class);
    }
}
