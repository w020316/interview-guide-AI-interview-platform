package com.example.interview.service;

import com.example.interview.entity.InterviewEventEntity;
import com.example.interview.entity.NotificationEntity;
import com.example.interview.repository.InterviewEventRepository;
import com.example.interview.repository.NotificationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 站内通知服务（v1.103.0，缺失功能清单 #5：消息通知中心）。
 *
 * <h2>触发源</h2>
 * <ol>
 *   <li><b>投递状态变更</b>：{@link JobApplicationService} 推进状态时调用 {@link #notify}
 *       生成回执（type=APPLICATION_STATUS，无去重锚点）；</li>
 *   <li><b>面试日程临近</b>：每日 09:05 扫描未来 48 小时内的 UPCOMING 日程，
 *       以 {@code refId=event-{id}} 判重——同一场面试只提醒一次，无论扫描多少天。</li>
 * </ol>
 *
 * <h2>边界</h2>
 * 通知保留 90 天，每日清理；通知失败（如触发点异常）不阻断主流程——notify 内部吞异常。
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    /** 日程提醒窗口（小时）：提前 48 小时提醒 */
    static final int REMINDER_WINDOW_HOURS = 48;
    /** 通知保留天数 */
    static final int RETENTION_DAYS = 90;

    @Autowired
    private NotificationRepository repository;

    @Autowired
    private InterviewEventRepository eventRepository;

    @Autowired
    private com.example.interview.repository.JobFavoriteRepository favoriteRepository;

    @Autowired
    private NotificationPreferenceService preferenceService;

    /** 邮件通道（可选注入）：未配置邮件（QQ SMTP/Resend 均缺省）时为 null，邮件扇出静默跳过 */
    @Autowired(required = false)
    private MailService mailService;

    @Autowired(required = false)
    private com.example.interview.repository.UserRepository userRepository;

    private static final java.time.ZoneId REMINDER_ZONE = java.time.ZoneId.of("Asia/Shanghai");

    /**
     * 写入一条通知。任何异常只留日志——通知是增强能力，不能让投递/日程主链路因它失败。
     *
     * @return true=实际写入；false=被偏好/免打扰拦截或写入异常
     */
    public boolean notify(String userId, String type, String title, String body, String refId, String link) {
        try {
            var pref = prefs(userId);
            if (!Boolean.TRUE.equals(pref.getInAppEnabled())
                    || (preferenceService != null && preferenceService.inQuietHours(
                            pref, LocalDateTime.now(REMINDER_ZONE).getHour()))) {
                return false;
            }
            if (NotificationEntity.TYPE_EVENT_REMINDER.equals(type) && !Boolean.TRUE.equals(pref.getEventReminder())) {
                return false;
            }
            if (NotificationEntity.TYPE_APPLICATION_STATUS.equals(type)
                    && !Boolean.TRUE.equals(pref.getApplicationReminder())) {
                return false;
            }
            repository.save(NotificationEntity.builder()
                    .userId(userId)
                    .type(type)
                    .title(title)
                    .body(body)
                    .refId(refId)
                    .link(link)
                    .build());
            // v2.2.5（缺失功能 #7）：提醒类通知同步扇出到邮件通道。
            // 与站内通知共用同一 refId 判重（邮件只在站内成功写入后发，天然不会重复轰炸）；
            // 用户偏好沿用同一开关（eventReminder/deadlineReminder），免打扰时段已在上游拦截。
            fanOutEmailQuietly(userId, type, title, body, link);
            return true;
        } catch (Exception e) {
            log.warn("通知写入失败（不阻断主流程）：userId={} type={} 原因={}", userId, type, e.getMessage());
            return false;
        }
    }

    /** 返回当前用户通知被拦截的原因；可正常接收时返回 null（供测试通知给出精确解释） */
    public String suppressionReason(String userId) {
        var pref = prefs(userId);
        if (!Boolean.TRUE.equals(pref.getInAppEnabled())) {
            return "未发送：你关闭了「开启站内通知」，请先勾选并保存通知偏好";
        }
        if (preferenceService != null && preferenceService.inQuietHours(
                pref, LocalDateTime.now(REMINDER_ZONE).getHour())) {
            return "未发送：当前处于你设置的「免打扰时段」（" + pref.getDndStartHour() + ":00 至 "
                    + pref.getDndEndHour() + ":00），可关闭免打扰后重试";
        }
        return null;
    }

    /** 手动发送一条测试通知（type=TEST，不受单个提醒子开关限制，受总开关与免打扰控制） */
    public boolean sendTestNotification(String userId) {
        return notify(userId, "TEST",
                "测试通知 · 站内消息已连通",
                "这是一条手动发送的测试通知。面试日程临近、投递状态更新或收藏岗位临近截止时，消息会出现在这里。",
                "test-" + System.currentTimeMillis(), "/calendar");
    }

    /** 投递状态回执的便捷入口（refId 带 applicationId，避免同一次状态机回退重复轰炸） */
    public void notifyApplicationStatus(String userId, Long applicationId,
                                        String companyTitle, String statusLabel) {
        notify(userId, NotificationEntity.TYPE_APPLICATION_STATUS,
                "投递状态更新",
                companyTitle + " 状态变更为「" + statusLabel + "」",
                "app-" + applicationId + "-" + statusLabel,
                "/applications");
    }

    /** 我的最近通知 + 未读数（一次返回，导航铃铛单次拉取） */
    public Map<String, Object> myNotifications(String userId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 50));
        List<NotificationEntity> items =
                repository.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, safeLimit));
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("unread", repository.countByUserIdAndReadFalse(userId));
        result.put("items", items);
        return result;
    }

    /** 标记单条已读；归属不符返回 false（防 IDOR） */
    public boolean markRead(String userId, Long id) {
        return repository.markRead(id, userId) > 0;
    }

    /** 全部已读，返回处理条数 */
    public int markAllRead(String userId) {
        return repository.markAllRead(userId);
    }

    /** 删除单条通知；归属不符返回 false（防 IDOR）v2.3.0 M04 */
    @org.springframework.transaction.annotation.Transactional
    public boolean deleteOne(String userId, Long id) {
        return repository.deleteOne(id, userId) > 0;
    }

    /** 清空我的全部通知，返回删除条数 v2.3.0 M04 */
    @org.springframework.transaction.annotation.Transactional
    public int clearAll(String userId) {
        return repository.deleteAllByUserId(userId);
    }

    /**
     * 日程提醒：每小时第 5 分扫描（Asia/Shanghai 时区），未来 48h 内的 UPCOMING 日程。
     * 同一场面试以 refId 去重只提醒一次——原「每日 09:05」单次 cron 在 Render 免费实例休眠
     * 或 JVM 默认 UTC 时区下会整周错过；改小时级扫描 + refId 判重后既不漏也不重复。
     */
    @Scheduled(cron = "0 5 * * * *", zone = "Asia/Shanghai")
    public int remindUpcomingEvents() {
        return remindUpcomingEvents(null);
    }

    /** 扫描提醒（可限定单个 userId 供「立即检查提醒」按需触发），返回实际生成条数 */
    public int remindUpcomingEvents(String onlyUserId) {
        try {
            LocalDateTime now = LocalDateTime.now(REMINDER_ZONE);
            List<InterviewEventEntity> events = eventRepository.findByStatusAndInterviewAtBetween(
                    "UPCOMING", now, now.plusHours(REMINDER_WINDOW_HOURS));
            int sent = 0;
            for (InterviewEventEntity e : events) {
                if (onlyUserId != null && !onlyUserId.equals(e.getUserId())) continue;
                var pref = prefs(e.getUserId());
                if (!Boolean.TRUE.equals(pref.getEventReminder())) continue;
                String refId = "event-" + e.getId();
                if (repository.existsByUserIdAndTypeAndRefId(
                        e.getUserId(), NotificationEntity.TYPE_EVENT_REMINDER, refId)) {
                    continue;
                }
                boolean ok = notify(e.getUserId(), NotificationEntity.TYPE_EVENT_REMINDER,
                        "面试日程提醒",
                        "「" + e.getTitle() + "」将于 "
                                + e.getInterviewAt().toLocalDate() + " " + String.format("%02d:%02d",
                                        e.getInterviewAt().getHour(), e.getInterviewAt().getMinute())
                                + " 进行，记得准备",
                        refId,
                        "/calendar");
                if (ok) sent++;
            }
            if (sent > 0) {
                log.info("日程提醒已发送 {} 条（窗口 {} 小时）", sent, REMINDER_WINDOW_HOURS);
            }
            return sent;
        } catch (Exception e) {
            log.warn("日程提醒扫描失败：{}", e.getMessage());
            return 0;
        }
    }

    /**
     * 收藏岗位截止提醒：每小时第 15 分扫描（Asia/Shanghai），按天 refId 判重每天至多一条。
     */
    @Scheduled(cron = "0 15 * * * *", zone = "Asia/Shanghai")
    public int remindFavoriteDeadlines() {
        return remindFavoriteDeadlines(null);
    }

    public int remindFavoriteDeadlines(String onlyUserId) {
        try {
            java.time.LocalDate today = java.time.LocalDate.now(REMINDER_ZONE);
            int sent = 0;
            for (com.example.interview.entity.JobFavoriteEntity f : favoriteRepository.findAll()) {
                if (f.getDeadline() == null) continue;
                if (onlyUserId != null && !onlyUserId.equals(f.getUserId())) continue;
                var pref = prefs(f.getUserId());
                if (!Boolean.TRUE.equals(pref.getInAppEnabled())
                        || !Boolean.TRUE.equals(pref.getDeadlineReminder())
                        || (preferenceService != null && preferenceService.inQuietHours(
                                pref, LocalDateTime.now(REMINDER_ZONE).getHour()))) {
                    continue;
                }
                long daysLeft = java.time.temporal.ChronoUnit.DAYS.between(today, f.getDeadline());
                int ahead = pref.getDeadlineDays() == null ? 7 : pref.getDeadlineDays();
                if (daysLeft < 0 || daysLeft > ahead) continue;
                String refId = "deadline-" + f.getId() + "-" + today;
                if (repository.existsByUserIdAndTypeAndRefId(
                        f.getUserId(), NotificationEntity.TYPE_DEADLINE_REMINDER, refId)) {
                    continue;
                }
                String when = daysLeft == 0 ? "今天截止" : (daysLeft + " 天后截止");
                boolean ok = notify(f.getUserId(), NotificationEntity.TYPE_DEADLINE_REMINDER,
                        "收藏岗位截止提醒",
                        "「" + f.getTitle() + " @ " + f.getCompanyName() + "」" + when + "（" + f.getDeadline() + "）",
                        refId, "/favorites");
                if (ok) sent++;
            }
            if (sent > 0) {
                log.info("收藏岗位截止提醒已发送 {} 条", sent);
            }
            return sent;
        } catch (Exception e) {
            log.warn("收藏岗位截止提醒扫描失败：{}", e.getMessage());
            return 0;
        }
    }

    /** 按需为单个用户立即执行一次提醒扫描，返回两类提醒合计新增条数 */
    public int runReminderCheckFor(String userId) {
        int n = remindUpcomingEvents(userId) + remindFavoriteDeadlines(userId);
        return n;
    }

    /** 需要同步发邮件的通知类型：日程提醒与收藏/截止提醒（投递状态变更走站内即可，避免刷邮箱） */
    private static final java.util.Set<String> EMAIL_FANOUT_TYPES = java.util.Set.of(
            NotificationEntity.TYPE_EVENT_REMINDER,
            NotificationEntity.TYPE_DEADLINE_REMINDER);

    /** 站内提醒前缀（邮件正文里带前台链接时使用） */
    private static final String FRONTEND_ORIGIN = "https://offergo.pages.dev";

    /**
     * 提醒邮件扇出（best-effort，任何异常只留日志，绝不影响站内通知）。
     *
     * <p>收件条件（全部满足才发）：
     * <ol>
     *   <li>通知类型在 {@link #EMAIL_FANOUT_TYPES} 内；</li>
     *   <li>邮件通道已配置（QQ_SMTP_AUTH_CODE 或 RESEND_API_KEY 任一存在）；</li>
     *   <li>用户已绑定邮箱且<b>已完成邮箱验证</b>（未验证地址不发，防误投/被垃圾投诉）。</li>
     * </ol>
     */
    private void fanOutEmailQuietly(String userId, String type, String title, String body, String link) {
        try {
            if (!EMAIL_FANOUT_TYPES.contains(type)) return;
            if (mailService == null || !mailService.enabled()) return;
            if (userRepository == null) return;
            var userOpt = userRepository.findById(Long.valueOf(userId));
            if (userOpt.isEmpty()) return;
            var user = userOpt.get();
            String email = user.getEmail();
            if (email == null || email.isBlank() || !Boolean.TRUE.equals(user.getEmailVerified())) return;
            String jumpUrl = FRONTEND_ORIGIN + (link == null ? "" : link);
            String html = reminderHtml(title, body, jumpUrl);
            mailService.sendMail(email, "OfferGo · " + title, html);
            log.info("提醒邮件已扇出：userId={} type={} to={}", userId, type, MailService.maskEmail(email));
        } catch (NumberFormatException e) {
            // userId 非数字（历史游客数据等），静默跳过
        } catch (Exception e) {
            log.warn("提醒邮件扇出失败（不阻断站内通知）：userId={} type={} 原因={}", userId, type, e.getMessage());
        }
    }

    /** 提醒邮件的轻量内联样式模板（无外部资源，客户端兼容） */
    private static String reminderHtml(String title, String body, String jumpUrl) {
        return "<div style=\"font-family:Arial,sans-serif;max-width:520px;margin:0 auto;padding:24px;\">"
                + "<h2 style=\"color:#1c1917;margin:0 0 8px;font-size:18px;\">OfferGo · " + escapeHtml(title) + "</h2>"
                + "<p style=\"color:#44403c;font-size:14px;line-height:1.7;margin:8px 0;\">" + escapeHtml(body) + "</p>"
                + "<p style=\"margin:18px 0;\">"
                + "<a href=\"" + jumpUrl + "\" style=\"display:inline-block;padding:10px 22px;background:#0f766e;color:#ffffff;"
                + "text-decoration:none;border-radius:8px;font-size:14px;\">打开 OfferGo 查看</a></p>"
                + "<p style=\"color:#a8a29e;font-size:12px;line-height:1.6;margin:16px 0 0;\">"
                + "提醒设置可在「个人中心 → 通知偏好」调整。如果你不希望再收到此类邮件，可在偏好中关闭对应提醒。</p>"
                + "</div>";
    }

    /** 邮件 HTML 的最小转义（正文来自系统文案与用户日程标题，防注入） */
    private static String escapeHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    /** 偏好服务缺省时按默认策略（全部开启，无免打扰）处理，兼容纯单测切片 */
    private com.example.interview.entity.NotificationPreferenceEntity prefs(String userId) {
        if (preferenceService == null) {
            return com.example.interview.entity.NotificationPreferenceEntity.builder()
                    .userId(userId).build();
        }
        return preferenceService.getOrDefault(userId);
    }

    /** 每日清理过期通知（04:10，错开用量清理与备份任务） */
    @Scheduled(cron = "0 10 4 * * *")
    public void cleanup() {
        try {
            int n = repository.deleteByCreatedAtBefore(LocalDateTime.now().minusDays(RETENTION_DAYS));
            if (n > 0) {
                log.info("过期通知清理完成：删除 {} 条（保留 {} 天）", n, RETENTION_DAYS);
            }
        } catch (Exception e) {
            log.warn("通知清理失败：{}", e.getMessage());
        }
    }
}
