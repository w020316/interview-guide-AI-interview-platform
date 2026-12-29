# 体验问题修复与版本升级报告（OfferGo v2.0.0 · 2026-12-29）

## 一、版本号与版本更新弹窗重新设计

- **版本号规则**：弃用一路累加到 `1.113.x` 的碎片补丁号，启用标准语义化版本 `2.0.0`（主版本.次版本.修订号）：
  - 主版本：里程碑级体验/架构焕新；次版本：新增完整功能；修订号：问题修复与小优化。
  - 四处版本号同步：`frontend/src/changelog.ts`（`CURRENT_VERSION`）、`frontend/package.json`、`backend/src/main/resources/application.yml`（`app.info.version`）、`backend/pom.xml`。
- **弹窗交互重做（`ChangelogDialog.vue`）**：
  - 里程碑头部卡 + 版本标签 + 导语 + 「新增功能 / 体验优化 / 问题修复」实时分类统计胶囊；
  - 显式双 Tab「本次更新 / 历史版本（N）」（替代隐藏 `<details>`），历史版本区顶部展示版本号规则说明；
  - 「不再提醒此版本」勾选态高亮卡片 + 「已勾选 / 未勾选」状态徽标 + 常驻反馈说明文字；
    勾选后持久化到 `interview_guide_skipped_version`，`decideChangelogAction` 对该版本既不自动弹窗也不亮未读红点，重新打开弹窗时如实回显勾选状态；取消勾选并关闭即恢复默认提醒规则。

## 二、问题清单（25 项）修复对照

### P0 / P1
1. **未登录公开页误判「登录已过期」**：根因为 `utils/publicRoutes.ts` 把 `/jobs` 列为受保护（`router` 与 `SecurityConfig` 均公开），导致 `sessionGuard` 在页面聚焦/可见时把无 token 访客跳 `/login?expired=1`。修复：对齐公开清单；`sessionGuard` 将「无 token」与「持有失效 token」分流为 `login-required`（不带 `expired=1`）与 `expired`；`api` 请求/401 拦截器在公开页绝不整页跳登录；登录页增加「未登录访问受保护页」与「登录已过期」双文案区分。已补单测与真实 Chrome 复测（整页直达 `/jobs`、`/jobs/999999` + focus/visibilitychange 均停留原页）。
2. **未登录收藏提示错误且不引导登录**：岗位卡片、详情页、题目收藏按钮在 `!isLoggedIn()` 时直接弹「请先登录」确认框（一键去登录并带 `redirect` 回原页），不请求收藏接口；拦截器匿名 401 文案统一为「请先登录后再使用该功能」，不再透传「登录已过期或未登录」。
3. **`/jobs/:id` 触发无谓 `/api/jobs/favorite` 401**：`loadFavoriteState` 增加 `isLoggedIn()` 前置短路。
4. **找回密码假成功**：后端新增公开 `GET /api/auth/mail-capability`；`/forgot-password-code` 在邮件未配置（503）、用户不存在（404）、未绑邮箱（400）、邮箱未验证（400）、封禁（403）时返回真实错误，彻底移除 `a***@***` 假成功；60 秒冷却返回 `cooldown:true`，前端明确提示「请查收最近一封邮件，未重新发送」。前端找回页顶部展示「邮件服务暂未开启」前置说明并默认落到「备用方式」，发码结果二次校验 `sent && 非占位掩码` 才显示成功。
5. **8 页面 12 处空提交静默**：新增 `utils/formFeedback.ts` 统一必填/长度/邮箱校验与「内联常驻错误 + toast」双通道函数 `showFormError`；统一移除按钮上因空值导致的 `:disabled`（仅提交中禁用），并给日历表单加 `novalidate` 使自定义反馈真正执行。12 处全部覆盖（另修通知识别确认、邮箱发码、清空按钮挤占发送按钮等相邻问题）。
6. **新增后列表不刷新**：日历保存成功先用返回实体本地落位 + 自动聚焦到该日程所在日期与月份，再后台静默重拉（重拉失败也不抹掉新数据、不误报「保存失败」）；投递看板新增记录先插入本地列表头部再走静默 `load(true)`，不再整页骨架屏闪烁。
7. **简历匹配推荐提示先于数据**：预填期间展示行内加载状态并禁用「开始匹配」；`matchResume` 赋值后 `await nextTick()` 确认 DOM 落位再提示成功；未登录直接给出「手动粘贴或登录后自动带入」说明，不发匿名 401 请求。
8. **503 误导为输入问题**：根因为 Render 代理层 503（`x-render-routing: hibernate-wake-error`）不带 CORS 头，浏览器只能报裸 `Network Error`，落入 `isNetworkLayerFailure` 分支拼出「特殊符号被拦截」。现网络层文案只陈述网络/唤醒/网关波动，删除一切甩锅输入的措辞；`isColdStartError` 兼容识别 `x-render-routing`/`hibernate-wake-error`；后端业务 JSON `message` 同步写入 `error.message`（AI 任务中心不再出现英文 axios 报错）。

