package com.example.interview.controller;

import com.example.interview.common.Result;
import com.example.interview.service.BackupService;
import com.example.interview.service.UserAiKeyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 个人数据导出 / 导入接口（第三批 C）。
 *
 * <p>userId 一律从 JWT 提取，防 IDOR。
 * <ul>
 *   <li>{@code GET /api/me/export} —— 导出为单 JSON（不含 password/salt/token）；</li>
 *   <li>{@code POST /api/me/import} —— dryRun 预览 / 原子提交；指纹冲突 → 409；importId 幂等。</li>
 * </ul>
 */
@Tag(name = "个人数据", description = "个人数据导出与导入（备份/迁移）")
@RestController
@RequestMapping("/api/me")
public class MeController {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(MeController.class);

    private final BackupService backupService;
    private final UserAiKeyService userAiKeyService;

    public MeController(BackupService backupService, UserAiKeyService userAiKeyService) {
        this.backupService = backupService;
        this.userAiKeyService = userAiKeyService;
    }

    @Autowired
    private com.example.interview.repository.UserRepository userRepository;

    @Autowired
    private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;

    @Autowired
    private com.example.interview.security.JwtUtil jwtUtil;

    @Autowired
    private com.example.interview.service.AccountDeletionService accountDeletionService;

    /** 自动备份服务（v1.103.0，缺失功能清单 #11） */
    @Autowired
    private com.example.interview.service.AutoBackupService autoBackupService;

    @Autowired
    private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    /** AI 按用户限流过滤器（M-03 个人配额查询；@WebMvcTest 切片可能不存在） */
    @Autowired(required = false)
    private com.example.interview.filter.AiRateLimitFilter aiRateLimitFilter;

    // ── M-04 GitHub OAuth 账号绑定管理 / M-05 邮箱验证 / M-06 通知偏好 ──
    @Autowired(required = false)
    private com.example.interview.service.GithubOAuthService githubOAuthService;
    @Autowired(required = false)
    private com.example.interview.service.MailService mailService;
    @Autowired(required = false)
    private com.example.interview.service.PasswordResetCodeService resetCodeService;
    @Autowired(required = false)
    private com.example.interview.service.NotificationPreferenceService notificationPreferenceService;
    @Autowired(required = false)
    private com.example.interview.util.PerUserRateLimiter emailCodeLimiter;

    private com.example.interview.util.PerUserRateLimiter emailCodeLimit() {
        if (emailCodeLimiter == null) {
            synchronized (this) {
                if (emailCodeLimiter == null) {
                    emailCodeLimiter = new com.example.interview.util.PerUserRateLimiter(5, 60 * 60 * 1000L);
                }
            }
        }
        return emailCodeLimiter;
    }

    /** 账号身份与第三方绑定状态（M-04/M-05） */
    @Operation(summary = "查询邮箱验证与 GitHub 绑定状态")
    @GetMapping("/identity")
    public Result<Map<String, Object>> identity() {
        String userId = currentUserId();
        var user = userRepository.findById(Long.valueOf(userId)).orElse(null);
        boolean oauthEnabled = githubOAuthService != null && githubOAuthService.enabled();
        boolean mailEnabled = mailService != null && mailService.enabled();
        String email = user == null ? null : user.getEmail();
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("email", email == null ? null : com.example.interview.service.MailService.maskEmail(email));
        data.put("emailVerified", user != null && Boolean.TRUE.equals(user.getEmailVerified()));
        data.put("mailEnabled", mailEnabled);
        data.put("githubEnabled", oauthEnabled);
        data.put("githubBound", user != null && user.getGithubId() != null);
        data.put("githubOnly", user != null && Boolean.TRUE.equals(user.getGithubOnly()));
        return Result.success(data);
    }

