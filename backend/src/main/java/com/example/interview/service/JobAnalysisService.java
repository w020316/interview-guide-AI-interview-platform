package com.example.interview.service;

import com.example.interview.util.JsonRepairUtil;
import com.example.interview.util.PromptSanitizer;
import com.example.interview.util.TextUtil;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Timer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

/**
 * 岗位分析服务（参考 Easy-Job-Tutor 项目设计）
 * - JD 岗位分析：拆解职责、硬技能、软技能、隐性条件、关键词
 * - 差距诊断：简历 vs JD 逐条对比（强证据 / 弱证据 / 缺口）
 * - 求职信生成：Cover Letter / 申请邮件 / 内推私信
 */
@Service
public class JobAnalysisService {

    private static final Logger log = LoggerFactory.getLogger(JobAnalysisService.class);

    @Autowired
    private ChatClient chatClient;

    /** v1.14：AI 调用计数器（type=jobAnalysis），埋点在 callAiRaw 统一覆盖三个公开方法 */
    @Autowired
    @Qualifier("aiCallJobAnalysisCounter")
    private Counter jobAnalysisCounter;

    /** v1.14：AI 响应耗时分布 */
    @Autowired
    private Timer aiCallTimer;

    /**
     * 简历/JD 文本最大长度（截断后送 AI，避免 prompt 过长拖慢推理）。
     *
     * <p><b>v1.64.0 由 1200 提到 4000</b>：JD 的真实长度常见 2000~5000 字，而
     * 「任职要求」通常写在「岗位职责」之后 —— 1200 字的上限会把**后半段整段丢掉**，
     * 于是「JD 拆解」拆不到要求、「差距诊断」拿不到要比对的东西。
     * 这不是显示问题，是**核心功能在丢输入**：用户粘贴一份完整 JD，
     * 真正进模型的只有开头一小段，而界面不会提示他。
     *
     * <p>为什么定 4000 而不是无限：prompt 长度直接影响免费模型的延迟与失败率，
     * 4000 字（中文约 2500~3000 token）在现有链路上是安全的，且已覆盖绝大多数 JD。
     * 简历侧用同一常量，理由相同（项目经历常被写在简历后半段）。
     */
    public static final int MAX_TEXT_LEN = 4000;

    /**
     * JD 岗位分析：拆解岗位要求
     *
     * @param jobDescription 岗位描述（JD）全文
     * @return 分析结果 JSON 字符串
     */
    public String analyzeJobDescription(String jobDescription) {
        String truncatedJd = TextUtil.truncate(jobDescription, MAX_TEXT_LEN);
        String safeJd = PromptSanitizer.sanitize(truncatedJd);
        String prompt = new StringBuilder()
                .append("你是一位资深 HR 和招聘专家，请深度分析以下岗位描述（JD）。\n\n")
                .append("【岗位描述】\n").append(safeJd).append("\n\n")
                .append("请从以下维度拆解这个岗位：\n\n")
                .append("【输出要求（务必严格遵守）】\n")
                .append("1. 直接输出 JSON，不要任何 Markdown 代码块、不要 ```json 标记\n")
                .append("2. 所有字符串必须使用 ASCII 双引号 \"，禁止使用单引号或中文引号\n")
                .append("3. 字符串值内禁止裸换行符、回车符、制表符；如需换行请用分号分隔\n")
                .append("4. 不要输出任何注释、解释、前后缀文字\n")
                .append("5. 全部字段值必须使用简体中文（岗位名称、ATS 关键词等技术专有名词可保留英文原文）；即使 JD 本身是英文，分析结论也必须用中文输出\n")
                .append("6. 输出格式：\n")
                .append("{\n")
                .append("  \"jobTitle\": \"岗位名称\",\n")
                .append("  \"summary\": \"一句话概括这个岗位做什么\",\n")
                .append("  \"responsibilities\": [\"职责1\", \"职责2\"],\n")
                .append("  \"hardSkills\": [\"硬技能1\", \"硬技能2\"],\n")
                .append("  \"softSkills\": [\"软技能1\", \"软技能2\"],\n")
                .append("  \"hiddenRequirements\": [\"JD没明说但HR会看重的隐性条件1\"],\n")
                .append("  \"keywords\": [\"ATS关键词1\", \"关键词2\"],\n")
                .append("  \"seniorityLevel\": \"初级/中级/高级\",\n")
                .append("  \"salaryRange\": \"薪资范围预估（如无法判断写未知）\",\n")
                .append("  \"matchTips\": [\"求职者应在简历中突出什么1\", \"建议2\"]\n")
                .append("}")
                .toString();

        return callAi(prompt, "jd-analyze");
    }

