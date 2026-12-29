package com.example.interview.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link JsonRepairUtil} 单元测试
 *
 * <p>覆盖 AI 返回非标准 JSON 的 8 类修复场景，与前端 jsonRepair.test.ts 对齐。
 * 不依赖 Spring 容器，纯逻辑测试，运行速度快。
 */
class JsonRepairUtilTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonNode parseStrict(String json) throws Exception {
        return MAPPER.readTree(json);
    }

    @Nested
    @DisplayName("基础修复")
    class BasicRepair {

        @Test
        @DisplayName("null / 空白输入原样返回")
        void nullAndBlank() {
            assertNull(JsonRepairUtil.repair(null));
            assertEquals("", JsonRepairUtil.repair(""));
            assertEquals("   ", JsonRepairUtil.repair("   "));
        }

        @Test
        @DisplayName("合法 JSON 原样通过（幂等）")
        void validJsonPassthrough() throws Exception {
            String json = "{\"name\":\"张三\",\"age\":25}";
            String repaired = JsonRepairUtil.repair(json);
            assertEquals(json, repaired);
            assertNotNull(parseStrict(repaired));
        }

        @Test
        @DisplayName("Markdown 代码块剥离（```json ... ```）")
        void stripMarkdownFence() throws Exception {
            String raw = "```json\n{\"k\":\"v\"}\n```";
            String repaired = JsonRepairUtil.repair(raw);
            assertEquals("{\"k\":\"v\"}", repaired);
            assertNotNull(parseStrict(repaired));
        }

        @Test
        @DisplayName("无语言标记的 Markdown 代码块剥离")
        void stripMarkdownFenceNoLang() throws Exception {
            String raw = "```\n{\"k\":1}\n```";
            String repaired = JsonRepairUtil.repair(raw);
            assertEquals("{\"k\":1}", repaired);
            assertNotNull(parseStrict(repaired));
        }
    }

    @Nested
    @DisplayName("引号修复")
    class QuoteRepair {

        @Test
        @DisplayName("中文双引号 \" \" 替换为 ASCII 双引号")
        void chineseDoubleQuotes() throws Exception {
            String raw = "{\"name\":\"张三\",\"city\":\"北京\"}";
            String repaired = JsonRepairUtil.repair(raw);
            assertNotNull(parseStrict(repaired));
            assertEquals("张三", parseStrict(repaired).get("name").asText());
        }

        @Test
        @DisplayName("中文角标引号 「 」 作为结构性引号时替换为 ASCII 双引号")
        void cornerQuotes() throws Exception {
            // 角标引号替代 JSON 结构性双引号（AI 偶尔返回的格式）
            String raw = "{「title」:「hello」}";
            String repaired = JsonRepairUtil.repair(raw);
            assertNotNull(parseStrict(repaired));
            assertEquals("hello", parseStrict(repaired).get("title").asText());
        }

        @Test
        @DisplayName("单引号字符串转双引号（key + value）")
        void singleQuoteStrings() throws Exception {
            String raw = "{'name':'李四','age':30}";
            String repaired = JsonRepairUtil.repair(raw);
            assertNotNull(parseStrict(repaired));
            assertEquals("李四", parseStrict(repaired).get("name").asText());
            assertEquals(30, parseStrict(repaired).get("age").asInt());
        }

        @Test
        @DisplayName("value 内嵌单引号正确处理")
        void nestedSingleQuote() throws Exception {
            String raw = "{'desc':'it's a test'}";
            String repaired = JsonRepairUtil.repair(raw);
            assertNotNull(parseStrict(repaired));
            assertEquals("it's a test", parseStrict(repaired).get("desc").asText());
        }
    }

    @Nested
    @DisplayName("结构与语法修复")
    class SyntaxRepair {

        @Test
        @DisplayName("尾随逗号清理")
        void trailingComma() throws Exception {
            String raw = "{\"a\":1,\"b\":2,}";
            String repaired = JsonRepairUtil.repair(raw);
            assertNotNull(parseStrict(repaired));
            assertEquals(1, parseStrict(repaired).get("a").asInt());
            assertEquals(2, parseStrict(repaired).get("b").asInt());
        }

        @Test
        @DisplayName("未加引号的 key 加双引号")
        void unquotedKey() throws Exception {
            String raw = "{name:\"王五\",age:40}";
            String repaired = JsonRepairUtil.repair(raw);
            assertNotNull(parseStrict(repaired));
            assertEquals("王五", parseStrict(repaired).get("name").asText());
            assertEquals(40, parseStrict(repaired).get("age").asInt());
        }

        @Test
        @DisplayName("字符串值内部的 ', 某某:' 文本不被误当 key（v1.31.4 B-12）")
        void stringValueLikeKeyNotCorrupted() throws Exception {
            // 合法 JSON：value 内含 ", 示例:" 字面，修复前会误注入引号破坏字符串
            String raw = "{\"advice\":\"请参考, 示例: x\",\"ok\":true}";
            String repaired = JsonRepairUtil.repair(raw);
            assertNotNull(parseStrict(repaired));
            assertEquals("请参考, 示例: x", parseStrict(repaired).get("advice").asText());
            assertTrue(parseStrict(repaired).get("ok").asBoolean());
        }

        @Test
        @DisplayName("中文冒号 ：转 ASCII 冒号 :")
        void chineseColon() throws Exception {
            String raw = "{\"name\"：\"赵六\"}";
            String repaired = JsonRepairUtil.repair(raw);
            assertNotNull(parseStrict(repaired));
            assertEquals("赵六", parseStrict(repaired).get("name").asText());
        }

        @Test
        @DisplayName("字符串内控制字符转义（裸换行）")
        void controlCharsInString() throws Exception {
            String raw = "{\"desc\":\"第一行\n第二行\"}";
            String repaired = JsonRepairUtil.repair(raw);
            assertNotNull(parseStrict(repaired));
            assertEquals("第一行\n第二行", parseStrict(repaired).get("desc").asText());
        }

        @Test
        @DisplayName("字符串内 Tab 转义")
        void tabInString() throws Exception {
            String raw = "{\"col\":\"a\tb\"}";
            String repaired = JsonRepairUtil.repair(raw);
            assertNotNull(parseStrict(repaired));
            assertEquals("a\tb", parseStrict(repaired).get("col").asText());
        }
    }

    @Nested
    @DisplayName("复合场景")
    class ComplexScenarios {

        @Test
        @DisplayName("前后多余文本剥离（提取 JSON 主体）")
        void extractJsonBody() throws Exception {
            String raw = "好的，这是结果：\n{\"q\":\"1+1\"}\n以上是回答。";
            String repaired = JsonRepairUtil.repair(raw);
            assertNotNull(parseStrict(repaired));
            assertEquals("1+1", parseStrict(repaired).get("q").asText());
        }

        @Test
        @DisplayName("数组类型 JSON 提取")
        void extractArray() throws Exception {
            String raw = "```json\n[{\"id\":1},{\"id\":2}]\n```";
            String repaired = JsonRepairUtil.repair(raw);
            assertNotNull(parseStrict(repaired));
            assertTrue(parseStrict(repaired).isArray());
            assertEquals(2, parseStrict(repaired).size());
        }

        @Test
        @DisplayName("多重问题混合修复")
        void mixedIssues() throws Exception {
            String raw = "```json\n{'name':'钱七','tags':['a','b',],'active':true}\n```";
            String repaired = JsonRepairUtil.repair(raw);
            assertNotNull(parseStrict(repaired));
            assertEquals("钱七", parseStrict(repaired).get("name").asText());
            assertTrue(parseStrict(repaired).get("active").asBoolean());
        }
    }

    @Nested
    @DisplayName("校验方法")
    class ValidationMethods {

        @Test
        @DisplayName("isValid：合法 JSON 返回 true")
        void isValidTrue() {
            assertTrue(JsonRepairUtil.isValid("{\"a\":1}"));
            assertTrue(JsonRepairUtil.isValid("[1,2,3]"));
        }

        @Test
        @DisplayName("isValid：非法 JSON 返回 false")
        void isValidFalse() {
            assertFalse(JsonRepairUtil.isValid("{'a':1}"));
            assertFalse(JsonRepairUtil.isValid(""));
            assertFalse(JsonRepairUtil.isValid(null));
            assertFalse(JsonRepairUtil.isValid("   "));
            assertFalse(JsonRepairUtil.isValid("{a:}"));
        }

        @Test
        @DisplayName("repairAndLog：合法 JSON 原样返回")
        void repairAndLogValid() {
            String json = "{\"a\":1}";
            assertEquals(json, JsonRepairUtil.repairAndLog(json, "test"));
        }

        @Test
        @DisplayName("repairAndLog：非法 JSON 修复后返回")
        void repairAndLogInvalid() throws Exception {
            String raw = "{'a':1}";
            String result = JsonRepairUtil.repairAndLog(raw, "test");
            assertNotNull(parseStrict(result));
            assertEquals(1, parseStrict(result).get("a").asInt());
        }

        @Test
        @DisplayName("repairAndLog：null/空白原样返回")
        void repairAndLogNull() {
            assertNull(JsonRepairUtil.repairAndLog(null, "test"));
            assertEquals("", JsonRepairUtil.repairAndLog("", "test"));
        }
    }

    @Nested
    @DisplayName("Python 字面量归一（v1.38.0）")
    class PythonLiterals {

        @Test
        @DisplayName("真实故障样本：模型输出的工具调用写成 Python 风格，可被修复")
        void pythonStyleActionPayload() throws Exception {
            // 该样本来自实测：智能体输出的动作 JSON 用了单引号 + Python 的 False，
            // 修复失败后被当成「最终回答」推给用户，页面上直接显示这坨原始 JSON
            String raw = "{'action': 'searchJobs', 'params': {'recruitType': 'SOCIAL社招', 'overseas': False}}";

            var node = parseStrict(JsonRepairUtil.repair(raw));

            assertNotNull(node);
            assertEquals("searchJobs", node.get("action").asText());
            assertEquals("SOCIAL社招", node.get("params").get("recruitType").asText());
            assertEquals(false, node.get("params").get("overseas").asBoolean());
        }

        @Test
        @DisplayName("None -> null；True/False -> true/false")
        void pythonNoneAndBooleans() throws Exception {
            var node = parseStrict(JsonRepairUtil.repair("{a: None, b: True, c: False}"));
            assertNotNull(node);
            assertEquals(true, node.get("a").isNull());
            assertEquals(true, node.get("b").asBoolean());
            assertEquals(false, node.get("c").asBoolean());
        }

        @Test
        @DisplayName("只改值位置：字符串文案里的 False 与标识符 FalsePositive 不受影响")
        void pythonLiteralsOnlyAtValuePosition() throws Exception {
            var node = parseStrict(JsonRepairUtil.repair(
                    "{\"note\":\"set overseas to False here\", \"name\":\"FalsePositiveDetector\", \"flag\": False}"));
            assertNotNull(node);
            assertEquals("set overseas to False here", node.get("note").asText());
            assertEquals("FalsePositiveDetector", node.get("name").asText());
            assertEquals(false, node.get("flag").asBoolean());
        }

        @Test
        @DisplayName("数组元素位置同样生效")
        void pythonLiteralsInArray() throws Exception {
            var node = parseStrict(JsonRepairUtil.repair("{flags: [True, False, None]}"));
            assertNotNull(node);
            assertEquals(true, node.get("flags").get(0).asBoolean());
            assertEquals(false, node.get("flags").get(1).asBoolean());
            assertEquals(true, node.get("flags").get(2).isNull());
        }
    }

    @Nested
    @DisplayName("兜底串语义中立（第六轮 P1-01）")
    class FallbackJsonContract {

        /**
         * 锁定 FALLBACK_JSON 的契约：用于「防写库失败」的兜底值必须**语义中立**，
         * 不得携带看起来像真实业务结果的数值。
         *
         * <p>缺陷形状：旧兜底串自带 {@code "overallScore":0}，被 ResumeService 当正常结果落库后，
         * 「AI 解析失败」与「真的考了 0 分」在数据库里完全无法区分，
         * 导致该用户 avgResumeScore 由 72.33 被拉低到 62.0、前端列表显示 0 分。
         */
        @Test
        @DisplayName("overallScore 必须为 null，并带 AI_PARSE_FAILED 标记")
        void fallbackJsonIsSemanticallyNeutral() throws Exception {
            JsonNode node = parseStrict(JsonRepairUtil.FALLBACK_JSON);
            assertTrue(node.get("overallScore") == null || node.get("overallScore").isNull(),
                    "兜底串的 overallScore 必须是 null，不能是 0（0 会被误认为真实分数）");
            assertEquals("AI_PARSE_FAILED", node.path("error").asText(),
                    "兜底串必须带 error 标记，供落库方识别并拒绝写入评分");
            assertTrue(node.get("dimensions").isArray() && node.get("dimensions").isEmpty());
        }
    }

    @org.junit.jupiter.api.Test
    void trailingBracketGarbage_isRejectedAndRepaired() {
        String dirty = "{\"overallScore\":75,\"dimensions\":[{\"name\":\"岗位匹配度\",\"score\":80}],\"improvements\":[\"x\"]}]}";
        // Jackson 默认忽略尾随数据；开启 FAIL_ON_TRAILING_TOKENS 后必须先修复切片
        org.junit.jupiter.api.Assertions.assertFalse(JsonRepairUtil.isValid(dirty));
        String fixed = JsonRepairUtil.repairAndLog(dirty, "test-trailing");
        org.junit.jupiter.api.Assertions.assertTrue(JsonRepairUtil.isValid(fixed), fixed);
        try {
            var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(fixed);
            org.junit.jupiter.api.Assertions.assertEquals(75, node.get("overallScore").asInt());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @org.junit.jupiter.api.Test
    void unclosedArrayTailBracket_isClosedSafely() throws Exception {
        // 模拟 Cloudflare GLM 实测输出：[{...}] 丢了最后一个 ]
        String broken = "[{\"index\":1,\"industry\":\"互联网\",\"tags\":[\"Java\"]}";
        String fixed = JsonRepairUtil.repair(broken);
        org.junit.jupiter.api.Assertions.assertTrue(JsonRepairUtil.isValid(fixed), fixed);
        var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(fixed);
        org.junit.jupiter.api.Assertions.assertTrue(node.isArray());
        org.junit.jupiter.api.Assertions.assertEquals(1, node.get(0).get("index").asInt());

        // 字符串里含括号不应触发补齐
        String withBrackets = "{\"text\":\"a [ {\"}\"}";
        var node2 = new com.fasterxml.jackson.databind.ObjectMapper().readTree(JsonRepairUtil.repair(withBrackets));
        org.junit.jupiter.api.Assertions.assertEquals("a [ {", node2.get("text").asText());
    }
}
