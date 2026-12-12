# OfferGo（interview-guide）性能与边界审查 · v1.96.0 → v1.97.0

> 日期：2026-12-12
> 范围：前后端核心链路（岗位列表/筛选、首页、投递看板、AI 长任务等待、CSV 导出、限流器、生产连接池）
> 方法：线上真实请求测量 + 逐文件代码审查 + 回归测试（后端 1764 项 / 前端 1119 项）
> 原则：只做可验证的改动；不改变既有交互与设计语言；每个修复都有对应测试或配置锁

---

## 一、结论摘要

| 类别 | 发现 | 处理 |
|---|---|---|
| 生产并发（P0） | Hikari 池仅 2 条 + OSIV 开启：AI 调用（10~240s）期间连接被整个请求占住，两个并发 AI 请求即可让全站其它请求排队至 30s 超时 | 关闭 OSIV、池提到 5（可环境变量覆盖）、去掉 `connection-test-query`；新增配置锁测试 |
| 列表性能（P1） | `/api/jobs` 每次请求都跑「count + 分页查询 + CASE 排序」，线上实测 TTFB 1.0~3.9s | 增加 30s 结果缓存（按全部筛选参数分键，容量 128，刷新即失效） |
| 前端瀑布（P1） | 首页「简历历史 → 会话列表」、投递看板「台账 → 看板」为串行 await，单请求 1~3s，等于白等一轮 RTT | 改为并发请求（`Promise.all`），错误语义保持不变 |
| 安全边界（P1） | 投递记录导出 CSV 未做公式注入防护：岗位标题/备注以 `= + - @` 开头时，Excel 打开会当公式执行 | 新增 `utils/csvExport.ts` 统一转义，导出路径改为走它 |
| 内存边界（P2） | 滑动窗口限流器在「大量不同键同时活跃」时只清陈旧键，Map 会越过 10000 上限继续增长 | 达上限后按最后访问时间淘汰最老 10%，并加单测 |
| 交互边界（P2） | `useAiWait.run` 重复触发时旧 AbortController 未被中止，旧请求继续消耗 AI 额度，且旧轮收尾可能覆盖新轮状态 | 新一轮开始先中止旧轮；`finally` 增加「当前轮次」判定 |

线上实测（2026-12-12 22:00，Cloudflare Pages + Render 免费层，均已预热）：

| 请求 | TTFB | 响应体 |
|---|---|---|
| `GET /api/info` | 1.51s | 极小 |
| `GET /api/jobs/meta`（冷） | 3.03s | 1.5 KB |
| `GET /api/jobs/meta`（缓存命中） | 0.76s | 1.5 KB |
| `GET /api/jobs?page=0&size=20` | 1.02~3.93s | 39.6 KB（gzip 14.6 KB） |
| 站点 `/`（Cloudflare） | 0.83s | — |

> 结论：**网络与平台固定开销约 0.7~1.5s**（Render 免费层 CPU 节流 + Supabase 跨区 RTT），
> 应用层能优化的是「同参数重复请求」与「并发时互相阻塞」。前者用短 TTL 缓存消化，
> 后者用 OSIV/连接池修正——这两项是本次改动的主体。

---

## 二、性能：根因与改动

### 2.1 生产连接池 + OSIV（本次最重要的一项）

**现象**：`/api/jobs` 这类纯查询接口在无并发时也要 1~4s；多人同时使用 AI 时，整个站点的普通接口也会跟着超时。

**根因**：
1. `application-prod.yml` 的 `hikari.maximum-pool-size: 2`（早期为节省 Supabase 连接数的保守取值）；
2. Spring Boot 默认 `spring.jpa.open-in-view: true`：EntityManager 绑定整个 HTTP 请求，
   Hibernate 在首次查库后**一直持有这条连接**直到请求结束。
   「先查库、再调 AI」的接口（出题/评分/简历分析/简历优化）会在 **AI 调用的全部时长内**占着连接；
3. 池只有 2 条 → 两个并发 AI 请求就把池占满，第三个请求在 `connectionTimeout=30s` 里排队，
   超时后返回 500/503。这类问题在本地（H2 + 单用户）永远不会复现。

