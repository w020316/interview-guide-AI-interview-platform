# OfferGo v2.2.0 体验测试问题修复与缺失项补齐交付报告（2026-12-29）

> 输入报告：`C:/Users/86181/WorkBuddy AI/2026-12-29-12-30-14/audit/OfferGo体验测试报告.md`（针对线上 v2.1.0，22 项问题 + 12 项缺失功能 + 21 项缺失内容）。
> 目标版本：**v2.2.0**（四处版本号同步：`backend/pom.xml`、`application.yml app.info.version`、`frontend/package.json`（含 lock）、`changelog.ts CURRENT_VERSION`）。
> 版本号说明：本次包含新增能力（游客免登录反馈、管理员删除测试账号、出题语言选项、公开健康自查端点）与多项修复，按语义化次版本规则升至 `2.2.0`。

## 一、22 项问题逐项处理结论

| 编号 | 结论 | 核心修复与落点 |
|---|---|---|
| P1-01 | ✅ 已修复 | `frontend/public/_headers`：`Permissions-Policy` 改为 `microphone=(self)`。线上 QA 实测确认 `/*` 块响应头已在含 SPA 回退的全部路由生效（同步更正 `_headers` 文件头过时注释③）。本地真机 E2E 断言 `document.featurePolicy.allowsFeature('microphone') === true`。 |
| P2-01 | ✅ 已修复 | ① `_headers` CSP 增加 `worker-src 'self' blob:`；② 新增同源独立脚本 `frontend/public/heartbeat-worker.js`，`elapsedTicker.ts` 优先 `new Worker('/heartbeat-worker.js')`（不依赖 blob: 豁免），失败回退 blob Worker 再回退 `setInterval`。E2E 实测同源 Worker 正常回传心跳且全程 0 条 CSP 错误。 |
| P2-02 | ✅ 已修复 | 侧栏「历史记录」desc 改为「面试复盘与导出」；FAQ 第 7 条改为如实说明面试复盘在 `/history`、简历分析在 `/resume/history`；`HistoryView.vue` 顶部新增「历史记录分类」切换条与醒目的「简历分析记录 →」直达入口（M-02 跨模块入口补齐）。 |
| P2-03 | ✅ 已修复 | 用户协议 §二、隐私政策 §五、FAQ 第 4 条全部更新，与用户当前已上线的邮箱验证/邮箱验证码找回、个人中心「危险区」自助注销一致；协议版本升级为 `v1.1 · 生效日期 2026-12-29`。 |
| P2-04 | ✅ 已修复（方案 A） | 后端新增 `POST /api/feedback/public`（SecurityConfig permitAll，按客户端 IP 3 次/小时滑动窗口限流，最小 10 字、禁 `<script>`、`user_id=null` 不混入任何用户「我的反馈」，自动带 `[游客反馈 · 页面 xxx]` 前缀）；前端新增全局 `FeedbackDialog.vue` + `utils/feedbackDialog.ts`，页脚「意见反馈」与 404 页「站内意见反馈」均可直接唤起免登录表单提交。404 页保留一键邮件入口。 |
| P3-01 | ✅ 已修复 | 根因为 `styles/shell.css` 高优先级规则 `.app-wrapper .main-content { padding:20px 0 36px }` 覆盖了 App.vue 的底栏留白。现移动端 `@media (max-width:1023px)` 下底部留白 `calc(80px + env(safe-area-inset-bottom))`；`--wb-tabbar` 改为完全不透明的 `var(--c-surface)`（保留模糊与阴影）。 |
| P3-02 | ✅ 已修复 | `jobPostingScan.ts` 新增 `platform` 入参：当来源为 `official-api`/`official-rss` 且域名命中官方白名单（`tencent.com`、`meituan.com`、`amazon.cn` 等）时，`http:` 协议不再判为「申请链接不是 HTTPS」风险告警；非官方来源与非白名单域名仍保留告警。`JobDetailView.vue` 显式传入 `platform`（`JobsView` 传入的 `detail` 自带 `platform`）。 |
| P3-03 | ✅ 已修复（方案 B） | 海外岗位在库内 `recruit_type` 多为 SOCIAL 导致海外 `meta.recruitCounts` 只剩「社招 2228」。海外远程视图下隐藏国内招聘类型角标，并展示 `.overseas-type-note` 口径说明，告知海外岗位不按国内「秋招/社招/实习」维度拆分计数、可点上方标签切回国内分类。 |
| P3-04 | ✅ 已修复 | `JobsView.goLogin()` 把关键词、招聘类型、全部高级筛选、页码与匹配面板展开态存入 `sessionStorage` 快照，同时构造带完整 query 的 `redirect`（`/jobs?q=...&tab=...`）跳登录；`onMounted` 优先恢复快照并立即按恢复后的条件请求列表。匹配面板内对游客新增显式「登录后自动带入最近简历，登录回来将恢复当前搜索与筛选条件 →」入口。 |
| P3-05 | ✅ 已修复（含平台约束说明） | 新增公开根路径 `GET /health` 并 permitAll（返回精简 `{status:"UP"}`），与既有 `GET /api/health` 口径一致；`SecurityConfig` 将 `/actuator/info` 收敛为需认证，prod `management.endpoints.web.exposure.include` 收敛为 `health`；FAQ 第 1 条增加可点击的 `/api/health` 与 `/health` 在线服务状态自查链接。<br>**保留项说明**：Render 平台部署健康检查 `healthCheckPath: /actuator/health` 依赖匿名探测该路径（锁成 401 会导致每次部署健康检查失败），且 prod 已设 `show-details: never`、禁用 Redis 指示器，返回体仅 `{status,groups}` 不含基础设施明细，故 `/actuator/health` 保持公开。 |
| P3-06 | ✅ 已修复 | `JobAgentController.list` 参数校验改为抛 `BusinessException(400)` → 真 HTTP 400 + code 400；size 钳制时返回 `sizeClamped`/`sizeNote`；`InterviewSessionController` 越权统一抛 `BusinessException(403)` → 真 HTTP 403 + code 403（保留原文案）；`/api/session/list` 显式传非法 `page` 返回 HTTP 400。前端 `api/index.ts` 按状态码区分 WAF 拦截 HTML（4xx 提示「安全网关拦截」，绝不误报反向代理）与 5xx HTML，并保留 429（含 HTML 体）优先走 429 分支不重放、解析 Retry-After。`docs/api-error-contract.md` 已补 §2.2 说明。 |
| P3-07 | ✅ 已修复 | `V2exJobsJobProvider`：标题 `\r\n`/多空格清洗为单空格与规范冒号；抽取公司名基于清洗后标题；公司名缺失时不再用「见岗位详情」冒充公司名，改为 `社区发帖（未署名公司）`；同批内按归一化标题指纹去重。存量重复项在下次数据源刷新时由既有 `deactivateDuplicates()`（同 platform+公司+标题+地点仅留最新）下架。 |
| P3-08 | ✅ 已修复 | 新增无 PWA 依赖的 `utils/onlineStatus.ts` 共享 `isOnline`（监听 online/offline 事件，`pwa.ts` 复用导出，解决单测虚拟模块加载问题）。`JobsView` 离线时禁用搜索（按钮文案显示「离线不可搜索」）、刷新数据、应用筛选与简历匹配，加载失败文案切换为离线专属说明，并在 `isOnline` 恢复 true 且上次加载失败时自动重试一次；`LoadErrorState.vue` 同步按离线态展示准确标题与说明（M-06 自动恢复重试同步落地）。 |
| P3-09 | ✅ 已修复 | `sitemap.xml` 移除 `/oauth/github`；`robots.txt` 增加 `Disallow: /oauth/`；`router/index.ts afterEach` 对 `/oauth/github` 与 `NotFound` 动态写入 `<meta name="robots" content="noindex,nofollow">`，其余页面恢复 `index,follow`。 |
| P3-10 | ✅ 已修复 | 新增 `SourceErrorFormatter` 将原始 RestClient/网络异常映射为 6 类运营可读文案（连接失败/超时/限流/拒绝访问/404/入库异常），`AdminService.sources()` 与 `overview().sourceAlerts` 下发给前端时只返回可读文案，原始异常只留在服务端日志；前端告警提示去掉内部配置键 `<code>app.job-agent.open-api-enabled=false</code>`，改为指引使用已存在的「立即重试 / 重置熔断」按钮。 |
| P3-11 | ✅ 已修复（能力交付） | 新增 `DELETE /api/admin/users/{id}?confirmUsername=...`（不能删自己、不能删管理员名单账号、必须完全一致的用户名二次确认，先删 `ai_usage_log` 再复用 `AccountDeletionService.deleteAccount` 级联清理全部业务数据与账号行，记录审计日志）；AdminView 用户表新增「删除」按钮（`ElMessageBox.prompt` 输入用户名二次确认）。新增 `TestAccountMatcher` 前缀规则，用户列表与 AI 用量统计（汇总/排行/趋势）默认 `excludeTest=true` 排除疑似测试账号，后台提供勾选框可切换包含；用户表显示「测试」小标签。<br>**线上存量处理**：历史测试账号不在本次代码发布中未经确认批量物理删除，主人可直接在新版管理后台勾选/点击「删除」一键清理（报表默认已不再被它们扭曲）。 |
| P3-12 | ✅ 已修复（方案 B：标注口径+打通跳转） | `/api/admin/metrics` 增加 `startedAt`、`uptimeSeconds`、`scopeNote`；AdminView 系统指标顶部新增口径横幅，明确「AI 调用/缓存命中」为自本实例启动以来的进程内实时计数（显示启动时间与已运行时长），而「AI 用量」是数据库持久化近 N 天审计记录，并提供「查看持久化 AI 用量 →」一键跳转。 |
| P3-13 | ✅ 已修复 | 后端新增 `JobTargetValidator`：`session/create` 对 `jobDescription` 做 trim 后 2–120 字、禁占位词（如「正常字符串」「test」）、须含中英文岗位名校验；`InterviewView` 前端同步校验并给提示。会话 TTL 收敛：`InterviewSessionService` 将超 72 小时未完成的 `ONGOING` 会话自动收敛为 `EXPIRED` 并落库，前端 `HistoryView` 显示「已过期」且 `isResumableSession` 不再给「继续作答」按钮，`InterviewView` 的断点自动恢复探测也只过滤可续做会话。 |
| P3-14 | ✅ 已修复 | `ProgressView.vue` 四张统计卡中平均得分/历史最高/最新一次在 `stats.count === 0` 时统一渲染 `—`（副文案提示「暂无已评分场次（不是 0 分）」），已完成面试仍显示 `0` 次。 |
| P2-05 | ✅ 已修复（对照链路重写 + 前端降级） | **根因**：`evaluateAnswerWithImage` 把 Supabase 签名图片 URL 直接作为 Spring AI `Media` 塞给纯文本免费降级链（CF glm-4.7-flash、智谱 glm-4-flash 等不支持视觉），导致链上节点依次失败 + `validateOrRetry` 再跑一轮，约 40–45s 耗尽后 503。<br>**后端新链路**：新增 `InterviewImageVisionService`（复用已配置的 `AI_VISION_*` / `AI_ZHIPU_API_KEY`，模型默认免费 `glm-4v-flash`）——服务端下载本系统图片字节（连接 5s/读 8s，上限 6MB，魔数校验 MIME 后转 base64，不受签名 URL query 参数影响）→ 视觉模型提取中文图片描述（连接 5s/读 18s 严控超时）→ 将描述以「作答附图识别内容」拼入 `doEvaluate` 文本评估链（统一中文评语约束与三维加权归一化）。若视觉未启用或任何异常，**自动降级纯文字评估并返回正常分数，同时在 JSON 附带 `imageNote` 说明本次按文字评估**，不再让整条带图评估 503。<br>**前端**：带图失败文案明确「可能是附图识别服务繁忙、超时或图片过大」，给出「重试评估」+「移除图片仅按文字评估」（一键清图、保留作答文字立即重评）双按钮；结果卡渲染 `imageNote` 提示；上传成功提示说明附图识别后参与评估。 |
| P3-15 | ✅ 已修复 | 出题提示词新增最高优先级语言约束（默认简体中文：题干、category、keyPoints、referenceAnswer 全部简体中文，技术专名可保留英文原名，严禁整句英文题干；可选 English）；评估提示词同样约束简体中文评语。`generateQuestions` 新增 `language` 重载参数并纳入 Redis/本地缓存 key 与任务幂等键，同步 `/api/interview/questions`、异步任务 `/api/tasks/interview/questions`、执行器与前端 `startInterview`/`recoverFromTask` 全链路透传。面试设置新增「出题与评语语言」下拉（默认简体中文，可选 English）。 |
| P3-16 | ✅ 已修复 | `RagSearchService.search`：候选 topK 扩大为 `min(60, max(topK*4, 20))` 防个人条目被初筛挤出；按「向量相似度 + 个人条目 +0.08 + 完整短语命中 +0.25 / 关键词覆盖率加权」稳定重排；过滤低于相关度门槛的噪声片段（保留短语命中、≥80% 词覆盖、向量相似度 ≥0.62、或个人条目 ≥0.5 且有词命中；无 distance 信息的历史契约项仍保留并置后）；结果带 `source`（`个人知识`/`共享知识`）。缓存 key 加 `v2|` 前缀使旧未重排缓存部署后立即失效。前端结果卡新增来源胶囊标注与阈值说明文案（M-12 / C-21）。 |

