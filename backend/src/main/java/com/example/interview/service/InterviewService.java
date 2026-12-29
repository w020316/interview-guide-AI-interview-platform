package com.example.interview.service;

import com.example.interview.util.HashUtil;
import com.example.interview.util.JsonRepairUtil;
import com.example.interview.util.PromptSanitizer;
import com.example.interview.util.TextUtil;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * AI 模拟面试服务
 * - 根据简历 + 岗位生成个性化面试题
 * - 评估用户回答质量
 */
@Service
public class InterviewService {

    private static final Logger log = LoggerFactory.getLogger(InterviewService.class);

    @Autowired
    private ChatClient chatClient;

    /** P2-05（v2.2.0）：附图先经视觉模型识别为文字描述，再交给文本评估链，失败自动降级纯文本 */
    @Autowired(required = false)
    private InterviewImageVisionService imageVisionService;

    @Autowired
    private VectorStore vectorStore;

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;

    @Autowired
    @Qualifier("aiCallQuestionCounter")
    private Counter questionCounter;

    @Autowired
    @Qualifier("aiCallEvaluateCounter")
    private Counter evaluateCounter;

    @Autowired
    private Timer aiCallTimer;

    private static final String QUESTION_CACHE = "interview:question:";

    /** 简历文本最大长度（截断后送 AI，避免 prompt 过长拖慢推理） */
    private static final int MAX_RESUME_LEN = 800;

    /** 岗位描述最大长度（v1.34.1 P2-4：与简历同等截断，此前 JD 未截断） */
    private static final int MAX_JD_LEN = 800;

    /**
     * 角色句里引用的岗位名最大长度。
     *
     * <p>此前整段 JD（最多 800 字）被直接塞进首句「你是一位资深的 __ 面试官」，
     * 一句话里夹着岗位职责与任职要求，模型对「面试官身份」的把握被稀释，
     * 首句也失去可读性。角色名只取岗位名级别的短文本，完整 JD 单独成段。
     */
    private static final int MAX_JOB_ROLE_LEN = 40;

    /** 评分入参的业务级上限：面试题 500 / 参考答案 1500 / 用户回答 3000（字符） */
    private static final int MAX_EVAL_QUESTION_LEN = 500;
    private static final int MAX_EVAL_REFERENCE_LEN = 1500;
    private static final int MAX_EVAL_ANSWER_LEN = 3000;

    /** 出题缓存存活时长（毫秒）：与 Redis 侧 1 小时保持一致（v1.34.1 P2-5） */
    private static final long CACHE_TTL_MILLIS = 60 * 60 * 1000L;

    /**
     * Redis 不可用时的进程内兜底缓存（v1.34.1 P2-5）。
     *
     * <p>无 Redis 环境（本地/低配单机）下此前缓存整体旁路，重复出题每次都全额调用 LLM。
     * 实例级而非静态，避免单测之间通过静态状态互相污染。
     */
    private final com.example.interview.util.LocalPromptCache redisFallbackCache =
            new com.example.interview.util.LocalPromptCache(500);

    /**
     * 生成面试题
     * @param userId 用户 ID（用于缓存隔离，防跨用户串扰）
     * @param difficulty 难度偏置：EASY/MEDIUM/HARD/空。为空时按默认 3:5:2 分布；否则向该难度倾斜（跨场自适应）
     * @param focusCategories 需要重点考察的薄弱分类（逗号分隔）。为空时不额外聚焦（跨场自适应）
     */
    public String generateQuestions(String userId, String resumeText, String jobDescription, int count,
                                    String difficulty, String focusCategories) {
        return generateQuestions(userId, resumeText, jobDescription, count, difficulty, focusCategories, false);
    }

    /**
     * 生成面试题（P1-3：支持显式「重新生成」）。
     *
     * @param regenerate 为 true 时跳过缓存读取、强制重新调用 AI。只为幂等键掺随机量还不够：
     *                   缓存 key 只由内容派生，不复用旧缓存用户仍会拿到同一批题。
     *                   新结果照常写回缓存，让后续同内容请求拿到最新一批。
     */
    public String generateQuestions(String userId, String resumeText, String jobDescription, int count,
                                    String difficulty, String focusCategories, boolean regenerate) {
        return generateQuestions(userId, resumeText, jobDescription, count, difficulty, focusCategories, regenerate, "zh-CN");
    }

