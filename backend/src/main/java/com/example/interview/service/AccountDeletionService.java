package com.example.interview.service;

import com.example.interview.repository.AgentConversationRepository;
import com.example.interview.repository.AgentMessageRepository;
import com.example.interview.repository.AiTaskRepository;
import com.example.interview.repository.DataImportLogRepository;
import com.example.interview.repository.FavoriteQuestionRepository;
import com.example.interview.repository.InterviewEventRepository;
import com.example.interview.repository.InterviewQuestionRepository;
import com.example.interview.repository.InterviewSessionRepository;
import com.example.interview.repository.JobApplicationRepository;
import com.example.interview.repository.JobFavoriteRepository;
import com.example.interview.repository.ResumeDocumentRepository;
import com.example.interview.repository.ResumeRepository;
import com.example.interview.repository.StoryBankRepository;
import com.example.interview.repository.UserAiSettingRepository;
import com.example.interview.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 自助注销账号服务（v1.100.0，合规缺口：隐私政策「数据保留与删除」的可执行入口）。
 *
 * <h2>删除范围</h2>
 * 该用户在系统内的<b>全部</b>业务数据，一次事务内完成，任一步失败整体回滚：
 * <ol>
 *   <li>向量库中该用户导入的知识文档（pgvector 按 {@code metadata->>'userId'} 清理；失败不阻断）</li>
 *   <li>面试题目（按会话级联）→ 面试会话</li>
 *   <li>简历、简历文档、投递台账、面试日程、错题收藏、故事库、岗位收藏</li>
 *   <li>智能体会话 + 消息、AI 任务、导入幂等日志、自持 AI Key 设置</li>
 *   <li>users 行本身 —— 删除后 {@code TokenVersionCache} 判定 USER_ABSENT，
 *       该用户此前签发的所有 token 立即失效（fail-closed），无需黑名单</li>
 * </ol>
 *
 * <h2>调用前提（在 {@code MeController} 校验，本服务不做重复校验）</h2>
 * JWT 有效 + 密码核验通过 + 确认用户名一致 + 非管理员名单账号。
 */
@Service
public class AccountDeletionService {

    private static final Logger log = LoggerFactory.getLogger(AccountDeletionService.class);

    @Autowired private InterviewSessionRepository sessionRepository;
    @Autowired private InterviewQuestionRepository questionRepository;
    @Autowired private ResumeRepository resumeRepository;
    @Autowired private ResumeDocumentRepository resumeDocumentRepository;
    @Autowired private JobApplicationRepository applicationRepository;
    @Autowired private InterviewEventRepository eventRepository;
    @Autowired private FavoriteQuestionRepository favoriteQuestionRepository;
    @Autowired private StoryBankRepository storyBankRepository;
    @Autowired private JobFavoriteRepository jobFavoriteRepository;
    @Autowired private AgentConversationRepository agentConversationRepository;
    @Autowired private AgentMessageRepository agentMessageRepository;
    @Autowired private AiTaskRepository aiTaskRepository;
    @Autowired private DataImportLogRepository importLogRepository;
    @Autowired private UserAiSettingRepository userAiSettingRepository;
    @Autowired private UserRepository userRepository;

    /** 向量库清理（pgvector）。延迟注入：本地文件型库 / 切片测试可为空。 */
    @Autowired(required = false)
    private RagSearchService ragSearchService;

    /**
     * 删除用户全部数据并删除账号行。
     *
     * @param userId 用户 ID（JWT subject）
     * @return 各集合删除条数（供响应体展示 / 日志排查）
     */
    @Transactional
    public Map<String, Object> deleteAccount(String userId) {
        Map<String, Object> counts = new LinkedHashMap<>();

        // ① 向量库文档（best-effort：pgvector 存在才删；失败不阻断账号删除主流程）
        counts.put("knowledgeDocuments", purgeVectors(userId));

        // ② 面试题目（按会话级联）→ 会话（先删题目，顺序与 BackupService.replace 模式一致，满足外键）
        List<com.example.interview.entity.InterviewSessionEntity> sessions =
                sessionRepository.findByUserIdOrderByCreatedAtDesc(userId);
        long questionCount = questionRepository.countByUserId(userId);
        if (!sessions.isEmpty()) {
            questionRepository.deleteBySessionIdIn(
                    sessions.stream().map(s -> s.getSessionId()).toList());
        }
        sessionRepository.deleteAll(sessions);
        counts.put("interviewSessions", sessions.size());
        counts.put("interviewQuestions", questionCount);

        // ③ 简历 / 简历文档 / 投递 / 日程 / 错题 / 故事 / 岗位收藏
        var resumes = resumeRepository.findByUserIdOrderByCreatedAtDesc(userId);
        resumeRepository.deleteAll(resumes);
        counts.put("resumes", resumes.size());

        var documents = resumeDocumentRepository.findByUserIdOrderByUpdatedAtDesc(userId);
        resumeDocumentRepository.deleteAll(documents);
        counts.put("resumeDocuments", documents.size());

        var applications = applicationRepository.findByUserIdOrderByUpdatedAtDesc(userId);
        applicationRepository.deleteAll(applications);
        counts.put("applications", applications.size());

        var events = eventRepository.findByUserIdOrderByInterviewAtAsc(userId);
        eventRepository.deleteAll(events);
        counts.put("interviewEvents", events.size());

        var favorites = favoriteQuestionRepository.findByUserIdOrderByCreatedAtDesc(userId);
        favoriteQuestionRepository.deleteAll(favorites);
        counts.put("favoriteQuestions", favorites.size());

        var stories = storyBankRepository.findByUserIdOrderByUpdatedAtDesc(userId);
        storyBankRepository.deleteAll(stories);
        counts.put("storyBank", stories.size());

        var jobFavorites = jobFavoriteRepository.findByUserIdOrderByCreatedAtDesc(userId);
        jobFavoriteRepository.deleteAll(jobFavorites);
        counts.put("jobFavorites", jobFavorites.size());

        // ④ 智能体会话 + 消息（先删消息，conversation 是多对一父级）
        var conversations = agentConversationRepository.findByUserIdOrderByUpdatedAtDesc(userId);
        List<Long> conversationIds = conversations.stream().map(c -> c.getId()).toList();
        if (!conversationIds.isEmpty()) {
            agentMessageRepository.deleteByConversationIdIn(conversationIds);
        }
        agentConversationRepository.deleteAll(conversations);
        counts.put("agentConversations", conversations.size());

        // ⑤ AI 任务 / 导入幂等日志 / 自持 AI Key
        counts.put("aiTasks", aiTaskRepository.deleteByUserId(userId));
        counts.put("importLogs", importLogRepository.deleteByUserId(userId));
        userAiSettingRepository.deleteById(userId);
        counts.put("aiKeySettings", 1);

        // ⑥ 账号行最后删（其余表无引用 users 的外键，仅为语义顺序）
        userRepository.deleteById(Long.valueOf(userId));

        log.info("用户 {} 已自助注销，删除统计：{}", userId, counts);
        return counts;
    }

    /** 向量库中该用户的知识文档清理；无 pgvector 表（H2/文件型）时静默跳过返回 0。 */
    private int purgeVectors(String userId) {
        if (ragSearchService == null) {
            return 0;
        }
        int n = ragSearchService.purgeUserDocuments(userId);
        if (n > 0) {
            // 检索缓存按 (userId, topK, query) 存了已删文档的确定性结果，清掉防复现
            ragSearchService.clearSearchCache();
        }
        return n;
    }
}
