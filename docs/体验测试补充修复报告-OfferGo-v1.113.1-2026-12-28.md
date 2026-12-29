# 体验测试补充修复报告 · OfferGo v1.113.1（2026-12-28）

> 承接《OfferGo 全站体验测试报告》与 v1.113.0 修复，本轮处理上一轮未纳入的 **M-01 / M-02 / M-04 / M-05 / M-06 / M-08** 及基础设施根因评估。
> 验证：后端 `mvn test` 1881 项通过（含 JaCoCo 80% 门槛）；前端 `vitest run` 1147 项通过、`vue-tsc --noEmit` 通过、`npm run build` 通过。

---

## 一、逐项处理结果

### M-01 管理后台写操作未实测
- **隔离环境回归**：新增 `AdminWriteOperationsTest`，在 Mockito/H2 语义下覆盖禁用/解禁用户（含「不能禁用自己」守卫）、下架/恢复/删除岗位（含 404）、手动刷新（含并发刷新拦截）、来源重置、清理已下线来源。
- **二次确认与审计**：批量清理已下线来源有二次确认弹窗（v1.113.0 已有）；`AdminController` 新增 `audit(...)`，对所有管理端写操作记录 `adminId + action + target` INFO 审计日志。
- **边界**：生产环境的禁用/解禁、删除、清理等真实写操作仍未执行，避免改动线上业务数据。

### M-02 模拟面试下游全链路未跑通
- 新增 `InterviewDownstreamFlowTest`，隔离回归「建会话 → 保存题目 → 作答与评分落库 → 结束会话 → 导出 / 错题本 / 成长画像 → 批量删除」与越权防护。
- 配合 v1.113.0 的出题任务 120s 硬超时与进度回写，出题恢复后下游数据契约已有保障；真实 AI 端到端（含 SSE 提示、追问、分享卡片、PDF）列入 `docs/AI子功能回归清单-OfferGo-v1.113.1-2026-12-28.md`。

### M-04 GitHub OAuth 账号绑定/解绑与授权撤销
- 用户实体新增 `github_only` 列（存量默认 false），`SchemaInitializer` 与 `schema.sql` 同步增量 DDL。
- 新增接口：
  - `GET /api/me/identity`：邮箱验证态、GitHub 绑定态、OAuth-only 标记；
  - `GET /api/me/oauth/github/bind-url`：签发与当前 userId 绑定的一次性 state；
  - `POST /api/auth/oauth/github/bind`：校验登录态 + state + code 后绑定，拒绝绑定已被他人占用的 GitHub 账号；
  - `DELETE /api/me/oauth/github`：解绑；OAuth-only 账号需先设置密码；
  - `POST /api/me/password/set`：OAuth-only 账号凭已验证邮箱验证码设置首组密码。
- 个人中心新增「第三方账号绑定」区块（绑定/解绑/设置密码/撤销授权提示）。

### M-05 邮箱验证与账号身份信息维护
- 用户实体新增 `email_verified` 列（存量默认 false）；GitHub 已验证主邮箱自动标记已验证。
- 新增 `POST /api/me/email/code`（发送 6 位验证码，同账号 5 次/小时、60s 重发冷却）、`POST /api/me/email/verify`（核验并绑定/验证邮箱，冲突返回 409）。
- 加固 `POST /api/auth/reset-password` 备用方式：**已验证邮箱且邮件服务可用时，必须校验邮箱验证码**，杜绝「仅凭用户名 + 注册邮箱 + 新密码」直接改密；邮件未配置时保留旧备用链路并在 UI 明示。
- 个人中心新增「邮箱验证」区块；登录页更新备用方式说明。

