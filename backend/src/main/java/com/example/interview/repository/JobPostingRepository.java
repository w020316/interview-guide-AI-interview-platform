package com.example.interview.repository;

import com.example.interview.entity.JobPostingEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 岗位信息 Repository（招聘信息智能体）
 * 筛选查询统一走单条 @Query，避免内存过滤与 N+1
 */
public interface JobPostingRepository extends JpaRepository<JobPostingEntity, Long>, org.springframework.data.jpa.repository.JpaSpecificationExecutor<JobPostingEntity> {

    /** 幂等 upsert 依据 */
    Optional<JobPostingEntity> findByPlatformAndExternalId(String platform, String externalId);

    /**
     * 批量幂等 upsert 依据（P1/S-03）：一次 IN 查询取回存量实体，
     * 消除逐条 findByPlatformAndExternalId 造成的 N+1 查询
     */
    List<JobPostingEntity> findByPlatformAndExternalIdIn(String platform, Collection<String> externalIds);

    /** 全部有效岗位（供简历匹配推荐） */
    List<JobPostingEntity> findByActiveTrue();

    /** 有效岗位数量（管理后台总览） */
    long countByActiveTrue();

    /** 筛选面板元数据：有效岗位的行业去重列表 */
    @Query("SELECT DISTINCT j.industry FROM JobPostingEntity j WHERE j.active = true AND j.industry IS NOT NULL ORDER BY j.industry")
    List<String> findDistinctIndustries();

    /** 筛选面板元数据：有效岗位的职位类型去重列表 */
    @Query("SELECT DISTINCT j.jobType FROM JobPostingEntity j WHERE j.active = true AND j.jobType IS NOT NULL ORDER BY j.jobType")
    List<String> findDistinctJobTypes();

    /** 筛选面板元数据：有效岗位的数据来源去重列表 */
    @Query("SELECT DISTINCT j.platform FROM JobPostingEntity j WHERE j.active = true ORDER BY j.platform")
    List<String> findDistinctPlatforms();

    /** 筛选面板元数据：有效岗位的学历要求去重列表（v1.26.0） */
    @Query("SELECT DISTINCT j.degree FROM JobPostingEntity j WHERE j.active = true AND j.degree IS NOT NULL ORDER BY j.degree")
    List<String> findDistinctDegrees();

    /** 筛选面板元数据：有效岗位的经验要求去重列表（v1.26.0） */
    @Query("SELECT DISTINCT j.experience FROM JobPostingEntity j WHERE j.active = true AND j.experience IS NOT NULL ORDER BY j.experience")
    List<String> findDistinctExperiences();

    /**
     * 各招聘类型数量统计（管理后台总览）。
     *
     * <p>此处**刻意不加截止日期过滤**：管理端同屏还展示 {@code countByActiveTrue()}，
     * 两张数字必须能对上。用户侧的角标请用带 {@code Unexpired} 的变体。
     */
    @Query("SELECT j.recruitType, COUNT(j) FROM JobPostingEntity j WHERE j.active = true AND j.recruitType IS NOT NULL GROUP BY j.recruitType")
    List<Object[]> countByRecruitType();

    /**
     * 各招聘类型数量统计（秋招/社招/实习 Tab 角标）——**仅计未截止**。
     *
     * <p><b>为什么带 {@code today}</b>：角标数字必须与列表在 {@code hideExpired=true}
     * （前端默认）下能翻到的条数一致。此前只过滤 {@code active}，已截止但尚未被
     * 60 天规则下架的岗位仍计入，导致「chip 显示 N，点进去只有 M &lt; N」。
     * 口径统一为：有效 = {@code active 且未截止}。
     */
    @Query("SELECT j.recruitType, COUNT(j) FROM JobPostingEntity j WHERE j.active = true AND j.recruitType IS NOT NULL AND (j.deadline IS NULL OR j.deadline >= :today) GROUP BY j.recruitType")
    List<Object[]> countUnexpiredByRecruitType(@Param("today") LocalDate today);

    /**
     * 各招聘类型数量统计（**仅限指定来源**，P2-08）。
     * 用于「海外远程」分栏：计数须与该分栏的实际结果一致（含「未截止」口径）。
     */
    @Query("SELECT j.recruitType, COUNT(j) FROM JobPostingEntity j WHERE j.active = true AND j.recruitType IS NOT NULL AND (j.deadline IS NULL OR j.deadline >= :today) AND j.platform IN :platforms GROUP BY j.recruitType")
    List<Object[]> countUnexpiredByRecruitTypeInPlatforms(@Param("today") LocalDate today,
                                                          @Param("platforms") Collection<String> platforms);

