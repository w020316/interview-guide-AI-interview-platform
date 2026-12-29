# 体验问题修复与版本升级报告（OfferGo v2.1.0 · 2026-12-29）

针对 v2.0.0 全站真机体验审计报告（证据目录 `D:\xm\offergo-audit\`）逐项修复，版本号按既定语义化规则（次版本＝新增完整功能）升级为 **2.1.0**，四处同步：`frontend/src/changelog.ts`（`CURRENT_VERSION` + 新条目）、`frontend/package.json`（与 `package-lock.json`）、`backend/src/main/resources/application.yml`（`APP_INFO_VERSION`）、`backend/pom.xml`。

---

## 一、P1 功能 / 逻辑异常（5/5 修复）

| 项 | 根因 | 修复方案 | 验证 |
|---|---|---|---|
| **P1-1 目标岗位补全浮层提交后不关闭**（`/resume`、`/interview`） | 浮层只监听 `pointerdown` 与 `focusout` 关闭。点击不抢焦点的按钮、或自动化/辅助技术触发的合成 `el.click()` 都不会触发这两个事件；提交开始后也没有主动关闭浮层 | `TargetJobPicker.vue` 增加 document 级 `click` 监听与捕获阶段 `submit` 监听（并清理闲置计时器），新增共享事件 `utils/uiEvents.ts`（`requestCloseTargetJobPicker`）；`InterviewView.startInterview`、`ResumeView.analyzeText` 主动触发，且 `watch(loading)` 保证上传分析/重试等所有入口启动即收起；`defineExpose({ close })` | 单测新增「无 pointerdown/focusout 的外部 click」「自定义事件」「form submit」三用例；真机 E2E 06/07 在提交中全程采样确认浮层不再悬浮 |
| **P1-2 长耗时出题计时器冻结（8s 停滞到 79s）** | 两处秒数（页内 `.gen-elapsed` 与右下角 `AiTaskCenter`）都只靠主线程 `setInterval` 驱动，浏览器对后台/遮挡标签页定时器做分钟级节流时，DOM 秒数停住，恢复时墙钟直接跳到 79s；且轮询拿到了服务端 `status/progress` 却没展示 | 新增 `utils/elapsedTicker.ts`：专用 **Web Worker** 定时器产生秒表心跳（不受页面隐藏定时器节流影响），不支持 Worker 时回退 `setInterval`，并在 `visibilitychange`/`focus`/`pageshow`/`pointerdown`/`keydown` 立即补刷；`serverTask.ts` 每次轮询调用 `updateServerAiTask` 回写 `serverStatus/serverProgress/lastSyncAt` 并触发 `onProgress`；页内新增「服务端状态：排队/AI 生成中 + 真实进度 % + 状态已同步」与 CSS 心跳点，右下角卡片增加真实进度条（无百分比时走合成层滑动动画）与排队/生成状态文案 | 单测覆盖 Worker 路径、回退定时器、唤醒事件立即补刷与幂等停止；真机 E2E 06 验证计时连续递增且显示 `AI 正在后台生成题目 · 进度 40% · 状态已同步` |
| **P1-3 `/progress` 统计口径自相矛盾**（71 vs 53；切按周短暂 0 次/0 分/积累第一次数据） | ① 准备度平均分取 `dashboard.avgInterviewScore`（全部题目均分，含未完成场次），统计卡取 `trend?dimension=DAY` 的已评分场次均分；② 统计卡直接读折线图序列，切按周/按月时 `loadTrend` 先把 `rawPoints=[]` 清空再请求，导致短暂归零；③ 无请求序号守卫，慢响应会覆盖新维度 | 统计基准统一为 **DAY（已评分完成场次）序列**：准备度 `interviewAvgScore`、`finishedSessionCount` 与统计卡同源；折线图改用独立 `chartPoints` 序列，切维度加载期间保留上次曲线并显示「正在加载该维度趋势，统计卡数据保持不变」，绝不回灌统计卡；引入 `trendReqSeq` 只接收最新请求；卡片副文案明确为「次已评分模拟面试 / 已评分场次综合均分」 | 新增 `ProgressView.regression.test.ts`：锁定 `dashboard=71` 与 `trend=53` 时两处均显示 53；按周慢请求未完成时统计卡保持 1/53；按周迟到响应不能覆盖后切的按月结果 |
| **P1-4 `/agent` 新对话与进行中流式串扰** | `newConversation()` 只清了 `messages/conversationId`，没有终止流、没有复位 `streaming/thinking`，旧流继续往新会话写 token/thinking；切换会话在 `streaming` 时直接静默 `return`；旧流 `meta` 会覆盖当前 `conversationId`；旧流 `finally` 会把新流的 `streaming` 改回 `false` | 引入 `streamSeq` 代数令牌与 `isCurrentStream()` 守卫：所有 `reader.read()` 后、事件循环内、`meta`/`token`/`finally`/冷启动重试均校验代数；`stopStreaming()` 递增代数并 abort；`newConversation()` 先 `stopStreaming()` 再清视图；`loadConversation` 有流时先终止再切；`meta` 仅在视图仍处于发起上下文时回填 `conversationId`；列表请求加 `convFetchSeq` 最新请求守卫并按 `id` 去重 | 新增 `AgentView.stream.test.ts` 两项单测；真机 E2E 08 在真实 HTTP SSE 慢流中点击新对话，验证欢迎态干净无「正在分析并调用工具」、旧流后续片段零灌入、随后新流正常收发且重复 id 列表去重 |
| **P1-5 `/resume` 量化规则误判**（`QPS从500提升至3000` 报 0 处） | `METRIC_LEAD_RE` 分隔符只含 `[:：为达约]`，不含「从 / 由 / 自」，数字后也无单位导致 `QUANT_RE` 也不命中 | `METRIC_LEAD_RE` 支持「从/由/自/为/达/约」前导介词与「提升至/提升到/升至/降至/到/至/→」变化区间（整段计 1 处）；清理 `QUANT_RE` 重复项；精简规则 `advice` 与 `ResumeView` 长段口径说明，明确「AI 提示补充技术归因 ≠ 没有量化数字」 | `resumeChecklist.test.ts` 新增 4 组中文数值句式用例；真机 E2E 07 用真实分析接口桩确认页面不再出现「全文 0 处量化数据」 |

## 二、P2 / P3 交互与显示（全部修复）

1. **`/jobs` 搜索加载态新旧混显**：根因是结果计数行直接读取实时输入框 `keyword` 与上一轮旧 `total` 拼接。现拆出 `appliedKeyword`（仅成功返回后更新），加载中计数行统一显示 `正在搜索「…」… / 正在加载岗位…` 并高亮；骨架卡片保持原有 6 卡骨架展示。
2. **`/job` 4000 字上限仅后端拦截**：原生 `maxlength` 无法约束脚本/程序注入值，且会静默截断粘贴文本让用户不知情。现 JD 输入不静默截断原文，超限时红框（`error`）+ 计数变红 `已超出 4000 字上限` + 常驻提示条写明超出字数与「截取前 4000 字」一键按钮；`analyzeJd / diagnoseGap / generateLetter` 提交前 `guardTextLength` 前端拦截（聚焦输入框、内联提示，不发后端请求、不重复弹 toast）。差距/求职信简历框同样接入超限变红与提交拦截。
3. **`/applications` 口径文案歧义**：顶部卡片改名「台账记录总数」，时序图例由「共 N 次投递」改为「已投出 N 次」，并新增 `.tl-legend-note` 说明（前者含「待投递」草稿，后者只算已产生投出时间的记录；「未关联投递」指面试未绑定投递记录）。
4. **示例按钮文案统一**：按钮与空提交提示统一为「一键填入示例」，summary 文案与其一致。
5. **长用户名排版失效**：首页 `h1#welcome` 改为 flex 容器，问候语不拆、`.welcome-name` 单行 `nowrap + ellipsis` 并附 `title` 悬停全名；顶栏用户 chip 增加 `title`，下拉菜单 `.dd-user-meta b` 限宽省略。375px/桌面均不再出现 `20261/229` 式硬断词。
6. **`/login` 错误提示重复**：登录、注册、找回密码（账号重置与验证码重置）、发验证码校验统一只展示常驻内联错误（`lastError` / `codeFormError`），不再同时弹同文案 `ElMessage`；保留成功提示。
7. **`/register` 禁用式校验无动态反馈**：注册按钮仅在提交中禁用；新增 `regMissingItems` 实时列出「还差 N 项：填写用户名 / 设置密码 / 勾选协议…」或「信息已填写完整」；点击未填完按钮时写入 `lastError` 内联原因并点亮字段级空值错误（`regSubmitted`），不发无效请求。
8. **桌面侧栏**：「求职工具」由底部 `position:fixed` 悬浮层改为侧栏内联可折叠分组（点击双向切换、当前页属于组内时自动展开，不重复出现帮助中心）；侧栏改为「仅中间菜单区滚动（`flex:1; min-height:0; overflow-y:auto`）+ 帮助中心固定在滚动区之外底部」，并收紧品牌区/分组留白与 44px 行高，保证 800px 乃至常见笔记本屏高下「求职工具」触发器首屏可见、帮助中心永不被挤出屏幕。
9. **P3 Tab 断行**：`/job` 与 `/resume` 的 `.tab-switch button` 增加 `white-space: nowrap; flex: none`，`.tab-switch` 限宽 `max-width: 100%`，≤480px 收紧水平内边距与字号，375px 下完整单行且页面零横向溢出。

