package com.example.interview.util;

import java.util.List;
import java.util.Locale;

/**
 * 测试账号识别（P3-11 / M-09，v2.2.0）。
 *
 * <p>历次 QA/E2E 直接在生产注册的测试账号占据用户总数与 AI 用量排行，
 * 这里给出统一的命名前缀规则：后台默认在列表与用量统计中排除，管理员可勾选「包含测试账号」查看。
 */
public final class TestAccountMatcher {

    public static final List<String> PREFIXES = List.of(
            "uxaudit_", "qa_", "e2e_", "audit_", "testuser_", "diagtest",
            "ux_full_", "probe_", "test_", "qa_offergo_"
    );

    private TestAccountMatcher() {}

    public static boolean isTestUsername(String username) {
        if (username == null) return false;
        String u = username.trim().toLowerCase(Locale.ROOT);
        for (String p : PREFIXES) {
            if (u.startsWith(p)) return true;
        }
        return false;
    }
}
