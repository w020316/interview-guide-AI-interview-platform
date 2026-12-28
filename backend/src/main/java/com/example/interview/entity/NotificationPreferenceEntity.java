package com.example.interview.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 站内通知偏好（v1.113.1，M-06）。
 *
 * <p>无记录时按「全部开启、截止前 7 天、免打扰关闭」默认值处理，
 * 因此存量用户无需迁移即可获得提醒能力。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "notification_pref")
public class NotificationPreferenceEntity {

    @Id
    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    /** 站内通知总开关 */
    @Builder.Default
    @Column(name = "in_app_enabled", nullable = false)
    private Boolean inAppEnabled = true;

    /** 收藏岗位截止提醒开关 */
    @Builder.Default
    @Column(name = "deadline_reminder", nullable = false)
    private Boolean deadlineReminder = true;

    /** 截止前多少天提醒（1–30，默认 7） */
    @Builder.Default
    @Column(name = "deadline_days", nullable = false)
    private Integer deadlineDays = 7;

    /** 面试日程提醒开关 */
    @Builder.Default
    @Column(name = "event_reminder", nullable = false)
    private Boolean eventReminder = true;

    /** 投递状态回执开关 */
    @Builder.Default
    @Column(name = "application_reminder", nullable = false)
    private Boolean applicationReminder = true;

    /** 免打扰开关 */
    @Builder.Default
    @Column(name = "dnd_enabled", nullable = false)
    private Boolean dndEnabled = false;

    /** 免打扰起始小时（0–23，默认 23） */
    @Builder.Default
    @Column(name = "dnd_start_hour", nullable = false)
    private Integer dndStartHour = 23;

    /** 免打扰结束小时（0–23，默认 7；允许跨天，如 23→7） */
    @Builder.Default
    @Column(name = "dnd_end_hour", nullable = false)
    private Integer dndEndHour = 7;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    void touch() {
        if (updatedAt == null) {
            updatedAt = LocalDateTime.now();
        }
    }
}
