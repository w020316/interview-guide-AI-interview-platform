package com.example.interview.controller;

import com.example.interview.interceptor.RateLimitInterceptor;
import com.example.interview.security.JwtUtil;
import com.example.interview.service.InterviewService;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link InterviewController} 非 SSE 端点 MockMvc 集成测试
 *
 * <p>覆盖 /api/interview/questions、/api/interview/evaluate 两个端点。
 * SSE 流式端点 /ask/stream 涉及异步虚拟线程与 SseEmitter，不在本类覆盖范围。
 *
 * <p>关键点：
 * <ul>
 *   <li>@MockitoBean 隔离 InterviewService 与 ChatClient，避免真实 AI 调用</li>
 *   <li>SecurityContext 手动注入认证主体，匹配 Controller 内 {@code currentUserId()}</li>
 *   <li>@MockitoBean JwtUtil：@WebMvcTest 默认拾取 OncePerRequestFilter 子类（JwtAuthFilter），
 *       但不拾取普通 @Component（JwtUtil），需显式 mock 避免依赖注入失败</li>
 *   <li>@MockitoBean RateLimitInterceptor：默认每 IP 10 次/分钟，12 个用例会触发限流；
 *       mock preHandle 返回 true 绕过限流</li>
 *   <li>Controller 入参校验使用 null 判断（非 trim().isEmpty()），
 *       故"字段缺失"测试用不传字段而非空字符串触发</li>
 * </ul>
 */