    /**
     * 生成面试题（v2.2.0 P3-15：支持输出语言参数，默认简体中文，并纳入缓存 key）。
     */
    public String generateQuestions(String userId, String resumeText, String jobDescription, int count,
                                    String difficulty, String focusCategories, boolean regenerate, String language) {
        long start = System.nanoTime();
        boolean cacheHit = false;
        String lang = normalizeQuestionLanguage(language);
        try {
            // 1. 缓存命中（key 包含 userId 防跨用户串扰；难度/聚焦项/语言纳入 key，保证不同参数产出不同题目）
            String cacheKey = QUESTION_CACHE + userId + ":" + HashUtil.sha256Short(
                    resumeText + jobDescription + count + "|d=" + difficulty + "|f=" + focusCategories + "|lang=" + lang);
            if (!regenerate) {
                try {
                    Object cached = redisTemplate.opsForValue().get(cacheKey);
                    if (cached != null) {
                        cacheHit = true;
                        return cached.toString();
                    }
                } catch (Exception e) {
                    log.warn("Redis 缓存读取失败，降级进程内缓存/直连 AI：{}", e.getMessage());
                    // v1.34.1（P2-5）：Redis 不可用时改用进程内兜底缓存。
                    // 仅在「读取抛异常」时启用（而非 Redis 返回 null 的正常未命中），
                    // 确保 Redis 正常时行为与改造前完全一致，不引入双写不一致。
                    String fallback = redisFallbackCache.get(cacheKey);
                    if (fallback != null) {
                        cacheHit = true;
                        return fallback;
                    }
                }
            }

            // 2. RAG 检索（降 topK=2 + 短路：向量库不可用时直接跳过，避免无谓超时）
            //
            // v1.34.1 修复（P2-2）：此前用「实现类名是否含 SimpleVectorStore」判断可用性，
            // 本意是排除「生产 pgvector 被排除」的场景，但 local profile 使用的
            // PersistentSimpleVectorStore **名字里正含该子串**，被误判为不可用 ——
            // 导致本地环境 AI 出题静默跳过 RAG，与 v1.34「让本地 RAG 可用」的目标矛盾；
            // 且 AOP 代理包装或实现类改名都会让该判定失效（脆弱判定）。
            //
            // 改为「非空即可用」：真正不可用时下文的 try/catch 会捕获并跳过，
            // 由具体调用失败决定降级，而不是靠猜测类名。
            String relatedKnowledge = "";
            try {
                if (vectorStore != null) {
                    List<Document> docs = vectorStore.similaritySearch(
                            SearchRequest.builder()
                                    .query(jobDescription)
                                    .topK(2)
                                    // P2-14：限定当前用户文档——此前无过滤条件，一旦切回 pgvector，
                                    // 会把任意用户的简历/知识文档拼入当前用户 prompt 造成跨用户串扰
                                    .filterExpression(new org.springframework.ai.vectorstore.filter.FilterExpressionBuilder()
                                            .eq("userId", userId).build())
                                    .build()
                    );
                    if (docs != null && !docs.isEmpty()) {
                        StringBuilder sb = new StringBuilder();
                        for (Document doc : docs) {
                            String t = doc.getText();
                            if (t != null && !t.isBlank()) {
                                sb.append("- ").append(t.length() > 100 ? t.substring(0, 100) : t).append("\n");
                            }
                        }
                        relatedKnowledge = sb.toString();
                    }
                }
            } catch (Exception e) {
                log.warn("RAG 检索失败，跳过：{}", e.getMessage());
            }

            // 3. 精简 Prompt（用 StringBuilder 替代 String.format，避免 % 注入；用户输入经 PromptSanitizer 消毒）
            String truncatedResume = TextUtil.truncate(resumeText, MAX_RESUME_LEN);
            // v1.34.1 修复（P2-4）：JD 与简历同为用户输入，此前只截简历不截 JD。
            // 岗位描述上传入上限为请求体 1MB，未截断会直灌 prompt，导致 token 成本与延迟不可控。
            String safeJobDesc = PromptSanitizer.sanitize(TextUtil.truncate(jobDescription, MAX_JD_LEN));
            String safeResume = PromptSanitizer.sanitize(truncatedResume);
            String safeFocus = PromptSanitizer.sanitize(focusCategories == null || focusCategories.isBlank() ? "" : focusCategories);
            String safeDiff = PromptSanitizer.sanitize(difficulty == null ? "" : difficulty.trim().toUpperCase());
            // 角色句只放「岗位名」级别的短文本；未指定岗位时退化为不带定语的「资深面试官」
            String jobRole = safeJobDesc.isBlank() ? "" : "的" + TextUtil.truncate(safeJobDesc, MAX_JOB_ROLE_LEN);
            String prompt = new StringBuilder()
                    .append("你是一位资深").append(jobRole)
                    .append("面试官，请为候选人生成 ").append(count).append(" 道面试题。\n\n")
                    .append("【目标岗位】\n").append(safeJobDesc.isBlank() ? "未指定，请根据简历推断岗位方向" : safeJobDesc).append("\n\n")
                    .append("【简历亮点】\n").append(safeResume).append("\n\n")
                    .append("【参考知识点】\n").append(relatedKnowledge.isEmpty() ? "无" : relatedKnowledge).append("\n\n")
                    .append("【出题原则】\n")
                    .append("1. 题目与岗位高度相关，覆盖核心技能、项目经验、行为与场景\n")
                    .append("1.1 题目必须贴合该岗位的真实职能，避免“万金油”通用题；至少 1 道贴近真实工作场景的开放场景题\n")
                    .append("1.2 题目应聚焦考察生成答案的关键能力，不要出与岗位无关、敷衍凑数的题目\n")
                    .append(buildLanguageRule(lang))
                    .append(buildDifficultyRule(safeDiff))
                    .append(buildFocusRule(safeFocus))
                    .append("3. 每道题须标注唯一的 difficulty（EASY/MEDIUM/HARD）与 category，并给出贴合岗位的关键考察点 keyPoints\n\n")
                    .append("【输出要求（务必严格遵守）】\n")
                    .append("1. 直接输出 JSON 数组，不要 Markdown 代码块、不要 ```json 标记\n")
                    .append("2. 字符串值用 ASCII 双引号 \" 包裹，字符串值内部禁止出现英文双引号或单引号\n")
                    .append("3. 字符串值内禁止裸换行符、回车符、制表符\n")
                    .append("3.1 referenceAnswer 与 keyPoints 在前端是按纯文本原样展示的，必须保持纯文本：不要出现任何 Markdown 语法（星号加粗、井号标题、短横线列表、反引号代码、竖线表格等）；需要分点时用分号或「1）2）」这类纯文本写法\n")
                    .append("4. 不要输出注释、解释、前后缀文字\n")
                    .append("4.1 数量硬约束：JSON 数组长度必须严格等于 ").append(count)
                    .append("（必须包含恰好 ").append(count).append(" 个题目对象，一个都不能少）\n")
                    .append("5. 输出格式（仅为单题结构示例，实际数组必须按第 4.1 条放入 ").append(count).append(" 个对象）：\n")
                    .append("[{\"question\":\"请介绍你的项目架构\",\"category\":\"项目深挖\",\"difficulty\":\"MEDIUM\",\"keyPoints\":[\"考察点1\"],\"referenceAnswer\":\"参考答案要点\"}]")
                    .toString();

            // 4. 调用 AI（纳入全局并发闸门，与其它 AI Service 统一共享 5 许可，v1.31.4）
            String response = com.example.interview.ai.AiConcurrencyGuard.call(() ->
                    chatClient.prompt()
                            .user(prompt)
                            .call()
                            .content());

            // 5. AI 响应空值校验
            if (response == null || response.isBlank()) {
                throw new com.example.interview.common.BusinessException("AI 返回内容为空，请稍后重试");
            }

            // 6. 清理 Markdown + 修复非标准 JSON
            String cleaned = JsonRepairUtil.repairAndLog(response, "interview-questions");

            // 7. 写入缓存（1 小时）
            try {
                redisTemplate.opsForValue().set(cacheKey, cleaned, 1, TimeUnit.HOURS);
            } catch (Exception e) {
                // v1.34.1（P2-5）：Redis 写入失败时落进程内兜底缓存，
                // 使无 Redis 环境下的重复出题也能命中缓存（否则每次都全额调用 LLM）
                log.warn("Redis 缓存写入失败，改用进程内缓存：{}", e.getMessage());
                redisFallbackCache.put(cacheKey, cleaned, CACHE_TTL_MILLIS);
            }

            return cleaned;
        } finally {
            questionCounter.increment();
            aiCallTimer.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
            if (cacheHit) {
                log.debug("面试题缓存命中");
            }
        }
    }