### P2
- **未完成面试提示残留**：进入续做即清缓存候选，结束面试 `resetSession` 重新从 `/api/session/list` 拉取真实未完成列表。
- **复盘「本次作答 1 · 历史已答 1」重复计数**：`newN = 当前已评数 - min(历史已答数, 当前已评数)`、`historyN` 互不重叠，报告抬头附口径说明与悬停解释。
- **AI 助手会话列表需刷新**：后端 `AgentService` 改为**先 `saveMessages`（含 bump `updatedAt`）再推 `done`**；前端 `meta` 到达时本地即时插入/置顶会话，结束后立即拉取 + 1.5s 补拉精炼标题，列表请求 `cache: 'no-store'`；发送按钮常驻，不再被「清空显示」替换。
- **高级筛选**：草稿态（`draft*`）与生效态分离，提供「应用筛选 / 重置筛选 / 已生效条件胶囊（可单个移除）」，未应用时明示「已修改、尚未生效」，点击顶部搜索同步应用草稿。
- **列表弹窗与 `/jobs/:id` 能力不一致**：独立详情页补齐地图搜索（三家底图）、内容体检（`JobPostingScanBlock`）、数据来源说明与申请入口诊断（协议白名单/社区原帖/无直达链接分类说明）；弹窗补收藏按钮。
- **0 处量化 vs QPS 500→3000**：`QUANT_RE` 扩充 `QPS/TPS/IOPS/DAU/PV/UV` 等单位，`METRIC_LEAD_RE` 支持「指标名在前数字在后」（如 `QPS 500→3000`）并与原匹配区间去重；页面补充量化规则与 AI 语义识别口径差异说明。
- **知识库检索层状态误报与假空结果**：`RagSearchService.search` 异常不再吞掉返回 `"[]"`，改抛 503 `BusinessException`；健康判定优先依据真实检索成功/失败时间戳（不再把一次导入失败或播种历史失败当检索不可用），embedding 阴性探测缓存缩至 20s；删除向量条目时同步清 `searchCache`（修复删除后还能搜出 10 分钟的问题）；前端检索失败保留上次成功结果并给「重试检索」与离线说明。
- **375px 溢出**：`/jobs` 分页允许换行、移动端隐藏「首页/末页」并收紧按钮内边距、恢复左右留白；`/applications` 渠道表容器 `max-width/min-width` 收敛 + 单元格不换行 + 横向滑动提示。真实 Chrome 375px 实测两页 `scrollWidth ≤ 375`。
- **分类标签断行**：根因是 `workspace.css` 全局 `.filter-chips/.tab-switch button { flex:1 1 92px; white-space:normal }`，已在 JobsView 与 KnowledgeView 用更高优先级覆盖为整粒胶囊换行（`white-space:nowrap; flex:0 0 auto`）。
- **收藏空态**：「我的收藏」空态改为心形图标 + 完整标点文案；未登录时展示「登录后查看收藏」引导卡片。
- **版本弹窗无选中态**：见第一节。
- **通知按钮 title 等**：铃铛、汉堡菜单、弹窗关闭按钮补齐中文 `title`；移动端抽屉新增「站内通知 / 我的任务 / 帮助中心 FAQ / 版本更新」显式入口组。

## 三、缺失功能（9 项）与缺失内容（12 项）补齐说明

