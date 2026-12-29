package com.example.interview.service;

import com.example.interview.entity.UserEntity;
import com.example.interview.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;

/**
 * GitHub OAuth 登录服务（v1.105.x，缺失功能清单 #3）。
 *
 * <h2>流程（Authorization Code + state）</h2>
 * <ol>
 *   <li>前端 {@code GET /api/auth/oauth/github/url} 拿到 authorize URL（带一次性 state）；</li>
 *   <li>跳转 GitHub 授权页，用户同意后回跳前端 {@code /oauth/github?code&state}；</li>
 *   <li>前端 {@code POST /api/auth/oauth/github} 提交 code+state：service 校验 state
 *       （一次性 + 10 分钟 TTL，防 CSRF/重放）→ 用 code 换 access_token →
 *       拉 {@code /user} 与 {@code /user/emails}（scope=user:email 拿主邮箱）；</li>
 *   <li>find-or-create：github_id 命中 → 登录；email 命中 → 绑定既有账号；
 *       都没有 → 新建账号（用户名取 GitHub login，冲突加随机后缀）。</li>
 * </ol>
 *
 * <h2>边界</h2>
 * <ul>
 *   <li>OAuth 用户的 password_hash 存「随机串的 BCrypt」——用户不可能知道该随机串，
 *       密码登录天然不可用；忘记密码链路也不会泄露它；</li>
 *   <li>封禁用户 OAuth 登录同样拒绝（与密码登录同一名单）；</li>
 *   <li>client_id/secret 未配置时 {@link #enabled()} 为 false，前端隐藏入口。</li>
 * </ul>
 */
@Service
public class GithubOAuthService {

    private static final Logger log = LoggerFactory.getLogger(GithubOAuthService.class);
    private static final long STATE_TTL_MS = 10 * 60 * 1000L;
    private static final int USERNAME_MAX = 64;

    /** GitHub 返回的用户信息 */
    public record GithubProfile(String githubId, String login, String email) {}

    /** 换 token / 拉用户信息失败（网络、code 无效、配置错误） */
    /** OAuth 失败分类（前端回调页据此区分取消/过期/冲突等场景并给出对应操作指引） */
    public enum OAuthFailReason {
        CANCELLED, STATE_EXPIRED, STATE_INVALID, ACCOUNT_CONFLICT, CODE_INVALID, DISABLED, UPSTREAM_ERROR
    }

    public static class OAuthExchangeException extends RuntimeException {
        private final OAuthFailReason reason;

        public OAuthExchangeException(String message) {
            this(message, inferReason(message));
        }

        public OAuthExchangeException(String message, OAuthFailReason reason) {
            super(message);
            this.reason = reason == null ? OAuthFailReason.UPSTREAM_ERROR : reason;
        }

        public OAuthFailReason getReason() {
            return reason;
        }

        public String hint() {
            return switch (reason) {
                case CANCELLED -> "你在 GitHub 页面取消了授权，没有授予任何权限。可以重新发起 GitHub 登录，或改用账号密码登录。";
                case STATE_EXPIRED -> "授权状态已超过 10 分钟有效期。请回到登录页重新点击「使用 GitHub 登录」，不要在旧授权页停留过久。";
                case STATE_INVALID -> "授权状态无效或已被使用（例如刷新了回调页、重复打开同一链接）。请从登录页重新发起一次 GitHub 登录。";
                case ACCOUNT_CONFLICT -> "该 GitHub 账号或邮箱已关联其他平台账号。请先用原方式（账号密码）登录，在「个人中心 → 第三方账号绑定」解绑/调整，或联系管理员协助合并。";
                case CODE_INVALID -> "授权码无效或已被使用（授权码只能用一次且很快过期）。请重新从登录页发起 GitHub 登录。";
                case DISABLED -> "平台当前未开启 GitHub 登录，请直接使用账号密码登录或注册。";
                case UPSTREAM_ERROR -> "GitHub 服务或网络暂时波动，请稍后重试；若多次失败可使用账号密码登录并联系客服。";
            };
        }

