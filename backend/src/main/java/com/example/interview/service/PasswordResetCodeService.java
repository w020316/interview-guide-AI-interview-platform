package com.example.interview.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 密码重置验证码存储（v1.104.0）。
 *
 * <p>进程内存储（单实例部署），带容量上限与自愈清理：
 * <ul>
 *   <li>有效期 10 分钟；</li>
 *   <li>同一账号 60 秒内不可重发（防邮件轰炸）；</li>
 *   <li>验证失败 5 次作废（防爆破 6 位码）；</li>
 *   <li>键数上限 10_000（与 AuthController 的失败计数桶同一教训：不设上限的
 *       「用户不存在也建键」路径是唯一不受限流约束的资源增长面）。</li>
 * </ul>
 */
@Service
public class PasswordResetCodeService {

    /** 验证码有效期（分钟） */
    static final int EXPIRE_MINUTES = 10;
    /** 重发冷却（秒） */
    static final int RESEND_COOLDOWN_SECONDS = 60;
    /** 最大验证失败次数（超过即作废当前码） */
    static final int MAX_VERIFY_ATTEMPTS = 5;
    /** 键数上限 */
    static final int MAX_KEYS = 10_000;

    /** 验证码格式校验（6 位数字） */
    private static final java.util.regex.Pattern CODE_PATTERN = java.util.regex.Pattern.compile("\\d{6}");

    private static final class Entry {
        final String code;
        final long createdAt;
        final long ttlMillis;
        volatile int attempts = 0;

        Entry(String code, long createdAt, long ttlMillis) {
            this.code = code;
            this.createdAt = createdAt;
            this.ttlMillis = ttlMillis;
        }

        boolean expired(long now) {
            return now - createdAt > ttlMillis;
        }
    }

    private final ConcurrentHashMap<String, Entry> store = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    /** 有效期（分钟）：字段默认值保证纯单测（无 Spring 注入）也是 10 分钟 */
    @Value("${app.auth.reset-code-ttl-minutes:10}")
    private int ttlMinutes = 10;

    /** 生成新验证码并写入存储（覆盖旧码），60 秒重发冷却已过返回 true，否则 false */
    public boolean issue(String username) {
        long now = System.currentTimeMillis();
        evictExpired(now);
        if (store.size() >= MAX_KEYS) {
            store.clear();
        }
        Entry prev = store.get(username.toLowerCase());
        if (prev != null && now - prev.createdAt < RESEND_COOLDOWN_SECONDS * 1000L) {
            return false;
        }
        store.put(username.toLowerCase(),
                new Entry(generateCode(), now, ttlMinutes * 60_000L));
        return true;
    }

    /**
     * 校验验证码。
     *
     * @return true = 校验通过（验证码随后作废，调用方直接消费）
     *          false = 不匹配/过期（失败计数 +1，达上限作废）
     */
    public boolean verify(String username, String code) {
        if (code == null || !CODE_PATTERN.matcher(code.trim()).matches()) {
            return false;
        }
        Entry e = store.get(username.toLowerCase());
        if (e == null || e.expired(System.currentTimeMillis())) {
            store.remove(username.toLowerCase());
            return false;
        }
        if (e.attempts >= MAX_VERIFY_ATTEMPTS) {
            store.remove(username.toLowerCase());
            return false;
        }
        if (!e.code.equals(code.trim())) {
            e.attempts++;
            if (e.attempts >= MAX_VERIFY_ATTEMPTS) {
                store.remove(username.toLowerCase());
            }
            return false;
        }
        store.remove(username.toLowerCase());
        return true;
    }

    /** 取当前生效的验证码明文（仅进程内调用方读取用于发信，绝不落日志）；无生效码返回 null */
    public String peek(String username) {
        Entry e = store.get(username.toLowerCase());
        return e == null || e.expired(System.currentTimeMillis()) ? null : e.code;
    }

    /** 测试观察用：当前存储条数 */
    int size() {
        return store.size();
    }

    private String generateCode() {
        return String.format("%06d", random.nextInt(1_000_000));
    }

    private void evictExpired(long now) {
        for (Map.Entry<String, Entry> e : store.entrySet()) {
            if (e.getValue().expired(now)) {
                store.remove(e.getKey());
            }
        }
    }
}
