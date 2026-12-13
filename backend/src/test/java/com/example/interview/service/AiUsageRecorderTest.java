package com.example.interview.service;

import com.example.interview.entity.AiUsageLogEntity;
import com.example.interview.repository.AiUsageLogRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AiUsageRecorder 单元测试（v1.101.0 · AI 用量旁路记录）")
class AiUsageRecorderTest {

    @Mock
    private AiUsageLogRepository repository;

    private AiUsageRecorder newRecorder() {
        AiUsageRecorder r = new AiUsageRecorder();
        r.setRepository(repository);
        return r;
    }

    @Test
    @DisplayName("记录成功调用：字段完整、负数 token 钳为 null")
    void record_savesEntity() {
        AiUsageRecorder r = newRecorder();
        long start = System.currentTimeMillis();

        r.record("42", true, start, 10L, 20L);

        ArgumentCaptor<AiUsageLogEntity> cap = ArgumentCaptor.forClass(AiUsageLogEntity.class);
        verify(repository).save(cap.capture());
        AiUsageLogEntity e = cap.getValue();
        assertThat(e.getUserId()).isEqualTo("42");
        assertThat(e.getSuccess()).isTrue();
        assertThat(e.getDurationMs()).isGreaterThanOrEqualTo(0);
        assertThat(e.getPromptTokens()).isEqualTo(10L);
        assertThat(e.getCompletionTokens()).isEqualTo(20L);
        assertThat(e.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("负数 token（上游异常值）钳为 null，不落库脏数据")
    void record_negativeTokensClamped() {
        AiUsageRecorder r = newRecorder();

        r.record("42", true, System.currentTimeMillis(), -1L, null);

        ArgumentCaptor<AiUsageLogEntity> cap = ArgumentCaptor.forClass(AiUsageLogEntity.class);
        verify(repository).save(cap.capture());
        assertThat(cap.getValue().getPromptTokens()).isNull();
        assertThat(cap.getValue().getCompletionTokens()).isNull();
    }

    @Test
    @DisplayName("仓储异常被吞掉：审计是旁路，绝不影响 AI 主链路")
    void record_repositoryFailureSwallowed() {
        AiUsageRecorder r = newRecorder();
        when(repository.save(any(AiUsageLogEntity.class)))
                .thenThrow(new RuntimeException("db down"));

        assertThatCode(() -> r.record("42", true, System.currentTimeMillis(), 1L, 1L))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("失败路径：recordFailure 记 success=false 且无 token")
    void recordFailure_marksFailure() {
        AiUsageRecorder r = newRecorder();

        r.recordFailure("42", System.currentTimeMillis());

        ArgumentCaptor<AiUsageLogEntity> cap = ArgumentCaptor.forClass(AiUsageLogEntity.class);
        verify(repository).save(cap.capture());
        assertThat(cap.getValue().getSuccess()).isFalse();
        assertThat(cap.getValue().getUserId()).isEqualTo("42");
    }

    @Test
    @DisplayName("清理：删除保留窗口之前的行")
    void cleanup_deletesExpired() {
        AiUsageRecorder r = newRecorder();
        when(repository.deleteByCreatedAtBefore(any())).thenReturn(5);

        r.cleanup();

        verify(repository).deleteByCreatedAtBefore(any());
    }

    @Test
    @DisplayName("无仓储（切片/纯单测环境）：record 与 cleanup 均为空操作")
    void nullRepository_isNoOp() {
        AiUsageRecorder r = new AiUsageRecorder();

        assertThatCode(() -> {
            r.record("42", true, System.currentTimeMillis(), 1L, 1L);
            r.recordFailure("42", System.currentTimeMillis());
            r.cleanup();
        }).doesNotThrowAnyException();

        verify(repository, never()).save(any());
    }
}