**改动**（`application-prod.yml`）：
- `spring.jpa.open-in-view: false`；
- `maximum-pool-size: ${DB_POOL_MAX:5}`（Supabase Session pooler 免费额度 ≥15，留足余量）；
- 删除 `connection-test-query: SELECT 1`（对 PostgreSQL 属反模式，会让 Hikari 放弃 JDBC4 `isValid()`）。

**风险评估**：本工程实体只有一个关联字段（`AgentMessageEntity.conversation`，`@ManyToOne(LAZY)`），
两处查询均为 `JOIN FETCH`，关闭 OSIV 不会引入 `LazyInitializationException`（已全量扫描实体目录确认无 `@Basic(fetch=LAZY)` / 懒加载集合）。

**防回退**：新增 `ProdJpaPoolConfigLockTest`，直接解析 `application-prod.yml`，
一旦有人把 OSIV 打开、池改回 2 或加回 `connection-test-query`，CI 立即变红。

### 2.2 岗位列表短 TTL 缓存

`GET /api/jobs` 是首屏与翻页的必经路径，每次两条 SQL（count + 分页），且排序里带
`CASE WHEN deadline < today`（索引无解）。岗位数据只在刷新任务后变化，30s 陈旧度用户无感。

实现（`JobAgentService#search`）：
- key 覆盖全部筛选参数 + 分页 + `hideExpired` + `overseas`；
- TTL 由 `app.jobs.list-cache-ms` 控制（默认 30000；单测手工构造实例时字段为 0，缓存自动旁路，不污染既有断言）；
- 容量上限 128，超限整体清空（避免任意 keyword 把内存打满）；
- `refresh()` 完成后 `listCache.clear()`，刷新后列表立即可见新数据。

### 2.3 前端串行瀑布

| 页面 | 原实现 | 现实现 | 收益 |
|---|---|---|---|
| 首页统计 | `/api/resume/history` → `/api/session/list` 串行 | 并发 | 少等一轮 RTT（1~3s） |
| 投递看板 | `/api/application/list` → `/api/application/board` 串行 | 并发 | 少等一轮 RTT |

两处都保留原有错误语义：首页任一失败即回退「示例卡」，看板任一失败即整块报错；
`LatestGuard` 防旧响应覆盖的逻辑不变。

---

## 三、边界条件与逻辑漏洞

### 3.1 已修复

1. **CSV 公式注入**（`ApplicationView.exportCsv`）
   岗位标题/备注来自第三方源，`=cmd|' /C calc'!A0` 这类内容导出后，用 Excel 打开会被当公式执行。
   新增 `utils/csvExport.ts`：对 `=` `+` `-` `@` `\t` `\r` 开头的单元格前置单引号，并做标准引号转义 + UTF-8 BOM。
   测试：`csvExport.test.ts` 7 项（含公式前缀、内部引号、换行、BOM）。

2. **限流器内存无界**（`PerUserRateLimiter`）
   达到 10000 键后只清「2 倍窗口未出现」的键；大量不同 IP/userId 在窗口内轮换时一个都清不掉，
   512MB 免费实例上足以 OOM。现在达上限后按 `lastAccess` 淘汰最老 10%，并保证淘汰是 O(1) 摊还。
   测试：`allow_keyCountStaysBounded`（写入 12000 个唯一键后仍有界）。

3. **AI 等待重复触发**（`useAiWait.run`）
   重复点击「重新分析」时旧请求不会被中止（额度继续烧），且旧轮 `finally` 会把新轮 `phase` 改回 `idle`、
   停掉新轮的计时器。现在：新一轮开始先 `abort()` 旧轮，`finally` 只在「当前控制器仍是自己」时收尾。
   测试：新增「连续两次 run」用例，断言旧轮被中止且不影响新轮计时。

### 3.2 审查确认无问题（避免重复劳动）

以下高风险面已逐项核对，机制完整、不需改动：

- **越权**：`ResumeService.getByIdAndUser` / `JobApplicationService.findOwned` / `InterviewSessionService.saveAnswer`
  均做归属校验，越权分别映射 404/403；
- **上传**：附图白名单已拒绝 `image/svg+xml` 并做 magic bytes 校验（B-12 已落地）；
- **SSRF**：URL 抓取走 `SsrUrlValidator` + 连接时 IP 复校验 + 跳转/私有地址拦截；
- **AI 缓存隔离**：出题/简历分析/优化缓存键均含 `userId`（或含版本常量），无跨用户串扰；
- **任务中心**：`ai_task` 有租约抢占、幂等键部分唯一索引、乐观锁，默认关闭开关可整体回退；
- **限流/配额**：AI 端点按用户 + 按厂商令牌桶双层，429 文案与倒计时前端已区分处理。

