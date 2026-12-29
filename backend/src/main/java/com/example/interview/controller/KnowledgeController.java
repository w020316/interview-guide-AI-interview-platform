package com.example.interview.controller;

import com.example.interview.common.Result;
import com.example.interview.entity.InterviewQuestionEntity;
import com.example.interview.service.InterviewSessionService;
import com.example.interview.service.RagSearchService;
import com.example.interview.util.TextUtil;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.stream.Collectors;

/**
 * RAG 知识库接口
 * - RAG 检索/问答/导入
 * - 关联模拟面试：错题总结、题目汇总
 */
@Slf4j
@Tag(name = "知识库", description = "RAG 检索、问答、批量导入、错题总结、题目汇总")
@RestController
@RequestMapping("/api/knowledge")
public class KnowledgeController {

    @Autowired private RagSearchService ragSearchService;
    @Autowired private InterviewSessionService sessionService;
    /**
     * RAG 健康跟踪（v1.34.1）：用于向用户暴露「知识库是否可用」。
     * {@code required = false} + 空值保护，避免切片单测未声明该 mock 时 NPE。
     */
    @Autowired(required = false) private com.example.interview.service.RagHealthTracker ragHealthTracker;

    /**
     * 知识库播种器（v1.99.0）：状态探测发现 embedding 恢复可用时触发补播。
     * {@code required = false}：切片单测未声明该 mock 时不注入，探测路径有对应空值保护。
     */
    @Autowired(required = false) private com.example.interview.config.KnowledgeSeedInitializer knowledgeSeedInitializer;

    /**
     * Embedding 服务地址（v1.99.0）：与 AiConfig 注入的是同一个配置项
     * （{@code app.ai.embedding.base-url} ← AI_EMBEDDING_BASE_URL）。
     * 未配置（本地联调未指定 embedding 供应商）时跳过探测，维持既有判定。
     */
    @org.springframework.beans.factory.annotation.Value("${app.ai.embedding.base-url:}")
    private String embeddingBaseUrl;

    /** 探测结果缓存时长：阳性 15 分钟；阴性只缓存 20 秒（避免恢复后仍长时间误报不可用） */
    private static final long EMBEDDING_PROBE_CACHE_MS = 15 * 60 * 1000L;
    private static final long EMBEDDING_NEGATIVE_CACHE_MS = 20_000L;

    /** 最近一次 embedding 探测时间与结果（volatile，读写无锁；探测本身被缓存节流） */
    private volatile long embeddingProbeAt = 0L;
    private volatile Boolean embeddingProbeOk = null;