        private static OAuthFailReason inferReason(String msg) {
            String m = msg == null ? "" : msg;
            if (m.contains("未配置")) return OAuthFailReason.DISABLED;
            if (m.contains("state") || m.contains("绑定请求")) {
                return m.contains("过期") ? OAuthFailReason.STATE_EXPIRED : OAuthFailReason.STATE_INVALID;
            }
            if (m.contains("已绑定") || m.contains("绑定其他") || m.contains("冲突") || m.contains("用户名分配")) {
                return OAuthFailReason.ACCOUNT_CONFLICT;
            }
            if (m.contains("授权码") || m.contains("code") || m.contains("授权失败")) {
                return OAuthFailReason.CODE_INVALID;
            }
            return OAuthFailReason.UPSTREAM_ERROR;
        }
    }

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final java.net.http.HttpClient httpClient;
    private final String clientId;
    private final String clientSecret;
    private final String redirectUri;
    private final boolean enabled;
    /** 一次性 state → 签发时间戳（10 分钟 TTL，用后即焚） */
    private final Map<String, Long> pendingStates = new ConcurrentHashMap<>();
    /** 绑定流程的一次性 state → {userId, issuedAt}（与登录 state 隔离，防跨流程重放） */
    private final Map<String, String[]> pendingBindStates = new ConcurrentHashMap<>();

