-- PostgreSQL + pgvector 初始化脚本
CREATE EXTENSION IF NOT EXISTS vector;

-- 用户表
CREATE TABLE IF NOT EXISTS users (
    id            BIGSERIAL    PRIMARY KEY,
    username      VARCHAR(64)  NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    email         VARCHAR(128) UNIQUE,
    -- v1.105.x（缺失功能 #3）：GitHub OAuth 数字 ID（可空、唯一；非空即 OAuth 创建/绑定）
    github_id     VARCHAR(64)  UNIQUE,
    created_at    TIMESTAMP    DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_users_username ON users(username);

-- P1-2（2026-10-21）：令牌版本。登出/改密/封禁时 +1，使该用户此前签发的所有 token 立即失效。
-- 为什么不复用 jti 黑名单：黑名单在进程内 Map 里，重启即丢（被登出的 token 复活最长 24h）；
-- 也不放 Redis——application-prod.yml 显式排除了 RedisAutoConfiguration（「登录/鉴权不依赖 Redis」），
-- Redis 一停用就静默退化成进程内，等于没修。版本号必须跟着用户行走 PostgreSQL。
-- 必须写 ALTER：上面的 CREATE TABLE IF NOT EXISTS 对已存在的表是空操作，加列不会生效。
-- DEFAULT 1 让存量行获得与「无 ver claim 的旧 token」一致的基准值，升级瞬间不踢人。
ALTER TABLE users ADD COLUMN IF NOT EXISTS token_version INT NOT NULL DEFAULT 1;

-- P2-14（2026-10-30）：封禁态落库。此前只存进程内 + Redis，而 prod 排除了 Redis，
-- Render 每次重启/部署即全部解禁。现在 users.banned 是持久化事实，内存/Redis 只是缓存。
ALTER TABLE users ADD COLUMN IF NOT EXISTS banned BOOLEAN NOT NULL DEFAULT FALSE;

-- 简历表
CREATE TABLE IF NOT EXISTS resume (
    id              BIGSERIAL PRIMARY KEY,
    user_id         VARCHAR(64)  NOT NULL,
    content         TEXT,
    file_url        VARCHAR(512),
    target_job      VARCHAR(200),
    overall_score   INT,
    analysis_result JSONB,
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_resume_user_id ON resume(user_id);

-- 结构化简历文档表（v1.67.0：模板库 + 结构化编辑器）
-- 与 resume 的分工：resume 存用户上传/粘贴的原始文本快照；resume_document 存可反复编辑的结构化简历。
-- doc_data 刻意不叫 data（SQL 保留字风险）；JSON 映射走 Hibernate 跨方言，PG 生成 jsonb、H2 生成 json。
CREATE TABLE IF NOT EXISTS resume_document (
    id               BIGSERIAL    PRIMARY KEY,
    user_id          VARCHAR(64)  NOT NULL,
    template_id      VARCHAR(40)  NOT NULL,
    title            VARCHAR(200) NOT NULL,
    doc_data         JSONB,
    source_resume_id BIGINT,
    created_at       TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_resume_document_user ON resume_document(user_id);

-- 面试会话表
CREATE TABLE IF NOT EXISTS interview_session (
    id              BIGSERIAL PRIMARY KEY,
    session_id      VARCHAR(64) UNIQUE NOT NULL,
    user_id         VARCHAR(64) NOT NULL,
    resume_id       BIGINT REFERENCES resume(id),
    job_description TEXT,
    status          VARCHAR(20) DEFAULT 'ONGOING',
    created_at      TIMESTAMP   DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_interview_session_user_id ON interview_session(user_id);

-- 面试题目表
CREATE TABLE IF NOT EXISTS interview_question (
    id               BIGSERIAL PRIMARY KEY,
    session_id       VARCHAR(64) NOT NULL,
    question         TEXT NOT NULL,
    category         VARCHAR(50),
    difficulty       VARCHAR(20),
    key_points       TEXT,
    reference_answer TEXT,
    user_answer      TEXT,
    evaluation_score INT,
    -- 第三批 A：题目维度明细（JSON 文本，可空；存量行=NULL，不回溯、不填 0）
    eval_detail      TEXT,
    created_at       TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_interview_question_session_id ON interview_question(session_id);

-- 知识库文档表
CREATE TABLE IF NOT EXISTS knowledge_doc (
    id         BIGSERIAL PRIMARY KEY,
    category   VARCHAR(50),
    title      VARCHAR(200),
    content    TEXT NOT NULL,
    source     VARCHAR(200),
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_knowledge_doc_category ON knowledge_doc(category);

-- 错题收藏表（收藏夹：对面试题做快照，便于集中回看，按用户隔离）
CREATE TABLE IF NOT EXISTS favorite_question (
    id               BIGSERIAL PRIMARY KEY,
    user_id          VARCHAR(64) NOT NULL,
    session_id       VARCHAR(64),
    question_id      BIGINT,
    question         TEXT NOT NULL,
    category         VARCHAR(50),
    difficulty       VARCHAR(20),
    reference_answer TEXT,
    user_answer      TEXT,
    evaluation_score INT,
    created_at       TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_favorite_user_id ON favorite_question(user_id);

-- 面试日历表（求职面试规划日程，按用户隔离）
CREATE TABLE IF NOT EXISTS interview_event (
    id           BIGSERIAL PRIMARY KEY,
    user_id      VARCHAR(64) NOT NULL,
    title        VARCHAR(200) NOT NULL,
    interviewer   VARCHAR(100),
    location     VARCHAR(200),
    note         TEXT,
    interview_at TIMESTAMP NOT NULL,
    status       VARCHAR(20) DEFAULT 'UPCOMING',
    -- v1.61.0：关联的投递记录（可为 NULL = 用户在日历里手工建的日程）
    application_id BIGINT,
    created_at   TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_interview_event_user_id ON interview_event(user_id);

-- v1.61.0 投递 ↔ 面试时序视图：存量库补列。
-- ⚠️ 必须写 ALTER：上面的 CREATE TABLE IF NOT EXISTS 对已存在的表是空操作，加列不会生效。
ALTER TABLE interview_event ADD COLUMN IF NOT EXISTS application_id BIGINT;
CREATE INDEX IF NOT EXISTS idx_interview_event_application ON interview_event(application_id);

-- 岗位信息表（招聘信息智能体，v1.22.0）
CREATE TABLE IF NOT EXISTS job_posting (
    id            BIGSERIAL    PRIMARY KEY,
    platform      VARCHAR(50)  NOT NULL,
    external_id   VARCHAR(128) NOT NULL,
    title         VARCHAR(200) NOT NULL,
    company_name  VARCHAR(200) NOT NULL,
    industry      VARCHAR(50),
    job_type      VARCHAR(50),
    location      VARCHAR(100),
    salary        VARCHAR(100),
    degree        VARCHAR(50),
    experience    VARCHAR(50),
    recruit_type  VARCHAR(20),
    deadline      DATE,
    apply_url     VARCHAR(500),
    description   TEXT,
    requirements  TEXT,
    tags          VARCHAR(500),
    active        BOOLEAN NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at    TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_job_posting_platform_external UNIQUE (platform, external_id)
);
CREATE INDEX IF NOT EXISTS idx_job_posting_deadline ON job_posting(deadline);
CREATE INDEX IF NOT EXISTS idx_job_posting_recruit_type ON job_posting(recruit_type);
CREATE INDEX IF NOT EXISTS idx_job_posting_active ON job_posting(active);

-- 岗位收藏表（快照式收藏 + 截止日提醒，v1.23.3）
CREATE TABLE IF NOT EXISTS job_favorite (
    id           BIGSERIAL    PRIMARY KEY,
    user_id      VARCHAR(64)  NOT NULL,
    job_id       BIGINT       NOT NULL,
    title        VARCHAR(200) NOT NULL,
    company_name VARCHAR(200) NOT NULL,
    platform     VARCHAR(50),
    location     VARCHAR(100),
    salary       VARCHAR(100),
    deadline     DATE,
    apply_url    VARCHAR(500),
    -- 第三批 H：偏好四档（可空，NULL=未标记，不得默认成任何一档）
    preference   VARCHAR(20),
    created_at   TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_job_favorite_user_job UNIQUE (user_id, job_id)
);
CREATE INDEX IF NOT EXISTS idx_job_favorite_user ON job_favorite(user_id);

-- 智能体会话与消息表（Career Copilot，v1.23.0）
CREATE TABLE IF NOT EXISTS agent_conversation (
    id          BIGSERIAL   PRIMARY KEY,
    user_id     VARCHAR(64) NOT NULL,
    title       VARCHAR(60) NOT NULL,
    created_at  TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_agent_conv_user ON agent_conversation(user_id);

CREATE TABLE IF NOT EXISTS agent_message (
    id              BIGSERIAL   PRIMARY KEY,
    conversation_id BIGINT      NOT NULL REFERENCES agent_conversation(id) ON DELETE CASCADE,
    role            VARCHAR(20) NOT NULL,
    content         TEXT        NOT NULL,
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_agent_msg_conv ON agent_message(conversation_id);

-- 投递台账表（v1.35.0：人工确认投递 + 回复监测 + 定制简历）
-- 合规边界：平台只做本地台账与提醒，不代替用户登录招聘平台或自动投递。
CREATE TABLE IF NOT EXISTS job_application (
    id              BIGSERIAL    PRIMARY KEY,
    user_id         VARCHAR(64)  NOT NULL,
    job_id          BIGINT       NOT NULL,
    title           VARCHAR(200) NOT NULL,
    company_name    VARCHAR(200) NOT NULL,
    platform        VARCHAR(50),
    location        VARCHAR(100),
    salary          VARCHAR(100),
    deadline        DATE,
    apply_url       VARCHAR(500),
    status          VARCHAR(20)  NOT NULL DEFAULT 'PLANNED',
    tailored_resume TEXT,
    note            TEXT,
    applied_at      TIMESTAMP,
    last_reply_at   TIMESTAMP,
    next_action_at  TIMESTAMP,
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_job_application_user_job UNIQUE (user_id, job_id)
);
CREATE INDEX IF NOT EXISTS idx_job_application_user ON job_application(user_id);
CREATE INDEX IF NOT EXISTS idx_job_application_status ON job_application(status);

-- v1.86.0：首次收到对方回音的时间（投递洞察的响应速度口径）。
-- 为什么不复用 last_reply_at：它在**每次**状态变化时都会被刷新（代表「最近一次」），
-- 用它算响应时长会得出「越活跃的投递响应越快」这种假结论。
-- 存量行**不回填**：拿 last_reply_at 当 first_reply_at 等于把「最近」冒充「首次」，
-- 统计宁可样本少（前端展示样本量），也不能把猜测当事实。
ALTER TABLE job_application ADD COLUMN IF NOT EXISTS first_reply_at TIMESTAMP;

-- 面试故事库表（v1.36.0：STAR 故事资产 + 六项质检快照）
-- 洞察来源：「面试不是背答案，是经得起追问」——把真实经历预先整理成讲得清、有证据的 STAR 故事。
CREATE TABLE IF NOT EXISTS story_bank (
    id              BIGSERIAL    PRIMARY KEY,
    user_id         VARCHAR(64)  NOT NULL,
    title           VARCHAR(200) NOT NULL,
    situation       TEXT,
    task            TEXT,
    action          TEXT,
    result          TEXT,
    evidence        TEXT,
    capability_tags VARCHAR(500),
    target_track    VARCHAR(200),
    check_result    TEXT,
    created_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_story_bank_user ON story_bank(user_id);

-- 导入幂等日志表（第三批 C：(user_id, import_id) 唯一，跨进程重启持久）
CREATE TABLE IF NOT EXISTS data_import_log (
    id           BIGSERIAL    PRIMARY KEY,
    user_id      VARCHAR(64)  NOT NULL,
    import_id    VARCHAR(64)  NOT NULL,
    mode         VARCHAR(10)  NOT NULL,
    summary_json TEXT,
    created_at   TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_data_import_log_user_import UNIQUE (user_id, import_id)
);
CREATE INDEX IF NOT EXISTS idx_data_import_log_user ON data_import_log(user_id);

-- 第四批（v1.53.0）：用户自持 AI Key 设置
-- api_key_cipher 为 AES-256-GCM 密文（主密钥由 JWT_SECRET 派生，见 UserKeyCipher）；
-- 主键即 user_id（一人一套配置）；base_url 强制 https 且拒绝私网地址（SSRF 防护在服务层）
CREATE TABLE IF NOT EXISTS user_ai_setting (
    user_id        VARCHAR(64)  PRIMARY KEY,
    api_key_cipher TEXT         NOT NULL,
    base_url       VARCHAR(200) NOT NULL,
    model          VARCHAR(100) NOT NULL,
    updated_at     TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- 阶段六 M1（2026-10-30）：AI 异步任务表
-- 设计见 docs/quality-loop-2026-10-30/06-调研与立项.md：
--   · 单实例 + 免费层无持久 worker，故不引入 broker，用「任务表 + 调度器」；
--   · payload 只存入参快照，正文写业务表，通过 result_ref 关联（避免表膨胀）；
--   · status / lease_until 支撑「抢占 + 租约」，进程崩溃后任务可被重新领取。
CREATE TABLE IF NOT EXISTS ai_task (
    id              BIGSERIAL    PRIMARY KEY,
    user_id         VARCHAR(64)  NOT NULL,
    type            VARCHAR(32)  NOT NULL,
    idempotency_key VARCHAR(96)  NOT NULL,
    status          VARCHAR(16)  NOT NULL,
    progress        SMALLINT     NOT NULL DEFAULT 0,
    attempt         SMALLINT     NOT NULL DEFAULT 0,
    max_attempt     SMALLINT     NOT NULL DEFAULT 1,
    payload         TEXT,
    result_ref      VARCHAR(64),
    result_text     TEXT,
    error_code      VARCHAR(32),
    error_message   VARCHAR(200),
    lease_until     TIMESTAMP,
    created_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    started_at      TIMESTAMP,
    finished_at     TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_ai_task_user ON ai_task(user_id);
CREATE INDEX IF NOT EXISTS idx_ai_task_status ON ai_task(status);
-- M3（2026-10-30）：任务结果正文。出题/评分的结果原本只回前端、不落业务表，
-- 异步化后用户可能已离开页面，必须有地方取回，故在任务表存一份（有服务层硬上限）。
ALTER TABLE ai_task ADD COLUMN IF NOT EXISTS result_text TEXT;
-- 乐观锁：防止 worker 的终态写入覆盖并发取消
ALTER TABLE ai_task ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;
-- 幂等键部分唯一索引：只约束「未失败」状态（同 AiTaskStatus.ACTIVE），FAILED/CANCELLED 后允许同键新建。
-- 并发双击时第二个 INSERT 撞约束，服务层捕获后读回已有任务。
CREATE UNIQUE INDEX IF NOT EXISTS uk_ai_task_user_key_active ON ai_task(user_id, idempotency_key)
    WHERE status IN ('QUEUED', 'RUNNING', 'SUCCEEDED');

-- ══════════ v1.101.0：AI 调用用量审计表（管理端用量看板） ══════════
-- 设计见 AiUsageLogEntity / AiUsageRecorder：
--   · 记录点在 SelfKeyAwareChatModel（全站唯一 ChatModel 汇聚点），一次模型调用一行；
--   · token 列可空——上游未返回 usage 时留 null，不估算；
--   · 行增长由 AiUsageRecorder#cleanup 每日清理兜底（默认保留 90 天）。
CREATE TABLE IF NOT EXISTS ai_usage_log (
    id               BIGSERIAL   PRIMARY KEY,
    user_id          VARCHAR(64),
    success          BOOLEAN     NOT NULL DEFAULT FALSE,
    duration_ms      BIGINT      NOT NULL DEFAULT 0,
    prompt_tokens    BIGINT,
    completion_tokens BIGINT,
    created_at       TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_ai_usage_user ON ai_usage_log(user_id);
CREATE INDEX IF NOT EXISTS idx_ai_usage_created ON ai_usage_log(created_at);

-- ══════════ v1.103.0：意见反馈 / 站内通知 / 自动备份快照 ══════════
-- 设计见 FeedbackEntity / NotificationEntity / AutoBackupEntity：
--   · feedback：用户提交 → 管理员处理（OPEN/PROCESSING/RESOLVED + reply）；
--   · notification：投递状态回执 + 每日日程提醒（ref_id 判重防重复提醒），保留 90 天；
--   · auto_backup：每日 03:30 为有数据的用户生成快照，滚动保留 7 份，可走既有导入恢复。
-- v1.113.1（M-04/M-05）：邮箱验证态、OAuth-only 标记与站内通知偏好
ALTER TABLE users ADD COLUMN IF NOT EXISTS email_verified BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE users ADD COLUMN IF NOT EXISTS github_only BOOLEAN NOT NULL DEFAULT FALSE;
CREATE TABLE IF NOT EXISTS notification_pref (
    user_id              VARCHAR(64) PRIMARY KEY,
    in_app_enabled       BOOLEAN     NOT NULL DEFAULT TRUE,
    deadline_reminder    BOOLEAN     NOT NULL DEFAULT TRUE,
    deadline_days        INTEGER     NOT NULL DEFAULT 7,
    event_reminder       BOOLEAN     NOT NULL DEFAULT TRUE,
    application_reminder BOOLEAN     NOT NULL DEFAULT TRUE,
    dnd_enabled          BOOLEAN     NOT NULL DEFAULT FALSE,
    dnd_start_hour       INTEGER     NOT NULL DEFAULT 23,
    dnd_end_hour         INTEGER     NOT NULL DEFAULT 7,
    updated_at           TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS feedback (
    id          BIGSERIAL    PRIMARY KEY,
    user_id     VARCHAR(64),
    type        VARCHAR(16)  NOT NULL,
    content     VARCHAR(2000) NOT NULL,
    contact     VARCHAR(128),
    status      VARCHAR(16)  NOT NULL DEFAULT 'OPEN',
    reply       VARCHAR(1000),
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    resolved_at TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_feedback_user ON feedback(user_id);
CREATE INDEX IF NOT EXISTS idx_feedback_status ON feedback(status);

CREATE TABLE IF NOT EXISTS notification (
    id         BIGSERIAL   PRIMARY KEY,
    user_id    VARCHAR(64) NOT NULL,
    type       VARCHAR(32) NOT NULL,
    title      VARCHAR(120) NOT NULL,
    body       VARCHAR(500),
    ref_id     VARCHAR(64),
    link       VARCHAR(128),
    read       BOOLEAN     NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_notification_user ON notification(user_id);
CREATE INDEX IF NOT EXISTS idx_notification_created ON notification(created_at);

CREATE TABLE IF NOT EXISTS auto_backup (
    id         BIGSERIAL   PRIMARY KEY,
    user_id    VARCHAR(64) NOT NULL,
    data_json  TEXT        NOT NULL,
    item_count INTEGER     NOT NULL DEFAULT 0,
    created_at TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_auto_backup_user ON auto_backup(user_id);

-- v2.2.6（体验审计 M05/M06）：工具结果历史（JD 拆解 / 差距诊断 / 求职信 / 谈薪的结果留存）
CREATE TABLE IF NOT EXISTS tool_result_history (
    id         BIGSERIAL   PRIMARY KEY,
    user_id    VARCHAR(64) NOT NULL,
    tool       VARCHAR(32) NOT NULL,
    title      VARCHAR(200) NOT NULL,
    payload    TEXT,
    result     TEXT,
    created_at TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_tool_history_user ON tool_result_history(user_id);
CREATE INDEX IF NOT EXISTS idx_tool_history_user_tool ON tool_result_history(user_id, tool);

-- v2.2.8（体验审计 M07）：今日任务勾选（首页「今日任务」账号级同步）
-- 只存已勾选的行；唯一约束兜底并发双击，取消勾选即删除该行
CREATE TABLE IF NOT EXISTS daily_task_check (
    id         BIGSERIAL    PRIMARY KEY,
    user_id    VARCHAR(64)  NOT NULL,
    task_date  DATE         NOT NULL,
    task_key   VARCHAR(200) NOT NULL,
    created_at TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_daily_task_check_user_date_key UNIQUE (user_id, task_date, task_key)
);
CREATE INDEX IF NOT EXISTS idx_daily_task_check_user_date ON daily_task_check(user_id, task_date);

-- 预置知识数据
INSERT INTO knowledge_doc (category, title, content, source) VALUES
('Java 基础', 'HashMap 原理', 'HashMap 基于哈希表实现，JDK 8 后采用数组+链表+红黑树结构。', 'JavaGuide'),
('Java 基础', 'ConcurrentHashMap', 'JDK 8 的 ConcurrentHashMap 采用 CAS + synchronized 实现，锁粒度为桶节点。', 'JavaGuide'),
('Spring', 'Spring Bean 生命周期', 'Spring Bean 生命周期包括实例化、属性赋值、初始化、销毁四个阶段。', 'JavaGuide'),
('数据库', 'MySQL 索引', 'MySQL InnoDB 使用 B+ 树索引，聚簇索引存储数据行，非聚簇索引存储主键。', 'JavaGuide'),
('中间件', 'Redis 持久化', 'Redis 提供两种持久化方式：RDB（快照）和 AOF（追加日志）。', 'JavaGuide')
ON CONFLICT DO NOTHING;
