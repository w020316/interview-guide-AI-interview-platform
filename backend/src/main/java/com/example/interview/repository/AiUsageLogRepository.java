package com.example.interview.repository;

import com.example.interview.entity.AiUsageLogEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

/**
 * AI 调用用量审计 Repository（v1.101.0）。
 *
 * <p>聚合全部走 JPQL / Java 侧归组：按天分组刻意不在 SQL 里用 {@code DATE()}——
 * H2（本地/测试）与 PostgreSQL（生产）方言不一致，会「本地绿、线上红」。
 */
@Repository
public interface AiUsageLogRepository extends JpaRepository<AiUsageLogEntity, Long> {

    /**
     * 用户用量排行榜（按请求数降序）。
     * 返回列：[userId, 请求数, 成功数, token 总数(提示+补全), 平均耗时 ms]
     */
    @Query("select u.userId, count(u), sum(case when u.success = true then 1 else 0 end), "
            + "sum(coalesce(u.promptTokens, 0) + coalesce(u.completionTokens, 0)), avg(u.durationMs) "
            + "from AiUsageLogEntity u "
            + "where u.createdAt >= :since and u.userId is not null "
            + "group by u.userId order by count(u) desc")
    List<Object[]> leaderboard(@Param("since") LocalDateTime since, Pageable pageable);

    /**
     * 全站汇总。返回列：[总请求数, 成功数, token 总数, 平均耗时 ms, 活跃用户数]
     * （无数据时 sum/avg 为 null、count 为 0，由调用方转 0）
     */
    @Query("select count(u), sum(case when u.success = true then 1 else 0 end), "
            + "sum(coalesce(u.promptTokens, 0) + coalesce(u.completionTokens, 0)), avg(u.durationMs), "
            + "count(distinct u.userId) "
            + "from AiUsageLogEntity u where u.createdAt >= :since")
    List<Object[]> summary(@Param("since") LocalDateTime since);

    /** 趋势明细：[createdAt, 该次 token 总数]。按天归组在 Java 侧做（方言无关） */
    @Query("select u.createdAt, coalesce(u.promptTokens, 0) + coalesce(u.completionTokens, 0) "
            + "from AiUsageLogEntity u where u.createdAt >= :since")
    List<Object[]> rowsForTrend(@Param("since") LocalDateTime since);

    /** 数据保留清理：删除早于 before 的记录，返回删除条数 */
    @Modifying
    @Query("delete from AiUsageLogEntity u where u.createdAt < :before")
    int deleteByCreatedAtBefore(@Param("before") LocalDateTime before);
    /** P3-11：排除指定测试用户集合后的全站汇总（excludeIds 不可为空列表，空时传 "__none__"） */
    @Query("select count(u), sum(case when u.success = true then 1 else 0 end), "
            + "sum(coalesce(u.promptTokens, 0) + coalesce(u.completionTokens, 0)), avg(u.durationMs), "
            + "count(distinct u.userId) from AiUsageLogEntity u "
            + "where u.createdAt >= :since and u.userId not in :excludeIds")
    List<Object[]> summaryExcluding(@Param("since") LocalDateTime since,
                                    @Param("excludeIds") java.util.Collection<String> excludeIds);

    @Query("select u.userId, count(u), sum(case when u.success = true then 1 else 0 end), "
            + "sum(coalesce(u.promptTokens, 0) + coalesce(u.completionTokens, 0)), avg(u.durationMs) "
            + "from AiUsageLogEntity u "
            + "where u.createdAt >= :since and u.userId is not null and u.userId not in :excludeIds "
            + "group by u.userId order by count(u) desc")
    List<Object[]> leaderboardExcluding(@Param("since") LocalDateTime since,
                                        @Param("excludeIds") java.util.Collection<String> excludeIds,
                                        Pageable pageable);

    @Query("select u.createdAt, coalesce(u.promptTokens, 0) + coalesce(u.completionTokens, 0) "
            + "from AiUsageLogEntity u where u.createdAt >= :since and u.userId not in :excludeIds")
    List<Object[]> rowsForTrendExcluding(@Param("since") LocalDateTime since,
                                         @Param("excludeIds") java.util.Collection<String> excludeIds);

    @Modifying
    @Query("delete from AiUsageLogEntity u where u.userId = :userId")
    int deleteByUserId(@Param("userId") String userId);
}
