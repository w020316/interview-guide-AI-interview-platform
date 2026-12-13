package com.example.interview.service;

import com.example.interview.entity.AiUsageLogEntity;
import com.example.interview.repository.AiUsageLogRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * AI 调用用量记录器（v1.101.0，管理端 AI 用量看板）。
 *
 * <h2>记录点</h2>
 * {@code SelfKeyAwareChatModel}（全站唯一 ChatModel 汇聚点，自持 Key 与平台降级链都经过它）。
 * 每次模型调用结束（成功 / 异常 / 流取消）写一行 {@link AiUsageLogEntity}。
 *
 * <h2>边界</h2>
 * <ul>
 *   <li><b>绝不外抛</b>：记录失败只留 debug 日志——审计是旁路，不能让用量观测影响 AI 主链路；</li>
 *   <li><b>保留窗口</b>：默认 90 天，每日 04:00 清理过期行，防无界增长（512MB 容器约束）；</li>
 *   <li><b>token 口径</b>：上游返回 usage 才记，未返回时留 null（前端展示「—」），不估算。</li>
 * </ul>
 */
@Component
public class AiUsageRecorder {

    private static final Logger log = LoggerFactory.getLogger(AiUsageRecorder.class);

    @Autowired(required = false)
    private AiUsageLogRepository repository;

    @Value("${app.ai-usage.retention-days:90}")
    private int retentionDays;

    /** 供测试替换时钟观察 */
    void setRepository(AiUsageLogRepository repository) {
        this.repository = repository;
    }

    /**
     * 记录一次模型调用。
     *
     * @param userId    用户 ID（无认证上下文可为 null）
     * @param success   是否成功完成
     * @param startMs   调用开始时间（{@code System.currentTimeMillis()}）
     * @param promptTokens   提示词 token（上游未返回 usage 时为 null）
     * @param completionTokens 补全 token（上游未返回 usage 时为 null）
     */
    public void record(String userId, boolean success, long startMs, Long promptTokens, Long completionTokens) {
        try {
            if (repository == null) {
                return;
            }
            AiUsageLogEntity e = new AiUsageLogEntity();
            e.setUserId(userId);
            e.setSuccess(success);
            e.setDurationMs(Math.max(0, System.currentTimeMillis() - startMs));
            e.setPromptTokens(clampTokens(promptTokens));
            e.setCompletionTokens(clampTokens(completionTokens));
            e.setCreatedAt(LocalDateTime.now());
            repository.save(e);
        } catch (Exception ex) {
            log.debug("AI 用量记录失败（旁路不影响主链路）：{}", ex.getMessage());
        }
    }

    /** 无 usage 的失败路径快捷入口 */
    public void recordFailure(String userId, long startMs) {
        record(userId, false, startMs, null, null);
    }

    /** 每日清理：删除保留窗口之外的行 */
    @Scheduled(cron = "0 0 4 * * *")
    public void cleanup() {
        try {
            if (repository == null) {
                return;
            }
            int n = repository.deleteByCreatedAtBefore(LocalDateTime.now().minusDays(retentionDays));
            if (n > 0) {
                log.info("AI 用量日志清理完成：删除 {} 条（保留窗口 {} 天）", n, retentionDays);
            }
        } catch (Exception ex) {
            log.warn("AI 用量日志清理失败：{}", ex.getMessage());
        }
    }

    private static Long clampTokens(Long v) {
        return v == null || v < 0 ? null : v;
    }
}