## 三、缺失功能补齐（完整实现，非「开发中」占位）

- **简历历史「对比」可发现性与建议对比**：对比按钮不再因 `<2` 份简历而隐藏；不足 2 份时常驻说明条件，点击后给出原因与「去分析简历」入口；新增页内「返回简历分析」显式按钮（SVG 图标 + 文案）。对比弹窗在原综合分与维度分差异基础上新增「修改建议对比」模块（`compareResume` 输出 `improvementChanges.added / removed / hasSuggestionData`），真正兑现副标题「对比不同版本的评分和建议」。
- **成长趋势「目标追踪」**：新增 `utils/progressGoal.ts`（纯函数 + 本地按账号持久化 `offergo:progress-goal:<username>`）与 `/progress` 目标追踪卡：支持设定目标平均分（60–100）、目标面试场次（1–100）、可选目标日期，提供「一键采用 80 分 / 5 场目标」、实时进度条、距目标差距与剩余/逾期天数、达成状态、调整与清除；校验错误内联展示。
- **投递助手检查清单跳转**：`tailored` 检查项提供「去定制简历生成要点 →」按钮，直接打开该条投递记录的「定制简历」弹窗，并提供「完成并返回投递助手」按钮自动重新拉取 `apply-kit` 刷新检查清单；`applyUrl` 检查项在安全链接存在时提供「打开投递页 →」。
- **普通业务请求失败重试与草稿保留**：
  - 招聘广场搜索/筛选/分页（共用 `fetchJobs`）失败：若已有旧结果，不再用整页错误替换列表，保留上次岗位卡片并显示「本次搜索/筛选未成功，已保留上次加载的岗位列表 [重试本次查询]」；首次无结果才显示整页错误与重新加载。
  - 投递新增保存失败：保留弹窗与全部已填内容，`manualError` 明确写明内容已保留并显示「重试保存」，编辑公司名或成功后清除重试态；校验错误只走内联不叠 toast。
  - 日历保存失败：保留表单与弹窗，网络失败时按钮变为「重试保存」，文案说明内容已保留；时间/标题校验错误也只走内联。
