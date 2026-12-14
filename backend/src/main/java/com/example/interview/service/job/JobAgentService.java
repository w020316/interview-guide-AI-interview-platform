package com.example.interview.service.job;

import com.example.interview.entity.JobPostingEntity;
import com.example.interview.repository.JobPostingRepository;
import com.example.interview.service.job.JobPlatformAdapter.JobDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 招聘信息智能体服务
 *
 * 职责：
 * 1. 调度各平台适配器拉取岗位并幂等 upsert（保证数据准确性与时效性）
 * 2. AI 智能分类补全（行业/职位类型/标签）
 * 3. 过期岗位自动下架 + 长期失效数据清理（数据更新机制）
 * 4. 多条件筛选搜索（关键词/行业/职位类型/地点/招聘类型/来源）
 */
@Service
public class JobAgentService {

    private static final Logger log = LoggerFactory.getLogger(JobAgentService.class);

    private final JobPostingRepository repository;
    private final List<JobPlatformAdapter> adapters;
    private final HttpJobPlatformAdapter httpAdapter;
    private final JobClassifyService classifyService;
    private final JobSourceHealthRegistry healthRegistry;
    private final org.springframework.transaction.support.TransactionTemplate transactionTemplate;

    /** 刷新互斥锁：手动刷新与定时任务并发时后到者跳过（单实例部署，实例内互斥已足够） */
    /**
     * meta 结果缓存（v1.82.0）。
     *
     * <p><b>为什么需要</b>：{@code meta()} 要跑 5 个全表 DISTINCT + 2 个 GROUP BY COUNT，
     * 在 18000+ 行上线上实测约 <b>1.6s</b>；而首屏会同时请求列表与 meta，
     * 这是「加载慢」的主要来源之一（实测 {@code size=1} 与 {@code size=20} 耗时接近，
     * 说明瓶颈不在数据传输，而在这些聚合查询）。
     *
     * <p><b>为什么可以缓存</b>：这些数据只在 {@code refresh()} 之后才可能变化，
     * 5 分钟 TTL 内返回旧值不会误导用户（页面上有「最后更新」时间）。
     *
     * <p>key 按 overseas 口径区分（null / false / true 各自独立）；
     * {@code doRefresh()} 结束时整体清空，保证刷新后立刻可见。
     */
    private final Map<String, CachedMeta> metaCache = new java.util.concurrent.ConcurrentHashMap<>();

    private static final long META_CACHE_TTL_MS = 5 * 60 * 1000L;

    /**
     * 岗位列表短 TTL 缓存（v1.96.0）。
     *
     * <p><b>为什么需要</b>：一次列表查询是两条 SQL（count + 分页取数），且带
     * {@code CASE WHEN deadline < today} 排序，无法走索引；线上实测单次 1.0~4.0s
     * （Render 免费层 CPU + Supabase 跨区 RTT 两项叠加）。而列表数据只在
     * {@link #doRefresh()} 后才可能变化，30s 内的重复请求（首屏 → 翻页 → 切筛选 →
     * 返回列表）完全没必要重算。
     *
     * <p><b>为什么是 30s 且带容量上限</b>：刷新是低频动作，30s 陈旧度用户无感；
     * key 含全部筛选参数，任何人都能用不同 keyword 打满缓存，故上限 128 条、
     * 超限整体清空（比 LRU 简单且不会泄漏内存）。
     *
     * <p><b>为什么默认关闭时也不出错</b>：TTL 由 {@code app.jobs.list-cache-ms} 控制，
     * 单测里直接 new 出来的实例取不到 {@code @Value}，字段保持 0 → 缓存整体旁路，
     * 与改造前行为完全一致（不污染任何既有断言）。
     */
    private final Map<String, CachedList> listCache = new java.util.concurrent.ConcurrentHashMap<>();

    @org.springframework.beans.factory.annotation.Value("${app.jobs.list-cache-ms:30000}")
    private long listCacheTtlMs = 0L;

    private static final int LIST_CACHE_MAX_ENTRIES = 128;

    /**
     * 列表缓存命中/未命中计数（v1.98.0，上轮审查后续建议第 3 条）。
     *
     * <p>用 FunctionCounter 绑定 AtomicLong（对齐 RagSearchService#rag.search.cache.* 的做法）：
     * 管理后台/运维用数据决定 TTL 是否可放大到 60s。手工 new 出来的单测实例
     * meterRegistry 为 null → 不绑定、increment 内部跳过，零开销且不污染既有断言。
     */
    private final java.util.concurrent.atomic.AtomicLong listCacheHits = new java.util.concurrent.atomic.AtomicLong();
    private final java.util.concurrent.atomic.AtomicLong listCacheMisses = new java.util.concurrent.atomic.AtomicLong();

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private io.micrometer.core.instrument.MeterRegistry meterRegistry;

    @jakarta.annotation.PostConstruct
    void bindListCacheMetrics() {
        if (meterRegistry == null) {
            return;
        }
        io.micrometer.core.instrument.FunctionCounter
                .builder("jobs.list.cache.hit", listCacheHits, java.util.concurrent.atomic.AtomicLong::get)
                .description("岗位列表缓存命中次数")
                .register(meterRegistry);
        io.micrometer.core.instrument.FunctionCounter
                .builder("jobs.list.cache.miss", listCacheMisses, java.util.concurrent.atomic.AtomicLong::get)
                .description("岗位列表缓存未命中次数")
                .register(meterRegistry);
    }

    private void recordListCacheHit() {
        listCacheHits.incrementAndGet();
    }

    private void recordListCacheMiss() {
        listCacheMisses.incrementAndGet();
    }

    private final java.util.concurrent.atomic.AtomicBoolean refreshRunning =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    public JobAgentService(JobPostingRepository repository,
                           List<JobPlatformAdapter> adapters,
                           HttpJobPlatformAdapter httpAdapter,
                           JobClassifyService classifyService,
                           JobSourceHealthRegistry healthRegistry,
                           org.springframework.transaction.PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.adapters = adapters;
        this.httpAdapter = httpAdapter;
        this.classifyService = classifyService;
        this.healthRegistry = healthRegistry;
        this.transactionTemplate = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
    }

