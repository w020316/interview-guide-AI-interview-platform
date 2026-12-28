package com.example.interview.service;

import com.example.interview.common.ResourceNotFoundException;
import com.example.interview.entity.InterviewQuestionEntity;
import com.example.interview.entity.InterviewSessionEntity;
import com.example.interview.repository.InterviewQuestionRepository;
import com.example.interview.repository.InterviewSessionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * M-02：模拟面试下游全链路在隔离环境（Mockito）的回归覆盖。
 *
 * <p>覆盖「建会话 → 保存题目 → 作答与评分落库 → 结束会话 → 导出 / 错题本 / 成长画像 → 批量删除」，
 * 与真实出题任务（P1-02 已修）解耦，确保出题恢复后下游每一步契约可靠。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("模拟面试下游链路隔离回归测试（M-02）")
class InterviewDownstreamFlowTest {

    @Mock private InterviewSessionRepository sessionRepository;
    @Mock private InterviewQuestionRepository questionRepository;

    @InjectMocks
    private InterviewSessionService service;

    private InterviewSessionEntity session(String userId) {
        return InterviewSessionEntity.builder()
                .sessionId("sess-1").userId(userId).jobDescription("Java 后端")
                .status("ONGOING").build();
    }

    @Test
    @DisplayName("建会话 → 保存题目 → 作答评分 → 结束会话")
    void fullDownstreamFlow() {
        when(sessionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        var created = service.createSession("42", "Java 后端", null);
        assertThat(created.getStatus()).isEqualTo("ONGOING");
        assertThat(created.getSessionId()).isNotBlank();

        var sess = session("42");
        when(sessionRepository.findBySessionId("sess-1")).thenReturn(Optional.of(sess));
        when(questionRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));
        var q = InterviewQuestionEntity.builder().question("讲讲 HashMap").category("Java 基础").build();
        var saved = service.saveQuestions("sess-1", List.of(q), "42");
        assertThat(saved).hasSize(1);
        assertThat(q.getSessionId()).isEqualTo("sess-1");

        when(questionRepository.findById(7L)).thenReturn(Optional.of(q));
        when(questionRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        var answered = service.saveAnswer(7L, "数组+链表+红黑树", 88, "{\"完整性\":90}", "42");
        assertThat(answered.getEvaluationScore()).isEqualTo(88);
        assertThat(answered.getEvalDetail()).contains("完整性");

        when(sessionRepository.save(sess)).thenReturn(sess);
        assertThat(service.finishSession("sess-1", "42").getStatus()).isEqualTo("FINISHED");
    }

    @Test
    @DisplayName("越权防护：他人会话不可写题、不可作答、不可结束")
    void ownershipGuards() {
        var sess = session("42");
        when(sessionRepository.findBySessionId("sess-1")).thenReturn(Optional.of(sess));
        assertThatThrownBy(() -> service.saveQuestions("sess-1", List.of(), "99"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.finishSession("sess-1", "99"))
                .isInstanceOf(IllegalArgumentException.class);

        var q = InterviewQuestionEntity.builder().id(7L).sessionId("sess-1").question("Q").build();
        when(questionRepository.findById(7L)).thenReturn(Optional.of(q));
        assertThatThrownBy(() -> service.saveAnswer(7L, "A", 80, null, "99"))
                .isInstanceOf(IllegalArgumentException.class);
        when(questionRepository.findById(8L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.saveAnswer(8L, "A", 80, null, "42"))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("错题本 / 成长画像 / 导出：下游统计口径")
    void wrongBookAndExport() {
        when(questionRepository.countByUserId("42")).thenReturn(10L);
        when(questionRepository.countWrongByUserId("42", 60)).thenReturn(3L);
        when(questionRepository.avgEvaluationScoreByUserId("42")).thenReturn(72.5);
        var profile = service.questionProfile("42", 60);
        assertThat(profile.get("totalQuestions")).isEqualTo(10L);
        assertThat(profile.get("wrongQuestions")).isEqualTo(3L);
        assertThat(profile.get("averageScore")).isEqualTo(72.5);

        var sess = session("42");
        when(sessionRepository.findByUserIdOrderByCreatedAtDesc("42")).thenReturn(List.of(sess));
        when(questionRepository.findBySessionIdIn(List.of("sess-1"))).thenReturn(List.of(
                InterviewQuestionEntity.builder().id(1L).sessionId("sess-1").question("Q1").build()));
        var exported = service.exportSessions("42");
        assertThat(exported).hasSize(1);
        assertThat(exported.get(0).get("questions") instanceof List<?> l && l.size() == 1).isTrue();
    }

    @Test
    @DisplayName("批量删除校验：数量不符或含他人会话均拒绝")
    void batchDeleteGuards() {
        var sess = session("42");
        when(sessionRepository.findBySessionIdIn(List.of("sess-1"))).thenReturn(List.of(sess));
        when(questionRepository.countBySessionIdIn(List.of("sess-1"))).thenReturn(2L);
        var result = service.batchDeleteSessions(List.of("sess-1"), "42");
        assertThat(result.get("deletedSessions")).isEqualTo(1L);
        assertThat(result.get("deletedQuestions")).isEqualTo(2L);
        verify(questionRepository).deleteBySessionIdIn(List.of("sess-1"));

        when(sessionRepository.findBySessionIdIn(List.of("sess-1", "sess-2"))).thenReturn(List.of(sess));
        assertThatThrownBy(() -> service.batchDeleteSessions(List.of("sess-1", "sess-2"), "42"))
                .isInstanceOf(ResourceNotFoundException.class);

        when(sessionRepository.findBySessionIdIn(List.of("sess-1"))).thenReturn(List.of(session("99")));
        assertThatThrownBy(() -> service.batchDeleteSessions(List.of("sess-1"), "42"))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }
}