- **弱网 / 离线提示**：离线横幅补充「离线时什么能做什么不能做 + 网络正常但失败多为后端首次唤醒（1–3 分钟）」说明；新增 `utils/networkQuality.ts` 与 App 顶部弱网横幅（监听 Network Information API `change`，支持手动「知道了」关闭，不支持 API 时不误报）。

## 四、本地回归与验证记录

| 验证项 | 结果 |
|---|---|
| 后端全量 `mvn clean test`（未跳 JaCoCo） | **Tests run: 1919, Failures: 0, Errors: 0, Skipped: 0；All coverage checks have been met；BUILD SUCCESS**（`exit=0`） |
| 前端完整 `vitest run` | **104 个测试文件、1189 项测试全部通过**（`exit=0`；较 2.0.0 新增 42 项回归测试，含 designGuards 与 changelog 门禁） |
| 前端覆盖率（`vitest run --coverage`） | 1189 项全部通过；全项目 **Lines 90.45% / Branches 83.55% / Stmts 89.08% / Funcs 88.38%**，均高于 80% 门禁（本机沙箱仅在测试结束后清理覆盖率临时目录 `.tmp` 时拦截批量删除，CI 环境无此守卫） |
| 前端类型检查 `vue-tsc --noEmit` | 0 错误（`exit=0`） |
| 前端生产构建 `vite build` | 成功（含 PWA `sw.js` 生成） |
| 真实 Chrome（headless + CDP + 构建产物 + 确定性 API/SSE 桩）8 组 E2E | **8/8 通过**，覆盖：长用户名 banner 单行完整不断词与侧栏可见性、求职工具内联折叠与无帮助中心重复、375px `/job` & `/resume` Tab 不断行零横向溢出、JD 5600 字超限变红/拦截 0 请求/一键裁 4000 字、登录无重复 toast 与注册动态缺失项、面试浮层合成 click 提交即关 + 计时递增 + 服务端进度心跳、简历浮层即关与 QPS 句式无误报、Agent 真实慢 SSE 中途新对话隔离与二次收发/列表去重。截图留存 `D:/xm/e2e/shots-210/` |

线上 CI、Cloudflare Pages 与 Render 部署状态及线上指纹/真机复验结果由会话记录与 `.workbuddy/memory/2026-12-29.md` 跟踪。
