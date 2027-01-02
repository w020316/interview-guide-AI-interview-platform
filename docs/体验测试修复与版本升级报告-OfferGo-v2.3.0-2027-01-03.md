# OfferGo v2.3.0 全站体验测试修复与版本升级报告

- 日期：2027-01-03
- 基线：v2.2.8（commit `c2ac0a9`）
- 输入：`D:\xm\e2e\audit_20270102\OfferGo_全站体验测试报告.html`（20 个问题 + 10 项缺失功能 + 11 项缺失内容）
- 版本：**v2.3.0**（次版本号：包含缺失功能补齐；前端 `2.3.0` / 后端 `pom.xml 2.3.0` / `changelog.ts CURRENT_VERSION`）

---

## 一、总体结论

| 维度 | 处理情况 |
| --- | --- |
| 20 个问题（Q01–Q20） | 全部有代码或文案处理（Q01 的 Render 平台休眠属外部机制，已从「报错风暴」治理为「统一状态横幅 + 自动探测恢复」） |
| 10 项缺失功能（M01–M10） | 9 项已实现；M01/M02 邮件能力代码已就绪但**线上需配置邮件渠道凭据才能启用**（本次补充环境变量文档与全站状态一致性，未伪造「已开启」） |
| 11 项缺失内容（C01–C11） | 全部落地为代码 / 文案 / 文档规则（见第四节规范与各条说明） |

---

## 二、问题清单（Q01–Q20）逐条处理

### P0

**Q01 后端实例休眠唤醒失败（503 hibernate-wake-error 持续 3–4 分钟）**
- 根因：Render 免费层 15 分钟无请求即休眠，唤醒期边缘节点返回 503（`x-render-routing: hibernate-wake-error`）；此前前端把每个并发请求的失败各自弹 toast，形成满屏报错。
- 处理：
  - `api/index.ts` 识别冷启动信号（502/503/504 非业务 JSON / HTML / 超时）后**立即**进入全局降级态（`utils/networkStatus.ts`）；
  - 新增 `components/ServiceDegradedBanner.vue`：顶部常驻一条横幅显示「后端服务正在唤醒」+ 已等待秒数，复用 `backendWake.ensureAwake()` 单飞探测，恢复后切换为「服务已恢复 · 重新加载页面」；
  - 探测成功/任一正常响应即 `reportNetworkSuccess()` 解除降级；
  - 期间不再产生重复 toast（Q02 治理）。
- 说明：唤醒本身由 Render 平台决定，本版本把「不可用 3–4 分钟」的体感从「满屏报错、无法操作」变为「一条状态横幅 + 自动恢复」。

**Q02 全局网络错误 toast 不去重、重复堆叠遮挡页面**
- 处理：新增 `utils/toastGovernor.ts`，在 `main.ts` 挂载前包装 `ElMessage.error / warning`：
  - 同一文案 3.5 秒窗口内只展示一次（复用在存句柄）；
  - 同屏最多 3 条，超出时先关闭最早一条；
  - 字符串入参归一化为 `{ message, grouping: true }`，并挂 `onClose` 同步释放名额；
  - 透传原 `close()` 能力，不改变调用方签名。
- 验证：`utils/toastGovernor.test.ts`（6 条并发只弹 1 条、同屏上限 3 条等 7 个用例）。

### P1

**Q03 并发请求触发 429、且文案掩盖真实限流原因**
- 处理：
  - `utils/requestQueue.ts` 并发闸门：同时在途最多 4 个请求（首屏 6–9 个接口不再瞬间齐发），`api/index.ts` 请求拦截器获取名额、响应/错误拦截器幂等释放；
  - 429 文案追加等待信息：`（已限流：约 N 秒后可重试，请勿连续点击）`（无 `Retry-After` 头时提示暂停 15 秒）；
  - 429 立即进入全局降级态（`kind=limit`），横幅展示倒计时并给出「约 N 秒后可重试」的禁用态按钮，倒计时结束自动探测，**不自动重试**（符合契约禁止重试要求）；
  - 503 与 429 文案彻底区分：503 → 唤醒进度；429 → 限流倒计时。
- 验证：`utils/requestQueue.test.ts`、`utils/networkStatus.test.ts`、`api/index.test.ts`（429 分支断言更新为含等待秒数）。

