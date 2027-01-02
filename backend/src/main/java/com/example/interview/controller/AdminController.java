package com.example.interview.controller;

import com.example.interview.common.Result;
import com.example.interview.entity.JobPostingEntity;
import com.example.interview.service.AdminService;
import com.example.interview.service.job.JobAgentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Page;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 管理后台接口（v1.31.4，仅 ROLE_ADMIN 可访问）
 * - 数据总览 + 手动刷新
 * - 岗位数据管理（下架/恢复/删除）
 * - 用户管理（禁用/解禁）
 * - 系统指标（AI 调用/缓存/SSE/JVM）
 */
@Tag(name = "管理后台", description = "仅管理员（ROLE_ADMIN）可访问；管理员名单由 APP_ADMIN_USERNAMES 配置")
@RestController
@RequestMapping("/api/admin")
@PreAuthorize("hasRole('ADMIN')")
public class AdminController {

    private final AdminService adminService;
    private final com.example.interview.service.FeedbackService feedbackService;
    /** v2.3.0（M10）：管理端写操作审计（最近 200 条，供后台界面展示） */
    private final com.example.interview.service.AdminAuditLog auditLog;

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AdminController.class);

    public AdminController(AdminService adminService,
                           com.example.interview.service.FeedbackService feedbackService,
                           com.example.interview.service.AdminAuditLog auditLog) {
        this.adminService = adminService;
        this.feedbackService = feedbackService;
        this.auditLog = auditLog;
    }

    @Operation(summary = "管理端操作审计日志（最近 N 条，v2.3.0 M10）")
    @GetMapping("/audit-logs")
    public Result<Map<String, Object>> auditLogs(
            @RequestParam(defaultValue = "50") int limit) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", auditLog.recent(limit));
        body.put("note", "内存保留最近 200 条写操作；更早记录请查服务端日志（audit adminId=... action=... target=...）");
        return Result.success(body);
    }

    @Operation(summary = "清理疑似测试反馈（v2.3.0 M10）：apply=false 仅预览，不删除")
    @PostMapping("/feedback/purge-test")
    public Result<Map<String, Object>> purgeTestFeedback(@RequestBody(required = false) Map<String, Object> req) {
        boolean apply = req != null && Boolean.TRUE.equals(req.get("apply"));
        audit("feedback.purge-test", apply ? "apply" : "dry-run");
        return Result.success(feedbackService.purgeTestFeedback(!apply));
    }

    @Operation(summary = "清理疑似测试账号及其数据（v2.3.0 M10）：apply=false 仅预览，不删除")
    @PostMapping("/users/purge-test")
    public Result<Map<String, Object>> purgeTestUsers(@RequestBody(required = false) Map<String, Object> req) {
        boolean apply = req != null && Boolean.TRUE.equals(req.get("apply"));
        audit("users.purge-test", apply ? "apply" : "dry-run");
        return Result.success(adminService.purgeTestUsers(currentUserId(), !apply));
    }

    // ── 意见反馈处理（v1.103.0，缺失功能清单 #4） ──

    @Operation(summary = "反馈分页列表（可按状态过滤：OPEN/PROCESSING/RESOLVED）")
    @GetMapping("/feedback")
    public Result<Map<String, Object>> feedbackList(
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        // v1.113.0（P2-05）：非法状态枚举此前静默返回 200 空列表，与「确实没有该状态反馈」无法区分
        if (status != null && !status.isBlank()) {
            String normalized = status.trim().toUpperCase(java.util.Locale.ROOT);
            if (!java.util.Arrays.asList(com.example.interview.entity.FeedbackEntity.STATUSES).contains(normalized)) {
                return Result.error(400, "反馈状态非法，合法取值：OPEN / PROCESSING / RESOLVED");
            }
        }
        String pageError = com.example.interview.util.PaginationSupport.validatePage(page);
        if (pageError != null) {
            return Result.error(400, pageError);
        }
        String sizeError = com.example.interview.util.PaginationSupport.validateSize(size);
        if (sizeError != null) {
            return Result.error(400, sizeError);
        }
        var p = feedbackService.adminList(status, page, size);
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("items", p.getContent());
        result.put("total", p.getTotalElements());
        result.put("counts", feedbackService.statusCounts());
        return Result.success(result);
    }

    @Operation(summary = "处理反馈（改状态，可附回复；RESOLVED 记录处理时间）")
    @PostMapping("/feedback/{id}")
    public Result<com.example.interview.entity.FeedbackEntity> processFeedback(
            @PathVariable Long id, @RequestBody Map<String, Object> req) {
        String status = req.get("status") == null ? null : req.get("status").toString();
        String reply = req.get("reply") == null ? null : req.get("reply").toString();
        audit("feedback.process", String.valueOf(id));
        return Result.success(feedbackService.process(id, status, reply));
    }

    @Operation(summary = "数据总览")
    @GetMapping("/overview")
    public Result<Map<String, Object>> overview() {
        return Result.success(adminService.overview());
    }

    @Operation(summary = "手动刷新岗位数据（管理员无限制）")
    @PostMapping("/jobs/refresh")
    public Result<JobAgentService.RefreshResult> refreshJobs() {
        audit("jobs.refresh", "all");
        return Result.success(adminService.refreshJobs());
    }

    @Operation(summary = "数据源健康视图（适配器状态 × 实际入库量）")
    @GetMapping("/sources")
    public Result<Map<String, Object>> sources() {
        return Result.success(adminService.sources());
    }

    /**
     * 手动重置某个数据源的熔断/隔离（v1.107.0）。
     *
     * <p>用途：上游恢复后不想等 6 小时冷却；或运维确认「隔离」是误判。
     * 只清运行态，不动数据：下一轮刷新重新拉取，成功即自动恢复岗位。
     */
    @Operation(summary = "重置数据源熔断/隔离（人工）")
    @PostMapping("/sources/{platform}/reset")
    public Result<Map<String, Object>> resetSource(@PathVariable String platform) {
        audit("source.reset", platform);
        if (!adminService.resetSourceCircuit(platform)) {
            throw new com.example.interview.common.ResourceNotFoundException("未找到该数据源");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("platform", platform);
        body.put("reset", true);
        return Result.success(body);
    }

    /**
     * 清理「已下线来源」的无效存量（v1.107.0）。
     *
     * <p>仅删除 {@code active=false} 且 30 天未更新的行；有效岗位不动。
     */
    @Operation(summary = "清理已下线来源的无效存量数据")
    @PostMapping("/sources/cleanup")
    public Result<Map<String, Object>> cleanupSources() {
        audit("sources.cleanup", "retired");
        int removed = adminService.cleanupRetiredSources();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("removed", removed);
        return Result.success(body);
    }

    @Operation(summary = "岗位列表（含失效，可按来源/招聘类型/状态/海内外范围检索）")
    @GetMapping("/jobs")
    public Result<Map<String, Object>> listJobs(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String recruitType,
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) Boolean overseas,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        // P3-03（2026-09-26）：非法招聘类型此前静默返回空列表
        String recruitTypeError = com.example.interview.service.job.RecruitType.validationError(recruitType);
        if (recruitTypeError != null) {
            return Result.error(400, recruitTypeError);
        }
        // 收口①（v1.44.0）：校验大小写不敏感放行（如 spring），但底层 cb.equal 查询大小写敏感，
        // 不归一会「判合法却查不到」。归一为规范 code；空串/null 为「不限」，原样透传。
        com.example.interview.service.job.RecruitType rt =
                com.example.interview.service.job.RecruitType.fromCode(recruitType);
        String normalizedRecruitType = (rt == null) ? recruitType : rt.name();
        // P3-04：size < 1 此前被静默钳成 1，返回条数与预期不符且无从察觉
        String pageError = com.example.interview.util.PaginationSupport.validatePage(page);
        if (pageError != null) {
            return Result.error(400, pageError);
        }
        String sizeError = com.example.interview.util.PaginationSupport.validateSize(size);
        if (sizeError != null) {
            return Result.error(400, sizeError);
        }
        Page<JobPostingEntity> result = adminService.listJobs(keyword, source, normalizedRecruitType, active, overseas, page, size);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("total", result.getTotalElements());
        body.put("page", result.getNumber());
        body.put("size", result.getSize());
        body.put("items", result.getContent());
        return Result.success(body);
    }

    @Operation(summary = "下架岗位")
    @PostMapping("/jobs/{id}/deactivate")
    public Result<Void> deactivateJob(@PathVariable Long id) {
        audit("job.deactivate", String.valueOf(id));
        adminService.deactivateJob(id);
        return Result.success(null);
    }

    @Operation(summary = "恢复岗位")
    @PostMapping("/jobs/{id}/activate")
    public Result<Void> activateJob(@PathVariable Long id) {
        audit("job.activate", String.valueOf(id));
        adminService.activateJob(id);
        return Result.success(null);
    }

    @Operation(summary = "删除岗位")
    @DeleteMapping("/jobs/{id}")
    public Result<Void> deleteJob(@PathVariable Long id) {
        audit("job.delete", String.valueOf(id));
        adminService.deleteJob(id);
        return Result.success(null);
    }

    @Operation(summary = "用户列表（脱敏，含禁用状态）")
    @GetMapping("/users")
    public Result<Map<String, Object>> listUsers(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(defaultValue = "true") boolean excludeTest) {
        // P3-04：size < 1 此前被静默钳成 1，返回条数与预期不符且无从察觉
        String pageError = com.example.interview.util.PaginationSupport.validatePage(page);
        if (pageError != null) {
            return Result.error(400, pageError);
        }
        String sizeError = com.example.interview.util.PaginationSupport.validateSize(size);
        if (sizeError != null) {
            return Result.error(400, sizeError);
        }
        Page<AdminService.UserView> result = adminService.listUsers(keyword, page, size, excludeTest);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("total", result.getTotalElements());
        body.put("page", result.getNumber());
        body.put("size", result.getSize());
        body.put("items", result.getContent());
        body.put("excludeTest", excludeTest);
        body.put("excludedTestCount", excludeTest ? adminService.countTestUsers() : 0L);
        return Result.success(body);
    }

    @Operation(summary = "禁用用户")
    @PostMapping("/users/{id}/ban")
    public Result<Void> banUser(@PathVariable Long id) {
        // P2-07：传入当前管理员 ID，供服务端拦截「禁用自己 / 禁用最后一个管理员」
        audit("user.ban", String.valueOf(id));
        adminService.banUser(id, currentUserId());
        return Result.success(null);
    }

    @Operation(summary = "解禁用户")
    @PostMapping("/users/{id}/unban")
    public Result<Void> unbanUser(@PathVariable Long id) {
        audit("user.unban", String.valueOf(id));
        adminService.unbanUser(id);
        return Result.success(null);
    }

    @Operation(summary = "删除测试/垃圾账号及其全部关联数据（需输入用户名二次确认）")
    @org.springframework.web.bind.annotation.DeleteMapping("/users/{id}")
    public Result<Map<String, Object>> deleteUser(
            @PathVariable Long id,
            @RequestParam(required = false) String confirmUsername) {
        audit("user.delete", String.valueOf(id));
        return Result.success(adminService.deleteUserByAdmin(id, currentUserId(), confirmUsername));
    }

    @Operation(summary = "查询用户密码凭据状态（BCrypt 不可逆，仅返回凭据类型与状态，不返回哈希或明文）")
    @org.springframework.web.bind.annotation.GetMapping("/users/{id}/credential")
    public Result<Map<String, Object>> userCredential(@PathVariable Long id) {
        return Result.success(adminService.userCredentialStatus(id));
    }

    @Operation(summary = "管理员重置用户密码（需输入目标用户名二次确认，重置后吊销全部旧 token）")
    @org.springframework.web.bind.annotation.PostMapping("/users/{id}/reset-password")
    public Result<Map<String, Object>> resetUserPassword(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, Object> body) {
        audit("user.reset-password", String.valueOf(id));
        Map<String, Object> req = body == null ? Map.of() : body;
        String mode = req.get("mode") == null ? "GENERATE" : String.valueOf(req.get("mode"));
        String newPassword = req.get("newPassword") == null ? null : String.valueOf(req.get("newPassword"));
        String confirmUsername = req.get("confirmUsername") == null ? null : String.valueOf(req.get("confirmUsername"));
        return Result.success(adminService.resetUserPassword(id, currentUserId(), mode, newPassword, confirmUsername));
    }

    /**
     * 管理员设置/更换用户绑定邮箱（v2.2.6，体验审计 P1：邮件闭环缺口）。
     *
     * <p>Body: {"email":"a@b.com","confirmUsername":"目标用户名"}；email 传空串表示解绑。
     * 用于修复「未绑定邮箱 → 无法自助验证邮箱 → 无法自助找回密码」的死循环：
     * 管理员线下核实身份后代设邮箱，用户即可走「用户名 + 注册邮箱 + 新密码」三要素自助重置。
     */
    @Operation(summary = "管理员设置/更换用户绑定邮箱（需输入目标用户名二次确认）")
    @org.springframework.web.bind.annotation.PostMapping("/users/{id}/set-email")
    public Result<Map<String, Object>> setUserEmail(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, Object> body) {
        audit("user.set-email", String.valueOf(id));
        Map<String, Object> req = body == null ? Map.of() : body;
        String email = req.get("email") == null ? "" : String.valueOf(req.get("email"));
        String confirmUsername = req.get("confirmUsername") == null ? null : String.valueOf(req.get("confirmUsername"));
        return Result.success(adminService.setUserEmail(id, email, confirmUsername));
    }

    @Operation(summary = "系统指标")
    @GetMapping("/metrics")
    public Result<Map<String, Object>> metrics() {
        return Result.success(adminService.metrics());
    }

    /**
     * AI 用量统计（v1.101.0，per-user 维度）。
     *
     * @param days 统计窗口天数（1-90，默认 30）
     */
    @Operation(summary = "AI 用量统计（请求数/成功率/token/排行榜/趋势）")
    @GetMapping("/ai-usage")
    public Result<Map<String, Object>> aiUsage(
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "30") int days,
            @org.springframework.web.bind.annotation.RequestParam(defaultValue = "true") boolean excludeTest) {
        // v1.113.0（P2-05）：此前 days=0/-1 被静默钳成 1 天、9999 钳成 90 天，
        // 调用方拿到「不是自己请求的窗口」却毫无提示；改为明确 400。
        if (days < 1 || days > 90) {
            return Result.error(400, "统计天数需为 1–90 之间的整数（days 默认 30）");
        }
        return Result.success(adminService.aiUsage(days, excludeTest));
    }

    /**
     * 管理端写操作审计（M-01）：所有会改动线上数据的动作统一记录管理员 ID 与目标。
     * 日志级别 INFO（生产仅 AdminController 等少数类放开 INFO），便于追溯误操作。
     */
    private void audit(String action, String target) {
        Long adminId = currentUserId();
        log.info("管理端写操作 audit adminId={} action={} target={}", adminId, action, target);
        if (auditLog != null) auditLog.record(adminId, action, target);
    }

    /** 当前登录用户 ID（JWT subject，由 JwtAuthFilter 写入 principal）；解析失败返回 null */
    private Long currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getPrincipal() == null) return null;
        try {
            return Long.valueOf(auth.getPrincipal().toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}