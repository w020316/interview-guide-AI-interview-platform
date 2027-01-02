package com.example.interview.controller;

import com.example.interview.config.SecurityConfig;
import com.example.interview.security.JwtAuthFilter;
import com.example.interview.security.JwtUtil;
import com.example.interview.service.AdminService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 管理后台权限测试（v1.31.4）
 * <p>@Import(SecurityConfig) 加载完整 Security 链（含 @EnableMethodSecurity），验证：
 * - 普通用户访问 /api/admin/** → 403
 * - 管理员（ROLE_ADMIN）→ 200
 *
 * <p><b>Boot 4 迁移（2026-12-12）</b>：原实现直接在测试线程里
 * {@code SecurityContextHolder.getContext().setAuthentication(...)}，在 Spring Security 7
 * 下不再生效——{@code SecurityContextHolderFilter} 会用请求仓库里加载到的（空）上下文
 * 覆盖它，于是所有用例都变成 401（基线 Boot 3.3 可过，属框架行为收紧）。
 * 改为走真实链路：mock {@link JwtUtil} 并携带 Bearer 头，认证由 {@link JwtAuthFilter}
 * 在安全链内完成——与线上完全一致，也顺带覆盖了过滤器接线。
 */
@WebMvcTest(controllers = AdminController.class,
        properties = "app.cors.allowed-origins=http://localhost:5173")
@Import({SecurityConfig.class, JwtAuthFilter.class})
class AdminControllerTest {

    /** 测试用 token（与 {@link #loginAs(String)} 里的 mock 约定一致） */
    private static final String TOKEN = "test-token";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AdminService adminService;

    /** v1.103.0：AdminController 构造器新增的反馈处理依赖 */
    @MockitoBean
    private com.example.interview.service.FeedbackService feedbackService;

    /** v2.3.0（M10）：AdminController 构造器新增的审计日志依赖 */
    @MockitoBean
    private com.example.interview.service.AdminAuditLog auditLog;

    @MockitoBean
    private JwtUtil jwtUtil;

    /** 给请求带上 Authorization 头，让 JwtAuthFilter 在安全链内完成认证 */
    private static MockHttpServletRequestBuilder authed(MockHttpServletRequestBuilder builder) {
        return builder.header("Authorization", "Bearer " + TOKEN);
    }

    private void loginAs(String role) {
        when(jwtUtil.isValid(TOKEN)).thenReturn(true);
        when(jwtUtil.extractUserId(TOKEN)).thenReturn("1");
        when(jwtUtil.extractRole(TOKEN)).thenReturn(role);
    }