- **统一表单校验机制**：`utils/formFeedback.ts`（含 6 项单测）在 8 个页面统一落地，12 处必填/格式文案齐备。
- **高级筛选闭环**：草稿/生效/摘要/重置/应用全部落地。
- **知识库条目管理与降级**：后端新增 `GET /api/knowledge/my-items`、`PUT /{docId}` 编辑（支持本人 SimpleVectorStore 与 pgvector 双路径归属校验）、`POST /batch-delete`、`PUT /category/rename`；前端新增「我的条目」Tab（分类筛选、分类重命名、编辑弹窗、批量选择删除）与检索页批选；检索降级有重试按钮、保留上次结果、导入页如实说明向量化失败风险。
- **投递导入与识别**：CSV 模板一键下载（走 `toCsv` 自带 BOM 与防公式注入）+ 字段/状态取值规范说明（与后端 `STATUS_ALIASES` 对齐）；通知识别格式示例与一键填入示例；漏斗与渠道表「—」含义说明。
- **简历分析 ↔ 模板编辑器**：`extractResumeAdvice` 提取建议清单，`ResumeView`「带入建议到模板编辑器」写入 sessionStorage 并跳转 `/resume/studio?advice=1`，编辑器自动打开对应简历/新建编辑态并展示可打勾建议对照面板与一键填充已有简历正文；模板下拉改为确认切换（内容保留确认、取消回写原生 select 值、切换后提示已保留内容）。
- **模拟面试暂停保存退出**：新增「暂停并稍后继续」按钮（未提交草稿先确认），保留云端已评进度并返回设置页置顶该场「继续作答」入口。
- **通知真实产生**：修复投递回执链接 `/board` → `/applications`；定时任务改为每小时扫描 + `Asia/Shanghai` 时区 + refId 去重（避免 Render JVM 默认 UTC 与每日单分钟扫描漏报）；新增日程落库后即时触发一次 48h 窗口提醒扫描；个人中心新增「发送一条测试通知」「立即检查提醒」按钮（含免打扰/总开关关闭的具体原因解释），发出后即时触发右上角铃铛刷新未读。
- **注销二次验证**：改为页面内二次验证面板，必须同时输入登录密码 + 完整用户名（区分大小写）才发起删除请求，后端校验保留不变。
- **自持 Key 测试连接**：支持不保存直接测试当前表单 Key/BaseURL/模型（Key 留空复用已存），后端返回中文错误归因（401/403/404/429/超时/连接失败），并补齐此前漏定义的 `.note-error` / `.note-success` 样式类，测试过程与结果均有内联状态条 + toast 双反馈。
- **OAuth 异常区分与绑定修复**：`OAuthExchangeException` 增加 `OAuthFailReason` 与 `hint()`，`GlobalExceptionHandler` 在 `data` 返回 `{reason, hint}`；回调页先处理 `?error=access_denied`（取消授权）再区分 state 过期/无效/账号冲突/授权码失效，提供「重新尝试 GitHub 登录 / 账号密码登录 / 邮件直达客服」；同时修复 GitHub 绑定回跳误走登录接口导致 `state 无效` 的缺陷（按 state 匹配调 `/github/bind`）。
- **404 / OAuth 客服直达**：两页均提供带页面/原因上下文的 `mailto:` 直达链接与站内反馈入口。

## 四、验证记录

- 前端：`node scripts/verify-release.mjs`（`vue-tsc --noEmit`、全量 `vitest run` 含 `designGuards` / `changelog` 门禁、`vite build`）**全部通过**。
- 后端：全量 `mvn clean test`（含 JaCoCo 0.80 行覆盖率门禁与 `ApplicationContextSmokeTest`）**Tests run: 1919, Failures: 0, Errors: 0 — BUILD SUCCESS**；新增 6 个测试类 + 多处用例扩充。
- 真实 Chrome E2E（Playwright 驱动本机 Chrome，Vite + API 路由桩）：11 组端到端断言全过（含匿名整页访问/聚焦不误跳、零匿名收藏 401、详情页四能力、收藏登录引导、375px 双页宽度、高级筛选闭环、版本弹窗勾选持久化、找回密码无假掩码、日历写后即时更新、三处空提交反馈）。
