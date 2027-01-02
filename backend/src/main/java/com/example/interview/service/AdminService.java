package com.example.interview.service;

import com.example.interview.common.ResourceNotFoundException;
import com.example.interview.config.AiLatencyWindow;
import com.example.interview.entity.JobPostingEntity;
import com.example.interview.entity.UserEntity;
import com.example.interview.repository.JobPostingRepository;
import com.example.interview.repository.UserRepository;
import com.example.interview.service.job.JobAgentService;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 管理后台服务（v1.31.4 建立，v1.37.0 扩展数据源视图与趋势统计）
 *
 * <ul>
 *   <li>数据总览：岗位与用户总量、数据源分布、招聘类型分布、热门行业、近 7 天趋势</li>
 *   <li>手动刷新（复用 {@link JobAgentService}）</li>
 *   <li>岗位管理：分页检索（含失效）+ 来源/类型/状态筛选 + 下架/恢复/删除</li>
 *   <li>用户管理：分页列表（含禁用状态）、禁用/解禁</li>
 *   <li>数据源视图：适配器启用状态 × 实际入库量 × 最近更新时间（v1.37.0）</li>
 *   <li>系统指标：AI 调用统计、SSE 并发水位、JVM 内存</li>
 * </ul>
 */
@Service
public class AdminService {

    private static final Logger log = LoggerFactory.getLogger(AdminService.class);

    /** 总览趋势窗口（天） */
    private static final int TREND_DAYS = 7;

    /**
     * 管理员名单（与 {@code JwtUtil} 同一配置项 app.admin-usernames）——
     * 仅用于 P2-07 的「最后一个管理员」保护，不参与鉴权（鉴权仍走 JWT 的 role claim）。
     */
    @Value("${app.admin-usernames:}")
    private String adminUsernames;

    private final JobPostingRepository jobPostingRepository;
    private final UserRepository userRepository;
    private final JobAgentService jobAgentService;
    private final UserBanRegistry userBanRegistry;
    private final MeterRegistry meterRegistry;

    /**
     * 令牌版本缓存（P1-2，2026-10-21）：封禁后清掉缓存，使该用户<b>已签发的 token 立即失效</b>。
     * {@code required=false} 兼容 {@code @WebMvcTest} 切片与纯单测（无此 Bean 时只做 DB 侧 +1）。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.interview.security.TokenVersionCache tokenVersionCache;

    public AdminService(JobPostingRepository jobPostingRepository,
                        UserRepository userRepository,
                        JobAgentService jobAgentService,
                        UserBanRegistry userBanRegistry,
                        MeterRegistry meterRegistry) {
        this.jobPostingRepository = jobPostingRepository;
        this.userRepository = userRepository;
        this.jobAgentService = jobAgentService;
        this.userBanRegistry = userBanRegistry;
        this.meterRegistry = meterRegistry;
    }

    /**
     * 进程内自算的 AI 耗时窗口（第三轮 P2-03）。
     *
     * <p>用 **setter 注入**而非构造器参数：构造器已被多处测试直接调用，加参数会波及全部调用点。
     * 声明为可选（{@code required = false}）以便纯单测在不搭 Spring 上下文时也能构造本类。
     */
    private AiLatencyWindow aiLatencyWindow;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAiLatencyWindow(AiLatencyWindow aiLatencyWindow) {
        this.aiLatencyWindow = aiLatencyWindow;
    }

    /**
     * AI 用量审计仓储（v1.101.0）。可选注入：纯单测不搭 Spring 上下文时为 null，
     * {@link #aiUsage} 返回空结构而不抛错。
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.interview.repository.AiUsageLogRepository aiUsageLogRepository;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.example.interview.service.AccountDeletionService accountDeletionService;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;

    // ── 数据总览 ──

    /**
     * 总览：岗位总量/有效量/失效量、用户总量、最近刷新时间、刷新中状态，
     * 以及数据源分布、招聘类型分布、热门行业与近 7 天趋势（v1.37.0）。
     */
    public Map<String, Object> overview() {
        Map<String, Object> result = new LinkedHashMap<>();
        long totalJobs = jobPostingRepository.count();
        long activeJobs = jobPostingRepository.countByActiveTrue();
        result.put("totalJobs", totalJobs);
        result.put("activeJobs", activeJobs);
        result.put("inactiveJobs", totalJobs - activeJobs);
        result.put("totalUsers", userRepository.count());
        result.put("bannedUsers", userBanRegistry.bannedSnapshot().size());
        result.put("lastRefreshedAt", jobPostingRepository.findLastUpdatedAt());
        result.put("refreshing", jobAgentService.isRefreshing());
        result.put("sourceDist", sourceDistribution());
        result.put("recruitDist", recruitDistribution());
        result.put("trend", buildTrend(TREND_DAYS));
        // v1.38.0：数据源拉取失败的告警列表——某个源被上游停用/网络不可达时，
        // 此前只能靠「岗位总数慢慢变少」察觉，现在总览直接给出待处理的源
        result.put("sourceAlerts", sanitizeHealthList(jobAgentService.sourceAlerts()));
        return result;
    }

