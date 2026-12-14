package com.example.interview.repository;

import com.example.interview.entity.InterviewQuestionEntity;
import com.example.interview.entity.InterviewSessionEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 题目汇总聚合查询的真实 SQL 验证（v1.106.x 线上 P1：/api/knowledge/question-summary 稳定 500）。
 *
 * <p>此前仅有 Service 层单测（mock 仓库），三条聚合 JPQL 从未在真实数据库上执行过，
 * 线上 500 无法被任何测试捕获。本测试用 H2 真库执行三查询，锁定：
 * <ol>
 *   <li>{@code summaryTopByUserId} 单行多列投影能正常返回 [total, answered, wrong]；</li>
 *   <li>按分类 / 难度分组的聚合行长度为 5 且数值口径正确；</li>
 *   <li>空用户（无题目）时顶层聚合返回 0 而非 null。</li>
 * </ol>
 */
@DataJpaTest
@ActiveProfiles("local")
@DisplayName("题目汇总聚合查询：真实 SQL 可执行且口径正确")
class InterviewQuestionSummaryQueryTest {

    @Autowired
    private InterviewQuestionRepository questionRepository;

    @Autowired
    private InterviewSessionRepository sessionRepository;

    private void seed() {
        sessionRepository.saveAndFlush(InterviewSessionEntity.builder()
                .sessionId("s-1")
                .userId("user-1")
                .build());

        questionRepository.saveAll(List.of(
                question("s-1", "Java基础", "EASY", "回答一", 80),
                question("s-1", "Java基础", "MEDIUM", null, 40),
                question("s-1", "项目深挖", "HARD", "回答三", null)));
        questionRepository.flush();
    }

    private static InterviewQuestionEntity question(String sessionId, String category, String difficulty,
                                                    String userAnswer, Integer score) {
        return InterviewQuestionEntity.builder()
                .sessionId(sessionId)
                .question("q")
                .category(category)
                .difficulty(difficulty)
                .userAnswer(userAnswer)
                .evaluationScore(score)
                .build();
    }

    @Test
    @DisplayName("顶层聚合：单行三列投影可执行，total/answered/wrong 口径正确")
    void summaryTop_shouldReturnSingleRow() {
        seed();

        List<Object[]> rows = questionRepository.summaryTopByUserId("user-1", 60);

        assertThat(rows).hasSize(1);
        Object[] top = rows.get(0);
        assertThat(top).hasSize(3);
        assertThat(((Number) top[0]).longValue()).isEqualTo(3L);
        assertThat(((Number) top[1]).longValue()).isEqualTo(2L);
        assertThat(((Number) top[2]).longValue()).isEqualTo(1L);
    }

    @Test
    @DisplayName("分组聚合：每行 5 列，avgScore 与分组统计正确")
    void groupSummary_shouldReturnFiveColumns() {
        seed();

        List<Object[]> byCategory = questionRepository.categorySummaryByUserId("user-1", 60);
        List<Object[]> byDifficulty = questionRepository.difficultySummaryByUserId("user-1", 60);

        assertThat(byCategory).isNotEmpty();
        assertThat(byCategory).allSatisfy(row -> assertThat(row).hasSize(5));
        assertThat(byDifficulty).isNotEmpty();
        assertThat(byDifficulty).allSatisfy(row -> assertThat(row).hasSize(5));

        Object[] java = byCategory.stream()
                .filter(r -> "Java基础".equals(r[0]))
                .findFirst()
                .orElseThrow();
        assertThat(((Number) java[1]).longValue()).isEqualTo(2L);
        assertThat(((Number) java[2]).longValue()).isEqualTo(1L);
        assertThat(((Number) java[3]).longValue()).isEqualTo(1L);
        assertThat(((Number) java[4]).doubleValue()).isEqualTo(60.0);
    }

    @Test
    @DisplayName("空用户：顶层聚合仍返回一行且计数为 0（coalesce 兜底生效）")
    void summaryTop_emptyUser_shouldReturnZeroRow() {
        List<Object[]> rows = questionRepository.summaryTopByUserId("nobody", 60);

        assertThat(rows).hasSize(1);
        Object[] top = rows.get(0);
        assertThat(top).hasSize(3);
        assertThat(((Number) top[0]).longValue()).isZero();
        assertThat(((Number) top[1]).longValue()).isZero();
        assertThat(((Number) top[2]).longValue()).isZero();
    }
}
