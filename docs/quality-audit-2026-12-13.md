# 全链路质量审计报告 · 2026-12-13

> **审计基线**：v1.98.0（commit fc11591）
> **审计范围**：后端 199 个 Java 文件 / 前端 50 个 Vue + 170 个 TS 文件 / 构建与部署链路 / 线上生产站点
> **审计方法**：核心服务逐行精读 + 模式扫描（ObjectMapper 实例化、Thread.sleep、findAll、异常吞噬、外部 HTTP 客户端超时、分页钳制）+ 双端全量测试基线 + 生产站点浏览器冒烟

---

## 一、性能维度结论（对应"执行效率提升"诉求）

本轮审计对性能关键路径做了逐点核验，**结论：核心链路已在此前 v1.31→v1.98 的迭代中完成系统性优化，本轮未发现新的可量化性能缺陷**。已落地的关键优化清单（均有代码与注释佐证）：

| # | 优化点 | 位置 | 状态 |
|---|--------|------|------|
| 1 | 题目汇总聚合全量下推数据库（4 条聚合 SQL，替代全量实体加载+内存聚合） | InterviewSessionService.questionSummary | ✅ v1.98.0 |
| 2 | 出题/评分双级缓存（Redis 1h + Redis 不可用时进程内 LocalPromptCache 兜底） | InterviewService | ✅ v1.34.1 |
| 3 | 全局 AI 并发闸门（Semaphore 5 permits + 排队超时，防网关挂起拖垮 512MB 实例） | AiConcurrencyGuard | ✅ v1.31.4 |
| 4 | Agent 会话消息 JOIN FETCH 防 N+1；会话列表走轻量投影 | AgentMessageRepository / InterviewSessionRepository | ✅ |
| 5 | 全部分页接口服务端钳制（AdminService/JobAgentService ≤50、KnowledgeController limit≤100、AiTaskService ≤50） | 各 Controller | ✅ 本轮逐个核验 |
| 6 | 前端路由全量懒加载 + manualChunks 三分包（element-plus/markdown/vue-vendor） | router/index.ts、vite.config.ts | ✅ |
| 7 | SSE 连接 Semaphore 20 上限防虚拟线程耗尽；AI 端点双层限流（IP 60/min + 按用户配额） | AiRateLimitFilter、PerUserRateLimiter | ✅ |
| 8 | PWA API 请求 NetworkOnly、HTML 导航 NetworkFirst(3s)、静态资源 precache | vite.config.ts workbox | ✅ v1.96.0 |
| 9 | 外部 HTTP 客户端全部显式超时（RestTemplate 工厂方法，杜绝默认无限等待占用许可） | ResumeImageOcrService、SupabaseStorageService | ✅ |

**关于"100 倍"量级**：项目热点路径的量级提升（如题目汇总从 O(题目数) 内存聚合到 O(分组数) SQL、缓存命中从 0% 到重复出题 100% 命中）在此前版本已实现并有提交记录。性能优化遵循"测量→定位→修复→验证"纪律，在没有新瓶颈证据时做破坏性重构只会引入回归风险——本轮以**验证 + 拒绝臆改**为纪律。

## 二、架构与技术方案论证

**总体判断：架构与技术选型与产品规模匹配，无需要推倒重来的结构性债务。**

- **单体 + Render 免费层 + Cloudflare Pages**：符合零成本约束下的最优解。模块边界清晰（service/job、service/career、service/agent、service/task 各域独立），未来垂直拆分的接缝已经存在。
- **AI 依赖治理**：FallbackChatModel 多节点降级 + 全局并发闸门 + PromptSanitizer + JsonRepairUtil 四件套，是免费额度场景下成熟度很高的方案。已验证的教训（中转站不入生产链路、glm-4.7-flash 仅作降级）均已固化在配置与注释中。
- **任务中心（M1-M3）**：默认关闭的 feature flag + 租约恢复 + 幂等任务键 + 前端同步兜底，回滚路径完整，是异步化改造的正确形态。
- **演进预留**：向量库从 SimpleVectorStore 切 pgvector 的过滤条件（userId metadata）已前置实现；admin 角色走 JWT claims 避免了 schema 变更，迁移成本低。

## 三、本轮发现的问题清单与处置

| # | 问题 | 严重度 | 处置 |
|---|------|--------|------|
| 1 | `frontend/.gitignore` 未忽略 unplugin 生成声明（auto-imports.d.ts / components.d.ts）与 coverage-baseline/，长期污染 git status | 低 | ✅ 已修复（补充忽略规则） |
| 2 | `scripts/_probe.test.mjs` 为一次性探针文件，无 CI/脚本引用，属遗留杂物 | 低 | ✅ 已删除（进回收站可恢复） |
| 3 | `docs/quality-assessment-2026-09-20/screenshots/`（5.7MB PNG）与 `showcase-site/` 长期未跟踪 | 低 | ⏸ 保留现状：属用户产物，是否入库/清理待用户决定 |
| 4 | `docs/调研-阶段六-2026-10-10.md`（竞品调研 v1.1）未入库，存在丢失风险 | 中 | ✅ 本次随审计提交入库 |

**核验后确认"非问题"的项**（避免后续重复审计）：
- AgentController/InterviewController 中 `catch (IOException ignored)` —— SSE 客户端断连的正常路径，属有意设计；
- `PerUserRateLimiter` 的 MAX_KEYS 淘汰策略 —— B-10（v1.96.0）已做双层兜底（evictStale + evictOldest），内存有界；
- `JobApplicationService` 全量 listByUser —— 台账为个人规模数据（百级），board() 为 read-time 计算，无定时任务，量级下全量读取是正确取舍。

## 四、残余已知风险（历史审计已登记，本轮复核确认仍未消除）

1. **忘记密码账号接管**：现有双层限流（IP 50/h + 用户名 5 次锁 15min）是缓解不是根治；邮箱验证属缺失功能范畴。
2. **questionSummary 边缘口径**：`TRIM(userAnswer)<>''` 与 `isBlank` 在纯制表符/全角空格输入上存在极边缘差异（v1.98.0 注释已声明）。
3. **简历向量清理边界**：同一简历按多岗位分析产生多条向量文档时，仅清理表内记录的那条。
4. **Redis fail-open**：Redis 不可用时 token 黑名单失效（fail-open），属免费架构的已接受风险，依赖 Upstash 实例健康监控。

## 五、验证结果

- **线上冒烟（浏览器实测）**：4/4 PASS —— 首页加载无控制台报错、管理员登录成功、/admin 正常渲染（数据总览/岗位管理/用户管理齐全）、/jobs 正常渲染 172 条岗位 9 页分页。
- **测试基线**：后端 mvn test（1700+ 用例）与前端 vitest 全量运行结果见本次提交附带的 CI 记录；本轮代码变更仅涉及 .gitignore 与文档，不影响任何运行时行为。

## 六、本轮变更清单

- `frontend/.gitignore`：补充 auto-imports.d.ts / components.d.ts / coverage-baseline/ 忽略规则
- `docs/quality-audit-2026-12-13.md`：本报告
- `docs/调研-阶段六-2026-10-10.md`：竞品调研文档入库
- 删除 `scripts/_probe.test.mjs`（无引用探针文件）
