package com.example.interview.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 站内通知实体（v1.103.0，缺失功能清单 #5：消息通知中心）。
 *
 * <p>当前两类触发源：
 * <ol>
 *   <li>投递状态变更（用户自己推进状态时生成，作为操作回执）；</li>
 *   <li>面试日程临近（每日定时扫描 48 小时内 UPCOMING 日程，同一事件只提醒一次）。</li>
 * </ol>
 *
 * <p>{@code refId} 是去重锚点（如 {@code event-12}）：提醒类通知以它判重，
 * 保证「每日扫描」不会给同一场面试重复发提醒。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "notification", indexes = {
        @Index(name = "idx_notification_user", columnList = "user_id"),
        @Index(name = "idx_notification_created", columnList = "created_at")
})
public class NotificationEntity {

    /** 通知类型取值 */
    public static final String TYPE_APPLICATION_STATUS = "APPLICATION_STATUS";
    public static final String TYPE_EVENT_REMINDER = "EVENT_REMINDER";
    public static final String TYPE_DEADLINE_REMINDER = "DEADLINE_REMINDER";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 接收人（JWT subject） */
    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    /** 类型：APPLICATION_STATUS / EVENT_REMINDER */
    @Column(name = "type", nullable = false, length = 32)
    private String type;

    /** 标题（一行内） */
    @Column(name = "title", nullable = false, length = 120)
    private String title;

    /** 正文详情 */
    @Column(name = "body", length = 500)
    private String body;

    /** 去重锚点（如 event-12）；回执类通知可为 null */
    @Column(name = "ref_id", length = 64)
    private String refId;

    /** 前端跳转路径（可选，如 /calendar） */
    @Column(name = "link", length = 128)
    private String link;

    /** 是否已读 */
    @Builder.Default
    @Column(name = "read", nullable = false, columnDefinition = "boolean default false")
    private Boolean read = false;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
        if (read == null) {
            read = false;
        }
    }
}