**Q04 校验/网络提示跨状态、跨模块残留**
- `/profile`：`pwdError` 随输入即清（deep watch）、点击「提交反馈」/「修改密码」互清对方错误提示；`fbNote` 在错误状态下输入即清（不改写成功提示）。
- `/interview`：「请填写目标岗位」等目标岗位校验改为**输入框下方内联错误**（`jobError`，输入即清），不再弹 3 秒 toast；「已收藏标记暂未加载成功」由全局 info toast 改为收藏按钮旁的常驻 `收藏状态暂未同步 · 重试`。
- `/job`：JD 长度校验改为内联提示条（输入即清），不再与其它动作叠加产生两条重复 toast；链接导入失败只保留常驻错误卡（含重试与手动粘贴出口），不再同时弹 toast。
- 治理规则：见第四节 C03。

**Q05 目标岗位占位词校验失效（输入「测试」可发起 AI 出题）**
- 处理：
  - 新增 `utils/jobTitle.ts`：`validateJobTitle()` 统一校验空值、2–120 字、占位/测试词整串清单（测试、测试岗位、正常字符串、字符串、测试字符串、aaa、xxx、123、asdf、placeholder、岗位…，去空白+小写归一化，**不误伤「测试工程师」**）、单字符重复、纯数字/符号、整段 JD 粘贴；
  - `InterviewView.startInterview` 接入该校验并写入 `jobError` 内联提示；输入框说明补「不要填『测试』『aaa』『正常字符串』等占位词」与正例；
  - 后端 `JobTargetValidator` 同步补全占位词清单与单字符重复拦截（`validateTopicError` / `validateError` 兜底），并补单测。
- 验证：`utils/jobTitle.test.ts`、`JobTargetValidatorTest.placeholderWordsCovered`。

### P2

**Q06 个人中心「最近活动」在已有记录时显示空态**
- 根因：统计接口请求失败/无缓存时 `stats=null`，模板落入空态分支显示「暂无活动记录」。
- 处理：`ProfileView` 最近活动区分四种状态 —— 加载中 / 加载失败（含 `重新加载`）/ 已有数据但列表为空（判定为「暂未同步」+ `刷新活动`）/ 真正为空态；`statsError` 分支不再伪装成「没有活动」。

**Q07 首页「今日任务」登录前后语义不一致**
- 处理：`WorkspaceHome` 标题小字按来源显示 `待办提醒 · …` 或 `推荐准备清单 · …`；`checklistNote` 按三种场景切换：
  - 未登录：推荐准备清单，仅存本机；
  - 已登录且有服务端待办：来源为投递/日程提醒，勾选只是自我提醒，**不会改变投递状态或面试进度**；
  - 已登录且无待办：推荐准备清单，勾选同步到账号。

**Q08 岗位卡片「地图」与学历/标签混排**
- 处理：`MapOpenLink` 紧凑态由纯文本「地图」改为带定位图标 + 外链箭头的「查看地图」描边小按钮（`--radius-full` 胶囊），`title/aria-label` 注明「（外部网站，新窗口打开）」；移动端保留 48px 触控高度。更新 `MapOpenLink.test.ts`。

**Q09 链接导入失败未说明仅支持 Ashby/Greenhouse、无重试入口**
- 处理：`JobAnalysisView` 导入失败卡增加：常驻原因 + 「若链接不是 Ashby / Greenhouse 托管的公开岗位页…请改用下方输入框手动粘贴 JD」说明 + 「重新导入」（保留已输入链接）+ 「改为手动粘贴 JD」（聚焦输入框）；去掉会重复的 toast 通道。

**Q10 电鸭社区数据源拉取失败未恢复、缺可执行诊断**
- 处理：数据源表「立即重试」按钮对**任意拉取失败的源**开放（此前仅熔断/隔离/自动停用才显示）；`healthText` 显示连续失败次数与冷却倒计时；`noteText` 展示最近错误摘要；总览告警补充影响范围（该源岗位停止更新、存量仍可检索、不影响登录/AI/投递）与升级路径（查错误摘要 → 联系源站 → 停用并记录）。

**Q11 AI 用量榜纯数字用户名 / 反馈按钮文案不一致**
- 处理：
  - 后端 `AdminService.resolveUsername`：查不到账号时返回 `已注销用户 #<id>`（非数字则 `匿名用户 #<id>`）；前端兜底同样处理并弱化样式；排行榜标题下加口径说明；
  - 反馈页「标记处理中」仅在 `status === 'OPEN'` 时展示（处理中/已解决不再出现同语义按钮）。

