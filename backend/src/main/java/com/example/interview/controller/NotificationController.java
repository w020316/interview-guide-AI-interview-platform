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
}
