package com.example.interview.service;

import com.example.interview.common.UserKeyCipher;
import com.example.interview.entity.UserAiSettingEntity;
import com.example.interview.repository.UserAiSettingRepository;
import com.example.interview.util.SsrUrlValidator;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.net.URI;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

/**
 * 用户自持 AI Key 的存储 / 校验 / 掩码（第四批 · 竞品清单 #15）。
 *
 * <p><b>安全边界</b>：
 * <ul>
 *   <li>密文落库（AES-256-GCM，主密钥由 JWT_SECRET 派生），明文只在解密瞬间存在于内存；</li>
 *   <li>对外接口只回显**掩码**（前 2 + 后 4 位），永不回显完整 Key；</li>
 *   <li>baseUrl 强制 https 且拒绝私网/保留/回环地址 —— 防 SSRF（用户提供的 URL
 *       会被后端发起请求，不做校验等于开放内网探测）。</li>
 * </ul>
 */
@Slf4j
@Service
public class UserAiKeyService {

    /** 自持 Key 的最小长度（sk- 前缀的 OpenAI 兼容 Key 实际都在 40+） */
    public static final int MIN_KEY_LEN = 20;
    private static final int MAX_KEY_LEN = 300;

    private final UserAiSettingRepository repository;
    private final UserKeyCipher cipher;

    @Autowired
    public UserAiKeyService(UserAiSettingRepository repository, UserKeyCipher cipher) {
        this.repository = repository;
        this.cipher = cipher;
    }

    /**
     * 解密后的完整配置；**未配置**返回 empty。
     *
     * <p>⚠️ v1.66.1（R10-F03）：**解密失败不再返回 empty**。此前解密失败按「未配置」处理 →
     * 上层 {@code SelfKeyAwareChatModel} 判定为「用户没有自持 Key」→ **静默回落平台链**，
     * 于是用户以为在用自己的 Key，实际每轮都在消耗平台额度，且**配置坏了永远不会被告知**。
     * 这与该功能的设计约定（「自持 Key 失败必须明确 503，不回落平台链」）直接冲突。
     * 现在改为抛 {@link com.example.interview.common.BusinessException}，
     * 由上层原样透出 503 文案，提示用户重新保存 Key。
     *
     * <p>「未配置」（无记录）与「配置损坏」（有记录但解不开）是**两种不同事实**，必须区分。
     */
    public Optional<Setting> settingOf(String userId) {
        return repository.findById(userId).map(e -> {
            try {
                return new Setting(cipher.decrypt(e.getApiKeyCipher()),
                        e.getBaseUrl(), e.getModel());
            } catch (Exception ex) {
                // 主密钥变更/密文损坏：明确报错，绝不静默回落平台链
                log.error("用户自持 AI Key 解密失败（将明确报错，不回落平台链）userId={}", userId);
                throw new com.example.interview.common.BusinessException(
                        "自持 AI Key 解密失败（可能是服务端密钥已更换），请到「个人中心 → AI 设置」重新保存一次 Key", ex);
            }
        });
    }

    /** 掩码视图（对外接口用，永不回显完整 Key）；未配置返回 configured=false */
    public Optional<View> viewOf(String userId) {
        Optional<UserAiSettingEntity> e = repository.findById(userId);
        if (e.isEmpty()) {
            return Optional.empty();
        }
        UserAiSettingEntity s = e.get();
        String masked;
        try {
            masked = mask(cipher.decrypt(s.getApiKeyCipher()));
        } catch (Exception ex) {
            masked = "（密文损坏，请重新设置）";
        }
        return Optional.of(new View(true, masked, s.getBaseUrl(), s.getModel(),
                s.getUpdatedAt() == null ? null : s.getUpdatedAt().toString()));
    }