    /**
     * 难度自适应规则：给定目标难度，输出对应的难度分布约束行
     */
    private String buildDifficultyRule(String diff) {
        return switch (diff) {
            case "EASY" -> "2. 难度分布：简单 60%、中等 30%、困难 10%（候选基础较薄弱，以打牢基础为主）\n";
            case "HARD" -> "2. 难度分布：简单 10%、中等 30%、困难 60%（候选基础扎实，提高挑战性）\n";
            case "MEDIUM" -> "2. 难度分布：简单 15%、中等 60%、困难 25%（候选中等水平，适度深化）\n";
            default -> "2. 难度分布：简单 30%、中等 50%、困难 20%\n";
        };
    }

    /**
     * 弱项聚焦规则：给定重点考察分类，产出一行约束
     */
    private String buildFocusRule(String focus) {
        if (focus == null || focus.isBlank()) return "";
        // v1.31.4 B-14：改为难度条目"2."的子项"2.1"，与末尾"3."形成 1,1.1,1.2,2,2.1,3 连续编号，消除重复"2."
        return "2.1 在遵循上述难度分布的前提下，优先考察以下薄弱分类（至少覆盖其中 2/3）：" + focus + "\n";
    }

    /**
     * 评估用户回答
     */
    public String evaluateAnswer(String question, String userAnswer, String referenceAnswer) {
        return doEvaluate(question, userAnswer, referenceAnswer, null, null);
    }