    /** 刷新结果统计 */
    /**
     * 刷新结果。
     *
     * @param upserted    本轮写入（新增+更新）的岗位数
     * @param inserted    其中新增
     * @param updated     其中更新
     * @param expired     因截止日期已过而下架的数量
     * @param deactivated 因长期（60 天）未更新而<b>下架</b>的数量（P1-6：可复活，不是删除）
     * @param removed     因超长期（180 天）未更新而<b>物理删除</b>的数量
     */
    public record RefreshResult(int upserted, int inserted, int updated, int expired,
                                int deactivated, int removed) {
    }

    /**
     * 异步刷新状态（P2-03，2026-10-30 质量循环）。
     *
     * <p><b>为什么改成异步</b>：多源刷新可能远超前端 120s 超时。同步接口超时后，
     * 后端仍在跑，用户重试又撞上 CAS 直接返回 null（提示「刷新中」），体验割裂且容易误判成失败。
     * 现在 POST 立刻返回 202 + 状态，前端轮询 {@code /refresh/status}。
     *
     * @param state RUNNING / DONE / FAILED / BUSY（BUSY = 定时任务或其它实例正在刷新）
     */
    public record RefreshStatus(String state, RefreshResult result, String error, long updatedAt) {
    }

    private volatile RefreshStatus asyncRefreshStatus =
            new RefreshStatus("IDLE", null, null, 0L);

    /** 刷新执行线程（单线程即可：refresh() 自身有 CAS 互斥） */
    private final java.util.concurrent.ExecutorService refreshExecutor =
            java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();

    /** 最近一次异步刷新状态（供前端轮询） */
    public RefreshStatus refreshStatus() {
        return asyncRefreshStatus;
    }

    /**
     * 启动一次异步刷新；已有任务在跑时不重复启动，直接返回当前状态。
     *
     * <p>用 {@code synchronized} 保护「检查状态 → 置 RUNNING → 提交任务」这段临界区，
     * 并发双击不会各自起一个线程。刷新本体仍由 {@link #refresh()} 的 CAS 兜底。
     */
    public synchronized RefreshStatus startRefreshAsync() {
        if ("RUNNING".equals(asyncRefreshStatus.state())) {
            return asyncRefreshStatus;
        }
        asyncRefreshStatus = new RefreshStatus("RUNNING", null, null, System.currentTimeMillis());
        refreshExecutor.submit(() -> {
            try {
                RefreshResult result = refresh();
                asyncRefreshStatus = result == null
                        // 定时任务/其它请求正在刷新：如实告知 BUSY，让前端稍后重试
                        ? new RefreshStatus("BUSY", null, null, System.currentTimeMillis())
                        : new RefreshStatus("DONE", result, null, System.currentTimeMillis());
            } catch (Exception e) {
                log.warn("异步岗位刷新失败：{}", e.getMessage());
                asyncRefreshStatus = new RefreshStatus("FAILED", null,
                        "刷新失败，请稍后重试", System.currentTimeMillis());
            }
        });
        return asyncRefreshStatus;
    }

    /** 是否有刷新任务正在执行（管理后台总览展示） */
    public boolean isRefreshing() {
        return refreshRunning.get();
    }

    /**
     * 全量刷新：拉取所有启用平台数据并入库
     * - 内置精选等适配器：走 fetch()，platform = adapter.platform()
     * - 第三方平台（智联招聘/前程无忧/BOSS直聘）：走 fetchAllByPlatform()，按平台展示名分组入库
     *
     * v1.23.1 修复（BE-02/03）：
     * - 移除 refresh() 上的 @Transactional：事务不再包裹外部 HTTP 拉取与 AI 分类（此前会长时间
     *   占用连接，生产 Hikari 池仅 2 连接，导致全站接口排队超时）。单条 save 自带短事务，
     *   清理类 @Modifying 查询用 TransactionTemplate 包裹
     * - 新增互斥锁：手动刷新与定时任务并发时后到者返回 null（Controller 转为友好提示），
     *   避免并发 upsert 撞 UNIQUE(platform, external_id) 约束
     *
     * @return 刷新统计；已有刷新任务在执行时返回 null
     */
    public RefreshResult refresh() {
        if (!refreshRunning.compareAndSet(false, true)) {
            log.info("已有岗位刷新任务在执行，本次触发跳过");
            return null;
        }
        try {
            return doRefresh();
        } finally {
            refreshRunning.set(false);
        }
    }

