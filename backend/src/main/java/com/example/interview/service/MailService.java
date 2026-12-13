package com.example.interview.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 邮件发送服务（v1.104.0，缺失功能清单 #2：忘记密码邮箱验证链路）。
 *
 * <h2>实现</h2>
 * Resend HTTP API（{@code POST https://api.resend.com/emails}）+ JDK HttpClient，
 * 不引 SDK 依赖 —— 发信是低频旁路调用，一发一收足够。
 *
 * <h2>配置与降级</h2>
 * <ul>
 *   <li>{@code app.mail.resend-api-key}（环境变量 {@code RESEND_API_KEY}）未配置时
 *       {@link #enabled()} 返回 false，调用方降级为既有「用户名+注册邮箱+新密码」三要素链路；</li>
 *   <li>{@code app.mail.from} 默认 {@code onboarding@resend.dev} —— Resend 免费档
 *       **未验证自有域名时只允许发往注册账号本人的邮箱**，验证自有域名前，
 *       其他收件地址会被 API 拒绝（{@link MailSendException} 的 message 会带上游原因，
 *       调用方据此降级提示）。</li>
 * </ul>
 *
 * <h2>边界</h2>
 * 发送失败抛 {@link MailSendException}；日志只记收件人掩码与上游原因摘要，
 * API Key 与验证码明文绝不落日志。
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);

    /** 发送失败（网络/鉴权/收件地址被拒等），调用方据此降级 */
    public static class MailSendException extends RuntimeException {
        public MailSendException(String message) {
            super(message);
        }
    }

    private final java.net.http.HttpClient httpClient;
    private final String apiKey;
    private final String from;
    private final String fromName;
    private final boolean enabled;

    public MailService(
            @Value("${app.mail.resend-api-key:${RESEND_API_KEY:}}") String apiKey,
            @Value("${app.mail.from:${APP_MAIL_FROM:onboarding@resend.dev}}") String from,
            @Value("${app.mail.from-name:${APP_MAIL_FROM_NAME:OfferGo}}") String fromName) {
        this.enabled = apiKey != null && !apiKey.isBlank();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.from = from;
        this.fromName = fromName;
        this.httpClient = java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(10))
                .build();
        if (!enabled) {
            log.info("RESEND_API_KEY 未配置：邮件功能关闭，忘记密码降级为三要素核验链路");
        }
    }

    public boolean enabled() {
        return enabled;
    }

    public String fromAddress() {
        return from;
    }

    /**
     * 发送验证码邮件。
     *
     * @param to   收件人
     * @param code 6 位验证码（明文只在邮件中出现，不落日志）
     */
    public void sendVerificationCode(String to, String code) {
        if (!enabled) {
            throw new MailSendException("邮件服务未配置");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", fromName + " <" + from + ">");
        payload.put("to", List.of(to));
        payload.put("subject", "OfferGo 密码重置验证码：" + code);
        payload.put("html", htmlOf(code));

        String body;
        try {
            body = new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(payload);
        } catch (Exception e) {
            throw new MailSendException("邮件内容序列化失败");
        }

        try {
            java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create("https://api.resend.com/emails"))
                    .timeout(java.time.Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body))
                    .build();
            java.net.http.HttpResponse<String> resp =
                    httpClient.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new MailSendException("HTTP " + resp.statusCode() + "：" + briefBody(resp.body()));
            }
            log.info("验证码邮件已发送：to={}", maskEmail(to));
        } catch (MailSendException e) {
            throw e;
        } catch (java.io.IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("验证码邮件发送失败（网络层）：to={}", maskEmail(to));
            throw new MailSendException("网络异常，请稍后重试");
        }
    }

    /** 从 Resend 错误体中取 message 字段（避免整段 JSON 进日志/响应） */
    private static String briefBody(String body) {
        if (body == null) {
            return "未知错误";
        }
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("\"message\"\\s*:\\s*\"([^\"]{0,180})\"").matcher(body);
        return m.find() ? m.group(1) : body.substring(0, Math.min(180, body.length()));
    }

    private static String htmlOf(String code) {
        // 简单内联样式，不引外部资源（邮件客户端兼容）
        return "<div style=\"font-family:Arial,sans-serif;max-width:480px;margin:0 auto;padding:24px;\">"
                + "<h2 style=\"color:#1c1917;margin:0 0 8px;\">OfferGo 密码重置</h2>"
                + "<p style=\"color:#44403c;font-size:14px;line-height:1.6;\">你正在重置 OfferGo 账号密码。"
                + "验证码 <b>10 分钟内有效</b>，请勿透露给任何人：</p>"
                + "<p style=\"font-size:32px;font-weight:700;letter-spacing:8px;color:#1c1917;margin:16px 0;\">"
                + code + "</p>"
                + "<p style=\"color:#6e6863;font-size:12px;\">如果这不是你的操作，请忽略本邮件，你的账号安全不受影响。</p>"
                + "</div>";
    }

    /** 邮箱掩码（ab***@domain），供忘记密码响应回显 */
    public static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        String local = email.substring(0, at);
        String visible = local.length() <= 2 ? local.charAt(0) + "*" : local.substring(0, 2) + "***";
        return visible + email.substring(at);
    }
}