    /**
     * 统一的文本评估实现（P2-05）：附图内容已先转成文字描述时拼入 prompt；
     * 若附图解析失败走降级，则通过 imageNote 字段如实告知用户「本次按文字作答评估」。
     */
    private String doEvaluate(String question, String userAnswer, String referenceAnswer,
                              String imageDescription, String imageNote) {
        long start = System.nanoTime();
        try {
            StringBuilder sb = new StringBuilder()
                    .append("你是一位面试官，请评估以下回答。\n\n")
                    .append("【面试题】\n").append(PromptSanitizer.sanitize(TextUtil.truncate(question, MAX_EVAL_QUESTION_LEN))).append("\n\n")
                    .append("【参考答案】\n").append(PromptSanitizer.sanitize(TextUtil.truncate(referenceAnswer == null ? "" : referenceAnswer, MAX_EVAL_REFERENCE_LEN))).append("\n\n")
                    .append("【用户回答】\n").append(PromptSanitizer.sanitize(TextUtil.truncate(userAnswer, MAX_EVAL_ANSWER_LEN))).append("\n\n");
            if (imageDescription != null && !imageDescription.isBlank()) {
                sb.append("【作答附图识别内容】\n").append(PromptSanitizer.sanitize(imageDescription)).append("\n\n")
                        .append("【附图评估要求】上方「作答附图识别内容」由视觉模型从候选人附图（代码截图/草图/证书）中提取，请把它视为候选人回答的一部分一并核对评估；若与题目无关请在 improvements 中指出。\n\n");
            }
            String prompt = sb
                    .append("请从完整性（30%）、准确性（40%）、表达能力（30%）三个维度评分，并给出改进建议。\n\n")
                    .append("【语言要求】strengths、weaknesses、improvements 等全部评语必须使用简体中文书写（技术专有名词可保留英文原名）。\n\n")
                    .append("【评分注意事项】\n")
                    .append("1. 先判断回答是否贴合问题：若答非所问或与题目无关，准确性应显著低分并如实说明\n")
                    .append("2. 评分须结合【参考答案】要点逐项核对，杜绝凭印象给分；分数与评语必须一致\n")
                    .append("3. strengths/weaknesses/improvements 必须对应具体内容，避免空泛套话；improvements 给出可落地的改进动作\n")
                    .append("4. 表达能力维度重点考察「经得起追问」：回答里有没有空话废话（如堆砌「负责/参与」类空动词、\n")
                    .append("   与结论无关的铺垫）、有没有贬低他人/夸大编造等风险表达，有则如实扣分。\n")
                    .append("   需要引用用户原话时，一律用书名号《》包裹（例如：回答中的《我们负责了相关模块》属于空泛表述），\n")
                    .append("   严禁使用英文双引号 —— 它会破坏 JSON 结构，导致整段评分无法解析\n\n")
                    .append("【输出要求（务必严格遵守）】\n")
                    .append("1. 直接输出 JSON，不要任何 Markdown 代码块、不要 ```json 标记\n")
                    .append("2. JSON 结构只用最外层 ASCII 双引号包裹字段名与字符串值；字符串值内容内部严禁出现任何英文双引号或单引号\n")
                    .append("3. 引用用户原话或代码标识符（如 Integer.MAX_VALUE、volatile）请直接写出或用书名号《》包裹（例如：《Integer.MAX_VALUE》），\n")
                    .append("   绝对不要给标识符再加英文双引号——这是最常见的 JSON 破坏原因\n")
                    .append("4. 不要输出任何注释、解释、前后缀文字\n")
                    .append("5. 输出格式：\n")
                    .append("{\"overallScore\":75,\"completeness\":70,\"accuracy\":80,\"expression\":75,\"strengths\":[\"优点1\"],\"weaknesses\":[\"不足1\"],\"improvements\":[\"建议1\"]}")
                    .toString();

            // v1.23.1：纳入全局 AI 并发闸门（此前 evaluateAnswer 未受保护）
            String response = com.example.interview.ai.AiConcurrencyGuard.call(() ->
                    chatClient.prompt()
                            .user(prompt)
                            .call()
                            .content());

            if (response == null || response.isBlank()) {
                throw new com.example.interview.common.BusinessException("AI 返回内容为空，请稍后重试");
            }

            String validated = validateOrRetry(response, "interview-evaluate", () ->
                    com.example.interview.ai.AiConcurrencyGuard.call(() ->
                            chatClient.prompt()
                                    .user(prompt)
                                    .call()
                                    .content()));
            return attachImageNote(validated, imageNote);
        } finally {
            evaluateCounter.increment();
            aiCallTimer.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
        }
    }