    /** 数据源分布（按有效岗位数降序，同时给出失效数便于发现「某个源集体过期」） */
    private List<Map<String, Object>> sourceDistribution() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (Object[] row : jobPostingRepository.countGroupByPlatform()) {
            long total = toLong(row[1]);
            long active = toLong(row[2]);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("platform", String.valueOf(row[0]));
            item.put("total", total);
            item.put("active", active);
            item.put("inactive", total - active);
            rows.add(item);
        }
        return rows;
    }

    /** 招聘类型分布（秋招/春招/实习/社招/定向），用于总览的比例条 */
    private Map<String, Long> recruitDistribution() {
        Map<String, Long> dist = new LinkedHashMap<>();
        for (Object[] row : jobPostingRepository.countByRecruitType()) {
            dist.put(String.valueOf(row[0]), toLong(row[1]));
        }
        return dist;
    }

    /**
     * 近 N 天「新增岗位 / 新增用户」趋势。
     *
     * <p>刻意不在 SQL 里按天分组：`DATE()` / `CAST(... AS date)` 在 H2（本地/测试）
     * 与 PostgreSQL（生产）上的写法不一致，容易「本地绿、线上红」。
     * 改为取回时间戳后在 Java 侧归组，方言无关且数据量可控。
     */
    private List<Map<String, Object>> buildTrend(int days) {
        LocalDate today = LocalDate.now();
        LocalDate from = today.minusDays(days - 1L);
        LocalDateTime since = from.atStartOfDay();

        Map<LocalDate, Long> jobsByDay = countByDay(jobPostingRepository.findCreatedAtSince(since));
        Map<LocalDate, Long> usersByDay = countByDay(userRepository.findCreatedAtSince(since));

        List<Map<String, Object>> trend = new ArrayList<>(days);
        for (int i = 0; i < days; i++) {
            LocalDate day = from.plusDays(i);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", day.toString());
            row.put("label", day.getMonthValue() + "/" + day.getDayOfMonth());
            row.put("jobs", jobsByDay.getOrDefault(day, 0L));
            row.put("users", usersByDay.getOrDefault(day, 0L));
            trend.add(row);
        }
        return trend;
    }

    private static Map<LocalDate, Long> countByDay(List<LocalDateTime> timestamps) {
        Map<LocalDate, Long> map = new HashMap<>();
        if (timestamps == null) {
            return map;
        }
        for (LocalDateTime ts : timestamps) {
            if (ts != null) {
                map.merge(ts.toLocalDate(), 1L, Long::sum);
            }
        }
        return map;
    }

    /** 手动刷新岗位数据（管理员调用，无按用户限流） */
    public JobAgentService.RefreshResult refreshJobs() {
        JobAgentService.RefreshResult result = jobAgentService.refresh();
        if (result == null) {
            throw new IllegalStateException("岗位数据正在刷新中，请稍后再试");
        }
        return result;
    }

    // ── 数据源视图（v1.37.0）──

    /**
     * 数据源健康视图：把「适配器声明了哪些源、是否启用」与「库中实际有多少岗位、
     * 最近何时更新」对照展示。
     *
     * <p>关键价值：刷新失败或某个源被平台停用时，此前在后台完全看不出来——
     * 只有岗位总数慢慢变少。现在能直接看到每个源的贡献量与最后更新时间。
     *
     * <p>库里存在但没有任何适配器声明的来源（历史第三方渠道、已关闭的数据源）
     * 也会列出并标注，避免「数据在但不知道哪来的」。
     */
    public Map<String, Object> sources() {
        Map<String, long[]> stat = new LinkedHashMap<>();
        for (Object[] row : jobPostingRepository.countGroupByPlatform()) {
            stat.put(String.valueOf(row[0]), new long[]{toLong(row[1]), toLong(row[2])});
        }
        Map<String, LocalDateTime> lastUpdated = new LinkedHashMap<>();
        for (Object[] row : jobPostingRepository.findLastUpdatedAtByPlatform()) {
            if (row[1] instanceof LocalDateTime ldt) {
                lastUpdated.put(String.valueOf(row[0]), ldt);
            }
        }

        List<Map<String, Object>> adapterStatus = jobAgentService.platformStatus();
        Set<String> declared = new LinkedHashSet<>();
        Set<String> fromAgent = jobAgentService.declaredPlatformNames();
        if (fromAgent != null) {
            declared.addAll(fromAgent);
        }
        for (Map<String, Object> a : adapterStatus) {
            declared.add(String.valueOf(a.get("platform")));
        }

        List<Map<String, Object>> rows = new ArrayList<>();
        long enabledCount = 0;
        for (Map<String, Object> a : adapterStatus) {
            String name = String.valueOf(a.get("platform"));
            boolean enabled = Boolean.TRUE.equals(a.get("enabled"));
            boolean aggregate = Boolean.TRUE.equals(a.get("aggregate"));
            if (enabled) {
                enabledCount++;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("platform", name);
            row.put("enabled", enabled);
            row.put("aggregate", aggregate);
            row.put("builtin", true);
            row.put("overseas", a.get("overseas"));
            // v1.38.0：最近一次拉取的健康快照（成败/条数/耗时/错误摘要/连续失败次数）
            row.put("health", sanitizeHealth(a.get("health")));
            // v1.107.0：熔断/隔离状态（自动停用的源不再每轮重试，只能人工重置或等冷却结束）
            row.put("autoDisabled", a.get("autoDisabled"));
            row.put("circuitOpen", a.get("circuitOpen"));
            row.put("cooldownRemainingMs", a.get("cooldownRemainingMs"));
            row.put("quarantined", a.get("quarantined"));
            row.put("retired", false);
            long[] s = stat.getOrDefault(name, new long[]{0L, 0L});
            row.put("total", s[0]);
            row.put("active", s[1]);
            row.put("lastUpdatedAt", lastUpdated.get(name));
            row.put("note", aggregate
                    ? "按渠道名分别入库，实际来源见下方标记为「渠道」的条目"
                    : null);
            rows.add(row);
        }

        for (Map.Entry<String, long[]> e : stat.entrySet()) {
            if (declared.contains(e.getKey())) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("platform", e.getKey());
            row.put("enabled", false);
            row.put("aggregate", false);
            row.put("builtin", false);
            row.put("total", e.getValue()[0]);
            row.put("active", e.getValue()[1]);
            row.put("lastUpdatedAt", lastUpdated.get(e.getKey()));
            // v1.107.0：无适配器声明的历史来源（如已下线的 Arbeitnow / Himalayas / Jobicy）
            // 单独标记为「已下线」，前端默认折叠，不再与活源平铺在一起制造「数据源很好」的错觉
            row.put("retired", true);
            row.put("note", "已下线来源：当前没有适配器声明该来源，存量岗位不会再更新（有效 0 条时可由管理员清理）");
            rows.add(row);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", rows);
        result.put("count", rows.size());
        result.put("enabledCount", enabledCount);
        result.put("retiredCount", rows.stream().filter(r -> Boolean.TRUE.equals(r.get("retired"))).count());
        return result;
    }

    /**
     * 人工解除某个数据源的熔断/隔离（v1.107.0）。
     *
     * @return 该平台是否为已声明的数据源（false → 控制器返回 404）
     */
    public boolean resetSourceCircuit(String platform) {
        return jobAgentService.resetSourceCircuit(platform);
    }

    /**
     * 清理「已下线来源」的存量数据（v1.107.0，数据治理）。
     *
     * <p><b>只删「无效且长期未更新」的行</b>：{@code active = false} 且
     * {@code updatedAt} 早于 30 天前，且该平台已无任何适配器声明。
     * 有效行一律不动、近 30 天更新过的行也不动——把「暂时失效」和「确定下线」分开，
     * 避免一次误操作抹掉仍可能恢复的岗位。
     *
     * @return 本次物理删除的行数
     */
    @Transactional
    public int cleanupRetiredSources() {
        Set<String> declared = new LinkedHashSet<>();
        Set<String> fromAgent = jobAgentService.declaredPlatformNames();
        if (fromAgent != null) {
            declared.addAll(fromAgent);
        }
        for (Map<String, Object> a : jobAgentService.platformStatus()) {
            declared.add(String.valueOf(a.get("platform")));
        }
        java.time.LocalDateTime cutoff = java.time.LocalDateTime.now().minusDays(30);
        int removed = 0;
        for (Object[] row : jobPostingRepository.countGroupByPlatform()) {
            String platform = String.valueOf(row[0]);
            if (declared.contains(platform)) {
                continue;
            }
            removed += jobPostingRepository.deleteInactiveByPlatformBefore(platform, cutoff);
        }
        return removed;
    }

    // ── 岗位数据管理 ──

    /**
     * 全部岗位分页（含失效）。
     *
     * @param keyword     模糊匹配标题/公司/标签
     * @param source      精确匹配数据来源（platform）
     * @param recruitType 精确匹配招聘类型（AUTUMN/SPRING/SOCIAL/INTERN/TARGETED）
     * @param active      状态筛选：true 仅有效 / false 仅失效 / null 全部
     */
    public Page<JobPostingEntity> listJobs(String keyword, String source, String recruitType,
                                           Boolean active, Boolean overseas, int page, int size) {
        var spec = (org.springframework.data.jpa.domain.Specification<JobPostingEntity>) (root, query, cb) -> cb.conjunction();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim().toLowerCase();
            String pattern = "%" + kw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.get("title")), pattern, '\\'),
                    cb.like(cb.lower(root.get("companyName")), pattern, '\\'),
                    cb.like(cb.lower(root.get("tags")), pattern, '\\')));
        }
        if (source != null && !source.isBlank()) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("platform"), source.trim()));
        }
        if (recruitType != null && !recruitType.isBlank()) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("recruitType"), recruitType.trim()));
        }
        if (active != null) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("active"), active));
        }
        // P3-D：海外/国内范围过滤（口径与用户侧招聘广场一致——海外源由适配器 self-declare）。
        // 默认 null=不限；管理端前端默认传 false（国内），否则按 id 倒序的首屏
        // 会被最近批量导入的海外源整屏占据，看不到国内数据。
        if (overseas != null) {
            List<String> overseasNames = jobAgentService.overseasPlatforms();
            if (!overseasNames.isEmpty()) {
                if (overseas) {
                    spec = spec.and((root, query, cb) -> root.get("platform").in(overseasNames));
                } else {
                    spec = spec.and((root, query, cb) -> cb.not(root.get("platform").in(overseasNames)));
                }
            }
        }
        // 默认按 id 倒序：新增的岗位排前面，便于运营快速确认「刚刷新的数据进来了」
        var pageable = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 50),
                org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Order.desc("id")));
        return jobPostingRepository.findAll(spec, pageable);
    }

    /** 下架岗位（active=false） */
    public void deactivateJob(Long id) {
        JobPostingEntity job = jobPostingRepository.findById(id).orElse(null);
        if (job == null) {
            // P3-01：操作一个已不存在的岗位是「资源不存在」，应为 404 而非 400
            throw new ResourceNotFoundException("岗位不存在");
        }
        job.setActive(false);
        jobPostingRepository.save(job);
    }

    /** 恢复岗位（active=true） */
    public void activateJob(Long id) {
        JobPostingEntity job = jobPostingRepository.findById(id).orElse(null);
        if (job == null) {
            // P3-01：同上，「查不到实体」应为 404
            throw new ResourceNotFoundException("岗位不存在");
        }
        job.setActive(true);
        jobPostingRepository.save(job);
    }

    /** 删除岗位 */
    public void deleteJob(Long id) {
        if (!jobPostingRepository.existsById(id)) {
            // P3-01：删除一个已不存在的岗位是「资源不存在」，应为 404
            throw new ResourceNotFoundException("岗位不存在");
        }
        jobPostingRepository.deleteById(id);
    }

    // ── 用户管理 ──

    /** 用户分页列表（脱敏：不含 passwordHash） */
    public Page<UserView> listUsers(String keyword, int page, int size) {
        return listUsers(keyword, page, size, false);
    }

    public Page<UserView> listUsers(String keyword, int page, int size, boolean excludeTest) {
        var spec = (org.springframework.data.jpa.domain.Specification<UserEntity>) (root, query, cb) -> cb.conjunction();
        if (excludeTest) {
            spec = spec.and((root, query, cb) -> cb.not(cb.or(testPrefixLikes(root, cb))));
        }
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim().toLowerCase();
            String pattern = "%" + kw + "%";
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.get("username")), pattern),
                    cb.like(cb.lower(root.get("email")), pattern)));
        }
        var pageable = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 50),
                org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Order.desc("id")));
        Page<UserEntity> entities = userRepository.findAll(spec, pageable);
        return entities.map(u -> new UserView(
                u.getId(), u.getUsername(), u.getEmail(), u.getCreatedAt(),
                userBanRegistry.isBanned(u.getId())));
    }

    /** 用户视图 DTO（不暴露 passwordHash） */
    public record UserView(Long id, String username, String email, LocalDateTime createdAt, boolean banned) {
    }

    /**
     * 禁用用户。
     *
     * <p><b>封禁是持久化的</b>：{@link UserBanRegistry} 自 v1.33.0 起写穿 Redis，
     * 重启时经 loadFromRedis 恢复 —— 前端文案不得再称「重启自动恢复」（P2-06）。
     *
     * <p><b>P2-07 加固</b>：封禁是「不可逆且没有解封入口」的操作 —— 被禁用户在
     * JwtAuthFilter 阶段即被拒绝、登录也返回 403，而管理员名单
     * （app.admin-usernames）默认只配置了一个账号。一旦误禁自己或最后一个管理员，
     * 管理后台将永久无法访问，只能改 Redis / 环境变量人工恢复。故在此拦截两种情形。
     *
     * @param id            目标用户 ID
     * @param currentUserId 当前登录管理员 ID（用于「不能禁用自己」判定）；为 null 时跳过该校验
     */
    public void banUser(Long id, Long currentUserId) {
        UserEntity target = requireUser(id);

        if (currentUserId != null && currentUserId.equals(id)) {
            throw new IllegalArgumentException("不能禁用当前登录的管理员账号");
        }

        if (isConfiguredAdmin(target.getUsername()) && countAvailableAdmins() <= 1) {
            throw new IllegalArgumentException("系统需保留至少一个可用管理员，无法禁用最后一个管理员账号");
        }

        userBanRegistry.ban(id);
        // P1-2（2026-10-21）：封禁必须同时使该用户已签发的 token 全部失效。
        // 只靠 UserBanRegistry 是进程内 + Redis 的名单——Redis 在 prod 被显式排除
        // （「登录/鉴权不依赖 Redis」），重启后名单靠 Redis 恢复，若 Redis 停用则封禁态丢失。
        // token_version 落在 users 表，是持久化事实，与名单互为冗余（双保险）。
        userRepository.incrementTokenVersion(id);
        if (tokenVersionCache != null) {
            tokenVersionCache.invalidate(id);
        }
        log.info("管理员禁用用户 id={} username={}（已使其全部 token 失效）", id, target.getUsername());
    }

    /** 解禁用户 */
    public void unbanUser(Long id) {
        requireUser(id);
        userBanRegistry.unban(id);
        log.info("管理员解禁用户 id={}", id);
    }

    /** 校验用户存在并返回实体（封禁前需要 username 判定目标是否为管理员） */
    /** P3-11：疑似测试账号判定与数量（用于后台提示已排除多少测试账号） */
    public long countTestUsers() {
        return userRepository.count(testOnlySpec());
    }

    private org.springframework.data.jpa.domain.Specification<UserEntity> testOnlySpec() {
        return (root, query, cb) -> cb.or(testPrefixLikes(root, cb));
    }

    private jakarta.persistence.criteria.Predicate[] testPrefixLikes(
            jakarta.persistence.criteria.Root<UserEntity> root,
            jakarta.persistence.criteria.CriteriaBuilder cb) {
        List<String> prefixes = com.example.interview.util.TestAccountMatcher.PREFIXES;
        jakarta.persistence.criteria.Predicate[] arr = new jakarta.persistence.criteria.Predicate[prefixes.size()];
        for (int i = 0; i < prefixes.size(); i++) {
            arr[i] = cb.like(cb.lower(root.get("username")), prefixes.get(i) + "%");
        }
        return arr;
    }

    private List<String> testAccountIdsAsStrings() {
        List<String> ids = new ArrayList<>();
        for (UserEntity u : userRepository.findAll(testOnlySpec())) {
            if (u.getId() != null) ids.add(String.valueOf(u.getId()));
        }
        return ids.isEmpty() ? List.of("__none__") : ids;
    }

    private static Object sanitizeHealth(Object h) {
        if (!(h instanceof com.example.interview.service.job.JobSourceHealthRegistry.Health rec)) return h;
        return new com.example.interview.service.job.JobSourceHealthRegistry.Health(
                rec.platform(), rec.lastAttemptAt(), rec.lastSuccessAt(), rec.healthy(),
                rec.lastCount(), rec.lastElapsedMs(),
                rec.healthy() ? null : com.example.interview.service.job.SourceErrorFormatter.toReadable(rec.lastError()),
                rec.consecutiveFailures());
    }

    private static List<com.example.interview.service.job.JobSourceHealthRegistry.Health> sanitizeHealthList(
            List<com.example.interview.service.job.JobSourceHealthRegistry.Health> list) {
        if (list == null) return List.of();
        List<com.example.interview.service.job.JobSourceHealthRegistry.Health> out = new ArrayList<>(list.size());
        for (var h : list) {
            if (h == null) continue;
            out.add((com.example.interview.service.job.JobSourceHealthRegistry.Health) sanitizeHealth(h));
        }
        return out;
    }

    /**
     * P3-11 / M-09（v2.2.0）：管理员删除测试/垃圾账号及其全部关联数据。
     * 防护：不能删自己、不能删管理员名单内账号、必须输入完全一致的 confirmUsername 二次确认。
     */
    @org.springframework.transaction.annotation.Transactional
    public Map<String, Object> deleteUserByAdmin(Long id, Long currentAdminId, String confirmUsername) {
        UserEntity target = requireUser(id);
        if (currentAdminId != null && currentAdminId.equals(id)) {
            throw new IllegalArgumentException("不能删除当前登录的管理员账号");
        }
        if (isConfiguredAdmin(target.getUsername())) {
            throw new IllegalArgumentException("管理员名单内账号不支持删除，请先从 APP_ADMIN_USERNAMES 中移除");
        }
        if (confirmUsername == null || !confirmUsername.trim().equals(target.getUsername())) {
            throw new IllegalArgumentException("确认用户名与目标账号不一致，已取消删除");
        }
        if (accountDeletionService == null) {
            throw new IllegalStateException("账号清理服务不可用");
        }
        if (aiUsageLogRepository != null) {
            aiUsageLogRepository.deleteByUserId(String.valueOf(id));
        }
        Map<String, Object> counts = accountDeletionService.deleteAccount(String.valueOf(id));
        if (tokenVersionCache != null) {
            tokenVersionCache.invalidate(id);
        }
        log.warn("管理员删除账号 id={} username={} 已清理关联数据并删除账号", id, target.getUsername());
        return counts;
    }

    /**
     * 密码凭据状态查询（供管理后台「密码查询」使用）。
     *
     * <p><b>安全边界</b>：密码以 BCrypt 单向哈希存储，哈希不可逆，任何角色（含超管、DBA）都无法反查明文。
     * 因此这里只返回凭据类型/绑定状态/令牌版本，<b>绝不返回 passwordHash 或任何明文</b>。
     */
    public Map<String, Object> userCredentialStatus(Long id) {
        UserEntity u = requireUser(id);
        boolean githubOnly = Boolean.TRUE.equals(u.getGithubOnly());
        boolean githubBound = u.getGithubId() != null && !u.getGithubId().isBlank();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.getId());
        m.put("username", u.getUsername());
        m.put("hasPassword", !githubOnly);
        m.put("credentialMode", githubOnly ? "GitHub 授权免密登录（尚未设置密码）"
                : (githubBound ? "密码 + GitHub 双方式登录" : "账号密码登录"));
        m.put("githubBound", githubBound);
        m.put("emailBound", u.getEmail() != null && !u.getEmail().isBlank());
        m.put("emailVerified", Boolean.TRUE.equals(u.getEmailVerified()));
        m.put("banned", Boolean.TRUE.equals(u.getBanned()));
        m.put("tokenVersion", u.getTokenVersion() == null ? 1 : u.getTokenVersion());
        m.put("plaintextQueryable", false);
        m.put("storageScheme", "BCrypt 单向不可逆哈希");
        m.put("notice", "平台密码采用 BCrypt 单向加密存储，无法查看明文密码（原密码不可恢复）。如用户遗忘密码，请点击「重置密码」为其生成新密码，原登录状态将同步失效。");
        return m;
    }

    /**
     * 管理员重置用户密码（支持系统生成一次性临时密码或管理员指定新密码）。
     *
     * <p>安全控制：不能在此重置自己（引导去个人中心凭原密码修改）；不能重置管理员名单内账号；
     * 必须输入完全匹配的用户名二次确认；重置后 {@code token_version+1} 使该账号全部旧 JWT 失效；
     * 生成模式只在本次响应返回一次临时密码、不写日志；自定义模式不在响应回显密码。
     */
    @org.springframework.transaction.annotation.Transactional
    public Map<String, Object> resetUserPassword(Long id, Long currentAdminId, String mode,
                                                 String newPassword, String confirmUsername) {
        UserEntity target = requireUser(id);
        if (passwordEncoder == null) {
            throw new IllegalStateException("密码编码器不可用");
        }
        if (currentAdminId != null && currentAdminId.equals(id)) {
            throw new IllegalArgumentException("重置自己的密码请到「个人中心 → 修改密码」凭原密码操作");
        }
        if (isConfiguredAdmin(target.getUsername())) {
            throw new IllegalArgumentException("管理员名单内账号不支持在此重置密码，请由本人凭原密码修改");
        }
        if (confirmUsername == null || !confirmUsername.trim().equals(target.getUsername())) {
            throw new IllegalArgumentException("确认用户名与目标账号不一致，已取消重置");
        }

        boolean generateMode = mode == null || mode.isBlank() || "GENERATE".equalsIgnoreCase(mode.trim());
        String effectivePwd;
        if (generateMode) {
            effectivePwd = generateStrongTempPassword(target.getUsername());
        } else if ("CUSTOM".equalsIgnoreCase(mode.trim())) {
            if (newPassword == null || newPassword.length() < 6 || newPassword.length() > 64) {
                throw new IllegalArgumentException("新密码长度需 6-64 字符");
            }
            String weak = com.example.interview.util.PasswordPolicy.validate(newPassword, target.getUsername());
            if (weak != null) {
                throw new IllegalArgumentException(weak);
            }
            effectivePwd = newPassword;
        } else {
            throw new IllegalArgumentException("不支持的 mode（仅支持 GENERATE 或 CUSTOM）");
        }

        target.setPasswordHash(passwordEncoder.encode(effectivePwd));
        // 原 GitHub 免密账号在管理员线下核实身份后重置密码，赋予其密码登录能力（否则设置了密码仍无法登录）
        if (Boolean.TRUE.equals(target.getGithubOnly())) {
            target.setGithubOnly(false);
        }
        userRepository.saveAndFlush(target);
        userRepository.incrementTokenVersion(id);
        if (tokenVersionCache != null) {
            tokenVersionCache.invalidate(id);
        }
        // 安全红线：日志只记录操作事实，绝不打印新密码/临时密码
        log.warn("管理员重置用户密码成功 targetUserId={} username={} mode={} 全部旧 token 已失效", id, target.getUsername(), generateMode ? "GENERATE" : "CUSTOM");

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("reset", true);
        res.put("id", id);
        res.put("username", target.getUsername());
        res.put("mode", generateMode ? "GENERATE" : "CUSTOM");
        res.put("tokenInvalidated", true);
        if (generateMode) {
            res.put("temporaryPassword", effectivePwd);
            res.put("notice", "临时密码仅此一次展示，请立即复制并线下转交用户。该账号所有旧登录状态已失效。");
        } else {
            res.put("notice", "密码已重置成功，该账号所有旧登录状态已失效，可使用新密码登录。");
        }
        return res;
    }

    /**
     * 管理员设置/更换用户绑定邮箱（v2.2.6，体验审计 P1「邮件闭环缺口」）。
     *
     * <p><b>要解决的问题</b>：忘记密码有两条链路——邮箱验证码（需邮件通道）与
     * 「用户名 + 注册邮箱 + 新密码」三要素核验（不需要邮件通道）。账号未绑定邮箱时，
     * 两条都走不通：自助绑定邮箱又依赖邮件验证码，形成死循环。管理员在线下核实
     * 用户身份后代设邮箱，即可立即恢复三要素自助重置链路。
     *
     * <p><b>安全边界</b>：需输入目标用户名二次确认；邮箱格式与全库唯一性校验
     * （排除本人）；管理员代设的邮箱视为已验证（{@code emailVerified=true}）——
     * 管理员操作本身即代表已线下核实归属，与「重置密码」同一信任级别；
     * 日志只记掩码邮箱，不落明文。
     */
    @org.springframework.transaction.annotation.Transactional
    public Map<String, Object> setUserEmail(Long id, String email, String confirmUsername) {
        UserEntity target = requireUser(id);
        if (confirmUsername == null || !confirmUsername.trim().equals(target.getUsername())) {
            throw new IllegalArgumentException("确认用户名与目标账号不一致，已取消设置");
        }
        String trimmed = email == null ? "" : email.trim();
        if (trimmed.isEmpty()) {
            // 允许传空 = 解绑邮箱（如填错了需要纠正）
            target.setEmail(null);
            target.setEmailVerified(false);
        } else {
            if (trimmed.length() > 128 || !trimmed.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
                throw new IllegalArgumentException("邮箱格式不正确");
            }
            userRepository.findByEmail(trimmed).ifPresent(other -> {
                if (!other.getId().equals(id)) {
                    throw new IllegalArgumentException("该邮箱已被其他账号绑定");
                }
            });
            target.setEmail(trimmed);
            target.setEmailVerified(true);
        }
        userRepository.saveAndFlush(target);
        log.warn("管理员设置用户邮箱 targetUserId={} username={} emailMasked={}",
                id, target.getUsername(),
                trimmed.isEmpty() ? "(已解绑)" : com.example.interview.service.MailService.maskEmail(trimmed));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("id", id);
        res.put("username", target.getUsername());
        res.put("emailBound", !trimmed.isEmpty());
        res.put("emailVerified", !trimmed.isEmpty());
        res.put("notice", trimmed.isEmpty()
                ? "已解绑该账号的邮箱。"
                : "邮箱已绑定并标记为已验证。该账号现在可用「用户名 + 注册邮箱 + 新密码」自助重置密码（无需邮件通道）。");
        return res;
    }

    private static final char[] PWD_UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ".toCharArray();
    private static final char[] PWD_LOWER = "abcdefghijkmnopqrstuvwxyz".toCharArray();
    private static final char[] PWD_DIGIT = "23456789".toCharArray();
    private static final char[] PWD_SYMBOL = "@#$%&!*".toCharArray();

    static String generateStrongTempPassword(String username) {
        java.security.SecureRandom random = new java.security.SecureRandom();
        String all = new String(PWD_UPPER) + new String(PWD_LOWER) + new String(PWD_DIGIT) + new String(PWD_SYMBOL);
        for (int attempt = 0; attempt < 50; attempt++) {
            StringBuilder sb = new StringBuilder(14);
            sb.append(PWD_UPPER[random.nextInt(PWD_UPPER.length)]);
            sb.append(PWD_LOWER[random.nextInt(PWD_LOWER.length)]);
            sb.append(PWD_DIGIT[random.nextInt(PWD_DIGIT.length)]);
            sb.append(PWD_SYMBOL[random.nextInt(PWD_SYMBOL.length)]);
            for (int i = 4; i < 14; i++) {
                sb.append(all.charAt(random.nextInt(all.length())));
            }
            char[] arr = sb.toString().toCharArray();
            for (int i = arr.length - 1; i > 0; i--) {
                int j = random.nextInt(i + 1);
                char t = arr[i]; arr[i] = arr[j]; arr[j] = t;
            }
            String candidate = new String(arr);
            if (com.example.interview.util.PasswordPolicy.validate(candidate, username) == null) {
                return candidate;
            }
        }
        throw new IllegalStateException("临时密码生成失败，请重试");
    }

    private UserEntity requireUser(Long id) {
        if (id == null) {
            // P3-01 例外：这里 id 来自 @PathVariable Long（Spring 已把非数字值拦成
            // MethodArgumentTypeMismatchException → 400），走到这一步只可能是「参数缺失」，
            // 属调用方 bug 而非「资源不存在」，故保持 400 语义不变。
            throw new IllegalArgumentException("用户不存在");
        }
        // P3-01：findById 查不到是「资源不存在」，应为 404
        return userRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("用户不存在"));
    }

    /** 用户名是否在配置的管理员名单内（大小写不敏感） */
    private boolean isConfiguredAdmin(String username) {
        if (username == null) return false;
        return configuredAdminNames().contains(username.toLowerCase(Locale.ROOT));
    }

    /** 解析 app.admin-usernames（逗号分隔，小写归一化） */
    private Set<String> configuredAdminNames() {
        if (adminUsernames == null || adminUsernames.isBlank()) return Set.of();
        return Arrays.stream(adminUsernames.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> s.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
    }

    /**
     * 统计「名单内且当前未被禁用」的管理员数量。
     *
     * 仅在目标命中管理员名单时才被调用（封禁本身是低频管理操作）。
     * B-11：改为 DB 侧按 lower(username) IN (...) 精确查询，取代此前的 findAll() 全表扫描
     * （避免随用户量增长把全部用户实体拉进内存）。
     */
    private long countAvailableAdmins() {
        Set<String> names = configuredAdminNames();
        if (names.isEmpty()) return 0;
        return userRepository.findByLowerUsernameIn(names).stream()
                .filter(u -> !userBanRegistry.isBanned(u.getId()))
                .count();
    }

    // ── AI 用量看板（v1.101.0，缺失功能清单 #12） ──

    /**
     * 管理端 AI 用量统计（per-user 维度）。
     *
     * <p>数据源：{@code ai_usage_log}（记录点 {@code SelfKeyAwareChatModel}）。
     * 提供：全站汇总（请求数 / 成功率 / token 总量 / 平均耗时 / 活跃用户数）、
     * 用户排行榜（按请求数 top 20，脱敏出 username）、近 N 天趋势。
     * 类型维度沿用既有全局 Micrometer 计数（系统指标 tab），不在本表。
     */
    public Map<String, Object> aiUsage(int days) {
        return aiUsage(days, false);
    }

    public Map<String, Object> aiUsage(int days, boolean excludeTest) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("excludeTest", excludeTest);
        int safeDays = Math.max(1, Math.min(days, 90));
        result.put("days", safeDays);
        if (aiUsageLogRepository == null) {
            // 纯单测无仓储：返回结构完整但全空的看板
            result.put("summary", emptyUsageSummary());
            result.put("leaderboard", List.of());
            result.put("trend", List.of());
            return result;
        }

        LocalDate from = LocalDate.now().minusDays(safeDays - 1L);
        LocalDateTime since = from.atStartOfDay();

        List<String> excludeIds = excludeTest ? testAccountIdsAsStrings() : List.of("__none__");
        result.put("excludedTestAccounts", excludeTest ? countTestUsers() : 0L);

        // 汇总（排除测试账号时走带 NOT IN 的持久化查询）
        Object[] s = (excludeTest
                ? aiUsageLogRepository.summaryExcluding(since, excludeIds)
                : aiUsageLogRepository.summary(since)).stream().findFirst().orElse(null);
        long total = s == null ? 0 : toLong(s[0]);
        long success = s == null ? 0 : toLong(s[1]);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalRequests", total);
        summary.put("successRequests", success);
        summary.put("failedRequests", total - success);
        summary.put("successRate", total == 0 ? null : Math.round(success * 1000.0 / total) / 10.0);
        summary.put("totalTokens", s == null ? 0 : toLong(s[2]));
        summary.put("avgMs", s == null || s[3] == null ? null
                : Math.round(((Number) s[3]).doubleValue()));
        summary.put("activeUsers", s == null ? 0 : toLong(s[4]));
        result.put("summary", summary);

        // 用户排行榜（top 20，按请求数）
        List<Map<String, Object>> board = new ArrayList<>();
        List<Object[]> boardRowsRaw = excludeTest
                ? aiUsageLogRepository.leaderboardExcluding(since, excludeIds, PageRequest.of(0, 20))
                : aiUsageLogRepository.leaderboard(since, PageRequest.of(0, 20));
        for (Object[] row : boardRowsRaw) {
            String userId = String.valueOf(row[0]);
            long requests = toLong(row[1]);
            long ok = toLong(row[2]);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("userId", userId);
            item.put("username", resolveUsername(userId));
            item.put("requests", requests);
            item.put("successRate", requests == 0 ? null : Math.round(ok * 1000.0 / requests) / 10.0);
            item.put("tokens", toLong(row[3]));
            item.put("avgMs", row[4] == null ? null : Math.round(((Number) row[4]).doubleValue()));
            board.add(item);
        }
        result.put("leaderboard", board);

        // 近 N 天趋势（Java 侧归组，方言无关）
        Map<LocalDate, long[]> byDay = new HashMap<>();
        List<Object[]> trendRowsRaw = excludeTest
                ? aiUsageLogRepository.rowsForTrendExcluding(since, excludeIds)
                : aiUsageLogRepository.rowsForTrend(since);
        for (Object[] row : trendRowsRaw) {
            if (!(row[0] instanceof LocalDateTime ts)) {
                continue;
            }
            long[] agg = byDay.computeIfAbsent(ts.toLocalDate(), k -> new long[2]);
            agg[0] += 1;
            agg[1] += toLong(row[1]);
        }
        List<Map<String, Object>> trend = new ArrayList<>(safeDays);
        for (int i = 0; i < safeDays; i++) {
            LocalDate day = from.plusDays(i);
            long[] agg = byDay.getOrDefault(day, new long[]{0, 0});
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("date", day.toString());
            t.put("label", day.getMonthValue() + "/" + day.getDayOfMonth());
            t.put("requests", agg[0]);
            t.put("tokens", agg[1]);
            trend.add(t);
        }
        result.put("trend", trend);
        return result;
    }

    private static Map<String, Object> emptyUsageSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalRequests", 0L);
        summary.put("successRequests", 0L);
        summary.put("failedRequests", 0L);
        summary.put("successRate", null);
        summary.put("totalTokens", 0L);
        summary.put("avgMs", null);
        summary.put("activeUsers", 0L);
        return summary;
    }

    /**
     * userId → 展示名（v2.3.0 Q11）。
     * 账号已删除/查不到时返回「已注销用户 #id」而不是裸数字 ID —— 排行榜里出现「136/137」
     * 会被误解为用户名或数据异常；非数字（历史游客等）同样给出可读占位。
     */
    private String resolveUsername(String userId) {
        try {
            return userRepository.findById(Long.valueOf(userId))
                    .map(UserEntity::getUsername)
                    .orElse("已注销用户 #" + userId);
        } catch (NumberFormatException e) {
            return "匿名用户 #" + userId;
        }
    }

    /**
     * 批量清理疑似测试账号及其全部关联数据（v2.3.0 · M10 / Q12）。
     *
     * <p>dryRun=true 只返回命中数量与前 10 个样例用户名，不删除任何数据；
     * apply 时逐个复用 {@link #deleteUserByAdmin}（带「不能删自己 / 不能删管理员」防护），
     * 单个失败不影响其余账号，返回成功/失败计数与失败样例。
     */
    public Map<String, Object> purgeTestUsers(Long currentAdminId, boolean dryRun) {
        List<UserEntity> candidates = new ArrayList<>();
        for (UserEntity u : userRepository.findAll(testOnlySpec())) {
            if (u.getId() == null) continue;
            if (currentAdminId != null && currentAdminId.equals(u.getId())) continue;
            if (isConfiguredAdmin(u.getUsername())) continue;
            candidates.add(u);
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("dryRun", dryRun);
        res.put("count", candidates.size());
        res.put("sampleUsernames", candidates.stream().limit(10).map(UserEntity::getUsername).toList());
        if (dryRun) return res;
        int removed = 0;
        int failed = 0;
        List<String> failedNames = new ArrayList<>();
        for (UserEntity u : candidates) {
            try {
                deleteUserByAdmin(u.getId(), currentAdminId, u.getUsername());
                removed++;
            } catch (Exception e) {
                failed++;
                if (failedNames.size() < 10) failedNames.add(u.getUsername());
                log.warn("批量清理测试账号失败 id={} username={} 原因={}", u.getId(), u.getUsername(), e.getMessage());
            }
        }
        res.put("removed", removed);
        res.put("failed", failed);
        res.put("failedUsernames", failedNames);
        log.warn("管理员批量清理疑似测试账号：命中 {} 删除 {} 失败 {}", candidates.size(), removed, failed);
        return res;
    }

    // ── 系统指标 ──

    /** 系统指标：AI 调用计数/耗时、缓存命中、SSE 水位、JVM 内存 */
    public Map<String, Object> metrics() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("aiCalls", aiCallSummary());
        result.put("cache", cacheSummary());
        result.put("sse", sseSummary());
        result.put("jvm", jvmSummary());
        // P3-12 / C-18（v2.2.0）：标明进程内指标口径，消除与 30 天持久化「AI 用量」的冲突误解
        long startMs = java.lang.management.ManagementFactory.getRuntimeMXBean().getStartTime();
        result.put("startedAt", java.time.Instant.ofEpochMilli(startMs).toString());
        result.put("uptimeSeconds", Math.max(0L, (System.currentTimeMillis() - startMs) / 1000L));
        result.put("scopeNote", "自本实例启动以来的进程内实时指标（实例重启后清零）；「AI 用量」页签为数据库持久化的近 N 天审计记录，两者统计窗口不同。");
        return result;
    }

    private Map<String, Object> aiCallSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        for (String type : List.of("resume", "question", "evaluate", "jobAnalysis", "rag")) {
            var counter = meterRegistry.find("ai.call.count").tag("type", type).counter();
            summary.put(type, counter == null ? 0L : (long) counter.count());
        }
        var timer = meterRegistry.find("ai.call.duration").timer();
        if (timer != null) {
            summary.put("totalCalls", timer.count());
            summary.put("avgMs", timer.mean(java.util.concurrent.TimeUnit.MILLISECONDS));
        }
        // 2026-09-26（第三轮 P2-03）：P95 改为进程内自算。
        // 线上 Micrometer 的客户端百分位长期恒为 0，而同一响应里 totalCalls / avgMs 正常，
        // 出现「平均 8659.8ms 但 P95 为 0」这种自相矛盾的指标；8 组对照实验证明配置本身正确、
        // 根因未能在进程内复现（详见 AiLatencyWindow 类注释），因此不再依赖该行为。
        // 无样本时返回 null，前端渲染「—」，与同页「缓存命中率」的口径保持一致。
        summary.put("p95Ms", aiLatencyWindow == null ? null : aiLatencyWindow.p95());
        return summary;
    }

    private Map<String, Object> cacheSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        var hit = meterRegistry.find("cache.hit.count").counter();
        var miss = meterRegistry.find("cache.miss.count").counter();
        summary.put("hits", hit == null ? 0L : (long) hit.count());
        summary.put("misses", miss == null ? 0L : (long) miss.count());
        // P2-D：RAG 检索缓存（P2-09 引入）此前未接入 Micrometer，管理后台恒显示 0/0。
        // 计数器由 RagSearchService 启动时以 FunctionCounter 绑定（rag.search.cache.*）。
        Map<String, Object> searchCache = new LinkedHashMap<>();
        var searchHit = meterRegistry.find("rag.search.cache.hit").functionCounter();
        var searchMiss = meterRegistry.find("rag.search.cache.miss").functionCounter();
        searchCache.put("hits", searchHit == null ? 0L : (long) searchHit.count());
        searchCache.put("misses", searchMiss == null ? 0L : (long) searchMiss.count());
        summary.put("searchCache", searchCache);
        return summary;
    }

    private Map<String, Object> sseSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        var max = meterRegistry.find("sse.max.concurrent").gauge();
        var active = meterRegistry.find("sse.active.count").gauge();
        summary.put("maxConcurrent", max == null ? 20 : (int) max.value());
        summary.put("activeCount", active == null ? 0 : (int) active.value());
        return summary;
    }

    private Map<String, Object> jvmSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        Runtime rt = Runtime.getRuntime();
        summary.put("usedMb", (rt.totalMemory() - rt.freeMemory()) / 1024 / 1024);
        summary.put("freeMb", rt.freeMemory() / 1024 / 1024);
        summary.put("totalMb", rt.totalMemory() / 1024 / 1024);
        summary.put("maxMb", rt.maxMemory() / 1024 / 1024);
        return summary;
    }

    /** JPQL 聚合结果可能是 Long / Integer / BigInteger，统一转 long（SUM 无匹配时为 null） */
    private static long toLong(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }
}