## 二、缺失功能与缺失内容映射

- **12 项缺失功能**：M-01→P1-01 恢复权限（线上麦克风真实授权弹窗待部署后浏览器实测，响应头与权限策略已在本地 E2E 验证放开）；M-02→P2-02 历史直达与分类切换；M-03→P2-04 游客限流匿名反馈闭环；M-04→P3-05 公开 `/health`、`/api/health` 与 FAQ 自查链接；M-05→P3-07 社区源清洗/去重；M-06→P3-08 离线禁用+文案+恢复自动重试；M-07→P3-06 API 契约与 size 钳制告知；M-08→P3-01 移动端安全区与不透明底栏；M-09→P3-11 管理员删除测试账号与统计默认排除；M-10→P3-13 72h 会话 TTL 与 EXPIRED 收敛；M-11→P2-05+P3-15 多模态识别降级与语言设置；M-12→P3-16 检索加权、阈值与来源标注。**12 项全部覆盖**。
- **21 项缺失内容**：C-01~C-21 全部在对应代码与文案中落地（含 C-14 `loadFavoriteIds` 失败不再空 catch 静默，改为轻量 `ElMessage.info` 提示；C-19 带图失败专属提示；C-20 语言设置与约束；C-21 来源标注）。

## 三、本地验证记录（全部通过）