    /** 题库/参考答案语言归一化：仅支持 zh-CN 与 en，默认简体中文 */
    public static String normalizeQuestionLanguage(String language) {
        if (language == null) return "zh-CN";
        String s = language.trim().toLowerCase();
        if (s.startsWith("en")) return "en";
        return "zh-CN";
    }

    private static String attachImageNote(String json, String imageNote) {
        if (imageNote == null || imageNote.isBlank()) return json;
        try {
            com.fasterxml.jackson.databind.node.ObjectNode node =
                    (com.fasterxml.jackson.databind.node.ObjectNode) EVAL_MAPPER.readTree(json);
            node.put("imageNote", imageNote);
            return EVAL_MAPPER.writeValueAsString(node);
        } catch (Exception e) {
            return json;
        }
    }

    /**
     * 考虑图片输入的回答评估（v1.30.0：多模态）：
     * 用户附带一张图片（如代码截图/白板草图/证书），AI 结合图片评估回答。
     * imageUrl 为空时退化为纯文本评估（等价 evaluateAnswer）。
     */
    public String evaluateAnswerWithImage(String question, String userAnswer, String referenceAnswer, String imageUrl) {
        if (imageUrl == null || imageUrl.isBlank()) {
            return evaluateAnswer(question, userAnswer, referenceAnswer);
        }
        if (imageVisionService == null || !imageVisionService.isEnabled()) {
            log.warn("附图视觉服务未启用，降级为纯文字评估");
            return doEvaluate(question, userAnswer, referenceAnswer, null,
                    "当前附图识别服务暂不可用，本次已按你的文字作答完成评估（未计入图片内容）");
        }
        String imageDescription;
        try {
            imageDescription = imageVisionService.describeImage(imageUrl);
        } catch (Exception e) {
            // 只对「视觉识别本身失败」降级纯文字评估；后续文本评分若失败须如实暴露或走评分自身修复，
            // 不得把评分异常误标成「附图解析失败」。
            log.warn("附图视觉识别失败，自动降级为纯文字评估：{}", e.getMessage());
            return doEvaluate(question, userAnswer, referenceAnswer, null,
                    "附图解析失败，本次已自动降级为仅按文字作答评估（可移除图片直接练习，或稍后重试图文评估）");
        }
        return doEvaluate(question, userAnswer, referenceAnswer, imageDescription, null);
    }

