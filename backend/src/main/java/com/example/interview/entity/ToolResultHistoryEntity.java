package com.example.interview.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/**
 * 工具结果历史实体（v2.2.6，体验审计缺失功能 M05/M06）。
 *
 * <p>此前 JD 拆解 / 差距诊断 / 求职信生成 / 谈薪助手都是「一次性」AI 调用：
 * 生成结果离开页面即丢失，与简历分析（/resume/history）、面试记录（/history）的
 * 数据留存能力不对等。本表用一张通用表沉淀这四类工具的结果，
 * {@code tool} 字段区分类型：{@code JD_ANALYZE} / {@code GAP} / {@code LETTER} / {@code SALARY}。
 *
 * <p>设计要点：
 * <ul>
 *   <li><b>后端只做存取</b>：AI 调用成功后由前端显式保存（payload 存输入快照、
 *       result 存原始输出），后端不解析业务结构、不做二次加工；</li>
 *   <li><b>字段长度双重约束</b>：列宽 + 服务层截断，防止单条历史灌爆存储；</li>
 *   <li><b>userId 恒来自 JWT</b>，与全站 IDOR 防护口径一致。</li>
 * </ul>
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "tool_result_history", indexes = {
        @Index(name = "idx_tool_history_user", columnList = "user_id"),
        @Index(name = "idx_tool_history_user_tool", columnList = "user_id, tool")
})
public class ToolResultHistoryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 所属用户 ID（JWT subject） */
    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    /** 工具类型：JD_ANALYZE / GAP / LETTER / SALARY */
    @Column(name = "tool", nullable = false, length = 32)
    private String tool;

    /** 展示标题（目标岗位 / JD 摘要 / 场景名），列表页识别用 */
    @Column(name = "title", nullable = false, length = 200)
    private String title;

    /** 输入快照 JSON（JD 文本、简历文本或谈薪表单），供「复用输入」 */
    @Column(name = "payload", columnDefinition = "TEXT")
    private String payload;

    /** 原始输出（AI 返回的 JSON / Markdown 文本），供回看 */
    @Column(name = "result", columnDefinition = "TEXT")
    private String result;

    @CreationTimestamp
    @Column(name = "created_at")
    private LocalDateTime createdAt;
}
