package com.example.interview.controller;

import com.example.interview.entity.JobPostingEntity;
import com.example.interview.repository.InterviewQuestionRepository;
import com.example.interview.repository.InterviewSessionRepository;
import com.example.interview.repository.ResumeRepository;
import com.example.interview.security.JwtUtil;
import com.example.interview.service.JobFavoriteService;
import com.example.interview.service.job.JobAgentService;
import com.example.interview.service.job.JobMatchService;
import com.example.interview.util.PerUserRateLimiter;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link JobAgentController} MockMvc 测试——覆盖收藏之外的端点：
 * 岗位列表/详情/筛选元数据/简历匹配推荐/手动刷新（限流与管理员旁路）。
 * 收藏端点见 {@link JobFavoriteControllerTest}。
 */
@WebMvcTest(controllers = JobAgentController.class,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration")
@DisplayName("招聘信息智能体接口测试")
class JobAgentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JobAgentController controller;

    @MockitoBean
    private JobAgentService jobAgentService;

    @MockitoBean
    private JobFavoriteService jobFavoriteService;

    @MockitoBean
    private JobMatchService jobMatchService;

    @MockitoBean
    private ResumeRepository resumeRepository;

    @MockitoBean
    private InterviewSessionRepository sessionRepository;

    @MockitoBean
    private InterviewQuestionRepository questionRepository;

    @MockitoBean
    private JwtUtil jwtUtil;

    private static final String USER_ID = "1";

    @BeforeEach
    void setUpSecurityContext() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(USER_ID, null, List.of()));
        resetRefreshLimiter();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    /** 清空共享限流器状态，保证刷新用例与执行顺序无关 */
    @SuppressWarnings("unchecked")
    private void resetRefreshLimiter() {
        PerUserRateLimiter limiter = (PerUserRateLimiter)
                ReflectionTestUtils.getField(controller, "refreshLimiter");
        ConcurrentHashMap<String, Object> buckets = (ConcurrentHashMap<String, Object>)
                ReflectionTestUtils.getField(limiter, "buckets");
        buckets.clear();
    }

    @Test
    @DisplayName("GET /api/jobs: 多条件搜索返回分页结果")
    void list_returnsPagedResults() throws Exception {
        JobPostingEntity job = JobPostingEntity.builder()
                .id(1L).platform("内置精选").externalId("e1")
                .title("Java 后端工程师").companyName("阿里巴巴").active(true).build();
        when(jobAgentService.search(any(), any(), any(), any(), any(), any(), any(), any(), any(), anyBoolean(), anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of(job), PageRequest.of(0, 10), 25));

        mockMvc.perform(get("/api/jobs")
                        .param("keyword", "java")
                        .param("industry", "互联网")
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(25))
                .andExpect(jsonPath("$.data.page").value(0))
                .andExpect(jsonPath("$.data.size").value(10))
                .andExpect(jsonPath("$.data.items[0].title").value("Java 后端工程师"));
    }

    @Test
    @DisplayName("GET /api/jobs: overseas 分栏参数透传到检索（v1.38.0 海外远程 Tab）")
    void list_passesOverseasFlag() throws Exception {
        when(jobAgentService.search(any(), any(), any(), any(), any(), any(), any(), any(),
                any(), anyBoolean(), anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of()));

        mockMvc.perform(get("/api/jobs").param("overseas", "true"))
                .andExpect(status().isOk());

        // 参数名/顺序写错会让「海外远程」分栏静默返回国内岗位，这里锁住透传
        verify(jobAgentService).search(any(), any(), any(), any(), any(), any(), any(), any(),
                eq(Boolean.TRUE), anyBoolean(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("GET /api/jobs: 字符不合规的关键词在应用入口被拒（P2-04）")
    void list_rejectsInjectionKeyword() throws Exception {
        // ⚠️ 范围说明（2026-09-23 线上复验修正）：本用例只证明**应用层**白名单生效。
        // 线上 `keyword=' OR 1=1` 会在到达应用之前就被 Render 边缘 WAF 拦掉（返回不带 CORS 头的
        // 403 页面），应用层校验根本没有机会执行 —— 那类输入改由**前端在发请求前**拦截
        //（frontend/src/utils/jobKeyword.ts）。
        //
        // 因此这里用「能穿过网关、但字符不在白名单内」的形状（分号 / 百分号 / 尖括号）验证应用层行为，
        // 避免把「MockMvc 里通过了」误读成「线上也受保护」。
        for (String kw : List.of("a;b", "100%", "a<b")) {
            mockMvc.perform(get("/api/jobs").param("keyword", kw))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value(
                            org.hamcrest.Matchers.containsString("不支持的字符")));
        }

        verify(jobAgentService, never()).search(any(), any(), any(), any(), any(), any(), any(),
                any(), any(), anyBoolean(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("GET /api/jobs: 超长关键词被拒（避免超长查询串触发网关规则）")
    void list_rejectsTooLongKeyword() throws Exception {
        mockMvc.perform(get("/api/jobs").param("keyword", "a".repeat(51)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("过长")));
    }

    @Test
    @DisplayName("GET /api/jobs: 非法 recruitType 返回 400 并给出可选值（P3-03）")
    void list_rejectsUnknownRecruitType() throws Exception {
        mockMvc.perform(get("/api/jobs").param("recruitType", "ZZZ"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("招聘类型取值无效")))
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("秋招(AUTUMN)")));
    }

    @Test
    @DisplayName("GET /api/jobs: 合法 recruitType（含小写）与空值都放行")
    void list_acceptsValidRecruitType() throws Exception {
        when(jobAgentService.search(any(), any(), any(), any(), any(), any(), any(), any(),
                any(), anyBoolean(), anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of()));

        for (String ok : new String[]{"AUTUMN", "spring", "PART_TIME", "", "  "}) {
            mockMvc.perform(get("/api/jobs").param("recruitType", ok))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
        }
    }

    @Test
    @DisplayName("GET /api/jobs: 小写 recruitType 归一为规范 code 后再查询（收口①：放行就必须真能查到）")
    void list_normalizesRecruitTypeToCanonicalCode() throws Exception {
        when(jobAgentService.search(any(), any(), any(), any(), any(), any(), any(), any(),
                any(), anyBoolean(), anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of()));

        // 小写 spring 被校验放行，但底层 cb.equal 大小写敏感——必须归一为 "SPRING"，
        // 否则会出现「校验说合法、查询却 total=0」的静默空结果（P3-03 的原始病症）。
        mockMvc.perform(get("/api/jobs").param("recruitType", "spring"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        verify(jobAgentService).search(any(), any(), any(), any(), eq("SPRING"), any(), any(),
                any(), any(), anyBoolean(), anyInt(), anyInt());

        // 空串表示「不限」，必须原样透传（不得被改成 null，避免动到既有语义）
        org.mockito.Mockito.clearInvocations(jobAgentService);
        mockMvc.perform(get("/api/jobs").param("recruitType", ""))
                .andExpect(status().isOk());
        verify(jobAgentService).search(any(), any(), any(), any(), eq(""), any(), any(),
                any(), any(), anyBoolean(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("GET /api/jobs: 缺失 recruitType 时透传 null，语义为「不限」（不变式）")
    void list_missingRecruitType_passesNull() throws Exception {
        when(jobAgentService.search(any(), any(), any(), any(), any(), any(), any(), any(),
                any(), anyBoolean(), anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of()));

        mockMvc.perform(get("/api/jobs"))
                .andExpect(status().isOk());
        verify(jobAgentService).search(any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.isNull(), any(), any(), any(), any(), anyBoolean(), anyInt(), anyInt());
    }

    @Test
    @DisplayName("GET /api/jobs: size < 1 被显式拒绝（P3-04：此前静默钳成 1 条）")
    void list_rejectsNonPositiveSize() throws Exception {
        for (String bad : new String[]{"-5", "0"}) {
            mockMvc.perform(get("/api/jobs").param("size", bad))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value(400))
                    .andExpect(jsonPath("$.message").value(
                            org.hamcrest.Matchers.containsString("size ≥ 1")));
        }
    }

    @Test
    @DisplayName("GET /api/jobs: size 超过上限仍被钳制而非报错（要得太多是有明确意图的）")
    void list_clampsHugeSize() throws Exception {
        when(jobAgentService.search(any(), any(), any(), any(), any(), any(), any(), any(),
                any(), anyBoolean(), anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of()));

        mockMvc.perform(get("/api/jobs").param("size", "99999"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    @Test
    @DisplayName("GET /api/jobs: C++ / C# / node.js 等真实技术关键词不被白名单误伤")
    void list_allowsCommonTechSymbols() throws Exception {
        when(jobAgentService.search(any(), any(), any(), any(), any(), any(), any(), any(),
                any(), anyBoolean(), anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of()));

        for (String kw : List.of("C++", "C#", "node.js", "Java/Python", "前端 开发", "Vue3.0")) {
            mockMvc.perform(get("/api/jobs").param("keyword", kw))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.code").value(200));
        }
    }

    @Test
    @DisplayName("GET /api/jobs/{id}: 岗位存在返回 200")
    void detail_found_returns200() throws Exception {
        JobPostingEntity job = JobPostingEntity.builder()
                .id(1L).title("Java 后端工程师").companyName("阿里巴巴").active(true).build();
        when(jobAgentService.findById(1L)).thenReturn(job);

        mockMvc.perform(get("/api/jobs/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.title").value("Java 后端工程师"));
    }

    @Test
    @DisplayName("GET /api/jobs/{id}: 岗位不存在或已下架返回 HTTP 404 + code 404（v1.48.0 统一口径）")
    void detail_notFound_returns404() throws Exception {
        when(jobAgentService.findById(999L)).thenReturn(null);

        mockMvc.perform(get("/api/jobs/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.message").value("岗位不存在或已下架"));
    }

    @Test
    @DisplayName("GET /api/jobs/meta: 返回筛选面板元数据")
    void meta_returnsAggregates() throws Exception {
        when(jobAgentService.meta(any())).thenReturn(Map.of(
                "industries", List.of("互联网", "金融"),
                "recruitCounts", Map.of("AUTUMN", 5)));

        mockMvc.perform(get("/api/jobs/meta"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.industries.length()").value(2))
                .andExpect(jsonPath("$.data.recruitCounts.AUTUMN").value(5));
    }

    @Test
    @DisplayName("GET /api/jobs/meta: overseas 透传到服务层（P2-08 分栏计数口径）")
    void meta_passesOverseasFlag() throws Exception {
        when(jobAgentService.meta(any())).thenReturn(Map.of("recruitCounts", Map.of()));

        mockMvc.perform(get("/api/jobs/meta").param("overseas", "false"))
                .andExpect(status().isOk());

        // 「全部国内」分栏必须传 false；漏传会让 chips 退回全局数字（P2-08 的原始缺陷）
        verify(jobAgentService).meta(eq(Boolean.FALSE));
    }

    @Test
    @DisplayName("POST /api/jobs/match: 简历为空返回 400")
    void resumeMatch_blankResume_returns400() throws Exception {
        mockMvc.perform(post("/api/jobs/match")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("resumeText", "   "))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("请提供简历内容"));
    }

    @Test
    @DisplayName("POST /api/jobs/match: 返回匹配岗位与技能画像")
    void resumeMatch_valid_returnsMatches() throws Exception {
        JobPostingEntity job = JobPostingEntity.builder()
                .id(1L).title("Java 后端工程师").companyName("阿里巴巴").active(true).build();
        when(jobAgentService.activeJobsMatchingSkills(any())).thenReturn(List.of(job));
        when(jobMatchService.match(anyString(), anyList(), anyInt()))
                .thenReturn(List.of(new JobMatchService.MatchResult(job, 85, List.of("java"), List.of("kafka"))));
        when(jobMatchService.extractSkills("熟悉 Java 与 Spring"))
                .thenReturn(Set.of("java", "spring"));

        mockMvc.perform(post("/api/jobs/match")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                Map.of("resumeText", "熟悉 Java 与 Spring", "limit", "5"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.topSkills.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].matchScore").value(85))
                .andExpect(jsonPath("$.data.items[0].matchedSkills[0]").value("java"))
                .andExpect(jsonPath("$.data.items[0].job.title").value("Java 后端工程师"));
    }

    /** 构造一次已完成的刷新状态（P2-03 异步契约） */
    private static JobAgentService.RefreshStatus doneStatus(int upserted, int inserted, int updated) {
        return new JobAgentService.RefreshStatus("DONE",
                new JobAgentService.RefreshResult(upserted, inserted, updated, 3, 0, 1),
                null, System.currentTimeMillis());
    }

    /**
     * P2-03（2026-10-30）：刷新改为异步。POST 立刻返回 202 + 任务状态，
     * 前端轮询 /refresh/status —— 避免同步等待超过前端超时后误判失败。
     */
    @Test
    @DisplayName("POST /api/jobs/refresh: 受理后返回 202 + 任务状态")
    void refresh_accepted_returns202() throws Exception {
        when(jobAgentService.startRefreshAsync()).thenReturn(doneStatus(2, 1, 1));

        mockMvc.perform(post("/api/jobs/refresh"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.state").value("DONE"))
                .andExpect(jsonPath("$.data.result.upserted").value(2))
                .andExpect(jsonPath("$.data.result.inserted").value(1))
                .andExpect(jsonPath("$.data.result.updated").value(1))
                .andExpect(jsonPath("$.data.result.expired").value(3))
                .andExpect(jsonPath("$.data.result.removed").value(1));
    }

    @Test
    @DisplayName("GET /api/jobs/refresh/status: 返回当前任务状态")
    void refreshStatus_returnsState() throws Exception {
        when(jobAgentService.refreshStatus()).thenReturn(doneStatus(1, 1, 0));

        mockMvc.perform(get("/api/jobs/refresh/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("DONE"))
                .andExpect(jsonPath("$.data.result.upserted").value(1));
    }

    @Test
    @DisplayName("POST /api/jobs/refresh: 同一用户 5 分钟内重复触发被限流（429）")
    void refresh_userThrottled_returns429() throws Exception {
        // 直接消耗当前用户配额（窗口内 1 次）
        PerUserRateLimiter limiter = (PerUserRateLimiter)
                ReflectionTestUtils.getField(controller, "refreshLimiter");
        limiter.allow(USER_ID);

        mockMvc.perform(post("/api/jobs/refresh"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value(429))
                .andExpect(jsonPath("$.message").value("刷新过于频繁，请 5 分钟后再试"));
        verify(jobAgentService, never()).startRefreshAsync();
    }

    /**
     * P2-03：已有任务在跑时不再返回 429，而是直接回当前状态（且不消耗用户额度）。
     * 429 会让前端以为「刷新失败」，实际任务仍在跑，重试也无意义。
     */
    @Test
    @DisplayName("POST /api/jobs/refresh: 已有任务在跑时返回 RUNNING 状态且不扣额度")
    void refresh_alreadyRunning_returnsRunningState() throws Exception {
        when(jobAgentService.refreshStatus()).thenReturn(
                new JobAgentService.RefreshStatus("RUNNING", null, null, System.currentTimeMillis()));
        // 先耗尽配额：若实现走了限流分支会 429，从而暴露「重复扣额度」
        PerUserRateLimiter limiter = (PerUserRateLimiter)
                ReflectionTestUtils.getField(controller, "refreshLimiter");
        limiter.allow(USER_ID);

        mockMvc.perform(post("/api/jobs/refresh"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.state").value("RUNNING"));
        verify(jobAgentService, never()).startRefreshAsync();
    }

    @Test
    @DisplayName("POST /api/jobs/refresh: 管理员旁路用户限流（配额耗尽仍可刷新）")
    void refresh_adminBypassesLimiter() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("admin", null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        // 消耗普通用户配额，验证管理员不查限流器
        PerUserRateLimiter limiter = (PerUserRateLimiter)
                ReflectionTestUtils.getField(controller, "refreshLimiter");
        limiter.allow("someone-else");
        limiter.allow(USER_ID);
        when(jobAgentService.startRefreshAsync()).thenReturn(doneStatus(1, 1, 0));

        mockMvc.perform(post("/api/jobs/refresh"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.result.upserted").value(1));
    }

    @Test
    @DisplayName("GET /favorite: 未认证用户返回 500（IllegalStateException 全局处理）")
    void favoriteList_unauthenticated_returns500() throws Exception {
        SecurityContextHolder.clearContext();

        mockMvc.perform(get("/api/jobs/favorite"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value(500))
                .andExpect(jsonPath("$.message").value("服务器内部错误，请稍后重试"));
    }

    @Test
    @DisplayName("POST /favorite/toggle: jobId 非数字返回 400")
    void favoriteToggle_badJobIdFormat_returns400() throws Exception {
        mockMvc.perform(post("/api/jobs/favorite/toggle")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("jobId", "abc"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("jobId 格式不正确"));
    }

    @Test
    @DisplayName("POST /favorite/toggle: 岗位不存在返回 HTTP 404 + code 404（v1.48.0 统一口径）")
    void favoriteToggle_jobNotFound_returns404() throws Exception {
        when(jobAgentService.findById(999999999L)).thenReturn(null);

        mockMvc.perform(post("/api/jobs/favorite/toggle")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("jobId", 999999999L))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.message").value("岗位不存在或已下架"));

        verify(jobFavoriteService, never()).toggle(anyString(), any());
    }
}
