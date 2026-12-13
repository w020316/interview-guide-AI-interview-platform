# OfferGo（interview-guide）性能与边界审查 · v1.97.3 → v1.98.0

> 日期：2026-12-13
> 范围：上轮审查（docs/性能与边界审查-OfferGo-v1.96.0-2026-12-12.md）遗留项落地 + 未覆盖模块边界复查
> 方法：逐文件代码审查 + 定向回归 + 全量回归（后端 / 前端）
> 原则：只做可验证的改动；不改变既有交互与设计语言；每个修复都有对应测试或配置锁

---

## 一、结论摘要

| # | 遗留项 / 发现 | 级别 | 处理 |
|---|---|---|---|
| 1 | `questionSummary` 全量加载：知识库「题目汇总」与智能体工具每次调用都加载该用户**全部题目实体**后内存聚合 | P1 性能 | 聚合全部下推数据库（3 条新 JPQL + 复用既有 avg），删除死代码 `listAllQuestionsByUser` 及其唯一依赖的 `findBySessionIdInOrderByCreatedAtDesc` |
| 2 | `/api/todo/today` 同一次聚合里 `applicationService.listByUser` 被调**两次**（FOLLOW_UP 与 PLANNED 各一次） | P2 性能 | `AppsHolder` 共享一次查询，保留「每组独立降级」语义 |
| 3 | 简历删除后向量残留：删除简历时无法清理 `resume` 类型向量文档 | P1 数据留存 | **无需 schema 变更**：入库 docId 本就由「userId+原文+targetJob」哈希确定性派生，而 resume 表恰好存了这三要素 → 删除时反推清理，对存量向量同样生效 |
| 4 | 岗位列表缓存无命中/未命中指标，无法用数据决定 TTL 放大 | P3 可观测性 | `jobs.list.cache.hit/miss` FunctionCounter（对齐 RAG 缓存指标做法），单测实例零开销 |

## 二、各项修复详情

### 2.1 questionSummary 聚合下推（P1）

**现状证据**（`InterviewSessionService#questionSummary`，改动前）：
`listAllQuestionsByUser` 先查用户全部会话、再按 sessionId 全量加载题目实体，随后内存流式聚合。
调用方有两个：知识库 `/api/knowledge/question-summary` 与 `AgentTools`（智能体工具，每轮对话可触发）。
智能体画像早已改用下推版 `questionProfile`（v1.34.1 P3-9），但「题目汇总」一直是漏网的全量路径。

**改动**：
- `InterviewQuestionRepository` 新增 3 条 JPQL：
  - `summaryTopByUserId`：顶层 [total, answered, wrong]，`coalesce(sum(...), 0)` 兜底空用户（sum 无行返回 null 而非 0）；
  - `categorySummaryByUserId` / `difficultySummaryByUserId`：分组 [key, total, answered, wrong, avgScore]，`order by count desc`。
- answered 判定与原内存过滤语义一致（userAnswer 非空且非全空白，`TRIM(q.userAnswer) <> ''`）。
  注：SQL TRIM 只去 ASCII 空格，「回答仅含制表符/全角空格」的极端输入判定可能与 `isBlank` 不同——此类回答几乎不存在，接受差异（已在注释说明）。
- 错题阈值 60 透传参数化；service 侧仅保留「聚合行 → 输出 Map」转换（null-safe、avgScore 四舍五入 1 位、无评分输出 null 不输出 0.0——P1-02 语义不变）。
- 输出 JSON 结构完全不变（前端与 AgentToolsTest 的 mock 契约不受影响）。

**效果**：查询返回行数从 O(题目数) 降为 O(分组数)；题库越大收益越大，智能体每轮触发的重复开销消失。

**测试**：`InterviewSessionServiceTest` 删除 `listAllQuestionsByUser` 2 项（方法已删），重写 `questionSummary` 3 项（含阈值透传契约 verify、null avgScore 回归）。

### 2.2 今日待办台账查询复用（P2）

**现状证据**（`TodoService#today`）：`followUpItems` 与 `plannedItems` 各自调用 `applicationService.listByUser(userId)`，
同一次聚合跑两遍同一条 SQL。

**改动**：新增内部 `AppsHolder`（一次性共享缓存），两组复用同一次查询结果。
刻意保留「每组独立查询+独立降级」语义：holder 未加载时各自执行 loader，第一组查询抛异常时该组降级、
第二组仍重新尝试自己的查询——`partialFailures` 行为与改造前一致。

**测试**：`TodoServiceTest` 新增 `today_sharesSingleListByUserForFollowUpAndPlanned`（verify times(1)，改回双查询立即变红）。

### 2.3 简历删除清理分析向量（P1 数据留存）

**上轮报告原判断**：「向量文档 id 由分析缓存键派生，删除简历时无法反推该 id，需 resume 表加 embedding_doc_id 列（schema 变更）」。

**本轮重新核实后推翻了「必须 schema 变更」的结论**：

- 入库侧（`ResumeAnalysisService#storeResumeEmbedding` L337-341）：`docId = deriveDocId(cacheKey)`；
- `cacheKey = buildCacheKey(userId, resumeText, targetJob)`（确定性：userId + 简历**原文**哈希 + targetJob）；
- 保存侧（`ResumeService#saveResume` L95-102）：`content`（原文原样保存）、`targetJob`、`userId` 三要素全部落库。