    /** 保存（新增或更新）。校验失败抛 IllegalArgumentException → HTTP 400 */
    public void save(String userId, String apiKey, String baseUrl, String model) {
        String err = validate(apiKey, baseUrl, model);
        if (err != null) {
            throw new IllegalArgumentException(err);
        }
        UserAiSettingEntity e = repository.findById(userId)
                .orElseGet(() -> UserAiSettingEntity.builder().userId(userId).build());
        e.setApiKeyCipher(cipher.encrypt(apiKey.trim()));
        e.setBaseUrl(baseUrl.trim());
        e.setModel(model.trim());
        e.setUpdatedAt(LocalDateTime.now());
        repository.save(e);
        log.info("用户自持 AI Key 已更新 userId={} baseUrl={} model={}", userId, baseUrl.trim(), model.trim());
    }

    /** 删除（清除后回到平台 Key 兜底） */
    public void delete(String userId) {
        repository.deleteById(userId);
    }

    /** 保存前校验；返回 null 表示通过 */
    public static String validate(String apiKey, String baseUrl, String model) {
        if (apiKey == null || apiKey.trim().length() < MIN_KEY_LEN) {
            return "apiKey 至少 " + MIN_KEY_LEN + " 个字符";
        }
        if (apiKey.trim().length() > MAX_KEY_LEN) {
            return "apiKey 过长（最多 " + MAX_KEY_LEN + " 个字符）";
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            return "baseUrl 不能为空";
        }
        String b = baseUrl.trim();
        if (!b.startsWith("https://")) {
            return "baseUrl 必须以 https:// 开头";
        }
        try {
            URI uri = URI.create(b);
            InetAddress addr = InetAddress.getByName(uri.getHost());
            if (addr.isSiteLocalAddress() || addr.isLoopbackAddress()
                    || addr.isAnyLocalAddress() || addr.isLinkLocalAddress()) {
                return "baseUrl 不允许指向内网/保留地址";
            }
        } catch (Exception e) {
            return "baseUrl 无法解析有效主机";
        }
        // B-06：上面的基础判定弱于 SsrUrlValidator——未拦 CGNAT 100.64.0.0/10、阿里云元数据
        // 100.100.100.200、IPv6 ULA fc00::/7，且 getByName 只解析首个 IP（多 A 记录可绕过）。
        // 复用统一校验器覆盖上述网段并校验全部解析 IP。文案沿用「不允许指向内网/保留地址」，
        // 以兼容既有测试与前端提示。
        if (!SsrUrlValidator.validate(b).ok) {
            return "baseUrl 不允许指向内网/保留地址";
        }
        if (model == null || model.isBlank()) {
            return "model 不能为空";
        }
        return null;
    }

    /** 掩码：前 2 + 后 4 位，中间以 *** 代替；过短一律 *** */
    public static String mask(String key) {
        if (key == null || key.length() < 8) {
            return "***";
        }
        return key.substring(0, 2) + "***" + key.substring(key.length() - 4);
    }

    /**
     * 连通性测试：用用户自持配置发一个最小请求（消耗其自身额度，不消耗平台额度）。
     * 无论成功失败都返回结构化结果（不抛异常），由前端直接展示。
     */
    public Map<String, Object> testCall(String userId) {
        return testCall(userId, null, null, null);
    }

