package com.example.interview.service;

import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理端写操作审计（v2.3.0 · 缺失功能 M10）。
 *
 * <p>既有实现只把审计写进服务端日志（Render Logs 需运维翻找），后台界面看不到
 * 「谁在什么时候点了什么高影响操作」。这里在进程内保留最近 200 条审计记录并开放给
 * 管理后台展示；服务端日志仍照旧输出（作为持久化兜底，进程重启后日志仍在平台侧可查）。
 *
 * <p>线程安全：所有读写都 synchronized（写入频率极低：只有管理员写操作）。
 */
@Component
public class AdminAuditLog {

    private static final int MAX_ENTRIES = 200;
    private static final ZoneOffset CST = ZoneOffset.ofHours(8);
    private static final DateTimeFormatter TS = DateTimeFormatter.ISO_OFFSET_DATE_TIME;

    private final java.util.Deque<Map<String, Object>> entries = new java.util.ArrayDeque<>();
    private long seq = 0;

    /** 记录一条管理端写操作（最新的在最前） */
    public synchronized void record(Long adminId, String action, String target) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("id", ++seq);
        e.put("at", OffsetDateTime.now(CST).format(TS));
        e.put("adminId", adminId);
        e.put("action", action == null ? "" : action);
        e.put("target", target == null ? "" : target);
        e.put("label", labelOf(action));
        entries.addFirst(e);
        while (entries.size() > MAX_ENTRIES) entries.removeLast();
    }

    /** 最近 limit 条（最多 200） */
    public synchronized List<Map<String, Object>> recent(int limit) {
        int n = Math.max(1, Math.min(limit, MAX_ENTRIES));
        List<Map<String, Object>> out = new ArrayList<>(n);
        int i = 0;
        for (Map<String, Object> e : entries) {
            if (i++ >= n) break;
            out.add(e);
        }
        return out;
    }

    /** 单测用：清空 */
    public synchronized void clear() {
        entries.clear();
        seq = 0;
    }

    /** 审计动作 → 运营可读名称（未知动作原样回显，便于排障） */
    public static String labelOf(String action) {
        if (action == null) return "";
        return switch (action) {
            case "jobs.refresh" -> "手动刷新岗位数据";
            case "sources.cleanup" -> "清理已下线来源无效存量";
            case "source.reset" -> "重置数据源熔断/隔离";
            case "feedback.process" -> "处理用户反馈";
            case "feedback.purge-test" -> "清理测试反馈";
            case "users.purge-test" -> "清理疑似测试账号";
            case "job.deactivate" -> "下架岗位";
            case "job.activate" -> "恢复岗位";
            case "job.delete" -> "删除岗位";
            case "user.ban" -> "禁用用户";
            case "user.unban" -> "解禁用户";
            case "user.delete" -> "删除用户";
            case "user.reset-password" -> "重置用户密码";
            case "user.set-email" -> "设置用户邮箱";
            default -> action;
        };
    }
}