    private RefreshResult doRefresh() {
        int upserted = 0;
        int inserted = 0;
        int updated = 0;

        // 分组收集：平台名 -> 岗位列表
        Map<String, List<JobDto>> platformJobs = new LinkedHashMap<>();
        // P2-02：拉取耗时先存起来，等**入库成功之后**再登记健康状态
        Map<String, Long> fetchCostMs = new HashMap<>();
        for (JobPlatformAdapter adapter : adapters) {
            if (adapter == httpAdapter) {
                continue; // 第三方平台单独处理
            }
            String name = adapter.platform();
            // v1.38.0 修复：此前漏了 isEnabled 判断，open-api-enabled=false 只能让
            // 管理后台显示「未启用」，实际仍会向海外 API 发请求——开关形同虚设
            if (!adapter.isEnabled()) {
                log.info("数据源 {} 已停用，本轮跳过", name);
                continue;
            }
            // 低频源节流：公开 API 按各自 minRefreshIntervalMs 冷却，避免反复打扰上游
            if (healthRegistry.isCoolingDown(name, adapter.minRefreshIntervalMs())) {
                log.info("数据源 {} 处于刷新冷却期，本轮跳过", name);
                continue;
            }
            // 熔断（v1.107.0）：连续失败 3 次的源在冷却期内完全跳过，
            // 否则一个已挂死的源会每轮都失败一次，把日志与告警彻底噪声化。
            if (healthRegistry.isCircuitOpen(name)) {
                log.info("数据源 {} 已自动停用（熔断中，约 {} 分钟后重试），本轮跳过",
                        name, Math.max(1, healthRegistry.circuitRemainingMs(name) / 60000));
                continue;
            }
            long startedAt = System.currentTimeMillis();
            try {
                List<JobDto> fetched = adapter.fetch();
                platformJobs.put(name, fetched);
                fetchCostMs.put(name, System.currentTimeMillis() - startedAt);
                // P2-02：**不在这里记 success**。此前「拉取成功但入库全失败」会显示为健康，
                // 运维看后台一切正常、实际岗位一条都没进来。成功必须在 upsertBatch 之后记。
            } catch (Exception e) {
                // 失败隔离：单个源失败不影响其他源；同时登记健康状态，供管理后台告警
                log.warn("平台 {} 岗位拉取失败：{}", name, e.getMessage());
                healthRegistry.recordFailure(name, e.getMessage(), System.currentTimeMillis() - startedAt);
            }
        }
        try {
            long startedAt = System.currentTimeMillis();
            Map<String, List<JobDto>> thirdParty = httpAdapter.fetchAllByPlatform();
            platformJobs.putAll(thirdParty);
            // 第三方适配器是「一个适配器按渠道名展开」，逐渠道记录拉取耗时（成功在入库后记）
            long cost = System.currentTimeMillis() - startedAt;
            for (var entry : thirdParty.entrySet()) {
                fetchCostMs.put(entry.getKey(), cost);
            }
        } catch (Exception e) {
            log.warn("第三方平台岗位拉取失败：{}", e.getMessage());
            healthRegistry.recordFailure("第三方平台", e.getMessage(), 0L);
        }

        // 跨数据源去重：同一真实岗位可能被多个 provider 收录（不同 externalId 但同公司+同岗位），
        // 按归一化 公司+岗位 只保留首次出现的记录，避免招聘广场重复堆量。
        Set<String> dedup = new HashSet<>();

        for (var entry : platformJobs.entrySet()) {
            String platform = entry.getKey();
            List<JobDto> jobs = entry.getValue();
            if (jobs == null || jobs.isEmpty()) {
                continue;
            }
            try {
                // AI 分类：仅为缺失行业/职位类型的数据补全
                List<JobDto> needClassify = jobs.stream()
                        .filter(j -> isBlank(j.industry()) || isBlank(j.jobType()))
                        .toList();
                Map<String, JobClassifyService.Classification> clsMap = new HashMap<>();
                if (!needClassify.isEmpty()) {
                    List<JobClassifyService.Classification> cls = classifyService.classifyBatch(needClassify);
                    for (int i = 0; i < needClassify.size() && i < cls.size(); i++) {
                        clsMap.put(needClassify.get(i).externalId(), cls.get(i));
                    }
                }

                // P1/S-03：先收集本平台去重后的待写入项，再一次性批量查库与保存，
                // 消除逐条 findByPlatformAndExternalId + save 的 N+1 写库
                List<PendingUpsert> pending = new ArrayList<>();
                for (JobDto dto : jobs) {
                    // 去重：同一 refresh 内不同 provider 收录的同公司同岗位，仅保留首次
                    if (!dedup.add(dedupKey(dto))) {
                        continue;
                    }
                    pending.add(new PendingUpsert(dto, clsMap.get(dto.externalId())));
                }
                UpsertResult r = upsertBatch(platform, pending);
                upserted += pending.size();
                inserted += r.inserted();
                updated += r.updated();
                // P2-02：入库成功后才登记健康（拉取成功 + 入库失败 ≠ 健康）
                healthRegistry.recordSuccess(platform, jobs.size(), fetchCostMs.getOrDefault(platform, 0L));
                log.info("平台 {} 岗位刷新完成：{} 条", platform, jobs.size());
            } catch (Exception e) {
                // 单平台失败不影响整体刷新，但必须如实登记失败（否则后台显示一切正常）
                log.warn("平台 {} 岗位刷新失败：{}", platform, e.getMessage());
                healthRegistry.recordFailure(platform, "入库失败：" + e.getMessage(),
                        fetchCostMs.getOrDefault(platform, 0L));
            }
        }

        // 数据更新机制（P1-6，2026-10-21 两段式）：
        //   ① 截止日期已过 30 天        → 下架
        //   ② 非内置数据 60 天未更新    → 下架（active=false，**保留数据**，重新抓到即复活）
        //   ③ 非内置数据 180 天未更新   → 物理删除（最终清理，防止库无界增长）
        // ②为什么不能是删除：外部源按页抓取，一轮抓不到有很多正常原因（没轮到该页/上游抖动/被限流），
        // 删除会把「暂时没轮到」永久固化成「岗位消失」，且没有恢复路径。
        // @Modifying 查询需要事务：用 TransactionTemplate 短事务包裹，不再依赖外部长事务
        Integer expired = transactionTemplate.execute(status ->
                repository.deactivateExpired(LocalDate.now().minusDays(30)));
        // 体验审计 #3：下架历史重复岗位（同 platform + 公司 + 岗位 + 地点仅保留最新一行）。
        // 必须在 upsert 之后执行：本轮刚写入的行 updatedAt 最新，天然成为保留行
        Integer duplicatesHidden = transactionTemplate.execute(status -> repository.deactivateDuplicates());
        Integer deactivated = transactionTemplate.execute(status ->
                repository.deactivateStaleThirdParty("内置精选", LocalDateTime.now().minusDays(60)));
        Integer removed = transactionTemplate.execute(status ->
                repository.deleteStaleThirdParty("内置精选", LocalDateTime.now().minusDays(180)));

        // 数据源隔离（v1.107.0）：连续失败且 72 小时没成功过一次的源，
        // 其存量岗位已无法确认仍在招聘，继续以「有效」展示属于误导 → 下架（可恢复）。
        // 只对「已启用且有自己的 platform 名」的适配器执行；聚合适配器（第三方平台）按渠道名入库，跳过。
        int quarantinedJobs = 0;
        List<String> quarantinedSources = new ArrayList<>();
        for (JobPlatformAdapter adapter : adapters) {
            if (adapter == httpAdapter || !adapter.isEnabled()) {
                continue;
            }
            String name = adapter.platform();
            if (!healthRegistry.shouldQuarantine(name)) {
                continue;
            }
            Integer hidden = transactionTemplate.execute(status ->
                    repository.deactivateByPlatforms(List.of(name)));
            healthRegistry.markQuarantined(name);
            quarantinedSources.add(name);
            quarantinedJobs += hidden == null ? 0 : hidden;
        }
        if (!quarantinedSources.isEmpty()) {
            log.warn("数据源隔离：{} 连续失败且 72 小时无成功拉取，已下架其存量岗位 {} 条（源重新拉取成功即自动恢复）",
                    quarantinedSources, quarantinedJobs);
        }

        log.info("招聘信息刷新完成：新增 {} / 更新 {} / 过期下架 {} / 重复岗位下架 {} / 长期未更新下架 {} / 物理清理 {} / 隔离下架 {}",
                inserted, updated, expired, duplicatesHidden, deactivated, removed, quarantinedJobs);
        // 数据已变，meta 缓存必须立刻失效（否则最多 5 分钟内筛选面板显示旧计数）
        metaCache.clear();
        // 列表缓存同理：刷新后仍返回旧列表会让用户以为刷新没生效
        listCache.clear();
        return new RefreshResult(upserted, inserted, updated,
                expired == null ? 0 : expired,
                deactivated == null ? 0 : deactivated,
                removed == null ? 0 : removed);
    }