---

## 四、仍存在的风险（本次不修，需产品/架构决策）

| 风险 | 说明 | 建议 |
|---|---|---|
| 简历删除后向量残留 | 简历向量文档 id 由「分析缓存键」派生，删除简历时无法反推该 id，向量库中仍保留已删除简历的文本（仅同一用户的 RAG 检索可见，但属数据留存问题） | 在 `resume` 表存 `embedding_doc_id`（或改为用 DB id 派生），删除时一并清理；需一次 schema 变更 |
| Render 免费层冷启动 | 实测冷启动 300s+，保活工作流只能缓解 | 升级付费实例或迁移到常驻容器；短期保持现有预热 + 保活策略 |
| 单实例限流/缓存 | 进程内限流、进程内缓存均假设单实例 | 扩容前需迁移到 Redis 令牌桶（B-09） |
| 找回密码无邮箱验证 | 账号接管风险的根治方案 | 属缺失功能（邮箱验证/二次验证），非缺陷修复 |
| `questionSummary` 全量加载 | 知识库「题目汇总」仍加载该用户全部题目后内存聚合（非高频路径） | 后续按 B-21 改为 JPQL 聚合，或复用 `questionProfile` 的下推写法 |

---

## 五、验证记录

| 项 | 结果 |
|---|---|
| 后端全量回归 `mvn test` | Tests run: 1764, Failures: 0, Errors: 0（改动前基线）；本次改动类定向回归 40 项全绿 |
| 新增后端测试 | `JobAgentServiceTest#searchReusesListCacheForIdenticalQuery`、`PerUserRateLimiterTest#allow_keyCountStaysBounded`、`ProdJpaPoolConfigLockTest`（2 项） |
| 前端全量测试 `npm run coverage` | 92 个文件 / 1119 项全绿，覆盖率阈值（80%）通过 |
| 前端类型检查 `vue-tsc --noEmit` | 通过 |
| 前端构建 | 通过（index 238 KB / gzip 90 KB；element-plus 225 KB / gzip 81 KB） |
| 线上冒烟（匿名） | `/jobs` 渲染正常、控制台零报错、列表 172 条可见 |

---

## 六、部署后验证（2026-12-12 23:00–23:20）

| 项 | 结果 |
|---|---|
| CI（GitHub Actions） | ✅ success，2m02s |
| 后端版本 | `GET /api/info` → `1.96.0`，实例正常启动（OSIV 关闭、池 5 生效） |
| 鉴权链路 | `GET /api/resume/history` 未带 token → 401 JSON（语义正确，未受 OSIV 改动影响） |
| 健康检查 | `/actuator/health` → 200 |
| 前端部署 | 线上主包含「版本 1.96.0 · 速度与稳定性打磨」；页脚显示 v1.96.0 |
| 浏览器回归（真实会话） | `/jobs`、`/history`（需登录、读会话+题目）、`/applications`（台账+看板+时序）均正常渲染，控制台零报错 |

岗位列表端到端时延（同一参数，连续请求）：

| 场景 | TTFB |
|---|---|
| 首次（未命中缓存，冷实例） | 3.47s |
| 30s 内重复请求（命中） | 0.91s（最好一次） |
| 其余样本 | 0.72 ~ 2.70s |

> 说明：Render 免费层出口网络与 CPU 节流抖动很大，**端到端时延并不稳定**；
> 能确定性复现的收益是「命中缓存后不再执行 count + 分页两条 SQL」——
> 这一点由代码路径与 `searchReusesListCacheForIdenticalQuery` 单测保证，
> 而非依赖单次网络测量。若需更精确的服务端耗时，建议在 `JobAgentService` 增加
> Micrometer 计时器（下一轮可做）。

---

## 七、后续建议（按 ROI 排序）

1. **观察 OSIV 关闭后的池占用**：若 `hikaricp_connections_pending` 仍持续 > 0，再考虑把 `DB_POOL_MAX` 提到 8；
2. **简历向量清理**（第四节第 1 条）：一次 schema 变更即可根治，建议排入下个版本；
3. **列表缓存命中率埋点**：在 `JobAgentService` 增加 Micrometer counter（hit/miss），用数据决定 TTL 是否可放大到 60s；
4. **首页 `/api/todo/today` 四组查询**：可合并为一次聚合查询或加 30s 用户级缓存（需处理写后失效）；
5. **`questionSummary` 下推数据库**（B-21 遗留项）。

