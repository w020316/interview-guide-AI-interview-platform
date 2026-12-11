package com.example.interview.controller;

import com.example.interview.entity.InterviewQuestionEntity;
import com.example.interview.interceptor.RateLimitInterceptor;
import com.example.interview.security.JwtUtil;
import com.example.interview.service.InterviewSessionService;
import com.example.interview.service.RagSearchService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link KnowledgeController} MockMvc 集成测试
 *
 * <p>覆盖 8 个端点：search/ask/import/import-batch/wrong-questions/question-summary/recent-questions。
 * 所有端点均需认证（Controller 内 {@code currentUserId()} 读取 SecurityContext）。
 *
 * <p>关键点：
 * <ul>
 *   <li>@MockitoBean 隔离 RagSearchService / VectorStore / InterviewSessionService</li>
 *   <li>@MockitoBean RateLimitInterceptor 绕过 10 次/分钟限流</li>
 *   <li>@MockitoBean JwtUtil：@WebMvcTest 拾取 JwtAuthFilter 但不拾取 JwtUtil</li>
 * </ul>
 */
@WebMvcTest(controllers = KnowledgeController.class,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration")
class KnowledgeControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private RagSearchService ragSearchService;

    @MockitoBean
    private VectorStore vectorStore;

    @MockitoBean
    private InterviewSessionService sessionService;

    @MockitoBean
    private JwtUtil jwtUtil;

    @MockitoBean
    private RateLimitInterceptor rateLimitInterceptor;

    private static final String USER_ID = "1";

    /** P1-5 删除用例的文档 id（UUID 形态，与生产向量库 id 一致） */
    private static final String DOC_ID = "3f2b8c1a-9d4e-4a71-b0c5-6e8f2d1a7c93";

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
    @DisplayName("GET /api/knowledge/search 语义检索")
    class Search {

        @Test
        @DisplayName("合法入参返回 200 + 检索结果")
        void search_validInput_returns200() throws Exception {
            when(ragSearchService.search("HashMap 原理", 5, USER_ID))
                    .thenReturn("检索结果文本");

            mockMvc.perform(get("/api/knowledge/search")
                            .param("query", "HashMap 原理")
                            .param("topK", "5"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").exists());
        }

        @Test
        @DisplayName("topK 缺失时使用默认值 5 仍返回 200")
        void search_missingTopK_defaultsTo5() throws Exception {
            when(ragSearchService.search("Spring", 5, USER_ID))
                    .thenReturn("结果");

            mockMvc.perform(get("/api/knowledge/search")
                            .param("query", "Spring"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
        }
    }

    @Nested
    @DisplayName("POST /api/knowledge/ask RAG 问答")
    class Ask {

        @Test
        @DisplayName("问题为空返回 400")
        void ask_emptyQuestion_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("question", ""));

            mockMvc.perform(post("/api/knowledge/ask")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("问题不能为空"));
        }

        @Test
        @DisplayName("问题缺失返回 400")
        void ask_missingQuestion_returns400() throws Exception {
            String body = "{}";

            mockMvc.perform(post("/api/knowledge/ask")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("问题不能为空"));
        }

        @Test
        @DisplayName("合法入参返回 200 + RAG 回答")
        void ask_validInput_returns200() throws Exception {
            when(ragSearchService.answerWithRag("HashMap 原理", USER_ID))
                    .thenReturn("HashMap 基于哈希表实现…");

            String body = objectMapper.writeValueAsString(Map.of("question", "HashMap 原理"));

            mockMvc.perform(post("/api/knowledge/ask")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").exists());
        }
    }

    @Nested
    @DisplayName("POST /api/knowledge/import 简单导入")
    class Import {

        @Test
        @DisplayName("文档列表缺失返回 400")
        void import_missingDocuments_returns400() throws Exception {
            String body = "{}";

            mockMvc.perform(post("/api/knowledge/import")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("文档列表不能为空"));
        }

        @Test
        @DisplayName("文档列表为空返回 400")
        void import_emptyDocuments_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("documents", List.of()));

            mockMvc.perform(post("/api/knowledge/import")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("文档列表不能为空"));
        }

        @Test
        @DisplayName("文档数超过 100 返回 400")
        void import_over100Documents_returns400() throws Exception {
            // 构造 101 个文档
            List<String> docs = java.util.stream.Stream.generate(() -> "doc").limit(101).toList();
            String body = objectMapper.writeValueAsString(Map.of("documents", docs));

            mockMvc.perform(post("/api/knowledge/import")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("单次最多导入 100 条文档"));
        }

        @Test
        @DisplayName("合法入参返回 200 + 导入数量")
        void import_validInput_returns200() throws Exception {
            when(ragSearchService.importKnowledge(List.of("文档1", "文档2"), USER_ID))
                    .thenReturn(2);

            String body = objectMapper.writeValueAsString(Map.of("documents", List.of("文档1", "文档2")));

            mockMvc.perform(post("/api/knowledge/import")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").value("成功导入 2 条文档（请求 2 条）"));
        }
    }

    @Nested
    @DisplayName("POST /api/knowledge/import/batch 批量导入分块")
    class BatchImport {

        @Test
        @DisplayName("chunks 缺失返回 400")
        void batchImport_missingChunks_returns400() throws Exception {
            String body = "{}";

            mockMvc.perform(post("/api/knowledge/import/batch")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("chunks 不能为空"));
        }

        @Test
        @DisplayName("chunks 为空返回 400")
        void batchImport_emptyChunks_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("chunks", List.of()));

            mockMvc.perform(post("/api/knowledge/import/batch")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("chunks 不能为空"));
        }

        @Test
        @DisplayName("chunks 元素非字符串返回 400（R10-03：泛型擦除使强转不做检查，元素类型须逐个校验）")
        void batchImport_nonStringElements_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("chunks", List.of(1, 2)));

            mockMvc.perform(post("/api/knowledge/import/batch")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("chunks 必须是字符串数组"));
        }

        @Test
        @DisplayName("chunks 超过 100 返回 400")
        void batchImport_over100Chunks_returns400() throws Exception {
            List<String> chunks = java.util.stream.Stream.generate(() -> "chunk").limit(101).toList();
            String body = objectMapper.writeValueAsString(Map.of("chunks", chunks));

            mockMvc.perform(post("/api/knowledge/import/batch")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("单次最多导入 100 个分块"));
        }

        @Test
        @DisplayName("合法入参返回 200 + 导入数量")
        void batchImport_validInput_returns200() throws Exception {
            // P1-04 后批量导入经 RagSearchService.addToVectorStore 统一入库，stub 返回入库条数
            when(ragSearchService.addToVectorStore(any())).thenReturn(2);
            String body = objectMapper.writeValueAsString(Map.of(
                    "category", "Spring", "chunks", List.of("chunk1", "chunk2")));

            mockMvc.perform(post("/api/knowledge/import/batch")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.imported").value(2))
                    .andExpect(jsonPath("$.data.category").value("Spring"));
        }
    }

    @Nested
    @DisplayName("GET /api/knowledge/wrong-questions 错题总结")
    class WrongQuestions {

        @Test
        @DisplayName("threshold 超出范围返回 400")
        void wrongQuestions_thresholdOutOfRange_returns400() throws Exception {
            mockMvc.perform(get("/api/knowledge/wrong-questions")
                            .param("threshold", "150"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("threshold 必须在 0-100 之间"));
        }

        @Test
        @DisplayName("threshold 为负数返回 400")
        void wrongQuestions_negativeThreshold_returns400() throws Exception {
            mockMvc.perform(get("/api/knowledge/wrong-questions")
                            .param("threshold", "-1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("threshold 必须在 0-100 之间"));
        }

        @Test
        @DisplayName("合法入参返回 200 + 错题列表")
        void wrongQuestions_validInput_returns200() throws Exception {
            InterviewQuestionEntity q = InterviewQuestionEntity.builder()
                    .id(1L).sessionId("s1").question("什么是多态？")
                    .category("Java 基础").difficulty("EASY")
                    .evaluationScore(50).build();
            when(sessionService.listWrongQuestionsByUser(USER_ID, 60))
                    .thenReturn(List.of(q));
            when(sessionService.sessionJobDescriptions(USER_ID))
                    .thenReturn(Map.of());

            mockMvc.perform(get("/api/knowledge/wrong-questions")
                            .param("threshold", "60"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.total").value(1))
                    .andExpect(jsonPath("$.data.threshold").value(60));
        }
    }

    @Nested
    @DisplayName("GET /api/knowledge/question-summary 题目汇总")
    class QuestionSummary {

        @Test
        @DisplayName("返回 200 + 汇总数据")
        void questionSummary_returns200() throws Exception {
            when(sessionService.questionSummary(USER_ID))
                    .thenReturn(Map.of("totalQuestions", 10, "answeredQuestions", 8));

            mockMvc.perform(get("/api/knowledge/question-summary"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.totalQuestions").value(10));
        }
    }

    @Nested
    @DisplayName("GET /api/knowledge/recent-questions 最近题目")
    class RecentQuestions {

        @Test
        @DisplayName("合法入参返回 200 + 最近题目（total 为真实总数）")
        void recentQuestions_validInput_returns200() throws Exception {
            InterviewQuestionEntity q = InterviewQuestionEntity.builder()
                    .id(1L).sessionId("s1").question("什么是多态？").build();
            // P1/S-02：total 现在来自 Page.getTotalElements()（真实总数），
            // 而非被 limit 截断后的条数
            when(sessionService.listRecentQuestionsByUser(USER_ID, 5))
                    .thenReturn(new PageImpl<>(List.of(q), PageRequest.of(0, 5), 7));

            mockMvc.perform(get("/api/knowledge/recent-questions")
                            .param("limit", "5"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.total").value(7))
                    .andExpect(jsonPath("$.data.questions.length()").value(1));
        }

        @Test
        @DisplayName("limit 超出 100 时夹紧为 10 仍返回 200")
        void recentQuestions_limitOver100_clampedTo10() throws Exception {
            when(sessionService.listRecentQuestionsByUser(USER_ID, 10))
                    .thenReturn(Page.empty());

            mockMvc.perform(get("/api/knowledge/recent-questions")
                            .param("limit", "200"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.total").value(0));
        }

        @Test
        @DisplayName("limit 小于 1 时夹紧为 10 仍返回全部题目")
        void recentQuestions_limitLessThan1_clampedTo10() throws Exception {
            InterviewQuestionEntity q1 = InterviewQuestionEntity.builder()
                    .id(1L).sessionId("s1").question("Q1").build();
            InterviewQuestionEntity q2 = InterviewQuestionEntity.builder()
                    .id(2L).sessionId("s1").question("Q2").build();
            when(sessionService.listRecentQuestionsByUser(USER_ID, 10))
                    .thenReturn(new PageImpl<>(List.of(q1, q2), PageRequest.of(0, 10), 2));

            mockMvc.perform(get("/api/knowledge/recent-questions")
                            .param("limit", "0"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.total").value(2));
        }
    }

    @Nested
    @DisplayName("认证边界 currentUserId()")
    class Authentication {

        private void performSearchAndExpect500() throws Exception {
            mockMvc.perform(get("/api/knowledge/search").param("query", "q"))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.code").value(500))
                    .andExpect(jsonPath("$.message").value("服务器内部错误，请稍后重试"));
        }

        @Test
        @DisplayName("三种非法认证状态（无认证/未认证 token/principal 为空）均返回 500")
        void currentUserId_illegalAuthStates_returns500() throws Exception {
            // 场景 1：SecurityContext 中无认证信息（auth == null）
            SecurityContextHolder.clearContext();
            performSearchAndExpect500();

            // 场景 2：token 存在但 isAuthenticated() == false
            SecurityContextHolder.getContext()
                    .setAuthentication(new UsernamePasswordAuthenticationToken(USER_ID, null));
            performSearchAndExpect500();

            // 场景 3：已认证但 principal == null
            SecurityContextHolder.getContext()
                    .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(null, null, List.of()));
            performSearchAndExpect500();
        }
    }

    @Nested
    @DisplayName("POST /api/knowledge/import/batch 分块处理边界")
    class BatchImportEdgeCases {

        @Test
        @DisplayName("空白分块被跳过，超 8KB 分块被截断为 8192 字符")
        void batchImport_blankSkippedAndOversizeTruncated() throws Exception {
            when(ragSearchService.addToVectorStore(any())).thenReturn(2);
            String oversizeChunk = "长".repeat(9000);
            String body = objectMapper.writeValueAsString(Map.of(
                    "category", "Spring",
                    "chunks", List.of("   ", oversizeChunk, "正常分块")));

            mockMvc.perform(post("/api/knowledge/import/batch")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.imported").value(2));

            // 真实分块逻辑：空白块丢弃，超长块截断，正常块保留
            verify(ragSearchService).addToVectorStore(argThat(docs ->
                    docs != null && docs.size() == 2
                            && docs.get(0).getText().length() == 8192
                            && "正常分块".equals(docs.get(1).getText())));
        }

        @Test
        @DisplayName("category 缺省时使用默认值“通用”")
        void batchImport_missingCategory_defaultsToGeneral() throws Exception {
            when(ragSearchService.addToVectorStore(any())).thenReturn(1);
            String body = objectMapper.writeValueAsString(Map.of("chunks", List.of("分块内容")));

            mockMvc.perform(post("/api/knowledge/import/batch")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.category").value("通用"));
        }

        @Test
        @DisplayName("入库抛异常时返回 503 业务语义（AI 服务暂不可用）")
        void batchImport_addToVectorStoreThrows_returns503() throws Exception {
            when(ragSearchService.addToVectorStore(any()))
                    .thenThrow(new RuntimeException("embedding 服务不可用"));
            String body = objectMapper.writeValueAsString(Map.of("chunks", List.of("分块内容")));

            mockMvc.perform(post("/api/knowledge/import/batch")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value(503))
                    .andExpect(jsonPath("$.message").value("AI 服务暂时不可用，知识导入失败，请稍后重试"));
        }
    }

    @Nested
    @DisplayName("DELETE /api/knowledge/{docId} 删除知识点（P1-5）")
    class DeleteDocument {

        /**
         * P1-5：知识库自 v1.71 起只有导入没有删除，误导入的文档会永久污染 RAG 检索。
         * 控制器层的职责只有一条：service 说「没删掉」就转成 404，不能返回 200。
         */
        @Test
        @DisplayName("本人文档删除成功返回 200 + removed=1，并把当前用户传给 service")
        void delete_ownedDocument_returns200() throws Exception {
            when(ragSearchService.deleteOwnedDocument(DOC_ID, USER_ID)).thenReturn(true);

            mockMvc.perform(delete("/api/knowledge/" + DOC_ID))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.removed").value(1));

            verify(ragSearchService).deleteOwnedDocument(DOC_ID, USER_ID);
        }

        /**
         * IDOR 防线在控制器层的落点：service 返回 false（不存在 / 非本人 / 校验失败）
         * 时必须抛 {@link com.example.interview.common.ResourceNotFoundException} → 404。
         *
         * <p>⚠️ 这里断言的是**具体子类型**（404），不是 IllegalArgumentException（400）：
         * {@code ResourceNotFoundException extends IllegalArgumentException}，
         * 只断言父类型会让「404 退化成 400」的回归照样变绿。
         */
        @Test
        @DisplayName("非本人或不存在返回 404（不泄露文档存在性），不得返回 200")
        void delete_notOwnedOrMissing_returns404() throws Exception {
            when(ragSearchService.deleteOwnedDocument(DOC_ID, USER_ID)).thenReturn(false);

            mockMvc.perform(delete("/api/knowledge/" + DOC_ID))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value(404))
                    .andExpect(jsonPath("$.message").value("知识点不存在或无权删除"));
        }
    }

    @Nested
    @DisplayName("GET /api/knowledge/wrong-questions 岗位关联")
    class WrongQuestionsJobMapping {

        @Test
        @DisplayName("会话岗位为 null 时返回“未指定岗位”占位")
        void wrongQuestions_nullJobDescription_returnsPlaceholder() throws Exception {
            InterviewQuestionEntity q = InterviewQuestionEntity.builder()
                    .id(1L).sessionId("s1").question("Q").evaluationScore(40).build();
            when(sessionService.listWrongQuestionsByUser(USER_ID, 60)).thenReturn(List.of(q));
            when(sessionService.sessionJobDescriptions(USER_ID)).thenReturn(Map.of("s1", "未指定岗位"));

            mockMvc.perform(get("/api/knowledge/wrong-questions"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.questions[0].jobDescription").value("未指定岗位"));
        }

        @Test
        @DisplayName("题目关联到会话时返回该会话岗位描述")
        void wrongQuestions_withJobDescription_returnsIt() throws Exception {
            InterviewQuestionEntity q = InterviewQuestionEntity.builder()
                    .id(1L).sessionId("s1").question("Q").evaluationScore(40).build();
            when(sessionService.listWrongQuestionsByUser(USER_ID, 60)).thenReturn(List.of(q));
            when(sessionService.sessionJobDescriptions(USER_ID)).thenReturn(Map.of("s1", "Java 后端"));

            mockMvc.perform(get("/api/knowledge/wrong-questions"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.questions[0].jobDescription").value("Java 后端"));
        }

        @Test
        @DisplayName("题目 sessionId 无匹配会话时返回“未指定岗位”占位")
        void wrongQuestions_unknownSession_returnsPlaceholder() throws Exception {
            InterviewQuestionEntity q = InterviewQuestionEntity.builder()
                    .id(1L).sessionId("ghost-session").question("Q").evaluationScore(40).build();
            when(sessionService.listWrongQuestionsByUser(USER_ID, 60)).thenReturn(List.of(q));
            when(sessionService.sessionJobDescriptions(USER_ID)).thenReturn(Map.of());

            mockMvc.perform(get("/api/knowledge/wrong-questions"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.questions[0].jobDescription").value("未指定岗位"));
        }

        @Test
        @DisplayName("多会话时按 sessionId 正确取到对应岗位描述")
        void wrongQuestions_mappedJobDescription_returnsIt() throws Exception {
            InterviewQuestionEntity q = InterviewQuestionEntity.builder()
                    .id(1L).sessionId("s1").question("Q").evaluationScore(40).build();
            when(sessionService.listWrongQuestionsByUser(USER_ID, 60)).thenReturn(List.of(q));
            // B-10：去重（保留首个）现由 service 的 sessionJobDescriptions 负责，
            // 此处只验证 controller 能正确按 sessionId 取到岗位描述
            when(sessionService.sessionJobDescriptions(USER_ID))
                    .thenReturn(Map.of("s1", "Java 后端", "s2", "Go 后端"));

            mockMvc.perform(get("/api/knowledge/wrong-questions"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.questions[0].jobDescription").value("Java 后端"));
        }
    }
}
