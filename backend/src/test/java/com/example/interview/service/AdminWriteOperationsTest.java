package com.example.interview.service;

import com.example.interview.common.ResourceNotFoundException;
import com.example.interview.entity.JobPostingEntity;
import com.example.interview.entity.UserEntity;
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

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * M-01：管理后台写操作在隔离环境（Mockito/H2 语义）下的回归覆盖。
 *
 * <p>生产环境为避免改动线上数据未执行禁用/解禁、下架/恢复/删除、来源重置/清理等操作；
 * 本测试逐一覆盖这些写路径的正常与异常分支，确保交互与结果契约可靠。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("管理后台写操作隔离测试（M-01）")
class AdminWriteOperationsTest {

    @Mock private JobPostingRepository jobPostingRepository;
    @Mock private UserRepository userRepository;
    @Mock private JobAgentService jobAgentService;
    @Mock private UserBanRegistry userBanRegistry;

    private AdminService adminService;

    @BeforeEach
    void setUp() {
        adminService = new AdminService(jobPostingRepository, userRepository,
                jobAgentService, userBanRegistry, new SimpleMeterRegistry());
    }

    @Test
    @DisplayName("下架 / 恢复岗位：写 active 并保存；不存在抛 404")
    void deactivateAndActivateJob() {
        var job = JobPostingEntity.builder().id(1L).title("Java").active(true).build();
        when(jobPostingRepository.findById(1L)).thenReturn(Optional.of(job));
        when(jobPostingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        adminService.deactivateJob(1L);
        assertThat(job.getActive()).isFalse();
        adminService.activateJob(1L);
        assertThat(job.getActive()).isTrue();

        when(jobPostingRepository.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> adminService.deactivateJob(99L)).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> adminService.activateJob(99L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("删除岗位：存在则删除；不存在抛 404")
    void deleteJob() {
        when(jobPostingRepository.existsById(1L)).thenReturn(true);
        adminService.deleteJob(1L);
        verify(jobPostingRepository).deleteById(1L);

        when(jobPostingRepository.existsById(99L)).thenReturn(false);
        assertThatThrownBy(() -> adminService.deleteJob(99L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("禁用 / 解禁用户：禁止禁用自己，正常禁用使 token 失效")
    void banAndUnbanUser() {
        when(userRepository.findById(2L)).thenReturn(Optional.of(
                UserEntity.builder().id(2L).username("alice").build()));
        adminService.banUser(2L, 4L);
        verify(userBanRegistry).ban(2L);
        verify(userRepository).incrementTokenVersion(2L);

        when(userRepository.findById(4L)).thenReturn(Optional.of(
                UserEntity.builder().id(4L).username("小吴同学").build()));
        assertThatThrownBy(() -> adminService.banUser(4L, 4L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不能禁用当前登录的管理员账号");

        when(userRepository.findById(2L)).thenReturn(Optional.of(
                UserEntity.builder().id(2L).username("alice").build()));
        adminService.unbanUser(2L);
        verify(userBanRegistry).unban(2L);
    }

    @Test
    @DisplayName("手动刷新岗位数据：返回刷新结果；并发刷新时抛明确异常")
    void refreshJobs() {
        var result = new JobAgentService.RefreshResult(6, 1, 2, 3, 0, 0);
        when(jobAgentService.refresh()).thenReturn(result);
        assertThat(adminService.refreshJobs()).isSameAs(result);

        when(jobAgentService.refresh()).thenReturn(null);
        assertThatThrownBy(() -> adminService.refreshJobs()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("来源重置 / 清理已下线来源：透传服务结果")
    void resetAndCleanupSources() {
        when(jobAgentService.resetSourceCircuit("电鸭社区")).thenReturn(true);
        assertThat(adminService.resetSourceCircuit("电鸭社区")).isTrue();
        when(jobAgentService.resetSourceCircuit("未知来源")).thenReturn(false);
        assertThat(adminService.resetSourceCircuit("未知来源")).isFalse();

        when(jobAgentService.declaredPlatformNames()).thenReturn(java.util.Set.of("内置精选"));
        when(jobAgentService.platformStatus()).thenReturn(List.of());
        when(jobPostingRepository.countGroupByPlatform()).thenReturn(List.of(
                new Object[]{"Arbeitnow 欧洲", 4548L, 0L},
                new Object[]{"内置精选", 8457L, 8457L}));
        when(jobPostingRepository.deleteInactiveByPlatformBefore(anyString(), any()))
                .thenReturn(4548);
        assertThat(adminService.cleanupRetiredSources()).isEqualTo(4548);
    }
}