    /** 评分 JSON 校验用（字段少、结构固定，独立实例足够，避免与全局 ObjectMapper 配置耦合） */
    private static final com.fasterxml.jackson.databind.ObjectMapper EVAL_MAPPER =
            new com.fasterxml.jackson.databind.ObjectMapper();

    /** 评分结果必须具备的数值字段 */
    private static final String[] EVAL_NUMERIC_FIELDS =
            {"overallScore", "completeness", "accuracy", "expression"};

    /**
     * 校验 AI 评分结果是否为「可用的」JSON —— 既要能解析，也要四个分数字段齐全且为数值。
     *
     * <p>P1-17：评分提示词里「指出原句」（诱导引用）与「禁止在字符串值内使用引号」自相矛盾，
     * 模型为引用原话加 ASCII 双引号，直接击穿 JSON，实测复现率约 1/3。
     * 而接口此前无论解析成功与否都以 {@code 200 + code=200} 下发，
     * 前端 {@code safeParse(data, {})} 拿到 {@code {}} 后照常渲染评分面板，
     * 四个维度全显示「-」、无改进建议、也没有任何错误提示 —— 用户完全不知道自己被评了 0 分还是没评。
     */
    private boolean isValidEvaluation(String json) {
        if (!JsonRepairUtil.isValid(json)) {
            return false;
        }
        try {
            com.fasterxml.jackson.databind.JsonNode node = EVAL_MAPPER.readTree(json);
            for (String field : EVAL_NUMERIC_FIELDS) {
                com.fasterxml.jackson.databind.JsonNode v = node.get(field);
                if (v == null || !v.isNumber()) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 输出前校验：破损 JSON 先重试一次，仍不合格则抛出明确错误。
     *
     * <p>取舍说明：重试会多消耗一次 AI 调用（免费档 10 RPM），但只在解析失败时发生；
     * 提示词矛盾修好后失败率应大幅下降，重试仅作兜底。
     * 相比「把脏数据当成功下发、前端静默渲染出空面板」，多一次调用的代价是值得的。
     *
     * @param retryCall 重试时重新发起 AI 调用的动作（需自行包裹并发闸门）
     */
    private String validateOrRetry(String raw, String context, java.util.function.Supplier<String> retryCall) {
        String repaired = JsonRepairUtil.repairAndLog(raw, context);
        if (isValidEvaluation(repaired)) {
            return normalizeOverallScore(repaired);
        }
        // v2.2.1：代码标识符带内层英文引号（如 "...\"Integer.MAX_VALUE\"..."）打断数组字符串时，
        // 四个数值分数通常完好——先做字段级宽容恢复，避免白烧一次重试或误判 503。
        String recoveredFirst = tryRecoverEvaluationFields(repaired);
        if (recoveredFirst != null) {
            log.warn("{} 标准 JSON 修复未通过，已从字段级恢复四个分数与评语（免重试）", context);
            return normalizeOverallScore(recoveredFirst);
        }
        log.warn("{} 输出非法 JSON（已尝试修复），重试一次。原文前 200 字：{}",
                context, TextUtil.truncate(raw, 200));

        String retryRaw;
        try {
            retryRaw = retryCall.get();
        } catch (Exception e) {
            log.warn("{} 重试调用失败：{}", context, e.getMessage());
            throw new com.example.interview.common.BusinessException("AI 评分结果格式异常，请重试");
        }
        String retryRepaired = JsonRepairUtil.repairAndLog(retryRaw, context + "-retry");
        if (isValidEvaluation(retryRepaired)) {
            return normalizeOverallScore(retryRepaired);
        }
        String recoveredRetry = tryRecoverEvaluationFields(retryRepaired);
        if (recoveredRetry != null) {
            log.warn("{} 重试后 JSON 仍破损，已从字段级恢复四个分数与评语", context);
            return normalizeOverallScore(recoveredRetry);
        }
        log.error("{} 重试后仍非法，放弃本次评分。原文前 200 字：{}",
                context, TextUtil.truncate(retryRaw, 200));
        throw new com.example.interview.common.BusinessException("AI 评分结果格式异常，请稍后重试");
    }

    private static final java.util.regex.Pattern NUM_SCORE_CACHE = java.util.regex.Pattern.compile(
            "\"(overallScore|completeness|accuracy|expression)\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)");

    /**
     * 字段级宽容恢复（仅限评分结构）：四个分数字段都能提取到数值时重建标准 JSON；
     * 评语数组按引号片段提取可读文本段，无法提取时给空数组（不伪造评语）。失败返回 null。
     */
    static String tryRecoverEvaluationFields(String raw) {
        if (raw == null || raw.isBlank()) return null;
        java.util.Map<String, Integer> scores = new java.util.HashMap<>();
        java.util.regex.Matcher m = NUM_SCORE_CACHE.matcher(raw);
        while (m.find()) {
            double v = Double.parseDouble(m.group(2));
            if (v < 0 || v > 100) return null;
            scores.put(m.group(1), (int) Math.round(v));
        }
        for (String f : EVAL_NUMERIC_FIELDS) {
            if (!scores.containsKey(f)) return null;
        }
        try {
            com.fasterxml.jackson.databind.node.ObjectNode node = EVAL_MAPPER.createObjectNode();
            node.put("overallScore", scores.get("overallScore"));
            node.put("completeness", scores.get("completeness"));
            node.put("accuracy", scores.get("accuracy"));
            node.put("expression", scores.get("expression"));
            for (String arrField : new String[]{"strengths", "weaknesses", "improvements"}) {
                com.fasterxml.jackson.databind.node.ArrayNode arr = node.putArray(arrField);
                int idx = raw.indexOf("\"" + arrField + "\"");
                if (idx < 0) continue;
                int lb = raw.indexOf('[', idx);
                int rb = lb >= 0 ? raw.indexOf(']', lb) : -1;
                if (lb < 0 || rb < 0 || rb <= lb) continue;
                String seg = raw.substring(lb + 1, rb);
                java.util.regex.Matcher sm = java.util.regex.Pattern.compile("\"([^\"]{4,})\"?").matcher(seg);
                int added = 0;
                while (sm.find() && added < 5) {
                    String item = sm.group(1).replaceAll("^[\\s,，;；]+|[\\s,，;；]+$", "").trim();
                    if (item.length() >= 4) {
                        arr.add(item);
                        added++;
                    }
                }
            }
            return EVAL_MAPPER.writeValueAsString(node);
        } catch (Exception e) {
            return null;
        }
    }

    /** 提示词声明的三维权重：完整性 30% / 准确性 40% / 表达能力 30% */
    private static final double W_COMPLETENESS = 0.3;
    private static final double W_ACCURACY = 0.4;
    private static final double W_EXPRESSION = 0.3;

    /**
     * 用三维加权结果覆盖模型自由生成的 overallScore，保证四维自洽（P2-19）。
     *
     * <p><b>为什么必须由服务端算</b>：评分提示词声明了「完整性 30% / 准确性 40% / 表达能力 30%」，
     * 但 overallScore 一直由模型独立生成、与三维无关。实测偏差方向与幅度都不可预测：
     * 正常作答时仅差 -0.5（四舍五入），低分场景偏高 3~4 分，
     * 最极端一次返回「综合 70 / 完整性 15 / 准确性 8 / 表达力 95」——
     * 加权应为 36.2，综合分却高 33.8 分，等级判定从「待加强」跳到「良好」。
     * 更糟的是该矛盾会被印进<b>对外分享的成绩海报</b>（头条「70 良好」与两根红条并排），
     * 属于用户可自行复算、一眼看穿的不一致。
     *
     * <p>归一化失败（结构异常）时返回原值，不让本项优化影响主流程。
     */
    private String normalizeOverallScore(String json) {
        try {
            com.fasterxml.jackson.databind.node.ObjectNode node =
                    (com.fasterxml.jackson.databind.node.ObjectNode) EVAL_MAPPER.readTree(json);
            double weighted = node.get("completeness").asDouble() * W_COMPLETENESS
                    + node.get("accuracy").asDouble() * W_ACCURACY
                    + node.get("expression").asDouble() * W_EXPRESSION;
            int normalized = (int) Math.round(weighted);
            int original = node.get("overallScore").asInt();
            if (original != normalized) {
                log.debug("评分综合分归一化：模型给出 {} → 按 30/40/30 加权得 {}（完整性 {} 准确性 {} 表达力 {}）",
                        original, normalized, node.get("completeness").asInt(),
                        node.get("accuracy").asInt(), node.get("expression").asInt());
            }
            node.put("overallScore", normalized);
            return EVAL_MAPPER.writeValueAsString(node);
        } catch (Exception e) {
            log.warn("评分综合分归一化失败，保留模型原值：{}", e.getMessage());
            return json;
        }
    }

    /** P3-15：显式语言约束，防止中文岗位下模型惯性输出英文题干 */
    private String buildLanguageRule(String lang) {
        if ("en".equals(lang)) {
            return "1.3 输出语言（最高优先级）：question、category、keyPoints、referenceAnswer 必须使用英文书写；仅 difficulty 字段保持 EASY/MEDIUM/HARD 枚举值。\n";
        }
        return "1.3 输出语言（最高优先级，必须严格遵守）：question（题干）、category、keyPoints、referenceAnswer 必须全部使用简体中文书写！"
                + "技术专有名词（如 Java、Redis、ThreadPool、HashMap）可保留英文原名，但题干句子和解释说明必须是中文，严禁出现整句英文题干或英文段落；"
                + "仅 difficulty 字段保持 EASY/MEDIUM/HARD 枚举值不变。\n";
    }

    /**
     * 针对性追问（v1.28.0：追问链加深）：基于候选人对原题的回答 + 简历要点，
     * 生成一道下钻细节/定位盲区的追问。返回纯文本问题（非 JSON）。
     */
    public String generateFollowUp(String question, String userAnswer, String resumeText) {
        long start = System.nanoTime();
        try {
            String prompt = new StringBuilder()
                    .append("你是一位专业面试官，正在深挖一位候选人的技术积累。请根据其简历与刚才的回答，追问一道能深挖细节的问题。\n\n")
                    .append("【原题】\n").append(PromptSanitizer.sanitize(question)).append("\n\n")
                    .append("【候选人的回答】\n").append(PromptSanitizer.sanitize(userAnswer == null ? "" : userAnswer)).append("\n\n")
                    .append("【候选人的简历要点】\n").append(PromptSanitizer.sanitize(resumeText == null ? "" : resumeText)).append("\n\n")
                    .append("【追问原则】\n")
                    .append("1. 针对回答中最薄弱、最含糊或最有价值的一点下钻，绝不重复原题\n")
                    .append("2. 若回答较空泛，优先围绕简历中的具体项目/技术栈/量化结果展开\n")
                    .append("3. 只输出一道追问的一句话本身：不加编号、不加解释、不加引号")
                    .toString();

            // 纳入全局 AI 并发闸门，与 evaluateAnswer 一致
            String response = com.example.interview.ai.AiConcurrencyGuard.call(() ->
                    chatClient.prompt()
                            .user(prompt)
                            .call()
                            .content());

            if (response == null || response.isBlank()) {
                throw new com.example.interview.common.BusinessException("AI 返回内容为空，请稍后重试");
            }
            return response.trim();
        } finally {
            aiCallTimer.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
        }
    }
}

