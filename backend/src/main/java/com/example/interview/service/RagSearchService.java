package com.example.interview.service;

import com.example.interview.util.LocalPromptCache;
import com.example.interview.util.PromptSanitizer;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * RAG 知识库服务
 * - 向量检索面试八股文（按用户隔离）
 * - 构建带上下文的回答
 * - 通过 ObjectMapper 输出 JSON，避免手工拼接导致的安全/转义问题
 *
 * v1.8 起：所有 search/ask/import 均携带 userId，写入 metadata 并在检索时过滤
 * v1.10 起：去重相似度阈值可配置（app.rag.dedup-similarity-threshold）
 */
@Service
public class RagSearchService {

    private static final Logger log = LoggerFactory.getLogger(RagSearchService.class);

    /** metadata 中用户隔离字段名 */
    private static final String META_USER_ID = "userId";
    /** metadata 中共享知识标记（系统预置数据无 userId，标记为 shared） */
    private static final String META_SHARED = "shared";

    @Autowired
    private VectorStore vectorStore;

    @Autowired
    private ChatClient chatClient;

    @Autowired
    private ObjectMapper objectMapper;

    /** v1.14：AI 调用计数器（type=rag），埋点在 answerWithRag */
    @Autowired
    @Qualifier("aiCallRagCounter")
    private Counter ragCounter;

    /** v1.14：AI 响应耗时分布 */
    @Autowired
    private Timer aiCallTimer;

    /**
     * 去重相似度阈值：相似度 >= 此值视为重复文档，跳过导入
     * 通过 app.rag.dedup-similarity-threshold 配置，默认 0.90
     */
    @Value("${app.rag.dedup-similarity-threshold:0.90}")
    private double dedupSimilarityThreshold;

    /**
     * 触发知识自动补充的距离阈值（v1.34.0）。
     *
     * <p>SimpleVectorStore 返回的 {@code distance} 越小越相似（cosine distance，0 为完全相同）。
     * 当检索到的最相似文档距离仍大于此值时，视为「知识库实质未覆盖该主题」，
     * 触发 {@link AutoKnowledgeService} 异步沉淀一条新知识。
     *
     * <p><b>阈值取值依据（2026-09-20 真机实测）</b>：SimpleVectorStore 无论相关与否
     * 都会返回 topK 条结果，因此「有结果」不等于「覆盖」。实测距离分布：
     * <pre>
     *   在库命中（护理三查七对 → 命中同名条目）   bestDistance = 0.32
     *   不在库（医疗器械注册 → 仅命中「门诊诊疗流程」）bestDistance = 0.52
     *   不在库（航空配载 → 仅命中弱相关条目）        bestDistance = 0.52 左右
     * </pre>
     * 取 0.45 作为分界：命中场景（约 0.32）明显低于它，未命中场景（约 0.52）明显高于它，
     * 两侧各留约 0.07~0.13 的余量。
     *
     * <p>⚠️ 此值初始误设为 0.75，导致所有「检索到无关近邻」都被判为「已覆盖」，
     * 自动补充从未触发。**更换 embedding 模型后必须重新标定本阈值** ——
     * 不同模型的余弦距离尺度不同。
     */
    @Value("${app.rag.auto-supplement-max-distance:0.45}")
    private double autoSupplementMaxDistance;

    /**
     * 自动补充服务（延迟解析）。
     *
     * <p>用 {@code ObjectProvider} 而非直接 {@code @Autowired}：本服务被
     * {@code AutoKnowledgeService} 反向依赖（后者要调 {@code addToVectorStore} 入库），
     * 直接注入会形成构造期循环依赖。{@code ObjectProvider} 把解析推迟到首次使用，
     * 既打破环又不引入 {@code @Lazy} 代理的额外语义。
     */
    @Autowired
    private org.springframework.beans.factory.ObjectProvider<AutoKnowledgeService> autoKnowledgeProvider;

    /**
     * 向量库最大文档数（生产为内存 SimpleVectorStore，无上限会累积导致 512MB 容器 OOM）
     * 计数器与向量库同生命周期（重启同清零），超限后拒绝新增并提示
     */
    @Value("${app.rag.max-documents:500}")
    private int maxDocuments;

    /**
     * RAG 健康跟踪（v1.34.1）：旁路记录向量化失败原因，供 {@code /api/health/detail} 暴露。
     *
     * <p>声明为 {@code required = false} 并处处空值保护——本类在切片单测中以
     * {@code @InjectMocks} 构造，未声明该 mock 时为 null，不应因此 NPE。
     */
    @Autowired(required = false)
    private RagHealthTracker ragHealthTracker;

    /** 已入库文档计数（与内存向量库同生命周期） */
    private final java.util.concurrent.atomic.AtomicInteger storedDocs = new java.util.concurrent.atomic.AtomicInteger(0);

    /**
     * Micrometer 注册表（P2-D）：把检索缓存命中率暴露给管理后台。
     * 声明为 {@code required = false} 并在 {@link #bindSearchCacheMetrics()} 空值保护 ——
     * 切片单测以 {@code @InjectMocks} 构造本类时不会注入，不应因此启动失败。
     */
    @Autowired(required = false)
    private io.micrometer.core.instrument.MeterRegistry meterRegistry;

