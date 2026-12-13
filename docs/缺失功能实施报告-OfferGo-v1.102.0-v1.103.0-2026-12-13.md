# 缺失功能实施报告 · OfferGo v1.102.0 / v1.103.0（导出与互动三件套）

> 日期：2026-12-13
> 来源：v1.98.0 全站体验测试报告「二、缺失功能清单」#7 #8 #4 #5 #11
> 前序：v1.100.0 自助注销、v1.101.0 AI 用量看板（见 docs 同名系列报告）。

## v1.102.0 · 错题本导出 + 面试日历 .ics 导出（纯前端）

| 项 | 实现 | 文件 |
|---|---|---|
| #7 错题本导出 | 「导出 Markdown / CSV」双按钮：Markdown 贴笔记软件（Obsidian/飞书）；CSV 复用 csvExport 的公式注入防护 + UTF-8 BOM，适合 Excel 透视。导出范围跟随当前阈值筛选 | [wrongBookExport.ts](../frontend/src/utils/wrongBookExport.ts) + WrongBookView.vue |
| #8 ics 导出 | RFC 5545 合规：CRLF 行尾、文本值转义（`,;\\\n`）、长行 75 字符折叠、浮动本地时间（不引入 UTC 平移）、默认 1 小时时长；可导入 Google/Apple/Outlook 获得系统级提醒 | [icsExport.ts](../frontend/src/utils/icsExport.ts) + CalendarView.vue |

测试：wrongBookExport 6 条（含注入防护/转义/缺省字段）+ icsExport 8 条（含折叠无损/多事件/空日程）。

## v1.103.0 · 意见反馈闭环 + 消息中心 + 自动定时备份

### #4 意见反馈站内闭环
- 新表 `feedback`（type/content/contact/status/reply），DDL 两处同步 + 启动自检
- `POST /api/feedback`（PerUserRateLimiter 5 次/小时）+ `GET /api/feedback/mine`
- 管理端 `GET/POST /api/admin/feedback`：状态机 OPEN→PROCESSING→RESOLVED + 回复
- 前端：ProfileView「意见反馈」区（分类 chip + 表单 + 我的反馈列表带状态与回复）；AdminView「反馈」tab（状态筛选 + 待处理角标 + 标记处理中/已解决 + 回复）

### #5 消息通知中心
- 新表 `notification`（含 `ref_id` 去重锚点）
- 触发源：① 投递状态推进回执（JobApplicationController `/status` 后通知，服务内部吞异常不阻断主链路）② 每日 09:05 扫描 48h 内 UPCOMING 日程，同场面试仅提醒一次（`refId=event-{id}` 判重）
- `GET /api/notifications`（最近条目 + 未读数）、`PUT /{id}/read`（防 IDOR）、`PUT /read-all`
- 前端：App.vue 导航铃铛（未读角标 + 60s 轮询 + 下拉最近 10 条 + 单条/全部已读 + link 跳转），登出即停并清零
- 保留 90 天，每日 04:10 清理

### #11 数据自动定时备份
- 新表 `auto_backup`（user_id + data_json TEXT + item_count）
- `AutoBackupService`：每日 03:30 串行为有数据用户生成 `BackupService.export` 快照（与手动导出同结构），全空用户跳过；滚动保留 7 份，单人失败不影响他人；512MB 约束下串行 + 及时释放
- `GET /api/me/auto-backup`（元信息）+ `GET /api/me/auto-backup/{id}`（JSON 载荷，归属校验）
- 前端：ProfileView「自动备份」区（快照列表 + 下载 JSON，恢复走既有「从备份导入」）

## 测试

| 层 | 结果 |
|---|---|
| FeedbackServiceTest 4 / NotificationServiceTest 5（含判重与防越权）/ AutoBackupServiceTest 5（含跳过空数据/单人失败隔离） | ✅ |
| 受影响切片：AdminControllerTest 13 + MeControllerTest 8 + JobApplicationControllerTest 22 | ✅ |
| SchemaDdlCoverageTest 门禁（3 新实体自动纳入） | ✅ |
| designGuards 27 + changelog 16 + wrongBook 6 + ics 8 | ✅ |
| vite build | ✅ |
| 两端全量基线 | 见提交后 CI |

## 验证清单

- [x] 版本四处同步 → 1.103.0（v1.102.0 未单独发布，与 v1.103.0 同批上线）
- [ ] push 后 CI 绿、部署后线上冒烟：提交反馈 → 后台处理 → 用户侧可见回复；投递推进 → 铃铛未读 +1；自动备份次日 03:30 落库

## 后续批次

| 批次 | 内容 | 状态 |
|---|---|---|
| 高 | #2 忘记密码邮箱验证 | 等邮件服务密钥（推荐 Resend 免费档 3000 封/月） |
| 低 | #3 OAuth / #9 会话批量清理导出 / #6 多语言 | 待实施（f5） |