    /** 已登录用户发起 GitHub 绑定，返回带一次性 state 的授权地址 */
    @Operation(summary = "获取 GitHub 账号绑定授权地址")
    @GetMapping("/oauth/github/bind-url")
    public Result<Map<String, Object>> githubBindUrl() {
        if (githubOAuthService == null || !githubOAuthService.enabled()) {
            return Result.error(400, "GitHub 登录未配置");
        }
        String state = githubOAuthService.issueBindState(currentUserId());
        return Result.success(Map.of("enabled", true,
                "authorizeUrl", githubOAuthService.buildAuthorizeUrl(state)));
    }

    /** 解绑 GitHub（M-04；OAuth-only 账号需先设置密码） */
    @Operation(summary = "解绑 GitHub 账号")
    @DeleteMapping("/oauth/github")
    public Result<Map<String, Object>> unbindGithub() {
        if (githubOAuthService == null || !githubOAuthService.enabled()) {
            return Result.error(400, "GitHub 登录未配置");
        }
        githubOAuthService.unbindCurrentUser(currentUserId());
        return Result.success(Map.of("githubBound", false));
    }

    /** 发送邮箱验证/换绑验证码（M-05） */
    @Operation(summary = "发送邮箱验证验证码")
    @PostMapping("/email/code")
    public Result<Map<String, Object>> sendEmailCode(@RequestBody Map<String, Object> req) {
        String email = str(req.get("email"));
        if (!email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") || email.length() > 128) {
            return Result.error(400, "邮箱格式不正确");
        }
        if (mailService == null || !mailService.enabled()) {
            return Result.error(503, "邮件服务未配置，暂无法验证邮箱；请联系管理员（1181264839@qq.com）");
        }
        String userId = currentUserId();
        var byEmail = userRepository.findByEmail(email);
        if (byEmail.isPresent() && !String.valueOf(byEmail.get().getId()).equals(userId)) {
            return Result.error(409, "该邮箱已被其他账号使用");
        }
        if (!emailCodeLimit().allow(userId)) {
            throw new com.example.interview.common.RateLimitExceededException("验证码发送过于频繁，请一小时后再试");
        }
        String key = "email:" + userId;
        if (!resetCodeService.issue(key)) {
            return Result.success(Map.of("sent", true, "cooldown", true));
        }
        mailService.sendVerificationCode(email, resetCodeService.peek(key));
        return Result.success(Map.of("sent", true, "emailMasked",
                com.example.interview.service.MailService.maskEmail(email)));
    }

    /** 核验验证码并更新/验证邮箱（M-05） */
    @Operation(summary = "核验验证码并绑定/验证邮箱")
    @PostMapping("/email/verify")
    public Result<Map<String, Object>> verifyEmail(@RequestBody Map<String, Object> req) {
        String email = str(req.get("email"));
        String code = str(req.get("code"));
        if (!email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") || email.length() > 128) {
            return Result.error(400, "邮箱格式不正确");
        }
        if (!code.matches("\\d{6}")) {
            return Result.error(400, "请输入 6 位数字验证码");
        }
        if (mailService == null || !mailService.enabled()) {
            return Result.error(503, "邮件服务未配置，暂无法验证邮箱");
        }
        String userId = currentUserId();
        var byEmail = userRepository.findByEmail(email);
        if (byEmail.isPresent() && !String.valueOf(byEmail.get().getId()).equals(userId)) {
            return Result.error(409, "该邮箱已被其他账号使用");
        }
        if (!resetCodeService.verify("email:" + userId, code)) {
            return Result.error(400, "验证码错误或已过期，请重新获取");
        }
        var user = userRepository.findById(Long.valueOf(userId))
                .orElseThrow(() -> new com.example.interview.common.ResourceNotFoundException("用户不存在"));
        user.setEmail(email);
        user.setEmailVerified(true);
        userRepository.save(user);
        return Result.success(Map.of("email", com.example.interview.service.MailService.maskEmail(email),
                "emailVerified", true));
    }

