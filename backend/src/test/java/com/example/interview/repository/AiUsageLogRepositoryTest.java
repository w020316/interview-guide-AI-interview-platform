package com.example.interview.repository;

import com.example.interview.entity.AiUsageLogEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link AiUsageLogRepository} 聚合查询的真实 SQL 测试（v1.101.0）。
 *
 * <h2>为什么必须起 JPA 而不是 mock</h2>
 * 排行榜/汇总是 JPQL 聚合（group by / case when / coalesce / count distinct），
 * H2 与 PostgreSQL 的类型提升差异（SUM→Long/BigDecimal、AVG→Double）只有真实执行
 * 才能验证；而「按天归组刻意放 Java 侧」正是为了避免 DATE() 方言坑——本测试锁住
 * 「JPQL 本身方言无关」这一前提。
 */
@DataJpaTest
@ActiveProfiles("local")
@DisplayName("AiUsageLogRepository 聚合查询（v1.101.0 · AI 用量看板）")
class AiUsageLogRepositoryTest {

    @Autowired
    private AiUsageLogRepository repository;

    private AiUsageLogEntity row(String userId, boolean success, long durationMs,
                                 Long prompt, Long completion, LocalDateTime at) {
        AiUsageLogEntity e = new AiUsageLogEntity();
        e.setUserId(userId);
        e.setSuccess(success);
        e.setDurationMs(durationMs);
        e.setPromptTokens(prompt);
        e.setCompletionTokens(completion);
        e.setCreatedAt(at);
        return e;
    }

    @Test
    @DisplayName("汇总：请求数/成功数/token 总量/平均耗时/活跃用户数")
    void summary_aggregates() {
        LocalDateTime now = LocalDateTime.now();
        repository.saveAll(List.of(
                row("1", true, 1000L, 10L, 20L, now.minusHours(1)),
                row("1", false, 500L, null, 5L, now.minusHours(2)),
                row("2", true, 2000L, 30L, 40L, now.minusHours(3))));
        repository.flush();

        Object[] s = repository.summary(now.minusDays(1)).get(0);
        assertThat(((Number) s[0]).longValue()).isEqualTo(3);
        assertThat(((Number) s[1]).longValue()).isEqualTo(2);
        // token：coalesce(null)=0 → (10+20)+(0+5)+(30+40)=105
        assertThat(((Number) s[2]).longValue()).isEqualTo(105);
        // 平均耗时 (1000+500+2000)/3
        assertThat(((Number) s[3]).doubleValue()).isEqualTo(1166.67, org.assertj.core.data.Offset.offset(0.01));
        assertThat(((Number) s[4]).longValue()).isEqualTo(2);
    }

    @Test
    @DisplayName("排行榜：按请求数降序，token 汇总正确")
    void leaderboard_ordersByRequests() {
        LocalDateTime now = LocalDateTime.now();
        // 用户 2：1 次；用户 1：3 次 → 用户 1 排第一
        repository.saveAll(List.of(
                row("1", true, 1000L, 10L, 10L, now.minusHours(1)),
                row("1", false, 1000L, null, null, now.minusHours(2)),
                row("1", true, 1000L, 20L, null, now.minusHours(3)),
                row("2", true, 500L, 100L, 100L, now.minusHours(1))));
        repository.flush();

        List<Object[]> board = repository.leaderboard(now.minusDays(1), PageRequest.of(0, 20));
        assertThat(board).hasSize(2);
        assertThat(board.get(0)[0]).isEqualTo("1");
        assertThat(((Number) board.get(0)[1]).longValue()).isEqualTo(3);
        // 用户 1 token：(10+10)+0+(20+0)=40
        assertThat(((Number) board.get(0)[3]).longValue()).isEqualTo(40);
        assertThat(board.get(1)[0]).isEqualTo("2");
        assertThat(((Number) board.get(1)[3]).longValue()).isEqualTo(200);
    }

    @Test
    @DisplayName("排行榜分页：top 1 只返回一条")
    void leaderboard_paginates() {
        LocalDateTime now = LocalDateTime.now();
        repository.saveAll(List.of(
                row("1", true, 100L, null, null, now),
                row("2", true, 100L, null, null, now)));
        repository.flush();

        List<Object[]> board = repository.leaderboard(now.minusDays(1), PageRequest.of(0, 1));
        assertThat(board).hasSize(1);
    }

    @Test
    @DisplayName("趋势明细：createdAt + 该次 token 总数（null 记 0）")
    void rowsForTrend_returnsRows() {
        LocalDateTime now = LocalDateTime.now();
        repository.saveAll(List.of(
                row("1", true, 100L, 5L, 7L, now.minusHours(1)),
                row("2", false, 100L, null, null, now.minusHours(2))));
        repository.flush();

        List<Object[]> rows = repository.rowsForTrend(now.minusDays(1));
        assertThat(rows).hasSize(2);
        long tokens = rows.stream()
                .mapToLong(r -> ((Number) r[1]).longValue())
                .sum();
        assertThat(tokens).isEqualTo(12);
    }

    @Test
    @DisplayName("保留清理：只删窗口之前的数据")
    void deleteByCreatedAtBefore_removesOnlyExpired() {
        LocalDateTime now = LocalDateTime.now();
        repository.saveAll(List.of(
                row("1", true, 100L, null, null, now.minusDays(200)),
                row("2", true, 100L, null, null, now.minusDays(1))));
        repository.flush();

        assertThat(repository.deleteByCreatedAtBefore(now.minusDays(90))).isEqualTo(1);
        assertThat(repository.count()).isEqualTo(1);
    }
}