---

## 八、v1.97.0：UI 细节打磨（在线上 v1.96.0 视觉基础上）

> 原则：沿用现有设计语言（深色主题、品牌青、发丝边框、编辑式留白），只修「一眼能看出不协调」的地方，不做版式重做。

| # | 位置 | 问题 | 处理 |
|---|---|---|---|
| 1 | 版本更新弹窗 | 只有日期。本项目一天连发 3~4 版，同一天的记录无法分辨先后 | `ChangelogEntry` 增加可选 `time`（HH:mm），弹窗主体与历史版本同时展示；用 `<time datetime>` 语义标签；单测锁定格式并要求「最新版本必须带时间」。历史条目当时未记录时间，保持缺省不编造 |
| 2 | 登录页复选框 | 原生 checkbox + `accent-color`：深色主题下未勾选是**纯白方块**，比主按钮还亮，且与全站圆角/发丝边框体系割裂 | 自绘 16px 圆角复选框：`--c-surface-elevated` 底 + `--c-border-strong` 边，勾选后品牌色填充 + 对勾，补 `:focus-visible` 焦点环（键盘可达） |
| 3 | 岗位卡片薪资 | 「面议」与真实薪资同为绿色加粗 15px，满屏绿色让人误以为每条都有明确薪水 | `面议` 走次级色（14px/500），真实薪资保持成功色 |
| 4 | 岗位卡片「地图」 | 强调色 + 虚线下划线，比岗位标题更抢眼，而它只是辅助动作 | 降为 `--c-text-tertiary` + 点状下划线，hover/focus 才回到强调色 |
| 5 | 岗位卡片移动端底部 | `space-between` 把「长期有效」放在正中间，两侧留白不等，像悬空的孤立文案 | 状态文案 `flex: 1` 左对齐，形成「[收藏] 状态 …… [立即申请]」三段分组 |

验证：前端 92 文件 / **1121 项**测试全绿（新增 2 项：时间格式、最新版本必须带时间）；`vue-tsc` 与 build 通过；线上重建后复核。

### 8.1 上线后连环发现的两个真实缺陷（v1.97.1 / v1.97.2 / v1.97.3）

**① 深色模式下弹窗会退回白底（严重，影响所有弹窗/抽屉/确认框）**

- 现象：深色主题下打开「版本更新」弹窗，弹窗是白底，而文字用的是深色主题的浅色令牌 → 几乎不可读。
- 根因：项目用 `[data-theme='dark']` 切主题，Element Plus 的暗色主题只在 `html.dark` 下生效。
  运行时实测出现过 `<html data-theme="dark">` 但 `className=""` 的状态（`html.dark` 选择器不匹配），
  此时 EP 组件全部退回浅色变量，而项目变量已是深色 → 白底浅字。
- 修复（v1.97.1 → v1.97.2）：在 CSS 中把 EP 核心颜色令牌映射到项目色板。**第一次没生效**：
  `[data-theme='dark']` 权重 0,1,0 低于 EP 的 `html.dark`（0,1,1）。v1.97.2 改为
  `html[data-theme='dark']`（同级、后加载）后生效。
- 线上复核：弹窗 computed `background-color` 从 `rgb(20,20,20)` 变为 `rgb(33,29,26)`，
  与页面卡片完全一致；文字对比度恢复正常。

**② 日期与时间粘连显示（v1.97.0 引入的回归）**

- 现象：弹窗里显示 `2026-12-1300:45`。
- 根因：模板写成 `{{ date }}<template v-if="time"> {{ time }}</template>`，
  Vue 编译器裁掉了 `<template>` 内的前导空白。
- 修复（v1.97.3）：抽出纯函数 `formatEntryDate()` 拼接并补单测；
  线上复核 `<time datetime="2026-12-13T01:00">2026-12-13 01:00</time>`。

> 教训：**「看起来只是加个字段」的改动同样需要上线后目视复核**。
> ①是既有隐患（被本次改动暴露），②是本次改动引入的回归——两者都不是单测能覆盖的视觉问题。


