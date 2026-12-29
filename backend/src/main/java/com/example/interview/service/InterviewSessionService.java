package com.example.interview.service;

import com.example.interview.common.ResourceNotFoundException;
import com.example.interview.entity.InterviewQuestionEntity;
import com.example.interview.entity.InterviewSessionEntity;
import com.example.interview.repository.InterviewQuestionRepository;
import com.example.interview.repository.InterviewSessionRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 面试会话业务服务
 * - 创建/查询/完成会话
 * - 保存题目、用户回答、评估结果
 * - 知识库关联：错题总结、题目汇总
 */
@Service
public class InterviewSessionService {

    @Autowired
    private InterviewSessionRepository sessionRepository;

    @Autowired
    private InterviewQuestionRepository questionRepository;

    // ─────────────────────────────── 会话管理 ───────────────────────────────

    /**
     * 创建新面试会话
     *
     * @param userId         用户 ID
     * @param jobDescription 目标岗位描述
     * @param resumeId       关联简历 ID（可为 null）
     * @return 创建完成的会话实体
     */
    @Transactional
    public InterviewSessionEntity createSession(String userId, String jobDescription, Long resumeId) {
        InterviewSessionEntity session = InterviewSessionEntity.builder()
                .sessionId(UUID.randomUUID().toString())
                .userId(userId)
                .jobDescription(jobDescription)
                .resumeId(resumeId)
                .status("ONGOING")
                .build();
        return sessionRepository.save(session);
    }

    /** P3-13（v2.2.0）：ONGOING 会话超过 72 小时未结束自动收敛为 EXPIRED（已过期） */
    public static final long ONGOING_TTL_HOURS = 72L;

    /**
     * 查询指定用户的历史会话列表（顺带惰性收敛超时未完成的「僵尸会话」）
     */
    @Transactional
    public List<InterviewSessionEntity> listByUser(String userId) {
        List<InterviewSessionEntity> list = sessionRepository.findByUserIdOrderByCreatedAtDesc(userId);
        convergeStaleSessions(list);
        return list;
    }

    private void convergeStaleSessions(List<InterviewSessionEntity> list) {
        if (list == null || list.isEmpty()) return;
        java.time.LocalDateTime cutoff = java.time.LocalDateTime.now().minusHours(ONGOING_TTL_HOURS);
        List<InterviewSessionEntity> stale = new java.util.ArrayList<>();
        for (InterviewSessionEntity s : list) {
            if (s != null && "ONGOING".equals(s.getStatus())
                    && s.getCreatedAt() != null && s.getCreatedAt().isBefore(cutoff)) {
                s.setStatus("EXPIRED");
                stale.add(s);
            }
        }
        if (!stale.isEmpty()) {
            sessionRepository.saveAll(stale);
        }
    }

    /**
     * 仅取 sessionId → jobDescription 映射（B-10，供错题总结拼「题目 → 岗位」）。
     * 走投影查询，避免把会话实体全部列拉进内存。
     */
    public Map<String, String> sessionJobDescriptions(String userId) {
        Map<String, String> map = new HashMap<>();
        for (var p : sessionRepository.findSessionIdAndJobByUserId(userId)) {
            if (p.getSessionId() != null) {
                // 重复 sessionId 保留第一个（与旧实现 Collectors.toMap(merge=(a,b)->a) 语义一致）
                map.putIfAbsent(p.getSessionId(),
                        p.getJobDescription() != null ? p.getJobDescription() : "未指定岗位");
            }
        }
        return map;
    }

    /**
     * 通过 sessionId 获取会话详情
     */
    @Transactional
    public InterviewSessionEntity getBySessionId(String sessionId) {
        InterviewSessionEntity s = sessionRepository.findBySessionId(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("会话不存在：" + sessionId));
        convergeStaleSessions(List.of(s));
        return s;
    }

    /**
     * 将会话标记为已完成
     *
     * <p>P1（B-17，2026-09-20）：service 层补归属校验。此前仅 controller 层补偿 403，
     * 一旦新增内部调用方即出现越权写。与 {@link #saveAnswer} 的既有模式保持一致，
     * 形成纵深防御。
     *
     * @param sessionId     会话 ID
     * @param currentUserId 当前登录用户 ID（用于越权校验）
     */
    @Transactional
    public InterviewSessionEntity finishSession(String sessionId, String currentUserId) {
        InterviewSessionEntity session = getBySessionId(sessionId);
        if (!currentUserId.equals(session.getUserId())) {
            throw new IllegalArgumentException("无权操作他人会话");
        }
        session.setStatus("FINISHED");
        return sessionRepository.save(session);
    }

