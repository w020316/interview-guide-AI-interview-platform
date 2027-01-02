package com.example.interview.service.resume;

import com.example.interview.common.BusinessException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 简历 PDF 服务端生成（v2.2.8，体验审计缺失功能 M03）。
 *
 * <h2>为什么要有服务端 PDF</h2>
 *
 * <p>此前「导出 PDF」走浏览器打印对话框「另存为 PDF」：桌面端可用，但在移动端 WebView、
 * 部分企业浏览器里打印入口不可用或不稳定，且用户无法控制纸张 / 页边距 / 字号。
 * 本服务用 PDFBox 直接排版并输出**带真实文字层**的 PDF（字体子集内嵌），
 * 招聘系统（ATS）可以正常提取姓名、联系方式与经历文本。
 *
 * <h2>版式与模板的关系</h2>
 *
 * <p>服务端 PDF 采用<b>单栏 ATS 友好版式</b>：页眉（姓名 / 求职意向 / 联系方式 / 链接）+
 * 模板定义的章节顺序。它不复制前端 11 套模板的视觉细节（分栏 / 时间线装饰等），
 * 而是保证「哪里都能导出、机器可读、参数可控」；需要与预览完全一致的排版时仍可用
 * 浏览器打印。模板仅影响章节顺序与「中/英文」章节标题、语言（`intl-en`）。
 *
 * <h2>参数</h2>
 *
 * <ul>
 *   <li>{@code pageSize}: A4（默认） / LETTER</li>
 *   <li>{@code margin}: compact（10mm） / normal（15mm，默认） / wide（20mm）</li>
 *   <li>{@code fontScale}: small（0.9） / normal（1.0，默认） / large（1.15）</li>
 * </ul>
 *
 * <h2>字体</h2>
 *
 * <p>内嵌字体为 Noto Sans SC（SIL OFL 1.1）子集：ASCII、常用符号与 GB2312 全部汉字
 * （见 {@code resources/fonts/OFL.txt}）。字体缺失的字符（如 emoji、生僻字）替换为 `?`，
 * 避免 PDFBox 因无字形直接抛错导致整份导出失败。
 */
@Service
public class ResumePdfService {

    private static final Logger log = LoggerFactory.getLogger(ResumePdfService.class);

    /** 内嵌字体资源（相对 classpath） */
    static final String FONT_RESOURCE = "fonts/NotoSansSC-Regular-subset.ttf";

    /** 简历 JSON 文本上限（字符）：防止超长输入把排版循环拖死 */
    static final int MAX_DOC_JSON_CHARS = 200_000;

    /** 单份 PDF 最大页数：超出后停止排版并提示精简内容（防止异常输入生成巨型文件） */
    static final int MAX_PAGES = 30;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Object FONT_LOCK = new Object();
    private static byte[] FONT_BYTES;

    private static final float[] INK = {0.110f, 0.098f, 0.090f};
    private static final float[] ACCENT = {0.059f, 0.463f, 0.431f};
    private static final float[] MUTED = {0.341f, 0.322f, 0.306f};
    private static final float[] RULE = {0.878f, 0.867f, 0.851f};

    /**
     * 导出参数（不可变）；通过 {@link #from(Map)} 做白名单校验。
     */
    public record PdfOptions(String pageSize, String margin, String fontScale) {
        public static final PdfOptions DEFAULT = new PdfOptions("A4", "normal", "normal");

        public static PdfOptions from(Map<String, Object> raw) {
            if (raw == null || raw.isEmpty()) {
                return DEFAULT;
            }
            String page = pick(raw.get("pageSize"), "A4",
                    Map.of("A4", "A4", "LETTER", "LETTER"), "纸张类型", "A4 / LETTER", true);
            String margin = pick(raw.get("margin"), "normal",
                    Map.of("compact", "compact", "normal", "normal", "wide", "wide"),
                    "页边距", "compact / normal / wide", false);
            String fontScale = pick(raw.get("fontScale"), "normal",
                    Map.of("small", "small", "normal", "normal", "large", "large"),
                    "字号", "small / normal / large", false);
            return new PdfOptions(page, margin, fontScale);
        }

