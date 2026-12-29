package com.example.interview.util;

import java.util.Set;

/**
 * 模拟面试「目标岗位」有效性校验（v2.2.0，P3-13 / C-17）。
 *
 * <p>此前只校验非空，导致「正常字符串」「asdf」等无意义文本直接入库并用于 AI 出题，
 * 污染历史列表与后续出题质量。
 */
public final class JobTargetValidator {

    public static final int MIN_LEN = 2;
    public static final int MAX_LEN = 120;

    private static final Set<String> PLACEHOLDERS = Set.of(
            "正常字符串", "字符串", "测试字符串", "测试文本", "测试数据",
            "test", "testing", "asdf", "abcd", "abc", "aaaa", "qwerty",
            "随便", "随便写写", "暂无", "无", "不知道", "占位", "placeholder"
    );

    private JobTargetValidator() {}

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
        if (PLACEHOLDERS.contains(s.toLowerCase(java.util.Locale.ROOT))) {
            return "请填写真实的岗位名称（例如「Java 后端开发工程师」），不要填写占位或测试文字";
        }
        if (!s.matches(".*[\\u4e00-\\u9fa5A-Za-z].*")) {
            return "目标岗位需包含中英文岗位名称（例如「Java 后端开发工程师」），不能只有数字或符号";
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
        if (PLACEHOLDERS.contains(s.toLowerCase(java.util.Locale.ROOT))) {
            return "请填写真实的岗位名称（例如「Java 后端开发工程师」），不要填写占位或测试文字";
        }
        if (!s.matches(".*[\\u4e00-\\u9fa5A-Za-z].*")) {
            return "目标岗位需包含中英文岗位名称";
        }
        return null;
    }
}
