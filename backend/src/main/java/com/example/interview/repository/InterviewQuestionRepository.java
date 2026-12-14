package com.example.interview.repository;

import com.example.interview.entity.InterviewQuestionEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * 面试题目 JPA Repository
 */
@Repository
public interface InterviewQuestionRepository extends JpaRepository<InterviewQuestionEntity, Long> {

    /** 查询指定会话的所有题目，按 ID 升序 */
    List<InterviewQuestionEntity> findBySessionIdOrderByIdAsc(String sessionId);

    /**
     * 查询多个会话的全部题目（v1.105.0 会话导出用，无分页）。
     *
     * <p>与分页版 {@link #findBySessionIdIn(Collection, Pageable)} 构成重载：导出场景
     * 需要一次性取全量（题目总量与用户会话数同阶，免费档可承受）。
     */
    List<InterviewQuestionEntity> findBySessionIdIn(Collection<String> sessionIds);

    /**
     * 分页查询多个会话的题目，按创建时间倒序（P1/S-02：聚合与计数下推数据库，
     * 避免全量加载后内存 limit 导致 total 失真）
     */
    Page<InterviewQuestionEntity> findBySessionIdIn(Collection<String> sessionIds, Pageable pageable);

    /**
     * 查询多个会话中评分低于阈值的题目，按创建时间倒序（P1/S-02：过滤下推数据库）。
     * SQL 语义上 evaluationScore 为 NULL 的行不满足 LessThan，自动排除，
     * 与原内存过滤 `evaluationScore != null && evaluationScore < threshold` 等价。
     */
    List<InterviewQuestionEntity> findBySessionIdInAndEvaluationScoreLessThanOrderByCreatedAtDesc(
            Collection<String> sessionIds, int threshold);

    /** 统计指定会话的题目数量 */
    long countBySessionId(String sessionId);

    /** 统计多个会话的题目总数（v1.105.0 批量删除回执用，先计数后删除） */
    long countBySessionIdIn(Collection<String> sessionIds);

    /** 删除指定会话的所有题目（级联删除场景） */
    void deleteBySessionId(String sessionId);

    /**
     * 批量删除多个会话的题目（G2：删除简历时级联清理其派生会话）。
     *
     * <p>刻意用批量而不是在循环里逐条 {@code deleteBySessionId}：后者是 N 次 DELETE，
     * 会话多的用户会明显变慢，且中途失败会留下「会话已删、题目还在」的半截状态
     * （整个方法在调用方的 @Transactional 内，批量语句失败即整体回滚）。
     */
    void deleteBySessionIdIn(Collection<String> sessionIds);

    /** 指定用户全部题目平均评分（子查询聚合，避免全量加载题目实体） */
    @Query("select avg(q.evaluationScore) from InterviewQuestionEntity q " +
            "where q.sessionId in (select s.sessionId from InterviewSessionEntity s where s.userId = :userId)")
    Double avgEvaluationScoreByUserId(@Param("userId") String userId);

    /**
     * 指定用户的题目总数（v1.34.1，P3-9）。
     *
     * <p>背景：智能体每轮对话都要把用户画像（题目总数/错题数/平均分）注入 System Prompt，
     * 而原实现走 {@code questionSummary}——它会加载该用户**全部**题目实体后在内存里流式聚合。
     * 对话越多、题库越大，单轮开销越高，且每轮都重复一次。改为数据库聚合后为常数级查询。
     */
    @Query("select count(q.id) from InterviewQuestionEntity q " +
            "where q.sessionId in (select s.sessionId from InterviewSessionEntity s where s.userId = :userId)")
    long countByUserId(@Param("userId") String userId);

    /** 指定用户评分低于阈值的题目数（v1.34.1，P3-9 智能体画像用） */
    @Query("select count(q.id) from InterviewQuestionEntity q " +
            "where q.evaluationScore is not null and q.evaluationScore < :threshold " +
            "and q.sessionId in (select s.sessionId from InterviewSessionEntity s where s.userId = :userId)")
    long countWrongByUserId(@Param("userId") String userId, @Param("threshold") int threshold);

    /**
     * 指定用户按分类的题目数与平均分（v1.34.1，P3-9 智能体画像用）。
     * 每行 [category, count, avgScore]，仅返回有评分的题目。
     */
    @Query("select q.category, count(q.id), avg(q.evaluationScore) from InterviewQuestionEntity q " +
            "where q.category is not null and q.evaluationScore is not null " +
            "and q.sessionId in (select s.sessionId from InterviewSessionEntity s where s.userId = :userId) " +
            "group by q.category")
    List<Object[]> categoryStatsByUserId(@Param("userId") String userId);