    /**
     * 仅 OAuth 注册账号设置密码（M-04/M-05）：用已验证邮箱的验证码设置第一组密码，
     * 设置后 githubOnly=false，用户即可自由解绑 GitHub 或使用密码登录。
     */
    @Operation(summary = "为 OAuth 账号设置密码（需邮箱验证码）")
    @PostMapping("/password/set")
    public Result<Map<String, Object>> setInitialPassword(@RequestBody Map<String, Object> req) {
        String userId = currentUserId();
        var user = userRepository.findById(Long.valueOf(userId))
                .orElseThrow(() -> new com.example.interview.common.ResourceNotFoundException("用户不存在"));
        if (!Boolean.TRUE.equals(user.getGithubOnly())) {
            return Result.error(400, "当前账号已设置密码，请使用「修改密码」功能");
        }
        if (!Boolean.TRUE.equals(user.getEmailVerified()) || mailService == null || !mailService.enabled()) {
            return Result.error(400, "请先完成邮箱验证并开启邮件服务后再设置密码");
        }
        String code = str(req.get("code"));
        String newPassword = str(req.get("newPassword"));
        String weak = com.example.interview.util.PasswordPolicy.validate(newPassword, user.getUsername());
        if (weak != null) return Result.error(400, weak);
        if (resetCodeService == null || !resetCodeService.verify("email:" + userId, code)) {
            return Result.error(400, "验证码错误或已过期，请重新获取");
        }
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        user.setGithubOnly(false);
        userRepository.save(user);
        return Result.success(Map.of("passwordSet", true, "githubOnly", false));
    }

    /** 通知偏好查询（M-06） */
    @Operation(summary = "查询站内通知偏好")
    @GetMapping("/notification-preferences")
    public Result<Map<String, Object>> getNotificationPreferences() {
        if (notificationPreferenceService == null) {
            return Result.success(Map.of());
        }
        var pref = notificationPreferenceService.getOrDefault(currentUserId());
        return Result.success(Map.of(
                "inAppEnabled", pref.getInAppEnabled(),
                "deadlineReminder", pref.getDeadlineReminder(),
                "deadlineDays", pref.getDeadlineDays(),
                "eventReminder", pref.getEventReminder(),
                "applicationReminder", pref.getApplicationReminder(),
                "dndEnabled", pref.getDndEnabled(),
                "dndStartHour", pref.getDndStartHour(),
                "dndEndHour", pref.getDndEndHour()));
    }

    /** 通知偏好保存（M-06） */
    @Operation(summary = "保存站内通知偏好")
    @PutMapping("/notification-preferences")
    public Result<Map<String, Object>> saveNotificationPreferences(@RequestBody Map<String, Object> req) {
        if (notificationPreferenceService == null) {
            return Result.error(503, "通知偏好服务暂不可用");
        }
        var pref = notificationPreferenceService.save(currentUserId(), req);
        return Result.success(Map.of(
                "inAppEnabled", pref.getInAppEnabled(),
                "deadlineReminder", pref.getDeadlineReminder(),
                "deadlineDays", pref.getDeadlineDays(),
                "eventReminder", pref.getEventReminder(),
                "applicationReminder", pref.getApplicationReminder(),
                "dndEnabled", pref.getDndEnabled(),
                "dndStartHour", pref.getDndStartHour(),
                "dndEndHour", pref.getDndEndHour()));
    }

    /**
     * 个人 AI 配额/速率状态（v1.113.0，测试报告 M-03）。
     * 返回当前窗口内普通 AI 端点与智能体端点的剩余次数、上限、重置时间，
     * 以及是否已配置自持 AI Key（自持 Key 不受平台配额限制）。
     */
    @Operation(summary = "查询个人 AI 配额与限流状态")
    @GetMapping("/ai-quota")
    public Result<Map<String, Object>> aiQuota() {
        String userId = currentUserId();
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        if (aiRateLimitFilter != null) {
            data.putAll(aiRateLimitFilter.quotaFor(userId));
        } else {
            data.put("enabled", false);
        }
        data.put("selfKeyConfigured", userAiKeyService.viewOf(userId).isPresent());
        return Result.success(data);
    }

