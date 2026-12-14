package com.example.interview.service.job;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 招聘数据源健康登记表（v1.38.0）
 *
 * <p><b>为什么需要它</b>：刷新流程此前只把失败写进日志——{@code log.warn("平台 X 岗位拉取失败")}。
 * 单实例部署时没人盯日志，某个数据源被上游停用、或网络不可达之后，
 * 运营侧唯一能观察到的信号是「岗位总数慢慢变少」，完全无法定位是哪个源出了问题。
 * 本组件把每次拉取的结果（成败 / 条数 / 耗时 / 错误摘要 / 时间）留在内存里，
 * 供管理后台的「数据源」视图与总览告警横幅读取。
 *
 * <p><b>设计取舍</b>：
 * <ul>
 *   <li>只保留「最近一次 + 连续失败次数」，不存历史序列：告警只需要回答
 *       「这个源现在还正常吗」。存历史会带来无界增长和过期清理问题，收益不匹配。</li>
 *   <li>内存态、随实例重启清空：与 {@code UserBanRegistry} 一致——重启后第一轮刷新
 *       就会重建全部状态，不值得持久化。</li>
 *   <li>失败必须留下**可读的错误摘要**而不只是一个布尔值：区分「HTTP 403 被反爬」
 *       与「连接超时」才能给出正确的处置建议（换源 vs 查网络）。</li>
 *   <li>单条错误串裁剪到 200 字：上游可能返回整页 HTML 错误页，直接塞进后台会把界面撑爆。</li>
 * </ul>
 */
@Component
public class JobSourceHealthRegistry {

    /** 错误摘要长度上限 */
    private static final int ERROR_MAX_LEN = 200;

    /**
     * 单个数据源的健康快照。
     *
     * @param platform             数据源展示名
     * @param lastAttemptAt        最近一次尝试拉取的时间（成功或失败都会更新）
     * @param lastSuccessAt        最近一次成功拉取的时间（从未成功为 null）
     * @param healthy              最近一次是否成功
     * @param lastCount            最近一次成功拉取的岗位条数
     * @param lastElapsedMs        最近一次拉取耗时（毫秒）
     * @param lastError            最近一次失败的错误摘要（成功时为 null）
     * @param consecutiveFailures  连续失败次数（成功即清零）
     */
    public record Health(
            String platform,
            LocalDateTime lastAttemptAt,
            LocalDateTime lastSuccessAt,
            boolean healthy,
            int lastCount,
            long lastElapsedMs,
            String lastError,
            int consecutiveFailures
    ) {
    }

    private final Map<String, Health> health = new ConcurrentHashMap<>();

    /**
     * 连续失败达到该次数后「自动停用」（熔断）。
     *
     * <p><b>为什么需要熔断</b>：v1.38.0 只把失败登记下来用于展示，调度层仍然每轮照常重试。
     * 线上实测电鸭社区 {@code svc.eleduck.com} 从 Render 出口稳定返回 Connection refused，
     * 于是一个已经挂死的源每 6 小时被打一次、每次都失败，日志与告警长期噪声化，
     * 运维无法从「一直在报错」里看出真正新挂的源。
     *
     * <p>取值 3：一个源连续三轮（默认 6h/轮，约 18h）都拉不到，就不是网络抖动了。
     */
    public static final int AUTO_DISABLE_AFTER_FAILURES = 3;

    /** 熔断冷却时长：期间完全跳过拉取，到期后半开放行一次探测 */
    public static final long COOLDOWN_MS = 6 * 3600 * 1000L;

    /**
     * 「隔离」阈值：距上次成功超过该时长且仍在连续失败，就把该源的存量岗位下架。
     *
     * <p>与熔断的区别：熔断只停止**请求**，不影响用户看到的列表；隔离是**数据处理**——
     * 72 小时没有成功过一次的源，其岗位已经无法确认仍在招聘，继续以「有效」展示属于误导。
     * 下架可恢复：该源一旦重新拉取成功，upsert 会把抓到的岗位重新置为 active。
     */
    public static final long QUARANTINE_AFTER_MS = 72 * 3600 * 1000L;

    /** 平台名 → 熔断解禁时间戳（毫秒） */
    private final Map<String, Long> circuitUntil = new ConcurrentHashMap<>();

    /** 已被隔离（存量岗位已下架）的平台名 */
    private final java.util.Set<String> quarantined = ConcurrentHashMap.newKeySet();

    /** 登记一次成功拉取 */
    public void recordSuccess(String platform, int count, long elapsedMs) {
        if (platform == null) return;
        LocalDateTime now = LocalDateTime.now();
        health.put(platform, new Health(platform, now, now, true, count, elapsedMs, null, 0));
        // 成功即解除熔断与隔离：下一轮恢复正常拉取，被下架的岗位由 upsert 自然复活
        circuitUntil.remove(platform);
        quarantined.remove(platform);
    }

    /**
     * 登记一次失败。
     *
     * <p>失败**不会**覆盖 {@code lastSuccessAt}——管理后台据此区分
     * 「刚挂（之前一直好）」与「从来没通过（配置就有问题）」。
     */
    public void recordFailure(String platform, String error, long elapsedMs) {
        if (platform == null) return;
        health.compute(platform, (k, prev) -> new Health(
                platform,
                LocalDateTime.now(),
                prev == null ? null : prev.lastSuccessAt(),
                false,
                0,
                elapsedMs,
                clip(error),
                prev == null ? 1 : prev.consecutiveFailures() + 1));
        Health h = health.get(platform);
        if (h != null && h.consecutiveFailures() >= AUTO_DISABLE_AFTER_FAILURES) {
            circuitUntil.put(platform, System.currentTimeMillis() + COOLDOWN_MS);
        }
    }