    /** 待写入岗位：dto + 其 AI/规则分类补全结果 */
    private record PendingUpsert(JobDto dto, JobClassifyService.Classification cls) {}

    /** 批量 upsert 结果：inserted 新增数 / updated 更新数 */
    private record UpsertResult(int inserted, int updated) {}

    /**
     * 批量幂等 upsert（P1/S-03，2026-09-20）
     *
     * <p>原实现逐条 {@code findByPlatformAndExternalId + save}，第三方平台全量刷新时
     * 每条岗位产生 2 次 DB 往返，数百条即数百次额外查询，Hikari 连接被长时间占用。
     * 现改为：一次 IN 查询取回存量实体 → 内存完成字段装配 → saveAll 一次性写库。
     *
     * <p>整批包在同一个短事务中，获得平台级原子性：任一条失败整批回滚、
     * 下轮刷新重试，避免「半批成功」的中间状态（原逐条实现失败时已写入的部分会残留）。
     *
     * @param platform 平台标识
     * @param pending  去重后的待写入项
     * @return 新增 / 更新条数
     */
    private UpsertResult upsertBatch(String platform, List<PendingUpsert> pending) {
        if (pending.isEmpty()) {
            return new UpsertResult(0, 0);
        }
        // P2-01：external_id 列宽 128。查询与写入必须用**同一个裁剪后的值**，
        // 否则超长 id 会「查不到 → 当新增 → 插入失败」，或在截断后每次都被当成新岗位。
        List<String> externalIds = new ArrayList<>(pending.size());
        for (PendingUpsert p : pending) {
            externalIds.add(clip(p.dto().externalId(), LEN_EXTERNAL_ID));
        }
        // 同一 externalId 理论上唯一（uk 约束），putIfAbsent 防御异常数据
        Map<String, JobPostingEntity> existing = new HashMap<>();
        for (JobPostingEntity e : repository.findByPlatformAndExternalIdIn(platform, externalIds)) {
            existing.putIfAbsent(e.getExternalId(), e);
        }

        List<JobPostingEntity> toSave = new ArrayList<>(pending.size());
        int inserted = 0;
        for (PendingUpsert p : pending) {
            JobDto dto = p.dto();
            String externalId = clip(dto.externalId(), LEN_EXTERNAL_ID);
            JobPostingEntity entity = existing.get(externalId);
            if (entity == null) {
                entity = JobPostingEntity.builder()
                        .platform(clip(platform, LEN_PLATFORM))
                        .externalId(externalId)
                        .build();
                inserted++;
            }
            applyJobFields(entity, dto, p.cls());
            toSave.add(entity);
        }
        transactionTemplate.execute(status -> repository.saveAll(toSave));
        return new UpsertResult(inserted, toSave.size() - inserted);
    }

    /**
     * 字段装配（新增与更新共用，与原逐条 upsert 保持完全一致的赋值与兜底规则）。
     *
     * <p><b>P2-01（2026-10-30 质量循环）</b>：所有字符串字段按实体列宽裁剪。
     * 此前只有 {@code applyUrl} 有 500 字符校验，其它字段完全不管：
     * 上游一条脏数据（如 title 混入整段 JD）就会让 {@code saveAll} 触发
     * 「Data too long for column」→ 整批回滚 → 外层只 log.warn → 该渠道本轮 0 入库，
     * 管理后台看不到任何异常。按列宽裁剪把「整批失败」降级为「单条字段被截断」。
     */
    private void applyJobFields(JobPostingEntity entity, JobDto dto, JobClassifyService.Classification cls) {
        entity.setTitle(clip(dto.title(), LEN_TITLE));
        entity.setCompanyName(clip(dto.companyName(), LEN_COMPANY));
        // P1-04：投递链接只允许 http(s)。第三方源是外部输入，一条 javascript: 链接
        // 在前端会被绑到 href/window.open，而 JWT 就在 localStorage 里。
        entity.setApplyUrl(com.example.interview.util.UrlSafety.sanitize(dto.applyUrl()));
        entity.setDescription(dto.description());
        entity.setRequirements(dto.requirements());
        entity.setRecruitType(clip(isBlank(dto.recruitType()) ? "AUTUMN" : dto.recruitType(), LEN_RECRUIT_TYPE));
        entity.setDeadline(dto.deadline());
        entity.setLocation(clip(dto.location(), LEN_LOCATION));
        entity.setSalary(clip(dto.salary(), LEN_SALARY));
        entity.setDegree(clip(JobFieldNormalizer.normalizeDegree(dto.degree()), LEN_DEGREE));
        entity.setExperience(clip(JobFieldNormalizer.normalizeExperience(dto.experience()), LEN_EXPERIENCE));
        entity.setActive(true);

        // 行业/职位类型：优先用平台数据，缺失时用 AI/规则分类补全
        entity.setIndustry(clip(!isBlank(dto.industry()) ? dto.industry()
                : (cls != null && !isBlank(cls.industry()) ? cls.industry() : entity.getIndustry()), LEN_INDUSTRY));
        entity.setJobType(clip(!isBlank(dto.jobType()) ? dto.jobType()
                : (cls != null && !isBlank(cls.jobType()) ? cls.jobType() : entity.getJobType()), LEN_JOB_TYPE));
        entity.setTags(clip(!isBlank(dto.tags()) ? dto.tags()
                : (cls != null && !isBlank(cls.tags()) ? cls.tags() : entity.getTags()), LEN_TAGS));
        if (wasClipped(dto)) {
            log.warn("岗位字段超出列宽已截断：platform={} externalId={}", entity.getPlatform(), entity.getExternalId());
        }
    }