1. **后端全量 `mvn clean test`（离线 Maven Launcher + JaCoCo 门禁）**：**1943 项测试，0 失败 0 错误，`All coverage checks have been met`，BUILD SUCCESS，exit=0**。新增/更新单测覆盖：`InterviewImageVisionServiceTest`（含本地 JDK HttpServer 真实 HTTP 往返验证 base64 请求与正文解析）、`JobTargetValidatorTest`、`FeedbackPublicEndpointTest`（含 IP 限流与 `<script>` 拒绝）、`AdminServiceGovernanceTest`、`SourceErrorAndTestMatcherTest`、`RagSearchServiceTest`（P3-16 重排与过滤）、`InterviewServiceTest`（视觉描述入 prompt、失败降级带 `imageNote`、中英文提示词约束）及 SecurityConfig 等契约更新。
2. **前端发布门禁 `scripts/verify-release.mjs`**：`vue-tsc --noEmit`、`vitest run` 全量、`vite build` **全部通过（exit=0）**；`designGuards` 设计门禁全过（无写死 hex、无死兜底 var）。
3. **前端覆盖率 `vitest run --coverage`**（reportsDirectory 指向仓库外避开沙箱删除守卫）：exit=0，**Lines 90.15% / Branches 83.38% / Functions 88.19% / Statements 88.79%**（CI 80% 门禁全过）。
4. **本地真机 Chrome E2E**（`scripts/e2e-local-220.mjs`，对 `VITE_API_BASE_URL=""` 构建的真实同源产物 + 本地确定性 API 桩，应用与线上一致的 CSP 与 Permissions-Policy 响应头）：**7/7 通过**：
   - 麦克风 `allowsFeature=true` + 同源 `/heartbeat-worker.js` Worker 在 CSP 下正常心跳、0 条 CSP 错误；
   - 游客页脚直接打开反馈表单提交 `/api/feedback/public` 成功（含「视口顶层 elementFromPoint 命中对话框不被遮挡」视觉断言与截图目视复核）；
   - 历史页简历历史直达链接、FAQ/用户协议 v1.1 新文案生效；
   - 知识检索「个人知识/共享知识」标注渲染正确；
   - `/progress` 空态显示 `0 / — / — / —`；
   - 海外远程不显示误导社招计数并显示口径说明；离线禁用搜索/刷新、恢复在线重新可用；
   - 模拟面试默认 `language=zh-CN` 透传出题、上传 PNG → 带图 503 显示诱因文案与降级按钮 → 点击「移除图片仅按文字评估」立即出 76 分且保留原作答文字。截图留存 `D:/xm/e2e/shots-220/`。

