# 缺失功能实施报告 · OfferGo v1.100.0（自助注销账号）

> 日期：2026-12-13
> 来源：v1.98.0 全站体验测试报告「二、缺失功能清单」#1（自助注销账号，合规缺口，优先级高）
> 实施范围：缺失功能 12 项已确认全部实施，本报告为第一批第 ① 项。

## 一、功能设计

### 后端
- 新接口 `DELETE /api/me/account`（[MeController.java](../backend/src/main/java/com/example/interview/controller/MeController.java)），Body：`{password, confirmUsername}`。
- 三道门槛（全部服务端核验）：
  1. **密码核验**：BCrypt 校验，防「捡到已登录设备的人」一键毁号；
  2. **确认用户名**：输入用户名与账号一致（大小写不敏感），防误触；
  3. **管理员保护**：`APP_ADMIN_USERNAMES` 名单账号拒绝注销（403），管理员属平台运维资产，须人工处置。
- 删除链路（[AccountDeletionService.java](../backend/src/main/java/com/example/interview/service/AccountDeletionService.java)，单事务、任一步失败整体回滚）：

| 顺序 | 数据 | 实现 |
|---|---|---|
| ① | 向量库知识文档 | pgvector 按 `metadata->>'userId'` 批删 + 同步容量计数 + 清检索缓存（无 pgvector 表时静默跳过，不阻断） |
| ② | 面试题目 → 会话 | 复用 `deleteBySessionIdIn` 批删（满足外键顺序，与 BackupService.replace 一致） |
| ③ | 简历/简历文档/投递台账/面试日程/错题本/故事库/岗位收藏 | 按 userId 查出后 deleteAll |
| ④ | 智能体会话 + 消息 | 先删消息（多对一父级）再删会话 |
| ⑤ | AI 任务 / 导入幂等日志 / 自持 AI Key | 批删 / `deleteById(userId)` |
| ⑥ | users 行 | 最后删除 |

- **token 即刻失效**：`users` 行删除后 `TokenVersionCache` 对该 userId 判定 `USER_ABSENT`（fail-closed），此前签发的所有 JWT 立即被拒，无需黑名单。响应额外主动 `invalidate(id)` 清缓存。
- Repository 新增：`AgentMessageRepository.deleteByConversationIdIn`、`AiTaskRepository.deleteByUserId`（JPQL 批删）、`DataImportLogRepository.deleteByUserId`（JPQL 批删）、`RagSearchService.purgeUserDocuments`。

### 前端
- [ProfileView.vue](../frontend/src/views/ProfileView.vue) 新增「危险区」section：
  - 明示删除范围与不可恢复性，建议先「导出我的数据」留存备份；
  - 三重确认流（全部 `ElMessageBox`，任一步取消即中止、不发起请求）：警示弹窗 → 输密码 → 输用户名；
  - 成功后 `clearAuth()` 清本地凭证 + 业务缓存，跳转登录页。

## 二、测试

- 后端：新增 `AccountDeletionServiceTest`（4 条）——空数据用户仅删 Key 设置与账号行、有数据用户按序删除（消息先于会话、题目先于会话、账号行最后）、向量清理联动检索缓存清空、无向量时不误清缓存。`mvn test` 全量通过。
- 前端：vitest 全量通过（既有 1123+ 项，ProfileView 无既有切片测试）。

## 三、验证清单

- [x] 后端编译 + 单测通过
- [x] 前端全量测试通过
- [x] 版本四处同步：changelog.ts / package.json / pom.xml / application.yml → 1.100.0
- [x] push 后 CI 绿、Render/Cloudflare 自动部署
- [ ] 线上实测：注册临时账号 → 填数据 → 注销 → 重新登录应报「账号或密码错误」；管理员账号尝试注销应被拒
- [ ] 线上清理诊断遗留账号 diagtest105158 / diagtest133759 / diagtest142453（密码 Diag12345）

## 四、后续批次

| 批次 | 内容 | 状态 |
|---|---|---|
| 高 | ② 管理端 AI 用量看板（per-user token/请求数/排行榜/成功率） | 待实施 |
| 高 | ③ 忘记密码邮箱验证 | 等邮件服务密钥（推荐 Resend） |
| 中 | ④ 反馈闭环 / 消息中心 / 定时备份 / 错题本导出 / ics 导出 | 待实施 |
| 低 | ⑤ OAuth / 会话批量清理导出 / 多语言 | 待实施 |
