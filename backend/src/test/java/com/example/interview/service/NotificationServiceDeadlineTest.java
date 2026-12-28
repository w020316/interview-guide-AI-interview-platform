package com.example.interview.service;

import com.example.interview.entity.JobFavoriteEntity;
import com.example.interview.entity.NotificationEntity;
import com.example.interview.repository.JobFavoriteRepository;
import com.example.interview.repository.NotificationRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("NotificationService 收藏截止提醒测试（M-06）")
class NotificationServiceDeadlineTest {

    @Mock
    private NotificationRepository repository;
    @Mock
    private com.example.interview.repository.InterviewEventRepository eventRepository;
    @Mock
    private JobFavoriteRepository favoriteRepository;
    @Mock
    private NotificationPreferenceService preferenceService;

    @InjectMocks
    private NotificationService service;

    @Test
    @DisplayName("截止提醒：仅对窗口内且未重复的收藏生成通知")
    void remindFavoriteDeadlines_windowAndDedup() {
        LocalDate today = LocalDate.now();
        var fav = JobFavoriteEntity.builder()
                .id(9L).userId("42").title("Java 后端").companyName("示例公司")
                .deadline(today.plusDays(3)).build();
        when(favoriteRepository.findAll()).thenReturn(List.of(fav));
        when(preferenceService.getOrDefault("42")).thenReturn(
                com.example.interview.entity.NotificationPreferenceEntity.builder()
                        .userId("42").inAppEnabled(true).deadlineReminder(true)
                        .deadlineDays(7).dndEnabled(false).build());
        String refId = "deadline-9-" + today;
        when(repository.existsByUserIdAndTypeAndRefId("42", NotificationEntity.TYPE_DEADLINE_REMINDER, refId))
                .thenReturn(false);

        service.remindFavoriteDeadlines();

        org.mockito.ArgumentCaptor<NotificationEntity> cap =
                org.mockito.ArgumentCaptor.forClass(NotificationEntity.class);
        verify(repository).save(cap.capture());
        assertThat(cap.getValue().getType()).isEqualTo(NotificationEntity.TYPE_DEADLINE_REMINDER);
        assertThat(cap.getValue().getRefId()).isEqualTo(refId);
        assertThat(cap.getValue().getLink()).isEqualTo("/favorites");
        assertThat(cap.getValue().getBody()).contains("3 天后截止");
    }

    @Test
    @DisplayName("关闭提醒或处于免打扰时不生成通知")
    void remindFavoriteDeadlines_respectsPreferences() {
        var fav = JobFavoriteEntity.builder()
                .id(10L).userId("42").title("Java 后端").companyName("示例公司")
                .deadline(LocalDate.now().plusDays(1)).build();
        when(favoriteRepository.findAll()).thenReturn(List.of(fav));
        when(preferenceService.getOrDefault("42")).thenReturn(
                com.example.interview.entity.NotificationPreferenceEntity.builder()
                        .userId("42").inAppEnabled(true).deadlineReminder(false)
                        .deadlineDays(7).build());
        service.remindFavoriteDeadlines();
        org.mockito.Mockito.verifyNoInteractions(repository);
    }
}