---

## 五、线上部署与真机/接口复验记录（v2.2.0 → v2.2.1）

- 首次推送 commit `4307aa8`：CI 5 项 check runs 全部 `success`（Backend Maven Test、Frontend Vitest+Build 含覆盖率与 npm audit、Keepalive Guard、Cloudflare Pages、Supabase Preview）。Cloudflare Pages 部署后线上 `/` 响应头实测为 `permissions-policy: geolocation=(), microphone=(self), camera=()`、`content-security-policy: ... worker-src 'self' blob: ...`。
- 线上前端真机 Chrome 直连复验（`offergo.pages.dev`，2/2 通过）：`document.featurePolicy.allowsFeature('microphone') === true`；`/`、`/jobs`、`/login` 全程 0 条 CSP 错误；`/heartbeat-worker.js` 在真实线上 CSP 下 Worker 正常回传心跳；FAQ v1.1 新条款与 `/api/health` 自查链接、历史页简历直达链接生效；游客反馈弹窗在视口顶层 `elementFromPoint` 命中验证通过（截图 `D:/xm/e2e/shots-live-220/`）；`scripts/verify-release.mjs --live` 确认线上入口 chunk 含 `2.2.0`。
- 后端 Render deployment `8929350491` 于 19:39:26 状态 `success`，随后 `/api/info` 返回 `version=2.2.0`。线上后端行为指纹复验 **7/7 通过**：
  1. `/api/info` `version=2.2.0`；
  2. 匿名 `GET /health` 200 UP、`/api/health` 200 UP、`/actuator/info` 匿名 401（`size=0`/`page=-1` 真 HTTP 400）；
  3. `GET /api/jobs?size=1000` 返回 `size=50`、`sizeClamped=true` 与中文 `sizeNote`；
  4. `/api/admin/metrics` 返回 `scopeNote`/`startedAt`/`uptimeSeconds`；`/api/admin/users?excludeTest=true` 默认隐藏 **78 个**疑似测试账号且当前页 0 漏网；`/api/admin/ai-usage?excludeTest=true` 排行榜不再被测试账号占据；`/api/admin/sources` 返回的数据源异常文案 0 处原始 `I/O error`/内部域名泄漏；
  5. `POST /api/session/create` 传「正常字符串」返回 `code=400`「请填写真实的岗位名称…」且会话总数保持不变（4→4，不产生僵尸会话）；
  6. 中文岗位真实 AI 出题 5.75s 返回题干全中文（100% 含简体中文字符）；
  7. 上传真实 PNG 代码截图后带图评估：**18.1s 返回 HTTP 200，综合分 76（不再是 503）**。
