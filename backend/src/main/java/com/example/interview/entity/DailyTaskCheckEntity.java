package com.example.interview.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 每日任务勾选实体（v2.2.8，体验审计缺失功能 M07）。
 *
 * <p>首页「今日任务」的勾选此前只写 localStorage：换设备 / 换浏览器即丢失，
 * 也被明确标注为「本机清单，不代表平台已记录完成」。本表把勾选状态按
 * <b>用户 + 日期 + 任务标识</b> 落到账号，实现跨设备同步。
 *
 * <p>设计要点：
 * <ul>
 *   <li><b>只存「已勾选」的行</b>：取消勾选 = 删除该行，表体积与真实勾选数成正比；</li>
 *   <li><b>唯一约束 (user_id, task_date, task_key)</b> 兜底并发双击，重复写入幂等；</li>
 *   <li><b>task_key 是前端任务项的稳定标识</b>（如 {@code FOLLOW_UP:12} 或内置建议项
 *       {@code resume}），后端不解析其业务含义，只负责存取，避免两端口径漂移；</li>
 *   <li>语义边界：勾选是「自我提醒」，不等于平台业务完成记录——前端文案仍需如实说明。</li>
 * </ul>
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "daily_task_check",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_daily_task_check_user_date_key",
                columnNames = {"user_id", "task_date", "task_key"}),
        indexes = {
                @Index(name = "idx_daily_task_check_user_date", columnList = "user_id, task_date")
        })
public class DailyTaskCheckEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 所属用户 ID（JWT subject） */
    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    /** 任务所属的自然日（按用户本地日期写入，客户端传 YYYY-MM-DD） */
    @Column(name = "task_date", nullable = false)
    private LocalDate taskDate;

    /** 任务稳定标识（前端生成，最长 200） */
    @Column(name = "task_key", nullable = false, length = 200)
    private String taskKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
