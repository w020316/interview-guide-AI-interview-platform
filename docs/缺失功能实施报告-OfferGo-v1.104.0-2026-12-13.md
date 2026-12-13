# 缺失功能实施报告 · OfferGo v1.104.0（忘记密码邮箱验证码）

> 日期：2026-12-13
> 来源：v1.98.0 全站体验测试报告「二、缺失功能清单」#2（忘记密码缺邮箱验证环节——原三要素方式「知道用户名+注册邮箱即可改密」，无邮件确认）
> 前序：v1.100-1.103 见 docs 同名系列报告。**缺失功能 12 项至此完成 11 项**。

## 一、实现

### 邮件服务（[MailService.java](../backend/src/main/java/com/example/interview/service/MailService.java)）
- Resend HTTP API + JDK HttpClient，零 SDK 依赖
- 配置：环境变量 `RESEND_API_KEY`（已在 Render Dashboard 配置，不进仓库）、`APP_MAIL_FROM`（默认 `onboarding@resend.dev`）、`APP_MAIL_FROM_NAME`
- 未配置 Key 时 `enabled()=false`，忘记密码自动降级为既有三要素链路
- **已知限制**：Resend 免费档未验证自有域名时只允许发往注册账号本人邮箱；验证域名（Resend Domains 加 DNS 记录）后全量用户可用。发送被拒时接口返回 503 + 明确降级提示

### 验证码存储（[PasswordResetCodeService.java](../backend/src/main/java/com/example/interview/service/PasswordResetCodeService.java)）
- 进程内存储：10 分钟有效、同账号 60 秒重发冷却、5 次错码作废（防 10^6 空间爆破）、键数上限 10k 自愈
- 大小写归一键；一次性消费（verify 通过即作废）

### 接口（[AuthController.java](../backend/src/main/java/com/example/interview/controller/AuthController.java)）
- `POST /api/auth/forgot-password-code` {username}：验证码发到该账号**注册邮箱**（不接收任意收件地址——杜绝骚扰面）；用户不存在/无邮箱/封禁/服务关闭时返回**同构**成功响应（防枚举）；按账号 5 次/小时限流
- `POST /api/auth/reset-password-code` {username, code, newPassword}：PasswordPolicy 终审 + 与三要素链路**共用**账号失败锁定桶（15 分钟）+ 成功 token_version+1
- 原三要素端点保留为备用链路

### 前端（[LoginView.vue](../frontend/src/views/LoginView.vue)）
- `/forgot-password` 页双模式：「邮箱验证码」（默认，60s 重发倒计时 + 掩码邮箱回显）+「备用方式」
- 重置成功收尾复用既有安全逻辑（清本机凭据 + 登录页留痕横幅）

## 二、测试

| 层 | 结果 |
|---|---|
| PasswordResetCodeServiceTest 6 条（一次性消费/冷却/过期/防爆破/格式守卫/大小写归一） | ✅ |
| AuthControllerTest 切片回归（注册/登录/登出 24 条） | ✅ |
| vite build + designGuards 27 | ✅ |
| 两端全量 | 见提交 |

## 三、验证清单

- [x] Render 环境变量 `RESEND_API_KEY` 已配置并触发重部署（dep-dcf62elg）
- [x] 版本四处同步 → 1.104.0
- [ ] 部署完成后线上冒烟：真实账号走「发送验证码 → 收码 → 重置 → 新密码登录」
- [ ] （可选）Resend Domains 验证自有域名，解除「只能发账号本人邮箱」限制

## 四、缺失功能 12 项总览

| # | 功能 | 版本 | 状态 |
|---|---|---|---|
| 1 | 自助注销账号 | 1.100.0 | ✅ 已上线验证 |
| 12 | 管理 AI 用量看板 | 1.101.0 | ✅ 已上线验证 |
| 7/8 | 错题导出 / ics 导出 | 1.102.0 | ✅ 已上线 |
| 4/5/11 | 反馈闭环 / 消息中心 / 自动备份 | 1.103.0 | ✅ 已上线 |
| 2 | 忘记密码邮箱验证 | 1.104.0 | ✅ 本轮 |
| 3 | 第三方登录 OAuth | f5 | 待做 |
| 9 | 智能体会话批量清理/导出 | f5 | 待做 |
| 6 | 多语言 | f5 | 待做 |