### M-06 投递/收藏截止提醒的触达与配置
- 新建 `notification_pref` 表与 `NotificationPreferenceEntity` / `NotificationPreferenceService`，提供 `GET/PUT /api/me/notification-preferences`。
- `NotificationService` 新增每日 09:10 扫描收藏岗位截止日期的定时任务：按用户偏好（总开关、截止提醒开关、提前 1–30 天、免打扰时段）生成 `DEADLINE_REMINDER` 站内通知，以 `deadline-{favoriteId}-{date}` 判重；通知写入统一受偏好约束。
- 个人中心新增「通知偏好」区块（通知类型开关、提前天数、免打扰起止小时）。

### M-08 部分 AI 子功能未实测
- 输出 `docs/AI子功能回归清单-OfferGo-v1.113.1-2026-12-28.md`：逐项列出简历、JD、投递、职业、谈薪、知识库、智能体的入口、接口、本次覆盖状态与通过标准，供后续分批实测勾选。

### 基础设施根因（Render 免费层休眠 / Cloudflare 网关限流）
- 核查线上保活 Worker `https://render-keepalive.1181264839.workers.dev/` 运行正常（每 5 分钟准点 ping，实测返回 `ok:true, status:200`），GitHub Actions 兜底每 5 分钟 ping（窗外跳过）。
- 报告中的 `503 hibernate-wake-error` 属 Render 免费层偶发唤醒失败，Cloudflare 429 属网关级频率限制；v1.113.0 已通过前端指数退避、停止等待、统一文案与 429 退避缓解，**无法在免费层彻底根治**。
- 彻底根治方案（需账号/付费操作）：Render 升级常驻实例，或在 Cloudflare 侧配置自定义速率规则 / 部署带重试的保活 Worker 新版（`scripts/keepalive-worker.mjs`）。

---

## 二、版本与部署

- 版本同步：backend `pom.xml`、`application.yml`、frontend `package.json`、`package-lock.json`、`changelog.ts` 均为 **1.113.1**。
- 数据库增量 DDL：`users.email_verified`、`users.github_only`、`notification_pref` 表，已同时写入 `SchemaInitializer`（PostgreSQL 启动执行）与 `schema.sql`（新库）。
- 部署：推送 `main` 触发 Render 自动部署与 Cloudflare Pages 构建；验证 `/api/info` 返回 `1.113.1`。

---

## 三、v1.113.2 追加修复（22:20）：AI 免费档额度耗尽误判

**线上证据**：Render 应用日志显示 `Agnes agnes-3.0-flash` 返回
`429 {"error":{"code":"rate_limit_exceeded","message":"You have used up today's text quota and are now limited to 1 request every 5 minutes. Try again after ..."}}`，
但被 `AiResponseDiagnosticInterceptor` 打为 ERROR「配置类故障（需人工处理）」，且 `FallbackChatModel`
仅识别旧文案 `rate limit for free users`，误判为 `ACCOUNT_RATE_LIMIT` 触发 1s/2s 退避重试，叠加放大了 AI 等待耗时（与 P1-03 互相印证）。

**修复**：
- `FallbackChatModel` 扩展额度耗尽识别标记（`rate_limit_exceeded` / `used up today's text quota` / `limited to 1 request every`），命中即判 `QUOTA_EXHAUSTED` 并立即冷却降级，不做无效重试；
- `AiResponseDiagnosticInterceptor` 对 429 临时额度限制改记 WARN「已自动降级」，不再误报 ERROR 配置故障；同时补充 `invalid api key` 配置故障特征；
- `app.ai.rate-limit.quota-cooldown-seconds` 默认 60 → 300 秒，与 Agnes「每 5 分钟限 1 次」口径一致。

## 四、v1.113.3 追加修复（22:45）：AI 长请求 60s 连接中断

**线上证据**：v1.113.2 部署后，用临时测试账号实测 `POST /api/job/analyze`（即便仅 20 字 JD）
连续两次在 **60–62s 被 Cloudflare 边缘代理断开**（`schannel: server closed abruptly`），
而 `/api/resume/analyze` 在 28s 成功。根因是 AI 降级链单节点读超时 240s、无限定总预算，
慢节点挂起时后端仍在空转，已越过网关 ~60s 空闲窗口。