**Q12 线上残留大量自动化测试数据**
- 处理：
  - 反馈页新增「清理测试反馈」：先调用 `POST /api/admin/feedback/purge-test {apply:false}` 预览命中条数与样例，二次确认后再 `apply:true` 永久删除（仅删除含「测试反馈 / 自动化测试 / 自动验收 / 体验测试 / 请忽略 / @example.com」等特征的记录，真实反馈不受影响），操作写入审计；
  - 用户页新增「清理疑似测试账号」：同样先预览数量与前 5 个用户名样例，确认后逐个复用既有 `deleteUserByAdmin`（不能删自己/管理员），返回成功/失败计数；
  - 规范见第四节 C08。

**Q13 通知中心为测试通知且缺少已读/清理入口**
- 处理：通知面板每条新增「已读」「删除」独立操作，头部新增「清空」（带确认说明）。后端新增 `DELETE /api/notifications/{id}`（归属校验防 IDOR）与 `DELETE /api/notifications`（清空本人全部）。

**Q14 后台 AI 用量 / 反馈加载偏长、无自动重试**
- 处理：新增 `utils/autoRetry.ts`（`withAutoRetry` + `describeRetryFailure`）；AI 用量与反馈列表统一 `timeout: 15s` + 自动重试 1 次：
  - 加载中显示已等待秒数，重试中显示「响应较慢，正在自动重试…」；
  - 失败归因区分「超过 15 秒未返回（后端可能唤醒/查询慢）」与「触发限流（已停止自动重试）」；
  - 反馈页新增失败态与重试按钮（此前失败只弹 toast 并落空态）。

**Q15 编辑器打开文档 2–3 秒无 loading**
- 处理：`ResumeStudioView` 新增 `openingDocId` 状态：点击文档卡片立刻显示「正在打开文档…」旋转指示、卡片半透明、`aria-busy`，期间屏蔽重复点击；请求结束（含失败）释放。

**Q16 僵尸「进行中」会话与已过期会话并存**
- 处理：`HistoryView` 识别超过 48 小时未续答的进行中会话：
  - 顶部提示条「有 N 场『进行中』的面试已超过 48 小时未续答（最早 X 天前）…」+「选中这些陈旧会话」（进入批量模式并勾选，可直接删除/导出）；
  - 每条会话展示「已 N 天未续答」徽标；保留「继续作答」入口。

### P3

**Q17 FAQ「忘记密码」与邮件关闭状态矛盾** → 见 C05/C06。
**Q18 用户协议 / 通知偏好仍按邮件已启用描述** → 见 C06。
**Q19 `/tasks` 重定向 / 已登录访问 `/login` 无提示**
- `/tasks`：改为回到工作台并自动打开「我的任务」抽屉（`App.vue` 监听 `?openTasks=1`，打开后清掉一次性参数；未登录先引导登录并回跳 `/tasks`）。
- `/login`（及 `/register`、`/forgot-password`）：已登录访问时提示「你已登录，已返回工作台；如需切换账号，请在右上角头像菜单选择『切换账号』」后再回首页。
**Q20 空简历导出 PDF 仅顶部 toast**
- 处理：`ResumePdfDialog` 新增 `empty` 属性：空简历时弹窗内展示常驻提示「简历还是空的：请先填写姓名、经历等内容再导出」并禁用「生成并下载」按钮；父视图传入 `isDocEmpty(doc)`。补单测。

---

## 三、缺失功能（M01–M10）处理

