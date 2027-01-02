package com.example.interview.controller;

import com.example.interview.common.Result;
import com.example.interview.entity.ToolResultHistoryEntity;
import com.example.interview.repository.ToolResultHistoryRepository;
import io.swagger.v3.oas.annotations.Operation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工具结果历史接口（v2.2.6，体验审计缺失功能 M05/M06）。
 *
 * <p>GET  /api/tool-history?tool=GAP      —— 本人某工具的历史（倒序，最多 50 条）
 * POST /api/tool-history                 —— AI 调用成功后保存一条历史（前端显式保存）
 * DELETE /api/tool-history/{id}          —— 删除本人的一条历史
 *
 * <p>为什么由前端显式保存而不是后端在 AI 调用里自动落库：JD 拆解/谈薪等调用
 * 分散在多个 Controller（/api/job/*、/api/career/salary），且部分结果前端还会做
 * 二次加工；在调用点各自落库会让「保存什么」的口径散落多处。前端在拿到
 * 确认有效的结果后统一保存，失败/空壳结果（isMeaningfulAiResult=false）不会入库。
 */
@RestController
@RequestMapping("/api/tool-history")
public class ToolHistoryController {

    private static final Logger log = LoggerFactory.getLogger(ToolHistoryController.class);

    /** 支持的工具类型（与前端保存点一一对应） */
    private static final Set<String> TOOLS = Set.of("JD_ANALYZE", "GAP", "LETTER", "SALARY");

    /** title / result / payload 的存储上限（与列宽/TEXT 合理容量对齐） */
    private static final int MAX_TITLE = 200;
    private static final int MAX_RESULT = 30_000;
    private static final int MAX_PAYLOAD = 16_000;

    @Autowired
    private ToolResultHistoryRepository repository;

    /** 从 SecurityContext 获取当前登录用户 ID（JWT subject） */
    private String currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getPrincipal() == null) {
            throw new IllegalStateException("未认证用户");
        }
        return auth.getPrincipal().toString();
    }

    @Operation(summary = "查询本人某工具的历史结果（倒序，最多 50 条）")
    @GetMapping
    public Result<List<ToolResultHistoryEntity>> list(
            @RequestParam("tool") String tool) {
        String t = tool == null ? "" : tool.trim().toUpperCase();
        if (!TOOLS.contains(t)) {
            return Result.error(400, "不支持的 tool 类型（JD_ANALYZE / GAP / LETTER / SALARY）");
        }
        return Result.success(repository.findTop50ByUserIdAndToolOrderByCreatedAtDesc(currentUserId(), t));
    }

    @Operation(summary = "保存一条工具结果历史（AI 调用成功后由前端显式保存）")
    @PostMapping
    public Result<ToolResultHistoryEntity> save(@RequestBody Map<String, Object> req) {
        String tool = req.get("tool") == null ? "" : String.valueOf(req.get("tool")).trim().toUpperCase();
        if (!TOOLS.contains(tool)) {
            return Result.error(400, "不支持的 tool 类型（JD_ANALYZE / GAP / LETTER / SALARY）");
        }
        String title = truncate(text(req.get("title")), MAX_TITLE);
        if (title.isBlank()) {
            return Result.error(400, "title 不能为空");
        }
        String result = truncate(text(req.get("result")), MAX_RESULT);
        String payload = truncate(text(req.get("payload")), MAX_PAYLOAD);
        if (result.isBlank()) {
            return Result.error(400, "result 不能为空（空结果不值得留存）");
        }

        ToolResultHistoryEntity entity = ToolResultHistoryEntity.builder()
                .userId(currentUserId())
                .tool(tool)
                .title(title)
                .payload(payload)
                .result(result)
                .build();
        ToolResultHistoryEntity saved = repository.save(entity);
        log.info("工具结果已保存 userId={} tool={} id={}", saved.getUserId(), saved.getTool(), saved.getId());
        return Result.success(saved);
    }

    @Operation(summary = "删除本人的一条工具结果历史")
    @DeleteMapping("/{id}")
    public Result<Map<String, Object>> delete(@PathVariable Long id) {
        String userId = currentUserId();
        long deleted = repository.deleteByIdAndUserId(id, userId);
        if (deleted == 0) {
            // 不区分「不存在」与「非本人」：不向调用方泄露他人记录的存在性
            return Result.error(404, "历史记录不存在");
        }
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("deleted", true);
        res.put("id", id);
        return Result.success(res);
    }

    /** Map 取值统一转字符串（数字/对象入参不抛 ClassCastException） */
    private static String text(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    /** 截断到上限（避免超长输入把 TEXT 列灌爆 / 触发数据库层异常） */
    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }
}
