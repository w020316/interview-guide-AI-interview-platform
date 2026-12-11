package com.example.interview.controller;

import com.example.interview.security.JwtUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link HealthController} MockMvc 集成测试
 *
 * <p>/api/info 是保活 ping 的目标端点，也是公开访问端点，必须稳定。
 * /api/health 为深度体检端点（v1.32.0），供监控与告警使用。
 *
 * <p>说明：{@code @WebMvcTest} 默认会拾取 {@code OncePerRequestFilter} 子类（JwtAuthFilter），
 * 但不会拾取普通 {@code @Component}（JwtUtil），导致依赖注入失败。
 * 这里 mock JwtUtil 即可让 JwtAuthFilter 注入成功，SecurityConfig 也能正常构建。
 * 同时通过 {@code spring.autoconfigure.exclude} 关闭 SecurityAutoConfiguration，
 * 避免触发 Spring Security 默认过滤器链（HealthController 是 permitAll 端点）。
 * JdbcTemplate/RedisTemplate 由 WebMvc 切片不装配，同样以 @MockitoBean 提供。
 */
@WebMvcTest(controllers = HealthController.class,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration")
class HealthControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private JwtUtil jwtUtil;

    @MockitoBean
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private RedisTemplate<String, Object> redisTemplate;

    /** v1.34.1：深度体检新增 RAG 区块，构造依赖这两个 Bean */
    @MockitoBean
    private com.example.interview.service.RagSearchService ragSearchService;

    @MockitoBean
    private com.example.interview.service.RagHealthTracker ragHealthTracker;

    /** v1.40.0：深度体检新增 storage 区块（作答附图上传 100% 失败却体检全绿），构造依赖此 Bean */
    @MockitoBean
    private com.example.interview.service.SupabaseStorageService supabaseStorageService;

    /**
     * v1.39.0：注入同一个配置项用于断言。
     *
     * <p>**为什么要这样写**：原用例断言的是字面量 {@code "1.0.0"}，
     * 而生产代码当时也正好把 version 写死成 {@code "1.0.0"} ——
     * 于是「version 应该来自配置」这个约定被破坏时测试**依然是绿的**，
     * 测试等于把 bug 一起锁进去了（这是「断言了错误的期望」的典型）。
     * 现在断言「响应值 == 配置值」，配置改了测试跟着走，写死才会被抓出来。
     */
    @org.springframework.beans.factory.annotation.Value("${app.info.version:}")
    private String configuredVersion;

    @Test
    @DisplayName("GET /api/info 返回 200 + 系统信息")
    void info_returnsSystemInfo() throws Exception {
        mockMvc.perform(get("/api/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.message").value("success"))
                .andExpect(jsonPath("$.data.name").value("AI 智能面试辅助平台"))
                .andExpect(jsonPath("$.data.version").value(configuredVersion))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    @DisplayName("GET /api/info 的 version 来自配置，不再写死 1.0.0（v1.39.0 修复）")
    void info_versionComesFromConfigNotHardcoded() throws Exception {
        // 配置里确实有版本号，而不是空/占位
        assertThat(configuredVersion).isNotBlank();
        assertThat(configuredVersion).matches("\\d+\\.\\d+\\.\\d+");

        mockMvc.perform(get("/api/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(configuredVersion));

        // 显式钉住「不是那个历史硬编码值」——避免有人图省事把它写回去
        assertThat(configuredVersion).isNotEqualTo("1.0.0");
    }

    @Test
    @DisplayName("GET /api/info 响应包含 description；不再对外宣称需要鉴权的 docs 地址（P3-05）")
    void info_containsDescriptionAndDocs() throws Exception {
        mockMvc.perform(get("/api/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.description").exists())
                .andExpect(jsonPath("$.data.version").exists())
                // P3-05：/api/docs 需登录、且生产已关闭 springdoc，
                // 匿名端点不应宣称一个打不开的地址
                .andExpect(jsonPath("$.data.docs").doesNotExist());
    }

    @Test
    @DisplayName("GET /api/health 轻量探活：匿名仅返回 status=UP，不探测 DB/Redis、不暴露 JVM（P2-08）")
    void health_lightweightOnlyStatus() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value("UP"))
                .andExpect(jsonPath("$.data.database").doesNotExist())
                .andExpect(jsonPath("$.data.redis").doesNotExist())
                .andExpect(jsonPath("$.data.jvm").doesNotExist());
    }

    // ── /api/health/detail：公开端点只暴露 status（v1.91.4 对齐真实契约）────────
    // 背景：提交 230890f 出于安全考虑把该端点精简为 {"status":"UP"}（不再暴露
    // database / redis / jvm / storage / rag 明细），但测试仍按旧结构断言，
    // 导致全量 mvn test 长期 10 条红 —— 门禁因此失去意义（「已知红」会掩盖真回归）。
    // 现按**新契约**重写，并把它当成安全回归守卫：谁把明细加回公开端点，这条会红。
    //
    // 📌 已知缺口（P1，非本轮）：精简后线上再无 DB/Redis/Storage 可见性，
    //    应另开 admin-only 的 /api/admin/health/detail 恢复完整快照。

    @Test
    @DisplayName("GET /api/health/detail 只返回 status=UP，不暴露任何基础设施明细（安全回归守卫）")
    void healthDetail_onlyStatus_noInfraDisclosure() throws Exception {
        mockMvc.perform(get("/api/health/detail"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.status").value("UP"))
                // 以下字段一旦重新出现，说明「不再对外泄露基础设施拓扑」的决定被回退
                .andExpect(jsonPath("$.data.database").doesNotExist())
                .andExpect(jsonPath("$.data.redis").doesNotExist())
                .andExpect(jsonPath("$.data.jvm").doesNotExist())
                .andExpect(jsonPath("$.data.storage").doesNotExist())
                .andExpect(jsonPath("$.data.rag").doesNotExist())
                .andExpect(jsonPath("$.data.degraded").doesNotExist());
    }

    @Test
    @DisplayName("GET /api/health/detail 不再触碰 DB / Redis（精简后无探测副作用）")
    void healthDetail_doesNotProbeDependencies() throws Exception {
        mockMvc.perform(get("/api/health/detail")).andExpect(status().isOk());
        verifyNoInteractions(jdbcTemplate);
        verifyNoInteractions(redisTemplate);
    }

}
