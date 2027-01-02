package com.example.interview.service;

import com.example.interview.common.ResourceNotFoundException;
import com.example.interview.entity.FeedbackEntity;
import com.example.interview.repository.FeedbackRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("FeedbackService 单元测试（v1.103.0 · 意见反馈闭环）")
class FeedbackServiceTest {

    @Mock
    private FeedbackRepository repository;

    @InjectMocks
    private FeedbackService service;

    @Test
    @DisplayName("提交：类型归一大写、默认 OPEN、联系方式截断到 128")
    void submit_savesNormalized() {
        FeedbackEntity saved = FeedbackEntity.builder().id(1L).build();
        when(repository.save(any())).thenReturn(saved);

        FeedbackEntity e = service.submit("42", " bug ",
                "  投递看板在手机上横向溢出  ".repeat(1),
                "x".repeat(200));

        assertThat(e).isSameAs(saved);
        org.mockito.ArgumentCaptor<FeedbackEntity> cap =
                org.mockito.ArgumentCaptor.forClass(FeedbackEntity.class);
        org.mockito.Mockito.verify(repository).save(cap.capture());
        assertThat(cap.getValue().getType()).isEqualTo("BUG");
        assertThat(cap.getValue().getContent()).isEqualTo("投递看板在手机上横向溢出");
        assertThat(cap.getValue().getStatus()).isEqualTo("OPEN");
        assertThat(cap.getValue().getContact()).hasSize(128);
    }

    @Test
    @DisplayName("提交：空内容 / 非法类型 → 400 语义的 IllegalArgumentException")
    void submit_validates() {
        assertThatThrownBy(() -> service.submit("42", "BUG", "   ", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("反馈内容");
        assertThatThrownBy(() -> service.submit("42", "SPAM", "内容", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("反馈类型非法");
    }

    @Test
    @DisplayName("处理：状态非法 → 400；反馈不存在 → 404；RESOLVED 记录处理时间")
    void process_validatesAndRecords() {
        assertThatThrownBy(() -> service.process(1L, "DONE", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("处理状态非法");
        when(repository.findById(99L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.process(99L, "RESOLVED", null))
                .isInstanceOf(ResourceNotFoundException.class);

        FeedbackEntity e = FeedbackEntity.builder().id(1L).status("OPEN").build();
        when(repository.findById(1L)).thenReturn(Optional.of(e));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        FeedbackEntity processed = service.process(1L, "resolved", "已修复，感谢反馈");
        assertThat(processed.getStatus()).isEqualTo("RESOLVED");
        assertThat(processed.getReply()).isEqualTo("已修复，感谢反馈");
        assertThat(processed.getResolvedAt()).isNotNull();
    }

    @Test
    @DisplayName("我的反馈与后台分页委托仓储")
    void mine_and_adminList() {
        when(repository.findByUserIdOrderByCreatedAtDesc("42")).thenReturn(List.of());
        assertThat(service.mine("42")).isEmpty();

        when(repository.findAll(any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of()));
        assertThat(service.adminList(null, 0, 10).getTotalElements()).isZero();
        when(repository.findByStatusIgnoreCase(anyString(), any(PageRequest.class)))
                .thenReturn(new PageImpl<>(List.of()));
        assertThat(service.adminList("open", 0, 10).getTotalElements()).isZero();
    }

    @Test
    @DisplayName("v2.3.0 M10：清理测试反馈 —— 预览不删除，apply 只删除命中的测试数据")
    void purgeTestFeedback_dryRunThenApply() {
        FeedbackEntity test = FeedbackEntity.builder().id(1L).content("体验测试反馈：这是一条自动化测试反馈，请忽略").build();
        FeedbackEntity real = FeedbackEntity.builder().id(2L).content("投递看板在手机上会横向溢出，希望修复").build();
        when(repository.findAll()).thenReturn(List.of(test, real));

        var preview = service.purgeTestFeedback(true);
        assertThat(preview.get("dryRun")).isEqualTo(true);
        assertThat(preview.get("count")).isEqualTo(1);
        org.mockito.Mockito.verify(repository, org.mockito.Mockito.never()).deleteAll(any());

        var applied = service.purgeTestFeedback(false);
        assertThat(applied.get("removed")).isEqualTo(1);
        @SuppressWarnings("unchecked")
        var cap = org.mockito.ArgumentCaptor.forClass(List.class);
        org.mockito.Mockito.verify(repository).deleteAll(cap.capture());
        assertThat(cap.getValue()).hasSize(1);
    }
}
