package com.example.interview.controller;

import com.example.interview.common.Result;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Collections;
import java.util.Map;

/**
 * 公开根路径健康端点（P3-05，v2.2.0）。
 *
 * <p>与 {@code GET /api/health} 同样返回精简状态，消除此前 {@code /health} 返回 401、
 * {@code /api/health} 返回 200 的口径不一致，供外部状态检查与用户自助排查使用。
 */
@RestController
public class RootHealthController {

    @GetMapping("/health")
    public Result<Map<String, Object>> rootHealth() {
        return Result.success(Collections.<String, Object>singletonMap("status", "UP"));
    }
}
