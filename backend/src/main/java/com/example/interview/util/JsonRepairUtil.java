package com.example.interview.util;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JSON 修复工具
 * 解决 AI 模型返回非标准 JSON 的问题：
 * 1. 单引号字符串 -> 双引号字符串
 * 2. 中文引号 ' ' " " -> 标准双引号
 * 3. 尾随逗号清理
 * 4. 未加引号的 key
 * 5. 控制字符清理
 * 6. Markdown 代码块剥离
 *
 * 这是前端报错 "Unexpected token '''" 的根因修复。
 */
public final class JsonRepairUtil {

    private static final Logger log = LoggerFactory.getLogger(JsonRepairUtil.class);
    /**
     * 开启 FAIL_ON_TRAILING_TOKENS（v1.113.6）：Jackson 默认 readTree 会忽略根对象后的残尾
     * （如 {"overallScore":75,...}]}），把「带残尾的非法串」误判为合法而原样透传给前端 JSON.parse，
     * 导致前端解析失败或绕过 extractJsonBody 切片修复。开启后由修复流程精确截取平衡括号主体。
     */
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /**
     * 兜底 JSON：AI 返回无法解析时使用，保证前端不报错、JSONB 字段写入不失败。
     * 各 Service / ResumeService 共享同一字面量，避免多处复制导致不一致。
     *
     * <p><b>为什么 overallScore 必须是 null 而不是 0（v1.47.0，第六轮 P1-01）</b>：
     * 兜底串此前自带 {@code "overallScore":0}，而 {@code ResumeService.saveResume()} 会把
     * 兜底串当正常结果落库，并从它解析出 0 写进数字列。于是「AI 解析失败」与「真的考了 0 分」
     * 在数据库里**完全无法区分**，错误一路传播到聚合指标（该用户 avgResumeScore 由 72.33 被
     * 拉低到 62.0）与用户界面（列表显示 0 分、详情因 {@code v-if=0} 整块不渲染）。
     * 实测原始输出结构性损坏率 ≈46%，这不是罕见边界。
     *
     * <p>原则：<b>用于「防写库失败」的兜底值必须语义中立</b>，不得携带看起来像真实业务结果的数值。
     * 现改为 {@code null} 并显式带 {@code "error":"AI_PARSE_FAILED"} 标记，供落库方识别并拒绝写入评分。
     */
    public static final String FALLBACK_JSON =
            "{\"overallScore\":null,\"dimensions\":[],\"strengths\":[],\"improvements\":[],\"error\":\"AI_PARSE_FAILED\"}";

    /** 中文左单引号 ’  右单引号 ’ */
    private static final Pattern CN_SINGLE_QUOTE = Pattern.compile("[\u2018\u2019]");
    /** 中文左双引号 “  右双引号 ” */
    private static final Pattern CN_DOUBLE_QUOTE = Pattern.compile("[\u201C\u201D]");
    /** 中文左单角标 「 右单角标 」 */
    private static final Pattern CN_CORNER_QUOTE = Pattern.compile("[\u300C\u300D\u300E\u300F]");

    /** 匹配单引号字符串：'...' （非贪婪，支持转义） */
    private static final Pattern SINGLE_QUOTE_STRING = Pattern.compile(
            "'((?:\\\\.|[^'\\\\])*)'"
    );

    /** 匹配未加引号的 JSON key：{ key: ... } 或 , key: ... */
    private static final Pattern UNQUOTED_KEY = Pattern.compile(
            "([{,])\\s*([A-Za-z_\\u4e00-\\u9fa5][A-Za-z0-9_\\u4e00-\\u9fa5\\-]*)\\s*:"
    );

    /** 尾随逗号：}, ] 之前的逗号 */
    private static final Pattern TRAILING_COMMA = Pattern.compile(",\\s*([}\\]])");

    /**
     * Python 字面量：True / False / None（v1.38.0）。
     *
     * <p>只匹配**值位置**（前面是 {@code [ { , :} 之一、后面紧跟 {@code , } ]}），
     * 这样既能命中 {@code 'overseas': False}，又不会误伤字符串文案里的
     * {@code "set overseas to False here"} 或标识符 {@code FalsePositiveDetector}。
     */
    private static final Pattern PY_LITERAL = Pattern.compile(
            "([\\[{,:]\\s*)(True|False|None)(?=\\s*[,\\}\\]])");

    private JsonRepairUtil() {}

