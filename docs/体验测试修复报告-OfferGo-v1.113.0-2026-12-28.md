# 体验测试修复报告 · OfferGo v1.113.0（2026-12-28）

> 依据：《OfferGo 全站体验测试报告》（2026-12-28 14:08–17:30，含管理后台补测）
> 版本：v1.112.0 → v1.113.0
> 验证：后端 `mvn test` 1856 项通过；前端 Vitest 1147 项通过、`vue-tsc --noEmit` 通过、`npm run build` 通过

---

## 一、修复清单（按测试报告编号）

### P1 严重问题

| 编号 | 处理方式 | 改动位置 |
|---|---|---|
| P1-01 后端不稳定 / 503 / 429 / TLS 重置 | 前端韧性增强：`/api/info` 探测改为指数退避（2s→4s→8s→16s 封顶），新增「停止等待」按钮可随时终止探测；429 响应读取 `Retry-After` 作为退避下限；登录页区分「冷启动 / 限流与安全验证 / 网络不通」三类文案。后端部署形态（Render 免费层休眠、Cloudflare 网关限流）属基础设施约束，需在 Render/Cloudflare 侧升级或调整策略才能根治，本次通过客户端退避与文案避免放大故障。 | `frontend/src/utils/backendWake.ts`、`frontend/src/views/LoginView.vue`、`frontend/src/api/index.ts` |
| P1-02 模拟面试出题任务卡死 RUNNING | 后端：AI 任务调度增加**硬性执行超时**（`app.task-center.execution-timeout-seconds`，默认 120s），到点强制失败收敛并回写可读原因（`AI_TIMEOUT`），不占用单线程执行器；关键节点回写进度（10 → 95 → 100），新增 `AiTaskService.updateProgress`；调用线程显式传播任务归属用户的 `SecurityContext`。前端：等待超时后错误对象携带 `taskId`，页面内常驻错误条提供「重新生成 / 打开我的任务 / 取消后台任务」三个明确选择。 | `backend/.../service/task/AiTaskScheduler.java`、`AiTaskService.java`、`frontend/src/utils/serverTask.ts`、`frontend/src/views/InterviewView.vue` |
| P1-03 JD 分析 175s 失败且提示不足 | 等待文案与真实耗时对齐（「通常 10–30 秒；上游繁忙或首次调用可能需 1–3 分钟」）；失败后在表单内保留常驻错误条（含原因、重试按钮、去配置自持 Key 链接），不再只依赖 3 秒 toast；配合 P1-02 的后端超时收敛，AI 调用不会无限挂起。 | `frontend/src/views/JobAnalysisView.vue`、`backend/.../AiTaskScheduler.java` |

### P2 一般问题

| 编号 | 处理方式 | 改动位置 |
|---|---|---|
| P2-01 接口边界与资源存在性校验缺失 | `GET /api/agent/conversations/{id}/messages` 对不存在/非本人会话返回 404；`/api/todo/today` 的 `days` 限定 1–30；公开 `/api/jobs` 增加 `page ≥ 0` 校验；管理端分页统一 `page ≥ 0` + `size ≥ 1`。 | `AgentController.java`、`AgentService.java`、`TodoController.java`、`JobAgentController.java`、`PaginationSupport.java` |
| P2-02 429 挑战页与前端限流处理不匹配 | 唤醒探测识别 429 并按 `Retry-After` 退避；登录页提示区分「限流/安全验证」；FAQ 补充全站 API 共用网关限流与浏览器验证说明。 | `backendWake.ts`、`LoginView.vue`、`App.vue` |
| P2-03 `/api/info` 高频轮询放大故障 | 指数退避 + 429 退避 + 用户可点「停止等待」（`cancelWake()`）。 | `backendWake.ts`、`LoginView.vue` |
| P2-04 数据源异常与失效岗位积压 | `RetiredJobSourceCleaner` 新增每日 03:30 定时清理（`retired-purge-cron`，保留期默认 7 天），自动物理删除已下线来源中 `active=false` 且超保留期的存量，上线后首轮即可清理积压的 10,564 条；有效岗位不动。电鸭社区 `Connection refused` 为上游不可达，由现有数据源健康/熔断机制隔离并告警。 | `RetiredJobSourceCleaner.java`、`application.yml` |
| P2-05 公开/管理端参数校验口径不一致 | 统一 `PaginationSupport.validatePage/validateSize`；管理端 `/api/admin/feedback` 校验状态枚举（非法返回 400）；`/api/admin/ai-usage` 的 `days` 限定 1–90（越界返回 400，不再静默钳制）；管理端岗位/用户分页校验 `page ≥ 0`。 | `AdminController.java`、`PaginationSupport.java` |