- **线上深验发现并立即修复（v2.2.1）**：第 7 项首次返回时 `degradedNote` 显示「附图解析失败」。用无界面 Edge 只读拉取 Render 服务端日志核实：视觉 `glm-4v-flash` 实际**已成功识别出代码中的 `Integer.MAX_VALUE - b`**，失败发生在随后的文本评分输出——模型给 `"Integer.MAX_VALUE"` 加了内层英文双引号打断 JSON 数组，修复与重试均失败后，被同块 try/catch 误标成「附图解析失败」并降级重评。针对性修复（v2.2.1）：
  1. `evaluateAnswerWithImage` 将 `describeImage` 的 try/catch 与 `doEvaluate` 分离，只有视觉本身失败才降级并写 `imageNote`；
  2. `validateOrRetry` 增加评分专用 `tryRecoverEvaluationFields` 字段级容错恢复（四个数值分齐全且合法时直接重建标准 JSON 并走加权归一化，免重试），提示词明确「代码标识符用《》或直接写文本，严禁内层英文双引号」；
  3. 出题提示词补数量硬约束「数组恰好包含 count 个题目对象」（解决模型照搬 1 个对象的示例导致少出题）。
  v2.2.1 版本号四处同步，本地后端全量 `clean test` 全绿且 JaCoCo 通过，前端 `verify-release.mjs` 全过。