    /** 按会话聚合平均分与已评分题数（趋势图用）：每行 [sessionId, avg, count] */
    @Query("select q.sessionId, avg(q.evaluationScore), count(q.evaluationScore) " +
            "from InterviewQuestionEntity q " +
            "where q.sessionId in :sessionIds and q.evaluationScore is not null " +
            "group by q.sessionId")
    List<Object[]> avgScoreGroupBySession(@Param("sessionIds") Collection<String> sessionIds);

    /**
     * 指定用户题目汇总顶层聚合（v1.98.0：questionSummary 下推数据库）。
     * 恒返回一行 [total, answered, wrong]；answered 判定与原内存过滤一致
     * （userAnswer 非空且非全空白）。sum 无行时 JPQL 返回 null 而非 0，故用 coalesce 兜底。
     *
     * <p><b>返回 {@code List<Object[]>} 而非 {@code Object[]}（v1.106.1 线上 P1 修复）</b>：
     * Spring Data JPA 把数组返回类型当作「集合查询」，会执行 getResultList 再把
     * {@code List<Object[]>} 转成 {@code Object[]}——得到的是「长度 1、唯一元素是行数组」，
     * 于是调用方 {@code top[1]}/{@code top[2]} 直接抛 ArrayIndexOutOfBoundsException，
     * {@code /api/knowledge/question-summary} 稳定 500。改为 List 后语义明确：
     * 列表长度 = 行数，元素 = 该行的列数组。
     *
     * <p>注：TRIM 只去除 ASCII 空格，与 {@link String#isBlank()} 在「回答仅含
     * 制表符/全角空格」的极端输入下判定可能不同；此类回答几乎不存在，接受该差异。
     */
    @Query("select count(q.id), " +
            "coalesce(sum(case when q.userAnswer is not null and trim(q.userAnswer) <> '' then 1 else 0 end), 0), " +
            "coalesce(sum(case when q.evaluationScore is not null and q.evaluationScore < :threshold then 1 else 0 end), 0) " +
            "from InterviewQuestionEntity q " +
            "where q.sessionId in (select s.sessionId from InterviewSessionEntity s where s.userId = :userId)")
    List<Object[]> summaryTopByUserId(@Param("userId") String userId, @Param("threshold") int threshold);

    /**
     * 指定用户按分类的汇总聚合（v1.98.0）：每行 [category, total, answered, wrong, avgScore]。
     * 仅统计 category 非空的题目，与原内存过滤一致；按题数降序对齐原展示顺序。
     */
    @Query("select q.category, count(q.id), " +
            "coalesce(sum(case when q.userAnswer is not null and trim(q.userAnswer) <> '' then 1 else 0 end), 0), " +
            "coalesce(sum(case when q.evaluationScore is not null and q.evaluationScore < :threshold then 1 else 0 end), 0), " +
            "avg(q.evaluationScore) " +
            "from InterviewQuestionEntity q " +
            "where q.category is not null " +
            "and q.sessionId in (select s.sessionId from InterviewSessionEntity s where s.userId = :userId) " +
            "group by q.category " +
            "order by count(q.id) desc")
    List<Object[]> categorySummaryByUserId(@Param("userId") String userId, @Param("threshold") int threshold);

    /**
     * 指定用户按难度的汇总聚合（v1.98.0）：每行 [difficulty, total, answered, wrong, avgScore]。
     * 原实现为 HashMap 顺序（不确定），现按题数降序输出使前端展示顺序稳定。
     */
    @Query("select q.difficulty, count(q.id), " +
            "coalesce(sum(case when q.userAnswer is not null and trim(q.userAnswer) <> '' then 1 else 0 end), 0), " +
            "coalesce(sum(case when q.evaluationScore is not null and q.evaluationScore < :threshold then 1 else 0 end), 0), " +
            "avg(q.evaluationScore) " +
            "from InterviewQuestionEntity q " +
            "where q.difficulty is not null " +
            "and q.sessionId in (select s.sessionId from InterviewSessionEntity s where s.userId = :userId) " +
            "group by q.difficulty " +
            "order by count(q.id) desc")
    List<Object[]> difficultySummaryByUserId(@Param("userId") String userId, @Param("threshold") int threshold);
}