    /**
     * 删除一场面试会话（G2-b，2026-10-18）。
     *
     * <p>此前会话只增不删，练了几十场之后 History 列表无法清理。
     *
     * <p><b>为什么必须显式删题目</b>：`interview_question.session_id` 是**没有外键的 VARCHAR**，
     * 删会话不会自动级联。不处理会留下永远不会被读到、却仍进入统计口径的孤儿数据
     * （错题本、平均分、题目汇总都按 session_id 关联）。
     *
     * <p><b>为什么刻意不删 favorite_question</b>：那张表是题目的**快照**
     * （question / 参考答案 / 我的回答 整条存下来），语义是「收藏夹」而不是会话的子表。
     * 删一场练习就清空用户收藏，属于破坏用户资产。残留的 session_id 会悬空，但该列本就可空。
     *
     * @return 连带删除的题目数量
     */
    @Transactional
    public long deleteSession(String sessionId, String currentUserId) {
        InterviewSessionEntity session = getBySessionId(sessionId);
        if (!currentUserId.equals(session.getUserId())) {
            throw new org.springframework.security.access.AccessDeniedException("无权删除他人会话");
        }
        long questionCount = questionRepository.countBySessionId(sessionId);
        questionRepository.deleteBySessionId(sessionId);
        sessionRepository.delete(session);
        return questionCount;
    }

    /**
     * 批量删除面试会话（v1.105.0，缺失功能清单 #9：会话批量清理）。
     *
     * <p><b>归属校验 fail-fast</b>：先取全部目标会话，任何一个不存在或不属于当前用户
     * 都整体拒绝——绝不出现「删掉合法的、跳过非法的」的半截状态。校验通过后一次批量
     * 删题目 + 一次批量删会话，单事务完成（与单条 {@link #deleteSession} 同语义：
     * 连带题目、不动收藏夹）。
     *
     * @param sessionIds    业务 sessionId 列表
     * @param currentUserId 当前登录用户 ID
     * @return {deletedSessions, deletedQuestions}
     */
    @Transactional
    public Map<String, Long> batchDeleteSessions(List<String> sessionIds, String currentUserId) {
        if (sessionIds == null || sessionIds.isEmpty()) {
            throw new IllegalArgumentException("sessionIds 不能为空");
        }
        List<InterviewSessionEntity> targets = sessionRepository.findBySessionIdIn(sessionIds);
        if (targets.size() != sessionIds.size()) {
            throw new ResourceNotFoundException("部分会话不存在，已取消本次批量删除");
        }
        boolean foreign = targets.stream().anyMatch(s -> !currentUserId.equals(s.getUserId()));
        if (foreign) {
            throw new org.springframework.security.access.AccessDeniedException("无权删除他人会话");
        }
        long questionCount = questionRepository.countBySessionIdIn(sessionIds);
        questionRepository.deleteBySessionIdIn(sessionIds);
        sessionRepository.deleteAll(targets);
        Map<String, Long> result = new HashMap<>();
        result.put("deletedSessions", (long) targets.size());
        result.put("deletedQuestions", questionCount);
        return result;
    }