    /**
     * 把检索缓存的命中/未命中注册为 FunctionCounter（P2-D）。
     *
     * <p>背景：P2-09 引入的 {@link #searchCache} 只在内部维护 hit/miss 计数，
     * 管理后台「系统指标 → 缓存」读的是 {@code cache.hit.count}（AI 提示词缓存），
     * 检索缓存永远显示 0/0，新优化无法被观测。这里用 FunctionCounter 绑定
     * {@link LocalPromptCache#hitCount()} / {@link #missCount()}，Micrometer 读取时实时取值，
     * 无需在热路径上手动 increment。
     */
    @jakarta.annotation.PostConstruct
    void bindSearchCacheMetrics() {
        if (meterRegistry == null) {
            return;
        }
        io.micrometer.core.instrument.FunctionCounter
                .builder("rag.search.cache.hit", searchCache, LocalPromptCache::hitCount)
                .description("RAG 检索缓存命中次数")
                .register(meterRegistry);
        io.micrometer.core.instrument.FunctionCounter
                .builder("rag.search.cache.miss", searchCache, LocalPromptCache::missCount)
                .description("RAG 检索缓存未命中次数")
                .register(meterRegistry);
    }

    /**
     * 检索结果短 TTL 缓存（P2-09）。
     *
     * <p>背景：embedding 跑在**独立部署的 Render 免费实例**上，空闲即被挂起，
     * 首次请求要等它冷启动 —— 实测线上单次语义检索 25.66s（同期其他接口 0.9~2.4s）。
     * 检索结果是确定性的（同一 query + topK + 同一用户可见集合 → 同一结果），
     * 因此对 (userId, topK, query) 做 10 分钟缓存：重复检索直接命中，不再唤醒 embedding。
     *
     * <p>权衡：知识库写入后最长存在 10 分钟陈旧窗口，故导入/删除路径会主动
     * {@link #clearSearchCache()}。{@link #answerWithRag} 含 AI 生成、非确定性，不参与缓存。
     */
    private final LocalPromptCache searchCache = new LocalPromptCache(200);

    /** 检索结果缓存有效期（毫秒） */
    private static final long SEARCH_CACHE_TTL_MS = 10 * 60 * 1000L;

    /** 单批去重检查次数上限：每次检查 = 1 次 embedding 调用，批量大时限流保护（超出部分直接导入） */
    private static final int DEDUP_CHECK_LIMIT = 50;

    /**
     * 同步「已入库文档数」计数（v1.34.0）。
     *
     * <p>背景：{@link #storedDocs} 与内存向量库同生命周期。local profile 改用
     * 文件快照持久化后，重启会从磁盘恢复 N 条文档，但计数器仍是 0 ——
     * 这会让 {@link #maxDocuments} 上限失效，知识库被无界追加直至 OOM。
     * 因此持久化层在 {@code restore()} 之后必须回填真实条数。
     */
    public void syncStoredCount(int actualCount) {
        int safe = Math.max(0, actualCount);
        storedDocs.set(safe);
        log.info("向量库容量计数已同步为 {} 条（上限 {}）", safe, maxDocuments);
    }

    /**
     * 从持久化向量库回读真实条数并同步容量计数（P2-C）。
     *
     * <p><b>要解决的问题</b>：生产使用 pgvector（数据在应用重启后仍在），
     * 而 {@link #storedDocs} 是进程内计数，重启归零。播种走确定性 ID **覆盖写**，
     * {@link #addToVectorStore} 会把 69 条预置知识照常累加 —— 但用户导入的文档
     * 不会重播，于是重启后「计数 69、库里 69+N」，N 全部漏计。
     * 容量检查 {@code maxDocuments - storedDocs} 因此过度乐观，存在无界增长直至 OOM 的风险。
     *
     * <p><b>实现</b>：直接对 pgvector 表 {@code vector_store} 做 {@code count(*)}（与
     * {@code VectorDimensionMigrator} 同一约定表名），拿真实行数覆盖计数。
     * 本地 profile 用文件型向量库（无该表），查询失败时静默跳过 —— 那条路径
     * 已由 {@code VectorStorePersistenceManager} 在 restore 后回填。
     */
    public void syncStoredCountFromVectorStore() {
        if (jdbcTemplate == null) {
            return;
        }
        try {
            Long actual = jdbcTemplate.queryForObject("SELECT count(*) FROM vector_store", Long.class);
            if (actual != null) {
                syncStoredCount(actual.intValue());
            }
        } catch (Exception e) {
            // H2 / 文件型向量库等无 vector_store 表的场景：保持既有计数路径不变
            log.debug("向量库计数回读跳过（无 pgvector 表或查询失败）：{}", e.getMessage());
        }
    }

    /**
     * JdbcTemplate（P2-C）：仅在同步向量库真实条数时使用。
     * {@code required = false} + 空值保护 —— 切片单测不会注入，也不应依赖它。
     */
    @Autowired(required = false)
    private org.springframework.jdbc.core.JdbcTemplate jdbcTemplate;

    /** 当前已入库文档数（供健康检查/管理接口展示） */
    public int storedCount() {
        return storedDocs.get();
    }

    /** 容量上限（供管理接口展示） */
    public int maxDocuments() {
        return maxDocuments;
    }