        private static String pick(Object rawValue, String defaultValue, Map<String, String> allowed,
                                   String label, String allowedText, boolean upperCase) {
            if (rawValue == null) {
                return defaultValue;
            }
            String v = String.valueOf(rawValue).trim();
            if (v.isEmpty()) {
                return defaultValue;
            }
            String key = upperCase ? v.toUpperCase(Locale.ROOT) : v.toLowerCase(Locale.ROOT);
            String hit = allowed.get(key);
            if (hit == null) {
                String shown = v.length() > 24 ? v.substring(0, 24) + "…" : v;
                throw new BusinessException(400, "不支持的" + label + "：" + shown + "（可选 " + allowedText + "）");
            }
            return hit;
        }
    }

    /** 导出结果：PDF 字节 + 页数 + 建议文件名（Content-Disposition 用） */
    public record ExportResult(byte[] bytes, int pageCount, String filename) {
    }

    /* ────────────────────────── 公开入口 ────────────────────────── */

    /**
     * 从「可能是任意形状」的简历对象导出 PDF。
     *
     * @param doc        简历对象（Map / JsonNode / JSON 字符串，字段同前端 ResumeDoc）
     * @param templateId 模板 ID（未知时回落 classic-single）
     * @param rawOptions 导出参数（可空）
     * @throws BusinessException 400：内容为空 / 格式错误 / 参数非法；503：渲染失败
     */
    public ExportResult export(Object doc, String templateId, Map<String, Object> rawOptions) {
        JsonNode root;
        if (doc == null) {
            throw new BusinessException(400, "简历内容为空，请先填写内容后再导出 PDF");
        }
        if (doc instanceof String text) {
            if (text.isBlank()) {
                throw new BusinessException(400, "简历内容为空，请先填写内容后再导出 PDF");
            }
            if (text.length() > MAX_DOC_JSON_CHARS) {
                throw new BusinessException(400, "简历内容过长，请精简后再导出 PDF");
            }
            try {
                root = MAPPER.readTree(text);
            } catch (JsonProcessingException e) {
                throw new BusinessException(400, "简历数据格式有误，无法导出 PDF");
            }
        } else if (doc instanceof JsonNode node) {
            root = node;
        } else {
            root = MAPPER.valueToTree(doc);
        }
        if (root == null || !root.isObject()) {
            throw new BusinessException(400, "简历内容格式有误，无法导出 PDF");
        }
        if (root.toString().length() > MAX_DOC_JSON_CHARS) {
            throw new BusinessException(400, "简历内容过长，请精简后再导出 PDF");
        }
        PdfOptions options = PdfOptions.from(rawOptions);
        return render(parse(root), templateId, options);
    }

    /* ────────────────────────── 数据规范化（对齐前端 normalizeResumeDoc） ────────────────────────── */

    record Link(String label, String url) {}
    record Basics(String name, String title, String phone, String email, String location, List<Link> links) {}
    record Education(String school, String degree, String major, String start, String end,
                     String gpa, List<String> highlights) {}
    record Experience(String org, String role, String start, String end,
                      String location, List<String> bullets) {}
    record Project(String name, String role, String start, String end,
                   List<String> tech, List<String> bullets) {}
    record Skill(String category, List<String> items) {}
    record Extra(String title, String date, String desc) {}
    record ResumeData(Basics basics, String summary, List<Education> education, List<Experience> experience,
                      List<Project> projects, List<Skill> skills, List<Extra> extras) {}