因此删除时可用同样输入**确定性反推**同一 docId——零 schema 变更、零 API 变更、对存量向量同样生效。

**改动**：
- `ResumeAnalysisService`：`buildCacheKey` 改 static（纯函数），新增 `deriveDocIdFromAnalysisInput(userId, resumeText, targetJob)`（任一入参 null 返回 null）；
- `ResumeService`：注入 `RagSearchService`，`deleteForUser` 在删除实体后调 `cleanupResumeEmbedding`：
  - 反推 docId → `removeFromVectorStore`；
  - **失败不阻塞删除主流程**（catch-all WARN）：向量只是 RAG 语料，为它让用户重试整个删除得不偿失；
  - content/targetJob 缺失 → 跳过清理并 WARN；
  - 向量清理在事务提交前执行：若事务回滚，重新分析会以同一确定性 ID 先删后加覆盖重建，无一致性问题。

**已知边界**（注释与测试均说明）：同一份简历若曾按**不同** targetJob 分析过，会存在多条向量文档；
删除时只能反推 resume 表记录的那条。多岗位重复分析属少见场景，残留仅对该用户自身 RAG 可见，接受。

**测试**：`ResumeDeleteServiceTest` 新增 3 项（docId 一致性契约——与入库侧同一表达式直接比对、清理失败不阻塞、缺失跳过）。

### 2.4 列表缓存命中指标（P3）

**改动**（`JobAgentService`）：`listCacheHits/misses` AtomicLong + `@Autowired(required=false) MeterRegistry`
+ `@PostConstruct` FunctionCounter 绑定 `jobs.list.cache.hit/miss`（对齐 `RagSearchService#rag.search.cache.*` 做法）。
手工 new 的单测实例 registry 为 null → 不绑定、increment 内部跳过，与「TTL 默认 0 缓存旁路」的既有单测约定一致。

**用途**：管理后台/运维据此决定 `app.jobs.list-cache-ms` 是否可从 30s 放大到 60s（上轮后续建议第 3 条闭环）。

**测试**：`JobAgentServiceTest` 新增 `searchRecordsListCacheHitMissCounters`（TTL 关闭不计数 / miss=1 / hit=1）。

## 三、本轮复查确认无问题的面（避免重复劳动）

- **前端构建层**：路由全部懒加载（router/index.ts 全部 `() => import`）；`read-excel-file` 无静态 import（独立 chunk 39KB 按需加载）；
  `markdown-it + dompurify` 仅被 5 个懒加载视图引用（独立 chunk 101KB+31KB，不阻塞首屏）；
  manualChunks 拆分（element-plus 220KB / vue-vendor 38KB / index 236KB）合理。
- **大列表**：JobsView 服务端分页（pageSize=20），无一次渲染数百条的场景。
- **上轮已确认项**（越权校验、SSRF、AI 缓存隔离、任务中心租约、限流双层）本轮未动，不重复审查。

## 四、仍存在的风险（需产品/架构决策，本轮不修）

| 风险 | 说明 | 现状 |
|---|---|---|
| Render 免费层冷启动 | 实测冷启动 300s+，保活工作流只能缓解 | 平台限制，升级付费实例或迁移常驻容器才能根治 |
| 单实例限流/缓存 | 进程内限流、缓存假设单实例 | 扩容前需迁移 Redis 令牌桶（B-09） |
| 找回密码无邮箱验证 | 账号接管风险根治方案 | 缺失功能范畴 |
| 多岗位分析的向量残留 | 同一简历按不同 targetJob 分析产生多条文档，删除只清理表内记录的那条 | 罕见场景，仅对本人 RAG 可见；如需根治需存 docId 列表（schema 变更） |
| 「性能提升 100 倍」类目标 | 端到端时延的 0.7~1.5s 是 Render 免费层 CPU 节流 + Supabase 跨区 RTT 的固定开销 | 应用层确定性收益已通过缓存/下推/并发化拿到；数量级提升需基础设施升级（付费实例/同区数据库/CDN 边缘），非代码可达成 |

## 五、验证记录

| 项 | 结果 |
|---|---|
| 后端定向回归（4 项修复相关 9 个测试类） | 全绿 |
| 后端全量回归 `mvn test` | ✅ 164 个测试类 / **1772 项，0 失败 0 错误** |
| 前端全量 `npm run coverage` | ✅ 92 个文件 / **1122 项全绿**（首次运行遇 vitest forks worker 启动超时的基础设施抖动，11 个文件未执行即报错；重跑确认与断言无关，与历史记录一致） |
| 前端类型检查 `vue-tsc --noEmit` | ✅ 通过 |
| 前端构建 | ✅ 通过（6.86s） |
| 线上部署与冒烟 | ✅ CI success（3 job 全绿）；前端 bundle 更新，页脚 v1.98.0；`GET /api/info` → **1.98.0**（Render 自动部署，push 后约 15 分钟完成）；`/actuator/health` UP；未带 token 请求 `/api/resume/history` → 401 JSON（语义正确）；浏览器复核：版本弹窗「1.98.0 · 隐私与速度打磨」、日期格式 `2026-12-13 03:40`、深色底色、关闭可用，控制台零报错 |
