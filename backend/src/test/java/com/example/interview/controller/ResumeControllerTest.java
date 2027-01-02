package com.example.interview.controller;

import com.example.interview.entity.ResumeEntity;
import com.example.interview.interceptor.RateLimitInterceptor;
import com.example.interview.security.JwtUtil;
import com.example.interview.service.ResumeAnalysisService;
import com.example.interview.service.ResumeExportCheckService;
import com.example.interview.service.ResumeExportCheckService.CheckItem;
import com.example.interview.service.ResumeExportCheckService.ExportCheckReport;
import com.example.interview.service.ResumeParseService;
import com.example.interview.service.ResumeService;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link ResumeController} MockMvc 集成测试
 *
 * <p>覆盖 6 个端点：analyze / optimize / import-url / upload / history / getById。
 * - analyze/optimize：入参校验
 * - import-url：SSRF 防御（内网地址拦截）
 * - upload：MultipartFile 全链路校验（空文件/超大/扩展名/Content-Type/PDF magic bytes/解析成功失败）
 * - history/getById：列表查询 + IDOR 越权防御（非本人简历返回 400）
 */
@WebMvcTest(controllers = ResumeController.class,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration")
class ResumeControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private ResumeAnalysisService resumeAnalysisService;

    @MockitoBean
    private ResumeParseService resumeParseService;

    @MockitoBean
    private ResumeService resumeService;

    /** v1.45.0：简历图片识别（截图 → 文本）——控制器新增依赖，@WebMvcTest 必须补 mock */
    @MockitoBean
    private com.example.interview.service.ResumeImageOcrService resumeImageOcrService;

    /** v1.85.0：导出体检（本地 PDFBox 规则） */
    @MockitoBean
    private ResumeExportCheckService resumeExportCheckService;

    /** v1.90.0：分享链接 PDF 下载 */
    @MockitoBean
    private com.example.interview.service.RemotePdfFetcher remotePdfFetcher;

    /** v1.90.0：SSRF 校验单一入口（切片测试中可构造合法 URL） */
    @MockitoBean
    private com.example.interview.util.SsrfGuard ssrfGuard;

    @MockitoBean
    private JwtUtil jwtUtil;

    @MockitoBean
    private RateLimitInterceptor rateLimitInterceptor;

    private static final String USER_ID = "1";

    @BeforeEach
    void setUpSecurityContext() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(USER_ID, null, List.of()));
        // 24 个用例超出 10 次/分钟限流阈值，mock preHandle 绕过
        when(rateLimitInterceptor.preHandle(any(), any(), any())).thenReturn(true);
        // 默认委托真实校验器：import-url 的协议 / 内网用例仍走真实判定；
        // 需要合法公网 URL 的用例再单独 stub，避免测试依赖 DNS。
        when(ssrfGuard.validate(anyString())).thenAnswer(inv ->
                com.example.interview.util.SsrUrlValidator.validate(inv.getArgument(0)));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Nested
    @DisplayName("POST /api/resume/analyze 简历分析")
    class Analyze {

        @Test
        @DisplayName("简历内容为空返回 400")
        void analyze_emptyResume_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of(
                    "resumeText", "", "targetJob", "Java 后端"));

            mockMvc.perform(post("/api/resume/analyze")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("简历内容不能为空"));
        }

        @Test
        @DisplayName("简历内容缺失返回 400")
        void analyze_missingResume_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("targetJob", "Java 后端"));

            mockMvc.perform(post("/api/resume/analyze")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("简历内容不能为空"));
        }

        @Test
        @DisplayName("合法入参返回 200 + 分析结果")
        void analyze_validInput_returns200() throws Exception {
            when(resumeAnalysisService.analyze(USER_ID, "我的简历", "Java 后端"))
                    .thenReturn("{\"score\":80}");

            String body = objectMapper.writeValueAsString(Map.of(
                    "resumeText", "我的简历", "targetJob", "Java 后端"));

            mockMvc.perform(post("/api/resume/analyze")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").exists());
        }

        @Test
        @DisplayName("analyze: AI 结果格式异常 → 503，且**不落库**（P1-01 回归：失败不写兜底脏数据）")
        void analyze_invalidResult_returns503AndDoesNotPersist() throws Exception {
            when(resumeAnalysisService.analyze(USER_ID, "我的简历", "Java 后端"))
                    .thenThrow(new com.example.interview.common.BusinessException("简历分析结果格式异常，请稍后重试"));

            String body = objectMapper.writeValueAsString(Map.of(
                    "resumeText", "我的简历", "targetJob", "Java 后端"));

            mockMvc.perform(post("/api/resume/analyze")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value(503))
                    .andExpect(jsonPath("$.message").value("简历分析结果格式异常，请稍后重试"));

            // 关键：分析失败时绝不调用 saveResume，避免把兜底串当正常结果落库
            verify(resumeService, never()).saveResume(any(), any(), any(), any());
        }
    }

    @Nested
    @DisplayName("POST /api/resume/optimize 优化简历生成")
    class Optimize {

        @Test
        @DisplayName("简历与分析均为空返回 400（简历优先）")
        void optimize_emptyResume_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of(
                    "resumeText", "", "analysis", ""));

            mockMvc.perform(post("/api/resume/optimize")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("简历内容不能为空，请先上传简历或粘贴文本完成分析"));
        }

        @Test
        @DisplayName("简历存在但分析为空返回 400")
        void optimize_emptyAnalysis_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of(
                    "resumeText", "我的简历", "analysis", ""));

            mockMvc.perform(post("/api/resume/optimize")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("请先完成简历分析，再生成优化版简历"));
        }

        @Test
        @DisplayName("合法入参返回 200 + 优化简历 Markdown")
        void optimize_validInput_returns200() throws Exception {
            when(resumeAnalysisService.generateOptimizedResume(
                    USER_ID, "我的简历", "Java 后端", "{\"score\":80}"))
                    .thenReturn("# 优化后的简历\n\n正文…");

            String body = objectMapper.writeValueAsString(Map.of(
                    "resumeText", "我的简历",
                    "targetJob", "Java 后端",
                    "analysis", "{\"score\":80}"));

            mockMvc.perform(post("/api/resume/optimize")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").exists());
        }
    }

    @Nested
    @DisplayName("POST /api/resume/import-url URL 导入（SSRF 防御）")
    class ImportUrl {

        @Test
        @DisplayName("URL 为空返回 400")
        void importUrl_emptyUrl_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("url", ""));

            mockMvc.perform(post("/api/resume/import-url")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("URL 不能为空"));
        }

        @Test
        @DisplayName("非 http/https 协议返回 400")
        void importUrl_invalidProtocol_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("url", "ftp://example.com/resume"));

            mockMvc.perform(post("/api/resume/import-url")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("请输入有效的 URL（以 http:// 或 https:// 开头）"));
        }

        @Test
        @DisplayName("内网地址 127.0.0.1 被拦截返回 400")
        void importUrl_localhost_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("url", "http://127.0.0.1/admin"));

            mockMvc.perform(post("/api/resume/import-url")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("不支持访问内网地址"));
        }

        @Test
        @DisplayName("内网地址 192.168.x 被拦截返回 400")
        void importUrl_privateNetwork_returns400() throws Exception {
            String body = objectMapper.writeValueAsString(Map.of("url", "http://192.168.1.1/internal"));

            mockMvc.perform(post("/api/resume/import-url")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("不支持访问内网地址"));
        }
    }

    @Nested
    @DisplayName("POST /api/resume/upload 文件上传")
    class Upload {

        @Test
        @DisplayName("空文件返回 400")
        void upload_emptyFile_returns400() throws Exception {
            MockMultipartFile empty = new MockMultipartFile(
                    "file", "empty.txt", "text/plain", new byte[0]);

            mockMvc.perform(multipart("/api/resume/upload").file(empty))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("请上传简历文件"));
        }

        @Test
        @DisplayName("文件超过 10MB 返回 400")
        void upload_oversizeFile_returns400() throws Exception {
            // 10MB + 1 字节，触发 size > 10*1024*1024 分支
            MockMultipartFile big = new MockMultipartFile(
                    "file", "big.txt", "text/plain", new byte[10 * 1024 * 1024 + 1]);

            mockMvc.perform(multipart("/api/resume/upload").file(big))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("文件大小不能超过 10MB"));
        }

        @Test
        @DisplayName("文件名为空返回 400")
        void upload_blankFilename_returns400() throws Exception {
            // MockMultipartFile 需非空 content 才能通过 isEmpty 校验，但 originalFilename 为空
            MockMultipartFile noName = new MockMultipartFile(
                    "file", "", "text/plain", "内容".getBytes());

            mockMvc.perform(multipart("/api/resume/upload").file(noName))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("文件名不能为空"));
        }

        @Test
        @DisplayName("不支持的扩展名（.docx）返回 400，且提示里带上「简历截图」这条新出路")
        void upload_unsupportedExt_returns400() throws Exception {
            MockMultipartFile docx = new MockMultipartFile(
                    "file", "resume.docx", "application/octet-stream", "内容".getBytes());

            mockMvc.perform(multipart("/api/resume/upload").file(docx))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    // v1.45.0：手机上「截图 → 识别」是最通用的取件方式，提示里必须让用户知道
                    .andExpect(jsonPath("$.message").value(
                            "仅支持 PDF / HTML / MD / TXT 文件，或简历截图（PNG / JPG / WEBP）"));
        }

        @Test
        @DisplayName("上传简历截图：走图片识别，返回文本并标记来源为图片")
        void upload_image_runsOcr() throws Exception {
            MockMultipartFile shot = new MockMultipartFile(
                    "file", "resume.png", "image/png",
                    new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0});
            when(resumeImageOcrService.extractText(any()))
                    .thenReturn(new com.example.interview.service.ResumeImageOcrService.OcrResult("陈嘉明\nJava 后端", false));
            when(resumeAnalysisService.analyze(any(), any(), any())).thenReturn("{\"score\":80}");

            mockMvc.perform(multipart("/api/resume/upload").file(shot))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.resumeText").value("陈嘉明\nJava 后端"))
                    .andExpect(jsonPath("$.data.fromImage").value("true"))
                    // 未截断时不应出现截断标记
                    .andExpect(jsonPath("$.data.imageTruncated").doesNotExist());
        }

        @Test
        @DisplayName("识别被输出上限截断时，如实标记 imageTruncated（不静默截断）")
        void upload_image_truncatedFlag() throws Exception {
            MockMultipartFile shot = new MockMultipartFile(
                    "file", "resume.png", "image/png",
                    new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0});
            when(resumeImageOcrService.extractText(any()))
                    .thenReturn(new com.example.interview.service.ResumeImageOcrService.OcrResult("前半部分", true));
            when(resumeAnalysisService.analyze(any(), any(), any())).thenReturn("{\"score\":70}");

            mockMvc.perform(multipart("/api/resume/upload").file(shot))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.imageTruncated").value("true"));
        }

        @Test
        @DisplayName("图片识别失败时返回 502 + 真实原因，不落进「文件是否损坏」那句笼统提示")
        void upload_image_ocrFailure_returns502() throws Exception {
            MockMultipartFile shot = new MockMultipartFile(
                    "file", "resume.png", "image/png",
                    new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0});
            when(resumeImageOcrService.extractText(any()))
                    .thenThrow(new IllegalStateException("图片识别未配置（app.ai.vision.api-key 为空）"));

            mockMvc.perform(multipart("/api/resume/upload").file(shot))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(502))
                    .andExpect(jsonPath("$.message").value("图片识别未配置（app.ai.vision.api-key 为空）"));
        }

        @Test
        @DisplayName("非法 Content-Type（image/jpeg）返回 400")
        void upload_invalidContentType_returns400() throws Exception {
            // 扩展名合法（.txt）但 CT 非法，验证 CT 白名单独立生效
            MockMultipartFile badCt = new MockMultipartFile(
                    "file", "resume.txt", "image/jpeg", "内容".getBytes());

            mockMvc.perform(multipart("/api/resume/upload").file(badCt))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("文件类型不受支持"));
        }

        @Test
        @DisplayName("PDF magic bytes 不匹配返回 400")
        void upload_invalidPdfMagic_returns400() throws Exception {
            // 文件名 .pdf 但内容不以 %PDF- 开头，验证 magic bytes 校验
            MockMultipartFile fakePdf = new MockMultipartFile(
                    "file", "resume.pdf", "application/pdf", "这不是PDF".getBytes());

            mockMvc.perform(multipart("/api/resume/upload").file(fakePdf))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("文件内容不是合法的 PDF"));
        }

        @Test
        @DisplayName("合法 TXT 上传返回 200 + analysis + resumeText")
        void upload_validTxt_returns200() throws Exception {
            MockMultipartFile txt = new MockMultipartFile(
                    "file", "resume.txt", "text/plain", "我的简历内容".getBytes());

            when(resumeParseService.parseToText(any(MultipartFile.class))).thenReturn("我的简历内容");
            when(resumeAnalysisService.analyze(eq(USER_ID), eq("我的简历内容"), eq("Java 后端")))
                    .thenReturn("{\"score\":80}");

            mockMvc.perform(multipart("/api/resume/upload")
                            .file(txt)
                            .param("targetJob", "Java 后端"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.analysis").value("{\"score\":80}"))
                    .andExpect(jsonPath("$.data.resumeText").value("我的简历内容"));
        }

        @Test
        @DisplayName("合法 PDF（magic bytes 正确）上传返回 200")
        void upload_validPdf_returns200() throws Exception {
            // %PDF- 开头通过 magic bytes 校验
            byte[] pdfBytes = "%PDF-1.4\n模拟PDF内容".getBytes();
            MockMultipartFile pdf = new MockMultipartFile(
                    "file", "resume.pdf", "application/pdf", pdfBytes);

            when(resumeParseService.parseToText(any(MultipartFile.class))).thenReturn("解析出的简历文本");
            when(resumeAnalysisService.analyze(eq(USER_ID), eq("解析出的简历文本"), eq("通用岗位")))
                    .thenReturn("{\"score\":90}");

            mockMvc.perform(multipart("/api/resume/upload").file(pdf))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.resumeText").value("解析出的简历文本"));
        }

        @Test
        @DisplayName("解析抛 IllegalArgumentException 返回 400 + 错误消息")
        void upload_parseIllegalArg_returns400() throws Exception {
            MockMultipartFile txt = new MockMultipartFile(
                    "file", "resume.txt", "text/plain", "内容".getBytes());

            when(resumeParseService.parseToText(any(MultipartFile.class)))
                    .thenThrow(new IllegalArgumentException("简历文件内容为空，请检查文件是否损坏"));

            mockMvc.perform(multipart("/api/resume/upload").file(txt))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("简历文件内容为空，请检查文件是否损坏"));
        }

        @Test
        @DisplayName("解析抛其他异常返回 500 兜底提示")
        void upload_parseUnexpected_returns500() throws Exception {
            MockMultipartFile txt = new MockMultipartFile(
                    "file", "resume.txt", "text/plain", "内容".getBytes());

            when(resumeParseService.parseToText(any(MultipartFile.class)))
                    .thenThrow(new RuntimeException("IO 崩了"));

            mockMvc.perform(multipart("/api/resume/upload").file(txt))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(500))
                    .andExpect(jsonPath("$.message").value("简历解析失败，请检查文件是否损坏或重试"));
        }
    }

    @Nested
    @DisplayName("POST /api/resume/upload-images 多图合并识别（v1.90.2）")
    class UploadImages {

        private static final byte[] PNG_BYTES =
                new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};

        private MockMultipartFile shot(String name) {
            return new MockMultipartFile("files", name, "image/png", PNG_BYTES);
        }

        @Test
        @DisplayName("多张截图按顺序合并文本，只分析一次、只入库一次")
        void multiImage_mergesTextsAndAnalyzesOnce() throws Exception {
            when(resumeImageOcrService.extractText(any()))
                    .thenReturn(new com.example.interview.service.ResumeImageOcrService.OcrResult("第一页：教育背景", false))
                    .thenReturn(new com.example.interview.service.ResumeImageOcrService.OcrResult("第二页：工作经历", false));
            when(resumeAnalysisService.analyze(any(), any(), any())).thenReturn("{\"score\":86}");

            mockMvc.perform(multipart("/api/resume/upload-images")
                            .file(shot("p1.png")).file(shot("p2.png")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.resumeText").value("第一页：教育背景\n\n第二页：工作经历"))
                    .andExpect(jsonPath("$.data.fromImage").value("true"))
                    .andExpect(jsonPath("$.data.imageCount").value("2"))
                    .andExpect(jsonPath("$.data.imageTruncated").doesNotExist());

            verify(resumeAnalysisService, times(1)).analyze(any(), any(), any());
            verify(resumeService, times(1))
                    .saveResume(any(), any(), any(), any());
        }

        @Test
        @DisplayName("批内混入伪装图片 → 整批在 OCR 前拒绝，前面几张不产生识别费用")
        void multiImage_fakeImageInBatch_rejectedBeforeOcr() throws Exception {
            MockMultipartFile fake = new MockMultipartFile(
                    "files", "p3.png", "image/png", "not an image".getBytes());

            mockMvc.perform(multipart("/api/resume/upload-images")
                            .file(shot("p1.png")).file(shot("p2.png")).file(fake))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("不是受支持的图片格式（支持 PNG / JPG / WEBP / GIF）"));

            verify(resumeImageOcrService, never()).extractText(any());
        }

        @Test
        @DisplayName("入库失败：仍返回分析结果，但带 saved=false 让前端如实提示")
        void multiImage_saveFails_flagsNotSaved() throws Exception {
            when(resumeImageOcrService.extractText(any()))
                    .thenReturn(new com.example.interview.service.ResumeImageOcrService.OcrResult("教育背景", false));
            when(resumeAnalysisService.analyze(any(), any(), any())).thenReturn("{\"score\":80}");
            org.mockito.Mockito.doThrow(new RuntimeException("db down"))
                    .when(resumeService).saveResume(any(), any(), any(), any());

            mockMvc.perform(multipart("/api/resume/upload-images").file(shot("p1.png")))
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.saved").value("false"));
        }

        @Test
        @DisplayName("超过 5 张返回 400，不调用识别")
        void multiImage_moreThanFive_returns400() throws Exception {
            var request = multipart("/api/resume/upload-images");
            for (int i = 1; i <= 6; i++) request.file(shot("p" + i + ".png"));

            mockMvc.perform(request)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("一次最多合并 5 张截图"));

            verify(resumeImageOcrService, never()).extractText(any());
        }

        @Test
        @DisplayName("非图片文件返回 400（该入口只收截图）")
        void multiImage_nonImage_returns400() throws Exception {
            MockMultipartFile pdf = new MockMultipartFile(
                    "files", "resume.pdf", "application/pdf", "%PDF-1.4".getBytes());

            mockMvc.perform(multipart("/api/resume/upload-images").file(pdf))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("这里只接受简历截图（PNG / JPG / WEBP / GIF）"));
        }

        @Test
        @DisplayName("某张识别失败返回 502 + 真实原因，不静默丢弃该页")
        void multiImage_ocrFailure_returns502() throws Exception {
            when(resumeImageOcrService.extractText(any()))
                    .thenThrow(new IllegalStateException("图片识别未配置（app.ai.vision.api-key 为空）"));

            mockMvc.perform(multipart("/api/resume/upload-images").file(shot("p1.png")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(502))
                    .andExpect(jsonPath("$.message").value("图片识别未配置（app.ai.vision.api-key 为空）"));

            verify(resumeAnalysisService, never()).analyze(any(), any(), any());
        }

        @Test
        @DisplayName("截图里没有文字时返回 400，不产生空简历")
        void multiImage_blankText_returns400() throws Exception {
            when(resumeImageOcrService.extractText(any()))
                    .thenReturn(new com.example.interview.service.ResumeImageOcrService.OcrResult("   ", false));

            mockMvc.perform(multipart("/api/resume/upload-images").file(shot("p1.png")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("截图里没有识别到文字，请重新截取清晰、完整的简历页面"));

            verify(resumeAnalysisService, never()).analyze(any(), any(), any());
        }

        @Test
        @DisplayName("任一张被输出上限截断时标记 imageTruncated")
        void multiImage_truncatedFlag() throws Exception {
            when(resumeImageOcrService.extractText(any()))
                    .thenReturn(new com.example.interview.service.ResumeImageOcrService.OcrResult("第一页", false))
                    .thenReturn(new com.example.interview.service.ResumeImageOcrService.OcrResult("第二页", true));
            when(resumeAnalysisService.analyze(any(), any(), any())).thenReturn("{\"score\":70}");

            mockMvc.perform(multipart("/api/resume/upload-images")
                            .file(shot("p1.png")).file(shot("p2.png")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.imageTruncated").value("true"));
        }
    }

    @Nested
    @DisplayName("GET /api/resume/history & /api/resume/{id} 历史与详情")
    class HistoryAndGetById {

        @Test
        @DisplayName("history 返回当前用户简历列表")
        void history_returnsList() throws Exception {
            ResumeEntity r1 = ResumeEntity.builder()
                    .id(1L).userId(USER_ID).content("简历1").targetJob("Java 后端")
                    .overallScore(80).createdAt(LocalDateTime.now()).build();
            when(resumeService.listByUser(USER_ID)).thenReturn(List.of(r1));

            mockMvc.perform(get("/api/resume/history"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data[0].id").value(1))
                    .andExpect(jsonPath("$.data[0].content").value("简历1"));
        }

        @Test
        @DisplayName("history 空列表返回 200 + []")
        void history_emptyList_returns200() throws Exception {
            when(resumeService.listByUser(USER_ID)).thenReturn(List.of());

            mockMvc.perform(get("/api/resume/history"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data").isArray())
                    .andExpect(jsonPath("$.data").isEmpty());
        }

        @Test
        @DisplayName("getById 返回本人简历详情")
        void getById_ownResume_returns200() throws Exception {
            ResumeEntity r = ResumeEntity.builder()
                    .id(1L).userId(USER_ID).content("我的简历").targetJob("Java 后端")
                    .overallScore(75).createdAt(LocalDateTime.now()).build();
            when(resumeService.getByIdAndUser(1L, USER_ID)).thenReturn(r);

            mockMvc.perform(get("/api/resume/1"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.id").value(1))
                    .andExpect(jsonPath("$.data.content").value("我的简历"));
        }

        @Test
        @DisplayName("getById 越权访问他人简历返回 403（IDOR 防御，v1.16 语义修正）")
        void getById_otherUserResume_returns403() throws Exception {
            // v1.16：Service 层 getByIdAndUser 越权改抛 AccessDeniedException
            // GlobalExceptionHandler @ResponseStatus(FORBIDDEN) 映射为 HTTP 403
            when(resumeService.getByIdAndUser(1L, USER_ID))
                    .thenThrow(new org.springframework.security.access.AccessDeniedException("无权访问该简历"));

            mockMvc.perform(get("/api/resume/1"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value(403))
                    .andExpect(jsonPath("$.message").value("无权访问该资源"));
        }

        @Test
        @DisplayName("getById 简历不存在返回 404（P3-01：与契约文档和 /api/jobs/{id} 对齐）")
        void getById_notFound_returns404() throws Exception {
            // 2026-09-26 第三轮 P3-01：此前返回 400「请求参数错误：…」，
            // 与 docs/api-error-contract.md（「404 资源不存在」）以及
            // GET /api/jobs/{id}（返回 404）都不一致。现统一为 404，且不再套「请求参数错误」前缀。
            when(resumeService.getByIdAndUser(999L, USER_ID))
                    .thenThrow(new com.example.interview.common.ResourceNotFoundException("简历不存在：999"));

            mockMvc.perform(get("/api/resume/999"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value(404))
                    .andExpect(jsonPath("$.message").value("简历不存在：999"));
        }
    }

    @Nested
    @DisplayName("POST /api/resume/export-check 导出体检（v1.85.0）")
    class ExportCheck {

        private MockMultipartFile pdf(String name, byte[] bytes) {
            return new MockMultipartFile("file", name, "application/pdf", bytes);
        }

        @Test
        @DisplayName("合法 PDF：返回结构化报告")
        void exportCheck_ok_returnsReport() throws Exception {
            ExportCheckReport report = new ExportCheckReport(
                    "warn", "这份 PDF 可以被读取，另有 1 项建议优化", 2, 820,
                    List.of(new CheckItem("pdf-open", "PDF 结构", "pass", "可正常打开，共 2 页"),
                            new CheckItem("pages", "页数", "warn", "2 页")));
            when(resumeExportCheckService.check(any(MultipartFile.class))).thenReturn(report);

            mockMvc.perform(multipart("/api/resume/export-check")
                            .file(pdf("resume.pdf", "%PDF-1.7 content".getBytes())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.verdict").value("warn"))
                    .andExpect(jsonPath("$.data.pageCount").value(2))
                    .andExpect(jsonPath("$.data.charCount").value(820))
                    .andExpect(jsonPath("$.data.checks[0].id").value("pdf-open"))
                    .andExpect(jsonPath("$.data.checks[0].status").value("pass"));
        }

        @Test
        @DisplayName("空文件返回 400")
        void exportCheck_emptyFile_returns400() throws Exception {
            mockMvc.perform(multipart("/api/resume/export-check")
                            .file(new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0])))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("请上传导出的简历文件（PDF / HTML / MD）"));
        }

        @Test
        @DisplayName("不支持的扩展名（docx）返回 400，引导使用导出产物格式")
        void exportCheck_nonPdf_returns400() throws Exception {
            mockMvc.perform(multipart("/api/resume/export-check")
                            .file(new MockMultipartFile("file", "resume.docx", "application/pdf",
                                    "%PDF-1.7".getBytes())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value(
                            "导出体检支持 PDF / HTML / MD / TXT：请上传编辑器导出的文件（docx 请先转 PDF）"));
        }

        @Test
        @DisplayName("v2.2.7（M04）：HTML / MD 导出文件放行进入体检服务")
        void exportCheck_textDocs_accepted() throws Exception {
            for (String name : new String[]{"resume.html", "resume.md", "resume.txt"}) {
                mockMvc.perform(multipart("/api/resume/export-check")
                                .file(new MockMultipartFile("file", name, "text/plain",
                                        "# 张三".getBytes())))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.code").value(200));
            }
            verify(resumeExportCheckService, times(3)).check(any(MultipartFile.class));
        }

        @Test
        @DisplayName("后缀是 .pdf 但内容不是 PDF：按 magic bytes 拦下，不进入解析器")
        void exportCheck_badMagic_returns400() throws Exception {
            mockMvc.perform(multipart("/api/resume/export-check")
                            .file(pdf("fake.pdf", "PK\u0003\u0004 其实是 zip".getBytes())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("文件内容不是合法的 PDF"));

            verify(resumeExportCheckService, never()).check(any(MultipartFile.class));
        }

        @Test
        @DisplayName("Content-Type 不符（如 image/png）返回 400")
        void exportCheck_wrongContentType_returns400() throws Exception {
            mockMvc.perform(multipart("/api/resume/export-check")
                            .file(new MockMultipartFile("file", "resume.pdf", "image/png",
                                    "%PDF-1.7".getBytes())))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("文件类型不受支持"));
        }
    }

    @Nested
    @DisplayName("POST /api/resume/import-pdf-url 分享链接导入 PDF（v1.90.0）")
    class ImportPdfUrl {

        private static final String PDF_URL = "https://example.com/files/resume.pdf";

        private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder postJson(
                Map<String, Object> body) throws Exception {
            return post("/api/resume/import-pdf-url")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(body));
        }

        @Test
        @DisplayName("URL 为空返回 400")
        void importPdf_emptyUrl_returns400() throws Exception {
            mockMvc.perform(postJson(Map.of("url", "", "authorized", true)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("URL 不能为空"));
        }

        @Test
        @DisplayName("未确认授权返回 400，且不发起下载")
        void importPdf_withoutConsent_returns400() throws Exception {
            mockMvc.perform(postJson(Map.of("url", PDF_URL)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("请先确认你已获得该简历的分享授权"));

            verify(remotePdfFetcher, never()).fetch(anyString());
        }

        @Test
        @DisplayName("内网地址被 SSRF 校验拦截，不发起下载")
        void importPdf_localhost_returns400() throws Exception {
            mockMvc.perform(postJson(Map.of(
                            "url", "http://127.0.0.1/private.pdf", "authorized", true)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("不支持访问内网地址"));

            verify(remotePdfFetcher, never()).fetch(anyString());
        }

        @Test
        @DisplayName("链接是网页时返回 400 + 明确原因")
        void importPdf_htmlLink_returns400() throws Exception {
            when(ssrfGuard.validate(PDF_URL))
                    .thenReturn(com.example.interview.util.SsrUrlValidator.Result.pass(PDF_URL));
            when(remotePdfFetcher.fetch(PDF_URL)).thenThrow(new IllegalArgumentException(
                    "链接返回的是网页，不是 PDF 文件。请打开该页面下载 PDF 后从本地上传"));

            mockMvc.perform(postJson(Map.of(
                            "url", PDF_URL, "authorized", true, "targetJob", "Java 后端")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value(
                            "链接返回的是网页，不是 PDF 文件。请打开该页面下载 PDF 后从本地上传"));
        }

        @Test
        @DisplayName("合法 PDF：返回 analysis / resumeText / 文件名，并走同一套 PDF 解析")
        void importPdf_ok_returnsAnalysis() throws Exception {
            byte[] pdf = "%PDF-1.4\n简历".getBytes();
            when(ssrfGuard.validate(PDF_URL))
                    .thenReturn(com.example.interview.util.SsrUrlValidator.Result.pass(PDF_URL));
            when(remotePdfFetcher.fetch(PDF_URL))
                    .thenReturn(new com.example.interview.service.RemotePdfFetcher.FetchedPdf(
                            pdf, "吴宇威-Java后端.pdf"));
            when(resumeParseService.parsePdfToText(pdf)).thenReturn("吴宇威\nJava 后端工程师");
            when(resumeAnalysisService.analyze(USER_ID, "吴宇威\nJava 后端工程师", "Java 后端"))
                    .thenReturn("{\"overallScore\":88}");

            mockMvc.perform(postJson(Map.of(
                            "url", PDF_URL, "authorized", true, "targetJob", "Java 后端")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200))
                    .andExpect(jsonPath("$.data.analysis").value("{\"overallScore\":88}"))
                    .andExpect(jsonPath("$.data.resumeText").value("吴宇威\nJava 后端工程师"))
                    .andExpect(jsonPath("$.data.fileName").value("吴宇威-Java后端.pdf"))
                    .andExpect(jsonPath("$.data.source").value("third-party-pdf"));

            verify(resumeParseService).parsePdfToText(pdf);
            verify(resumeService).saveResume(USER_ID, "吴宇威\nJava 后端工程师",
                    "Java 后端", "{\"overallScore\":88}");
        }

        @Test
        @DisplayName("PDF 解析失败返回 400 + 真实原因")
        void importPdf_parseFailure_returns400() throws Exception {
            byte[] pdf = "%PDF-1.4\n坏文件".getBytes();
            when(ssrfGuard.validate(PDF_URL))
                    .thenReturn(com.example.interview.util.SsrUrlValidator.Result.pass(PDF_URL));
            when(remotePdfFetcher.fetch(PDF_URL))
                    .thenReturn(new com.example.interview.service.RemotePdfFetcher.FetchedPdf(pdf, "resume.pdf"));
            when(resumeParseService.parsePdfToText(pdf))
                    .thenThrow(new IllegalArgumentException("文件内容不是合法的 PDF"));

            mockMvc.perform(postJson(Map.of("url", PDF_URL, "authorized", true)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value("文件内容不是合法的 PDF"));
        }
    }
}
