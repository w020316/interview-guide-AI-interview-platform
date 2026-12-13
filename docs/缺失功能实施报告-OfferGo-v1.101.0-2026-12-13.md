# 缺失功能实施报告 · OfferGo v1.101.0（管理后台 AI 用量看板）

> 日期：2026-12-13
> 来源：v1.98.0 全站体验测试报告「二、缺失功能清单」#12（管理员页 AI 用量统计：全站用户 token 量、请求数、使用排行榜、请求成功率、时间）
> 前序：v1.100.0 已上线自助注销账号（见 [缺失功能实施报告-OfferGo-v1.100.0-2026-12-13.md](缺失功能实施报告-OfferGo-v1.100.0-2026-12-13.md)）。

## 一、方案设计

### 为什么落库而不是 Micrometer tag
给 `ai.call.count` 加 `userId` tag 会让指标基数随用户数无界增长（Micrometer 反模式），
512MB 容器不可接受。改为审计表 `ai_usage_log` 落库 + 每日清理兜底（默认保留 90 天，
`app.ai-usage.retention-days` 可配）。

### 记录点：全站唯一 ChatModel 汇聚层
- [SelfKeyAwareChatModel.java](../backend/src/main/java/com/example/interview/ai/SelfKeyAwareChatModel.java)（AiConfig 中 @Primary ChatModel，平台降级链与用户自持 Key 都经过它）：
  - `call(Prompt)`：成功/异常各记一条，token 取自 `ChatResponse.getMetadata().getUsage()`（未返回留 null，不估算）；
  - `stream(Prompt)`：逐块捕获 usage（OpenAI 兼容端点的 usage 在最后一个分块），完成/异常/取消各记一条；纯 `doOn*` 透传，不缓冲、不改序、不改错误语义。
- userId 从 SecurityContext 提取（SSE 场景由既有 DelegatingSecurityContextExecutor / AgentService 上下文恢复保证可达）；
- [AiUsageRecorder.java](../backend/src/main/java/com/example/interview/service/AiUsageRecorder.java) 为旁路组件：仓储异常只留 debug 日志，**记录失败绝不影响 AI 主链路**；
- 记录器/仓储均 `required=false` 可选注入，纯单测环境自动退化为空操作。

### 类型维度的取舍
业务类型（简历分析/出题/评估等）继续沿用既有全局 Micrometer 计数（系统指标页已展示）。
若在 22 处 AI 调用点加 ThreadLocal 传 type，侵入面大收益小——per-user 看板聚焦用户维度。

### 数据模型与迁移
- 新表 `ai_usage_log`（[AiUsageLogEntity.java](../backend/src/main/java/com/example/interview/entity/AiUsageLogEntity.java)）：
  `user_id / success / duration_ms / prompt_tokens / completion_tokens / created_at`，user+created 双索引；
- 建表 DDL **两处同步**（SchemaInitializer.DDL_LIST + schema.sql），并加入
  REQUIRED_TABLES 启动自检与 SchemaDdlCoverageTest 门禁（吸收 2026-10-31 ai_task 事故教训）。

### 聚合接口
`GET /api/admin/ai-usage?days=30`（1-90 钳位）→ [AdminService.aiUsage](../backend/src/main/java/com/example/interview/service/AdminService.java)：
- **汇总**：总请求数 / 成功数 / 失败数 / 成功率（无数据为 null，渲染「—」）/ token 总量 / 平均耗时 / 活跃用户数；
- **排行榜**：按请求数 Top 20，脱敏出 username；
- **趋势**：近 N 天逐日请求/token。按天归组刻意在 Java 侧（避开 H2/PostgreSQL 的 DATE() 方言坑，与总览 trend 同一口径）。

### 前端
[AdminView.vue](../frontend/src/views/AdminView.vue) 新增「AI 用量」页签：汇总卡片 +
排行榜表格（排名/用户/请求数/成功率/Token/平均耗时）+ 逐日趋势柱状图，窗口 7/30/90 天可切。
样式全部走设计令牌（designGuards 门禁通过）。

## 二、测试

| 层 | 用例 | 结果 |
|---|---|---|
| 仓储（DataJpaTest） | AiUsageLogRepositoryTest：汇总/排行榜排序/分页/趋势明细/保留清理 5 条 | ✅ |
| 记录器 | AiUsageRecorderTest：字段完整/负 token 钳位/仓储异常吞掉/失败路径/清理/空仓储空操作 6 条 | ✅ |
| 服务 | AdminServiceTest 增 3 条：无仓储空结构/聚合映射与 days 钳位/空数据成功率 null | ✅ |
| 回归 | SelfKeyAwareChatModelTest（7）+ AiChainRequestWiringTest（5）+ SchemaDdlCoverageTest（2） | ✅ 全过 |
| 前端 | designGuards 27/27 + changelog 16/16 + 全量基线 | ✅ |
| 构建 | vite build | ✅ |

## 三、验证清单

- [x] 后端编译 + 定向测试通过
- [x] 前端构建 + 定向测试通过
- [x] 版本四处同步 → 1.101.0
- [ ] push 后 CI 绿、Render/Cloudflare 部署
- [ ] 线上实测：触发一次 AI 调用后「AI 用量」页签出现数据；管理员查看排行榜/趋势
- [ ] 04:00 清理任务首次执行日志（保留窗口外无数据时无输出，属预期）

## 四、后续批次

| 批次 | 内容 | 状态 |
|---|---|---|
| 高 | ③ 忘记密码邮箱验证 | 等邮件服务密钥（推荐 Resend 免费档） |
| 中 | ④ 反馈闭环 / 消息中心 / 定时备份 / 错题本导出 / ics 导出 | 待实施 |
| 低 | ⑤ OAuth / 会话批量清理导出 / 多语言 | 待实施 |
