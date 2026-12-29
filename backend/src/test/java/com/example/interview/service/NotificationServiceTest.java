package com.example.interview.service;

import com.example.interview.entity.InterviewEventEntity;
import com.example.interview.entity.NotificationEntity;
import com.example.interview.repository.InterviewEventRepository;
import com.example.interview.repository.NotificationRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("NotificationService 单元测试（v1.103.0 · 消息通知中心）")
class NotificationServiceTest {

    @Mock
    private NotificationRepository repository;

    @Mock
    private InterviewEventRepository eventRepository;

    @InjectMocks
    private NotificationService service;

    @Test
    @DisplayName("notify：正常保存；仓储异常被吞掉不外抛")
    void notify_savesAndSwallows() {
        service.notify("42", NotificationEntity.TYPE_EVENT_REMINDER, "标题", "正文", "event-1", "/calendar");
        verify(repository).save(any(NotificationEntity.class));

        when(repository.save(any())).thenThrow(new RuntimeException("db down"));
        assertThatCode(() -> service.notify("42", "T", "标题", null, null, null))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("投递回执：标题/正文/去重锚点/跳转链接齐全")
    void notifyApplicationStatus_buildsPayload() {
        service.notifyApplicationStatus("42", 7L, "字节跳动 · 后端开发", "已回复");

        ArgumentCaptor<NotificationEntity> cap = ArgumentCaptor.forClass(NotificationEntity.class);
        verify(repository).save(cap.capture());
        NotificationEntity e = cap.getValue();
        assertThat(e.getType()).isEqualTo(NotificationEntity.TYPE_APPLICATION_STATUS);
        assertThat(e.getTitle()).isEqualTo("投递状态更新");
        assertThat(e.getBody()).contains("字节跳动").contains("已回复");
        assertThat(e.getRefId()).isEqualTo("app-7-已回复");
        assertThat(e.getLink()).isEqualTo("/applications");
    }

    @Test
    @DisplayName("日程提醒：窗口内新事件发送、已提醒过的事件跳过（refId 判重）")
    void remindUpcomingEvents_dedupsByRefId() {
        InterviewEventEntity e = new InterviewEventEntity();
        e.setId(12L);
        e.setUserId("42");
        e.setTitle("字节一面");
        e.setInterviewAt(LocalDateTime.now().plusHours(24));
        when(eventRepository.findByStatusAndInterviewAtBetween(any(), any(), any()))
                .thenReturn(List.of(e));
        when(repository.existsByUserIdAndTypeAndRefId("42", NotificationEntity.TYPE_EVENT_REMINDER, "event-12"))
                .thenReturn(true);

        service.remindUpcomingEvents();
        verify(repository, never()).save(any());

        when(repository.existsByUserIdAndTypeAndRefId("42", NotificationEntity.TYPE_EVENT_REMINDER, "event-12"))
                .thenReturn(false);
        service.remindUpcomingEvents();
        ArgumentCaptor<NotificationEntity> cap = ArgumentCaptor.forClass(NotificationEntity.class);
        verify(repository).save(cap.capture());
        assertThat(cap.getValue().getRefId()).isEqualTo("event-12");
        assertThat(cap.getValue().getLink()).isEqualTo("/calendar");
    }

    @Test
    @DisplayName("列表：未读数与条目一次返回；已读/全部已读委托仓储")
    void list_and_mark() {
        when(repository.findByUserIdOrderByCreatedAtDesc("42", org.springframework.data.domain.PageRequest.of(0, 20)))
                .thenReturn(List.of());
        when(repository.countByUserIdAndReadFalse("42")).thenReturn(3L);

        Map<String, Object> result = service.myNotifications("42", 20);
        assertThat(result.get("unread")).isEqualTo(3L);

        when(repository.markRead(5L, "42")).thenReturn(1);
        assertThat(service.markRead("42", 5L)).isTrue();
        when(repository.markRead(5L, "42")).thenReturn(0);
        assertThat(service.markRead("42", 5L)).isFalse(); // 他人通知 → 防越权

        when(repository.markAllRead("42")).thenReturn(4);
        assertThat(service.markAllRead("42")).isEqualTo(4);
    }

    @Test
    @DisplayName("清理：删除保留窗口之外的行")
    void cleanup_deletesExpired() {
        when(repository.deleteByCreatedAtBefore(any())).thenReturn(2);
        service.cleanup();
        verify(repository).deleteByCreatedAtBefore(any());
    }
}