### P3 体验与规范问题

| 编号 | 处理方式 |
|---|---|
| P3-01 未知路由与不存在岗位状态 | 404 通配路由标题显式输出「404 页面未找到 - OfferGo…」；`/oauth/github` 补充标题映射。岗位详情 404 已由后端统一 HTTP 404 契约，页面继续展示友好空态。 |
| P3-02 页脚反馈与站内反馈闭环脱节 | 页脚「意见反馈」弹窗改为确认框，主按钮「前往站内提交反馈」→ 跳转 `/profile?section=feedback` 并自动定位到站内反馈表单。 |
| P3-03 图标规范回退 | 招聘广场收藏空态中的字符「♥」替换为内联矢量 SVG。 |
| P3-04 网络层错误文案误导 | 统一为中性文案（不再臆测为冷启动）；冷启动文案统一为「通常 1–3 分钟，最慢可能超过 8 分钟」。 |
| P3-05 管理后台长任务与加载态说明不足 | 数据总览刷新中显示已耗时秒数并提示可离开页面；AI 用量首次加载补充骨架屏、已等待秒数、超过 6 秒的慢加载提示与「重试」按钮。 |

### 缺失功能 / 缺失内容

| 编号 | 处理方式 |
|---|---|
| M-03 个人 AI 额度自助查询 | 新增 `GET /api/me/ai-quota`（基于 `PerUserRateLimiter.snapshot` 返回常规 AI / 智能体窗口上限、剩余次数、重置时间与自持 Key 状态）；个人中心新增「我的 AI 配额」卡片，支持刷新与失败重试。 |
| M-07 任务中心入口过深 | 顶部导航（登录态）新增「我的任务」常驻按钮（带进行中任务角标），AI 任务中心提示旁新增「打开我的任务」按钮。 |
| C-01 冷启动/等待时长口径不一致 | 全站统一为「冷启动通常 1–3 分钟，最慢可能超过 8 分钟」「AI 生成通常 10–30 秒 / 出题通常 20 秒–2 分钟（上游繁忙时可能更久）」。 |
| C-02 限流/429 引导不足 | FAQ 与登录页补充全站 API 共用网关限流、`Retry-After` 等待、Cloudflare 验证页处理与自持 Key 引导。 |
| C-03 AI 超时后常驻失败说明 | JD 分析与面试出题均增加页面内常驻错误条与重试入口。 |
| C-04 异步任务跳转引导不完整 | 任务中心提示旁增加「打开我的任务」按钮。 |
| C-05 404 页面标题 | 已补全「404 页面未找到」标题。 |
| C-06 sitemap 收录不完整 | `public/sitemap.xml` 补充 `/forgot-password`、`/oauth/github`（动态 `/jobs/{id}` 属登录后数据且数量大，未纳入静态 sitemap）。 |
| C-07 页脚反馈弹窗缺站内入口 | 已增加「前往站内提交反馈」。 |
| C-08 首页今日任务与真实完成度不一致 | 标题改为「本机清单 x / y」，并注明勾选仅保存在本机浏览器、真实完成情况以「准备进展」与成长趋势为准。 |
| M-01 管理后台写操作未实测 | 属测试覆盖边界，非代码缺陷；建议在隔离环境补测。 |
| M-02 / M-04 / M-05 / M-06 / M-08 | 本次未实现（模拟面试下游全链路需在 P1-02 修复后回归；GitHub OAuth 绑定管理、邮箱验证/换绑、通知偏好、AI 子功能回归属独立功能需求，未纳入本次缺陷修复范围）。 |

---

## 二、版本与部署

- 版本号同步：`backend/pom.xml`、`application.yml`、`frontend/package.json`、`package-lock.json`、`changelog.ts` 均为 **1.113.0**，更新日志已新增 1.113.0 条目。
- 部署方式：提交并推送 `main` → Render（`autoDeployTrigger: commit`）与 Cloudflare Pages 自动构建。
- 上线后验证：`GET /api/info` 返回 `version: 1.113.0`；`/api/todo/today?days=-1`、`/api/admin/ai-usage?days=0`、`/api/admin/feedback?status=INVALID` 返回明确 400；前端页面可正常访问。
