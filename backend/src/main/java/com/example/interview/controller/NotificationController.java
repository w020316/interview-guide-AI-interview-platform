package com.example.interview.controller;

import com.example.interview.common.Result;
import com.example.interview.service.NotificationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 站内通知接口（v1.103.0，缺失功能清单 #5）。
 *
 * <p>userId 一律从 JWT 提取，防 IDOR；markRead 归属不符返回 404。
 */
@Tag(name = "消息通知", description = "站内通知（投递回执/日程提醒）")
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    private String currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getPrincipal() == null) {
            throw new IllegalStateException("未认证用户");
        }
        return auth.getPrincipal().toString();
    }

    /** 最近通知 + 未读数。GET /api/notifications?limit=20 */
    @Operation(summary = "最近通知与未读数（导航铃铛单次拉取）")
    @GetMapping
    public Result<Map<String, Object>> list(
            @RequestParam(defaultValue = "20") int limit) {
        return Result.success(notificationService.myNotifications(currentUserId(), limit));
    }

    /** 标记单条已读。PUT /api/notifications/{id}/read */
    @Operation(summary = "标记单条已读")
    @PutMapping("/{id}/read")
    public Result<Map<String, Object>> markRead(@PathVariable Long id) {
        boolean ok = notificationService.markRead(currentUserId(), id);
        if (!ok) {
            throw new com.example.interview.common.ResourceNotFoundException("通知不存在");
        }
        return Result.success(Map.of("marked", true));
    }

    /** 全部已读。PUT /api/notifications/read-all */
    @Operation(summary = "全部已读")
    @PutMapping("/read-all")
    public Result<Map<String, Object>> markAllRead() {
        int n = notificationService.markAllRead(currentUserId());
        return Result.success(Map.of("marked", n));
    }

    /** 删除单条通知（v2.3.0 · M04）。DELETE /api/notifications/{id} */
    @Operation(summary = "删除单条通知")
    @org.springframework.web.bind.annotation.DeleteMapping("/{id}")
    public Result<Map<String, Object>> deleteOne(@PathVariable Long id) {
        boolean ok = notificationService.deleteOne(currentUserId(), id);
        if (!ok) {
            throw new com.example.interview.common.ResourceNotFoundException("通知不存在");
        }
        return Result.success(Map.of("deleted", true));
    }

    /** 清空我的全部通知（v2.3.0 · M04）。DELETE /api/notifications */
    @Operation(summary = "清空全部通知")
    @org.springframework.web.bind.annotation.DeleteMapping
    public Result<Map<String, Object>> clearAll() {
        int n = notificationService.clearAll(currentUserId());
        return Result.success(Map.of("removed", n));
    }

    /** 发送一条测试通知（受总开关与免打扰约束，返回未发送的具体原因）。POST /api/notifications/test */
    @Operation(summary = "发送测试通知（验证铃铛与偏好是否生效）")
    @org.springframework.web.bind.annotation.PostMapping("/test")
    public Result<Map<String, Object>> sendTest() {
        String userId = currentUserId();
        boolean sent = notificationService.sendTestNotification(userId);
        String reason = sent ? null : notificationService.suppressionReason(userId);
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("sent", sent);
        data.put("message", sent ? "测试通知已发送" : (reason != null ? reason : "发送失败，请稍后再试"));
        return Result.success(data);
    }

    /** 立即执行一次提醒扫描（日程 + 收藏截止，去重保护）。POST /api/notifications/run-check */
    @Operation(summary = "立即检查提醒（按需扫描当前用户未来 48h 日程与收藏截止）")
    @org.springframework.web.bind.annotation.PostMapping("/run-check")
    public Result<Map<String, Object>> runCheck() {
        int created = notificationService.runReminderCheckFor(currentUserId());
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("created", created);
        data.put("message", created > 0
                ? "本次新增 " + created + " 条提醒通知，请点右上角铃铛查看"
                : "扫描完成：未来 48 小时内暂无未提醒的面试日程或临近截止的收藏岗位（已提醒过的不会重复推送）");
        return Result.success(data);
    }
}