| 编号 | 功能 | 状态 | 实现说明 |
| --- | --- | --- | --- |
| M01 | 邮件服务与邮箱验证码找回 | **代码/文案就绪，待运维开凭据** | `MailService` 已支持 QQ SMTP / Resend 双渠道；`/api/auth/mail-capability` 如实返回 `enabled:false` 时：找回密码默认落「备用方式」并常驻说明「邮件服务暂未开启…账号未绑定邮箱/忘记用户名请邮件联系管理员线下代设」；注册页邮箱字段标注「建议填写，用于找回密码」并说明不填后果；`.env.example` 补齐 `QQ_SMTP_*` / `RESEND_API_KEY` 配置说明。**线上启用仅需在 Render 配置任一渠道凭据（本次未伪造开启）** |
| M02 | 邮件通知通道 | **同上** | 邮件扇出代码（日程/截止提醒）已在；未配置时个人中心「通知偏好」明确写「当前邮件服务未配置：仅站内通知可用，邮件提醒无法发送」，不再承诺邮件同步 |
| M03 | 全局降级视图 + 统一自动重试 / 草稿队列 | 已完成 | `ServiceDegradedBanner` 统一降级视图（wake/limit/network/error 四类）+ 自动探测恢复；`requestQueue` 限流并发；`autoRetry` 只读请求自动重试；`utils/draftStash.ts` 草稿自动暂存（已接入意见反馈表单：输入即存、提交成功清除、进入自动恢复） |
| M04 | 通知「全部已读 / 清空 / 单条已读」 | 已完成 | 通知面板逐条「已读 / 删除」+ 头部「全部已读 / 清空」；后端新增单条删除与清空接口 |
| M05 | 简历分析结果页直接导出评分报告 PDF | 已完成 | 新增 `utils/analysisReportDoc.ts` 将总分/维度评分与建议/优势/改进映射为报告文档（无评分维度写「未评分」，不编造 0），复用服务端 `POST /api/resume/export/pdf` 生成文字层 PDF；结果页新增「导出评分报告 PDF」按钮，文件名 `简历分析报告-<岗位>-<日期>.pdf` |
| M06 | 官方申请 → 投递看板自动回填 | 已完成 | 新增 `utils/applyTracking.ts`：登录用户点击「立即申请/前往官方申请」时（不阻断外链新窗口打开）幂等调用 `/api/application/draft` 建档，若仍为「待投递」则调用 `/{id}/confirm` 推进为「已投递」；已存在或已推进则跳过；明文 http 链接走既有安全确认流程不自动记账 |
| M07 | 数据源失败告警 / 详情 / 自动恢复反馈 | 部分完成 | 总览告警横幅补充影响范围与升级路径；数据源页任意失败源可「立即重试」、显示连续失败/冷却倒计时/最近错误；后台「管理员邮件告警」依赖 M01 邮件通道，随凭据配置后生效 |
| M08 | 账号快速切换入口 | 已完成 | 头像菜单新增「切换账号」：吊销旧 token + 清本地会话 + 跳 `/login?switch=1`；登录页展示「已退出『xxx』，请使用其他账号登录」 |
| M09 | 无简历/未登录时「简历匹配推荐」引导闭环 | 已完成 | 面板内新增两类引导块：未登录 → 「去登录 / 先手动粘贴简历」；已登录无简历 → 「去上传 / 粘贴简历（/resume）/ 我直接在上方粘贴」；未登录点击「开始匹配」也先引导登录而非发 401 请求 |
| M10 | 高影响后台操作的执行预告与审计日志 | 已完成 | 后端新增 `AdminAuditLog`（最近 200 条写操作，带可读动作名）与 `GET /api/admin/audit-logs`；`audit()` 同时落日志与内存缓冲；前端新增「操作审计」页签；「手动刷新岗位数据」改为先确认影响范围（数据源数量、耗时、不改用户数据、写入审计）；「清理已下线来源」「清理测试反馈/账号」均带数量预告 + 二次确认 |

---

## 四、缺失内容（C01–C11）与沉淀的规范

