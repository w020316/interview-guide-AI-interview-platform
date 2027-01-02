package com.example.interview.controller;

import com.example.interview.common.BusinessException;
import com.example.interview.common.RateLimitExceededException;
import com.example.interview.service.resume.ResumePdfService;
import com.example.interview.util.PerUserRateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 简历服务端 PDF 导出接口（v2.2.8，体验审计缺失功能 M03）。
 *
 * <p>POST /api/resume/export/pdf
 * Body: {@code {doc: {...简历对象...}, templateId?: "classic-single",
 * options?: {pageSize?: "A4|LETTER", margin?: "compact|normal|wide", fontScale?: "small|normal|large"}}}
 *
 * <p>返回二进制 PDF（Content-Type: application/pdf + Content-Disposition 附件下载），
 * 成功时附带 {@code X-Pdf-Pages} 页数响应头。失败时由全局异常处理器返回标准 JSON
 * （HTTP 400/429/503 + {@code Result} 结构）——因此这里**不**在 mapping 上声明
 * {@code produces = application/pdf}，否则异常响应会被内容协商卡住。
 *
 * <p>与 {@code /api/resume/export-check} 同一限流思路（20 次/分钟/用户）：不消耗 AI 配额，
 * 但排版 + 字体嵌入有 CPU/内存成本。
 */
@Tag(name = "简历导出", description = "服务端生成真实文字层 PDF")
@RestController
@RequestMapping("/api/resume/export")
public class ResumePdfController {

    private final ResumePdfService resumePdfService;

    /** 导出限流：20 次/分钟/用户 */
    private final PerUserRateLimiter exportLimiter = new PerUserRateLimiter(20, 60_000L);

    public ResumePdfController(ResumePdfService resumePdfService) {
        this.resumePdfService = resumePdfService;
    }

    private String currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getPrincipal() == null) {
            throw new IllegalStateException("未认证用户");
        }
        return auth.getPrincipal().toString();
    }

    @Operation(summary = "服务端导出简历 PDF（真实文字层，可配置纸张/页边距/字号）")
    @PostMapping("/pdf")
    public ResponseEntity<byte[]> exportPdf(@RequestBody(required = false) Map<String, Object> req) {
        String userId = currentUserId();
        if (!exportLimiter.allow(userId)) {
            throw new RateLimitExceededException("导出太频繁了，请一分钟后再试");
        }
        if (req == null) {
            throw new BusinessException(400, "请求体不能为空");
        }
        String templateId = req.get("templateId") == null ? null : String.valueOf(req.get("templateId"));
        Map<String, Object> options = new LinkedHashMap<>();
        if (req.get("options") instanceof Map<?, ?> raw) {
            for (Map.Entry<?, ?> e : raw.entrySet()) {
                if (e.getKey() != null) {
                    options.put(String.valueOf(e.getKey()), e.getValue());
                }
            }
        }
        ResumePdfService.ExportResult result = resumePdfService.export(req.get("doc"), templateId, options);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(result.filename(), StandardCharsets.UTF_8).build());
        headers.setContentLength(result.bytes().length);
        headers.set("X-Pdf-Pages", String.valueOf(result.pageCount()));
        headers.set("X-Content-Type-Options", "nosniff");
        return ResponseEntity.ok().headers(headers).body(result.bytes());
    }
}
