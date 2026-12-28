package com.example.interview.service;

import com.example.interview.common.BusinessException;
import com.example.interview.entity.NotificationPreferenceEntity;
import com.example.interview.repository.NotificationPreferenceRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * 站内通知偏好（v1.113.1，M-06）。
 *
 * <p>无记录时返回默认值，保存走 upsert；范围校验在服务端执行，
 * 防止前端被绕过时写入非法天数/小时造成定时任务异常。
 */
@Service
public class NotificationPreferenceService {

    private final NotificationPreferenceRepository repository;

    public NotificationPreferenceService(NotificationPreferenceRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public NotificationPreferenceEntity getOrDefault(String userId) {
        return repository.findById(userId).orElseGet(() -> NotificationPreferenceEntity.builder()
                .userId(userId)
                .build());
    }

    @Transactional
    public NotificationPreferenceEntity save(String userId, Map<String, Object> req) {
        NotificationPreferenceEntity pref = getOrDefault(userId);
        if (req.containsKey("inAppEnabled")) pref.setInAppEnabled(bool(req.get("inAppEnabled"), "inAppEnabled"));
        if (req.containsKey("deadlineReminder")) pref.setDeadlineReminder(bool(req.get("deadlineReminder"), "deadlineReminder"));
        if (req.containsKey("eventReminder")) pref.setEventReminder(bool(req.get("eventReminder"), "eventReminder"));
        if (req.containsKey("applicationReminder")) pref.setApplicationReminder(bool(req.get("applicationReminder"), "applicationReminder"));
        if (req.containsKey("dndEnabled")) pref.setDndEnabled(bool(req.get("dndEnabled"), "dndEnabled"));
        if (req.containsKey("deadlineDays")) {
            int days = parseInt(req.get("deadlineDays"));
            if (days < 1 || days > 30) {
                throw new BusinessException(400, "截止提醒提前天数需为 1–30 之间的整数");
            }
            pref.setDeadlineDays(days);
        }
        if (req.containsKey("dndStartHour")) {
            int h = parseInt(req.get("dndStartHour"));
            if (h < 0 || h > 23) throw new BusinessException(400, "免打扰起始小时需为 0–23");
            pref.setDndStartHour(h);
        }
        if (req.containsKey("dndEndHour")) {
            int h = parseInt(req.get("dndEndHour"));
            if (h < 0 || h > 23) throw new BusinessException(400, "免打扰结束小时需为 0–23");
            pref.setDndEndHour(h);
        }
        pref.setUpdatedAt(java.time.LocalDateTime.now());
        return repository.save(pref);
    }

    /** 当前时刻是否处于免打扰时段（支持 23→7 跨天） */
    public boolean inQuietHours(NotificationPreferenceEntity pref, int hour) {
        if (!Boolean.TRUE.equals(pref.getDndEnabled())) return false;
        int start = pref.getDndStartHour() == null ? 23 : pref.getDndStartHour();
        int end = pref.getDndEndHour() == null ? 7 : pref.getDndEndHour();
        if (start == end) return false;
        return start < end ? (hour >= start && hour < end) : (hour >= start || hour < end);
    }

    private static boolean bool(Object v, String name) {
        if (v instanceof Boolean b) return b;
        if (v instanceof String s && ("true".equalsIgnoreCase(s) || "false".equalsIgnoreCase(s))) {
            return Boolean.parseBoolean(s);
        }
        throw new BusinessException(400, name + " 需为布尔值");
    }

    private static int parseInt(Object v) {
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                // 落到下方统一 400
            }
        }
        throw new BusinessException(400, "参数需为整数");
    }
}