| 编号 | 内容 | 落地位置 |
| --- | --- | --- |
| C01 | 全局错误提示去重/上限规则 | `utils/toastGovernor.ts`（3.5s 去重窗口、同屏上限 3 条、超限关闭最早）；`formFeedback.showFormError` 继续使用 `grouping` |
| C02 | 429 与 503 差异化文案 | `api/index.ts`：503→唤醒进度（横幅 elapsed）；429→`约 N 秒后可重试` + 横幅倒计时禁用态；提测契约 `docs/api-error-contract.md` 不含新变更，实现以拦截器与横幅为准 |
| C03 | 校验提示生命周期治理 | 规则：**字段校验一律内联、输入即清、跨表单提交互清；toast 只用于一次性动作结果**。已落地 `/profile`（pwdError/fbNote）、`/interview`（jobError、favoriteSyncFailed）、`/job`（jdValidationError） |
| C04 | 岗位名占位词清单与正反例 | 前端 `utils/jobTitle.ts` + 后端 `util/JobTargetValidator`；正例：`Java 后端开发工程师`、`产品经理`、`前端开发工程师`；反例：`测试`、`aaa`、`正常字符串`、`123`；整串匹配，不误伤「测试工程师」 |
| C05 | FAQ 关键条目 | `utils/legalDocs.ts` 新增：邮件未开启时找回密码、503/429 自助恢复、通知偏好与邮件提醒、PWA 离线、各类导出 PDF 差异、备份与注销、官方申请链接安全 |
| C06 | 「邮件服务未配置」状态统一标注 | 注册页邮箱提示、找回密码页常驻通知（含未绑定邮箱/忘记用户名的管理员通道）、个人中心邮箱验证区、通知偏好说明（按 `identity.mailEnabled` 条件渲染）、用户协议与 FAQ 条件措辞 |
| C07 | 空简历导出弹窗内联引导 | `ResumePdfDialog` `empty` 属性 + 禁用按钮（见 Q20） |
| C08 | 僵尸会话与测试数据清理规范 | 会话：超过 48 小时未续答的「进行中」会话视为陈旧会话（历史页提示 + 一键选中，可批量删除/导出；「继续作答」仍可用）。测试数据：后台「清理测试反馈」「清理疑似测试账号」必须**先预览数量与样例 → 二次确认 → 执行并写审计**；发布前默认「隐藏疑似测试账号」，批量清理仅在管理员确认后执行 |
| C09 | 404 真实状态码 / sitemap / noindex | `_redirects` 显式列出全部 SPA 路由 200，未知路径回落 Pages 原生 404（`dist/404.html`，由 `vite.config.ts` 插件在构建时由 index.html 注入 `<meta name="robots" content="noindex, follow">` 生成）；`NotFoundView` 客户端进入时同样标记 noindex；`sitemap.xml` 纳入 `/legal/terms`、`/legal/privacy` |
| C10 | 编辑器与慢查询加载反馈文案 | 编辑器「正在打开文档…」（Q15）；后台「已等待 Ns / 响应较慢，正在自动重试… / 超过 15 秒未返回（已自动重试 1 次）」（Q14） |
| C11 | 数据源异常运营说明 | 总览告警横幅补充影响范围与升级路径；数据源页错误摘要 + 连续失败次数 + 冷却倒计时（Q10） |

---

## 五、本地回归

- 前端：`vue-tsc --noEmit` 0 错误；`npm run test:run` **118 个文件 / 1288 个用例全绿**（新增 9 个测试文件、约 60 个用例：toastGovernor、networkStatus、requestQueue、autoRetry、draftStash、jobTitle、analysisReportDoc、applyTracking、MapOpenLink/ResumePdfDialog 补充）
- 设计守卫：`designGuards.test.ts` 27 项通过（清理了所有死兜底 `var(--token, fallback)` 与非法圆角，统一走 `--radius-*` 令牌）
- 后端：`mvn test` **1991 个用例全绿、JaCoCo 覆盖率门槛（BUNDLE ≥ 80%）满足、BUILD SUCCESS**（新增 `AdminAuditLogTest`、`FeedbackServiceTest.purgeTestFeedback`、`JobTargetValidatorTest.placeholderWordsCovered`）
- 构建：`vite build` 通过，产物含 `dist/404.html`（含 noindex）

## 六、版本号与更新日志

- `frontend/package.json` / `package-lock.json`：2.2.8 → **2.3.0**
- `backend/pom.xml`：2.2.8 → **2.3.0**
- `frontend/src/changelog.ts`：`CURRENT_VERSION = '2.3.0'`，`CHANGELOG[0]` 为 v2.3.0 条目（2027-01-03，含用户可见项与 tech 项）

## 七、未覆盖 / 外部依赖

1. **邮件服务启用（M01/M02 线上生效）**：需在 Render 后台配置 `QQ_SMTP_AUTH_CODE`（或 `RESEND_API_KEY`）后重启；代码与页面状态已就绪，配置后 `/api/auth/mail-capability` 自动返回 `enabled:true`，找回密码页默认切换到邮箱验证码方式、通知偏好自动显示邮件同步文案。
2. **Render 休眠唤醒（Q01）**：属免费层平台机制，本版本已把失败期的体验治理为统一横幅与自动恢复；如需根治需升级 Render 付费实例或由外部定时保活（仓库已有 keepalive worker）。
3. **管理员邮件告警**：依赖 M01 凭据配置。
4. **真实 404 与 Service Worker**：浏览器已安装 SW 时导航可能由 SW 返回离线缓存 index；爬虫/新访客请求由 Pages 返回真实 404 状态码。
