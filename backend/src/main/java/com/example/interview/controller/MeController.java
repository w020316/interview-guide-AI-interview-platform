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

    @Operation(summary = "测试自持 AI Key 连通性（消耗你自己的额度，不消耗平台额度）")
    @PostMapping("/ai-key/test")
    public Result<Map<String, Object>> testAiKey() {
        return Result.success(userAiKeyService.testCall(currentUserId()));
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
