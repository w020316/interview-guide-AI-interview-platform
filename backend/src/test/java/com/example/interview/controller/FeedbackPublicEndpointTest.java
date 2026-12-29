package com.example.interview.controller;

import com.example.interview.common.Result;
import com.example.interview.entity.FeedbackEntity;
import com.example.interview.service.FeedbackService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FeedbackPublicEndpointTest {

    @Mock
    private FeedbackService feedbackService;

    private FeedbackController controller;

    @BeforeEach
    void setUp() {
        controller = new FeedbackController(feedbackService);
        ReflectionTestUtils.setField(controller, "limitPerHour", 5);
        ReflectionTestUtils.setField(controller, "guestLimitPerHour", 3);
        controller.initLimiter();
    }

    private HttpServletRequest req(String ip) {
        HttpServletRequest r = org.mockito.Mockito.mock(HttpServletRequest.class);
        org.mockito.Mockito.when(r.getRemoteAddr()).thenReturn(ip);
        return r;
    }

    @Test
    @DisplayName("P2-04：游客匿名反馈可提交（userId=null，附带页面来源前缀），不进入个人反馈列表")
    void guestSubmitSuccess() {
        Map<String, Object> body = new HashMap<>();
        body.put("type", "bug");
        body.put("content", "404 页面点击反馈按钮没有任何反应");
        body.put("contact", "guest@example.com");
        body.put("page", "/non-existent-page");
        FeedbackEntity saved = FeedbackEntity.builder().id(99L).userId(null).content("x").status("OPEN").build();
        when(feedbackService.submit(isNull(), eq("bug"), org.mockito.ArgumentMatchers.anyString(), eq("guest@example.com")))
                .thenReturn(saved);

        Result<FeedbackEntity> res = controller.submitPublic(body, req("10.0.0.1"));

        assertThat(res.code()).isEqualTo(200);
        assertThat(res.data().getId()).isEqualTo(99L);
        ArgumentCaptor<String> contentCap = ArgumentCaptor.forClass(String.class);
        verify(feedbackService).submit(isNull(), eq("bug"), contentCap.capture(), eq("guest@example.com"));
        assertThat(contentCap.getValue()).startsWith("[游客反馈 · 页面 /non-existent-page]").contains("404 页面点击反馈按钮");
    }

    @Test
    @DisplayName("P2-04：少于 10 字、超长、包含 script 标签的游客反馈被明确拒绝")
    void guestValidationRejectsBadInput() {
        Map<String, Object> body = new HashMap<>();
        body.put("content", "太短");
        assertThatThrownBy(() -> controller.submitPublic(body, req("10.0.0.2")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("10 个字");

        body.put("content", "这是一个正常长度的反馈内容但包含<script>alert(1)</script>");
        assertThatThrownBy(() -> controller.submitPublic(body, req("10.0.0.2")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("脚本代码");

        body.put("content", "长".repeat(1801));
        assertThatThrownBy(() -> controller.submitPublic(body, req("10.0.0.2")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("1800 字");
        verifyNoInteractions(feedbackService);
    }

    @Test
    @DisplayName("P2-04：游客按 IP 限流 3 次/小时，第 4 次抛限流异常，不影响其它 IP")
    void guestRateLimitPerIp() {
        Map<String, Object> body = Map.of("content", "这是一个足够长度的游客测试反馈");
        when(feedbackService.submit(any(), any(), any(), any()))
                .thenReturn(FeedbackEntity.builder().id(1L).status("OPEN").build());
        HttpServletRequest ipA = req("10.1.1.1");

        for (int i = 0; i < 3; i++) {
            controller.submitPublic(body, ipA);
        }
        assertThatThrownBy(() -> controller.submitPublic(body, ipA))
                .isInstanceOf(com.example.interview.common.RateLimitExceededException.class);

        // 不同 IP 不受影响
        controller.submitPublic(body, req("10.1.1.2"));
        verify(feedbackService, times(4)).submit(isNull(), any(), any(), any());
    }
}
