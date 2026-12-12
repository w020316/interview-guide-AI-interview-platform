package com.example.interview.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 按用户限流器单元测试
 */
class PerUserRateLimiterTest {

    @Test
    @DisplayName("窗口内放行达到配额后拒绝")
    void allow_quota_enforced() {
        PerUserRateLimiter limiter = new PerUserRateLimiter(2, 60_000L);
        assertTrue(limiter.allow("u1"));
        assertTrue(limiter.allow("u1"));
        assertFalse(limiter.allow("u1"));
        // 其他用户不受影响
        assertTrue(limiter.allow("u2"));
    }

    @Test
    @DisplayName("空键/空实现兜底拒绝")
    void allow_blankKey_rejected() {
        PerUserRateLimiter limiter = new PerUserRateLimiter(5, 60_000L);
        assertFalse(limiter.allow(null));
        assertFalse(limiter.allow(""));
    }

    @Test
    @DisplayName("独立用户各自的配额独立")
    void allow_independentPerUser() {
        PerUserRateLimiter limiter = new PerUserRateLimiter(1, 60_000L);
        assertTrue(limiter.allow("alice"));
        assertFalse(limiter.allow("alice"));
        assertTrue(limiter.allow("bob"));
        assertFalse(limiter.allow("bob"));
    }

    @Test
    @DisplayName("按工作量扣配额：额度不足时整批拒绝，不会扣掉一半")
    void allow_withPermits_isAtomic() {
        PerUserRateLimiter limiter = new PerUserRateLimiter(5, 60_000L);
        assertTrue(limiter.allow("u1", 3));
        // 3 + 3 > 5：拒绝，且不消耗剩余 2 份
        assertFalse(limiter.allow("u1", 3));
        // 若上一次拒绝时误扣，这里就会失败
        assertTrue(limiter.allow("u1", 2));
        assertFalse(limiter.allow("u1", 1));
    }

    @Test
    @DisplayName("非法工作量（0 / 负数 / 空键）一律不放行")
    void allow_withInvalidPermits_rejected() {
        PerUserRateLimiter limiter = new PerUserRateLimiter(5, 60_000L);
        assertFalse(limiter.allow("u1", 0));
        assertFalse(limiter.allow("u1", -1));
        assertFalse(limiter.allow(null, 1));
    }

    /**
     * B-10（v1.96.0）：窗口内大量互不相同的新键（典型场景：批量 IP 扫描）会让
     * evictStale 一个都清不掉。此时必须按最老访问淘汰，否则 Map 越过上限无界增长，
     * 免费层 512MB 实例会被 OOM 拖垮。
     */
    @Test
    @DisplayName("键数达到上限后内存有界（不会无界增长）")
    void allow_keyCountStaysBounded() {
        PerUserRateLimiter limiter = new PerUserRateLimiter(5, 60_000L);
        for (int i = 0; i < 12_000; i++) {
            assertTrue(limiter.allow("ip-" + i), "前 12000 个唯一键都应放行");
        }
        // 上限 10000；超过后应淘汰最老的一批而不是继续增长
        assertTrue(limiter.bucketCount() <= 10_000,
                "键数必须保持有界，实际=" + limiter.bucketCount());
    }
}