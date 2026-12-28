package com.example.interview.service;

import com.example.interview.common.BusinessException;
import com.example.interview.entity.NotificationPreferenceEntity;
import com.example.interview.repository.NotificationPreferenceRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("NotificationPreferenceService 测试（M-06 通知偏好）")
class NotificationPreferenceServiceTest {

    @Mock
    private NotificationPreferenceRepository repository;

    @InjectMocks
    private NotificationPreferenceService service;

    @Test
    @DisplayName("无记录时返回默认偏好：全部开启，提前 7 天，免打扰关闭")
    void getOrDefault_defaults() {
        when(repository.findById("42")).thenReturn(Optional.empty());
        var pref = service.getOrDefault("42");
        assertThat(pref.getInAppEnabled()).isTrue();
        assertThat(pref.getDeadlineReminder()).isTrue();
        assertThat(pref.getDeadlineDays()).isEqualTo(7);
        assertThat(pref.getEventReminder()).isTrue();
        assertThat(pref.getApplicationReminder()).isTrue();
        assertThat(pref.getDndEnabled()).isFalse();
    }

    @Test
    @DisplayName("save：全字段更新并落库")
    void save_updatesAllFields() {
        when(repository.findById("42")).thenReturn(Optional.empty());
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        var pref = service.save("42", Map.of(
                "inAppEnabled", true,
                "deadlineReminder", true,
                "deadlineDays", 14,
                "eventReminder", false,
                "applicationReminder", true,
                "dndEnabled", true,
                "dndStartHour", 22,
                "dndEndHour", 8));
        assertThat(pref.getDeadlineDays()).isEqualTo(14);
        assertThat(pref.getEventReminder()).isFalse();
        assertThat(pref.getDndEnabled()).isTrue();
        assertThat(pref.getDndStartHour()).isEqualTo(22);
        assertThat(pref.getDndEndHour()).isEqualTo(8);
    }

    @Test
    @DisplayName("非法参数：提前天数/小时越界、布尔类型错误均返回 400")
    void save_rejectsInvalid() {
        when(repository.findById("42")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.save("42", Map.of("deadlineDays", 0)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.save("42", Map.of("deadlineDays", 31)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.save("42", Map.of("dndStartHour", 24)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.save("42", Map.of("dndEndHour", -1)))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.save("42", Map.of("inAppEnabled", "yes")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.save("42", Map.of("deadlineDays", "abc")))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("免打扰时段判定：同日区间与跨天区间")
    void inQuietHours_handlesOvernight() {
        var sameDay = NotificationPreferenceEntity.builder()
                .dndEnabled(true).dndStartHour(12).dndEndHour(14).build();
        assertThat(service.inQuietHours(sameDay, 13)).isTrue();
        assertThat(service.inQuietHours(sameDay, 15)).isFalse();
        assertThat(service.inQuietHours(NotificationPreferenceEntity.builder().dndEnabled(false).build(), 13)).isFalse();

        var overnight = NotificationPreferenceEntity.builder()
                .dndEnabled(true).dndStartHour(23).dndEndHour(7).build();
        assertThat(service.inQuietHours(overnight, 23)).isTrue();
        assertThat(service.inQuietHours(overnight, 3)).isTrue();
        assertThat(service.inQuietHours(overnight, 9)).isFalse();
    }
}