    /**
     * 导出用户全部面试会话与题目（v1.105.0，缺失功能清单 #9：会话导出）。
     *
     * <p>返回结构：[{sessionId, jobDescription, status, createdAt, resumeId,
     * questions: [{question, category, difficulty, userAnswer, evaluationScore,
     * referenceAnswer, keyPoints, createdAt}]}]，按会话创建时间倒序、题目按 ID 升序。
     * 前端拿到后按所选 sessionId 过滤再下载（导出全部与导出所选共用一个端点，
     * 避免逐会话 N 次请求）。
     */
    public List<Map<String, Object>> exportSessions(String userId) {
        List<InterviewSessionEntity> sessions = sessionRepository.findByUserIdOrderByCreatedAtDesc(userId);
        if (sessions.isEmpty()) {
            return List.of();
        }
        List<String> sessionIds = sessions.stream()
                .map(InterviewSessionEntity::getSessionId)
                .collect(Collectors.toList());
        Map<String, List<InterviewQuestionEntity>> bySession = new HashMap<>();
        for (InterviewQuestionEntity q : questionRepository.findBySessionIdIn(sessionIds)) {
            bySession.computeIfAbsent(q.getSessionId(), k -> new java.util.ArrayList<>()).add(q);
        }
        List<Map<String, Object>> result = new java.util.ArrayList<>(sessions.size());
        for (InterviewSessionEntity s : sessions) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("sessionId", s.getSessionId());
            item.put("jobDescription", s.getJobDescription());
            item.put("status", s.getStatus());
            item.put("createdAt", s.getCreatedAt());
            item.put("resumeId", s.getResumeId());
            List<Map<String, Object>> questions = new java.util.ArrayList<>();
            for (InterviewQuestionEntity q : bySession.getOrDefault(s.getSessionId(), List.of())) {
                Map<String, Object> qItem = new LinkedHashMap<>();
                qItem.put("question", q.getQuestion());
                qItem.put("category", q.getCategory());
                qItem.put("difficulty", q.getDifficulty());
                qItem.put("userAnswer", q.getUserAnswer());
                qItem.put("evaluationScore", q.getEvaluationScore());
                qItem.put("referenceAnswer", q.getReferenceAnswer());
                qItem.put("keyPoints", q.getKeyPoints());
                qItem.put("createdAt", q.getCreatedAt());
                questions.add(qItem);
            }
            item.put("questions", questions);
            result.add(item);
        }
        return result;
    }

    // ─────────────────────────────── 题目管理 ───────────────────────────────
    /**
     * 批量保存 AI 生成的面试题目
     *
     * <p>P1（B-17，2026-09-20）：service 层补归属校验，见 {@link #finishSession}。
     *
     * @param sessionId     会话 ID
     * @param questions     题目列表
     * @param currentUserId 当前登录用户 ID（用于越权校验）
     * @return 已持久化的题目列表
     */
    @Transactional
    public List<InterviewQuestionEntity> saveQuestions(String sessionId,
                                                        List<InterviewQuestionEntity> questions,
                                                        String currentUserId) {
        InterviewSessionEntity session = getBySessionId(sessionId);
        if (!currentUserId.equals(session.getUserId())) {
            throw new IllegalArgumentException("无权向他人会话写入题目");
        }
        questions.forEach(q -> q.setSessionId(sessionId));
        return questionRepository.saveAll(questions);
    }

    /**
     * 查询指定会话的所有题目
     */
    public List<InterviewQuestionEntity> listQuestions(String sessionId) {
        return questionRepository.findBySessionIdOrderByIdAsc(sessionId);
    }

    /**
     * 保存用户回答及 AI 评估结果
     *
     * @param questionId      题目 ID
     * @param userAnswer      用户回答文本
     * @param evaluationScore AI 评分（0-100）
     * @param evalDetail      题目维度明细（JSON 文本，第三批 A；可为 null）
     * @param currentUserId   当前登录用户 ID（用于越权校验）
     */
    @Transactional
    public InterviewQuestionEntity saveAnswer(Long questionId, String userAnswer, Integer evaluationScore,
                                              String evalDetail, String currentUserId) {
        InterviewQuestionEntity question = questionRepository.findById(questionId)
                .orElseThrow(() -> new ResourceNotFoundException("题目不存在：" + questionId));
        // 越权校验：题目所属会话必须归当前用户所有
        InterviewSessionEntity session = sessionRepository.findBySessionId(question.getSessionId())
                .orElseThrow(() -> new ResourceNotFoundException("会话不存在：" + question.getSessionId()));
        if (!currentUserId.equals(session.getUserId())) {
            throw new IllegalArgumentException("无权操作他人题目");
        }
        question.setUserAnswer(userAnswer);
        question.setEvaluationScore(evaluationScore);
        // 第三批 A：维度明细与评分同事务落库（可空；存量行为 null，不写 0）
        question.setEvalDetail(evalDetail);
        return questionRepository.save(question);
    }

    // ─────────────────────────────── 知识库关联 ───────────────────────────────

    /**
     * 用户题目画像（轻量聚合，v1.34.1 P3-9）。
     *
     * <p>与 {@link #questionSummary} 的区别：本方法只返回 3 个标量（总数/错题数/平均分），
     * 全部由数据库聚合得出，**不加载任何题目实体**。
     *
     * <p>使用场景：智能体每轮对话都要把用户画像注入 System Prompt。此前走 questionSummary，
     * 会加载该用户全部题目后在内存里流式聚合，对话越多、题库越大单轮开销越高，且每轮重复。
     *
     * @param threshold 错题判定阈值（评分低于此值计为错题）
     * @return {totalQuestions, wrongQuestions, averageScore}
     */
    public Map<String, Object> questionProfile(String userId, int threshold) {
        long total = questionRepository.countByUserId(userId);
        long wrong = questionRepository.countWrongByUserId(userId, threshold);
        Double avg = questionRepository.avgEvaluationScoreByUserId(userId);
        // v1.47.0（第六轮 P1-02）：无任何评分时返回 null（而非 0.0）——「无样本」≠「0 分」。
        // 0.0 会被误读为「考了 0 分」，与「还没练过」在画像里无法区分。
        Double roundedAvg = avg == null ? null : Math.round(avg * 10) / 10.0;

        // 各分类掌握度（按平均分升序，最薄弱的排前面，便于直接取 Top3 注入画像）
        List<Map<String, Object>> byCategory = new java.util.ArrayList<>();
        for (Object[] row : questionRepository.categoryStatsByUserId(userId)) {
            if (row == null || row[0] == null) continue;
            Double catAvg = row[2] instanceof Number n ? n.doubleValue() : null;
            Map<String, Object> item = new java.util.LinkedHashMap<>();
            item.put("category", row[0]);
            item.put("total", row[1] instanceof Number n ? n.longValue() : 0L);
            item.put("avgScore", catAvg == null ? null : Math.round(catAvg * 10) / 10.0);
            byCategory.add(item);
        }
        // v1.47.0（第六轮 P1-02）：avgScore 可能为 null，排序必须 null-safe。
        //
        // ⚠️ 注意不能写成 Comparator.nullsLast((a,b) -> Double.compare((Double) a.get("avgScore"), ...))：
        // nullsLast 判断的是**元素本身**（这里是 Map）是否为 null，而 null 在 Map 的 value 里，
        // 元素永远非 null → 委托比较器仍会拿到 null 值并因 (Double) 拆箱抛 NPE。
        // 正确做法：用 comparing(keyExtractor, nullsLast(naturalOrder)) 让 null 判定作用在**键值**上。
        byCategory.sort(Comparator.comparing(
                (Map<String, Object> m) -> (Double) m.get("avgScore"),
                Comparator.nullsLast(Comparator.<Double>naturalOrder())));

        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("totalQuestions", total);
        result.put("wrongQuestions", wrong);
        result.put("averageScore", roundedAvg);
        result.put("byCategory", byCategory);
        return result;
    }

    /**
     * 查询用户错题列表（评分低于阈值，默认 60 分）
     * 用于知识库"错题总结"功能
     *
     * @param userId    用户 ID
     * @param threshold 错题阈值（评分 < threshold 视为错题）
     * @return 错题列表，按时间倒序
     */
    public List<InterviewQuestionEntity> listWrongQuestionsByUser(String userId, int threshold) {
        // P1/S-02（2026-09-20）：过滤下推数据库。此前先全量加载该用户所有题目再在内存过滤，
        // 题目数增长后是明显的内存/带宽浪费（错题总结、智能体工具每轮都可能调用）。
        List<String> sessionIds = listSessionIdsByUser(userId);
        if (sessionIds.isEmpty()) {
            return List.of();
        }
        return questionRepository.findBySessionIdInAndEvaluationScoreLessThanOrderByCreatedAtDesc(
                sessionIds, threshold);
    }

    /**
     * 分页查询用户最近的题目（知识库"最近题目"）
     *
     * <p>P1/S-02（2026-09-20）：分页与计数下推数据库。此前全量加载后在内存
     * {@code limit(limit)}，且 total 取的是被截断后的条数——分页语义失真。
     * 现由数据库返回当前页与真实总数。
     *
     * @param userId 用户 ID
     * @param limit  每页条数（1-100）
     * @return Spring Data 分页对象：getContent() 当前页、getTotalElements() 真实总数
     */
    public Page<InterviewQuestionEntity> listRecentQuestionsByUser(String userId, int limit) {
        List<String> sessionIds = listSessionIdsByUser(userId);
        if (sessionIds.isEmpty()) {
            return Page.empty();
        }
        Pageable pageable = PageRequest.of(0, limit, Sort.by(Sort.Direction.DESC, "createdAt"));
        return questionRepository.findBySessionIdIn(sessionIds, pageable);
    }

    /** 取用户全部会话 ID（供题目查询收敛用）；无会话返回空列表 */
    private List<String> listSessionIdsByUser(String userId) {
        List<InterviewSessionEntity> sessions = sessionRepository.findByUserIdOrderByCreatedAtDesc(userId);
        return sessions.stream()
                .map(InterviewSessionEntity::getSessionId)
                .collect(Collectors.toList());
    }

    /**
     * 题目汇总统计（按分类、难度聚合）
     * 返回结构：
     * {
     *   "totalQuestions": 50,
     *   "answeredQuestions": 42,
     *   "wrongQuestions": 12,
     *   "averageScore": 72.5,
     *   "byCategory": [{"category":"Java基础","total":20,"answered":18,"wrong":5,"avgScore":70.0}, ...],
     *   "byDifficulty": [{"difficulty":"EASY","total":15,"answered":14,"wrong":2,"avgScore":80.0}, ...]
     * }
     *
     * <p>v1.98.0：聚合全部下推数据库。此前 {@code listAllQuestionsByUser} 全量加载该用户
     * 所有题目实体后内存流式聚合，知识库「题目汇总」与智能体工具
     * {@code AgentTools}（每轮对话可触发）都要为此拉全量行——题库越大开销越高。
     * 现为 4 条聚合 SQL（顶层 1 + 分类/难度分组 2 + 平均分复用既有查询），
     * 返回行数只与分组数相关，与题目数无关。输出结构与数值口径
     * （answered 判定、错题阈值 60、无评分时 avgScore=null、四舍五入到 1 位小数）不变。
     */
    public Map<String, Object> questionSummary(String userId) {
        final int wrongThreshold = 60;

        // v1.106.1（线上 P1）：聚合查询返回的是「行列表」，必须先取第一行再按下标读列。
        // 此前仓储方法声明为 Object[] 被 Spring Data 当成集合查询（长度 1、元素是行数组），
        // top[1] 直接越界 → 接口稳定 500。
        List<Object[]> topRows = questionRepository.summaryTopByUserId(userId, wrongThreshold);
        Object[] top = (topRows == null || topRows.isEmpty()) ? null : topRows.get(0);
        long total = top != null && top.length > 0 && top[0] instanceof Number n ? n.longValue() : 0L;
        long answered = top != null && top.length > 1 && top[1] instanceof Number n ? n.longValue() : 0L;
        long wrong = top != null && top.length > 2 && top[2] instanceof Number n ? n.longValue() : 0L;

        Double avg = questionRepository.avgEvaluationScoreByUserId(userId);
        Double avgScore = avg == null ? null : Math.round(avg * 10) / 10.0;

        Map<String, Object> result = new HashMap<>();
        result.put("totalQuestions", total);
        result.put("answeredQuestions", answered);
        result.put("wrongQuestions", wrong);
        result.put("averageScore", avgScore);
        result.put("byCategory",
                toSummaryStats(questionRepository.categorySummaryByUserId(userId, wrongThreshold), "category"));
        result.put("byDifficulty",
                toSummaryStats(questionRepository.difficultySummaryByUserId(userId, wrongThreshold), "difficulty"));
        return result;
    }

    /**
     * 把分组聚合行转换为统计项：每行 [key, total, answered, wrong, avgScore]。
     * 与原内存版 {@code buildStat} 等价：key 为 null 的行过滤、数值安全换算、
     * avgScore 四舍五入到 1 位小数（无评分时为 null，绝不输出 0.0）。
     */
    private List<Map<String, Object>> toSummaryStats(List<Object[]> rows, String keyName) {
        List<Map<String, Object>> stats = new java.util.ArrayList<>();
        if (rows == null) {
            return stats;
        }
        for (Object[] row : rows) {
            if (row == null || row.length < 5 || row[0] == null) {
                continue;
            }
            Map<String, Object> stat = new HashMap<>();
            stat.put(keyName, row[0]);
            stat.put("total", row[1] instanceof Number n ? n.longValue() : 0L);
            stat.put("answered", row[2] instanceof Number n ? n.longValue() : 0L);
            stat.put("wrong", row[3] instanceof Number n ? n.longValue() : 0L);
            Double avg = row[4] instanceof Number n ? n.doubleValue() : null;
            stat.put("avgScore", avg == null ? null : Math.round(avg * 10) / 10.0);
            stats.add(stat);
        }
        return stats;
    }
}
