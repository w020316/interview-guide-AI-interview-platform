package com.example.interview.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;

/**
 * 启动时幂等建表初始化器
 *
 * 背景：生产库（Supabase PostgreSQL）的表由 schema.sql 手动维护，且生产 ddl-auto 为 none。
 * 为避免每次新增表都依赖人工去生产库执行 DDL，本初始化器在应用启动时对新增表
 * 执行「CREATE TABLE IF NOT EXISTS」。
 *
 * 约束：
 * - 仅对 PostgreSQL 执行（H2 本地 profile 由 JPA ddl-auto=update 自动建表，跳过本初始化器，
 *   避免 H2 不兼容 PostgreSQL 方言导致启动失败）。
 * - DDL 均以 IF NOT EXISTS 包裹，重复执行/重启应用是安全的。
 * - 新增表时将对应建表语句追加到 {@link #DDL_LIST} 与 schema.sql，两处保持一致。
 *
 * 注意：这里只负责「增量建新表」，已存在的表结构变更（alter）不在此处理，仍需人工迁移。
 */
@Component
public class SchemaInitializer implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(SchemaInitializer.class);

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public SchemaInitializer(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 新增表的幂等建表 DDL（PostgreSQL 方言） */
    private static final String[] DDL_LIST = {
            "CREATE TABLE IF NOT EXISTS favorite_question ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64) NOT NULL, "
                    + "session_id VARCHAR(64), "
                    + "question_id BIGINT, "
                    + "question TEXT NOT NULL, "
                    + "category VARCHAR(50), "
                    + "difficulty VARCHAR(20), "
                    + "reference_answer TEXT, "
                    + "user_answer TEXT, "
                    + "evaluation_score INT, "
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",
            "CREATE INDEX IF NOT EXISTS idx_favorite_user_id ON favorite_question(user_id)",
            // P2-20：面试题目表补乐观锁版本列（存量生产库生效；表不存在时失败仅告警，
            // 新表由实体 @Version 建列）
            "ALTER TABLE interview_question ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0",
            // P1-06：收藏唯一约束（存量库也生效；若历史数据已有重复行，此 DDL 失败仅告警不阻断启动，
            // 需人工清理重复数据后重启再生效）
            "CREATE UNIQUE INDEX IF NOT EXISTS uk_favorite_question_user_question "
                    + "ON favorite_question(user_id, question_id)",
            "CREATE TABLE IF NOT EXISTS interview_event ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64) NOT NULL, "
                    + "title VARCHAR(200) NOT NULL, "
                    + "interviewer VARCHAR(100), "
                    + "location VARCHAR(200), "
                    + "note TEXT, "
                    + "interview_at TIMESTAMP NOT NULL, "
                    + "status VARCHAR(20) DEFAULT 'UPCOMING', "
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",
            "CREATE INDEX IF NOT EXISTS idx_interview_event_user_id ON interview_event(user_id)",
            // v1.61.0 投递 ↔ 面试时序视图（竞品清单 #4）：日历事件关联到投递记录。
            // ⚠️ 用 ALTER 而非改上面的 CREATE TABLE —— 生产库该表已存在，
            // `CREATE TABLE IF NOT EXISTS` 对已存在的表是空操作，只改 CREATE 不会生效。
            "ALTER TABLE interview_event ADD COLUMN IF NOT EXISTS application_id BIGINT",
            "CREATE INDEX IF NOT EXISTS idx_interview_event_application ON interview_event(application_id)",
            "CREATE TABLE IF NOT EXISTS job_posting ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "platform VARCHAR(50) NOT NULL, "
                    + "external_id VARCHAR(128) NOT NULL, "
                    + "title VARCHAR(200) NOT NULL, "
                    + "company_name VARCHAR(200) NOT NULL, "
                    + "industry VARCHAR(50), "
                    + "job_type VARCHAR(50), "
                    + "location VARCHAR(100), "
                    + "salary VARCHAR(100), "
                    + "degree VARCHAR(50), "
                    + "experience VARCHAR(50), "
                    + "recruit_type VARCHAR(20), "
                    + "deadline DATE, "
                    + "apply_url VARCHAR(500), "
                    + "description TEXT, "
                    + "requirements TEXT, "
                    + "tags VARCHAR(500), "
                    + "active BOOLEAN NOT NULL DEFAULT TRUE, "
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
                    + "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
                    + "CONSTRAINT uk_job_posting_platform_external UNIQUE (platform, external_id))",
            "CREATE INDEX IF NOT EXISTS idx_job_posting_deadline ON job_posting(deadline)",
            "CREATE INDEX IF NOT EXISTS idx_job_posting_recruit_type ON job_posting(recruit_type)",
            "CREATE INDEX IF NOT EXISTS idx_job_posting_active ON job_posting(active)",
            "CREATE TABLE IF NOT EXISTS job_favorite ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64) NOT NULL, "
                    + "job_id BIGINT NOT NULL, "
                    + "title VARCHAR(200) NOT NULL, "
                    + "company_name VARCHAR(200) NOT NULL, "
                    + "platform VARCHAR(50), "
                    + "location VARCHAR(100), "
                    + "salary VARCHAR(100), "
                    + "deadline DATE, "
                    + "apply_url VARCHAR(500), "
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
                    + "CONSTRAINT uk_job_favorite_user_job UNIQUE (user_id, job_id))",
            "CREATE INDEX IF NOT EXISTS idx_job_favorite_user ON job_favorite(user_id)",
            "CREATE TABLE IF NOT EXISTS agent_conversation ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64) NOT NULL, "
                    + "title VARCHAR(60) NOT NULL, "
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
                    + "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",
            "CREATE INDEX IF NOT EXISTS idx_agent_conv_user ON agent_conversation(user_id)",
            "CREATE TABLE IF NOT EXISTS agent_message ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "conversation_id BIGINT NOT NULL REFERENCES agent_conversation(id) ON DELETE CASCADE, "
                    + "role VARCHAR(20) NOT NULL, "
                    + "content TEXT NOT NULL, "
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",
            "CREATE INDEX IF NOT EXISTS idx_agent_msg_conv ON agent_message(conversation_id)",
            // v1.35.0：投递台账（人工确认投递 + 回复监测 + 定制简历）
            "CREATE TABLE IF NOT EXISTS job_application ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64) NOT NULL, "
                    + "job_id BIGINT NOT NULL, "
                    + "title VARCHAR(200) NOT NULL, "
                    + "company_name VARCHAR(200) NOT NULL, "
                    + "platform VARCHAR(50), "
                    + "location VARCHAR(100), "
                    + "salary VARCHAR(100), "
                    + "deadline DATE, "
                    + "apply_url VARCHAR(500), "
                    + "status VARCHAR(20) NOT NULL DEFAULT 'PLANNED', "
                    + "tailored_resume TEXT, "
                    + "note TEXT, "
                    + "applied_at TIMESTAMP, "
                    + "last_reply_at TIMESTAMP, "
                    + "next_action_at TIMESTAMP, "
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
                    + "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
                    + "CONSTRAINT uk_job_application_user_job UNIQUE (user_id, job_id))",
            "CREATE INDEX IF NOT EXISTS idx_job_application_user ON job_application(user_id)",
            "CREATE INDEX IF NOT EXISTS idx_job_application_status ON job_application(status)",
            // v1.36.0：面试故事库（STAR 故事资产 + 六项质检快照）
            "CREATE TABLE IF NOT EXISTS story_bank ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64) NOT NULL, "
                    + "title VARCHAR(200) NOT NULL, "
                    + "situation TEXT, "
                    + "task TEXT, "
                    + "action TEXT, "
                    + "result TEXT, "
                    + "evidence TEXT, "
                    + "capability_tags VARCHAR(500), "
                    + "target_track VARCHAR(200), "
                    + "check_result TEXT, "
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
                    + "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",
            "CREATE INDEX IF NOT EXISTS idx_story_bank_user ON story_bank(user_id)",
            // ── 第三批（v1.49.0）：历史复盘维度、岗位偏好四档、导入幂等日志 ──
            // A：题目维度明细（可空；存量行保持 NULL，不回溯、不填 0）
            "ALTER TABLE interview_question ADD COLUMN IF NOT EXISTS eval_detail TEXT",
            // H：岗位收藏偏好四档（可空，NULL=未标记，不得默认成任何一档）
            "ALTER TABLE job_favorite ADD COLUMN IF NOT EXISTS preference VARCHAR(20)",
            // v1.86.0：首次收到回音的时间（投递洞察的响应速度口径，见 JobApplicationService#response）。
            // 存量行不回填：拿 last_reply_at（每次状态变化都会刷新）冒充首次回音，
            // 会得出「越活跃的投递响应越快」这种假结论。
            "ALTER TABLE job_application ADD COLUMN IF NOT EXISTS first_reply_at TIMESTAMP",
            // ── P1-2（2026-10-21）：令牌版本列 ──
            // ⚠️ 生产库**不执行** schema.sql，只执行本数组里的 DDL。
            // 只在 schema.sql 里加 ALTER 而漏了这里 = 生产库永远没有该列：
            // currentVersion 的查询抛异常 → 按 fail-open 跳过校验 → 登出/改密/封禁
            // 在生产完全失效，且启动正常、日志干净、测试全绿（静默失效）。
            // SchemaDdlConsistencyTest 会锁住「schema.sql 的每条 ALTER 必须在这里也有」。
            "ALTER TABLE users ADD COLUMN IF NOT EXISTS token_version INT NOT NULL DEFAULT 1",
            // P2-14（2026-10-30）：封禁态落库，否则重启即全部解禁（prod 已排除 Redis）
            "ALTER TABLE users ADD COLUMN IF NOT EXISTS banned BOOLEAN NOT NULL DEFAULT FALSE",
            // v1.105.x（缺失功能 #3）：GitHub OAuth 登录。可空——本地注册的用户没有该列值；
            // 唯一约束建在迁移后（幂等）：数字 id 恒定，login 改名不影响匹配
            "ALTER TABLE users ADD COLUMN IF NOT EXISTS github_id VARCHAR(64)",
            // C：导入幂等日志（新表，跨进程重启持久，(user_id, import_id) 唯一）
            "CREATE TABLE IF NOT EXISTS data_import_log ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64) NOT NULL, "
                    + "import_id VARCHAR(64) NOT NULL, "
                    + "mode VARCHAR(10) NOT NULL, "
                    + "summary_json TEXT, "
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
                    + "CONSTRAINT uk_data_import_log_user_import UNIQUE (user_id, import_id))",
            "CREATE INDEX IF NOT EXISTS idx_data_import_log_user ON data_import_log(user_id)",
            // ── 第四批（v1.53.0）：用户自持 AI Key 设置 ──
            // api_key_cipher 为 AES-256-GCM 密文（主密钥由 JWT_SECRET 派生，见 UserKeyCipher）；
            // 主键即 user_id（一人一套配置），base_url 强制 https 且拒绝私网地址（SSRF 防护在服务层）
            "CREATE TABLE IF NOT EXISTS user_ai_setting ("
                    + "user_id VARCHAR(64) PRIMARY KEY, "
                    + "api_key_cipher TEXT NOT NULL, "
                    + "base_url VARCHAR(200) NOT NULL, "
                    + "model VARCHAR(100) NOT NULL, "
                    + "updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)",
            // ── 第五批（v1.67.0）：结构化简历文档（模板库 + 编辑器） ──
            // doc_data 刻意不叫 data（SQL 保留字风险）；与 resume 表分工见 ResumeDocumentEntity 注释
            "CREATE TABLE IF NOT EXISTS resume_document ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64) NOT NULL, "
                    + "template_id VARCHAR(40) NOT NULL, "
                    + "title VARCHAR(200) NOT NULL, "
                    + "doc_data JSONB, "
                    + "source_resume_id BIGINT, "
                    + "created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP, "
                    + "updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",
            "CREATE INDEX IF NOT EXISTS idx_resume_document_user ON resume_document(user_id)",
            // ── 阶段六 M1（2026-10-30）：AI 异步任务表 ──
            // ⚠️ 2026-10-31 补建表：此前 `CREATE TABLE ai_task` **只写进了 schema.sql**，
            //    而 prod 是 `sql.init.mode=never` + `ddl-auto=none` —— 这张表在生产**从未建过**。
            //    开关默认关闭把问题盖住了：线上实测 `GET /api/tasks` 返回
            //    「数据库操作失败，请联系管理员」（500）。开关一开，所有任务接口都会这样。
            //    两处清单的同步现已由 SchemaDdlCoverageTest 守住（扫实体自动发现，不靠人工枚举）。
            "CREATE TABLE IF NOT EXISTS ai_task ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64) NOT NULL, "
                    + "type VARCHAR(32) NOT NULL, "
                    + "idempotency_key VARCHAR(96) NOT NULL, "
                    + "status VARCHAR(16) NOT NULL, "
                    + "progress SMALLINT NOT NULL DEFAULT 0, "
                    + "attempt SMALLINT NOT NULL DEFAULT 0, "
                    + "max_attempt SMALLINT NOT NULL DEFAULT 1, "
                    + "payload TEXT, "
                    + "result_ref VARCHAR(64), "
                    + "result_text TEXT, "
                    + "error_code VARCHAR(32), "
                    + "error_message VARCHAR(200), "
                    + "lease_until TIMESTAMP, "
                    + "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, "
                    + "started_at TIMESTAMP, "
                    + "finished_at TIMESTAMP)",
            "CREATE INDEX IF NOT EXISTS idx_ai_task_user ON ai_task(user_id)",
            "CREATE INDEX IF NOT EXISTS idx_ai_task_status ON ai_task(status)",
            // ── 阶段六 M3（2026-10-30）：任务结果正文 ──
            // 出题/评分的结果不落业务表，异步化后必须能取回；上限由 AiTaskService#saveResultText 控制。
            // 保留这条 ALTER：老环境若已建表但缺列，靠它补齐。
            "ALTER TABLE ai_task ADD COLUMN IF NOT EXISTS result_text TEXT",
            // 乐观锁：取消与 worker 写终态并发时，后提交的一方得到冲突而不是静默覆盖
            "ALTER TABLE ai_task ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0",
            // 并发双击防重：条件与 AiTaskStatus.ACTIVE 一致，FAILED/CANCELLED 后允许同键新建
            "CREATE UNIQUE INDEX IF NOT EXISTS uq_ai_task_user_key_active ON ai_task(user_id, idempotency_key) "
                    + "WHERE status IN ('QUEUED','RUNNING','SUCCEEDED')",
            // ── v1.101.0：AI 调用用量审计表（管理端用量看板） ──
            // 记录点在 SelfKeyAwareChatModel（全站唯一 ChatModel 汇聚点）；
            // 行增长由 AiUsageRecorder#cleanup 每日清理兜底（默认保留 90 天）
            "CREATE TABLE IF NOT EXISTS ai_usage_log ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64), "
                    + "success BOOLEAN NOT NULL DEFAULT FALSE, "
                    + "duration_ms BIGINT NOT NULL DEFAULT 0, "
                    + "prompt_tokens BIGINT, "
                    + "completion_tokens BIGINT, "
                    + "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)",
            "CREATE INDEX IF NOT EXISTS idx_ai_usage_user ON ai_usage_log(user_id)",
            "CREATE INDEX IF NOT EXISTS idx_ai_usage_created ON ai_usage_log(created_at)",
            // ── v1.103.0：意见反馈 / 站内通知 / 自动备份快照 ──
            "CREATE TABLE IF NOT EXISTS feedback ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64), "
                    + "type VARCHAR(16) NOT NULL, "
                    + "content VARCHAR(2000) NOT NULL, "
                    + "contact VARCHAR(128), "
                    + "status VARCHAR(16) NOT NULL DEFAULT 'OPEN', "
                    + "reply VARCHAR(1000), "
                    + "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, "
                    + "resolved_at TIMESTAMP)",
            "CREATE INDEX IF NOT EXISTS idx_feedback_user ON feedback(user_id)",
            "CREATE INDEX IF NOT EXISTS idx_feedback_status ON feedback(status)",
            "CREATE TABLE IF NOT EXISTS notification ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64) NOT NULL, "
                    + "type VARCHAR(32) NOT NULL, "
                    + "title VARCHAR(120) NOT NULL, "
                    + "body VARCHAR(500), "
                    + "ref_id VARCHAR(64), "
                    + "link VARCHAR(128), "
                    + "read BOOLEAN NOT NULL DEFAULT FALSE, "
                    + "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)",
            "CREATE INDEX IF NOT EXISTS idx_notification_user ON notification(user_id)",
            "CREATE INDEX IF NOT EXISTS idx_notification_created ON notification(created_at)",
            "CREATE TABLE IF NOT EXISTS auto_backup ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64) NOT NULL, "
                    + "data_json TEXT NOT NULL, "
                    + "item_count INTEGER NOT NULL DEFAULT 0, "
                    + "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)",
            "CREATE INDEX IF NOT EXISTS idx_auto_backup_user ON auto_backup(user_id)",
            // v1.113.1（M-04/M-05）：邮箱验证态与 OAuth-only 标记
            "ALTER TABLE users ADD COLUMN IF NOT EXISTS email_verified BOOLEAN NOT NULL DEFAULT FALSE",
            "ALTER TABLE users ADD COLUMN IF NOT EXISTS github_only BOOLEAN NOT NULL DEFAULT FALSE",
            "CREATE TABLE IF NOT EXISTS notification_pref ("
                    + "user_id VARCHAR(64) PRIMARY KEY, "
                    + "in_app_enabled BOOLEAN NOT NULL DEFAULT TRUE, "
                    + "deadline_reminder BOOLEAN NOT NULL DEFAULT TRUE, "
                    + "deadline_days INTEGER NOT NULL DEFAULT 7, "
                    + "event_reminder BOOLEAN NOT NULL DEFAULT TRUE, "
                    + "application_reminder BOOLEAN NOT NULL DEFAULT TRUE, "
                    + "dnd_enabled BOOLEAN NOT NULL DEFAULT FALSE, "
                    + "dnd_start_hour INTEGER NOT NULL DEFAULT 23, "
                    + "dnd_end_hour INTEGER NOT NULL DEFAULT 7, "
                    + "updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)",
            // v2.2.6（体验审计 M05/M06）：工具结果历史（JD 拆解 / 差距诊断 / 求职信 / 谈薪留存）
            "CREATE TABLE IF NOT EXISTS tool_result_history ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64) NOT NULL, "
                    + "tool VARCHAR(32) NOT NULL, "
                    + "title VARCHAR(200) NOT NULL, "
                    + "payload TEXT, "
                    + "result TEXT, "
                    + "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP)",
            "CREATE INDEX IF NOT EXISTS idx_tool_history_user ON tool_result_history(user_id)",
            "CREATE INDEX IF NOT EXISTS idx_tool_history_user_tool ON tool_result_history(user_id, tool)",
            // v2.2.8（体验审计 M07）：今日任务勾选（账号级同步，替换仅本机 localStorage 的清单）
            "CREATE TABLE IF NOT EXISTS daily_task_check ("
                    + "id BIGSERIAL PRIMARY KEY, "
                    + "user_id VARCHAR(64) NOT NULL, "
                    + "task_date DATE NOT NULL, "
                    + "task_key VARCHAR(200) NOT NULL, "
                    + "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, "
                    + "CONSTRAINT uk_daily_task_check_user_date_key UNIQUE (user_id, task_date, task_key))",
            "CREATE INDEX IF NOT EXISTS idx_daily_task_check_user_date ON daily_task_check(user_id, task_date)"
    };

    /**
     * 关键列/表自检清单（第三批）。
     *
     * <p>背景：{@link #run} 对 DDL 异常**只告警不阻断启动**（历史高频坑）——一旦 DDL 因故失败，
     * 应用照常启动但列/表缺失，症状是「新功能与线上行为不符」，且要到运行时才炸。
     * 这里在 DDL 执行后主动查 {@code information_schema} 复核，缺失时打 <b>ERROR</b> 日志，
     * 让「列没建成」在启动日志里立刻可见，而不是靠线上事故反查。
     *
     * <p>元素格式：{@code {表名, 列名}}；列名为 {@code null} 时表示只校验该表是否存在。
     */
    private static final String[][] REQUIRED_COLUMNS = {
            {"interview_question", "eval_detail"},
            {"job_favorite", "preference"},
            // v1.86.0：缺列时投递洞察的「平均首次回音」会永远显示「—」（样本恒为 0），
            // 页面照常渲染、日志干净 —— 又是一次静默失效，纳入启动自检
            {"job_application", "first_reply_at"},
            // P1-2：令牌版本列。缺列会让 JwtAuthFilter 的版本查询抛异常，
            // 按 fail-open 语义跳过校验 → 吊销静默失效（最坏的一种缺陷：看起来一切正常）
            {"users", "token_version"},
            {"users", "email_verified"},
            {"users", "github_only"},
            // P2-14：封禁列。缺列时封禁只存内存，重启即解禁（同样是静默失效）
            {"users", "banned"},
            // v1.105.x：GitHub OAuth 列。缺列时 OAuth 登录查询直接 500（/auth/oauth/* 不可用）
            {"users", "github_id"},
            // 阶段六 M3：缺列时异步出题/评分任务成功但「结果取不回」——
            // 前端只会一直显示「排队中/执行中」，与静默失效等价，纳入启动自检
            {"ai_task", "result_text"},
            {"ai_task", "version"},
            // v1.101.0：AI 用量审计表。缺表时管理端用量看板 500（旁路记录器会静默吞掉
            // 写入失败、主链路无感——静默失效，必须靠启动自检暴露）
            {"ai_usage_log", null},
            // v1.103.0：反馈/通知/自动备份。通知与备份写入失败会被旁路吞掉（静默失效），
            // 反馈缺表则提交直接 500 —— 都必须靠启动自检暴露
            {"feedback", null},
            {"notification", null},
            {"auto_backup", null}
    };

    /** 必须存在的新表 */
    private static final String[] REQUIRED_TABLES = {
            "data_import_log",
            // v1.67.0：简历工作台依赖此表；缺表时模板编辑器的保存会 500，
            // 加进自检让「表没建成」在启动日志里直接暴露
            "resume_document",
            // 2026-10-31：任务中心。建表语句一度只写在 schema.sql，prod 从未建过这张表，
            // 表现为所有 /api/tasks 接口 500 —— 必须让「表没建成」在启动日志里立刻可见
            "ai_task",
            "notification_pref",
            // v1.101.0：AI 用量审计表（管理端用量看板数据源）
            "ai_usage_log",
            // v1.103.0：反馈闭环 / 消息中心 / 自动备份
            "feedback",
            "notification",
            "auto_backup",
            // v2.2.6：工具结果历史（JD 拆解 / 差距诊断 / 求职信 / 谈薪留存）
            "tool_result_history",
            // v2.2.8（M07）：今日任务勾选（缺表时首页勾选接口 500）
            "daily_task_check"
    };

    @Override
    public void run(String... args) {
        if (!isPostgreSQL()) {
            log.info("非 PostgreSQL 数据库，跳过 SchemaInitializer（由 JPA ddl-auto 建表）");
            return;
        }
        for (String ddl : DDL_LIST) {
            try {
                jdbcTemplate.execute(ddl);
            } catch (Exception e) {
                // 建表失败不阻断启动：若该功能未使用，仍可正常访问其他接口；
                // 但错误会被记录，便于排查。
                log.warn("执行建表 DDL 失败（已忽略，功能可能不可用）：{}", e.getMessage());
            }
        }
        // 可观测判据：DDL 异常被吞掉后，用 information_schema 自检把「列没建成」暴露到启动日志
        verifySchema();
        log.info("SchemaInitializer 完成：已确保新增表存在");
    }

    /**
     * 启动后自检关键列/表是否到位；缺失时打 ERROR 日志（不阻断启动）。
     *
     * @return 缺失项数量（0 表示全部就位）；返回值为可测试判据
     */
    int verifySchema() {
        int missing = 0;
        for (String[] rc : REQUIRED_COLUMNS) {
            String table = rc[0];
            String column = rc[1];
            if (column == null) {
                continue;
            }
            try {
                Integer n = jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM information_schema.columns "
                                + "WHERE table_name = ? AND column_name = ?",
                        Integer.class, table, column);
                if (n == null || n == 0) {
                    log.error("SchemaInitializer 自检失败：列 {}.{} 不存在——依赖该列的功能将不可用，"
                            + "请手动在数据库执行对应 DDL 后重启", table, column);
                    missing++;
                }
            } catch (Exception e) {
                log.error("SchemaInitializer 自检查询失败（列 {}.{}）：{}", table, column, e.getMessage());
                missing++;
            }
        }
        for (String table : REQUIRED_TABLES) {
            try {
                Integer n = jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM information_schema.tables WHERE table_name = ?",
                        Integer.class, table);
                if (n == null || n == 0) {
                    log.error("SchemaInitializer 自检失败：表 {} 不存在——依赖该表的功能将不可用，"
                            + "请手动在数据库执行对应 DDL 后重启", table);
                    missing++;
                }
            } catch (Exception e) {
                log.error("SchemaInitializer 自检查询失败（表 {}）：{}", table, e.getMessage());
                missing++;
            }
        }
        if (missing == 0) {
            log.info("SchemaInitializer 自检通过：全部新增列/表已就位");
        }
        return missing;
    }

    /** 检测当前数据库是否为 PostgreSQL */
    private boolean isPostgreSQL() {
        try {
            DataSource ds = jdbcTemplate.getDataSource();
            if (ds == null) return false;
            try (Connection conn = ds.getConnection()) {
                String product = conn.getMetaData().getDatabaseProductName();
                return product != null && product.toLowerCase().contains("postgres");
            }
        } catch (SQLException e) {
            log.warn("无法识别数据库类型，跳过 SchemaInitializer：{}", e.getMessage());
            return false;
        }
    }
}