**修复**：
- `app.ai.read-timeout-seconds` 默认 240 → **40s**（可经 `AI_READ_TIMEOUT_SECONDS` 覆盖）；
- `app.ai.guard-acquire-timeout-seconds` 默认 30 → **15s**；
- `FallbackChatModel` 新增整条降级链总预算 `app.ai.chain-timeout-seconds` 默认 **45s**，超时立即停止尝试后续节点并返回可读 503；
- 新增 `chainDeadlineStopsFurtherNodes` 回归测试；后端 1883 项测试通过。

## 五、v1.113.4 追加修复（23:05）：AI 预算与 Cloudflare 60s 窗口对齐

**线上证据**：v1.113.3 日志确认「AI 降级链总耗时已超过 45s，停止尝试后续节点」生效，但
`guard-acquire-timeout(15s) + chain-timeout(45s) = 60s` 仍恰好顶到 Cloudflare 边缘 60s 断连窗口，
客户端再次收到 TLS 重置。

**修复**：闸门排队 15→**10s**、单节点读超时 40→**25s**、降级链总预算 45→**30s**，
总上限 **≤40s**，留出 20s 余量确保响应在网关窗口内返回（成功或可读 503）。

## 六、v1.113.5 追加修复（23:45）：降级链节点顺序、SDK 隐式重试与硬总预算根因修复

**线上证据**（v1.113.4 部署完成后实测）：
- `POST /api/job/analyze` 耗时 **52.57s** 后返回 HTTP 503 `AI 服务暂时不可用`（23:20/23:21 两次实测亦同为 503）——虽然已不再触发网关 60s TLS 断连，但 AI 实质全不可用。
- 本地用同一批 key 直连上游逐项探测（不打印密钥）：
  - `Agnes agnes-3.0-flash`：免费档当日文本额度耗尽返回 429（限 1 次/5 分钟）；
  - `NVIDIA nvidia/nemotron-3.5-bolt-e4b`：`/v1/models` 能列出但推理**持续读超时（>35s 无响应）**，账号下多个其它 NVIDIA 模型返回 404 `Not found for account`；
  - `智谱 glm-4.7-flash`（关闭思考）与 `glm-4-flash-250414`：**均正常返回内容**（`glm-4-flash-250414` 实测 4.24s 返回 `OK`）。

**代码根因（三处叠加）**：
1. `AiRestClients` 给官方 OpenAI SDK 配了 `maxRetries(1)`（`DEFAULT_NODE_MAX_ATTEMPTS=2`，且只读 JVM `-D` 属性）→ 慢节点一次 25s 读超时会被 SDK 静默重试成 **~50s**；
2. `FallbackChatModel` 的 `chain-timeout-seconds` 只在**相邻节点之间**判断，从不中断正在执行的慢调用 → NVIDIA 一个节点吃掉 ~50s 后，链预算（30s）早已耗尽，后面的健康智谱节点被 `break` 直接跳过；
3. 链顺序原为 Agnes → NVIDIA → 智谱，慢 NVIDIA 排在可用智谱前面；失败摘要变量 `lastDetail` 每次循环覆盖，日志声称「失败摘要」实际只保留最后一个节点的错误。

**修复**：
- `AiRestClients`：节点层默认 `DEFAULT_NODE_MAX_ATTEMPTS=1`（SDK `maxRetries(0)`，重试统一收归 `FallbackChatModel`），支持环境变量 `APP_AI_NODE_MAX_ATTEMPTS` 覆盖；
- `FallbackChatModel`：节点调用放入守护线程池，通过 `Future.get(超时)` **硬执行剩余链预算与单节点预算**（新增 `app.ai.node-budget-seconds` 默认 18s），超时立即 `cancel(true)` 换下一节点；限流退避前检查剩余预算是否够睡；汇总并输出**全部节点**的失败摘要（写入异常 cause 供诊断，用户仍看到干净的 503 文案）；同步与流式节点默认零重试后也不影响 SSE token 持续输出；
- `application.yml`：降级链顺序调整为 **Agnes → zhipu-quality → zhipu-lastresort → nvidia-fallback**（智谱两个已验证可用节点前置，NVIDIA 降为跨厂商末位保险），单节点读超时 25→20s，单节点预算 18s、链总预算 30s、闸门排队 10s → 最坏总等待 **≤40s**。