    /**
     * 差距诊断：简历 vs JD 逐条对比
     */
    public String diagnoseGap(String resumeText, String jobDescription) {
        String truncatedResume = TextUtil.truncate(resumeText, MAX_TEXT_LEN);
        String truncatedJd = TextUtil.truncate(jobDescription, MAX_TEXT_LEN);
        String safeJd = PromptSanitizer.sanitize(truncatedJd);
        String safeResume = PromptSanitizer.sanitize(truncatedResume);
        String prompt = new StringBuilder()
                .append("你是一位资深招聘面试官，请逐条对比以下简历和岗位要求，进行差距诊断。\n\n")
                .append("【目标岗位描述】\n").append(safeJd).append("\n\n")
                .append("【候选人简历】\n").append(safeResume).append("\n\n")
                .append("请从岗位的每个核心要求出发，逐条判断候选人的匹配情况：\n")
                .append("- ✅ 强证据（strong）：简历中有明确的经历/技能直接对应此要求\n")
                .append("- ⚠️ 弱证据（weak）：沾边但写得不够出彩或不够直接\n")
                .append("- ❌ 缺口（gap）：这个要求简历中完全没有素材，需要补充\n\n")
                .append("【输出要求（务必严格遵守）】\n")
                .append("1. 直接输出 JSON，不要任何 Markdown 代码块、不要 ```json 标记\n")
                .append("2. 所有字符串必须使用 ASCII 双引号 \"，禁止使用单引号或中文引号\n")
                .append("3. 字符串值内禁止裸换行符、回车符、制表符\n")
                .append("4. 不要输出任何注释、解释、前后缀文字\n")
                .append("5. 全部字段值必须使用简体中文（技术专有名词可保留英文原文）；即使 JD 或简历是英文，诊断结论也必须用中文输出\n")
                .append("6. 输出格式：\n")
                .append("{\n")
                .append("  \"overallMatchScore\": 75,\n")
                .append("  \"summary\": \"一句话总结匹配情况\",\n")
                .append("  \"items\": [\n")
                .append("    {\n")
                .append("      \"requirement\": \"岗位要求1\",\n")
                .append("      \"status\": \"strong\",\n")
                .append("      \"evidence\": \"简历中的对应证据\",\n")
                .append("      \"suggestion\": \"如何更好地展示或补充\"\n")
                .append("    }\n")
                .append("  ],\n")
                .append("  \"strengths\": [\"候选人的核心优势1\"],\n")
                .append("  \"gaps\": [\"需要补充的缺口1\"],\n")
                .append("  \"actionItems\": [\"下一步行动建议1\"]\n")
                .append("}")
                .toString();

        return callAi(prompt, "gap-diagnosis");
    }

    /**
     * 从**抓取到的网页正文**里提炼岗位信息（v1.58.0，竞品 #14「粘贴岗位链接自动提取」）。
     *
     * <p>定位是<b>纯抽取，不是理解</b>：网页正文里混着导航、推荐位、公司介绍、页脚等噪声，
     * AI 在这里只做一件事——把「岗位名称 / 公司名 / JD 正文」这三块捞出来。
     * 因此 prompt 里**明确禁止编造**：页面上没有的字段一律留空字符串，
     * 而不是「根据上下文合理推测」（那会直接踩到项目的「不编造」红线）。
     *
     * @param pageText 抓取并提纯后的网页正文
     * @return JSON 字符串：{@code {jobTitle, company, jobDescription}}
     */
    public String extractJobFromPage(String pageText) {
        // 正文可能长达数千字；这里给 3000 字预算——足够覆盖一个完整 JD，
        // 又不会让 prompt 过长（真正的字数控制在于 JobPageFetcher 的抓取上限）。
        String truncated = TextUtil.truncate(pageText, 3000);
        String safe = PromptSanitizer.sanitize(truncated);
        String prompt = new StringBuilder()
                .append("下面是从一个招聘网页上抓取下来的纯文本，其中混杂着导航栏、页脚、推荐岗位等无关内容。\n")
                .append("请从中**提取**（不是概括、不是推测）这个页面的招聘岗位信息。\n\n")
                .append("【网页正文】\n").append(safe).append("\n\n")
                .append("【输出要求（务必严格遵守）】\n")
                .append("1. 直接输出 JSON，不要任何 Markdown 代码块、不要 ```json 标记\n")
                .append("2. 所有字符串必须使用 ASCII 双引号 \"，禁止使用单引号或中文引号\n")
                .append("3. 字符串值内禁止裸换行符；如需换行请用分号分隔\n")
                .append("4. **绝不编造**：网页里没有明确写的字段，一律填空字符串 \"\"，不要猜测、不要补全\n")
                .append("5. jobDescription 只保留与岗位职责/任职要求相关的正文，剔除导航与广告；若原文较长请如实保留\n")
                .append("6. 输出格式：\n")
                .append("{\n")
                .append("  \"jobTitle\": \"岗位名称（网页上写的原文；没有则空字符串）\",\n")
                .append("  \"company\": \"公司名称（网页上写的原文；没有则空字符串）\",\n")
                .append("  \"jobDescription\": \"岗位职责与任职要求的正文\"\n")
                .append("}")
                .toString();

        return callAi(prompt, "job-from-url");
    }

