package com.example.interview.controller;

import com.example.interview.common.Result;
import com.example.interview.service.DailyTaskService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 今日任务勾选接口（v2.2.8，体验审计缺失功能 M07）。
 *
 * <p>GET /api/todo/checklist?date=YYYY-MM-DD —— 读取本人某日已勾选的任务标识
 * <p>PUT /api/todo/checklist  Body: {date?, key, done} —— 勾选 / 取消勾选
 *
 * <p>userId 一律取 JWT subject；日期由客户端传入其本地日期（服务端校验与当天相差 ≤1 天）。
 */
@Tag(name = "今日任务勾选", description = "首页今日任务的账号级同步（跨设备保留勾选状态）")
@RestController
@RequestMapping("/api/todo/checklist")
public class DailyTaskController {

    private final DailyTaskService dailyTaskService;

    public DailyTaskController(DailyTaskService dailyTaskService) {
        this.dailyTaskService = dailyTaskService;
    }

    private String currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getPrincipal() == null) {
            throw new IllegalStateException("未认证用户");
        }
        return auth.getPrincipal().toString();
    }

    @Operation(summary = "读取本人某日已勾选任务")
    @GetMapping
    public Result<Map<String, Object>> get(@RequestParam(required = false) String date) {
        try {
            return Result.success(dailyTaskService.checklist(currentUserId(), date));
        } catch (IllegalArgumentException e) {
            return Result.error(400, e.getMessage());
        }
    }

    @Operation(summary = "勾选 / 取消勾选一条今日任务")
    @PutMapping
    public Result<Map<String, Object>> toggle(@RequestBody(required = false) Map<String, Object> req) {
        if (req == null) {
            return Result.error(400, "请求体不能为空");
        }
        Object doneRaw = req.get("done");
        if (!(doneRaw instanceof Boolean done)) {
            return Result.error(400, "done 需为布尔值（true=勾选，false=取消）");
        }
        Object keyRaw = req.get("key");
        String key = keyRaw == null ? "" : String.valueOf(keyRaw);
        Object dateRaw = req.get("date");
        String date = dateRaw == null ? null : String.valueOf(dateRaw);
        try {
            return Result.success(dailyTaskService.toggle(currentUserId(), date, key, done));
        } catch (IllegalArgumentException e) {
            return Result.error(400, e.getMessage());
        }
    }
}
