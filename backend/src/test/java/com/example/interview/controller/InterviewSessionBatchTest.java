package com.example.interview.controller;

import com.example.interview.common.ResourceNotFoundException;
import com.example.interview.interceptor.RateLimitInterceptor;
import com.example.interview.security.JwtUtil;
import com.example.interview.service.InterviewSessionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * v1.105.0（缺失功能清单 #9：会话批量清理与导出）的两个新端点契约测试：
 * <ul>
 *   <li>{@code POST /api/session/batch-delete} —— 归属校验在 service 层 fail-fast，
 *       越权抛 AccessDeniedException → 真 403（与 SessionDeleteControllerTest 里
 *       controller 层 Result.error(403) 的「假 403」形态区分）；</li>
 *   <li>{@code GET /api/session/export} —— 导出全部会话+题目（前端按所选过滤）。</li>
 * </ul>
 */
@WebMvcTest(controllers = InterviewSessionController.class,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration")
@DisplayName("会话批量删除与导出（v1.105.0 #9）")
class InterviewSessionBatchTest {

    private static final String USER_ID = "1";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean private InterviewSessionService sessionService;
    @MockitoBean private RateLimitInterceptor rateLimitInterceptor;
    /** JwtAuthFilter 在切片内会被装配，它依赖 JwtUtil；缺了上下文起不来 */
    @MockitoBean private JwtUtil jwtUtil;

    @BeforeEach
    void setUp() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(USER_ID, null, List.of()));
        when(rateLimitInterceptor.preHandle(any(), any(), any())).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private String body(String json) {
        return json;
    }

    @Test
    @DisplayName("batch-delete：合法请求 → 200，透出 deletedSessions/deletedQuestions")
    void batchDelete_ok() throws Exception {
        when(sessionService.batchDeleteSessions(eq(List.of("a", "b")), eq(USER_ID)))
                .thenReturn(Map.of("deletedSessions", 2L, "deletedQuestions", 7L));

        mockMvc.perform(post("/api/session/batch-delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("{\"sessionIds\":[\"a\",\"b\"]}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.deletedSessions").value(2))
                .andExpect(jsonPath("$.data.deletedQuestions").value(7));

        verify(sessionService).batchDeleteSessions(List.of("a", "b"), USER_ID);
    }

    @Test
    @DisplayName("batch-delete：sessionIds 缺失/为空 → 400，不触达 service")
    void batchDelete_empty_returns400() throws Exception {
        mockMvc.perform(post("/api/session/batch-delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("{}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        mockMvc.perform(post("/api/session/batch-delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("{\"sessionIds\":[]}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(sessionService, never()).batchDeleteSessions(any(), any());
    }

    @Test
    @DisplayName("batch-delete：超过 100 场 → 400")
    void batchDelete_tooMany_returns400() throws Exception {
        StringBuilder ids = new StringBuilder("[");
        for (int i = 0; i < 101; i++) {
            if (i > 0) ids.append(',');
            ids.append('"').append("s").append(i).append('"');
        }
        ids.append(']');

        mockMvc.perform(post("/api/session/batch-delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("{\"sessionIds\":" + ids + "}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));

        verify(sessionService, never()).batchDeleteSessions(any(), any());
    }

    @Test
    @DisplayName("batch-delete：越权（service 层 fail-fast）→ 真 403")
    void batchDelete_foreignSession_returns403() throws Exception {
        when(sessionService.batchDeleteSessions(any(), eq(USER_ID)))
                .thenThrow(new org.springframework.security.access.AccessDeniedException("无权删除他人会话"));

        mockMvc.perform(post("/api/session/batch-delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("{\"sessionIds\":[\"x\"]}")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    @DisplayName("batch-delete：部分会话不存在（service 层 fail-fast）→ 真 404")
    void batchDelete_missingSession_returns404() throws Exception {
        when(sessionService.batchDeleteSessions(any(), eq(USER_ID)))
                .thenThrow(new ResourceNotFoundException("部分会话不存在，已取消本次批量删除"));

        mockMvc.perform(post("/api/session/batch-delete")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("{\"sessionIds\":[\"ghost\"]}")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
    }

    @Test
    @DisplayName("export：返回全部会话与题目结构")
    void export_ok() throws Exception {
        when(sessionService.exportSessions(eq(USER_ID))).thenReturn(List.of(Map.of(
                "sessionId", "abc",
                "jobDescription", "Java 后端",
                "questions", List.of(Map.of("question", "HashMap 底层？")))));

        mockMvc.perform(get("/api/session/export"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data[0].sessionId").value("abc"))
                .andExpect(jsonPath("$.data[0].questions[0].question").value("HashMap 底层？"));
    }
}
