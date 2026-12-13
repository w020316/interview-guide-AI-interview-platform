package com.example.interview.service;

import com.example.interview.entity.AgentConversationEntity;
import com.example.interview.entity.InterviewSessionEntity;
import com.example.interview.repository.AgentConversationRepository;
import com.example.interview.repository.AgentMessageRepository;
import com.example.interview.repository.AiTaskRepository;
import com.example.interview.repository.DataImportLogRepository;
import com.example.interview.repository.FavoriteQuestionRepository;
import com.example.interview.repository.InterviewEventRepository;
import com.example.interview.repository.InterviewQuestionRepository;
import com.example.interview.repository.InterviewSessionRepository;
import com.example.interview.repository.JobApplicationRepository;
import com.example.interview.repository.JobFavoriteRepository;
import com.example.interview.repository.ResumeDocumentRepository;
import com.example.interview.repository.ResumeRepository;
import com.example.interview.repository.StoryBankRepository;
import com.example.interview.repository.UserAiSettingRepository;
import com.example.interview.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AccountDeletionService 单元测试（v1.100.0 · 自助注销账号）")
class AccountDeletionServiceTest {

    private static final String USER_ID = "42";

    @Mock private InterviewSessionRepository sessionRepository;
    @Mock private InterviewQuestionRepository questionRepository;
    @Mock private ResumeRepository resumeRepository;
    @Mock private ResumeDocumentRepository resumeDocumentRepository;
    @Mock private JobApplicationRepository applicationRepository;
    @Mock private InterviewEventRepository eventRepository;
    @Mock private FavoriteQuestionRepository favoriteQuestionRepository;
    @Mock private StoryBankRepository storyBankRepository;
    @Mock private JobFavoriteRepository jobFavoriteRepository;
    @Mock private AgentConversationRepository agentConversationRepository;
    @Mock private AgentMessageRepository agentMessageRepository;
    @Mock private AiTaskRepository aiTaskRepository;
    @Mock private DataImportLogRepository importLogRepository;
    @Mock private UserAiSettingRepository userAiSettingRepository;
    @Mock private UserRepository userRepository;
    @Mock private RagSearchService ragSearchService;

    @InjectMocks private AccountDeletionService service;

    private void stubEmpty() {
        lenient().when(sessionRepository.findByUserIdOrderByCreatedAtDesc(anyString())).thenReturn(List.of());
        lenient().when(resumeRepository.findByUserIdOrderByCreatedAtDesc(anyString())).thenReturn(List.of());
        lenient().when(resumeDocumentRepository.findByUserIdOrderByUpdatedAtDesc(anyString())).thenReturn(List.of());
        lenient().when(applicationRepository.findByUserIdOrderByUpdatedAtDesc(anyString())).thenReturn(List.of());
        lenient().when(eventRepository.findByUserIdOrderByInterviewAtAsc(anyString())).thenReturn(List.of());
        lenient().when(favoriteQuestionRepository.findByUserIdOrderByCreatedAtDesc(anyString())).thenReturn(List.of());
        lenient().when(storyBankRepository.findByUserIdOrderByUpdatedAtDesc(anyString())).thenReturn(List.of());
        lenient().when(jobFavoriteRepository.findByUserIdOrderByCreatedAtDesc(anyString())).thenReturn(List.of());
        lenient().when(agentConversationRepository.findByUserIdOrderByUpdatedAtDesc(anyString())).thenReturn(List.of());
        lenient().when(aiTaskRepository.deleteByUserId(anyString())).thenReturn(0);
        lenient().when(importLogRepository.deleteByUserId(anyString())).thenReturn(0);
        lenient().when(ragSearchService.purgeUserDocuments(anyString())).thenReturn(0);
    }

    @Test
    @DisplayName("空数据用户：只删 AI Key 设置与账号行，不调用任何集合删除")
    void deleteEmptyUser() {
        stubEmpty();

        Map<String, Object> counts = service.deleteAccount(USER_ID);

        assertThat(counts.get("interviewSessions")).isEqualTo(0);
        assertThat(counts.get("resumes")).isEqualTo(0);
        verify(userAiSettingRepository).deleteById(USER_ID);
        verify(userRepository).deleteById(42L);
        verify(agentMessageRepository, never()).deleteByConversationIdIn(anyCollection());
        verify(questionRepository, never()).deleteBySessionIdIn(anyCollection());
    }

    @Test
    @DisplayName("有数据用户：先删消息与会话题目，最后删账号行")
    void deleteUserWithData() {
        stubEmpty();
        InterviewSessionEntity s = new InterviewSessionEntity();
        s.setSessionId("sess-1");
        s.setUserId(USER_ID);
        when(sessionRepository.findByUserIdOrderByCreatedAtDesc(USER_ID)).thenReturn(List.of(s));
        when(questionRepository.countByUserId(USER_ID)).thenReturn(7L);

        AgentConversationEntity conv = new AgentConversationEntity();
        conv.setId(9L);
        conv.setUserId(USER_ID);
        conv.setTitle("t");
        when(agentConversationRepository.findByUserIdOrderByUpdatedAtDesc(USER_ID)).thenReturn(List.of(conv));

        Map<String, Object> counts = service.deleteAccount(USER_ID);

        assertThat(counts.get("interviewSessions")).isEqualTo(1);
        assertThat(counts.get("interviewQuestions")).isEqualTo(7L);
        assertThat(counts.get("agentConversations")).isEqualTo(1);
        // 消息先于会话删除（多对一父级约束）
        verify(agentMessageRepository).deleteByConversationIdIn(List.of(9L));
        verify(agentConversationRepository).deleteAll(List.of(conv));
        verify(sessionRepository).deleteAll(List.of(s));
        verify(questionRepository).deleteBySessionIdIn(List.of("sess-1"));
        verify(userRepository).deleteById(42L);
    }

    @Test
    @DisplayName("向量库有文档：清理向量并同步清检索缓存")
    void purgesVectorsAndSearchCache() {
        stubEmpty();
        when(ragSearchService.purgeUserDocuments(USER_ID)).thenReturn(5);

        Map<String, Object> counts = service.deleteAccount(USER_ID);

        assertThat(counts.get("knowledgeDocuments")).isEqualTo(5);
        verify(ragSearchService).clearSearchCache();
    }

    @Test
    @DisplayName("向量层无文档：不触发检索缓存清空")
    void noCacheClearWhenNoVectors() {
        stubEmpty();

        service.deleteAccount(USER_ID);

        verify(ragSearchService, never()).clearSearchCache();
    }
}
