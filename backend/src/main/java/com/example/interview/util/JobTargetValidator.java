package com.example.interview.util;

import java.util.Set;

/**
 * 模拟面试「目标岗位」有效性校验（v2.2.0，P3-13 / C-17；v2.3.0 补全占位词清单）。
 *
 * <p>此前只校验非空，导致「正常字符串」「asdf」等无意义文本直接入库并用于 AI 出题，
 * 污染历史列表与后续出题质量。v2.3.0（体验测试 Q05）：实测输入「测试」仍可发起出题，
 * 现与前端 utils/jobTitle.ts 保持同一份占位词口径（前端拦 + 服务端兜底）。
 *
 * <p>注意：「测试工程师」「测试开发工程师」是真实岗位，清单只做整串匹配，绝不做子串拦截。
 */
public final class JobTargetValidator {

    public static final int MIN_LEN = 2;
    public static final int MAX_LEN = 120;

    private static final Set<String> PLACEHOLDERS = Set.of(
            "测试", "测试岗位", "测试职位", "测试一下", "测试用", "测试账号", "测试数据", "测试标题", "测试名称",
            "正常字符串", "字符串", "测试字符串", "随机字符串", "测试文本", "占位", "占位符", "占位字符串",
            "示例", "示例岗位", "举例", "样例", "岗位", "职位", "工作", "岗位名称", "职位名称",
            "test", "testing", "asdf", "asd", "abcd", "abc", "aaa", "aaaa", "xxx", "xxxx",
            "qwe", "qwer", "qwerty", "123", "111", "1111", "demo", "sample", "example",
            "placeholder", "null", "undefined", "none", "na", "n/a", "tbd", "todo", "ok",
            "随便", "随便填", "随便写", "随便写写", "暂无", "无", "不知道", "没有", "未知", "不想填"
    );

    private JobTargetValidator() {}

    /** 占位/测试词归一化：去空白 + 小写，避免「占 位」「PlaceHolder」绕过 */
    private static String normalize(String s) {
        return s.trim().toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", "");
    }

    /**
     * 返回校验错误文案；合法时返回 null。
     */
    public static String validateError(String raw) {
        if (raw == null || raw.isBlank()) {
            return "目标岗位不能为空";
        }
        String s = raw.trim();
        if (s.length() < MIN_LEN) {
            return "目标岗位名称至少 " + MIN_LEN + " 个字（例如「Java 后端开发工程师」）";
        }
        if (s.length() > MAX_LEN) {
            return "目标岗位名称最长 " + MAX_LEN + " 个字，请填写岗位名称而非大段描述";
        }
        if (PLACEHOLDERS.contains(normalize(s))) {
            return "请填写真实的岗位名称（例如「Java 后端开发工程师」），不要填写占位或测试文字";
        }
        if (!s.matches(".*[\\u4e00-\\u9fa5A-Za-z].*")) {
            return "目标岗位需包含中英文岗位名称（例如「Java 后端开发工程师」），不能只有数字或符号";
        }
        // 单字符重复（aaa / 哈哈哈 / 点点点）——放在纯符号判定之后，保证「---」仍归为「只有数字或符号」
        if (s.matches("(?U)(.)\\1+")) {
            return "请填写真实的岗位名称（例如「Java 后端开发工程师」），不要填写占位或测试文字";
        }
        return null;
    }

    public static boolean isValid(String raw) {
        return validateError(raw) == null;
    }

    /**
     * 出题用的「岗位/岗位描述」校验：允许最长 2000 字的完整 JD，但仍拦截空值、占位字符串与纯符号。
     */
    public static String validateTopicError(String raw) {
        if (raw == null || raw.isBlank()) return "简历和岗位描述不能为空";
        String s = raw.trim();
        if (s.length() > 2000) return "岗位描述过长（最多 2000 字）";
        if (PLACEHOLDERS.contains(normalize(s))) {
            return "请填写真实的岗位名称（例如「Java 后端开发工程师」），不要填写占位或测试文字";
        }
        if (!s.matches(".*[\\u4e00-\\u9fa5A-Za-z].*")) {
            return "目标岗位需包含中英文岗位名称";
        }
        return null;
    }
}