    /**
     * 检索相关知识点（返回 JSON 数组字符串）
     * v1.8：按 userId 隔离，仅返回该用户导入的 + 系统预置共享文档
     *
     * @param query  查询文本
     * @param topK   返回条数（1-50）
     * @param userId 当前用户 ID（用于隔离）
     */
    public String search(String query, int topK, String userId) {
        if (query == null || query.isBlank()) {
            return "[]";
        }
        int safeK = Math.max(1, Math.min(topK, 50));
        // P3-16（v2.2.0）：先多取候选再按「关键词命中 + 个人知识权重」重排与过滤，
        // 避免用户刚导入的精确条目在第 topK 之外就被向量初筛挤掉。
        int candidateK = Math.min(60, Math.max(safeK * 4, 20));

        // P2-09：命中缓存直接返回；v2| 前缀使旧版未重排缓存部署后立即失效
        String cacheKey = "v2|" + userId + "|" + safeK + "|" + query.trim();
        String cached = searchCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        try {
            // 过滤条件：userId = 当前用户 OR shared = true
            FilterExpressionBuilder b = new FilterExpressionBuilder();
            SearchRequest.Builder reqBuilder = SearchRequest.builder()
                    .query(query)
                    .topK(candidateK)
                    .filterExpression(b.or(
                            b.eq(META_USER_ID, userId),
                            b.eq(META_SHARED, "true")
                    ).build());

            List<Document> docs = vectorStore.similaritySearch(reqBuilder.build());
            markRetrievalHealthy();

            if (docs == null || docs.isEmpty()) {
                // 空结果同样是确定性结论，必须缓存：否则查一个知识库未覆盖的词，
                // 每次都要把休眠中的 embedding 实例重新唤醒（P2-09 的代价场景）
                searchCache.put(cacheKey, "[]", SEARCH_CACHE_TTL_MS);
                return "[]";
            }

            String trimmedQuery = query.trim().toLowerCase(java.util.Locale.ROOT);
            String phraseNorm = trimmedQuery.replaceAll("\\s+", "");
            List<String> tokens = extractQueryTokens(trimmedQuery);

            record RankedItem(Map<String, Object> item, double score) {}
            List<RankedItem> ranked = new ArrayList<>(docs.size());
            for (Document doc : docs) {
                Map<String, Object> item = new HashMap<>();
                String content = doc.getText() == null ? "" : doc.getText();
                boolean owned = userId != null
                        && userId.equals(String.valueOf(doc.getMetadata().get(META_USER_ID)));
                Double distance = extractDistance(doc);
                Double similarity = distance == null ? null : Math.max(0.0, 1.0 - distance);

                String contentNorm = content.toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", "");
                boolean phraseMatch = !phraseNorm.isEmpty() && contentNorm.contains(phraseNorm);
                int tokenHits = 0;
                for (String tk : tokens) {
                    if (contentNorm.contains(tk)) tokenHits++;
                }
                double coverage = tokens.isEmpty() ? 0.0 : (double) tokenHits / tokens.size();
                double baseSim = similarity == null ? 0.0 : similarity;

                // 阈值过滤（distance 为 null 表示无距离信息，按历史契约保留并置后）：
                // 完整短语命中、≥80% 关键词覆盖、或向量相似度 ≥0.62 才保留；
                // 个人条目在相似度 ≥0.5 且至少命中 1 个关键词时也保留。
                boolean keep = distance == null || phraseMatch || coverage >= 0.8
                        || (similarity != null && similarity >= 0.62)
                        || (owned && similarity != null && similarity >= 0.5 && tokenHits > 0);
                if (!keep) continue;

                double effectiveScore = baseSim + (owned ? 0.08 : 0.0)
                        + (phraseMatch ? 0.25 : 0.15 * coverage);

                item.put("id", doc.getId());
                item.put("content", content);
                item.put("category", categoryOf(doc.getMetadata()));
                item.put("score", distance);   // 历史契约字段（语义同 distance）
                item.put("distance", distance); // 余弦距离：越小越相似
                item.put("similarity", similarity); // 向量余弦相似度
                item.put("owned", owned);
                item.put("source", owned ? "个人知识" : "共享知识");
                ranked.add(new RankedItem(item, effectiveScore));
            }
            // 稳定排序：分数相同保持向量初筛原顺序
            ranked.sort((x, y) -> Double.compare(y.score(), x.score()));
            List<Map<String, Object>> result = new ArrayList<>(Math.min(safeK, ranked.size()));
            for (int i = 0; i < ranked.size() && i < safeK; i++) {
                result.add(ranked.get(i).item());
            }
            String json = objectMapper.writeValueAsString(result);
            searchCache.put(cacheKey, json, SEARCH_CACHE_TTL_MS);
            return json;
        } catch (Exception e) {
            // 检索失败不写缓存；同时必须如实报错，绝不把「检索层故障」伪装成「没有匹配内容」（返回 []）。
            lastSearchFailureAt = System.currentTimeMillis();
            lastSearchErrorReason = e.getMessage() == null ? "向量检索异常" :
                    (e.getMessage().length() > 120 ? e.getMessage().substring(0, 120) : e.getMessage());
            log.warn("RAG 检索失败 query='{}'：{}", query, e.getMessage());
            throw new com.example.interview.common.BusinessException(
                    "知识库检索服务暂时不可用（向量服务可能正在冷启动或网络波动），请点击「重试」；也可稍后再试", e);
        }
    }

