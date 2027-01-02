package com.example.interview.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** v2.3.0（M10）：管理端写操作审计环形缓冲单测。 */
class AdminAuditLogTest {

    @Test
    @DisplayName("记录按最新在前返回，并带可读动作名")
    void recordAndRecent() {
        AdminAuditLog log = new AdminAuditLog();
        log.record(1L, "jobs.refresh", "all");
        log.record(2L, "sources.cleanup", "retired");

        List<Map<String, Object>> items = log.recent(10);
        assertThat(items).hasSize(2);
        assertThat(items.get(0).get("action")).isEqualTo("sources.cleanup");
        assertThat(items.get(0).get("label")).isEqualTo("清理已下线来源无效存量");
        assertThat(items.get(0).get("adminId")).isEqualTo(2L);
        assertThat(items.get(1).get("label")).isEqualTo("手动刷新岗位数据");
        assertThat(String.valueOf(items.get(0).get("at"))).contains("T");
    }

    @Test
    @DisplayName("只保留最近 200 条，limit 受上限约束，未知动作原样回显")
    void boundedRingBuffer() {
        AdminAuditLog log = new AdminAuditLog();
        for (int i = 0; i < 205; i++) {
            log.record(1L, "custom.action." + i, "t" + i);
        }
        List<Map<String, Object>> items = log.recent(500);
        assertThat(items).hasSize(200);
        assertThat(items.get(0).get("action")).isEqualTo("custom.action.204");
        assertThat(items.get(0).get("label")).isEqualTo("custom.action.204");
        assertThat(log.recent(0)).hasSize(1); // 至少 1 条

        log.clear();
        assertThat(log.recent(10)).isEmpty();
        assertThat(AdminAuditLog.labelOf(null)).isEmpty();
    }
}
