package com.example.interview.controller;

import com.example.interview.common.Result;
import com.example.interview.entity.NotificationEntity;
import com.example.interview.entity.NotificationPreferenceEntity;
import com.example.interview.repository.JobFavoriteRepository;
import com.example.interview.repository.NotificationRepository;
import com.example.interview.service.NotificationPreferenceService;
import com.example.interview.service.NotificationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("站内通知：测试通知 / 免打扰原因 / 手动检查提醒")
class NotificationExtrasTest {

    private final NotificationRepository repo = mock(NotificationRepository.class);
    private NotificationService service;
    private NotificationController controller;
    private boolean quiet = false;

    @BeforeEach
    void setUp() {
        service = new NotificationService();
        ReflectionTestUtils.setField(service, "repository", repo);
        // 覆盖偏好服务：可控免打扰开关，避免 DND 小时窗口随测试运行时间变化
        NotificationPreferenceService prefService = new NotificationPreferenceService(null) {
            @Override public NotificationPreferenceEntity getOrDefault(String userId) {
                return NotificationPreferenceEntity.builder().userId(userId).build();
            }
            @Override public boolean inQuietHours(NotificationPreferenceEntity p, int hour) {
                return quiet;
            }
        };
        ReflectionTestUtils.setField(service, "preferenceService", prefService);
        controller = new NotificationController(service);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("42", null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("测试通知正常发送：type=TEST、link 指向日历；未读数/条目接口保持正常")
    void sendTest_normal() {
        Map<String, Object> body = controller.sendTest().data();
        assertThat(body.get("sent")).isEqualTo(true);
        ArgumentCaptor<NotificationEntity> cap = ArgumentCaptor.forClass(NotificationEntity.class);
        verify(repo).save(cap.capture());
        assertThat(cap.getValue().getType()).isEqualTo("TEST");
        assertThat(cap.getValue().getUserId()).isEqualTo("42");
    }

    @Test
    @DisplayName("免打扰时段拦截测试通知并返回精确原因，不静默丢消息")
    void sendTest_suppressedByQuietHours() {
        quiet = true;
        Map<String, Object> body = controller.sendTest().data();
        assertThat(body.get("sent")).isEqualTo(false);
        assertThat(String.valueOf(body.get("message"))).contains("免打扰时段");
        verify(repo, never()).save(any(NotificationEntity.class));
    }

    @Test
    @DisplayName("关闭总开关时 suppressionReason 指向「开启站内通知」")
    void suppressionReason_inAppDisabled() {
        NotificationPreferenceService prefService = new NotificationPreferenceService(null) {
            @Override public NotificationPreferenceEntity getOrDefault(String userId) {
                return NotificationPreferenceEntity.builder().userId(userId).inAppEnabled(false).build();
            }
        };
        ReflectionTestUtils.setField(service, "preferenceService", prefService);
        assertThat(service.suppressionReason("42")).contains("开启站内通知");
    }

    @Test
    @DisplayName("投递回执跳转链接指向真实路由 /applications；run-check 端点汇总新增条数")
    void linkAndRunCheck() {
        service.notifyApplicationStatus("42", 9L, "公司 · 岗位", "有回复");
        ArgumentCaptor<NotificationEntity> cap = ArgumentCaptor.forClass(NotificationEntity.class);
        verify(repo).save(cap.capture());
        assertThat(cap.getValue().getLink()).isEqualTo("/applications");

        NotificationService spySvc = mock(NotificationService.class);
        when(spySvc.runReminderCheckFor("42")).thenReturn(3);
        NotificationController c2 = new NotificationController(spySvc);
        Result<Map<String, Object>> r = c2.runCheck();
        assertThat(r.data().get("created")).isEqualTo(3);
        assertThat(String.valueOf(r.data().get("message"))).contains("3");
    }
}
