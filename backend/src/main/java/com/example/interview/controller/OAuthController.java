package com.example.interview.controller;

import com.example.interview.common.Result;
import com.example.interview.entity.UserEntity;
import com.example.interview.security.JwtUtil;
import com.example.interview.service.GithubOAuthService;
import com.example.interview.util.PerUserRateLimiter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * GitHub OAuth 登录端点（v1.105.x，缺失功能清单 #3）。
 *
 * <p>挂在 {@code /api/auth/**} 下——SecurityConfig 已 permitAll，匿名可达。
 * 未配置 GITHUB_OAUTH_CLIENT_ID/SECRET 时 {@code /github/url} 返回
 * {@code enabled:false}，前端据此隐藏入口，其余端点返回 400。
 *
 * <p>限流：code→token 交换是「拿 code 换登录态」的敏感动作，按 IP
 * 10 次/小时（与注册同量级），防刷与爆破 state。
 */
@RestController
@RequestMapping("/api/auth/oauth")
public class OAuthController {

    @Autowired
    private GithubOAuthService githubOAuthService;

    @Autowired
    private JwtUtil jwtUtil;

    @Value("${app.oauth.exchange-limit-per-hour:10}")
    private int exchangeLimitPerHour;

    /** IP → 次数（1 小时窗口），懒初始化模式与 AuthController.registerLimiter 一致 */
    private volatile PerUserRateLimiter exchangeLimiter;

    private PerUserRateLimiter limiter() {
        PerUserRateLimiter limiter = exchangeLimiter;
        if (limiter == null) {
            synchronized (this) {
                if (exchangeLimiter == null) {
                    exchangeLimiter = new PerUserRateLimiter(exchangeLimitPerHour, 60 * 60 * 1000L);
                }
                limiter = exchangeLimiter;
            }
        }
        return limiter;
    }

    private String clientIp(jakarta.servlet.http.HttpServletRequest request) {
        return com.example.interview.util.ClientIpUtil.resolve(request);
    }

    /**
     * 获取 GitHub 授权跳转地址
     * GET /api/auth/oauth/github/url
     * 返回 {enabled, authorizeUrl?}；未配置时 enabled=false，前端隐藏「GitHub 登录」按钮
     */
    @GetMapping("/github/url")
    public Result<Map<String, Object>> githubUrl() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("enabled", githubOAuthService.enabled());
        if (githubOAuthService.enabled()) {
            data.put("authorizeUrl", githubOAuthService.buildAuthorizeUrl(githubOAuthService.issueState()));
        }
        return Result.success(data);
    }

    /**
     * GitHub 回调换平台登录态
     * POST /api/auth/oauth/github
     * Body: {"code":"...","state":"..."}
     * 返回 {token, username} —— 与 /api/auth/login 的签发方式完全一致
     */
    @PostMapping("/github")
    public Result<Map<String, Object>> githubCallback(@RequestBody Map<String, Object> req,
                                                      jakarta.servlet.http.HttpServletRequest request) {
        if (!githubOAuthService.enabled()) {
            return Result.error(400, "GitHub 登录未配置", java.util.Map.of(
                    "reason", "DISABLED", "hint", "平台当前未开启 GitHub 登录，请使用账号密码登录或注册。"));
        }
        if (!limiter().allow(clientIp(request))) {
            throw new com.example.interview.common.RateLimitExceededException("操作过于频繁，请稍后再试");
        }
        String code = str(req.get("code"));
        String state = str(req.get("state"));
        // 参数门卫：空 code/state 不打 service（state 校验/换码都是远程或敏感操作）
        if (code.isBlank() || state.isBlank()) {
            throw new GithubOAuthService.OAuthExchangeException(
                    "授权参数缺失，请从登录页重新发起 GitHub 登录",
                    GithubOAuthService.OAuthFailReason.STATE_INVALID);
        }
        githubOAuthService.consumeState(state);
        GithubOAuthService.GithubProfile profile = githubOAuthService.exchange(code);
        UserEntity user = githubOAuthService.findOrCreateUser(profile);
        Integer version = user.getTokenVersion();
        String token = jwtUtil.generateToken(String.valueOf(user.getId()), user.getUsername(),
                version == null ? JwtUtil.DEFAULT_TOKEN_VERSION : version);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("token", token);
        data.put("username", user.getUsername());
        return Result.success(data);
    }

    /**
     * 已登录用户绑定 GitHub 账号（M-04）。
     * POST /api/auth/oauth/github/bind  Body: {"code":"...","state":"..."}
     *
     * <p>/api/auth/** 整体 permitAll，因此这里必须显式校验登录态；state 由
     * {@code GET /api/me/oauth/github/bind-url} 签发并与当前 userId 绑定，防串绑/CSRF。
     */
    @PostMapping("/github/bind")
    public Result<Map<String, Object>> bindGithub(@RequestBody Map<String, Object> req) {
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated()
                || auth instanceof org.springframework.security.authentication.AnonymousAuthenticationToken
                || auth.getPrincipal() == null) {
            return Result.error(401, "请先登录后再绑定 GitHub 账号");
        }
        if (!githubOAuthService.enabled()) {
            return Result.error(400, "GitHub 登录未配置");
        }
        String userId = auth.getPrincipal().toString();
        String code = str(req.get("code"));
        String state = str(req.get("state"));
        if (code.isBlank() || state.isBlank()) {
            return Result.error(400, "code/state 缺失，请重新发起绑定");
        }
        githubOAuthService.consumeBindState(state, userId);
        UserEntity user = githubOAuthService.bindCurrentUser(userId, code);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("githubBound", user.getGithubId() != null);
        data.put("username", user.getUsername());
        return Result.success(data);
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }
}