    /**
     * 各招聘类型数量统计（**排除指定来源**，P2-08）。
     * 用于「全部国内」等国内分栏。调用方须保证 platforms 非空（JPQL 的 NOT IN 空集合无效）。
     */
    @Query("SELECT j.recruitType, COUNT(j) FROM JobPostingEntity j WHERE j.active = true AND j.recruitType IS NOT NULL AND (j.deadline IS NULL OR j.deadline >= :today) AND j.platform NOT IN :platforms GROUP BY j.recruitType")
    List<Object[]> countUnexpiredByRecruitTypeNotInPlatforms(@Param("today") LocalDate today,
                                                             @Param("platforms") Collection<String> platforms);

    /**
     * 指定来源集合的未截止有效岗位数（v1.38.0，「海外远程」分栏 Tab 角标）。
     *
     * <p>来源清单由适配器声明，因此这里用 IN 查询而不是给 platform 打布尔列——
     * 新增海外源只需适配器覆写 {{@link com.example.interview.service.job.JobPlatformAdapter#overseas()}}。
     * 「未截止」口径与列表 {@code hideExpired} 一致，否则角标同样会虚高。
     */
    @Query("SELECT COUNT(j) FROM JobPostingEntity j WHERE j.active = true AND (j.deadline IS NULL OR j.deadline >= :today) AND j.platform IN :platforms")
    long countUnexpiredByPlatformIn(@Param("today") LocalDate today,
                                    @Param("platforms") Collection<String> platforms);

    /** 最新一次数据更新时间 */
    @Query("SELECT MAX(j.updatedAt) FROM JobPostingEntity j")
    LocalDateTime findLastUpdatedAt();

    // ── 管理后台数据源视图（v1.37.0）──

    /**
     * 数据源维度统计：平台 -> 岗位总数 / 有效数。
     * 用于管理后台展示「岗位都来自哪些数据源、各自贡献多少、有多少已失效」。
     */
    @Query("SELECT j.platform, COUNT(j), SUM(CASE WHEN j.active = true THEN 1 ELSE 0 END) "
            + "FROM JobPostingEntity j GROUP BY j.platform ORDER BY COUNT(j) DESC")
    List<Object[]> countGroupByPlatform();

    /** 各数据源最近一次入库/更新时间（判断该源是否还在正常产出） */
    @Query("SELECT j.platform, MAX(j.updatedAt) FROM JobPostingEntity j GROUP BY j.platform")
    List<Object[]> findLastUpdatedAtByPlatform();

    /**
     * 指定时间后创建的岗位时间戳。
     *
     * <p>近 N 天趋势刻意不在 SQL 里按天分组：`DATE()` / `CAST(... AS date)` 在
     * H2（本地/测试）与 PostgreSQL（生产）上的写法不一致，容易「本地绿、线上红」。
     * 改为取回时间戳后在 Java 侧归组，方言无关且数据量可控。
     */
    @Query("SELECT j.createdAt FROM JobPostingEntity j WHERE j.createdAt >= :since")
    List<LocalDateTime> findCreatedAtSince(@Param("since") LocalDateTime since);

    /** 清理长期失效数据：截止日期已过 N 天的岗位批量下架（active=false） */
    @Modifying
    @Query("UPDATE JobPostingEntity j SET j.active = false WHERE j.active = true AND j.deadline < :date")
    int deactivateExpired(@Param("date") LocalDate date);