    /**
     * 求职信/申请邮件/内推私信生成
     */
    public String generateLetter(String resumeText, String jobDescription, String type) {
        String truncatedResume = TextUtil.truncate(resumeText, MAX_TEXT_LEN);
        // P2-06（2026-10-30）：此前这里单独把 JD 截到 600 字，而控制器不做任何长度校验 ——
        // 用户粘贴 2000 字 JD 时后 1400 字被静默丢弃，生成的求职信基于残缺岗位信息。
        // 统一到 MAX_TEXT_LEN（与 analyze/gap 一致），控制器超限时直接 400 并提示。
        String truncatedJd = TextUtil.truncate(jobDescription, MAX_TEXT_LEN);

        String typeDesc = switch (type) {
            case "email" -> "一封专业的申请邮件（投递简历时发送给 HR），邮件需包含：邮件主题、简短问候、正文（说明应聘岗位、核心优势、求职意向）、结尾礼仪语。语气专业但不生硬。";
            case "referral" -> "一段内推私信（发给你认识的人请求内推），语气真诚自然，像朋友间的对话。包含：简短问候、说明想应聘的岗位、为什么觉得自己合适、请求帮忙内推、感谢语。控制在 200 字以内。";
            default -> "一封正式的求职信（Cover Letter），结构包含：开场（说明应聘岗位和渠道）、核心匹配（2-3 段，每段对应一个岗位要求与简历证据的匹配）、结尾（表达热情和面试期望）。语气专业自信。";
        };

        String safeJd = PromptSanitizer.sanitize(truncatedJd);
        String safeResume = PromptSanitizer.sanitize(truncatedResume);
        String prompt = new StringBuilder()
                .append("你是一位求职辅导专家，请基于以下简历和岗位信息，生成").append(typeDesc).append("\n\n")
                .append("【目标岗位】\n").append(safeJd).append("\n\n")
                .append("【候选人简历】\n").append(safeResume).append("\n\n")
                .append("【输出要求】\n")
                .append("1. 直接输出正文内容，不要任何前后缀解释\n")
                .append("2. 严格基于【候选人简历】中的真实经历与技能，严禁编造简历中未出现的技术栈、项目或数据（如简历未提及某框架则不得声称熟练掌握）\n")
                .append("3. 突出与岗位的匹配度，用简历中已有的量化数据说话\n")
                .append("4. 严禁输出任何占位符（如 [填写具体院校]、[公司名] 等），缺失信息直接略过\n")
                .append("5. 全文必须使用简体中文（技术专有名词、公司名可保留英文原文）；即使 JD 或简历是英文，生成结果也必须用中文输出\n")
                .append("6. 语气自然得体，避免模板化套话")
                .toString();

        String response = callAiRaw(prompt, "letter-" + type);
        // 剥离可能的 Markdown 代码块包裹（复用 JsonRepairUtil 的健壮实现）
        return JsonRepairUtil.stripMarkdownFence(response).trim();
    }

    // ─────────────────────────── 内部工具方法 ───────────────────────────

    /** 调用 AI 并返回修复后的 JSON 字符串 */
    private String callAi(String prompt, String logTag) {
        String response = callAiRaw(prompt, logTag);
        String cleaned = JsonRepairUtil.repairAndLog(response, logTag);
        if (!JsonRepairUtil.isValid(cleaned)) {
            log.warn("[{}] AI 返回修复后仍非法，原始返回前 200 字符：{}", logTag,
                    response.length() > 200 ? response.substring(0, 200) + "..." : response);
            cleaned = "{\"error\":\"AI 返回内容无法解析，请稍后重试\"}";
        }
        return cleaned;
    }

    /** 调用 AI 返回原始文本（v1.31.3：纳入全局 AI 并发闸门 + v1.14 埋点） */
    private String callAiRaw(String prompt, String logTag) {
        long start = System.nanoTime();
        try {
            // v1.31.3：由独立 AI_SEMAPHORE 改为全局 AiConcurrencyGuard，
            // 与 InterviewService/RagSearchService/ResumeAnalysisService 等统一共享 5 许可，
            // 避免多套信号量拆分并发预算、免费模型限流下并发被放大。
            String response = com.example.interview.ai.AiConcurrencyGuard.call(() ->
                    chatClient.prompt()
                            .user(prompt)
                            .call()
                            .content());
            if (response == null || response.isBlank()) {
                throw new com.example.interview.common.BusinessException("AI 返回内容为空，请稍后重试");
            }
            return response;
        } finally {
            // v1.14：统一埋点，覆盖 analyze/gap/letter 三个公开方法
            jobAnalysisCounter.increment();
            aiCallTimer.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
        }
    }
}