    /** required=false：@WebMvcTest 切片不加载 security 包的 @Component */
    @Autowired(required = false)
    private com.example.interview.security.TokenVersionCache tokenVersionCache;

    /** 从 SecurityContext 获取当前登录用户 ID（JWT subject） */
    private String currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getPrincipal() == null) {
            throw new IllegalStateException("未认证用户");
        }
        return auth.getPrincipal().toString();
    }

    /**
     * 导出个人数据
     * GET /api/me/export
     *
     * <p>P2-11：移除了 {@code includeConversations} 参数 —— 它此前只被回显、从未实现，
     * 是典型的「假开关」。对话备份如要做，应连同导入一起作为独立能力。
     */
    @Operation(summary = "导出个人数据（单 JSON）")
    @GetMapping("/export")
    public Result<Map<String, Object>> export() {
        return Result.success(backupService.export(currentUserId()));
    }

    /**
     * 导入个人数据
     * POST /api/me/import
     * Body: {mode:'merge'|'replace', dryRun, force, expectedFingerprint, importId, payload}
     *
     * <p>dryRun 零写库；replace + 指纹不符 + 未 force → HTTP 409（ConflictException）；
     * 同 importId 重复提交返回上次结果（不二次导入）。
     */
    @Operation(summary = "导入个人数据（dryRun 预览 + 原子写入）")
    @PostMapping("/import")
    public Result<Map<String, Object>> importData(@RequestBody Map<String, Object> req) {
        return Result.success(backupService.importData(currentUserId(), req));
    }

    // ── 自持 AI Key（第四批 · 竞品清单 #15）────────────────────────────────
    // 安全边界：Key 以 AES-256-GCM 密文落库（主密钥由 JWT_SECRET 派生）；
    // 对外接口只回显掩码，永不回显完整 Key；baseUrl 强制 https 且拒绝私网地址（防 SSRF）。
    // 清除后回到平台 Key 兜底，行为与 1.51.x 完全一致（功能默认关闭）。

    @Operation(summary = "查询自持 AI Key 设置（Key 只回显掩码）")
    @GetMapping("/ai-key")
    public Result<Map<String, Object>> getAiKey() {
        return Result.success(userAiKeyService.viewOf(currentUserId())
                .map(v -> Map.<String, Object>of("configured", true, "keyMasked", v.keyMasked(),
                        "baseUrl", v.baseUrl(), "model", v.model(), "updatedAt", String.valueOf(v.updatedAt())))
                .orElseGet(() -> Map.of("configured", false)));
    }

    @Operation(summary = "保存自持 AI Key（OpenAI 兼容端点，必须 https）")
    @PutMapping("/ai-key")
    public Result<Map<String, Object>> saveAiKey(@RequestBody Map<String, Object> req) {
        String apiKey = str(req.get("apiKey"));
        String baseUrl = str(req.get("baseUrl"));
        String model = str(req.get("model"));
        userAiKeyService.save(currentUserId(), apiKey, baseUrl, model);
        var v = userAiKeyService.viewOf(currentUserId()).orElseThrow();
        return Result.success(Map.of("configured", true, "keyMasked", v.keyMasked(),
                "baseUrl", v.baseUrl(), "model", v.model()));
    }

    @Operation(summary = "清除自持 AI Key（回到平台 Key 兜底）")
    @DeleteMapping("/ai-key")
    public Result<Map<String, Object>> deleteAiKey() {
        userAiKeyService.delete(currentUserId());
        return Result.success(Map.of("configured", false));
    }

    @Operation(summary = "测试自持 AI Key 连通性（支持未保存的表单值，消耗你自己的额度）")
    @PostMapping("/ai-key/test")
    public Result<Map<String, Object>> testAiKey(
            @RequestBody(required = false) Map<String, Object> req) {
        Map<String, Object> body = req == null ? Map.of() : req;
        try {
            return Result.success(userAiKeyService.testCall(currentUserId(),
                    str(body.get("apiKey")), str(body.get("baseUrl")), str(body.get("model"))));
        } catch (IllegalArgumentException e) {
            return Result.error(400, e.getMessage());
        }
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    // ── 自助注销账号（v1.100.0，合规：隐私政策「数据保留与删除」的可执行入口）──────

    /**
     * 自助注销账号
     * DELETE /api/me/account
     * Body: {password, confirmUsername}
     *
     * <p>三道门槛（全部在服务端核验，前端只是复述）：
     * <ol>
     *   <li>密码核验 —— 防「捡到已登录设备的人」一键毁号；</li>
     *   <li>输入用户名一致 —— 防误触；</li>
     *   <li>管理员名单账号拒绝 —— 管理员是平台运维资产，注销须人工处置。</li>
     * </ol>
     * 删除成功后 {@code users} 行已不存在，{@code TokenVersionCache} 对该 userId 判定
     * USER_ABSENT（fail-closed），此前签发的所有 token 即刻失效。
     */
    @Operation(summary = "自助注销账号（删除全部个人数据，不可恢复）")
    @DeleteMapping("/account")
    public Result<java.util.Map<String, Object>> deleteAccount(@RequestBody Map<String, Object> req) {
        String userId = currentUserId();
        Long id;
        try {
            id = Long.valueOf(userId);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("账号标识异常，请重新登录后再试");
        }
        var user = userRepository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("账号不存在或已注销"));

        String password = str(req.get("password"));
        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException("请输入密码以确认注销");
        }
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            throw new IllegalArgumentException("密码不正确");
        }
        String confirmUsername = str(req.get("confirmUsername"));
        if (confirmUsername == null
                || !confirmUsername.trim().equalsIgnoreCase(user.getUsername())) {
            throw new IllegalArgumentException("输入的用户名与当前账号不一致");
        }
        if (jwtUtil.isAdminUsername(user.getUsername())) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "管理员账号不支持自助注销，如需处置请联系平台邮箱 1181264839@qq.com");
        }

        java.util.Map<String, Object> counts = accountDeletionService.deleteAccount(userId);
        if (tokenVersionCache != null) {
            tokenVersionCache.invalidate(id);
        }
        log.info("账号自助注销完成：userId={} username={}", userId, user.getUsername());
        return Result.success(java.util.Map.of("deleted", true, "counts", counts));
    }

    // ── 自动备份（v1.103.0，缺失功能清单 #11）────────────────────────────

    /** 我的历史自动快照（元信息，最近 7 份）。GET /api/me/auto-backup */
    @Operation(summary = "自动备份历史（元信息，最近 7 份）")
    @GetMapping("/auto-backup")
    public Result<java.util.List<java.util.Map<String, Object>>> autoBackupList() {
        return Result.success(autoBackupService.mySnapshots(currentUserId()));
    }

    /** 下载一份自动快照的 JSON（结构同手动导出，可用「从备份导入」恢复）。GET /api/me/auto-backup/{id} */
    @Operation(summary = "下载自动备份快照 JSON（归属校验，防 IDOR）")
    @GetMapping("/auto-backup/{id}")
    public Result<java.util.Map<String, Object>> autoBackupPayload(
            @org.springframework.web.bind.annotation.PathVariable Long id) {
        String payload = autoBackupService.snapshotPayload(currentUserId(), id);
        if (payload == null) {
            throw new com.example.interview.common.ResourceNotFoundException("备份不存在");
        }
        Object node;
        try {
            node = objectMapper.readValue(payload, Object.class);
        } catch (Exception e) {
            throw new IllegalStateException("备份内容解析失败，请联系管理员");
        }
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> map = (java.util.Map<String, Object>) node;
        return Result.success(map);
    }
}