    /**
     * 修复 AI 返回的 JSON 字符串
     * @param raw AI 原始返回
     * @return 可被标准 JSON.parse 解析的字符串
     */
    public static String repair(String raw) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }

        String s = raw;

        // 1. 剥离 Markdown 代码块 ```json ... ``` 或 ``` ... ```
        s = stripMarkdownFence(s);

        // 2. 提取首个 JSON 对象/数组（去除前后多余文本）
        s = extractJsonBody(s);

        // 3. 中文引号统一替换为 ASCII 双引号
        s = CN_DOUBLE_QUOTE.matcher(s).replaceAll("\"");
        s = CN_CORNER_QUOTE.matcher(s).replaceAll("\"");

        // 4. 中文单引号先转 ASCII 单引号，再走单引号字符串处理
        s = CN_SINGLE_QUOTE.matcher(s).replaceAll("'");

        // 4.5 中文冒号 ：(U+FF1A) -> ASCII 冒号 :
        s = s.replace("\uFF1A", ":");

        // 5. 单引号字符串 -> 双引号字符串
        s = convertSingleQuotedStrings(s);

        // 6. 未加引号的 key -> 加双引号（仅在字符串字面量外进行，避免误伤字符串值内部的 ", 某某:" 文本）
        s = quoteUnquotedKeys(s);

        // 7. 尾随逗号清理
        s = TRAILING_COMMA.matcher(s).replaceAll("$1");

        // 7.5 Python 字面量归一（v1.38.0）
        // 模型偶尔按 Python 习惯输出 False / True / None，标准 JSON 解析器会直接拒绝。
        // 后果不只是「解析失败」——在智能体链路里，这段非法的动作 JSON 会被当作**最终回答**
        // 推给用户，实测用户看到的就是 {'action': 'searchJobs', 'params': {...'overseas': False}}。
        // 注意用 Function 重载而非 replaceAll("$1...")：group(1) 原样保留分隔符与空白
        s = PY_LITERAL.matcher(s).replaceAll(match -> match.group(1) + switch (match.group(2)) {
            case "True" -> "true";
            case "False" -> "false";
            default -> "null";
        });

        // 8. 字符串字面量内部的控制字符转义
        // JSON 规范要求：字符串内的 \n \r \t 等控制字符必须转义为 \n \r \t
        // AI 经常在 suggestion 字段里直接返回裸换行符，导致 "Bad control character in string literal"
        s = escapeControlCharsInStrings(s);

        // 9. 补齐末尾未闭合的 ] / }（v1.113.9）：Cloudflare 托管 GLM 实测偶发 finish_reason=stop
        //    但数组丢了最后一个 ']'；只按栈追加闭合符、绝不删除已有字符，已平衡文本完全不变。
        s = closeUnbalancedBrackets(s);

        return s;
    }

    /** 跳过字符串字面量后按栈补齐未闭合的 { [，已平衡的输入原样返回。 */
    private static String closeUnbalancedBrackets(String s) {
        if (s == null || s.isEmpty()) return s;
        java.util.ArrayDeque<Character> stack = new java.util.ArrayDeque<>();
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                if (escaped) { escaped = false; continue; }
                if (c == '\\') { escaped = true; continue; }
                if (c == '"') { inString = false; }
                continue;
            }
            if (c == '"') { inString = true; continue; }
            if (c == '{') stack.push('}');
            else if (c == '[') stack.push(']');
            else if ((c == '}' || c == ']') && !stack.isEmpty()) {
                char top = stack.peek();
                if (top == c) stack.pop();
            }
        }
        if (stack.isEmpty()) return s;
        StringBuilder sb = new StringBuilder(s);
        while (!stack.isEmpty()) sb.append(stack.pop());
        return sb.toString();
    }

    /**
     * 状态机遍历 JSON，仅在字符串字面量内部将控制字符转义
     * - 字符串外（结构字符、空白）：保留原样（JSON 缩进格式化的 \n 不动）
     * - 字符串内：\n -> \\n, \r -> \\r, \t -> \\t, 其他控制字符删除
     *
     * 关键：正确识别字符串边界（跳过 \" 转义）
     */
    private static String escapeControlCharsInStrings(String s) {
        if (s == null || s.isEmpty()) return s;
        StringBuilder out = new StringBuilder(s.length() + 16);
        boolean inString = false;
        boolean escaped = false; // 前一个字符是否为反斜杠
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!inString) {
                out.append(c);
                if (c == '"') {
                    inString = true;
                    escaped = false;
                }
                continue;
            }
            // 在字符串内部
            if (escaped) {
                // 前一个字符是 \，当前字符是转义序列的一部分，原样输出
                out.append(c);
                escaped = false;
                continue;
            }
            if (c == '\\') {
                out.append(c);
                escaped = true;
                continue;
            }
            if (c == '"') {
                // 字符串结束（非转义的 "）
                out.append(c);
                inString = false;
                continue;
            }
            // 处理控制字符
            if (c == '\n') {
                out.append("\\n");
            } else if (c == '\r') {
                out.append("\\r");
            } else if (c == '\t') {
                out.append("\\t");
            } else if (c == '\b') {
                out.append("\\b");
            } else if (c == '\f') {
                out.append("\\f");
            } else if (c < 0x20) {
                // 其他控制字符（0x00-0x1F）删除
                // 已被上面覆盖的除外
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * 仅在字符串字面量外补齐未加引号的 JSON key（v1.31.4 B-12）
     *
     * <p>原 {@code UNQUOTED_KEY.matcher(s).replaceAll(...)} 会命中的字符串值内部的
     * {@code ", 某某:"} 文本，误注入引号破坏合法字符串。此处先用等长空格遮蔽双引号字符串内部，
     * 使正则只在字符串外的结构位置命中 key；再按遮蔽坐标把正则改写结果映射回原文（坐标一致，长度不变）。
     */
    private static String quoteUnquotedKeys(String s) {
        if (s == null || s.isEmpty()) return s;
        String masked = maskDoubleQuotedStrings(s);
        Matcher m = UNQUOTED_KEY.matcher(masked);
        if (!m.find()) {
            return s; // 无未加引号 key，按原样返回，避免不必要的重建
        }
        StringBuilder out = new StringBuilder(s.length() + 16);
        int last = 0;
        // Matcher 基于 masked（与原文同长度、坐标一致）；group1/group2 在字符串外，masked==原文
        do {
            out.append(s, last, m.start());
            out.append(m.group(1)).append('"').append(m.group(2)).append('"').append(':');
            last = m.end();
        } while (m.find());
        out.append(s, last, s.length());
        return out.toString();
    }

    /** 把双引号字符串内部字符遮蔽为等长空格，仅保留引号本身，用于隔离字符串字面量 */
    private static String maskDoubleQuotedStrings(String s) {
        StringBuilder out = new StringBuilder(s.length());
        boolean inString = false;
        boolean escaped = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!inString) {
                out.append(c);
                if (c == '"') {
                    inString = true;
                    escaped = false;
                }
                continue;
            }
            if (escaped) {
                out.append(' ');
                escaped = false;
                continue;
            }
            if (c == '\\') {
                out.append(' ');
                escaped = true;
                continue;
            }
            if (c == '"') {
                out.append('"');
                inString = false;
                continue;
            }
            out.append(' ');
        }
        return out.toString();
    }

    /** 修复并校验：修复后尝试解析，成功返回 true */
    public static boolean isValid(String raw) {
        if (raw == null || raw.isBlank()) return false;
        try {
            MAPPER.readTree(raw);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 修复并尝试解析，返回是否成功（用于日志记录）
     */
    public static String repairAndLog(String raw, String context) {
        if (raw == null || raw.isBlank()) return raw;

        // 先试原值能否解析
        try {
            MAPPER.readTree(raw);
            return raw; // 已是合法 JSON，无需修复
        } catch (Exception ignored) {
            // 继续走修复流程
        }

        String repaired = repair(raw);
        try {
            MAPPER.readTree(repaired);
            if (context != null) {
                log.debug("JSON 修复成功 context={}", context);
            }
            return repaired;
        } catch (Exception e) {
            log.warn("JSON 修复后仍无法解析 context={} err={} raw(前200)={}",
                    context, e.getMessage(),
                    raw.length() > 200 ? raw.substring(0, 200) + "..." : raw);
            return repaired; // 返回修复后的，至少比原值好
        }
    }

    /**
     * 修复并兜底：修复后仍非法则返回 fallback（通常是 {@link #FALLBACK_JSON}）。
     * 统一各 Service 中重复的 "repairAndLog + isValid + 兜底替换" 三段式调用。
     *
     * @param raw      AI 原始返回
     * @param context  日志上下文标签
     * @param fallback 修复失败时使用的兜底 JSON
     * @return 合法 JSON 或 fallback
     */
    public static String repairOrFallback(String raw, String context, String fallback) {
        String repaired = repairAndLog(raw, context);
        if (isValid(repaired)) {
            return repaired;
        }
        log.warn("AI 返回修复后仍非法，使用兜底 JSON。context={} raw(前200)={}",
                context,
                raw != null && raw.length() > 200 ? raw.substring(0, 200) + "..." : raw);
        return fallback;
    }

    /** 剥离 ```json ... ``` 或 ``` ... ``` 代码块 */
    public static String stripMarkdownFence(String s) {
        String trimmed = s.trim();
        if (trimmed.startsWith("```")) {
            // 去掉首行 ```json 或 ```
            int firstNewline = trimmed.indexOf('\n');
            String body;
            if (firstNewline > 0) {
                body = trimmed.substring(firstNewline + 1);
            } else {
                // ``` 后无换行，直接跳过 ``` 前缀
                body = trimmed.substring(3);
            }
            // 去掉末尾 ```（仅在 lastFence > 0 时剥离，避免误删整个内容）
            int lastFence = body.lastIndexOf("```");
            if (lastFence > 0) {
                body = body.substring(0, lastFence);
            }
            return body.trim();
        }
        return trimmed;
    }

    /**
     * 从可能包含前后多余文本的字符串中提取 JSON 主体
     * 使用括号配对算法（计数器），避免误判前缀文本中的 {
     * 注意：此时字符串可能仍含中文引号/单引号，需要正确识别字符串边界
     * 简化处理：识别 "..." 字符串和 '...' 字符串，跳过其内部的括号
     */
    private static String extractJsonBody(String s) {
        int start = -1;
        char startChar = 0;
        char endChar = 0;

        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '{' || c == '[') {
                start = i;
                startChar = c;
                endChar = (c == '{') ? '}' : ']';
                break;
            }
        }
        if (start < 0) return s;

        // 括号配对：从 start 开始计数，遇到字符串跳过
        int depth = 0;
        boolean inString = false;
        boolean inSingleString = false;
        boolean escaped = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (inString) {
                if (escaped) {
                    escaped = false;
                    continue;
                }
                if (c == '\\') {
                    escaped = true;
                    continue;
                }
                if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (inSingleString) {
                if (c == '\'') {
                    inSingleString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
                continue;
            }
            if (c == '\'') {
                inSingleString = true;
                continue;
            }
            if (c == startChar) {
                depth++;
            } else if (c == endChar) {
                depth--;
                if (depth == 0) {
                    return s.substring(start, i + 1);
                }
            }
        }
        // 配对失败，返回原字符串
        return s;
    }

    /**
     * 将单引号字符串转换为双引号字符串
     * 正确处理字符串内嵌套单引号的情况：
     * '项目 '教材ING'' -> "项目 '教材ING'"
     *
     * 分两阶段处理：
     * 1. 先处理 key 单引号：'key': -> "key":（非贪婪，到第一个 ':')
     * 2. 再处理 value 单引号：: 'value' -> : "value"（贪婪到最后一个 ',}])
     */
    private static String convertSingleQuotedStrings(String s) {
        // 阶段 1：处理 key 单引号字符串（'xxx': -> "xxx":）
        // 非贪婪匹配，key 不会包含单引号或冒号
        Pattern keyPattern = Pattern.compile("'([^']*?)'(?=\\s*:)");
        s = keyPattern.matcher(s).replaceAll(mr -> {
            String content = mr.group(1).replace("\"", "\\\"");
            return "\"" + content + "\"";
        });

        // 阶段 2：处理 value 单引号字符串
        // value 可能内嵌单引号，结束符是最后一个 ' 后紧跟 , } ]
        // 使用状态机逐个处理
        StringBuilder result = new StringBuilder(s.length() + 16);
        int i = 0;
        int len = s.length();
        while (i < len) {
            char c = s.charAt(i);
            if (c == '\'') {
                int end = findValueEnd(s, i + 1);
                if (end > i) {
                    String content = s.substring(i + 1, end);
                    content = content.replace("\\'", "'");
                    content = content.replace("\"", "\\\"");
                    result.append('"').append(content).append('"');
                    i = end + 1;
                    continue;
                }
            }
            result.append(c);
            i++;
        }
        return result.toString();
    }

    /**
     * 查找 value 单引号字符串的结束位置
     * 扫描到字符串末尾或下一个结构字符，取最后一个合法的闭单引号
     */
    private static int findValueEnd(String s, int start) {
        int len = s.length();
        int lastValidEnd = -1;
        for (int i = start; i < len; i++) {
            char c = s.charAt(i);
            if (c == '\'') {
                int j = i + 1;
                while (j < len && Character.isWhitespace(s.charAt(j))) j++;
                if (j >= len) {
                    lastValidEnd = i;
                    break; // 字符串末尾，结束扫描
                }
                char next = s.charAt(j);
                if (next == ',' || next == '}' || next == ']') {
                    lastValidEnd = i;
                    break; // value 结束符，取第一个匹配的结束位置
                    // 注意：这里用 break 而非继续，避免跨字段贪婪匹配
                    // 内嵌单引号如 '教材ING' 后面跟的是 ' 而非结构字符，不会误判
                }
            }
        }
        return lastValidEnd;
    }
}
