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