**验证**：后端全量 1886 项测试通过（含新增「慢节点按 1s 预算切断后降级成功」「全链挂起在 1s 链预算内收敛 503」「SDK 默认零重试」3 项用例与 JaCoCo 门禁）；前端 vitest 1147 通过、vue-tsc 与 vite build 通过。线上 M-08 真实 AI 子功能回归在部署生效后按清单执行并回填。

## 七、v1.113.6 追加修复（00:20）：M-08 真实 AI 子功能回归发现项收敛

**回归进展（v1.113.5 线上实测）**：
- 降级链修复立竿见影：`/api/job/analyze` 9.7s 200、`/api/job/gap` 19s、`/api/job/letter` 8.3s、面试出题（同步 + 任务中心异步 `taskId:34 SUCCEEDED`）/评分/追问/SSE 实时提示（129 token，0 error）、投递 tailor、故事提取/质检/追问、谈薪、知识库检索/导入/RAG 问答、智能体 SSE 与会话增删查全部真实通过。
- 新暴露 3 个子功能级缺陷：
  1. **简历分析间歇性 503「结果格式异常」**：直连智谱 `glm-4-flash-250414` 复现原文为「完整 JSON 后再跟多余 `]}` 残尾」，而 `JsonRepairUtil` 默认 Jackson `readTree` 忽略尾随数据（`FAIL_ON_TRAILING_TOKENS` 未开启），把带残尾串判为合法原样透传；另有模型把 `score` 输出成带引号数字。
  2. **`career/plan` 36.5s 后 503**：直连实测该提示词在 `glm-4-flash-250414` 生成 ~750–950 token 需 **~26s**，而 v1.113.5 单节点预算 18s / 读超时 20s 在模型出包前将其掐断；`glm-4.7-flash` 同期高频 429 1305 快速失败，剩余链预算落到 NVIDIA 也无法完成。
  3. **`career/mine` 200 空壳假成功**：模型输出解析失败时 `repairOrFallback` 直接返回 `positioning:""`、全空数组的兜底串，前端展示空白面板且无错误提示。

**修复**：
- 智谱 `zhipu-quality`、`zhipu-lastresort` 节点新增 `response-json: true`，在请求体下发 `response_format:{"type":"json_object"}`（与 `thinking:disabled` 合并到 `extraBody` 下发；本地 JSON mode 实测 4/4 严格合法）。`AiProviderProperties.Provider` 新增 `responseJson` 字段。
- `JsonRepairUtil` 开启 `FAIL_ON_TRAILING_TOKENS`：带残尾串不再误判为合法，统一进入 `extractJsonBody` 平衡括号切片修复。
- `ResumeAnalysisService`：新增 `normalizeScoreFields` 把 `"75"` 形式的字符串分数归一化为数值后再校验；重试调用若抛真实上游 `BusinessException` 则原样抛出，不再误报为「格式异常」。
- `CareerProfileService`：新增核心字段契约校验（`mine` 要求 `positioning` 非空且 `assets` 非空数组；`plan` 要求 `whyFit` 非空且 `thirtyDayPlan` 非空数组），失败重试一次，仍失败抛明确 503，删除空壳兜底常量。
- 超时预算平衡长生成与网关窗口：闸门排队 10→**8s**、单节点读超时 20→**32s**、单节点预算 18→**30s**、链硬预算 30→**40s**（最坏总等待 **≤48s**，距 Cloudflare 60s 窗口留 12s 余量）。

