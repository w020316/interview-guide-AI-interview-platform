package com.example.interview.controller;

import com.example.interview.common.BusinessException;
import com.example.interview.interceptor.RateLimitInterceptor;
import com.example.interview.security.JwtUtil;
import com.example.interview.service.resume.ResumePdfService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link ResumePdfController} MockMvc 测试（v2.2.8，M03）。
 */
@WebMvcTest(controllers = ResumePdfController.class,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration")
class ResumePdfControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ResumePdfService resumePdfService;

    @MockitoBean
    private JwtUtil jwtUtil;

    @MockitoBean
    private RateLimitInterceptor rateLimitInterceptor;

    @BeforeEach
    void setUp() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("7", null, List.of()));
        when(rateLimitInterceptor.preHandle(any(), any(), any())).thenReturn(true);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("POST /api/resume/export/pdf 返回 application/pdf 与附件文件名、页数头")
    void exportPdf_returnsPdfBytes() throws Exception {
        byte[] pdf = "%PDF-1.4 fake".getBytes(StandardCharsets.ISO_8859_1);
        when(resumePdfService.export(any(), any(), anyMap()))
                .thenReturn(new ResumePdfService.ExportResult(pdf, 2, "张三-简历.pdf"));

        MvcResult result = mockMvc.perform(post("/api/resume/export/pdf")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"templateId\":\"classic-single\",\"doc\":{\"basics\":{\"name\":\"张三\"}},\"options\":{\"margin\":\"compact\"}}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("X-Pdf-Pages", "2"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("attachment")))
                .andReturn();
        assertThat(result.getResponse().getContentAsByteArray()).isEqualTo(pdf);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> opts = ArgumentCaptor.forClass(Map.class);
        verify(resumePdfService).export(any(), eq("classic-single"), opts.capture());
        assertThat(opts.getValue()).containsEntry("margin", "compact");
    }

    @Test
    @DisplayName("内容为空：业务异常映射为 400 JSON（code=400）")
    void exportPdf_emptyDoc_returns400Json() throws Exception {
        when(resumePdfService.export(any(), any(), anyMap()))
                .thenThrow(new BusinessException(400, "简历内容为空，请先填写内容后再导出 PDF"));

        mockMvc.perform(post("/api/resume/export/pdf")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"doc\":{}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("简历内容为空，请先填写内容后再导出 PDF"));
    }

    @Test
    @DisplayName("请求体缺失：返回 400 业务码")
    void exportPdf_missingBody() throws Exception {
        mockMvc.perform(post("/api/resume/export/pdf").contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    @DisplayName("按用户限流：超过 20 次/分钟返回 429")
    void exportPdf_rateLimited() throws Exception {
        byte[] pdf = "%PDF-1.4 fake".getBytes(StandardCharsets.ISO_8859_1);
        when(resumePdfService.export(any(), any(), anyMap()))
                .thenReturn(new ResumePdfService.ExportResult(pdf, 1, "a.pdf"));
        // 用独立用户 ID，避免限流计数串到同一上下文的其它用例
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("rate-user", null, List.of()));
        String body = "{\"doc\":{\"summary\":\"x\"}}";
        for (int i = 0; i < 20; i++) {
            mockMvc.perform(post("/api/resume/export/pdf").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(post("/api/resume/export/pdf").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value(429));
        verify(resumePdfService, times(20)).export(any(), any(), anyMap());
    }
}
