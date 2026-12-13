package com.example.interview.service;

import com.example.interview.entity.FeedbackEntity;
import com.example.interview.repository.FeedbackRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 意见反馈服务（v1.103.0，缺失功能清单 #4：站内反馈闭环）。
 *
 * <p>用户提交 → 管理员处理（OPEN → PROCESSING → RESOLVED，可附回复）→
 * 用户在个人中心看到状态与回复。限流按用户 5 次/小时（在控制器层执行）。
 */
@Service
public class FeedbackService {

    private static final Logger log = LoggerFactory.getLogger(FeedbackService.class);

    /** 内容上限（与实体列长一致） */
    private static final int MAX_CONTENT = 2000;
    private static final int MAX_CONTACT = 128;
    private static final int MAX_REPLY = 1000;

    @Autowired
    private FeedbackRepository repository;

    /** 提交反馈（类型/内容校验在这里做终审，前端校验只是预检） */
    public FeedbackEntity submit(String userId, String type, String content, String contact) {
        String safeType = normalizeType(type);
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("请填写反馈内容");
        }
        String safeContent = content.trim();
        if (safeContent.length() > MAX_CONTENT) {
            throw new IllegalArgumentException("反馈内容最多 " + MAX_CONTENT + " 字");
        }
        String safeContact = contact == null ? null : trimToMax(contact.trim(), MAX_CONTACT);

        FeedbackEntity e = FeedbackEntity.builder()
                .userId(userId)
                .type(safeType)
                .content(safeContent)
                .contact(safeContact)
                .status("OPEN")
                .build();
        FeedbackEntity saved = repository.save(e);
        log.info("新反馈提交：id={} userId={} type={} len={}",
                saved.getId(), userId, safeType, safeContent.length());
        return saved;
    }

    /** 我的反馈（最新在前） */
    public List<FeedbackEntity> mine(String userId) {
        return repository.findByUserIdOrderByCreatedAtDesc(userId);
    }

    /** 管理后台分页列表 */
    public Page<FeedbackEntity> adminList(String status, int page, int size) {
        var pageable = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 50));
        if (status == null || status.isBlank()) {
            return repository.findAll(pageable);
        }
        return repository.findByStatusIgnoreCase(status.trim().toUpperCase(Locale.ROOT), pageable);
    }

    /** 各状态待处理数（管理后台角标） */
    public Map<String, Long> statusCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (String s : FeedbackEntity.STATUSES) {
            counts.put(s, repository.countByStatusIgnoreCase(s));
        }
        return counts;
    }

    /** 管理员处理：更新状态并可附回复；RESOLVED 时记录处理时间 */
    public FeedbackEntity process(Long id, String status, String reply) {
        String safeStatus = normalizeStatus(status);
        FeedbackEntity e = repository.findById(id)
                .orElseThrow(() -> new com.example.interview.common.ResourceNotFoundException("反馈不存在"));
        e.setStatus(safeStatus);
        e.setReply(reply == null ? null : trimToMax(reply.trim(), MAX_REPLY));
        e.setResolvedAt("RESOLVED".equals(safeStatus) ? LocalDateTime.now() : null);
        return repository.save(e);
    }

    private static String normalizeType(String type) {
        String t = type == null ? "OTHER" : type.trim().toUpperCase(Locale.ROOT);
        if (!Arrays.asList(FeedbackEntity.TYPES).contains(t)) {
            throw new IllegalArgumentException("反馈类型非法，合法取值：BUG / IMPROVEMENT / OTHER");
        }
        return t;
    }

    private static String normalizeStatus(String status) {
        String s = status == null ? "OPEN" : status.trim().toUpperCase(Locale.ROOT);
        if (!Arrays.asList(FeedbackEntity.STATUSES).contains(s)) {
            throw new IllegalArgumentException("处理状态非法，合法取值：OPEN / PROCESSING / RESOLVED");
        }
        return s;
    }

    private static String trimToMax(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