**运维观察（非本次代码缺陷）**：00:04 左右线上短暂返回空体 503（`x-render-routing: hibernate-wake-error`）并伴随边缘 Cloudflare 429 挑战。核查保活 Worker 返回 `skipped:true, reason:"outside warm window", cstHour:0`——保活窗口刻意配置为 **07:00–24:00 CST**（控制 Render 免费层 750 小时/月额度，避免超额暂停全部免费服务），零点后停止主动 ping。实例在低频温和探测约 2.5 分钟后于 00:07:59 自行恢复 200。密集探测边缘 503 会触发 Cloudflare 429 挑战页，复验须控制频率（≥15–20s 间隔）。

## 八、v1.113.7 追加修复（00:38）：故事库解析空结果不再假成功

**线上证据**：v1.113.6 复验中，`story/extract` 与 `story/check` 在上一轮已完整通过的情况下，复测偶发返回 `{"stories":[]}`（18.1s）与 `{"items":[],"overallScore":0,"suggestion":"质检结果解析失败，请重试"}`（HTTP 200 占位串）。根因同 `CareerProfileService`：非空文本解析失败或模型直接返回裸数组时，`repairOrFallback` 静默回退空结构，且质检占位串会被控制器写入 `checkResult` 覆盖最近一次真实快照。

**修复**：`StoryBankService` 三个方法统一走 `repairValidateOrRetry`：裸 JSON 数组自动包装进目标键（`stories`/`items`/`followups`）→ 校验非空数组 → 失败重试一次 → 仍失败抛明确 503（保留上游原生 BusinessException 文案），删除三个占位兜底常量。

**v1.113.6 线上复验结果**：`career/mine` 17.09s 返回真实定位 + 3 条资产；`career/plan` 29.22s 返回完整 whyFit（189 字）+ 4 周计划；`resume/analyze` 16.87s 返回合法评分 JSON；PDF 上传 12.17s、截图 OCR 14.68s、文档自动填充 11s、导出体检（10 套模板/创建/编辑/export-check 200）、智能体 SSE + 会话历史读取/删除均通过。

## 九、v1.113.8 接入长期免费高速 AI 池（2026-12-29 11:16）：Cloudflare Workers AI GLM-4.7-Flash

**选型原则**：排除一次性体验金/试用金（Cerebras 已改绑卡 $5/30 天、百炼/火山赠金限时、GitHub Models 已关停、Mistral 免费档 API 政策变更），选用**配额每日重置、免绑卡**的真·长期免费层。

**接入方案（Cloudflare Workers AI，复用现有 Cloudflare 账号）**：
- 新建**最小权限、永不过期**的专用 API Token（仅 Workers AI Read/Write，仅绑定当前账号），密钥只存 Render 环境变量 `AI_CF_API_KEY`（已用 `Save only` 预置，不进 Git）；本地备份在仓库外 `D:/xm/secrets/cf-workers-ai-token.txt`。
- 模型 `@cf/zai-org/glm-4.7-flash`（131K 上下文、零数据留存、支持 JSON mode）：
  - **关思考参数差异**：Cloudflare 实测忽略智谱的 `thinking:{type:"disabled"}`（会输出 reasoning 并吃光 max_tokens），必须传 **`chat_template_kwargs:{enable_thinking:false}`**（实测 `reasoning=None`）。为此新增节点级通用配置 `extra-body`（`AiProviderProperties.extraBody` → `AiConfig` 合并进 `OpenAiChatOptions.extraBody`），YAML 用方括号 `"[chat_template_kwargs]"` 保留下划线键名。
  - **插入位置**：`agnes-primary` 之后、智谱两节点之前（Agnes 免费额度耗尽冷却期 0ms 跳过 → CF 主力承接）；`api-key` 未配置的环境自动跳过本节点。