    // ── 与 JobPostingEntity 的 @Column(length) 一一对应（改实体时必须同步）──
    private static final int LEN_TITLE = 200;
    private static final int LEN_COMPANY = 200;
    private static final int LEN_INDUSTRY = 50;
    private static final int LEN_JOB_TYPE = 50;
    private static final int LEN_LOCATION = 100;
    private static final int LEN_SALARY = 100;
    private static final int LEN_DEGREE = 50;
    private static final int LEN_EXPERIENCE = 50;
    private static final int LEN_RECRUIT_TYPE = 20;
    private static final int LEN_TAGS = 500;
    private static final int LEN_EXTERNAL_ID = 128;
    private static final int LEN_PLATFORM = 50;

    /**
     * 按**字符**（码点）裁剪，代理对安全 —— 按 {@code String.length()} 裁会把 emoji
     * 切成半个字符，落库后是乱码，而 PostgreSQL 的 VARCHAR(n) 计数也是字符而非字节。
     */
    static String clip(String value, int maxChars) {
        if (value == null) {
            return null;
        }
        if (value.codePointCount(0, value.length()) <= maxChars) {
            return value;
        }
        int end = value.offsetByCodePoints(0, maxChars);
        return value.substring(0, end);
    }

    /** 诊断用：判断**输入**是否发生过截断（必须在裁剪前判断，裁完再判永远是 false） */
    private static boolean wasClipped(JobDto dto) {
        return over(dto.title(), LEN_TITLE) || over(dto.companyName(), LEN_COMPANY)
                || over(dto.location(), LEN_LOCATION) || over(dto.salary(), LEN_SALARY)
                || over(dto.industry(), LEN_INDUSTRY) || over(dto.jobType(), LEN_JOB_TYPE)
                || over(dto.degree(), LEN_DEGREE) || over(dto.experience(), LEN_EXPERIENCE)
                || over(dto.recruitType(), LEN_RECRUIT_TYPE) || over(dto.tags(), LEN_TAGS)
                || over(dto.externalId(), LEN_EXTERNAL_ID);
    }

    private static boolean over(String value, int maxChars) {
        return value != null && value.codePointCount(0, value.length()) > maxChars;
    }

    /** 岗位详情（仅返回有效岗位） */
    public JobPostingEntity findById(Long id) {
        return repository.findById(id).filter(j -> Boolean.TRUE.equals(j.getActive())).orElse(null);
    }

    /**
     * 多条件筛选搜索（Specification 动态查询）
     * 说明：不使用 @Query 的 ":param IS NULL OR" 模式——PostgreSQL 无法推断
     * NULL 参数类型导致生产 500（H2 本地正常），Specification 无此问题。
     *
     * @param recruitType AUTUMN 秋招 / SPRING 春招 / SOCIAL 社招 / INTERN 实习 /
     *                    TARGETED 定向专项 / null 全部
     */
    public Page<JobPostingEntity> search(String keyword, String industry, String jobType,
                                         String location, String recruitType, String source,
                                         String degree, String experience,
                                         int page, int size) {
        return search(keyword, industry, jobType, location, recruitType, source, degree, experience,
                null, page, size);
    }

    /**
     * 岗位检索（v1.38.0 增加 overseas 分栏条件）
     *
     * <p>保留上面 10 参数的重载：既有的智能体工具、简历匹配降级路径与测试都按旧签名调用，
     * 全部迁移到新签名的收益（少改 20 处 mock 桩）不足以抵消回归风险。
     *
     * @param overseas true 仅海外/远程数据源；false 仅国内数据源；null 不限。
     *                 数据同库同表，仅按来源类别隔离——国内求职者按「秋招」筛选时
     *                 不会再被欧美远程岗位稀释。
     */
    public Page<JobPostingEntity> search(String keyword, String industry, String jobType,
                                         String location, String recruitType, String source,
                                         String degree, String experience, Boolean overseas,
                                         int page, int size) {
        return search(keyword, industry, jobType, location, recruitType, source, degree, experience,
                overseas, false, page, size);
    }

