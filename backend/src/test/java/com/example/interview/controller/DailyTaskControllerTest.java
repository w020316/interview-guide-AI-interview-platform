package com.example.interview.controller;

import com.example.interview.interceptor.RateLimitInterceptor;
import com.example.interview.security.JwtUtil;
import com.example.interview.service.DailyTaskService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@link DailyTaskController} MockMvc 测试（v2.2.8，M07）。
 */
@WebMvcTest(controllers = DailyTaskController.class,
        properties = "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration,org.springframework.boot.autoconfigure.security.servlet.SecurityFilterAutoConfiguration")
class DailyTaskControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private DailyTaskService dailyTaskService;

    @MockitoBean
    private JwtUtil jwtUtil;

    @MockitoBean
    private RateLimitInterceptor rateLimitInterceptor;

    @BeforeEach
    void setUp() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("7", null, List.of()));
        when(rateLimitInterceptor.preHandle(any(), any(), any())).thenReturn(true);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("GET /api/todo/checklist 返回本人已勾选任务")
    void getChecklist_returnsKeys() throws Exception {
        when(dailyTaskService.checklist("7", "2027-01-02"))
                .thenReturn(Map.of("date", "2027-01-02", "keys", List.of("resume"), "count", 1));

        mockMvc.perform(get("/api/todo/checklist").param("date", "2027-01-02"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.date").value("2027-01-02"))
                .andExpect(jsonPath("$.data.keys[0]").value("resume"));
    }

    @Test
    @DisplayName("GET /api/todo/checklist 日期非法时返回业务 400")
    void getChecklist_invalidDate() throws Exception {
        when(dailyTaskService.checklist("7", "1999-01-01"))
                .thenThrow(new IllegalArgumentException("只能同步今天（或时区相邻一天）的任务清单"));

        mockMvc.perform(get("/api/todo/checklist").param("date", "1999-01-01"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    @DisplayName("PUT /api/todo/checklist 勾选任务并返回最新清单")
    void putToggle_returnsUpdatedList() throws Exception {
        when(dailyTaskService.toggle(eq("7"), eq("2027-01-02"), eq("FOLLOW_UP:3"), eq(true)))
                .thenReturn(Map.of("date", "2027-01-02", "keys", List.of("FOLLOW_UP:3"), "count", 1));

        mockMvc.perform(put("/api/todo/checklist")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2027-01-02\",\"key\":\"FOLLOW_UP:3\",\"done\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.keys[0]").value("FOLLOW_UP:3"));

        verify(dailyTaskService).toggle("7", "2027-01-02", "FOLLOW_UP:3", true);
    }

    @Test
    @DisplayName("PUT /api/todo/checklist：done 缺失或非布尔返回 400")
    void putToggle_missingDone() throws Exception {
        mockMvc.perform(put("/api/todo/checklist")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"resume\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
    }

    @Test
    @DisplayName("PUT /api/todo/checklist：服务层参数异常返回 400 业务码")
    void putToggle_serviceRejects() throws Exception {
        when(dailyTaskService.toggle("7", null, "", true))
                .thenThrow(new IllegalArgumentException("任务标识不能为空"));

        mockMvc.perform(put("/api/todo/checklist")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"\",\"done\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400))
                .andExpect(jsonPath("$.message").value("任务标识不能为空"));
    }
}