    private static ResumeData parse(JsonNode root) {
        JsonNode basicsNode = root.path("basics");
        List<Link> links = new ArrayList<>();
        for (JsonNode n : objects(basicsNode.get("links"))) {
            String label = text(n, "label");
            String url = text(n, "url");
            if (!label.isBlank() || !url.isBlank()) {
                links.add(new Link(label, url));
            }
        }
        Basics basics = new Basics(
                text(basicsNode, "name"), text(basicsNode, "title"), text(basicsNode, "phone"),
                text(basicsNode, "email"), text(basicsNode, "location"), links);

        List<Education> education = new ArrayList<>();
        for (JsonNode n : objects(root.get("education"))) {
            education.add(new Education(
                    text(n, "school"), text(n, "degree"), text(n, "major"),
                    text(n, "start"), text(n, "end"), text(n, "gpa"), strArray(n.get("highlights"))));
        }
        List<Experience> experience = new ArrayList<>();
        for (JsonNode n : objects(root.get("experience"))) {
            experience.add(new Experience(
                    text(n, "org"), text(n, "role"), text(n, "start"), text(n, "end"),
                    text(n, "location"), strArray(n.get("bullets"))));
        }
        List<Project> projects = new ArrayList<>();
        for (JsonNode n : objects(root.get("projects"))) {
            projects.add(new Project(
                    text(n, "name"), text(n, "role"), text(n, "start"), text(n, "end"),
                    strArray(n.get("tech")), strArray(n.get("bullets"))));
        }
        List<Skill> skills = new ArrayList<>();
        for (JsonNode n : objects(root.get("skills"))) {
            String category = text(n, "category");
            List<String> items = strArray(n.get("items"));
            if (!category.isBlank() || !items.isEmpty()) {
                skills.add(new Skill(category, items));
            }
        }
        List<Extra> extras = new ArrayList<>();
        for (JsonNode n : objects(root.get("extras"))) {
            String title = text(n, "title");
            if (!title.isBlank()) {
                extras.add(new Extra(title, text(n, "date"), text(n, "desc")));
            }
        }
        return new ResumeData(basics, text(root, "summary"), education, experience, projects, skills, extras);
    }

