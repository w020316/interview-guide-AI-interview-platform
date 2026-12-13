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
 * 意见反馈实体（v1.103.0，缺失功能清单 #4：站内反馈闭环）。
 *
 * <p>此前仅展示邮箱引导——用户反馈散落在邮件里，没有状态、没有回复、没有沉淀。
 * 现在反馈落库：用户可提交、可查看处理状态；管理员在后台处理并回复。
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "feedback", indexes = {
        @Index(name = "idx_feedback_user", columnList = "user_id"),
        @Index(name = "idx_feedback_status", columnList = "status")
})
public class FeedbackEntity {

    /** 反馈类型取值（前端下拉与后台筛选共用） */
    public static final String[] TYPES = {"BUG", "IMPROVEMENT", "OTHER"};
    /** 处理状态取值 */
    public static final String[] STATUSES = {"OPEN", "PROCESSING", "RESOLVED"};

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 提交人（JWT subject）；匿名预留为 null（当前仅登录用户可提交） */
    @Column(name = "user_id", length = 64)
    private String userId;

    /** 类型：BUG / IMPROVEMENT / OTHER */
    @Column(name = "type", nullable = false, length = 16)
    private String type;

    /** 反馈内容（上限 2000 字，服务层截断校验） */
    @Column(name = "content", nullable = false, length = 2000)
    private String content;

    /** 联系方式（可选，用户自行填写邮箱/微信等） */
    @Column(name = "contact", length = 128)
    private String contact;

    /** 处理状态：OPEN / PROCESSING / RESOLVED */
    @Column(name = "status", nullable = false, length = 16)
    private String status;

    /** 官方回复（处理完成时填写） */
    @Column(name = "reply", length = 1000)
    private String reply;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "resolved_at")
    private LocalDateTime resolvedAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
        if (status == null) {
            status = "OPEN";
        }
    }
}
