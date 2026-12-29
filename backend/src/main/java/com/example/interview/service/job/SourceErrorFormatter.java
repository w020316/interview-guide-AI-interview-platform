package com.example.interview.service.job;

import java.util.Locale;

/**
 * 数据源异常对外可读文案转换（P3-10 / C-15，v2.2.0）。
 *
 * <p>原始 RestClient 异常（如 {@code I/O error on GET request for "https://svc.eleduck.com/..." Connection refused}）
 * 只保留在服务端日志与内存原始记录中；下发给管理后台界面时统一映射为分级运营文案，
 * 不再暴露内部域名、Java 异常类名或配置键。
 */
public final class SourceErrorFormatter {

    private SourceErrorFormatter() {}

    public static String toReadable(String rawError) {
        if (rawError == null || rawError.isBlank()) {
            return "上游拉取异常，已跳过本次拉取并在后续轮次自动重试";
        }
        String s = rawError.toLowerCase(Locale.ROOT);
        if (s.contains("入库失败") || s.contains("database") || s.contains("jdbc")) {
            return "岗位数据入库异常，本次拉取未写入；已在服务端记录详细原因，请查看日志排查";
        }
        if (s.contains("429") || s.contains("rate limit") || s.contains("too many requests")) {
            return "上游接口触发限流（HTTP 429），已自动退避，稍后轮次重试";
        }
        if (s.contains("401") || s.contains("403") || s.contains("unauthorized") || s.contains("forbidden")) {
            return "上游接口拒绝访问（HTTP 401/403，鉴权或反爬限制），已跳过本次拉取";
        }
        if (s.contains("404") || s.contains("not found") && !s.contains("host")) {
            return "上游接口地址不存在或已调整（HTTP 404），已跳过本次拉取";
        }
        if (s.contains("timed out") || s.contains("timeout") || s.contains("超时")) {
            return "上游接口响应超时，已跳过本次拉取；系统将在下一轮自动重试";
        }
        if (s.contains("connection refused") || s.contains("connect failed") || s.contains("i/o error")
                || s.contains("unknownhost") || s.contains("unreachable") || s.contains("reset")) {
            return "上游服务暂时连接失败，已跳过本次拉取；可在「数据源」页稍后点「立即重试」";
        }
        return "上游拉取异常，已跳过本次拉取并在后续轮次自动重试（详细原因已记入服务端日志）";
    }
}