    public GithubOAuthService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            @Value("${app.oauth.github-client-id:${GITHUB_OAUTH_CLIENT_ID:}}") String clientId,
            @Value("${app.oauth.github-client-secret:${GITHUB_OAUTH_CLIENT_SECRET:}}") String clientSecret,
            @Value("${app.oauth.github-redirect-uri:${GITHUB_OAUTH_REDIRECT_URI:}}") String redirectUri) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.httpClient = java.net.http.HttpClient.newBuilder()
                .connectTimeout(java.time.Duration.ofSeconds(10))
                .build();
        this.clientId = clientId == null ? "" : clientId.trim();
        this.clientSecret = clientSecret == null ? "" : clientSecret.trim();
        this.redirectUri = redirectUri == null ? "" : redirectUri.trim();
        this.enabled = !this.clientId.isEmpty() && !this.clientSecret.isEmpty();
        if (!enabled) {
            log.info("GITHUB_OAUTH_CLIENT_ID/SECRET 未配置：GitHub 登录入口关闭（不影响账号密码登录）");
        }
    }

    public boolean enabled() {
        return enabled;
    }

    /** 签发一次性 state（顺带清理过期项，防止 Map 无界增长） */
    public String issueState() {
        pendingStates.values().removeIf(ts -> System.currentTimeMillis() - ts > STATE_TTL_MS);
        String state = UUID.randomUUID().toString().replace("-", "");
        pendingStates.put(state, System.currentTimeMillis());
        return state;
    }

    public String buildAuthorizeUrl(String state) {
        StringBuilder url = new StringBuilder("https://github.com/login/oauth/authorize")
                .append("?client_id=").append(urlEncode(clientId))
                .append("&scope=").append(urlEncode("read:user user:email"))
                .append("&state=").append(urlEncode(state))
                .append("&prompt=consent");
        if (!redirectUri.isEmpty()) {
            url.append("&redirect_uri=").append(urlEncode(redirectUri));
        }
        return url.toString();
    }

    /** 校验并消费 state：不存在/过期/重复使用一律拒绝（防 CSRF 与重放） */
    public void consumeState(String state) {
        if (state == null || state.isBlank()) {
            throw new OAuthExchangeException("state 缺失");
        }
        Long issuedAt = pendingStates.remove(state);
        if (issuedAt == null) {
            throw new OAuthExchangeException("state 无效或已使用");
        }
        if (System.currentTimeMillis() - issuedAt > STATE_TTL_MS) {
            throw new OAuthExchangeException("state 已过期，请重新发起登录");
        }
    }

    /** 签发「已登录用户绑定 GitHub」专用 state（10 分钟 TTL，用后即焚） */
    public String issueBindState(String userId) {
        pendingBindStates.values().removeIf(v -> System.currentTimeMillis() - Long.parseLong(v[1]) > STATE_TTL_MS);
        String state = UUID.randomUUID().toString().replace("-", "");
        pendingBindStates.put(state, new String[]{userId, String.valueOf(System.currentTimeMillis())});
        return state;
    }

    /** 校验并消费绑定 state；必须属于当前登录用户，防 CSRF 与账号串绑 */
    public void consumeBindState(String state, String userId) {
        if (state == null || state.isBlank()) {
            throw new OAuthExchangeException("state 缺失");
        }
        String[] entry = pendingBindStates.remove(state);
        if (entry == null || !entry[0].equals(userId)) {
            throw new OAuthExchangeException("绑定请求无效或已过期，请重新发起");
        }
        if (System.currentTimeMillis() - Long.parseLong(entry[1]) > STATE_TTL_MS) {
            throw new OAuthExchangeException("绑定请求已过期，请重新发起");
        }
    }

    /** 把 GitHub 账号绑定到当前已登录用户（检查 githubId 未被他人占用） */
    @Transactional
    public UserEntity bindCurrentUser(String userId, String code) {
        GithubProfile profile = exchange(code);
        var byGithub = userRepository.findByGithubId(profile.githubId());
        if (byGithub.isPresent() && !String.valueOf(byGithub.get().getId()).equals(userId)) {
            throw new OAuthExchangeException("该 GitHub 账号已绑定其他用户");
        }
        UserEntity user = userRepository.findById(Long.valueOf(userId))
                .orElseThrow(() -> new OAuthExchangeException("用户不存在"));
        user.setGithubId(profile.githubId());
        if (profile.email() != null && !profile.email().isBlank()
                && (user.getEmail() == null || user.getEmail().isBlank())) {
            user.setEmail(profile.email());
            user.setEmailVerified(true);
        }
        return userRepository.save(user);
    }

    /** 解绑 GitHub：OAuth-only 账号必须先设置密码，避免把自己锁在门外 */
    @Transactional
    public void unbindCurrentUser(String userId) {
        UserEntity user = userRepository.findById(Long.valueOf(userId))
                .orElseThrow(() -> new OAuthExchangeException("用户不存在"));
        if (Boolean.TRUE.equals(user.getGithubOnly())) {
            throw new com.example.interview.common.BusinessException(400,
                    "该账号仅通过 GitHub 登录，请先在「修改密码」中设置密码后再解绑");
        }
        user.setGithubId(null);
        user.setGithubOnly(false);
        userRepository.save(user);
    }

    /**
     * code 换 access_token 并拉取用户资料。
     *
     * @param code GitHub 回跳携带的授权码（一次性，10 分钟有效）
     */
    public GithubProfile exchange(String code) {
        if (!enabled) {
            throw new OAuthExchangeException("GitHub 登录未配置");
        }
        if (code == null || code.isBlank()) {
            throw new OAuthExchangeException("code 缺失");
        }
        String token = exchangeAccessToken(code);
        Map<String, Object> user = getJsonObject("https://api.github.com/user",
                "Bearer " + token, "获取 GitHub 用户信息失败");
        String githubId = String.valueOf(user.get("id"));
        String login = user.get("login") == null ? "" : String.valueOf(user.get("login"));
        if (githubId.isBlank() || "null".equals(githubId) || login.isBlank()) {
            throw new OAuthExchangeException("GitHub 用户信息不完整");
        }
        String email = user.get("email") == null ? null : String.valueOf(user.get("email"));
        if (email == null || email.isBlank()) {
            // GitHub 档案邮箱可为空：scope=user:email 允许读主邮箱列表
            List<Map<String, Object>> emails = getJsonList("https://api.github.com/user/emails",
                    "Bearer " + token, "获取 GitHub 邮箱失败");
            email = emails.stream()
                    .filter(e -> Boolean.TRUE.equals(e.get("primary")) && Boolean.TRUE.equals(e.get("verified")))
                    .map(e -> String.valueOf(e.get("email")))
                    .findFirst()
                    .orElse(null);
        }
        return new GithubProfile(githubId, login, email);
    }

    /**
     * find-or-create：githubId 命中 → 返回；email 命中 → 绑定既有账号；
     * 都没有 → 新建（用户名取 login，冲突加短随机后缀）。
     */
    @Transactional
    public UserEntity findOrCreateUser(GithubProfile profile) {
        var existing = userRepository.findByGithubId(profile.githubId());
        if (existing.isPresent()) {
            return checkBanned(existing.get());
        }
        // 邮箱绑定：同一邮箱的本地账号直接关联（必须未绑过其他 GitHub 号，防抢占）
        if (profile.email() != null && !profile.email().isBlank()) {
            var byEmail = userRepository.findByEmail(profile.email());
            if (byEmail.isPresent()) {
                UserEntity user = byEmail.get();
                if (user.getGithubId() != null && !profile.githubId().equals(user.getGithubId())) {
                    throw new OAuthExchangeException("该邮箱已绑定其他 GitHub 账号");
                }
                user.setGithubId(profile.githubId());
                // GitHub 主邮箱经过平台核验（见 exchange 的 primary && verified 判据）
                if (profile.email() != null && !profile.email().isBlank()) {
                    user.setEmailVerified(true);
                }
                return checkBanned(userRepository.save(user));
            }
        }
        // 新建账号
        String username = uniqueUsername(profile.login());
        String email = profile.email();
        if (email != null && userRepository.existsByEmail(email)) {
            email = null; // 极小概率并发冲突：放弃邮箱落库，账号本身仍可用
        }
        UserEntity user = UserEntity.builder()
                .username(username)
                // 随机串的 BCrypt：任何已知密码都校验不过 → OAuth 账号没有可用密码
                .passwordHash(passwordEncoder.encode(UUID.randomUUID().toString()))
                .email(email)
                .emailVerified(email != null && !email.isBlank())
                .githubId(profile.githubId())
                // OAuth 新建账号无可用密码，解绑前必须先设置密码（M-04）
                .githubOnly(true)
                .build();
        UserEntity saved = userRepository.save(user);
        log.info("GitHub OAuth 新建账号 userId={} username={} githubId={}", saved.getId(), username, profile.githubId());
        return saved;
    }

    private UserEntity checkBanned(UserEntity user) {
        if (Boolean.TRUE.equals(user.getBanned())) {
            throw new org.springframework.security.access.AccessDeniedException("账号已被封禁，如有疑问请联系平台邮箱 1181264839@qq.com");
        }
        return user;
    }

    /** login 直接可用则用，否则加 6 位短随机后缀（长度钳到 64） */
    private String uniqueUsername(String login) {
        String base = login.replaceAll("[^a-zA-Z0-9_-]", "").toLowerCase();
        if (base.isBlank()) {
            base = "gh-user";
        }
        if (base.length() > USERNAME_MAX - 7) {
            base = base.substring(0, USERNAME_MAX - 7);
        }
        if (!userRepository.existsByUsername(base)) {
            return base;
        }
        for (int attempt = 0; attempt < 5; attempt++) {
            String candidate = base + "-" + UUID.randomUUID().toString().substring(0, 6);
            if (!userRepository.existsByUsername(candidate)) {
                return candidate;
            }
        }
        throw new OAuthExchangeException("用户名分配失败，请重试");
    }

    private String exchangeAccessToken(String code) {
        String form = "client_id=" + urlEncode(clientId)
                + "&client_secret=" + urlEncode(clientSecret)
                + "&code=" + urlEncode(code);
        if (!redirectUri.isEmpty()) {
            form += "&redirect_uri=" + urlEncode(redirectUri);
        }
        try {
            java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create("https://github.com/login/oauth/access_token"))
                    .timeout(java.time.Duration.ofSeconds(15))
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(form))
                    .build();
            java.net.http.HttpResponse<String> resp =
                    httpClient.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("GitHub access_token 交换失败 HTTP {}", resp.statusCode());
                throw new OAuthExchangeException("GitHub 授权失败，请重试");
            }
            var root = new com.fasterxml.jackson.databind.ObjectMapper().readTree(resp.body());
            if (root.has("error") || !root.has("access_token")) {
                throw new OAuthExchangeException("GitHub 授权码无效或已过期");
            }
            return root.get("access_token").asText();
        } catch (OAuthExchangeException e) {
            throw e;
        } catch (java.io.IOException e) {
            log.warn("GitHub access_token 交换网络异常");
            throw new OAuthExchangeException("网络异常，请稍后重试");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OAuthExchangeException("请求被中断，请重试");
        }
    }

    private Map<String, Object> getJsonObject(String url, String auth, String errorMessage) {
        try {
            java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(url))
                    .timeout(java.time.Duration.ofSeconds(15))
                    .header("Authorization", auth)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "OfferGo")
                    .GET()
                    .build();
            java.net.http.HttpResponse<String> resp =
                    httpClient.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("GitHub API 调用失败 {} HTTP {}", url, resp.statusCode());
                throw new OAuthExchangeException(errorMessage);
            }
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(resp.body(), new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
        } catch (OAuthExchangeException e) {
            throw e;
        } catch (java.io.IOException e) {
            log.warn("GitHub API 网络异常 {}", url);
            throw new OAuthExchangeException(errorMessage);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OAuthExchangeException(errorMessage);
        }
    }

    private java.util.List<Map<String, Object>> getJsonList(String url, String auth, String errorMessage) {
        try {
            java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(url))
                    .timeout(java.time.Duration.ofSeconds(15))
                    .header("Authorization", auth)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "OfferGo")
                    .GET()
                    .build();
            java.net.http.HttpResponse<String> resp =
                    httpClient.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("GitHub API 调用失败 {} HTTP {}", url, resp.statusCode());
                return java.util.List.of();
            }
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .readValue(resp.body(), new com.fasterxml.jackson.core.type.TypeReference<java.util.List<Map<String, Object>>>() {});
        } catch (java.io.IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return java.util.List.of();
        }
    }

    private static String urlEncode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8);
    }
}