    /**
     * 探测 embedding 服务当前是否可达（带 15 分钟缓存 + 3 秒超时）。
     *
     * <p><b>为什么探测</b>：健康快照是「历史」——播种失败往往只是启动时 embedding
     * 免费实例恰好休眠。向量库里有文档 + embedding 当前可达 ⇒ 检索链路实际可用，
     * 不该让一条历史快照把「知识库暂时不可用」的横幅永久挂在用户面前。
     *
     * <p><b>成本控制</b>：只在快照判不可用时探测，且结果缓存 15 分钟——最坏情况下
     * 每小时最多 4 次探测（每次可能唤醒一次休眠的 embedding，约 0.25 instance hours），
     * 折算约 30h/月，在保活预算的 233h 余量内；一旦补播成功状态转 UP，探测即停止。
     */
    private boolean embeddingReachable() {
        if (embeddingBaseUrl == null || embeddingBaseUrl.isBlank()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (embeddingProbeOk != null) {
            long ttl = embeddingProbeOk ? EMBEDDING_PROBE_CACHE_MS : EMBEDDING_NEGATIVE_CACHE_MS;
            if (now - embeddingProbeAt < ttl) return embeddingProbeOk;
        }
        boolean ok;
        try {
            java.net.http.HttpClient client = java.net.http.HttpClient.newBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(2))
                    .build();
            String url = embeddingBaseUrl.replaceAll("/+$", "") + "/health";
            java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(url))
                    .timeout(java.time.Duration.ofSeconds(3))
                    .GET()
                    .build();
            java.net.http.HttpResponse<String> resp =
                    client.send(request, java.net.http.HttpResponse.BodyHandlers.ofString());
            ok = resp.statusCode() == 200;
        } catch (Exception e) {
            log.debug("embedding 健康探测失败：{}", e.getMessage());
            ok = false;
        }
        embeddingProbeOk = ok;
        embeddingProbeAt = now;
        return ok;
    }

    /** 单条知识文档的字符上限（B-08），与 batchImport 的 8KB/条口径一致 */
    private static final int MAX_DOC_CHARS = 8192;

    /** 从 SecurityContext 获取当前登录用户 ID（JWT subject） */
    private String currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth.getPrincipal() == null) {
            throw new IllegalStateException("未认证用户");
        }
        return auth.getPrincipal().toString();
    }

    // ─────────────────────────────── RAG 知识库 ───────────────────────────────

    @Operation(summary = "知识库语义检索（检索层异常时返回 503 中文说明，不伪装成空结果）")
    @GetMapping("/search")
    public Result<String> search(@RequestParam(required = false) String query,
                                 @RequestParam(defaultValue = "5") int topK) {
        if (query == null || query.isBlank()) {
            return Result.error(400, "请输入要检索的关键词");
        }
        return Result.success(ragSearchService.search(query, topK, currentUserId()));
    }

    @Operation(summary = "RAG 增强问答")
    @PostMapping("/ask")
    public Result<String> ask(@RequestBody Map<String, String> request) {
        String question = request.get("question");
        if (question == null || question.isBlank()) return Result.error(400, "问题不能为空");
        return Result.success(ragSearchService.answerWithRag(question, currentUserId()));
    }

    @Operation(summary = "导入知识文档（简单模式，按用户隔离）")
    @PostMapping("/import")
    public Result<String> importKnowledge(@RequestBody Map<String, List<String>> request) {
        List<String> documents = request.get("documents");
        if (documents == null || documents.isEmpty()) return Result.error(400, "文档列表不能为空");
        // 限制单次导入数量，防止滥用
        if (documents.size() > 100) return Result.error(400, "单次最多导入 100 条文档");
        // B-08：与 batchImport 的 8KB/条一致地截断单条文档，防止超大文本直送 embedding
        // R10-04：截断必须**可见**（记 WARN）——「静默生效的上限」是本项目反复复发的缺陷模式，
        //          否则用户看到「成功导入 N 条」却不知道内容已被砍掉。
        // R10-F06：用 TextUtil.truncate 而非 String.substring —— 后者按 UTF-16 码元切，
        //          可能截在 emoji/生僻字的代理对中间，产生孤立 surrogate（坏字符）。
        List<String> safeDocs = new ArrayList<>(documents.size());
        int truncatedCount = 0;
        for (String doc : documents) {
            if (doc == null || doc.isBlank()) continue;
            if (doc.length() > MAX_DOC_CHARS) {
                truncatedCount++;
                safeDocs.add(TextUtil.truncate(doc, MAX_DOC_CHARS, ""));
            } else {
                safeDocs.add(doc);
            }
        }
        if (truncatedCount > 0) {
            log.warn("知识导入：{} 条文档超过 {} 字上限，已截断后入库（userId={}）",
                    truncatedCount, MAX_DOC_CHARS, currentUserId());
        }
        if (safeDocs.isEmpty()) return Result.error(400, "文档列表不能为空");
        int imported = ragSearchService.importKnowledge(safeDocs, currentUserId());
        return Result.success("成功导入 " + imported + " 条文档（请求 " + safeDocs.size() + " 条）");
    }

    /**
     * 批量导入 Markdown 知识分块（P1，按用户隔离）
     * POST /api/knowledge/import/batch
     * Body: {"category":"Spring","chunks":["内容1","内容2"]}
     */
    @Operation(summary = "批量导入 Markdown 知识分块并向量化（按用户隔离）")
    @PostMapping("/import/batch")
    public Result<Map<String, Object>> batchImport(@RequestBody Map<String, Object> request) {
        String category = (String) request.getOrDefault("category", "通用");
        // B-14：区分「缺失」与「类型错误」——缺失给「不能为空」，类型错误给「必须是数组」，
        // 避免 chunks 传数字等非 List 时抛 ClassCastException→500。
        Object chunksRaw = request.get("chunks");
        if (chunksRaw == null) return Result.error(400, "chunks 不能为空");
        if (!(chunksRaw instanceof List<?> rawChunks)) {
            return Result.error(400, "chunks 必须是字符串数组");
        }
        // R10-03：上面只校验了**外层容器**类型。泛型擦除让下面的 (List<String>) 强转不做任何检查，
        // 若元素是数字/对象（如 {"chunks":[1,2]}），后续 for-each 的隐式强转会抛
        // ClassCastException → HTTP 500（项目惯例应为 400）。故逐个校验元素类型。
        for (Object c : rawChunks) {
            if (!(c instanceof String)) {
                return Result.error(400, "chunks 必须是字符串数组");
            }
        }
        @SuppressWarnings("unchecked")
        List<String> chunks = (List<String>) rawChunks;
        if (chunks.isEmpty()) return Result.error(400, "chunks 不能为空");
        // 限制单次导入数量
        if (chunks.size() > 100) return Result.error(400, "单次最多导入 100 个分块");

        String userId = currentUserId();
        List<Document> docs = new ArrayList<>();
        int truncatedChunks = 0;
        for (String chunk : chunks) {
            if (chunk == null || chunk.isBlank()) continue;
            // 限制单个分块大小（8KB），防止超大文本拖慢向量化
            // R10-F06：同 importKnowledge，用 TextUtil.truncate 避免截断代理对产生坏字符
            String safeChunk = chunk;
            if (chunk.length() > 8192) {
                truncatedChunks++;
                safeChunk = TextUtil.truncate(chunk, 8192, "");
            }
            docs.add(Document.builder()
                    .id(UUID.randomUUID().toString())
                    .text(safeChunk)
                    .metadata(Map.of("category", category, "source", "batch-import", "userId", userId))
                    .build());
        }
        // R10-04：与 importKnowledge 同口径——截断必须可见，不能静默
        if (truncatedChunks > 0) {
            log.warn("知识分块导入：{} 个分块超过 8192 字上限，已截断后向量化（userId={}）",
                    truncatedChunks, userId);
        }
        // P1-04：经统一入库入口，受 maxDocuments 容量计数保护（此前直接 add 绕过保护，
        // 生产内存向量库会被批量导入撑爆）
        // U1：向量化依赖 embedding 服务，不可用时以 503 业务语义返回明确文案（替代 500）
        int stored;
        try {
            stored = ragSearchService.addToVectorStore(docs);
            // 导入后新内容立即可被检索：清掉旧检索缓存，避免空结果缓存把新条目挡住 10 分钟
            ragSearchService.clearSearchCache();
        } catch (Exception e) {
            throw new com.example.interview.common.BusinessException(
                    "AI 服务暂时不可用，知识导入失败，请稍后重试");
        }
        return Result.success(Map.of("imported", stored, "category", category));
    }

    /**
     * 知识库可用状态（v1.34.1，UX P3-5）
     *
     * <p><b>为什么需要</b>：知识库是一条依赖外部 Embedding 的服务链。当 Embedding 的 Key
     * 未配置/失效/欠费时，检索恒返回空、问答只能靠通用知识作答、导入直接失败——但从用户视角看
     * 「知识库」页面看起来一切正常，只是**永远搜不到东西**，无从判断是自己没导入还是服务有问题
     * （2026-09-21 生产实测即为此状态，且应用健康检查仍报 UP）。
     *
     * <p>本接口只返回**面向用户的粗粒度状态**，刻意不暴露堆内存/Redis/JVM 等基础设施细节
     * （那些保留在需认证的 {@code /api/health/detail}）：
     * <ul>
     *   <li>{@code available}：知识库当前是否可用；</li>
     *   <li>{@code documents}：已收录的知识条数（用户可据此判断「库是不是空的」）；</li>
     *   <li>{@code notice}：不可用时给用户看的一句人话解释。</li>
     * </ul>
     */
    @Operation(summary = "知识库可用状态（面向用户，不暴露基础设施细节）")
    @GetMapping("/status")
    public Result<Map<String, Object>> status() {
        int documents = ragSearchService.storedCount();
        Map<String, Object> rag = ragHealthTracker == null ? null
                : ragHealthTracker.snapshot(documents, ragSearchService.maxDocuments());

        String health = rag == null ? "UNKNOWN" : String.valueOf(rag.getOrDefault("status", "UNKNOWN"));
        // 状态以「真实检索是否健康」为第一判据，不再把「某次导入失败 / 启动播种历史失败」
        // 混同为「当前检索不可用」（误报根因）；没有检索样本时才回退到播种健康快照。
        boolean legacyOk = "UP".equals(health) || "UNKNOWN".equals(health) || "DISABLED".equals(health);
        boolean available;
        if (ragSearchService.hasSearchSample()) {
            available = ragSearchService.retrievalHealthy();
        } else {
            available = legacyOk;
            if (!available && embeddingReachable()) {
                available = true;
                if (knowledgeSeedInitializer != null) {
                    knowledgeSeedInitializer.triggerSeedRetryAsync();
                }
            }
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("available", available);
        data.put("documents", documents);
        if (!available) {
            data.put("notice", "知识库检索刚才未成功（向量服务可能正在冷启动或网络波动）。"
                    + "请点「重试检索」再试；恢复前 AI 问答会基于通用知识作答（不编造参考来源）。");
        }
        return Result.success(data);
    }

    /** 我的知识条目与分类统计（仅本人导入的条目，用于编辑/分类/批删） GET /api/knowledge/my-items */
    @Operation(summary = "我的知识条目与分类统计")
    @GetMapping("/my-items")
    public Result<Map<String, Object>> myItems(@RequestParam(required = false) String category,
                                               @RequestParam(defaultValue = "200") int limit) {
        var view = ragSearchService.myItems(category, currentUserId(), limit);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", view.items());
        data.put("categories", view.categories());
        data.put("totalOwned", view.totalOwned());
        return Result.success(data);
    }

    /** 编辑本人知识条目内容与分类 PUT /api/knowledge/{docId} */
    @Operation(summary = "编辑本人知识条目")
    @PutMapping("/{docId}")
    public Result<Map<String, Object>> updateDocument(@PathVariable String docId,
                                                      @RequestBody Map<String, Object> body) {
        Object c = body.get("content");
        String content = c instanceof String s ? s : "";
        Object cat = body.get("category");
        String category = cat == null ? "通用" : cat.toString();
        boolean ok = ragSearchService.updateOwnedDocument(docId, content, category, currentUserId());
        if (!ok) {
            throw new com.example.interview.common.ResourceNotFoundException("知识点不存在或无权编辑");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("updated", true);
        result.put("content", content.trim());
        result.put("category", category.isBlank() ? "通用" : category.trim());
        return Result.success(result);
    }

    /** 批量删除本人知识条目 POST /api/knowledge/batch-delete Body: {ids:[...]} */
    @Operation(summary = "批量删除本人知识条目（逐条归属校验）")
    @PostMapping("/batch-delete")
    public Result<Map<String, Object>> batchDelete(@RequestBody Map<String, Object> body) {
        Object idsRaw = body.get("ids");
        if (!(idsRaw instanceof List<?> list) || list.isEmpty()) {
            return Result.error(400, "请先选择要删除的知识条目");
        }
        List<String> ids = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof String s)) return Result.error(400, "ids 必须是字符串数组");
            ids.add(s);
        }
        int removed = ragSearchService.batchDeleteOwnedDocuments(ids, currentUserId());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("removed", removed);
        return Result.success(result);
    }

    /** 重命名本人某分类下所有条目的分类 PUT /api/knowledge/category/rename Body: {from, to} */
    @Operation(summary = "重命名我的知识分类（批量迁移该分类下我的条目）")
    @PutMapping("/category/rename")
    public Result<Map<String, Object>> renameCategory(@RequestBody Map<String, Object> body) {
        String from = body.get("from") == null ? "通用" : body.get("from").toString();
        String to = body.get("to") == null ? "" : body.get("to").toString();
        int updated = ragSearchService.renameOwnedCategory(from, to, currentUserId());
        return Result.success(Map.of("updated", updated));
    }

    // ─────────────────────────── 关联模拟面试 ───────────────────────────

    /**
     * 错题总结：查询当前用户所有评分低于阈值的题目
     * GET /api/knowledge/wrong-questions?threshold=60
     *
     * 返回题目详情 + 关联会话的岗位描述，便于用户回顾薄弱点
     */
    @Operation(summary = "错题总结：查询评分低于阈值的题目（关联模拟面试）")
    @GetMapping("/wrong-questions")
    public Result<Map<String, Object>> wrongQuestions(@RequestParam(defaultValue = "60") int threshold) {
        if (threshold < 0 || threshold > 100) {
            return Result.error(400, "threshold 必须在 0-100 之间");
        }
        String userId = currentUserId();
        List<InterviewQuestionEntity> wrong = sessionService.listWrongQuestionsByUser(userId, threshold);

        // 查询关联会话的岗位描述（B-10）：走 (sessionId, jobDescription) 投影查询，
        // 不把会话实体全部列拉进内存
        Map<String, String> sessionJobMap = sessionService.sessionJobDescriptions(userId);

        // 组装返回：题目 + 岗位
        List<Map<String, Object>> items = wrong.stream().map(q -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", q.getId());
            item.put("question", q.getQuestion());
            item.put("category", q.getCategory());
            item.put("difficulty", q.getDifficulty());
            item.put("userAnswer", q.getUserAnswer());
            item.put("referenceAnswer", q.getReferenceAnswer());
            item.put("evaluationScore", q.getEvaluationScore());
            item.put("sessionId", q.getSessionId());
            item.put("jobDescription", sessionJobMap.getOrDefault(q.getSessionId(), "未指定岗位"));
            item.put("createdAt", q.getCreatedAt());
            return item;
        }).collect(Collectors.toList());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", items.size());
        result.put("threshold", threshold);
        result.put("questions", items);
        return Result.success(result);
    }

    /**
     * 题目汇总：按分类、难度聚合统计
     * GET /api/knowledge/question-summary
     *
     * 返回：
     * - totalQuestions / answeredQuestions / wrongQuestions / averageScore
     * - byCategory: [{category, total, answered, wrong, avgScore}]
     * - byDifficulty: [{difficulty, total, answered, wrong, avgScore}]
     */
    @Operation(summary = "题目汇总：按分类/难度统计答题情况（关联模拟面试）")
    @GetMapping("/question-summary")
    public Result<Map<String, Object>> questionSummary() {
        String userId = currentUserId();
        return Result.success(sessionService.questionSummary(userId));
    }

    /**
     * 最近题目：查询当前用户最近的题目（用于知识库快速回顾）
     * GET /api/knowledge/recent-questions?limit=10
     */
    @Operation(summary = "最近题目：查询当前用户最近的面试题")
    @GetMapping("/recent-questions")
    public Result<Map<String, Object>> recentQuestions(@RequestParam(defaultValue = "10") int limit) {
        if (limit < 1 || limit > 100) limit = 10;
        String userId = currentUserId();
        // P1/S-02（2026-09-20）：分页与计数下推数据库。此前全量加载后内存 limit，
        // 且 total 返回被截断后的条数（=min(limit,总数)），分页语义失真；
        // 现在 total 为该用户题目真实总数，questions 为当前页。
        Page<InterviewQuestionEntity> page = sessionService.listRecentQuestionsByUser(userId, limit);

        List<Map<String, Object>> items = page.getContent().stream()
                .map(q -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", q.getId());
                    item.put("question", q.getQuestion());
                    item.put("category", q.getCategory());
                    item.put("difficulty", q.getDifficulty());
                    item.put("evaluationScore", q.getEvaluationScore());
                    item.put("sessionId", q.getSessionId());
                    item.put("createdAt", q.getCreatedAt());
                    return item;
                })
                .collect(Collectors.toList());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", page.getTotalElements());
        result.put("questions", items);
        return Result.success(result);
    }

    /**
     * 删除单条知识点（P1-5，2026-10-21 质量循环）。
     *
     * <p><b>为什么现在才补</b>：知识库从 v1.71 起就支持导入（单条 + 批量），但一直没有删除。
     * 误导入/测试数据一旦进库就永久污染 RAG 检索（面试出题会命中它），用户无任何自救手段。
     * 上一轮质量循环已把这条记为 G2-c 遗留，本轮确认仍未修复。
     *
     * <p><b>归属校验在 service 层</b>（{@link RagSearchService#deleteOwnedDocument}）：
     * 不存在与非本人统一返回 404，不泄露文档存在性。
     */
    @Operation(summary = "删除知识点（按用户隔离）")
    @DeleteMapping("/{docId}")
    public Result<Map<String, Object>> deleteDocument(@PathVariable String docId) {
        String userId = currentUserId();
        if (!ragSearchService.deleteOwnedDocument(docId, userId)) {
            throw new com.example.interview.common.ResourceNotFoundException("知识点不存在或无权删除");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("removed", 1);
        return Result.success(result);
    }
}