    /** 提取检索词中的英文/数字词与连续中文词段（小写），用于关键词重合度计算 */
    static List<String> extractQueryTokens(String lowerQuery) {
        List<String> tokens = new ArrayList<>();
        if (lowerQuery == null || lowerQuery.isBlank()) return tokens;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[a-z0-9+#.]+|[\\u4e00-\\u9fa5]+").matcher(lowerQuery);
        while (m.find()) {
            String t = m.group().trim();
            if (!t.isEmpty() && !tokens.contains(t)) tokens.add(t);
        }
        return tokens;
    }

    /**
     * 清空检索缓存（P2-09）：知识库内容变更后调用，消除 10 分钟陈旧窗口。
     */
    public void clearSearchCache() {
        searchCache.clear();
    }

    /**
     * 检索链路自愈（v1.99.0）。
     *
     * <p><b>要解决的问题</b>：状态判定依据的是「历史快照」——播种失败或某次入库失败
     * 会把健康状态钉在 DEGRADED/FAILED，直到下次重启；而生产里最常见的失败原因恰恰是
     * 「后端启动时 embedding 免费实例还在休眠」这种**一次性时序问题**。
     * 结果是向量库里明明有文档、检索也实际能命中，前端却持续显示「知识库暂时不可用」。
     *
     * <p><b>实现</b>：一次成功的 {@code similaritySearch} 调用本身就完整走通了
     * 「query 向量化 → 向量库查询」链路（哪怕结果为空），足以证明当前检索可用。
     * 此时清除残留的运行期失败记录，并把「播种失败」升级为可用——
     * 播种本身幂等（确定性 ID 覆盖写），真正缺的预置知识会在补播中补齐。
     */
    private volatile long lastSearchSuccessAt = 0L;
    private volatile long lastSearchFailureAt = 0L;
    private volatile String lastSearchErrorReason = null;

    private void markRetrievalHealthy() {
        lastSearchSuccessAt = System.currentTimeMillis();
        lastSearchErrorReason = null;
        if (ragHealthTracker == null) {
            return;
        }
        ragHealthTracker.clearFailure();
        if (ragHealthTracker.seedStatus() == RagHealthTracker.SeedStatus.FAILED) {
            ragHealthTracker.markSeed(RagHealthTracker.SeedStatus.SUCCESS,
                    "检索链路自愈：一次成功检索证明 Embedding 与向量库当前可用");
        }
    }

    /** 是否有过真实检索尝试（没有检索样本时由调用方回退到播种健康快照判断） */
    public boolean hasSearchSample() {
        return lastSearchSuccessAt > 0 || lastSearchFailureAt > 0;
    }

    /** 检索链路当前是否健康：最近一次检索尝试距上次成功更近，且上次成功不早于上次失败 */
    public boolean retrievalHealthy() {
        return lastSearchFailureAt == 0 || lastSearchSuccessAt >= lastSearchFailureAt;
    }

    public String lastSearchErrorReason() {
        return lastSearchErrorReason;
    }

    private static String categoryOf(Map<String, Object> meta) {
        if (meta == null) return "通用";
        Object c = meta.get("category");
        return c == null || String.valueOf(c).isBlank() ? "通用" : String.valueOf(c);
    }

    /**
     * 构建带上下文的回答（按 userId 隔离检索）
     * - 失败时返回兜底提示，避免返回 null 让前端崩
     *
     * @param question 用户问题
     * @param userId   当前用户 ID
     */
    public String answerWithRag(String question, String userId) {
        if (question == null || question.isBlank()) {
            return "问题不能为空";
        }

        long start = System.nanoTime();
        try {
            // 1. 检索相关知识（按 userId 隔离）
            String relatedKnowledge = "";
            // 默认认为「知识库未覆盖」；只有检索到足够相似的文档才置为 false
            boolean topicMissing = true;
            try {
                FilterExpressionBuilder b = new FilterExpressionBuilder();
                SearchRequest req = SearchRequest.builder()
                        .query(question)
                        .topK(5)
                        .filterExpression(b.or(
                                b.eq(META_USER_ID, userId),
                                b.eq(META_SHARED, "true")
                        ).build())
                        .build();
                List<Document> docs = vectorStore.similaritySearch(req);
                markRetrievalHealthy();
                if (docs != null && !docs.isEmpty()) {
                    StringBuilder sb = new StringBuilder();
                    double bestDistance = Double.MAX_VALUE;
                    for (Document doc : docs) {
                        sb.append("【参考】").append(doc.getText()).append("\n\n");
                        Double d = extractDistance(doc);
                        if (d != null) {
                            bestDistance = Math.min(bestDistance, d);
                        }
                    }
                    relatedKnowledge = sb.toString();
                    // 命中足够相似的文档才算「已覆盖」；否则只是检索到的近邻噪声
                    topicMissing = bestDistance > autoSupplementMaxDistance;
                    if (topicMissing) {
                        log.debug("RAG 命中但相似度不足（bestDistance={} > {}），视为未覆盖该主题",
                                bestDistance, autoSupplementMaxDistance);
                    }
                }
            } catch (Exception e) {
                log.warn("RAG 检索失败 query='{}'：{}", question, e.getMessage());
            }

            // 1.1 知识库未覆盖该主题 → 异步沉淀一条通用知识，下次同类问题即可命中。
            // 全行业覆盖无法靠预置知识穷举，这是知识库随使用自动生长的关键机制。
            // 注意：异步投递，绝不影响本次回答的时延。
            if (topicMissing) {
                try {
                    AutoKnowledgeService svc = autoKnowledgeProvider.getIfAvailable();
                    if (svc != null) {
                        svc.supplementAsync(question);
                    }
                } catch (Exception e) {
                    log.debug("触发知识自动补充失败（已忽略）：{}", e.toString());
                }
            }

            // 2. 构建 RAG Prompt（使用 StringBuilder 避免 String.format 注入风险）
            // v1.34.0：此前写死「你是一个 Java 后端面试助手」，与平台定位冲突 ——
            // 本平台是全行业 AI 面试辅助（财会/法律/医疗/教育/销售/制造等），
            // 写死 IT 语境会让非技术岗问答被强行往编程方向带偏。
            StringBuilder promptBuilder = new StringBuilder()
                    .append("你是一位资深的面试辅导专家，服务范围覆盖**全行业**：")
                    .append("技术研发、产品与设计、金融与财会、法律、医疗与护理、教育与科研、")
                    .append("人力资源、销售与市场、运营与电商、制造与工程、行政与公共服务等。\n")
                    .append("请根据以下参考资料回答问题。\n\n")
                    .append("【参考资料】\n")
                    .append(relatedKnowledge.isEmpty() ? "无" : relatedKnowledge)
                    .append("\n【问题】\n")
                    .append(PromptSanitizer.sanitize(question))
                    .append("\n\n要求：\n")
                    .append("1. 回答要准确、有条理\n")
                    .append("2. 尽量引用参考资料\n")
                    .append("3. 如果资料不足，明确说明\n")
                    .append("4. 先判断提问所属行业与岗位，用该行业的专业术语作答；")
                    .append("不要假设提问者一定来自互联网/IT 行业\n");
            if (relatedKnowledge.isEmpty()) {
                // P1-11：没有检索到任何参考资料时，模型仍可能编造「[参考1]」角标，
                // 让用户以为回答有出处。这里明确禁止任何引用标记与「来自知识库」的表述。
                promptBuilder.append("5. 本次【参考资料】为「无」：回答中禁止出现「[参考1]」「[参考2]」"
                        + "等任何引用角标，禁止声称内容来自知识库，直接基于通用知识作答\n");
            }

            // 3. 调用 AI 并做空值校验（v1.23.1：纳入全局 AI 并发闸门）
            String response = com.example.interview.ai.AiConcurrencyGuard.call(() ->
                    chatClient.prompt()
                            .user(promptBuilder.toString())
                            .call()
                            .content());

            if (response == null || response.isBlank()) {
                log.warn("AI 返回内容为空，question='{}'", question);
                return "AI 暂时无法生成回答，请稍后重试。";
            }

            return response;
        } finally {
            // v1.14：统一埋点
            ragCounter.increment();
            aiCallTimer.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
        }
    }

    /**
     * 统一的向量入库入口（P1-04）：全部写入路径（知识导入/批量导入/简历向量化）必须经此方法，
     * 受 maxDocuments 容量计数保护。生产为全内存 SimpleVectorStore（-Xmx220m），
     * 任何绕过计数的 add 都会造成无界内存增长直至 OOM。
     *
     * @return 实际入库条数（容量不足时部分入库；容量耗尽返回 0）
     */
    public int addToVectorStore(List<Document> docs) {
        if (docs == null || docs.isEmpty()) {
            return 0;
        }
        int remaining = maxDocuments - storedDocs.get();
        if (remaining <= 0) {
            log.warn("向量入库被拒绝：已达容量上限 {} 条", maxDocuments);
            return 0;
        }
        List<Document> accepted = docs.size() <= remaining ? docs : new ArrayList<>(docs.subList(0, remaining));
        // v1.34.1：记录向量化故障供 /api/health/detail 暴露。
        // 入库失败最常见的原因是 Embedding 服务不可用（Key 缺失/失效/欠费/维度不匹配），
        // 而调用方（如批量导入）会把它转成 503，日志在平台上不易翻查；
        // 旁路记录最近一次失败原因后，监控侧无需登录平台即可定位。
        try {
            vectorStore.add(accepted);
        } catch (RuntimeException e) {
            if (ragHealthTracker != null) {
                ragHealthTracker.markFailure("向量化入库失败：" + e.getMessage());
            }
            throw e;
        }
        if (ragHealthTracker != null) {
            // 一次成功入库即清除历史失败，避免旧故障长期驻留造成误判
            ragHealthTracker.clearFailure();
        }
        storedDocs.addAndGet(accepted.size());
        if (accepted.size() < docs.size()) {
            log.warn("向量库容量不足：请求 {} 条，仅入库 {} 条（上限 {}）", docs.size(), accepted.size(), maxDocuments);
        }
        return accepted.size();
    }

    /**
     * 统一的向量删除入口（v1.34.1，P2-6）：与 {@link #addToVectorStore} 配对，
     * 删除时同步递减容量计数。
     *
     * <p><b>背景</b>：简历向量化走「先删后加」的 upsert 覆盖，此前直接调用
     * {@code vectorStore.delete}，绕过了 {@link #storedDocs} 计数；而计数只有 {@code set}
     * （启动恢复）与 {@code addAndGet}（新增）两处写入，**没有任何递减路径** ——
     * 反复分析同一份简历会让计数单调虚高，容量检查 {@code maxDocuments - storedDocs}
     * 越来越保守，最终出现「向量库实际未满却拒绝导入知识」。
     *
     * @return 实际请求删除的条数（删除失败返回 0 且不改计数）
     */
    public int removeFromVectorStore(List<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        try {
            vectorStore.delete(ids);
        } catch (Exception e) {
            // 删除失败则计数不动，保持与真实库一致（宁可偏保守，不可偏乐观）
            log.warn("向量删除失败（容量计数保持不变）：{}", e.getMessage());
            return 0;
        }
        // 递减并钳到 0：重复删除或与启动恢复竞争时，计数可能被压到真实值以下
        storedDocs.updateAndGet(cur -> Math.max(0, cur - ids.size()));
        // 知识库内容已变更：必须立即清检索缓存，否则删除的条目在缓存 TTL 内还能搜出来
        clearSearchCache();
        return ids.size();
    }

    /**
     * 删除归属于指定用户的知识文档（P1-5，2026-10-21 质量循环）。
     *
     * <p><b>为什么必须校验归属</b>：向量库的 docId 是全局 UUID，用户 A 只要猜到/拿到
     * B 的 docId 就能删掉别人的知识点 —— 这是典型 IDOR。所以「查不到」与「不是你的」
     * 对外必须返回同一个结果（404），不泄露文档存在性。
     *
     * <p><b>两种存储介质</b>：
     * <ul>
     *   <li>prod（pgvector）：直接查 {@code vector_store.metadata->>'userId'} 比对。
     *       查不到行 = 文档不存在；查询异常 = 拒绝删除（宁可删不掉，不可误删）。</li>
     *   <li>local（文件型 SimpleVectorStore）：无 {@code vector_store} 表，也没有
     *       「按 id 取元数据」的 API，无法校验归属。local profile 是单用户开发环境，
     *       不存在多租户越权面，故退化为直接删除。</li>
     * </ul>
     *
     * @param docId  向量文档 id（UUID 字符串）
     * @param userId 当前登录用户 id
     * @return true 表示确实删除了 1 条；false 表示不存在、非本人或校验失败
     */
    public boolean deleteOwnedDocument(String docId, String userId) {
        if (docId == null || docId.isBlank() || userId == null || userId.isBlank()) {
            return false;
        }
        java.util.UUID uuid;
        try {
            uuid = java.util.UUID.fromString(docId.trim());
        } catch (IllegalArgumentException e) {
            return false; // 非 UUID 形态，一定不存在
        }
        if (jdbcTemplate != null) {
            try {
                String owner = jdbcTemplate.queryForObject(
                        "SELECT metadata->>'userId' FROM vector_store WHERE id = ?",
                        String.class, uuid);
                if (!userId.equals(owner)) {
                    log.info("拒绝删除非本人知识文档：docId={} owner={} requester={}", docId, owner, userId);
                    return false;
                }
                return removeFromVectorStore(List.of(docId)) > 0;
            } catch (org.springframework.dao.EmptyResultDataAccessException e) {
                return false; // 文档不存在
            } catch (Exception e) {
                // 表不存在（H2 / 文件型库）或查询失败：拒绝删除，避免「校验不了就放行」
                log.warn("知识文档归属校验失败，已拒绝删除：docId={} 原因={}", docId, e.getMessage());
                return false;
            }
        }
        // 本地文件型向量库：无多租户面，直接删
        return removeFromVectorStore(List.of(docId)) > 0;
    }

    /**
     * 注销账号（v1.100.0）：清理该用户在向量库中的全部知识文档。
     *
     * <p>生产为 pgvector，按 {@code metadata->>'userId'} 一条 SQL 批删；与
     * {@link #deleteOwnedDocument} 的归属判定同一口径。无 {@code vector_store} 表
     * （H2 / 本地文件型库）或查询失败时返回 0 —— 注销主流程不应被向量层卡死，
     * 账号行与其余业务数据仍会被 {@code AccountDeletionService} 删除。
     *
     * @return 实际删除的文档条数
     */
    public int purgeUserDocuments(String userId) {
        if (userId == null || userId.isBlank() || jdbcTemplate == null) {
            return 0;
        }
        try {
            int n = jdbcTemplate.update(
                    "DELETE FROM vector_store WHERE metadata->>'userId' = ?", userId);
            if (n > 0) {
                storedDocs.updateAndGet(cur -> Math.max(0, cur - n));
            }
            return n;
        } catch (Exception e) {
            log.info("清理用户向量文档跳过（无 pgvector 表或删除失败）：{}", e.getMessage());
            return 0;
        }
    }

    /**
     * 导入知识文档到向量库（绑定 userId）
     * - 空列表直接返回，避免无意义调用
     * - 去重预检：对每个文档做相似度搜索，相似度 >= {@link #DEDUP_SIMILARITY_THRESHOLD} 视为重复，跳过
     * - 异常时仅记录日志，不抛出，避免影响批量导入主流程
     *
     * @param documents 文档文本列表
     * @param userId    当前用户 ID（写入 metadata 实现隔离）
     * @return 实际导入的文档数量（重复跳过的不计入）
     */
    public int importKnowledge(List<String> documents, String userId) {
        if (documents == null || documents.isEmpty()) {
            return 0;
        }
        // P2-09：知识库内容即将变化，清掉检索缓存，避免新导入的知识 10 分钟内检索不到
        clearSearchCache();
        try {
            FilterExpressionBuilder b = new FilterExpressionBuilder();
            List<Document> docs = new ArrayList<>();
            int skipped = 0;
            int skippedExact = 0;
            int dedupChecks = 0;
            // v1.34.1 改进（P2-11）：先用哈希集合剔除**批次内精确重复**，再做相似度预检。
            // 此前 DEDUP_CHECK_LIMIT=50 的语义是「每批只对前 50 条做相似度检查，其余直接入库」，
            // 若前 50 条里有大量完全相同的文本，会白白消耗 50 次 embedding 配额
            //（每次 isDuplicate = 1 次 embedding），而真正的重复条目却因超出上限被放行入库。
            // 现精确重复零成本拦截，有限的相似度预算全部用于互不相同的新文本。
            java.util.Set<String> seenInBatch = new java.util.HashSet<>();
            for (String text : documents) {
                if (text == null || text.isBlank()) continue;
                if (!seenInBatch.add(text.trim())) {
                    skippedExact++;
                    continue;
                }
                // 去重预检：搜索该用户已有文档中是否存在高度相似的（每批最多 50 次，超出直接导入）。
                // P2-12：计数移入条件内——重复路径也消耗一次 embedding 调用，必须占用检查配额，
                // 否则重复率高的批次完全失去限流保护
                if (dedupChecks < DEDUP_CHECK_LIMIT) {
                    dedupChecks++;
                    if (isDuplicate(text, userId, b)) {
                        skipped++;
                        continue;
                    }
                }
                docs.add(Document.builder()
                        .text(text)
                        .metadata(Map.of("type", "knowledge", META_USER_ID, userId))
                        .build());
            }
            if (docs.isEmpty()) {
                log.info("知识库导入：{} 条全部重复或为空，跳过（批次内精确重复 {} 条）",
                        documents.size(), skippedExact);
                return 0;
            }
            // 统一入库入口：容量上限保护 + 计数（P1-04）
            int stored = addToVectorStore(docs);
            if (stored > 0 && (skipped > 0 || skippedExact > 0)) {
                log.info("知识库导入：{} 条新增，{} 条库内重复跳过，{} 条批次内精确重复跳过",
                        stored, skipped, skippedExact);
            }
            return stored;
        } catch (Exception e) {
            log.error("知识库导入失败：{}", e.getMessage(), e);
            return 0;
        }
    }

    /**
     * 检查该用户已有文档中是否存在与 text 高度相似的（去重预检）
     * - 仅搜索当前用户的文档，不影响其他用户
     * - 去重检查失败不阻断导入（返回 false，按非重复处理）
     */
    private boolean isDuplicate(String text, String userId, FilterExpressionBuilder b) {
        try {
            SearchRequest dedupReq = SearchRequest.builder()
                    .query(text)
                    .topK(1)
                    .similarityThreshold(dedupSimilarityThreshold)
                    .filterExpression(b.eq(META_USER_ID, userId).build())
                    .build();
            List<Document> existing = vectorStore.similaritySearch(dedupReq);
            return existing != null && !existing.isEmpty();
        } catch (Exception e) {
            log.debug("去重检查失败，按非重复处理：{}", e.getMessage());
            return false;
        }
    }

    /**
     * 从检索结果中取出距离值。
     *
     * <p>不同 VectorStore 实现写入的兼容字段名不一致：SimpleVectorStore 写 {@code distance}，
     * 部分实现（含 pgvector）在 metadata 中落 {@code score} / {@code similarity}。
     * 这里按优先级兼容读取，取不到返回 {@code null}（调用方按「无法判断」处理，
     * 不会误判为「已覆盖」而漏掉自动补充）。
     */
    private static Double extractDistance(Document doc) {
        if (doc == null || doc.getMetadata() == null) {
            return null;
        }
        for (String key : new String[]{"distance", "score", "similarity"}) {
            Object v = doc.getMetadata().get(key);
            if (v instanceof Number n) {
                return n.doubleValue();
            }
        }
        return null;
    }

    // ───────────────── 用户知识条目管理（编辑 / 我的条目 / 批删 / 分类管理） ─────────────────

    public record OwnedItem(String id, String content, String category) {}

    public record MyItemsView(List<OwnedItem> items, List<Map<String, Object>> categories, int totalOwned) {}

    /**
     * 读取一条本人拥有的条目（SimpleVectorStore 读内存 Map；pgvector 走 vector_store 表）。
     * 非本人或不存在一律返回 null，不泄露存在性。
     */
    private OwnedItem findOwnedItem(String docId, String userId) {
        if (docId == null || docId.isBlank() || userId == null || userId.isBlank()) return null;
        String id = docId.trim();
        if (vectorStore instanceof com.example.interview.ai.PersistentSimpleVectorStore pvs) {
            Document d = pvs.findDocument(id);
            if (d == null || d.getMetadata() == null) return null;
            if (!userId.equals(String.valueOf(d.getMetadata().get(META_USER_ID)))) return null;
            return new OwnedItem(id, d.getText() == null ? "" : d.getText(), categoryOf(d.getMetadata()));
        }
        if (jdbcTemplate != null) {
            try {
                java.util.UUID uuid = java.util.UUID.fromString(id);
                String owner = jdbcTemplate.queryForObject(
                        "SELECT metadata->>'userId' FROM vector_store WHERE id = ?", String.class, uuid);
                if (!userId.equals(owner)) return null;
                List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                        "SELECT content, metadata->>'category' AS category FROM vector_store WHERE id = ?", uuid);
                if (rows.isEmpty()) return null;
                Map<String, Object> row = rows.get(0);
                String content = row.get("content") == null ? "" : String.valueOf(row.get("content"));
                String cat = row.get("category") == null || String.valueOf(row.get("category")).isBlank()
                        ? "通用" : String.valueOf(row.get("category"));
                return new OwnedItem(id, content, cat);
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    /** 拉取本人拥有的全部原始条目（用于列表与分类聚合） */
    private List<OwnedItem> listAllOwnedItems(String userId) {
        List<OwnedItem> out = new ArrayList<>();
        if (userId == null || userId.isBlank()) return out;
        if (vectorStore instanceof com.example.interview.ai.PersistentSimpleVectorStore pvs) {
            for (Document d : pvs.listAllDocuments()) {
                if (d == null || d.getMetadata() == null) continue;
                if (!userId.equals(String.valueOf(d.getMetadata().get(META_USER_ID)))) continue;
                out.add(new OwnedItem(d.getId(), d.getText() == null ? "" : d.getText(), categoryOf(d.getMetadata())));
            }
            return out;
        }
        if (jdbcTemplate != null) {
            try {
                List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                        "SELECT id, content, metadata->>'category' AS category FROM vector_store WHERE metadata->>'userId' = ?",
                        userId);
                for (Map<String, Object> row : rows) {
                    Object id = row.get("id");
                    if (id == null) continue;
                    String cat = row.get("category") == null || String.valueOf(row.get("category")).isBlank()
                            ? "通用" : String.valueOf(row.get("category"));
                    out.add(new OwnedItem(String.valueOf(id),
                            row.get("content") == null ? "" : String.valueOf(row.get("content")), cat));
                }
            } catch (Exception e) {
                log.warn("查询本人知识条目列表失败：{}", e.getMessage());
            }
        }
        return out;
    }

    /** 我的知识条目 + 分类计数（分类筛选可空），按分类名排序稳定输出 */
    public MyItemsView myItems(String categoryFilter, String userId, int limit) {
        List<OwnedItem> all = listAllOwnedItems(userId);
        Map<String, Integer> counts = new java.util.TreeMap<>();
        for (OwnedItem it : all) counts.merge(it.category(), 1, Integer::sum);
        String filter = categoryFilter == null ? "" : categoryFilter.trim();
        int safeLimit = Math.max(1, Math.min(limit, 500));
        List<OwnedItem> filtered = all.stream()
                .filter(it -> filter.isEmpty() || filter.equals(it.category()))
                .limit(safeLimit)
                .toList();
        List<Map<String, Object>> cats = new ArrayList<>();
        counts.forEach((name, cnt) -> {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("name", name);
            m.put("count", cnt);
            cats.add(m);
        });
        return new MyItemsView(filtered, cats, all.size());
    }

    /** 编辑本人条目内容/分类（覆盖写同 ID 文档，向量库总条数不变；失败抛可重试业务异常） */
    public boolean updateOwnedDocument(String docId, String content, String category, String userId) {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) throw new com.example.interview.common.BusinessException(400, "知识内容不能为空");
        if (text.length() > 8192) throw new com.example.interview.common.BusinessException(400, "单条知识内容不能超过 8192 字");
        String cat = category == null || category.isBlank() ? "通用" : category.trim();
        if (cat.length() > 60) throw new com.example.interview.common.BusinessException(400, "分类名称不能超过 60 字");

        OwnedItem existing = findOwnedItem(docId, userId);
        if (existing == null) return false;
        try {
            Document updated = Document.builder()
                    .id(existing.id())
                    .text(text)
                    .metadata(Map.of(META_USER_ID, userId, "category", cat, "source", "user-edit"))
                    .build();
            vectorStore.add(List.of(updated));
        } catch (Exception e) {
            if (ragHealthTracker != null) ragHealthTracker.markFailure("编辑知识向量化失败：" + e.getMessage());
            throw new com.example.interview.common.BusinessException(
                    "保存失败：知识向量化服务暂时不可用，请稍后点击重试", e);
        }
        clearSearchCache();
        markRetrievalHealthy();
        return true;
    }

    /** 批量删除本人条目（逐条走 deleteOwnedDocument 归属校验），返回实际删除条数 */
    public int batchDeleteOwnedDocuments(List<String> docIds, String userId) {
        if (docIds == null || docIds.isEmpty()) return 0;
        int removed = 0;
        java.util.Set<String> unique = new java.util.LinkedHashSet<>();
        for (String id : docIds) {
            if (id != null && !id.isBlank() && unique.size() < 100) unique.add(id.trim());
        }
        for (String id : unique) {
            if (deleteOwnedDocument(id, userId)) removed++;
        }
        clearSearchCache();
        return removed;
    }

    /** 把本人某个分类下的全部条目改名到新分类（条数不变），返回更新条数 */
    public int renameOwnedCategory(String fromCategory, String toCategory, String userId) {
        String from = fromCategory == null || fromCategory.isBlank() ? "通用" : fromCategory.trim();
        String to = toCategory == null ? "" : toCategory.trim();
        if (to.isEmpty()) throw new com.example.interview.common.BusinessException(400, "新分类名称不能为空");
        if (to.length() > 60) throw new com.example.interview.common.BusinessException(400, "分类名称不能超过 60 字");

        List<OwnedItem> targets = listAllOwnedItems(userId).stream()
                .filter(it -> from.equals(it.category())).limit(200).toList();
        if (targets.isEmpty()) return 0;
        try {
            List<Document> docs = targets.stream()
                    .map(it -> Document.builder().id(it.id()).text(it.content())
                            .metadata(Map.of(META_USER_ID, userId, "category", to, "source", "category-rename")).build())
                    .toList();
            vectorStore.add(docs);
        } catch (Exception e) {
            throw new com.example.interview.common.BusinessException(
                    "分类重命名失败：向量化服务暂时不可用，请稍后重试", e);
        }
        clearSearchCache();
        markRetrievalHealthy();
        return targets.size();
    }

}