    /**
     * 岗位检索（N2 · 默认隐藏已截止）。
     *
     * @param hideExpired true 时排除**已截止**岗位（deadline 非空且早于今天）；
     *                    保留「长期有效」（deadline 为空）与在招岗位。
     *                    过滤放在查询层而非前端逐页隐藏 —— 后端把已截止沉到最后，
     *                    前端隐藏会让「共 N 条」与实际可见条数对不上。
     *                    默认 false，保持既有调用方（智能体工具等）行为不变。
     */
    public Page<JobPostingEntity> search(String keyword, String industry, String jobType,
                                         String location, String recruitType, String source,
                                         String degree, String experience, Boolean overseas,
                                         boolean hideExpired, int page, int size) {
        // 列表缓存（v1.96.0）：key 必须覆盖全部入参，否则不同筛选条件会互相串结果
        String cacheKey = String.join("|",
                String.valueOf(page), String.valueOf(size), String.valueOf(hideExpired),
                String.valueOf(overseas), nz(keyword), nz(industry), nz(jobType), nz(location),
                nz(recruitType), nz(source), nz(degree), nz(experience));
        if (listCacheTtlMs > 0) {
            CachedList hit = listCache.get(cacheKey);
            if (hit != null && hit.expiresAt() > System.currentTimeMillis()) {
                recordListCacheHit();
                return hit.page();
            }
            recordListCacheMiss();
        }
        var spec = org.springframework.data.jpa.domain.Specification.where(emptySpec());
        if (!isBlank(keyword)) {
            // 转义 LIKE 通配符（% _ \），避免用户输入破坏精确匹配语义
            String kw = escapeLike(keyword.trim().toLowerCase());
            String pattern = "%" + kw + "%";
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.get("title")), pattern, '\\'),
                    cb.like(cb.lower(root.get("companyName")), pattern, '\\'),
                    cb.like(cb.lower(root.get("tags")), pattern, '\\')));
        }
        if (!isBlank(industry)) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("industry"), industry.trim()));
        }
        if (!isBlank(jobType)) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("jobType"), jobType.trim()));
        }
        if (!isBlank(location)) {
            spec = spec.and((root, query, cb) -> cb.like(root.get("location"), "%" + location.trim() + "%"));
        }
        if (!isBlank(recruitType)) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("recruitType"), recruitType.trim()));
        }
        if (!isBlank(source)) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("platform"), source.trim()));
        }
        // v1.38.0：海外/远程分栏。海外源清单由适配器自己声明（JobPlatformAdapter#overseas），
        // 而不是在查询层硬编码平台名——将来新增海外源无需改动这里
        if (overseas != null) {
            List<String> overseasNames = overseasPlatforms();
            if (!overseasNames.isEmpty()) {
                if (overseas) {
                    spec = spec.and((root, query, cb) -> root.get("platform").in(overseasNames));
                } else {
                    spec = spec.and((root, query, cb) -> cb.not(root.get("platform").in(overseasNames)));
                }
            }
        }
        // v1.26.0：学历/经验精确筛选（值来自 meta 中的去重列表，与入库值一致）
        if (!isBlank(degree)) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("degree"), degree.trim()));
        }
        if (!isBlank(experience)) {
            spec = spec.and((root, query, cb) -> cb.equal(root.get("experience"), experience.trim()));
        }
        spec = spec.and((root, query, cb) -> cb.isTrue(root.get("active")));
        // N2（默认隐藏已截止）：排除 deadline 非空且早于今天的岗位，
        // 保留「长期有效」（deadline 为空）与在招（deadline ≥ 今天）。
        // 放在查询层做，避免前端逐页隐藏导致「共 N 条」与实际可见条数对不上。
        LocalDate today = LocalDate.now();
        if (hideExpired) {
            spec = spec.and((root, query, cb) -> cb.or(
                    cb.isNull(root.get("deadline")),
                    cb.greaterThanOrEqualTo(root.get("deadline"), today)));
        }
        // 排序（Y-03）：分三段，**已截止的岗位沉到最后**——
        //   ① 在招（deadline ≥ 今天）：最前
        //   ② 无截止日期（持续招聘）：居中
        //   ③ 已截止（deadline < 今天）：沉底
        //   段内再按截止日期升序（临期优先），最后按更新时间倒序。
        // ⚠️ 为什么把排序从 Pageable 挪进 Specification：
        //   原实现是 `Order.asc("deadline").nullsLast()`，即**越早越靠前**——
        //   于是「2026-09-30 已过期」会排到「2026-12-31 在招」之前（这正是 Y-03 的线上表现）。
        //   而「已截止沉底」无法用 Sort.Order 表达（属性排序写不了 CASE），只能用
        //   query.orderBy(CASE...)；且 SimpleJpaRepository 对**带 Sort 的 Pageable**会在
        //   spec 求值之后用 Pageable 的排序整体覆盖 query.orderBy，故这里给 Pageable
        //   传 unsorted，把排序全部交给 Specification。
        spec = spec.and((root, query, cb) -> {
            // count 查询的结果类型是 Long，带 order by 无意义（部分方言还会报错）；
            // 仅当结果类型就是岗位实体时才注入排序。
            if (query.getResultType() == JobPostingEntity.class) {
                query.orderBy(
                        cb.asc(cb.selectCase()
                                .when(cb.lessThan(root.get("deadline"), today), 2) // 已截止 → 沉底
                                .when(cb.isNull(root.get("deadline")), 1)          // 无截止日期 → 居中
                                .otherwise(0)),                                    // 在招 → 最前
                        cb.asc(root.get("deadline")),
                        cb.desc(root.get("updatedAt")));
            }
            return cb.conjunction();
        });
        var pageable = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 50));
        Page<JobPostingEntity> result = repository.findAll(spec, pageable);
        if (listCacheTtlMs > 0) {
            if (listCache.size() >= LIST_CACHE_MAX_ENTRIES) {
                listCache.clear();
            }
            listCache.put(cacheKey, new CachedList(result, System.currentTimeMillis() + listCacheTtlMs));
        }
        return result;
    }

    /** 缓存 key 的空值归一：null 与空串在筛选语义上完全等价，合并成一个 key 可提高命中率 */
    private static String nz(String v) {
        return v == null ? "" : v;
    }

    /** 列表缓存条目：分页结果 + 过期时间戳（毫秒） */
    private record CachedList(Page<JobPostingEntity> page, long expiresAt) {
    }

    private static org.springframework.data.jpa.domain.Specification<JobPostingEntity> emptySpec() {
        return (root, query, cb) -> cb.conjunction();
    }
    /**
     * 筛选面板元数据：行业/职位类型/学历/经验/来源/各招聘类型数量/最近更新时间。
     *
     * @param overseas 分栏口径（P2-08）：true 仅统计海外源、false 仅统计国内源、null 不限。
     *                 此前 recruitCounts 恒为全局聚合，导致「全部国内」分栏下显示「社招 1883」
     *                 而该分栏实际只有 71 条——用户点进去会怀疑数据丢了或分页失效。
     */
    public Map<String, Object> meta(Boolean overseas) {
        String cacheKey = overseas == null ? "all" : overseas.toString();
        long now = System.currentTimeMillis();
        CachedMeta cached = metaCache.get(cacheKey);
        if (cached != null && cached.expiresAt() > now) {
            return cached.data();
        }
        Map<String, Object> fresh = computeMeta(overseas);
        // 计数依赖「今天」（已截止岗位被排除），因此缓存最晚只能活到次日 00:00——
        // 固定 TTL 会在跨天后继续返回昨天的口径，chips 数字与列表对不上。
        metaCache.put(cacheKey, new CachedMeta(fresh, Math.min(now + META_CACHE_TTL_MS, startOfNextDayMillis())));
        return fresh;
    }

    /** 次日 00:00 的毫秒时间戳（按 JVM 默认时区，与 {@code LocalDate.now()} 同源） */
    private static long startOfNextDayMillis() {
        return LocalDate.now().plusDays(1)
                .atStartOfDay(java.time.ZoneId.systemDefault())
                .toInstant().toEpochMilli();
    }

    /** 缓存条目：结果 + 过期时间戳（毫秒） */
    private record CachedMeta(Map<String, Object> data, long expiresAt) {
    }

    /**
     * 实际计算 meta（缓存未命中时调用）。
     *
     * <p>注意：返回的 Map 会被缓存并多次下发，调用方**不得修改**其中的集合。
     */
    private Map<String, Object> computeMeta(Boolean overseas) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("industries", repository.findDistinctIndustries());
        meta.put("jobTypes", repository.findDistinctJobTypes());
        meta.put("sources", repository.findDistinctPlatforms());
        meta.put("degrees", repository.findDistinctDegrees());
        meta.put("experiences", repository.findDistinctExperiences());

        // 各招聘类型计数：与当前分栏口径保持一致（P2-08），且与列表 hideExpired 口径一致（F-10-c）
        List<String> overseasSources = overseasPlatforms();
        LocalDate today = LocalDate.now();
        List<Object[]> rows;
        if (overseas == null || overseasSources.isEmpty()) {
            // 不分栏，或系统未声明任何海外源（此时分栏过滤无意义）→ 维持全局口径
            rows = repository.countUnexpiredByRecruitType(today);
        } else if (overseas) {
            rows = repository.countUnexpiredByRecruitTypeInPlatforms(today, overseasSources);
        } else {
            rows = repository.countUnexpiredByRecruitTypeNotInPlatforms(today, overseasSources);
        }
        Map<String, Long> recruitCounts = new LinkedHashMap<>();
        for (Object[] row : rows) {
            recruitCounts.put(String.valueOf(row[0]), (Long) row[1]);
        }
        meta.put("recruitCounts", recruitCounts);

        // v1.38.0：海外/远程分栏元数据——前端据此渲染「海外远程」Tab 与角标，
        // 也用于在来源 chips 上区分海外源
        meta.put("overseasSources", overseasSources);
        meta.put("overseasCount", overseasSources.isEmpty() ? 0L : repository.countUnexpiredByPlatformIn(today, overseasSources));

        LocalDateTime last = repository.findLastUpdatedAt();
        meta.put("lastUpdatedAt", last == null ? null : last.toString());
        return meta;
    }

    /**
     * 全部数据源状态（v1.37.0 建立，v1.38.0 补充海外标识与健康信息）
     *
     * <p>返回每个适配器的展示名、启用状态、是否海外源，以及最近一次拉取的健康快照。
     * 注意第三方 HTTP 适配器的 platform() 返回聚合名「第三方平台」，其实际入库是按各渠道名
     * 展开的——管理后台会把它标注为「按渠道展开」，避免运营者以为有一个叫「第三方平台」
     * 的来源却没有数据。
     */
    public List<Map<String, Object>> platformStatus() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (JobPlatformAdapter a : adapters) {
            String name = a.platform();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("platform", name);
            row.put("enabled", a.isEnabled());
            row.put("aggregate", a == httpAdapter);
            row.put("overseas", a.overseas());
            row.put("health", healthRegistry.get(name));
            // v1.107.0：熔断/隔离状态——管理后台据此展示「自动停用 / 已隔离 / 多久后重试」
            row.put("autoDisabled", healthRegistry.isAutoDisabled(name));
            row.put("circuitOpen", healthRegistry.isCircuitOpen(name));
            row.put("cooldownRemainingMs", healthRegistry.circuitRemainingMs(name));
            row.put("quarantined", healthRegistry.isQuarantined(name));
            rows.add(row);
        }
        return rows;
    }

    /**
     * 人工解除某个数据源的熔断/隔离（管理后台「重置」）。
     *
     * @return 该平台是否为当前已声明的数据源（false 表示平台名不认识，调用方应返回 404）
     */
    public boolean resetSourceCircuit(String platform) {
        if (platform == null || platform.isBlank()) {
            return false;
        }
        boolean declared = adapters.stream().anyMatch(a -> platform.equals(a.platform()));
        if (!declared) {
            return false;
        }
        healthRegistry.resetCircuit(platform);
        log.info("管理后台手动重置数据源熔断/隔离：{}", platform);
        return true;
    }

    /**
     * 海外 / 远程数据源展示名清单（v1.38.0）
     *
     * <p>供「海外远程」分栏与筛选使用。由适配器声明而非硬编码平台名，
     * 新增海外源时这里自动跟随。
     */
    public List<String> overseasPlatforms() {
        List<String> names = new ArrayList<>();
        for (JobPlatformAdapter a : adapters) {
            if (a.overseas()) {
                names.add(a.platform());
            }
        }
        return names;
    }

    /** 需要告警的数据源（最近一次失败，或连续失败 ≥ 2 次），供管理后台总览横幅使用 */
    public List<JobSourceHealthRegistry.Health> sourceAlerts() {
        return healthRegistry.alerts();
    }

    /**
     * 当前「仍在维护」的全部来源名（v1.107.0）。
     *
     * <p>= 全部适配器的 platform() + 第三方聚合器按渠道名入库的那些名字。
     * 库里有、但不在此集合中的 platform 才算「已下线来源」——不能只看适配器名字，
     * 否则配置过的第三方渠道会被误判为已下线（它们的数据用渠道展示名入库）。
     */
    public java.util.Set<String> declaredPlatformNames() {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        for (JobPlatformAdapter a : adapters) {
            names.add(a.platform());
        }
        names.addAll(httpAdapter.configuredNames());
        return names;
    }

    /** 定时刷新调度（由 JobRefreshScheduler 调用与手动接口共用） */
    public List<String> enabledPlatforms() {
        List<String> names = new ArrayList<>();
        for (JobPlatformAdapter a : adapters) {
            if (a.isEnabled()) {
                names.add(a.platform());
            }
        }
        return names;
    }

    HttpJobPlatformAdapter httpAdapter() {
        return httpAdapter;
    }

    /** 全部有效岗位（供简历匹配推荐） */
    public List<JobPostingEntity> activeJobs() {
        return repository.findByActiveTrue();
    }

    /**
     * 按技能词预筛有效岗位（B-05，v1.65.x）。
     *
     * <p><b>为什么需要它</b>：简历匹配此前把**全部**有效岗位（13 源聚合，可达数千～上万条）
     * 载入内存再逐条打分，每次匹配都全量加载。而 {@code JobMatchService.match} 对
     * 「零技能命中」的岗位本就 {@code continue} 丢弃——因此在 DB 侧按简历技能缩小候选集，
     * **结果集与全量匹配一致**，却把候选量从「全表」降到「含相关技能的岗位」。
     *
     * <p>⚠️ v1.66.1（R10-01）：**字段集合必须与 {@code JobMatchService.concat(job)} 完全对齐**，
     * 否则「技能只出现在被漏掉的那个字段」的岗位会被预筛**静默丢弃**，结果集不再等价。
     * `concat` 拼接的是 title / tags / description / requirements / **jobType** 五个字段，
     * 此前这里只覆盖了前四个，**漏了 `jobType`** —— 而 `jobType` 是真实填充的字段
     * （`HttpJobPlatformAdapter` 读 `jobType/category/positionType`；RemoteOK / Remotive /
     * WeWorkRemotely / HN Who is hiring / 科技公司官方板 / V2EX / 电鸭 / 美团 / Workday 系
     * 各自有 `jobTypeOf()`；`JobClassifyService` 还会用 AI 生成），完全可能承载
     * 「Java 开发」这类技能词。（原文举的 Arbeitnow / Himalayas 两例已于 v1.89.0 随适配器删除，
     * 但**结论不变**：jobType 必须参与预筛。）
     *
     * <p>匹配口径与 {@code JobMatchService.SKILL_MATCHERS} 对齐（大小写不敏感子串）：DB 侧只要
     * **足够宽松**即可（宁多勿漏），精确的词边界判定仍由内存匹配负责，不会改变最终得分。
     *
     * @param skills 简历技能画像（小写）；为空则退回全量（调用方保证非空，此分支仅兜底）
     */
    public List<JobPostingEntity> activeJobsMatchingSkills(java.util.Collection<String> skills) {
        if (skills == null || skills.isEmpty()) {
            return activeJobs();
        }
        // 先收集每个技能一个「五列 OR」谓词，再整体 OR 成技能组，最后与 active 做 AND。
        // ⚠️ 若直接在 active 谓词上反复 .or(...)，左结合会变成 active OR skill1 OR skill2 ——
        // 那会把「已下架但命中技能」的岗位也带出来（active 条件被 OR 短路掉）。
        java.util.List<org.springframework.data.jpa.domain.Specification<JobPostingEntity>> skillSpecs =
                new java.util.ArrayList<>();
        // P2-05：技能数不设上限时会产生 5×N 个 `%kw%` 谓词——前后通配无法走索引，
        // 技能越多查询越慢。这里只取传入顺序的前 N 个（由 JobMatchService.extractSkills 的
        // 词表遍历顺序决定，稳定可复现），更多技能不会丢分——内存匹配仍对候选做全量打分。
        int used = 0;
        for (String raw : skills) {
            if (isBlank(raw)) {
                continue;
            }
            if (used++ >= MAX_DB_SKILL_PREDICATES) {
                break;
            }
            // DB 侧只做「至少出现该技能子串」的宽松过滤；精确词边界留给内存匹配。
            // 技能画像来自 SKILL 词表（纯字母/中文），无 LIKE 通配符，escapeLike 仍是防御性写法。
            String pattern = "%" + escapeLike(raw.trim().toLowerCase()) + "%";
            skillSpecs.add((root, query, cb) -> cb.or(
                    cb.like(cb.lower(root.get("title")), pattern, '\\'),
                    cb.like(cb.lower(root.get("tags")), pattern, '\\'),
                    cb.like(cb.lower(root.get("description")), pattern, '\\'),
                    cb.like(cb.lower(root.get("requirements")), pattern, '\\'),
                    // R10-01：jobType 也在 JobMatchService.concat 的拼接范围内，漏掉会导致结果集不等价
                    cb.like(cb.lower(root.get("jobType")), pattern, '\\')));
        }
        if (skillSpecs.isEmpty()) {
            return activeJobs();
        }
        var skillGroup = skillSpecs.get(0);
        for (int i = 1; i < skillSpecs.size(); i++) {
            skillGroup = skillGroup.or(skillSpecs.get(i));
        }
        var active = org.springframework.data.jpa.domain.Specification
                .<JobPostingEntity>where((root, query, cb) -> cb.isTrue(root.get("active")));
        // P2-05：结果必须有上限。内存打分是 O(岗位数 × 技能数)，不设界时随库增长；
        // 按 updatedAt 倒序取「最近刷新过的」岗位（数据库里 99% 的岗位是本轮刚 upsert 的）。
        var pageable = PageRequest.of(0, MAX_MATCH_CANDIDATES,
                org.springframework.data.domain.Sort.by(
                        org.springframework.data.domain.Sort.Direction.DESC, "updatedAt"));
        return repository.findAll(active.and(skillGroup), pageable).getContent();
    }

    /** DB 预筛参与的技能上限（每个技能 5 个 LIKE 谓词，前后通配无法走索引） */
    private static final int MAX_DB_SKILL_PREDICATES = 8;

    /** 内存匹配候选上限（与下游 JobMatchService 的 top-N 相比留足余量） */
    private static final int MAX_MATCH_CANDIDATES = 300;

    /**
     * 有效岗位总数（v1.38.0）。
     *
     * <p>供智能体在「没找到」时如实说明库里究竟有多少岗位，用户据此能判断
     * 是「确实没有这类岗位」还是「筛选条件太窄」，而不是误以为平台空空如也。
     * 用 count 查询而非 {@code activeJobs().size()}——后者会把全部岗位实体拉进内存。
     */
    public long activeJobCount() {
        return repository.countByActiveTrue();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** LIKE 通配符转义（防止用户输入 % _ \ 破坏匹配语义） */
    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    /**
     * 去重键：归一化空白后的 公司|岗位|地点，用于跨数据源去重。
     *
     * <p><b>为什么必须带地点</b>：Workday 类租户会把同一个职位按城市重复挂
     * （实测 NVIDIA 245 条中国岗位里有 14 组同名，其中 11 条落在同一页同一轮）。
     * 只按「公司|岗位」去重会把它们折叠成一条 → 每轮丢 0~3 条，整个轮转周期
     * 累计丢 11/245 ≈ 4.5%。同一职位在不同城市是不同的投递选项，不该合并。
     *
     * <p>代价：跨源去重时若两个源对同一岗位的地点写法不同（「北京」vs「北京市」），
     * 会各展示一条。相比「岗位直接消失」，重复展示是更可接受的失败方向。
     */
    private static String dedupKey(JobDto dto) {
        String company = dto.companyName() == null ? "" : dto.companyName().trim().replaceAll("\\s+", " ");
        String title = dto.title() == null ? "" : dto.title().trim().replaceAll("\\s+", " ");
        String location = dto.location() == null ? "" : dto.location().trim().replaceAll("\\s+", " ");
        return company + "|" + title + "|" + location;
    }
}