    @Test
    @DisplayName("普通用户访问管理接口被拒 403")
    void user_forbidden() throws Exception {
        loginAs("ROLE_USER");
        mockMvc.perform(authed(get("/api/admin/overview")))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("管理员可访问总览 200")
    void admin_allowed() throws Exception {
        loginAs("ROLE_ADMIN");
        mockMvc.perform(authed(get("/api/admin/overview")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
    }

    // ── 全端点（管理员身份） ──

    private void loginAsAdmin() {
        loginAs("ROLE_ADMIN");
    }

    @Test
    @DisplayName("POST /jobs/refresh: 返回刷新统计")
    void admin_refreshJobs() throws Exception {
        loginAsAdmin();
        when(adminService.refreshJobs())
                .thenReturn(new com.example.interview.service.job.JobAgentService.RefreshResult(2, 1, 1, 3, 0, 1));

        mockMvc.perform(authed(post("/api/admin/jobs/refresh")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.upserted").value(2))
                .andExpect(jsonPath("$.data.expired").value(3));
    }

    @Test
    @DisplayName("GET /sources: 返回数据源健康视图（v1.37.0）")
    void admin_sources() throws Exception {
        loginAs("ROLE_ADMIN");
        java.util.Map<String, Object> row = new java.util.LinkedHashMap<>();
        row.put("platform", "行业精选");
        row.put("enabled", true);
        row.put("total", 53L);
        java.util.Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("items", List.of(row));
        payload.put("count", 1);
        payload.put("enabledCount", 1L);
        when(adminService.sources()).thenReturn(payload);

        mockMvc.perform(authed(get("/api/admin/sources")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.count").value(1))
                .andExpect(jsonPath("$.data.items[0].platform").value("行业精选"))
                .andExpect(jsonPath("$.data.items[0].enabled").value(true));
    }

    @Test
    @DisplayName("GET /jobs: 返回分页岗位列表（含失效）")
    void admin_listJobs() throws Exception {
        loginAsAdmin();
        var job = com.example.interview.entity.JobPostingEntity.builder()
                .id(1L).title("Java 后端").companyName("某公司").active(false).build();
        when(adminService.listJobs(any(), any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(job)));

        mockMvc.perform(authed(get("/api/admin/jobs")
                        .param("keyword", "java")
                        .param("page", "0")
                        .param("size", "10")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].title").value("Java 后端"));
    }

    @Test
    @DisplayName("GET /jobs: 小写 recruitType 归一为规范 code 后再查询（收口①：放行就必须真能查到）")
    void admin_listJobs_normalizesRecruitType() throws Exception {
        loginAsAdmin();
        when(adminService.listJobs(any(), any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of()));

        // 小写 spring 校验放行，但 admin 查询同为大小写敏感 cb.equal —— 必须归一为 "SPRING"
        mockMvc.perform(authed(get("/api/admin/jobs").param("recruitType", "spring")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0));
        org.mockito.Mockito.verify(adminService).listJobs(any(), any(),
                org.mockito.ArgumentMatchers.eq("SPRING"), any(), any(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    @DisplayName("POST /jobs/{id}/deactivate 与 /activate: 返回成功业务码")
    void admin_deactivateAndActivateJob() throws Exception {
        loginAsAdmin();

        mockMvc.perform(authed(post("/api/admin/jobs/1/deactivate")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(authed(post("/api/admin/jobs/1/activate")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        org.mockito.Mockito.verify(adminService).deactivateJob(1L);
        org.mockito.Mockito.verify(adminService).activateJob(1L);
    }

    @Test
    @DisplayName("DELETE /jobs/{id}: 返回成功业务码")
    void admin_deleteJob() throws Exception {
        loginAsAdmin();

        mockMvc.perform(authed(delete("/api/admin/jobs/1")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        org.mockito.Mockito.verify(adminService).deleteJob(1L);
    }

    @Test
    @DisplayName("操作不存在的岗位：404 且不套「请求参数错误」前缀（P3-01，此前误报 400）")
    void admin_jobNotFound_returns404() throws Exception {
        loginAsAdmin();
        org.mockito.Mockito.doThrow(new com.example.interview.common.ResourceNotFoundException("岗位不存在"))
                .when(adminService).deactivateJob(999L);
        org.mockito.Mockito.doThrow(new com.example.interview.common.ResourceNotFoundException("岗位不存在"))
                .when(adminService).activateJob(999L);
        org.mockito.Mockito.doThrow(new com.example.interview.common.ResourceNotFoundException("岗位不存在"))
                .when(adminService).deleteJob(999L);

        mockMvc.perform(authed(post("/api/admin/jobs/999/deactivate")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.message").value("岗位不存在"));

        mockMvc.perform(authed(post("/api/admin/jobs/999/activate")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));

        mockMvc.perform(authed(delete("/api/admin/jobs/999")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404));
    }

    @Test
    @DisplayName("操作不存在的用户：404（P3-01，此前误报 400）")
    void admin_userNotFound_returns404() throws Exception {
        loginAsAdmin();
        org.mockito.Mockito.doThrow(new com.example.interview.common.ResourceNotFoundException("用户不存在"))
                .when(adminService).banUser(org.mockito.ArgumentMatchers.eq(999L),
                        org.mockito.ArgumentMatchers.any());

        mockMvc.perform(authed(post("/api/admin/users/999/ban")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(404))
                .andExpect(jsonPath("$.message").value("用户不存在"));
    }

    @Test
    @DisplayName("GET /users: 返回脱敏用户分页列表")
    void admin_listUsers() throws Exception {
        loginAsAdmin();
        var view = new AdminService.UserView(7L, "alice", "a@x.com", null, true);
        when(adminService.listUsers(any(), org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyBoolean()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(view)));

        mockMvc.perform(authed(get("/api/admin/users")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].username").value("alice"))
                .andExpect(jsonPath("$.data.items[0].banned").value(true));
    }

    @Test
    @DisplayName("POST /users/{id}/ban 与 /unban: 返回成功业务码")
    void admin_banAndUnbanUser() throws Exception {
        loginAsAdmin();

        mockMvc.perform(authed(post("/api/admin/users/7/ban")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(authed(post("/api/admin/users/7/unban")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        // P2-07：封禁需带当前管理员 ID（供服务端拦截「禁用自己 / 最后一个管理员」）
        org.mockito.Mockito.verify(adminService).banUser(
                org.mockito.ArgumentMatchers.eq(7L), org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.verify(adminService).unbanUser(7L);
    }

    @Test
    @DisplayName("GET /metrics: 返回系统指标")
    void admin_metrics() throws Exception {
        loginAsAdmin();
        when(adminService.metrics()).thenReturn(java.util.Map.of(
                "aiCalls", java.util.Map.of("resume", 3L),
                "jvm", java.util.Map.of("totalMb", 512)));

        mockMvc.perform(authed(get("/api/admin/metrics")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.aiCalls.resume").value(3))
                .andExpect(jsonPath("$.data.jvm.totalMb").value(512));
    }
}