    /**
     * 测试自持 Key 连通性：支持直接测试表单里尚未保存的值。
     * apiKey 留空且已保存过配置时复用已保存的 Key，方便只改模型/BaseUrl 后测试。
     */
    public Map<String, Object> testCall(String userId, String apiKey, String baseUrl, String modelName) {
        Setting saved = settingOf(userId).orElse(null);
        String key = (apiKey == null || apiKey.isBlank()) ? (saved != null ? saved.apiKey() : null) : apiKey.trim();
        String url = (baseUrl == null || baseUrl.isBlank()) ? (saved != null ? saved.baseUrl() : null) : baseUrl.trim();
        String mdl = (modelName == null || modelName.isBlank()) ? (saved != null ? saved.model() : null) : modelName.trim();
        if (key == null || url == null || mdl == null) {
            throw new IllegalArgumentException("请先完整填写 Base URL、模型名称和 API Key 后再测试连接");
        }
        String err = validate(key, url, mdl);
        if (err != null) {
            return Map.of("ok", false, "latencyMs", 0L, "message", err);
        }
        Setting s = new Setting(key, url, mdl);
        long t0 = System.currentTimeMillis();
        try {
            // R10-F01：必须带超时。连通性测试打的是用户填写的任意公网地址，
            // 无超时时「能建连但永不响应」的地址会让该请求永久挂起（并占用请求线程）。
            // Spring AI 2.0：超时与「最多重试 1 次」由 AiRestClients 在官方 SDK 的 ClientOptions 上设置，
            // 避免「测试连接」按钮被默认重试拖成分钟级。
            var model = org.springframework.ai.openai.OpenAiChatModel.builder()
                    .openAiClient(com.example.interview.util.AiRestClients.openAiClient(
                            com.example.interview.util.AiRestClients.versionedBaseUrl(s.baseUrl()), s.apiKey()))
                    // P0（2026-12-12）：配对注入 async client——当前仅用 call()，但保持
                    // 「凡 openAiClient 必配对 openAiClientAsync」的规则，防止未来改动踩坑
                    .openAiClientAsync(com.example.interview.util.AiRestClients.openAiClientAsync(
                            com.example.interview.util.AiRestClients.versionedBaseUrl(s.baseUrl()), s.apiKey()))
                    .options(org.springframework.ai.openai.OpenAiChatOptions.builder()
                            .model(s.model()).maxTokens(20).apiKey(() -> s.apiKey()).build())
                    .build();
            var gen = model.call(new org.springframework.ai.chat.prompt.Prompt("请回复：OK"))
                    .getResult().getOutput();
            String reply = gen.getText() == null ? "" : gen.getText().trim();
            return Map.of("ok", true, "latencyMs", System.currentTimeMillis() - t0,
                    "reply", reply.length() > 60 ? reply.substring(0, 60) : reply);
        } catch (Exception e) {
            String msg = String.valueOf(e.getMessage() == null ? e : e.getMessage());
            String friendly = friendlyTestError(msg);
            return Map.of("ok", false, "latencyMs", System.currentTimeMillis() - t0,
                    "message", friendly.length() > 200 ? friendly.substring(0, 200) : friendly);
        }
    }

    /** 把上游英文/HTTP 异常翻译成用户能直接据此修改配置的中文原因。 */
    static String friendlyTestError(String raw) {
        String m = raw == null ? "" : raw;
        String lower = m.toLowerCase(java.util.Locale.ROOT);
        if (m.contains("401") || lower.contains("invalid_api_key") || lower.contains("unauthorized")) {
            return "API Key 无效或鉴权失败（401），请检查 Key 是否复制完整、是否属于该 Base URL 对应的服务商";
        }
        if (m.contains("403") || lower.contains("forbidden")) {
            return "无权访问该模型或额度受限（403），请确认 Key 权限与模型名称";
        }
        if (m.contains("404") || lower.contains("model not found")) {
            return "接口或模型不存在（404），请检查 Base URL（通常以 /v1 或 /paas/v4 结尾）与模型名称拼写";
        }
        if (m.contains("429") || lower.contains("rate limit")) {
            return "触发上游限流或账户额度不足（429），请稍后再试或检查 Key 所属账户余额";
        }
        if (lower.contains("timeout") || lower.contains("timed out")) {
            return "连接上游模型超时，请检查 Base URL 是否公网可达或稍后重试";
        }
        if (lower.contains("connection") && (lower.contains("refused") || lower.contains("reset") || lower.contains("failed"))) {
            return "无法连接该 Base URL，请检查域名与路径是否正确";
        }
        return m;
    }

    /** 解密后的自持配置（供 AI 路由使用） */
    public record Setting(String apiKey, String baseUrl, String model) {}

    /** 对外掩码视图 */
    public record View(boolean configured, String keyMasked, String baseUrl, String model, String updatedAt) {}
}
