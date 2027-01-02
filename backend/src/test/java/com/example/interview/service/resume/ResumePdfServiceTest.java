package com.example.interview.service.resume;

import com.example.interview.common.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link ResumePdfService} 单测（v2.2.8，M03）：生成真实 PDF 并校验文字层 / 分页 / 参数。
 */
class ResumePdfServiceTest {

    private final ResumePdfService service = new ResumePdfService();
    private final ObjectMapper mapper = new ObjectMapper();

    private static final String SAMPLE_JSON = """
            {
              "basics": {
                "name": "张三",
                "title": "Java 后端开发工程师",
                "phone": "13800138000",
                "email": "zhangsan@example.com",
                "location": "上海",
                "links": [{"label": "GitHub", "url": "https://github.com/zhangsan"}]
              },
              "summary": "5 年后端开发经验，熟悉 Spring Boot 与分布式系统。",
              "education": [
                {"school": "复旦大学", "degree": "本科", "major": "计算机科学", "start": "2015.09", "end": "2019.06", "gpa": "3.8", "highlights": ["一等奖学金"]}
              ],
              "experience": [
                {"org": "示例科技", "role": "高级后端工程师", "start": "2021.03", "end": "至今", "location": "上海", "bullets": ["主导订单系统重构，QPS 提升 3 倍", "搭建链路追踪体系"]}
              ],
              "projects": [
                {"name": "分布式任务调度平台", "role": "核心开发", "start": "2022.01", "end": "2022.12", "tech": ["Java", "Spring Boot", "Redis"], "bullets": ["支持百万级任务调度"]}
              ],
              "skills": [
                {"category": "后端", "items": ["Java", "Spring Boot", "MySQL", "Redis"]}
              ],
              "extras": [
                {"title": "系统架构设计师", "date": "2023.11", "desc": "软考高级"}
              ]
            }
            """;

    private Object sampleDoc() throws Exception {
        return mapper.readValue(SAMPLE_JSON, Map.class);
    }

