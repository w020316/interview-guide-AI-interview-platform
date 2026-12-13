package com.example.interview.controller;

import com.example.interview.common.ConflictException;
import com.example.interview.interceptor.RateLimitInterceptor;
import com.example.interview.security.JwtUtil;
import com.example.interview.service.BackupService;
import com.example.interview.service.UserAiKeyService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link MeController} MockMvc 测试（第三批 C）。
 */
@WebMvcTest(controllers = MeController.class,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration")
class MeControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private BackupService backupService;

    @MockitoBean
    private UserAiKeyService userAiKeyService;

    @MockitoBean
    private JwtUtil jwtUtil;

    @MockitoBean
    private RateLimitInterceptor rateLimitInterceptor;

    // v1.100.0 自助注销账号新增依赖
    @MockitoBean
    private com.example.interview.repository.UserRepository userRepository;

    @MockitoBean
    private org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;

    @MockitoBean
    private com.example.interview.service.AccountDeletionService accountDeletionService;

    /** v1.103.0：MeController 新增的自动备份依赖 */
    @MockitoBean
    private com.example.interview.service.AutoBackupService autoBackupService;

    @BeforeEach
    void setUp() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("1", null, List.of()));
        when(rateLimitInterceptor.preHandle(any(), any(), any())).thenReturn(true);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("GET /api/me/export 返回导出结构（code=200）")
    void export_returns200() throws Exception {
        when(backupService.export(any())).thenReturn(Map.of(
                "schemaVersion", "3",
                "dataFingerprint", "abcdef0123456789",
                "counts", Map.of("resumes", 0),
                "data", Map.of()));

        mockMvc.perform(get("/api/me/export"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.schemaVersion").value("3"))
                .andExpect(jsonPath("$.data.dataFingerprint").value("abcdef0123456789"));
    }

    @Test
    @DisplayName("POST /api/me/import apply 成功返回 applied:true")
    void import_apply_returns200() throws Exception {
        when(backupService.importData(any(), any())).thenReturn(Map.of(
                "applied", true,
                "importId", "imp-1",
                "summary", Map.of("resumes", Map.of("added", 1))));

        mockMvc.perform(post("/api/me/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"merge\",\"dryRun\":false,\"importId\":\"imp-1\",\"payload\":{}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.applied").value(true));
    }

    @Test
    @DisplayName("POST /api/me/import 指纹冲突 → HTTP 409 + code 409（第三批 C）")
    void import_conflict_returns409() throws Exception {
        when(backupService.importData(any(), any()))
                .thenThrow(new ConflictException("数据在导出后已发生变化（指纹不符）"));

        mockMvc.perform(post("/api/me/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"replace\",\"dryRun\":false,\"force\":false,\"payload\":{}}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(409))
                .andExpect(jsonPath("$.message").value("数据在导出后已发生变化（指纹不符）"));
    }

    @Test
    @DisplayName("POST /api/me/import 参数非法 → HTTP 400 + code 400")
    void import_badRequest_returns400() throws Exception {
        when(backupService.importData(any(), any()))
                .thenThrow(new IllegalArgumentException("mode 非法，合法取值：merge / replace"));

        mockMvc.perform(post("/api/me/import")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"bad\",\"payload\":{}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(400));
    }

    // ── 自助注销账号（v1.100.0） ────────────────────────────────────────

    private com.example.interview.entity.UserEntity user(long id, String username) {
        com.example.interview.entity.UserEntity u = new com.example.interview.entity.UserEntity();
        u.setId(id);
        u.setUsername(username);
        u.setPasswordHash("bcrypt-hash");
        return u;
    }

    @Test
    @DisplayName("DELETE /api/me/account 密码错误 → HTTP 400")
    void deleteAccount_wrongPassword_returns400() throws Exception {
        when(userRepository.findById(1L)).thenReturn(java.util.Optional.of(user(1L, "alice")));
        when(passwordEncoder.matches(any(), any())).thenReturn(false);

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/me/account")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"wrong\",\"confirmUsername\":\"alice\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("请求参数错误：密码不正确"));
    }

    @Test
    @DisplayName("DELETE /api/me/account 确认用户名不一致 → HTTP 400，不触发删除")
    void deleteAccount_usernameMismatch_returns400() throws Exception {
        when(userRepository.findById(1L)).thenReturn(java.util.Optional.of(user(1L, "alice")));
        when(passwordEncoder.matches(any(), any())).thenReturn(true);

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/me/account")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"ok\",\"confirmUsername\":\"bob\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("请求参数错误：输入的用户名与当前账号不一致"));
        verify(accountDeletionService, never()).deleteAccount(any());
    }

    @Test
    @DisplayName("DELETE /api/me/account 管理员名单账号 → HTTP 403，不触发删除")
    void deleteAccount_admin_returns403() throws Exception {
        when(userRepository.findById(1L)).thenReturn(java.util.Optional.of(user(1L, "admin")));
        when(passwordEncoder.matches(any(), any())).thenReturn(true);
        when(jwtUtil.isAdminUsername("admin")).thenReturn(true);

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/me/account")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"ok\",\"confirmUsername\":\"admin\"}"))
                .andExpect(status().isForbidden());
        verify(accountDeletionService, never()).deleteAccount(any());
    }

    @Test
    @DisplayName("DELETE /api/me/account 校验全通过 → HTTP 200，删除并返回统计")
    void deleteAccount_success_returns200() throws Exception {
        when(userRepository.findById(1L)).thenReturn(java.util.Optional.of(user(1L, "alice")));
        when(passwordEncoder.matches(any(), any())).thenReturn(true);
        when(jwtUtil.isAdminUsername("alice")).thenReturn(false);
        when(accountDeletionService.deleteAccount(any()))
                .thenReturn(Map.of("resumes", 2, "interviewSessions", 1));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .delete("/api/me/account")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"ok\",\"confirmUsername\":\"alice\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deleted").value(true))
                .andExpect(jsonPath("$.data.counts.resumes").value(2));
        verify(accountDeletionService).deleteAccount("1");
    }
}