    /**
     * 该数据源是否处于熔断冷却期（应跳过本轮拉取）。
     *
     * <p>冷却到期后自动放行一次探测（半开）：成功即恢复；再次失败会重新计数并立刻再次熔断。
     */
    public boolean isCircuitOpen(String platform) {
        if (platform == null) return false;
        Long until = circuitUntil.get(platform);
        if (until == null) return false;
        if (System.currentTimeMillis() >= until) {
            circuitUntil.remove(platform);
            return false;
        }
        return true;
    }

    /** 熔断剩余冷却时长（毫秒）；未熔断返回 0。供管理后台展示「多久后自动重试」 */
    public long circuitRemainingMs(String platform) {
        if (!isCircuitOpen(platform)) return 0L;
        Long until = circuitUntil.get(platform);
        return until == null ? 0L : Math.max(0L, until - System.currentTimeMillis());
    }

    /** 该源是否已因连续失败被标记为「自动停用」（冷却到期前也保持该展示，直到一次成功） */
    public boolean isAutoDisabled(String platform) {
        Health h = get(platform);
        return h != null && !h.healthy() && h.consecutiveFailures() >= AUTO_DISABLE_AFTER_FAILURES;
    }

    /**
     * 是否应当隔离（下架存量岗位）。
     *
     * <p>条件：连续失败 ≥ {@link #AUTO_DISABLE_AFTER_FAILURES}，且
     * 「从未成功过」或「距上次成功 ≥ {@link #QUARANTINE_AFTER_MS}」。
     * 已隔离的不再重复判定（避免每轮都执行一次 UPDATE）。
     */
    public boolean shouldQuarantine(String platform) {
        if (platform == null || quarantined.contains(platform)) return false;
        Health h = health.get(platform);
        if (h == null || h.healthy() || h.consecutiveFailures() < AUTO_DISABLE_AFTER_FAILURES) {
            return false;
        }
        if (h.lastSuccessAt() == null) {
            return true;
        }
        return Duration.between(h.lastSuccessAt(), LocalDateTime.now()).toMillis() >= QUARANTINE_AFTER_MS;
    }

    /** 标记为已隔离（下架动作已完成） */
    public void markQuarantined(String platform) {
        if (platform != null) {
            quarantined.add(platform);
        }
    }

    /** 该源当前是否处于隔离态（存量岗位已下架） */
    public boolean isQuarantined(String platform) {
        return platform != null && quarantined.contains(platform);
    }

    /**
     * 人工解除熔断/隔离（管理后台「重置」按钮）。
     *
     * <p>只清运行态，不动数据：下一轮刷新会重新拉取，成功则岗位自动复活。
     */
    public void resetCircuit(String platform) {
        if (platform == null) return;
        circuitUntil.remove(platform);
        quarantined.remove(platform);
        Health prev = health.get(platform);
        if (prev != null) {
            // 连续失败计数归零，让「自动停用」状态立即消失；lastError 保留作为排查线索
            health.put(platform, new Health(platform, prev.lastAttemptAt(), prev.lastSuccessAt(),
                    prev.healthy(), prev.lastCount(), prev.lastElapsedMs(), prev.lastError(), 0));
        }
    }

    /** 全部数据源的健康快照（按平台名排序，便于后台稳定展示） */
    public List<Health> snapshot() {
        List<Health> list = new ArrayList<>(health.values());
        list.sort(Comparator.comparing(Health::platform));
        return list;
    }

    /** 指定数据源的健康快照，从未拉取过返回 null */
    public Health get(String platform) {
        return platform == null ? null : health.get(platform);
    }

    /**
     * 该数据源是否处于「刷新冷却期」。
     *
     * <p>用于给公开 API 这类不宜高频调用的源做节流：距上次尝试不足
     * {@code minIntervalMs} 则本轮跳过。注意判定用 {@code lastAttemptAt} 而非
     * {@code lastSuccessAt}——上游故障时若按成功时间判断，会退化成每轮都重试。
     *
     * @param minIntervalMs 最小间隔；≤0 表示不限制
     */
    public boolean isCoolingDown(String platform, long minIntervalMs) {
        if (platform == null || minIntervalMs <= 0) return false;
        Health h = health.get(platform);
        if (h == null || h.lastAttemptAt() == null) return false;
        return Duration.between(h.lastAttemptAt(), LocalDateTime.now()).toMillis() < minIntervalMs;
    }

    /** 需要告警的数据源：最近一次失败，或连续失败 ≥ 2 次 */
    public List<Health> alerts() {
        List<Health> list = new ArrayList<>();
        for (Health h : snapshot()) {
            if (!h.healthy() || h.consecutiveFailures() >= 2) {
                list.add(h);
            }
        }
        return list;
    }

    private static String clip(String error) {
        if (error == null || error.isBlank()) return "未知错误";
        return error.length() <= ERROR_MAX_LEN ? error : error.substring(0, ERROR_MAX_LEN);
    }
}