- **真实多轮压测（直连 CF OpenAI 兼容端点）**：短 JSON 0.78s、JD 分析 **1.50s/1.55s**（JSON 全合法）、简历分析 **2.87s/3.42s**（JSON 全合法，单次实测仅 **7.29 Neurons**）；SSE 流式 2.16s 出完 67 个 content token + `[DONE]`。职业 4 周计划长 JSON 14.3s/29.8s 也有超时（共享免费池排队所致），因此仍需保留后续智谱节点兜底而非单靠一家。
- **额度预算**：免费 **10,000 Neurons/天**（UTC 00:00 = 北京时间 08:00 重置，Workers Free 超额硬停不扣费）；短中请求单次 4–8 Neurons，理论每天可承接上千次短中调用。

**测试**：新增 `customExtraBodyReachesRequestBody`（验证 HTTP 请求体含 `chat_template_kwargs` 与 `response_format`）与 `applicationYmlBindsCfNodeExtraBodyWithUnderscoreKey`（真实加载 `application.yml` 用 Binder 绑定验证下划线键名与布尔 false 不丢），连同全量回归与 JaCoCo 门禁执行。

### v1.113.8 → v1.113.9 线上验证与修正（11:52）
- **v1.113.8 部署上线验证通过**：CI `success`、线上 `/api/info` = `1.113.8`；Render 应用日志确认用户请求与定时任务在 Agnes 额度冷却跳过后均真实命中 **`已降级到第 2 顺位模型 cf-glm-flash/@cf/zai-org/glm-4.7-flash`**，3 笔线上 `/api/job/analyze` 全部 200 返回合法结构化 JSON。
- **线上日志新暴露的全局 JSON mode 副作用**：节点级 `response-json: true` 强制 `response_format=json_object` 会把**非对象请求扭成对象或产生异常**——定时 `JobClassifyService` 要求顶层 JSON 数组，在 CF 上收到对象返回导致 `AI 分类返回非 JSON 数组` 退回规则分类；同理共享节点若承接 Markdown（简历优化/求职信）或纯文本追问也会被格式约束污染。另外直连 CF 对照实验证实：不传 `response_format` 时 GLM 偶发在 `finish=stop` 下丢失数组末尾 `]`。
- **v1.113.9 修正**：撤掉链节点上的全局 `response-json: true`（保留 `response-json` 配置能力供专用场景使用，不在多用途共享节点强开），保留 CF 节点 `chat_template_kwargs.enable_thinking=false` 关思考；`JsonRepairUtil` 新增第 9 步 `closeUnbalancedBrackets`（字符串感知的栈式括号补齐，只追加闭合符、不删除已有字符、平衡输入不变），自动修复缺末尾 `]` 的数组，配合既有围栏剥离与对象契约重试同时保护数组/对象/Markdown 输出。

**v1.113.9 最终线上验收结论（2026-12-29 12:05，全部通过）**：
- 部署：Render Deploys 显示 **`main cff95c4 Live`**，`/api/info` = `1.113.9`，`/actuator/health` = `UP`，前端产物含 `1.113.9`；CI 运行 `completed/success`。
- 线上真实指纹验证：① `POST /api/job/letter` 实测 **4.28s 返回 HTTP 200**，正文为纯正求职信自由文本（「尊敬的招聘负责人…」开头，`starts_with_json_brace=False`），证明撤掉全局 `json_object` 后落到 CF 节点的非 JSON 请求不再被扭格式；② `POST /api/resume/analyze` 200 返回多维度评分 JSON；③ Render 应用日志在 12:00–12:02 持续记录 Agnes 冷却跳过 → `已降级到第 2 顺位模型 cf-glm-flash/@cf/zai-org/glm-4.7-flash`，且这些批次调用**不再出现 `JobClassifyService` 的 `非 JSON 数组` WARN**（撤掉全局 JSON mode 后 CF 数组解析恢复正常，仅极个别截断由括号补齐兜底）。
- 临时用于 CDP 自动化操作 CF / Render 控制台的后台 Edge 调试实例（端口 9604，后台会话窗口对用户屏幕不可见）已在验收完成后全部关闭。
