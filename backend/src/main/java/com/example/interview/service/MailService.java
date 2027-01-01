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
 * <h2>双渠道</h2>
 * <ol>
 *   <li><b>QQ 邮箱 SMTP</b>（首选）：{@code QQ_SMTP_AUTH_CODE}（16 位授权码）配置时启用，
 *       {@code smtp.qq.com:465 SSL}，发件人 {@code QQ_SMTP_USER}（默认 1181264839@qq.com），
 *       可发任意收件人，完全免费 —— 解决 Resend 免费档「未验证域名只发本人邮箱」的限制；</li>
 *   <li><b>Resend HTTP API</b>（兜底）：JDK HttpClient 直连 {@code POST /emails}，不引 SDK。
 *       免费档未验证自有域名时只允许发往注册账号本人的邮箱。</li>
 * </ol>
 *
 * <h2>降级</h2>
 * 两个渠道都未配置时 {@link #enabled()} 返回 false，调用方降级为既有
 * 「用户名+注册邮箱+新密码」三要素链路。
 *
 * <h2>边界</h2>
 * 发送失败抛 {@link MailSendException}；日志只记收件人掩码与上游原因摘要，
 * 授权码 / API Key 与验证码明文绝不落日志。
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
    /** true = SMTP 渠道（QQ 邮箱 / SendGrid 等通用 SMTP）；false = Resend 渠道 */
    private final boolean smtpChannel;
    private final org.springframework.mail.javamail.JavaMailSenderImpl smtpSender;

    public MailService(
            @Value("${app.mail.resend-api-key:${RESEND_API_KEY:}}") String apiKey,
            @Value("${app.mail.from:${APP_MAIL_FROM:onboarding@resend.dev}}") String from,
            @Value("${app.mail.from-name:${APP_MAIL_FROM_NAME:OfferGo}}") String fromName,
            @Value("${app.mail.qq-auth-code:${QQ_SMTP_AUTH_CODE:}}") String smtpAuthCode,
            @Value("${app.mail.qq-user:${QQ_SMTP_USER:1181264839@qq.com}}") String smtpUser,
            @Value("${app.mail.smtp-host:${QQ_SMTP_HOST:smtp.qq.com}}") String smtpHost,
            @Value("${app.mail.smtp-port:${QQ_SMTP_PORT:465}}") int smtpPort,
            @Value("${app.mail.smtp-from:${QQ_SMTP_FROM:}}") String smtpFrom) {
        this.httpClient = java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(10))
                .build();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.fromName = fromName;
        String trimmedCode = smtpAuthCode == null ? "" : smtpAuthCode.trim();
        if (!trimmedCode.isEmpty()) {
            this.smtpChannel = true;
            this.enabled = true;
            // 发件人与 SMTP 鉴权用户解耦：SendGrid 用户名固定 "apikey"，发件人是已验证的单一发件人
            this.from = (smtpFrom == null || smtpFrom.isBlank()) ? smtpUser : smtpFrom.trim();
            this.smtpSender = buildSmtpSender(smtpHost, smtpPort, smtpUser, trimmedCode);
            log.info("邮件渠道：SMTP（{}:{}，authUser={}，from={}）",
                    smtpHost, smtpPort, maskEmail(smtpUser), maskEmail(this.from));
        } else if (!this.apiKey.isEmpty()) {
            this.smtpChannel = false;
            this.enabled = true;
            this.from = from;
            this.smtpSender = null;
            log.info("邮件渠道：Resend（未配置 QQ_SMTP_AUTH_CODE，免费档只能发往注册账号本人邮箱）");
        } else {
            this.smtpChannel = false;
            this.enabled = false;
            this.from = from;
            this.smtpSender = null;
            log.info("RESEND_API_KEY / QQ_SMTP_AUTH_CODE 均未配置：邮件功能关闭，忘记密码降级为三要素核验链路");
        }
    }

    private static org.springframework.mail.javamail.JavaMailSenderImpl buildSmtpSender(
            String host, int port, String user, String authCode) {
        org.springframework.mail.javamail.JavaMailSenderImpl sender =
                new org.springframework.mail.javamail.JavaMailSenderImpl();
        sender.setHost(host);
        sender.setPort(port);
        sender.setUsername(user);
        sender.setPassword(authCode);
        sender.setDefaultEncoding("UTF-8");
        java.util.Properties props = sender.getJavaMailProperties();
        props.put("mail.transport.protocol", "smtp");
        props.put("mail.smtp.auth", "true");
        // 2026-12-13：Render（GCP 出口）实测连 smtp.qq.com:465 超时（MailConnectException），
        // 改为端口自适应：465 → 隐式 SSL；其他（587）→ STARTTLS
        if (port == 465) {
            props.put("mail.smtp.ssl.enable", "true");
        } else {
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.starttls.required", "true");
        }
        props.put("mail.smtp.connectiontimeout", "10000");
        props.put("mail.smtp.timeout", "15000");
        props.put("mail.smtp.writetimeout", "15000");
        return sender;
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
        sendMail(to, "OfferGo 密码重置验证码：" + code, htmlOf(code));
    }

    /**
     * 通用邮件发送（v2.2.5，缺失功能 #7：日程/截止提醒邮件通道）。
     *
     * <p>验证码与提醒邮件共用双渠道（QQ SMTP / Resend）；调用方自行保证
     * 频率克制（提醒类邮件已由站内通知的 refId 判重兜底，不会重复轰炸）。
     */
    public void sendMail(String to, String subject, String html) {
        if (!enabled) {
            throw new MailSendException("邮件服务未配置");
        }
        if (smtpChannel) {
            sendViaSmtp(to, subject, html);
        } else {
            sendViaResend(to, subject, html);
        }
    }

    /** QQ 邮箱 SMTP 渠道：MimeMessage + 内联样式 HTML */
    private void sendViaSmtp(String to, String subject, String html) {
        try {
            jakarta.mail.internet.MimeMessage message = smtpSender.createMimeMessage();
            org.springframework.mail.javamail.MimeMessageHelper helper =
                    new org.springframework.mail.javamail.MimeMessageHelper(message, false, "UTF-8");
            helper.setFrom(from);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(html, true);
            smtpSender.send(message);
            log.info("邮件已发送（QQ SMTP）：to={} subject={}", maskEmail(to), safeSubject(subject));
        } catch (jakarta.mail.MessagingException e) {
            log.warn("邮件发送失败（QQ SMTP 构建消息）：to={} cause={}", maskEmail(to), e.toString());
            throw new MailSendException("邮件构建失败：" + e.getMessage());
        } catch (org.springframework.mail.MailException e) {
            // 只记异常类型与消息摘要（可能含 host:port 与 SMTP 响应码），用户名/授权码绝不落日志
            log.warn("邮件发送失败（QQ SMTP）：to={} cause={}", maskEmail(to), e.toString());
            throw new MailSendException("SMTP 发送失败，请稍后重试");
        }
    }

    /** Resend HTTP API 渠道（兜底） */
    private void sendViaResend(String to, String subject, String html) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", fromName + " <" + from + ">");
        payload.put("to", List.of(to));
        payload.put("subject", subject);
        payload.put("html", html);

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
            log.info("邮件已发送（Resend）：to={} subject={}", maskEmail(to), safeSubject(subject));
        } catch (MailSendException e) {
            throw e;
        } catch (java.io.IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("邮件发送失败（网络层）：to={}", maskEmail(to));
            throw new MailSendException("网络异常，请稍后重试");
        }
    }

    /** 日志里的主题截断：只留前 40 字，避免长提醒文案刷日志 */
    private static String safeSubject(String subject) {
        if (subject == null) return "";
        return subject.length() <= 40 ? subject : subject.substring(0, 40) + "…";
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