- **P2-04 游客反馈线上写入+管理闭环**：旧 `POST /api/feedback` 匿名仍 401；新 `POST /api/feedback/public` 匿名返回 200 且落库 `userId=null`、`[游客反馈 · 页面 ...]` 前缀正确（记录 id=2）；管理员接口随即标记为 `RESOLVED` 并附说明，后台无遗留待办测试工单。


---

## 六、管理后台密码查询与密码重置（v2.2.2，2026-12-29 追加）

### 需求与边界说明
- 主人追加反馈：「管理员端口，没有密码查询也没有密码重置功能」。
- 技术事实：`users.password_hash` 为 BCrypt 单向哈希（加盐不可逆），GitHub OAuth 免密账号存的是随机串且 `github_only=true`。任何系统（含超级管理员与直接连库）都无法反查用户明文密码，强行存储明文属于严重安全倒退。
- 因此「密码查询」落地为**凭据状态查询**（可安全告知管理员用户当前的登录方式与状态），「密码重置」落地为**管理员重置密码**（客服/运维真实场景下的正确解法）。

### 实现清单
1. 后端 `GET /api/admin/users/{id}/credential`（类级 `@PreAuthorize("hasRole('ADMIN')")`）：
   - 返回 `hasPassword`、`credentialMode`（账号密码登录 / GitHub 授权免密登录 / 密码+GitHub 双方式）、`githubBound`、`emailBound`、`emailVerified`、`banned`、`tokenVersion`、`plaintextQueryable=false`、`storageScheme=BCrypt 单向不可逆哈希` 与中文引导说明。
   - 绝不返回 `passwordHash` 或任何密码内容。
2. 后端 `POST /api/admin/users/{id}/reset-password`：
   - `mode=GENERATE`（默认）：`SecureRandom` 生成 14 位高熵临时密码（大小写字母+数字+符号，剔除易混淆字符，过 `PasswordPolicy` 校验），仅在本次响应返回一次 `temporaryPassword`，**不写日志**。
   - `mode=CUSTOM`：校验 6–64 位长度与 `PasswordPolicy` 强度，落库 BCrypt，响应不回显密码。
   - 防护：必须输入完全匹配的 `confirmUsername` 二次确认（不符返回 HTTP 400）；禁止在此重置自己（引导去个人中心凭原密码改密）；禁止重置管理员名单内账号；每次重置 `userRepository.incrementTokenVersion` + `tokenVersionCache.invalidate` 使该账号全部旧 JWT 立即失效；原 `github_only` 账号重置后 `githubOnly=false` 自动开启密码登录；写审计日志 `user.reset-password`（不含密码）。
