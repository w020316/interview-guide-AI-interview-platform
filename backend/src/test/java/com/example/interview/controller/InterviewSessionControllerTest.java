package com.example.interview.controller;

import com.example.interview.entity.InterviewQuestionEntity;
import com.example.interview.entity.InterviewSessionEntity;
import com.example.interview.interceptor.RateLimitInterceptor;
import com.example.interview.security.JwtUtil;
import com.example.interview.service.InterviewSessionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link InterviewSessionController} MockMvc 集成测试
 *
 * <p>覆盖 7 个端点：create/list/get/finish/questions(GET)/questions(POST)/answer。
 * 重点验证 IDOR（越权）防御：非本人会话返回 403。
 *
 * <p>关键点：
 * <ul>
 *   <li>@MockitoBean 隔离 InterviewSessionService</li>
 *   <li>IDOR 测试：mock getBySessionId 返回 userId 不匹配的会话，验证 403</li>
 *   <li>@MockitoBean RateLimitInterceptor 绕过限流</li>
 * </ul>
 */
@WebMvcTest(controllers = InterviewSessionController.class,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration")
class InterviewSessionControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private InterviewSessionService sessionService;

    @MockitoBean
    private JwtUtil jwtUtil;

    @MockitoBean
    private RateLimitInterceptor rateLimitInterceptor;

    private static final String USER_ID = "1";
    private static final String OTHER_USER_ID = "999";

    @BeforeEach
    void setUp() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(USER_ID, null, List.of()));
        when(rateLimitInterceptor.preHandle(any(), any(), any())).thenReturn(true);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Nested
    @DisplayName("POST /api/session/create 创建会话")
    class CreateSession {

        @Test
        @DisplayName("jobDescription 为空返回 400")
        void create_emptyJobDescription_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("jobDescription", ""));

            mockMvc.perform(post("/api/session/create")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("jobDescription 不能为空"));
        }

        @Test
        @DisplayName("jobDescription 缺失返回 400")
        void create_missingJobDescription_returns400() throws Exception {
            String body = "{}";

            mockMvc.perform(post("/api/session/create")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("jobDescription 不能为空"));
        }

        @Test
        @DisplayName("jobDescription 类型错误（数字/布尔/数组/对象）返回 400 而非 500（P1-03 回归）")
        void create_wrongTypeJobDescription_returns400() throws Exception {
            // 复现原缺陷输入形状：原实现 (String) req.get("jobDescription") 对这些值强转
            // 抛 ClassCastException → HTTP 500。修复后应为 400，并指明字段与期望类型。
            String[] bodies = {
                    "{\"jobDescription\":12345}",
                    "{\"jobDescription\":true}",
                    "{\"jobDescription\":[\"a\",\"b\"]}",
                    "{\"jobDescription\":{\"x\":1}}"
            };
            for (String body : bodies) {
                mockMvc.perform(post("/api/session/create")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(400))
                        .andExpect(jsonPath("$.message").value("jobDescription 类型错误，期望字符串"));
            }
        }

        @Test
        @DisplayName("合法入参返回 200 + 会话实体")
        void create_validInput_returns200() throws Exception {
            InterviewSessionEntity session = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(USER_ID)
                    .jobDescription("Java 后端").status("ONGOING").build();
            when(sessionService.createSession(USER_ID, "Java 后端", null))
                    .thenReturn(session);

            String body = objectMapper.writeValueAsString(Map.of("jobDescription", "Java 后端"));

            mockMvc.perform(post("/api/session/create")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.sessionId").value("s1"));
        }

        @Test
        @DisplayName("含 resumeId 返回 200")
        void create_withResumeId_returns200() throws Exception {
            InterviewSessionEntity session = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(USER_ID).resumeId(5L)
                    .jobDescription("Java 后端").status("ONGOING").build();
            when(sessionService.createSession(USER_ID, "Java 后端", 5L))
                    .thenReturn(session);

            String body = objectMapper.writeValueAsString(Map.of(
                    "jobDescription", "Java 后端", "resumeId", 5));

            mockMvc.perform(post("/api/session/create")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.resumeId").value(5));
        }
    }

    @Nested
    @DisplayName("GET /api/session/list 会话列表")
    class ListSessions {

        @Test
        @DisplayName("返回 200 + 会话列表")
        void list_returns200() throws Exception {
            InterviewSessionEntity s = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(USER_ID)
                    .jobDescription("Java 后端").status("FINISHED").build();
            when(sessionService.listByUser(USER_ID))
                    .thenReturn(List.of(s));

            mockMvc.perform(get("/api/session/list"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].sessionId").value("s1"));
        }

        @Test
        @DisplayName("空列表返回 200 + 空数组")
        void list_empty_returns200() throws Exception {
            when(sessionService.listByUser(USER_ID))
                    .thenReturn(List.of());

            mockMvc.perform(get("/api/session/list"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").isArray())
                    .andExpect(jsonPath("$.data.length()").value(0));
        }
    }

    @Nested
    @DisplayName("GET /api/session/{sessionId} 会话详情（IDOR 防御）")
    class GetSession {

        @Test
        @DisplayName("本人会话返回 200")
        void get_ownSession_returns200() throws Exception {
            InterviewSessionEntity s = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(USER_ID)
                    .jobDescription("Java 后端").build();
            when(sessionService.getBySessionId("s1"))
                    .thenReturn(s);

            mockMvc.perform(get("/api/session/s1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.sessionId").value("s1"));
        }

        @Test
        @DisplayName("他人会话返回 403（IDOR 防御）")
        void get_otherUserSession_returns403() throws Exception {
            InterviewSessionEntity s = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(OTHER_USER_ID)
                    .jobDescription("Java 后端").build();
            when(sessionService.getBySessionId("s1"))
                    .thenReturn(s);

            mockMvc.perform(get("/api/session/s1"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(403))
                    .andExpect(jsonPath("$.message").value("无权访问该会话"));
        }

        @Test
        @DisplayName("会话不存在返回 HTTP 404 + code 404（v1.48.0 统一口径）")
        void get_missingSession_returns404() throws Exception {
            when(sessionService.getBySessionId("no-such"))
                    .thenThrow(new com.example.interview.common.ResourceNotFoundException("会话不存在：no-such"));

            mockMvc.perform(get("/api/session/no-such"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value(404))
                    .andExpect(jsonPath("$.message").value("会话不存在：no-such"));
        }
    }

    @Nested
    @DisplayName("PUT /api/session/{sessionId}/finish 结束会话（IDOR 防御）")
    class FinishSession {

        @Test
        @DisplayName("本人会话返回 200")
        void finish_ownSession_returns200() throws Exception {
            InterviewSessionEntity s = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(USER_ID)
                    .jobDescription("Java 后端").status("ONGOING").build();
            InterviewSessionEntity finished = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(USER_ID)
                    .jobDescription("Java 后端").status("FINISHED").build();
            when(sessionService.getBySessionId("s1")).thenReturn(s);
            when(sessionService.finishSession("s1", USER_ID)).thenReturn(finished);

            mockMvc.perform(put("/api/session/s1/finish"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.status").value("FINISHED"));
        }

        @Test
        @DisplayName("他人会话返回 403（IDOR 防御）")
        void finish_otherUserSession_returns403() throws Exception {
            InterviewSessionEntity s = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(OTHER_USER_ID)
                    .jobDescription("Java 后端").build();
            when(sessionService.getBySessionId("s1")).thenReturn(s);

            mockMvc.perform(put("/api/session/s1/finish"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(403))
                    .andExpect(jsonPath("$.message").value("无权操作该会话"));
        }
    }

    @Nested
    @DisplayName("GET /api/session/{sessionId}/questions 会话题目（IDOR 防御）")
    class ListQuestions {

        @Test
        @DisplayName("本人会话返回 200 + 题目列表")
        void listQuestions_ownSession_returns200() throws Exception {
            InterviewSessionEntity s = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(USER_ID).build();
            InterviewQuestionEntity q = InterviewQuestionEntity.builder()
                    .id(1L).sessionId("s1").question("什么是多态？").build();
            when(sessionService.getBySessionId("s1")).thenReturn(s);
            when(sessionService.listQuestions("s1")).thenReturn(List.of(q));

            mockMvc.perform(get("/api/session/s1/questions"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].question").value("什么是多态？"));
        }

        @Test
        @DisplayName("他人会话返回 403（IDOR 防御）")
        void listQuestions_otherUserSession_returns403() throws Exception {
            InterviewSessionEntity s = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(OTHER_USER_ID).build();
            when(sessionService.getBySessionId("s1")).thenReturn(s);

            mockMvc.perform(get("/api/session/s1/questions"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(403));
        }
    }

    @Nested
    @DisplayName("POST /api/session/{sessionId}/questions 批量保存题目（IDOR 防御）")
    class SaveQuestions {

        @Test
        @DisplayName("题目列表为空返回 400")
        void saveQuestions_emptyList_returns400() throws Exception {
            InterviewSessionEntity s = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(USER_ID).build();
            when(sessionService.getBySessionId("s1")).thenReturn(s);

            String body = "[]";

            mockMvc.perform(post("/api/session/s1/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("题目列表不能为空"));
        }

        @Test
        @DisplayName("题目内容全为空返回 400")
        void saveQuestions_allBlank_returns400() throws Exception {
            InterviewSessionEntity s = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(USER_ID).build();
            when(sessionService.getBySessionId("s1")).thenReturn(s);

            String body = objectMapper.writeValueAsString(List.of(
                    Map.of("question", ""),
                    Map.of("question", "  ")));

            mockMvc.perform(post("/api/session/s1/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("题目内容不能为空"));
        }

        @Test
        @DisplayName("本人会话合法入参返回 200")
        void saveQuestions_ownSession_returns200() throws Exception {
            InterviewSessionEntity s = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(USER_ID).build();
            when(sessionService.getBySessionId("s1")).thenReturn(s);
            InterviewQuestionEntity saved = InterviewQuestionEntity.builder()
                    .id(1L).sessionId("s1").question("什么是多态？").build();
            when(sessionService.saveQuestions(any(String.class), any(), any()))
                    .thenReturn(List.of(saved));

            String body = objectMapper.writeValueAsString(List.of(
                    Map.of("question", "什么是多态？", "category", "Java 基础")));

            mockMvc.perform(post("/api/session/s1/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].question").value("什么是多态？"));
        }

        @Test
        @DisplayName("AI 真实返回体（keyPoints 为字符串数组）能正常保存，不再 400 —— P0-01 回归")
        void saveQuestions_withKeyPointsArray_returns200() throws Exception {
            // 背景：AI 出题返回的每题带 keyPoints: string[]，
            // 而本端点原签名是 List<Map<String,String>> → Jackson 反序列化失败 → 400
            // 「请求体格式错误，请检查 JSON 语法」，整批题目落不了库，
            // 连带历史/错题本/趋势全空。此用例锁定该修复。
            InterviewSessionEntity s = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(USER_ID).build();
            when(sessionService.getBySessionId("s1")).thenReturn(s);
            when(sessionService.saveQuestions(any(String.class), any(), any()))
                    .thenAnswer(inv -> inv.getArgument(1));

            String body = objectMapper.writeValueAsString(List.of(
                    Map.of("question", "缓存一致性怎么保证？",
                            "category", "项目深挖",
                            "difficulty", "MEDIUM",
                            "keyPoints", List.of("Cache-Aside", "延迟双删"),
                            "referenceAnswer", "Cache-Aside")));

            mockMvc.perform(post("/api/session/s1/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].question").value("缓存一致性怎么保证？"));

            // keyPoints 需被归一化为文本存库（实体列是 String，AI 给的是数组）
            org.mockito.ArgumentCaptor<List<InterviewQuestionEntity>> captor =
                    org.mockito.ArgumentCaptor.forClass(List.class);
            org.mockito.Mockito.verify(sessionService).saveQuestions(any(String.class), captor.capture(), any());
            InterviewQuestionEntity savedEntity = captor.getValue().get(0);
            org.assertj.core.api.Assertions.assertThat(savedEntity.getKeyPoints())
                    .as("keyPoints 数组应被序列化为 JSON 文本，而不是丢失或抛异常")
                    .contains("Cache-Aside")
                    .contains("延迟双删");
            org.assertj.core.api.Assertions.assertThat(savedEntity.getReferenceAnswer())
                    .isEqualTo("Cache-Aside");
        }

        @Test
        @DisplayName("他人会话返回 403（IDOR 防御）")
        void saveQuestions_otherUserSession_returns403() throws Exception {
            InterviewSessionEntity s = InterviewSessionEntity.builder()
                    .id(1L).sessionId("s1").userId(OTHER_USER_ID).build();
            when(sessionService.getBySessionId("s1")).thenReturn(s);

            String body = objectMapper.writeValueAsString(List.of(
                    Map.of("question", "什么是多态？")));

            mockMvc.perform(post("/api/session/s1/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(403));
        }
    }

    @Nested
    @DisplayName("POST /api/session/answer 保存回答")
    class SaveAnswer {

        @Test
        @DisplayName("questionId 缺失返回 400")
        void saveAnswer_missingQuestionId_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("userAnswer", "我的回答"));

            mockMvc.perform(post("/api/session/answer")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("questionId 不能为空"));
        }

        @Test
        @DisplayName("userAnswer 为空返回 400")
        void saveAnswer_emptyUserAnswer_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of(
                    "questionId", 1, "userAnswer", ""));

            mockMvc.perform(post("/api/session/answer")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("userAnswer 不能为空"));
        }

        @Test
        @DisplayName("userAnswer 类型错误（数字）返回 400 而非 500（P1-03 回归）")
        void saveAnswer_wrongTypeUserAnswer_returns400() throws Exception {
            String body = "{\"questionId\":1,\"userAnswer\":12345}";

            mockMvc.perform(post("/api/session/answer")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("userAnswer 类型错误，期望字符串"));
        }

        @Test
        @DisplayName("合法入参返回 200 + 已保存题目")
        void saveAnswer_validInput_returns200() throws Exception {
            InterviewQuestionEntity saved = InterviewQuestionEntity.builder()
                    .id(1L).sessionId("s1").question("什么是多态？")
                    .userAnswer("多态是...").evaluationScore(85).build();
            when(sessionService.saveAnswer(1L, "多态是...", 85, null, USER_ID))
                    .thenReturn(saved);

            String body = objectMapper.writeValueAsString(Map.of(
                    "questionId", 1, "userAnswer", "多态是...", "evaluationScore", 85));

            mockMvc.perform(post("/api/session/answer")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.evaluationScore").value(85));
        }

        @Test
        @DisplayName("无评分字段合法入参返回 200")
        void saveAnswer_withoutScore_returns200() throws Exception {
            InterviewQuestionEntity saved = InterviewQuestionEntity.builder()
                    .id(1L).sessionId("s1").question("什么是多态？")
                    .userAnswer("多态是...").build();
            when(sessionService.saveAnswer(1L, "多态是...", null, null, USER_ID))
                    .thenReturn(saved);

            String body = objectMapper.writeValueAsString(Map.of(
                    "questionId", 1, "userAnswer", "多态是..."));

            mockMvc.perform(post("/api/session/answer")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.userAnswer").value("多态是..."));
        }

        @Test
        @DisplayName("带合法 evalDetail（维度明细 JSON）返回 200 并透传（第三批 A）")
        void saveAnswer_withValidEvalDetail_returns200() throws Exception {
            String detail = "{\"completeness\":72,\"accuracy\":65,\"expression\":60,\"improvements\":[\"补结果\"]}";
            InterviewQuestionEntity saved = InterviewQuestionEntity.builder()
                    .id(1L).sessionId("s1").question("什么是多态？")
                    .userAnswer("多态是...").evaluationScore(68).evalDetail(detail).build();
            when(sessionService.saveAnswer(1L, "多态是...", 68, detail, USER_ID))
                    .thenReturn(saved);

            String body = objectMapper.writeValueAsString(Map.of(
                    "questionId", 1, "userAnswer", "多态是...", "evaluationScore", 68,
                    "evalDetail", detail));

            mockMvc.perform(post("/api/session/answer")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.evalDetail").value(detail));
        }

        @Test
        @DisplayName("evalDetail 非法 JSON 返回 400（第三批 A）")
        void saveAnswer_invalidEvalDetailJson_returns400() throws Exception {
            String body = "{\"questionId\":1,\"userAnswer\":\"回答\",\"evalDetail\":\"{not json}\"}";

            mockMvc.perform(post("/api/session/answer")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("evalDetail 必须是合法 JSON"));
        }

        @Test
        @DisplayName("evalDetail 超过 4000 字返回 400（第三批 A）")
        void saveAnswer_tooLongEvalDetail_returns400() throws Exception {
            String longJson = "{\"note\":\"" + "a".repeat(4100) + "\"}";
            String body = objectMapper.writeValueAsString(Map.of(
                    "questionId", 1, "userAnswer", "回答", "evalDetail", longJson));

            mockMvc.perform(post("/api/session/answer")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("evalDetail 不能超过 4000 字"));
        }

        @Test
        @DisplayName("evalDetail 类型错误（数字）返回 400 而非 500（第三批 A 防御式读取）")
        void saveAnswer_wrongTypeEvalDetail_returns400() throws Exception {
            String body = "{\"questionId\":1,\"userAnswer\":\"回答\",\"evalDetail\":12345}";

            mockMvc.perform(post("/api/session/answer")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("evalDetail 类型错误，期望字符串"));
        }

        @Test
        @DisplayName("evalDetail 为空串时归一为 null 落库（不写假值，第三批 A / R3）")
        void saveAnswer_blankEvalDetail_normalizedToNull() throws Exception {
            InterviewQuestionEntity saved = InterviewQuestionEntity.builder()
                    .id(1L).sessionId("s1").question("什么是多态？")
                    .userAnswer("多态是...").build();
            when(sessionService.saveAnswer(1L, "多态是...", null, null, USER_ID))
                    .thenReturn(saved);

            String body = objectMapper.writeValueAsString(Map.of(
                    "questionId", 1, "userAnswer", "多态是...", "evalDetail", "   "));

            mockMvc.perform(post("/api/session/answer")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            org.mockito.Mockito.verify(sessionService)
                    .saveAnswer(1L, "多态是...", null, null, USER_ID);
        }
    }
}
