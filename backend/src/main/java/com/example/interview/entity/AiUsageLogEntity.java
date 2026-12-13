package com.example.interview.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * AI 调用用量审计表（v1.101.0，管理端 AI 用量看板的数据源）。
 *
 * <p><b>为什么落库而不是 Micrometer tag</b>：给 {@code ai.call.count} 加 {@code userId} tag
 * 会让指标基数随用户数无界增长（Micrometer 的反模式），512MB 容器下不可接受。
 * 落 DB 的行增长由 {@code AiUsageRecorder#cleanup()} 定期清理兜底（默认保留 90 天）。
 *
 * <p>记录点在 {@code SelfKeyAwareChatModel}（全站唯一 ChatModel 汇聚点），每成功/失败
 * 一次模型调用写一行。业务类型维度不在此表——类型分布沿用既有全局 Micrometer 计数。
 */
@Data
@NoArgsConstructor
@Entity
@Table(name = "ai_usage_log", indexes = {
        @Index(name = "idx_ai_usage_user", columnList = "user_id"),
        @Index(name = "idx_ai_usage_created", columnList = "created_at")
})
public class AiUsageLogEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 用户 ID（JWT subject）；定时任务等无认证上下文的调用为 null */
    @Column(name = "user_id", length = 64)
    private String userId;

    /** 调用是否成功（异常/取消/超时均为 false） */
    @Column(name = "success", nullable = false, columnDefinition = "boolean default false")
    private Boolean success = false;

    /** 端到端耗时（毫秒） */
    @Column(name = "duration_ms", nullable = false)
    private Long durationMs = 0L;

    /** 提示词 token 数；上游未返回 usage 时为 null */
    @Column(name = "prompt_tokens")
    private Long promptTokens;

    /** 补全 token 数；上游未返回 usage 时为 null */
    @Column(name = "completion_tokens")
    private Long completionTokens;

    /** 记录时间（由记录器显式赋值，不用 @CreationTimestamp：聚合按天分组依赖它） */
    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