    /**
     * 长期未刷新的第三方岗位 → <b>下架</b>（P1-6，2026-10-21）。
     *
     * <p><b>为什么不再直接 DELETE</b>：外部源是按页抓取的，一轮抓不到某条岗位有很多原因
     * （翻页没轮到它、上游临时抖动、该源当天被限流）。此前 60 天一到就物理删除，
     * 于是「抓不到」被永久固化成「岗位消失」，且没有任何恢复路径——这正是国内岗位
     * 越刷越少的自衰减机制链。改成下架后：岗位只是从列表消失，数据仍在库里；
     * 一旦重新抓到，{@code JobAgentService#applyJobFields} 会把 {@code active} 置回 true
     * （upsert 复活），用户视角就是「又出现了」。
     *
     * <p>{@code AND j.active = true}：只统计「本次真正被下架」的行数，
     * 否则每轮都把已下架的再算一遍，日志上的「下架 N 条」会长期虚高、失去观测价值。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE JobPostingEntity j SET j.active = false "
            + "WHERE j.platform <> :builtin AND j.updatedAt < :threshold AND j.active = true")
    int deactivateStaleThirdParty(@Param("builtin") String builtin,
                                 @Param("threshold") LocalDateTime threshold);

    /**
     * 已退休数据源的存量岗位 → <b>批量下架</b>（v1.89.0，2026-10-29）。
     *
     * <p><b>为什么需要它</b>：适配器被删除后，该 platform 的历史岗位仍然 {@code active=true}。
     * 而「海外源清单」是由适配器声明推导的（{@code JobAgentService#overseasPlatforms()}），
     * 名字从清单里一消失，这些岗位就会被 {@code overseas=false} 的 {@code NOT IN} 判据
     * 当成**国内岗位**显示出来——比「不显示」错得更离谱。同时
     * {@code findDistinctPlatforms()} 仍会把它们列进「数据来源」筛选，点进去必然空列表。
     *
     * <p><b>为什么是 {@code UPDATE active=false} 而不是 {@code DELETE}</b>：下架可恢复——
     * 恢复只需要把 {@code active} 改回 true（或临时改回 {@link #deactivateByPlatforms} 的平台清单）。
     * 物理删除没有任何回退路径，且这些行里仍有可用的岗位正文与直达链接。
     *
     * <p>{@code AND j.active = true}：只统计「本次真正被下架」的行数，让日志里的
     * 「下架 N 条」具备观测价值（第二次调用必须是 0，即幂等）。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE JobPostingEntity j SET j.active = false WHERE j.platform IN :platforms AND j.active = true")
    int deactivateByPlatforms(@Param("platforms") Collection<String> platforms);

    /** 物理清理长期未刷新的非内置数据（P1-6：阈值由 60 天放宽到 180 天，仅作最终清理） */
    @Modifying
    @Query("DELETE FROM JobPostingEntity j WHERE j.platform <> :builtin AND j.updatedAt < :date")
    int deleteStaleThirdParty(@Param("builtin") String builtin, @Param("date") LocalDateTime date);

    /**
     * 清理「已下线来源」的无效存量（v1.107.0，数据治理）。
     *
     * <p>只删 {@code active = false} 且 {@code updatedAt < cutoff} 的行：有效行与近期更新过的行
     * 一律不动，把「暂时失效」与「确定下线且已久未更新」分开。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM JobPostingEntity j WHERE j.platform = :platform AND j.active = false AND j.updatedAt < :cutoff")
    int deleteInactiveByPlatformBefore(@Param("platform") String platform,
                                       @Param("cutoff") LocalDateTime cutoff);

    /**
     * 历史重复岗位 → <b>下架</b>（v1.94.0，体验审计 #3）。
     *
     * <p><b>为什么需要它</b>：{@code refreshJobs} 的跨源去重（dedupKey）只防「本轮新插入」，
     * 而库里早已存在的重复行（同 platform + 公司 + 岗位 + 地点、不同 externalId——
     * 例如内置精选数据调整 externalId 生成规则后新旧两行并存）会一直出现在列表里。
     * upsert 键是 (platform, external_id)，对「同岗位不同 id」无能为力，必须在展示口径上收口。
     *
     * <p>规则：同一 platform + companyName + title + location 分组内，仅保留 updatedAt
     * 最新的一行（同时间戳时保留 id 较大者，保证确定性），其余 {@code active = false} 下架。
     * 下架而非删除：与 {@link #deactivateStaleThirdParty} 同一恢复哲学——重新抓到即复活。
     *
     * <p>{@code AND j.active = true}：只统计「本次真正被下架」的行数，幂等（第二次调用必须是 0）。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE JobPostingEntity j SET j.active = false WHERE j.active = true AND EXISTS ("
            + "SELECT k.id FROM JobPostingEntity k WHERE k.active = true "
            + "AND k.platform = j.platform AND k.companyName = j.companyName AND k.title = j.title "
            + "AND COALESCE(k.location, '') = COALESCE(j.location, '') "
            + "AND (k.updatedAt > j.updatedAt OR (k.updatedAt = j.updatedAt AND k.id > j.id)))")
    int deactivateDuplicates();
}
    // 多条件筛选搜索已迁移至 JobAgentService 的 Specification 动态查询
    // （PostgreSQL 无法推断 @Query 中 IS NULL 参数类型，H2 本地正常而生产 500）