@WebMvcTest(controllers = InterviewController.class,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration")
class InterviewControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private InterviewService interviewService;

    @MockitoBean
    private JwtUtil jwtUtil;

    /** ChatClient 被 Controller @Autowired，需提供 mock 避免启动失败（SSE 端点未测试，但 Bean 必须存在） */
    @MockitoBean
    private org.springframework.ai.chat.client.ChatClient chatClient;

    /** v1.30.0 多模态上传：Controller 新增依赖 SupabaseStorageService，需 mock */
    @MockitoBean
    private com.example.interview.service.SupabaseStorageService supabaseStorageService;

    /** 绕过限流：12 个用例会超过 10 次/分钟的默认阈值 */
    @MockitoBean
    private RateLimitInterceptor rateLimitInterceptor;

    private static final String USER_ID = "1";

    @BeforeEach
    void setUp() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(USER_ID, null, List.of()));
        // 限流拦截器放行所有请求
        when(rateLimitInterceptor.preHandle(any(), any(), any())).thenReturn(true);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Nested
    @DisplayName("POST /api/interview/questions 生成面试题")
    class GenerateQuestions {

        @Test
        @DisplayName("简历缺失返回 400")
        void questions_missingResume_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of(
                    "jobDescription", "Java 后端", "count", 5));

            mockMvc.perform(post("/api/interview/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("简历和岗位描述不能为空"));
        }

        @Test
        @DisplayName("岗位描述缺失返回 400")
        void questions_missingJobDescription_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of(
                    "resumeText", "我的简历", "count", 5));

            mockMvc.perform(post("/api/interview/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("简历和岗位描述不能为空"));
        }

        @Test
        @DisplayName("简历和岗位描述均缺失返回 400")
        void questions_missingBothFields_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("count", 5));

            mockMvc.perform(post("/api/interview/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("简历和岗位描述不能为空"));
        }

        @Test
        @DisplayName("resumeText/jobDescription 类型错误返回 400 而非 500（P1-03 回归）")
        void questions_wrongType_returns400() throws Exception {
            // 原实现 (String) request.get(...) 对数字/数组强转抛 ClassCastException → 500
            String[] bodies = {
                    "{\"resumeText\":12345,\"jobDescription\":\"Java 后端\"}",
                    "{\"resumeText\":\"我的简历\",\"jobDescription\":{\"x\":1}}"
            };
            mockMvc.perform(post("/api/interview/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(bodies[0]))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("resumeText 类型错误，期望字符串"));
            mockMvc.perform(post("/api/interview/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(bodies[1]))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("jobDescription 类型错误，期望字符串"));
        }

        @Test
        @DisplayName("合法入参返回 200 + 面试题结果")
        void questions_validInput_returns200() throws Exception {
            when(interviewService.generateQuestions(USER_ID, "我的简历", "Java 后端", 5, "", "", false, "zh-CN"))
                    .thenReturn("{\"questions\":[]}");

            String body = objectMapper.writeValueAsString(Map.of(
                    "resumeText", "我的简历", "jobDescription", "Java 后端", "count", 5));

            mockMvc.perform(post("/api/interview/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").exists());
        }

        @Test
        @DisplayName("P1-3：regenerate=true 必须透传给 service（同步链路也要绕过内容缓存）")
        void questions_regenerate_forwardedToService() throws Exception {
            when(interviewService.generateQuestions(USER_ID, "我的简历", "Java 后端", 5, "", "", true, "zh-CN"))
                    .thenReturn("[]");

            String body = objectMapper.writeValueAsString(Map.of(
                    "resumeText", "我的简历", "jobDescription", "Java 后端", "regenerate", true));

            mockMvc.perform(post("/api/interview/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));

            verify(interviewService).generateQuestions(USER_ID, "我的简历", "Java 后端", 5, "", "", true, "zh-CN");
        }

        @Test
        @DisplayName("count 为负数时夹紧为 1 仍返回 200")
        void questions_negativeCount_clampedTo1() throws Exception {
            when(interviewService.generateQuestions(USER_ID, "我的简历", "Java 后端", 1, "", "", false, "zh-CN"))
                    .thenReturn("[]");

            String body = objectMapper.writeValueAsString(Map.of(
                    "resumeText", "我的简历", "jobDescription", "Java 后端", "count", -3));

            mockMvc.perform(post("/api/interview/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
        }

        @Test
        @DisplayName("count 超过 20 时夹紧为 20 仍返回 200")
        void questions_countOver20_clampedTo20() throws Exception {
            when(interviewService.generateQuestions(USER_ID, "我的简历", "Java 后端", 20, "", "", false, "zh-CN"))
                    .thenReturn("[]");

            String body = objectMapper.writeValueAsString(Map.of(
                    "resumeText", "我的简历", "jobDescription", "Java 后端", "count", 100));

            mockMvc.perform(post("/api/interview/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
        }

        @Test
        @DisplayName("count 缺失时默认 5 仍返回 200")
        void questions_missingCount_defaultsTo5() throws Exception {
            when(interviewService.generateQuestions(USER_ID, "我的简历", "Java 后端", 5, "", "", false, "zh-CN"))
                    .thenReturn("[]");

            String body = objectMapper.writeValueAsString(Map.of(
                    "resumeText", "我的简历", "jobDescription", "Java 后端"));

            mockMvc.perform(post("/api/interview/questions")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
        }
    }

    @Nested
    @DisplayName("POST /api/interview/evaluate 评估回答")
    class EvaluateAnswer {

        @Test
        @DisplayName("问题缺失返回 400")
        void evaluate_missingQuestion_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("userAnswer", "我的回答"));

            mockMvc.perform(post("/api/interview/evaluate")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("问题和回答不能为空"));
        }

        @Test
        @DisplayName("回答缺失返回 400")
        void evaluate_missingUserAnswer_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("question", "什么是多态？"));

            mockMvc.perform(post("/api/interview/evaluate")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("问题和回答不能为空"));
        }

        @Test
        @DisplayName("问题和回答均缺失返回 400")
        void evaluate_missingBothFields_returns400() throws Exception {
            String body = "{}";

            mockMvc.perform(post("/api/interview/evaluate")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("问题和回答不能为空"));
        }

        @Test
        @DisplayName("合法入参（含参考答案）返回 200 + 评估结果")
        void evaluate_validInputWithReference_returns200() throws Exception {
            when(interviewService.evaluateAnswerWithImage("什么是多态？", "多态是...", "参考答案", null))
                    .thenReturn("{\"score\":85}");

            String body = objectMapper.writeValueAsString(Map.of(
                    "question", "什么是多态？",
                    "userAnswer", "多态是...",
                    "referenceAnswer", "参考答案"));

            mockMvc.perform(post("/api/interview/evaluate")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").exists());
        }

        @Test
        @DisplayName("合法入参（无参考答案）返回 200 + 评估结果")
        void evaluate_validInputWithoutReference_returns200() throws Exception {
            when(interviewService.evaluateAnswerWithImage("什么是多态？", "多态是...", "", null))
                    .thenReturn("{\"score\":80}");

            String body = objectMapper.writeValueAsString(Map.of(
                    "question", "什么是多态？", "userAnswer", "多态是..."));

            mockMvc.perform(post("/api/interview/evaluate")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").exists());
        }

        @Test
        @DisplayName("携带合法 imageUrl 且命中存储域白名单时：服务端换签后调用多模态评估（P1-08 + P2-06）")
        void evaluate_withImageUrl_returns200() throws Exception {
            // 192.0.2.1 为公网 TEST-NET 字面量，避免测试环境 DNS；
            // isOwnPublicUrl 本体行为在 SupabaseStorageServiceTest 中验证，此处 mock 放行
            String publicUrl = "https://192.0.2.1/a.png";
            String signedUrl = "https://192.0.2.1/storage/v1/object/sign/resumes/a.png?token=tok";
            when(supabaseStorageService.isOwnPublicUrl(publicUrl)).thenReturn(true);
            // P2-06：controller 在评估前须将公开 URL 换签为短时效签名 URL 再交给服务层
            when(supabaseStorageService.createSignedUrl(publicUrl, 600)).thenReturn(signedUrl);
            when(interviewService.evaluateAnswerWithImage("什么是多态？", "多态是...", "", signedUrl))
                    .thenReturn("{\"score\":88}");

            String body = objectMapper.writeValueAsString(Map.of(
                    "question", "什么是多态？", "userAnswer", "多态是...", "imageUrl", publicUrl));

            mockMvc.perform(post("/api/interview/evaluate")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").exists());
        }

        @Test
        @DisplayName("携带非本系统存储域 imageUrl 时被拒（P1-08：封堵重定向/重绑定残余面）")
        void evaluate_withExternalImageUrl_rejected() throws Exception {
            // 192.0.2.1 为公网 TEST-NET 且通过 SsrUrlValidator，但不在本系统存储域白名单内
            String body = objectMapper.writeValueAsString(Map.of(
                    "question", "什么是多态？", "userAnswer", "多态是...", "imageUrl", "https://192.0.2.1/a.png"));

            mockMvc.perform(post("/api/interview/evaluate")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400));
            verify(interviewService, never()).evaluateAnswerWithImage(any(), any(), any(), any());
        }

        @Test
        @DisplayName("携带内网/元数据 imageUrl 时被 SSRF 拦截（v1.31.4 B-07）")
        void evaluate_withInternalImageUrl_rejected() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of(
                    "question", "什么是多态？", "userAnswer", "多态是...", "imageUrl", "http://169.254.169.254/latest/meta-data/"));
            mockMvc.perform(post("/api/interview/evaluate")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400));
        }
    }

    @Nested
    @DisplayName("POST /api/interview/upload-image 失败提示（P3-07）")
    class UploadImageFailures {

        private MockMultipartFile png() {
            // 必须 ≥ ImageTypeValidator.HEADER_LENGTH(12) 字节，否则会先被内容校验拦成 400，
            // 到不了上传分支 —— 本组用例要验的是上传失败后的提示文案。
            byte[] bytes = new byte[16];
            bytes[0] = (byte) 0x89;
            bytes[1] = 'P';
            bytes[2] = 'N';
            bytes[3] = 'G';
            bytes[4] = 0x0D;
            bytes[5] = 0x0A;
            bytes[6] = 0x1A;
            bytes[7] = 0x0A;
            return new MockMultipartFile("file", "shot.png", "image/png", bytes);
        }

        @Test
        @DisplayName("未配置存储 → 503 且指引联系管理员，而不是「请稍后重试」")
        void notConfigured() throws Exception {
            when(supabaseStorageService.isConfigured()).thenReturn(false);
            // 真实实现里 upload() 会先做 isConfigured() 前置校验并抛错，这里如实模拟
            when(supabaseStorageService.upload(any(), anyString()))
                    .thenThrow(new IllegalStateException(
                            "Supabase Storage 未配置（app.supabase.url / service-key 仍为占位值或为空）"));

            mockMvc.perform(multipart("/api/interview/upload-image").file(png()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(503))
                    .andExpect(jsonPath("$.message").value("图片存储服务未配置，请联系管理员"));
        }

        @Test
        @DisplayName("已配置但连不上（配置写错）→ 明确说「重试无效」")
        void configInvalid() throws Exception {
            when(supabaseStorageService.isConfigured()).thenReturn(true);
            when(supabaseStorageService.getLastFailureKind())
                    .thenReturn(com.example.interview.service.SupabaseStorageService.FailureKind.CONFIG_INVALID);
            when(supabaseStorageService.upload(any(), anyString()))
                    .thenThrow(new IllegalStateException("无法连接存储服务：unknown host"));

            mockMvc.perform(multipart("/api/interview/upload-image").file(png()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(503))
                    // 关键：不能引导用户重试一个永远不会成功的操作
                    .andExpect(jsonPath("$.message").value(
                            "图片存储服务配置有误，请联系管理员（重试无效）"));
        }

        @Test
        @DisplayName("上游临时故障 → 502 且保留「请稍后重试」")
        void upstreamError() throws Exception {
            when(supabaseStorageService.isConfigured()).thenReturn(true);
            when(supabaseStorageService.getLastFailureKind())
                    .thenReturn(com.example.interview.service.SupabaseStorageService.FailureKind.UPSTREAM);
            when(supabaseStorageService.upload(any(), anyString()))
                    .thenThrow(new IllegalStateException("上游返回 500"));

            mockMvc.perform(multipart("/api/interview/upload-image").file(png()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(502))
                    .andExpect(jsonPath("$.message").value("图片上传失败，请稍后重试"));
        }
    }
}
