package com.example.interview.controller;

import com.example.interview.common.Result;
import com.example.interview.entity.FeedbackEntity;
import com.example.interview.service.FeedbackService;
import com.example.interview.util.PerUserRateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 意见反馈接口（v1.103.0，缺失功能清单 #4）。
 *
 * <p>提交限流：按用户 5 次/小时——反馈表单是「写入他人阅读队列」的入口，
 * 不限流会被脚本灌垃圾；且用户名/邮箱已存在类接口有「回显驱动枚举」教训，这里前置收紧。
 */
@Tag(name = "意见反馈", description = "站内反馈提交与处理状态查看")
@RestController
@RequestMapping("/api/feedback")
public class FeedbackController {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(FeedbackController.class);

    private final FeedbackService feedbackService;

    public FeedbackController(FeedbackService feedbackService) {
        this.feedbackService = feedbackService;
    }

    @Value("${app.feedback.limit-per-hour:5}")
    private int limitPerHour;

    private PerUserRateLimiter limiter;

    @PostConstruct
    void initLimiter() {
        limiter = new PerUserRateLimiter(limitPerHour, 60 * 60 * 1000L);
    }

    private String currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getPrincipal() == null) {
            throw new IllegalStateException("未认证用户");
        }
        return auth.getPrincipal().toString();
    }

    /** 提交反馈。Body: {type, content, contact?} */
    @Operation(summary = "提交意见反馈（按用户 5 次/小时）")
    @PostMapping
    public Result<FeedbackEntity> submit(@RequestBody Map<String, Object> req) {
        String userId = currentUserId();
        if (!limiter.allow(userId)) {
            throw new com.example.interview.common.RateLimitExceededException(
                    "提交太频繁，请一小时后再试");
        }
        String type = req.get("type") == null ? null : req.get("type").toString();
        String content = req.get("content") == null ? null : req.get("content").toString();
        String contact = req.get("contact") == null ? null : req.get("contact").toString();
        return Result.success(feedbackService.submit(userId, type, content, contact));
    }

    /** 我的反馈与处理状态（最新在前） */
    @Operation(summary = "我的反馈列表（含官方回复与处理状态）")
    @GetMapping("/mine")
    public Result<List<FeedbackEntity>> mine() {
        return Result.success(feedbackService.mine(currentUserId()));
    }
}
