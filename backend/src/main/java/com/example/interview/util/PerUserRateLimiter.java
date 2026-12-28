package com.example.interview.util;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.Deque;

/**
 * 按用户键的滑动窗口限流器（进程内，无外部依赖）
 *
 * <p>用于对高成本接口（第三方抓取 / AI 生成）做按用户限流，防自动化刷额度。
 * 滑动窗口窗口统计请求数；内置陈旧键清理，防止 {@code Map} 无界增长导致内存泄漏
 * （对齐 AuthController 登录失败计数泄漏的修复经验）。
 *
 * <p>线程安全：单键队列操作在 {@code synchronized} 内完成，避免并发竞态。
 */
public final class PerUserRateLimiter {

    /** 单键在窗口内的请求队列；json-attach：{@code ConcurrentLinkedDeque} 存放时间戳 */
    private static final class Bucket {
        final Deque<Long> hits = new ConcurrentLinkedDeque<>();
        volatile long lastAccess = System.currentTimeMillis();
    }

    private static final int MAX_KEYS = 10_000;

    private final int maxRequests;
    private final long windowMillis;
    /** 达到键数上限后触发的清理阈值倍数（2 倍窗口） */
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public PerUserRateLimiter(int maxRequests, long windowMillis) {
        if (maxRequests <= 0 || windowMillis <= 0) {
            throw new IllegalArgumentException("限流参数必须为正");
        }
        this.maxRequests = maxRequests;
        this.windowMillis = windowMillis;
    }

    /**
     * 尝试放行一次请求。
     *
     * @param key 限流键（如 userId）
     * @return true=放行；false=超过当前窗口配额
     */
    public boolean allow(String key) {
        return allow(key, 1);
    }

    /**
     * 尝试一次性放行 N 次配额（用于「按实际工作量计费」的场景，例如一次请求识别 5 张图）。
     *
     * <p>语义是「要么全部扣减、要么一点不扣」：额度不足时直接返回 false，
     * 不会出现「扣了一半才发现超限」导致用户白白损失配额。
     *
     * @param permits 本次要消耗的配额数，必须为正
     * @return true=放行并已扣减 permits；false=额度不足或参数非法
     */
    public boolean allow(String key, int permits) {
        if (key == null || key.isBlank() || permits <= 0) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (buckets.size() >= MAX_KEYS) {
            evictStale(now);
            // B-10（v1.96.0）：evictStale 只能清掉「2 倍窗口内没再出现」的键。
            // 攻击者（或被 WAF 放行的批量扫描）用大量不同 IP/userId 在窗口内轮换时，
            // 一个都清不掉，Map 会越过 MAX_KEYS 继续无界增长 —— 512MB 的免费实例上
            // 百万级键足以 OOM。这里再按最后访问时间淘汰最老的一批，保证内存有界。
            if (buckets.size() >= MAX_KEYS) {
                evictOldest(MAX_KEYS / 10);
            }
        }
        Bucket bucket = buckets.computeIfAbsent(key, k -> new Bucket());
        synchronized (bucket) {
            bucket.lastAccess = now;
            // 移除窗口已过期的旧请求
            while (!bucket.hits.isEmpty() && now - bucket.hits.peekFirst() > windowMillis) {
                bucket.hits.pollFirst();
            }
            if (bucket.hits.size() + permits > maxRequests) {
                return false;
            }
            for (int i = 0; i < permits; i++) {
                bucket.hits.addLast(now);
            }
            return true;
        }
    }

    /** 配额快照（v1.113.0，M-03 个人配额自助查询）：剩余次数与窗口重置时间。 */
    public record Snapshot(int limit, int remaining, long windowMillis, long resetAt) {
    }

    /**
     * 查询某个键当前窗口的剩余配额与重置时间（只读，不消耗配额）。
     * 匿名/空键返回「满额」快照，避免暴露内部计数。
     */
    public Snapshot snapshot(String key) {
        long now = System.currentTimeMillis();
        if (key == null || key.isBlank()) {
            return new Snapshot(maxRequests, maxRequests, windowMillis, now + windowMillis);
        }
        Bucket bucket = buckets.get(key);
        if (bucket == null) {
            return new Snapshot(maxRequests, maxRequests, windowMillis, now + windowMillis);
        }
        synchronized (bucket) {
            while (!bucket.hits.isEmpty() && now - bucket.hits.peekFirst() > windowMillis) {
                bucket.hits.pollFirst();
            }
            int used = bucket.hits.size();
            long resetAt = bucket.hits.isEmpty() ? now : bucket.hits.peekFirst() + windowMillis;
            return new Snapshot(maxRequests, Math.max(0, maxRequests - used), windowMillis, resetAt);
        }
    }

    /** 清理所有超过 2 倍窗口未触发的陈旧键，防止内存泄漏 */
    private synchronized void evictStale(long now) {
        long staleThreshold = now - windowMillis * 2;
        Iterator<Map.Entry<String, Bucket>> it = buckets.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Bucket> e = it.next();
            if (e.getValue().lastAccess < staleThreshold) {
                it.remove();
            }
        }
    }

    /**
     * 键数达到上限时的兜底淘汰：按 lastAccess 升序移除最老的一批。
     *
     * <p>被移除的键会丢失当前窗口的计数（等价于重置配额），这是有意的取舍：
     * 限流器是防刷的近似手段，内存有界优先于「个别键的计数绝对精确」。
     */
    private synchronized void evictOldest(int count) {
        if (count <= 0 || buckets.isEmpty()) {
            return;
        }
        buckets.entrySet().stream()
                .sorted(java.util.Comparator.comparingLong(e -> e.getValue().lastAccess))
                .limit(count)
                .map(Map.Entry::getKey)
                .toList()
                .forEach(buckets::remove);
    }

    /** 当前键数（诊断/单测用：验证内存有界） */
    int bucketCount() {
        return buckets.size();
    }

    /** 窗口内当前剩余配额（仅用于日志/展示，非精确） */
    public int remaining(String key) {
        Bucket bucket = buckets.get(key);
        if (bucket == null) {
            return maxRequests;
        }
        synchronized (bucket) {
            return Math.max(0, maxRequests - bucket.hits.size());
        }
    }
}