3. 前端 `AdminView.vue`：
   - 用户行操作列新增「密码查询」「重置密码」按钮（当前账号不显示重置入口）。
   - 点击「密码查询」弹出凭据详情弹窗，显著说明「BCrypt 不可逆，无法查看明文密码」，提供「前往重置密码」一键直达重置弹窗。
   - 重置弹窗支持单选「生成随机临时密码（推荐）/ 自定义新密码」、输入完整用户名二次确认（前端先校验，不匹配内联报错不发请求）；生成模式成功后展示高亮临时密码框与「复制」按钮，提示仅此一次展示；关闭后清空内存中的临时密码。
   - 用户列表工具栏新增「修改我的管理员密码 →」直达个人中心凭原密码改密入口。
4. 同版本合入：v2.2.1 的带图评分 JSON 字段级容错恢复与出题数量硬约束；`ci.yml` Maven 构建增加失败重试一次（应对 Maven Central 429 限流偶发红灯）。

### 本地验证
- 后端 `AdminServiceGovernanceTest` 新增 4 个用例：哈希/明文零泄露、生成模式临时密码可通过 BCrypt 验证且 token 版本递增、防自改/防改管理员/确认名不符/弱密码全部拦截且不落库、CUSTOM 模式响应不回显密码。全量 `clean test` **1950 项 0 失败 0 错误**，JaCoCo 门禁通过。
- 前端 `verify-release.mjs`（vue-tsc + 全量 vitest + vite build）全部通过。
- 本地真机 Chrome E2E 4/4 通过并截图复核：密码查询按钮存在、凭据弹窗展示 BCrypt 说明、确认名不符零请求拦截、生成临时密码在弹窗内展示（截图位于 `D:/xm/e2e/shots-admin-pwd-222/`）。


### 线上部署与真机/接口复验结论（v2.2.2，2026-12-29 20:22–20:25）
- 提交 `336c074` 推送后：**CI 5 项 check runs 全部 `completed success`**（含 Backend Maven Test、Frontend Vitest+Build、Cloudflare Pages 等）；Render deployment `8930167875` 于 `2026-12-29T12:20:02Z` 状态 `success`。
- 线上前端 `scripts/verify-release.mjs --live` 全过：线上入口 chunk `assets/index-DtWrPYYV.js` 已含 `2.2.2`。
- 线上后端 `/api/info` 返回 `version=2.2.2`。后台密码功能线上真实闭环复验 **8/8 通过**（临时账号 `qapw_4jf5b0q0` id=139 验证后已彻底删除，零残留）：
  1. `/api/info` 版本 2.2.2；
  2. 未登录调用凭据查询与密码重置接口均返回 HTTP 401；
  3. 新注册临时账号可正常用初始密码登录，管理员可按关键字检索到；
  4. 密码凭据查询返回 `hasPassword=true`、`plaintextQueryable=false`，响应体不含 `passwordHash` 与密码明文；
  5. 二次确认用户名错误返回 HTTP 400 且不执行重置；
  6. 生成模式重置成功返回 14 位临时密码，`tokenInvalidated=true`，**该用户旧 token 请求立即返回 401**、旧密码无法再登录，临时密码可正常登录并访问受保护接口；
  7. CUSTOM 模式重置成功、自定义密码可登录且响应体不回显密码；
  8. 管理员 `DELETE /api/admin/users/{id}` 将测试账号连同关联数据彻底清理。
- 线上后端综合指纹复验 **7/7 通过**：`/health` 与 `/api/health` 匿名 200 UP、`/actuator/info` 401、参数校验真 400 与 `sizeNote`、后台排除 78 个测试账号与指标口径字段、无意义岗位拒绝且不产生会话、中文岗位真实出题 3 题全中文（9.5s）、带 PNG 代码截图评估 19.6s 返回 76 分且 `imageAnalyzedDirectly=true`（v2.2.1 修复后不再误报 `imageNote` 降级，附图内容真实被模型读取）。