    private static List<JsonNode> objects(JsonNode arr) {
        List<JsonNode> out = new ArrayList<>();
        if (arr == null || !arr.isArray()) {
            return out;
        }
        for (JsonNode n : arr) {
            if (n != null && n.isObject()) {
                out.add(n);
            }
        }
        return out;
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return "";
        }
        JsonNode v = node.get(field);
        if (v == null || v.isNull() || !v.isValueNode()) {
            return "";
        }
        return v.asText();
    }

    private static List<String> strArray(JsonNode arr) {
        List<String> out = new ArrayList<>();
        if (arr == null || !arr.isArray()) {
            return out;
        }
        for (JsonNode n : arr) {
            if (n == null || !n.isValueNode()) {
                continue;
            }
            String s = n.asText().trim();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    private static boolean hasSection(ResumeData d, String key) {
        return switch (key) {
            case "summary" -> !d.summary().isBlank();
            case "experience" -> d.experience().stream().anyMatch(e ->
                    !e.org().isBlank() || !e.role().isBlank() || !e.bullets().isEmpty());
            case "projects" -> d.projects().stream().anyMatch(p ->
                    !p.name().isBlank() || !p.bullets().isEmpty());
            case "education" -> d.education().stream().anyMatch(e ->
                    !e.school().isBlank() || !e.degree().isBlank() || !e.major().isBlank()
                            || !e.gpa().isBlank() || !e.highlights().isEmpty());
            case "skills" -> !d.skills().isEmpty();
            case "extras" -> !d.extras().isEmpty();
            default -> false;
        };
    }

    private static boolean isDocEmpty(ResumeData d) {
        Basics b = d.basics();
        return b.name().isBlank() && b.title().isBlank() && b.phone().isBlank() && b.email().isBlank()
                && b.location().isBlank() && b.links().isEmpty()
                && d.summary().isBlank()
                && d.education().isEmpty() && d.experience().isEmpty() && d.projects().isEmpty()
                && d.skills().isEmpty() && d.extras().isEmpty();
    }

    /* ────────────────────────── 字体加载 ────────────────────────── */

    private static byte[] fontBytes() {
        byte[] cached = FONT_BYTES;
        if (cached != null) {
            return cached;
        }
        synchronized (FONT_LOCK) {
            if (FONT_BYTES == null) {
                try (InputStream in = new ClassPathResource(FONT_RESOURCE).getInputStream()) {
                    FONT_BYTES = in.readAllBytes();
                } catch (IOException e) {
                    throw new IllegalStateException("PDF 字体资源缺失: " + FONT_RESOURCE, e);
                }
            }
            return FONT_BYTES;
        }
    }

    /* ────────────────────────── 渲染主流程 ────────────────────────── */

    private ExportResult render(ResumeData data, String templateId, PdfOptions options) {
        if (isDocEmpty(data)) {
            throw new BusinessException(400, "简历内容为空，请先填写内容后再导出 PDF");
        }
        ResumeTemplateCatalog.Template tpl = ResumeTemplateCatalog.find(templateId);
        if (tpl == null) {
            tpl = ResumeTemplateCatalog.find(ResumeTemplateCatalog.DEFAULT_TEMPLATE_ID);
        }
        boolean en = "intl-en".equals(tpl.id());
        try (PDDocument document = new PDDocument()) {
            PDType0Font font = PDType0Font.load(document, new ByteArrayInputStream(fontBytes()), true);
            Renderer r = new Renderer(document, font, options, en);
            r.newPage();
            r.renderHeader(data);
            for (String section : tpl.sections()) {
                if (hasSection(data, section)) {
                    r.renderSection(section, data);
                }
            }
            r.drawFooters();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return new ExportResult(out.toByteArray(), r.pages.size(), suggestedFilename(data, en));
        } catch (BusinessException e) {
            throw e;
        } catch (IOException e) {
            log.error("简历 PDF 渲染失败", e);
            throw new BusinessException(503, "PDF 生成失败，请稍后重试");
        }
    }

    private static String suggestedFilename(ResumeData data, boolean en) {
        String name = data.basics().name() == null ? "" : data.basics().name().trim();
        String safe = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "").trim();
        if (safe.length() > 40) {
            safe = safe.substring(0, 40);
        }
        if (safe.isEmpty()) {
            safe = en ? "resume" : "我的简历";
        }
        return safe + (en ? "-resume.pdf" : "-简历.pdf");
    }

    /* ────────────────────────── 排版渲染器 ────────────────────────── */

    private static final class Renderer {

        private final PDDocument doc;
        private final PDType0Font font;
        private final boolean en;
        private final float pageW;
        private final float pageH;
        private final float margin;
        private final float contentW;
        private final float scale;
        private final List<PDPage> pages = new ArrayList<>();
        private PDPageContentStream cs;
        private float y;

        Renderer(PDDocument doc, PDType0Font font, PdfOptions options, boolean en) {
            this.doc = doc;
            this.font = font;
            this.en = en;
            switch (options.pageSize()) {
                case "LETTER" -> {
                    this.pageW = 612f;
                    this.pageH = 792f;
                }
                default -> {
                    this.pageW = 595.28f;
                    this.pageH = 841.89f;
                }
            }
            this.margin = switch (options.margin()) {
                case "compact" -> 28.35f;
                case "wide" -> 56.7f;
                default -> 42.52f;
            };
            this.scale = switch (options.fontScale()) {
                case "small" -> 0.9f;
                case "large" -> 1.15f;
                default -> 1.0f;
            };
            this.contentW = pageW - margin * 2;
        }

        void newPage() throws IOException {
            if (cs != null) {
                cs.close();
            }
            if (pages.size() >= MAX_PAGES) {
                throw new BusinessException(400, "内容过长（超过 " + MAX_PAGES + " 页），请精简后再导出 PDF");
            }
            PDPage page = new PDPage(new PDRectangle(pageW, pageH));
            doc.addPage(page);
            pages.add(page);
            cs = new PDPageContentStream(doc, page);
            y = pageH - margin;
        }

        private void ensureSpace(float needed) throws IOException {
            if (y - needed < margin) {
                newPage();
            }
        }

        private float bodySize() {
            return 10.5f * scale;
        }

        private float smallSize() {
            return 9.5f * scale;
        }

        private float lineHeight(float fontSize) {
            return fontSize * 1.55f;
        }

        /** 缺失字形替换为 `?`，控制字符丢弃：避免 PDFBox 因无字形抛异常导致整份导出失败 */
        String sanitize(String s) {
            if (s == null || s.isEmpty()) {
                return "";
            }
            StringBuilder sb = new StringBuilder(s.length());
            for (int i = 0; i < s.length(); ) {
                int cp = s.codePointAt(i);
                i += Character.charCount(cp);
                if (cp == '\n' || cp == '\r') {
                    sb.append('\n');
                    continue;
                }
                if (cp == '\t' || cp == 0x00A0 || cp == 0x3000) {
                    sb.append(' ');
                    continue;
                }
                if (Character.isISOControl(cp) || cp == 0xFE0F || cp == 0x200D) {
                    continue;
                }
                // 注意：PDType0Font#hasGlyph(int) 接收的是 CID/字形编号，不是 Unicode 码点；
                // 判断字符是否可绘制必须走 cmap（Unicode → glyphId），否则中文会被误判为缺字
                boolean supported;
                try {
                    supported = font.getCmapLookup().getGlyphId(cp) > 0;
                } catch (RuntimeException e) {
                    supported = false;
                }
                if (supported) {
                    sb.appendCodePoint(cp);
                } else {
                    sb.append('?');
                }
            }
            return sb.toString();
        }

        float width(String rawText, float fontSize) throws IOException {
            String text = sanitize(rawText);
            if (text.isEmpty()) {
                return 0f;
            }
            return font.getStringWidth(text) / 1000f * fontSize;
        }

        private static boolean isBreakableChar(int cp) {
            return (cp >= 0x2E80 && cp <= 0x9FFF)
                    || (cp >= 0xF900 && cp <= 0xFAFF)
                    || (cp >= 0xFF00 && cp <= 0xFFEF);
        }

        private static List<String> tokenize(String line) {
            List<String> tokens = new ArrayList<>();
            StringBuilder word = new StringBuilder();
            for (int off = 0; off < line.length(); ) {
                int cp = line.codePointAt(off);
                off += Character.charCount(cp);
                if (Character.isWhitespace(cp)) {
                    if (word.length() > 0) {
                        tokens.add(word.toString());
                        word.setLength(0);
                    }
                    tokens.add(" ");
                } else if (isBreakableChar(cp)) {
                    if (word.length() > 0) {
                        tokens.add(word.toString());
                        word.setLength(0);
                    }
                    tokens.add(new String(Character.toChars(cp)));
                } else {
                    word.appendCodePoint(cp);
                }
            }
            if (word.length() > 0) {
                tokens.add(word.toString());
            }
            return tokens;
        }

        /** 按宽度折行：CJK 逐字可断、拉丁词整体折行、超长词按字符硬断 */
        List<String> wrap(String rawText, float fontSize, float maxWidth) throws IOException {
            String text = sanitize(rawText);
            if (text.isBlank()) {
                return List.of();
            }
            List<String> result = new ArrayList<>();
            for (String rawLine : text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)) {
                if (rawLine.isBlank()) {
                    continue;
                }
                StringBuilder line = new StringBuilder();
                float lineWidth = 0f;
                for (String token : tokenize(rawLine)) {
                    if (token.isBlank()) {
                        if (line.length() == 0) {
                            continue;
                        }
                        float sp = width(" ", fontSize);
                        if (lineWidth + sp > maxWidth) {
                            result.add(line.toString().stripTrailing());
                            line.setLength(0);
                            lineWidth = 0;
                        } else {
                            line.append(' ');
                            lineWidth += sp;
                        }
                        continue;
                    }
                    float w = width(token, fontSize);
                    if (lineWidth + w <= maxWidth) {
                        line.append(token);
                        lineWidth += w;
                        continue;
                    }
                    if (line.length() > 0) {
                        result.add(line.toString().stripTrailing());
                        line.setLength(0);
                        lineWidth = 0;
                    }
                    if (w <= maxWidth) {
                        line.append(token);
                        lineWidth = w;
                    } else {
                        for (int off = 0; off < token.length(); ) {
                            int cp = token.codePointAt(off);
                            off += Character.charCount(cp);
                            String ch = new String(Character.toChars(cp));
                            float cw = width(ch, fontSize);
                            if (lineWidth + cw > maxWidth && line.length() > 0) {
                                result.add(line.toString());
                                line.setLength(0);
                                lineWidth = 0;
                            }
                            line.append(ch);
                            lineWidth += cw;
                        }
                    }
                }
                if (line.length() > 0) {
                    result.add(line.toString().stripTrailing());
                }
            }
            return result;
        }

        private void drawText(String text, float x, float baseline, float fontSize, float[] color) throws IOException {
            String safe = sanitize(text);
            if (safe.isEmpty()) {
                return;
            }
            cs.beginText();
            cs.setFont(font, fontSize);
            cs.setNonStrokingColor(color[0], color[1], color[2]);
            cs.newLineAtOffset(x, baseline);
            cs.showText(safe);
            cs.endText();
        }

        private void drawRule() throws IOException {
            cs.setStrokingColor(RULE[0], RULE[1], RULE[2]);
            cs.setLineWidth(0.6f);
            cs.moveTo(margin, y);
            cs.lineTo(margin + contentW, y);
            cs.stroke();
        }

        /** 普通段落：按宽度折行、逐行推进 y */
        private void paragraph(String rawText, float x, float width, float fontSize, float[] color,
                               float lhFactor) throws IOException {
            List<String> lines = wrap(rawText, fontSize, width);
            for (String line : lines) {
                float lh = fontSize * lhFactor;
                ensureSpace(lh);
                drawText(line, x, y - fontSize * 0.86f, fontSize, color);
                y -= lh;
            }
        }

        void renderHeader(ResumeData d) throws IOException {
            Basics b = d.basics();
            String name = b.name().isBlank() ? (en ? "Your Name" : "你的姓名") : b.name();
            ensureSpace(22 * scale * 1.25f);
            paragraph(name, margin, contentW, 22 * scale, INK, 1.2f);
            if (!b.title().isBlank()) {
                paragraph(b.title(), margin, contentW, 11.5f * scale, ACCENT, 1.4f);
            }
            List<String> contact = new ArrayList<>();
            for (String s : List.of(b.phone(), b.email(), b.location())) {
                if (!s.isBlank()) {
                    contact.add(s);
                }
            }
            if (!contact.isEmpty()) {
                paragraph(String.join("  |  ", contact), margin, contentW, smallSize(), MUTED, 1.5f);
            }
            if (!b.links().isEmpty()) {
                List<String> labels = new ArrayList<>();
                for (Link l : b.links()) {
                    labels.add(l.label().isBlank() ? l.url() : l.label());
                }
                paragraph(String.join("  |  ", labels), margin, contentW, smallSize(), ACCENT, 1.5f);
            }
            y -= 4 * scale;
            ensureSpace(8 * scale);
            drawRule();
            y -= 12 * scale;
        }

        void renderSection(String key, ResumeData d) throws IOException {
            float secSize = 11f * scale;
            ensureSpace(secSize * 1.4f + 8 * scale + lineHeight(bodySize()) * 1.5f);
            String label = sectionLabel(key);
            if (en) {
                label = label.toUpperCase(Locale.ROOT);
            }
            drawText(label, margin, y - secSize * 0.86f, secSize, ACCENT);
            y -= secSize * 1.35f;
            drawRule();
            y -= 7 * scale;
            switch (key) {
                case "summary" -> paragraph(d.summary(), margin, contentW, bodySize(), INK, 1.55f);
                case "experience" -> renderExperience(d.experience());
                case "projects" -> renderProjects(d.projects());
                case "education" -> renderEducation(d.education());
                case "skills" -> renderSkills(d.skills());
                case "extras" -> renderExtras(d.extras());
                default -> { /* 未知章节忽略 */ }
            }
            y -= 10 * scale;
        }

        private String sectionLabel(String key) {
            if (en) {
                return switch (key) {
                    case "summary" -> "Summary";
                    case "experience" -> "Experience";
                    case "projects" -> "Projects";
                    case "education" -> "Education";
                    case "skills" -> "Skills";
                    case "extras" -> "Awards & Certifications";
                    default -> key;
                };
            }
            return switch (key) {
                case "summary" -> "个人简介";
                case "experience" -> "工作经历";
                case "projects" -> "项目经历";
                case "education" -> "教育背景";
                case "skills" -> "技能专长";
                case "extras" -> "证书与荣誉";
                default -> key;
            };
        }

        private void renderExperience(List<Experience> list) throws IOException {
            for (Experience e : list) {
                if (e.org().isBlank() && e.role().isBlank() && e.bullets().isEmpty()) {
                    continue;
                }
                String left = joinNonBlank(" · ", e.role(), e.org());
                drawEntryHead(left, formatPeriod(e.start(), e.end()));
                if (!e.location().isBlank()) {
                    paragraph(e.location(), margin, contentW, smallSize(), MUTED, 1.45f);
                }
                drawBullets(e.bullets());
                y -= 8 * scale;
            }
        }

        private void renderProjects(List<Project> list) throws IOException {
            for (Project p : list) {
                if (p.name().isBlank() && p.bullets().isEmpty()) {
                    continue;
                }
                String left = joinNonBlank(" · ", p.name(), p.role());
                drawEntryHead(left, formatPeriod(p.start(), p.end()));
                if (!p.tech().isEmpty()) {
                    paragraph((en ? "Tech: " : "技术栈：") + String.join(" / ", p.tech()),
                            margin, contentW, smallSize(), MUTED, 1.45f);
                }
                drawBullets(p.bullets());
                y -= 8 * scale;
            }
        }

        private void renderEducation(List<Education> list) throws IOException {
            for (Education e : list) {
                boolean visible = !e.school().isBlank() || !e.degree().isBlank() || !e.major().isBlank()
                        || !e.gpa().isBlank() || !e.highlights().isEmpty();
                if (!visible) {
                    continue;
                }
                drawEntryHead(e.school(), formatPeriod(e.start(), e.end()));
                List<String> sub = new ArrayList<>();
                String deg = joinNonBlank(" · ", e.degree(), e.major());
                if (!deg.isBlank()) {
                    sub.add(deg);
                }
                if (!e.gpa().isBlank()) {
                    sub.add("GPA " + e.gpa());
                }
                if (!sub.isEmpty()) {
                    paragraph(String.join("  |  ", sub), margin, contentW, smallSize(), MUTED, 1.45f);
                }
                drawBullets(e.highlights());
                y -= 8 * scale;
            }
        }

        private void renderSkills(List<Skill> list) throws IOException {
            for (Skill s : list) {
                String items = String.join(" / ", s.items());
                String line;
                if (s.category().isBlank()) {
                    line = items;
                } else if (items.isBlank()) {
                    line = s.category();
                } else {
                    line = s.category() + (en ? ": " : "：") + items;
                }
                if (line.isBlank()) {
                    continue;
                }
                paragraph(line, margin, contentW, bodySize(), INK, 1.5f);
                y -= 3 * scale;
            }
        }

        private void renderExtras(List<Extra> list) throws IOException {
            for (Extra x : list) {
                StringBuilder sb = new StringBuilder(x.title());
                if (!x.date().isBlank()) {
                    sb.append(en ? " (" + x.date() + ")" : "（" + x.date() + "）");
                }
                if (!x.desc().isBlank()) {
                    sb.append(en ? " — " : "：").append(x.desc());
                }
                drawBullets(List.of(sb.toString()));
            }
            y -= 4 * scale;
        }

        private void drawEntryHead(String left, String period) throws IOException {
            float fs = 10.8f * scale;
            float rfs = smallSize();
            ensureSpace(fs * 1.5f);
            float rightW = period.isBlank() ? 0f : width(period, rfs);
            boolean rightFits = rightW > 0f && rightW <= contentW * 0.55f;
            float reserved = rightFits ? rightW + 12f * scale : 0f;
            float avail = Math.max(60f, contentW - reserved);
            List<String> lines = left.isBlank() ? List.of() : wrap(left, fs, avail);
            float baseline = y - fs * 0.86f;
            if (!lines.isEmpty()) {
                drawText(lines.get(0), margin, baseline, fs, INK);
            }
            if (rightFits) {
                drawText(period, margin + contentW - rightW, baseline, rfs, MUTED);
            }
            y -= fs * 1.5f;
            for (int i = 1; i < lines.size(); i++) {
                ensureSpace(fs * 1.5f);
                drawText(lines.get(i), margin, y - fs * 0.86f, fs, INK);
                y -= fs * 1.5f;
            }
            if (rightW > 0f && !rightFits) {
                paragraph(period, margin, contentW, rfs, MUTED, 1.45f);
            }
        }

        private void drawBullets(List<String> bullets) throws IOException {
            float fs = bodySize();
            float lh = lineHeight(fs);
            float indent = 12f * scale;
            for (String raw : bullets) {
                if (raw == null || raw.isBlank()) {
                    continue;
                }
                List<String> lines = wrap(raw, fs, contentW - indent);
                if (lines.isEmpty()) {
                    continue;
                }
                ensureSpace(lh * Math.min(2, lines.size()));
                for (int i = 0; i < lines.size(); i++) {
                    if (i > 0) {
                        ensureSpace(lh);
                    }
                    float baseline = y - fs * 0.86f;
                    if (i == 0) {
                        drawText("•", margin + 1f, baseline, fs, ACCENT);
                    }
                    drawText(lines.get(i), margin + indent, baseline, fs, INK);
                    y -= lh;
                }
                y -= 2.5f * scale;
            }
        }

        void drawFooters() throws IOException {
            if (cs != null) {
                cs.close();
                cs = null;
            }
            int total = pages.size();
            if (total <= 1) {
                return;
            }
            float fs = 8f;
            for (int i = 0; i < total; i++) {
                String label = (i + 1) + " / " + total;
                float w = width(label, fs);
                try (PDPageContentStream footer = new PDPageContentStream(doc, pages.get(i),
                        PDPageContentStream.AppendMode.APPEND, true, true)) {
                    footer.beginText();
                    footer.setFont(font, fs);
                    footer.setNonStrokingColor(MUTED[0], MUTED[1], MUTED[2]);
                    footer.newLineAtOffset((pageW - w) / 2f, Math.max(12f, margin * 0.42f));
                    footer.showText(label);
                    footer.endText();
                }
            }
        }
    }

    private static String joinNonBlank(String sep, String... parts) {
        List<String> out = new ArrayList<>();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                out.add(p.trim());
            }
        }
        return String.join(sep, out);
    }

    private static String formatPeriod(String start, String end) {
        String s = start == null ? "" : start.trim();
        String e = end == null ? "" : end.trim();
        if (s.isEmpty() && e.isEmpty()) {
            return "";
        }
        if (s.isEmpty() || e.isEmpty()) {
            return s.isEmpty() ? e : s;
        }
        return s + " - " + e;
    }

    /** 供其它模块/测试查看支持的导出参数字典（与 {@link PdfOptions#from(Map)} 同源） */
    public static Map<String, List<String>> supportedOptions() {
        Map<String, List<String>> map = new LinkedHashMap<>();
        map.put("pageSize", List.of("A4", "LETTER"));
        map.put("margin", List.of("compact", "normal", "wide"));
        map.put("fontScale", List.of("small", "normal", "large"));
        return map;
    }
}