    private static String extractText(byte[] pdf, int maxPages) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setEndPage(maxPages);
            return stripper.getText(doc);
        }
    }

    @Test
    @DisplayName("导出真实 PDF：中文姓名 / 联系方式 / 各章节与要点均有可提取文字层")
    void export_containsSelectableChineseText() throws Exception {
        ResumePdfService.ExportResult result = service.export(sampleDoc(), "classic-single", null);

        assertThat(result.bytes().length).isGreaterThan(1000);
        assertThat(new String(result.bytes(), 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        assertThat(result.pageCount()).isEqualTo(1);
        assertThat(result.filename()).isEqualTo("张三-简历.pdf");

        String text = extractText(result.bytes(), 10);
        assertThat(text).contains("张三");
        assertThat(text).contains("zhangsan@example.com");
        assertThat(text).contains("个人简介");
        assertThat(text).contains("工作经历");
        assertThat(text).contains("示例科技");
        assertThat(text).contains("主导订单系统重构");
        assertThat(text).contains("项目经历");
        assertThat(text).contains("复旦大学");
        assertThat(text).contains("技能专长");
        assertThat(text).contains("系统架构设计师");
        assertThat(text).contains("GPA 3.8");
    }

    @Test
    @DisplayName("章节顺序跟随模板：学术模板把教育背景排在个人简介之前")
    void export_followsTemplateSectionOrder() throws Exception {
        byte[] pdf = service.export(sampleDoc(), "academic-cv", Map.of()).bytes();
        String text = extractText(pdf, 10);
        // PDFTextStripper 先输出页眉（含姓名），再按排版顺序输出章节
        int edu = text.indexOf("教育背景");
        int exp = text.indexOf("工作经历");
        int summary = text.indexOf("个人简介");
        assertThat(edu).isGreaterThan(-1);
        assertThat(summary).isGreaterThan(-1);
        assertThat(edu).isLessThan(summary);
        assertThat(summary).isLessThan(exp);
    }

    @Test
    @DisplayName("长内容自动分页：至少两页且页脚带页码，文字不丢失")
    void export_longContentPaginates() throws Exception {
        Map<String, Object> doc = new HashMap<>();
        doc.put("basics", Map.of("name", "李四", "email", "lisi@example.com"));
        StringBuilder longBullet = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            longBullet.append("负责核心模块设计与性能优化，将接口响应时间从 800ms 降到 120ms。");
        }
        java.util.List<Map<String, Object>> experience = new java.util.ArrayList<>();
        for (int i = 0; i < 12; i++) {
            experience.add(Map.of("org", "公司" + i, "role", "工程师", "start", "2020.01", "end", "2021.01",
                    "bullets", java.util.List.of(longBullet.toString(), "第二条要点")));
        }
        doc.put("experience", experience);

        ResumePdfService.ExportResult result = service.export(doc, "classic-single", null);
        assertThat(result.pageCount()).isGreaterThan(1);
        try (PDDocument pdf = Loader.loadPDF(result.bytes())) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(result.pageCount());
        }
        String text = extractText(result.bytes(), 100);
        assertThat(text).contains("李四");
        assertThat(text).contains("1 / " + result.pageCount());
        assertThat(text).contains("2 / " + result.pageCount());
        assertThat(text).contains("公司11");
    }

    @Test
    @DisplayName("导出参数生效：LETTER 纸张 / 边距 / 字号 均改变输出，且与参数同源")
    void export_optionsChangeOutput() throws Exception {
        ResumePdfService.ExportResult a4 = service.export(sampleDoc(), "classic-single", null);
        ResumePdfService.ExportResult letter = service.export(sampleDoc(), "classic-single",
                Map.of("pageSize", "letter", "margin", "compact", "fontScale", "large"));

        try (PDDocument d1 = Loader.loadPDF(a4.bytes()); PDDocument d2 = Loader.loadPDF(letter.bytes())) {
            PDRectangle r1 = d1.getPage(0).getMediaBox();
            PDRectangle r2 = d2.getPage(0).getMediaBox();
            assertThat(r1.getWidth()).isBetween(594f, 597f);
            assertThat(r1.getHeight()).isBetween(840f, 844f);
            assertThat(r2.getWidth()).isBetween(611f, 613f);
            assertThat(r2.getHeight()).isBetween(791f, 793f);
        }
        // 字号放大后同样内容占用更多纵向空间（或至少字节流不同）
        assertThat(letter.bytes()).isNotEqualTo(a4.bytes());

        ResumePdfService.ExportResult wide = service.export(sampleDoc(), "classic-single",
                Map.of("margin", "wide"));
        assertThat(wide.bytes()).isNotEqualTo(a4.bytes());
        assertThat(wide.pageCount()).isGreaterThanOrEqualTo(a4.pageCount());
    }

    @Test
    @DisplayName("参数白名单校验：非法取值返回 400 业务异常")
    void export_invalidOptionsRejected() throws Exception {
        assertThatThrownBy(() -> service.export(sampleDoc(), "classic-single", Map.of("pageSize", "B5")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("纸张类型")
                .extracting(e -> ((BusinessException) e).getStatus()).isEqualTo(400);
        assertThatThrownBy(() -> service.export(sampleDoc(), "classic-single", Map.of("margin", "huge")))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.export(sampleDoc(), "classic-single", Map.of("fontScale", "xl")))
                .isInstanceOf(BusinessException.class);
        // 空值回退默认值，不报错
        ResumePdfService.PdfOptions def = ResumePdfService.PdfOptions.from(
                Map.of("pageSize", "  ", "margin", ""));
        assertThat(def).isEqualTo(ResumePdfService.PdfOptions.DEFAULT);
        assertThat(ResumePdfService.PdfOptions.from(Map.of("pageSize", "a4", "margin", "Wide")).margin())
                .isEqualTo("wide");
    }

    @Test
    @DisplayName("空内容 / 非法结构 / 错误 JSON 字符串 → 400 业务异常")
    void export_rejectsEmptyOrInvalidDoc() {
        assertThatThrownBy(() -> service.export(null, "classic-single", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("为空")
                .extracting(e -> ((BusinessException) e).getStatus()).isEqualTo(400);
        assertThatThrownBy(() -> service.export("  ", "classic-single", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("为空");
        assertThatThrownBy(() -> service.export("{not-json", "classic-single", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("格式");
        assertThatThrownBy(() -> service.export("[1,2,3]", "classic-single", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("格式");
        assertThatThrownBy(() -> service.export(Map.of(), "classic-single", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("为空");
        assertThatThrownBy(() -> service.export("x".repeat(ResumePdfService.MAX_DOC_JSON_CHARS + 1), "classic-single", null))
                .isInstanceOf(BusinessException.class).hasMessageContaining("过长");
    }

    @Test
    @DisplayName("JSON 字符串入参 / 未知模板回落 / 特殊字符与 emoji 不导致失败")
    void export_toleratesJsonStringUnknownTemplateAndUnsupportedChars() throws Exception {
        Map<String, Object> doc = new HashMap<>();
        doc.put("basics", Map.of("name", "王五😀", "title", "产品经理"));
        doc.put("summary", "擅长 <script>alert(1)</script> & 数据分析…—•");
        String json = mapper.writeValueAsString(doc);

        ResumePdfService.ExportResult result = service.export(json, "no-such-template", null);
        assertThat(result.pageCount()).isEqualTo(1);
        String text = extractText(result.bytes(), 5);
        assertThat(text).contains("王五?");
        assertThat(text).contains("产品经理");
        assertThat(text).contains("数据分析");
    }

    @Test
    @DisplayName("英文模板：章节标题为英文、文件名后缀 -resume.pdf")
    void export_englishTemplate() throws Exception {
        ResumePdfService.ExportResult result = service.export(sampleDoc(), "intl-en", null);
        assertThat(result.filename()).isEqualTo("张三-resume.pdf");
        String text = extractText(result.bytes(), 10);
        assertThat(text).contains("SUMMARY");
        assertThat(text).contains("EXPERIENCE");
        assertThat(text).contains("EDUCATION");
    }

    @Test
    @DisplayName("空姓名兜底占位「你的姓名」；无任何内容之外仅基本信息也可导出")
    void export_fallbackName() throws Exception {
        ResumePdfService.ExportResult result = service.export(
                Map.of("summary", "只有一段简介"), "classic-single", null);
        assertThat(result.filename()).isEqualTo("我的简历-简历.pdf");
        assertThat(extractText(result.bytes(), 3)).contains("你的姓名").contains("只有一段简介");
    }

    @Test
    @DisplayName("supportsOptions 与 PdfOptions 白名单一致")
    void supportedOptions_matchesDefaults() {
        assertThat(ResumePdfService.supportedOptions().keySet())
                .containsExactly("pageSize", "margin", "fontScale");
    }
}
