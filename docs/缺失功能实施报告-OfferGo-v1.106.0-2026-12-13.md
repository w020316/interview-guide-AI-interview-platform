# 缺失功能实施报告 — OfferGo v1.106.0（2026-12-13）

> 竞品功能清单 #3：**GitHub OAuth 三方登录**（f5 低批第 2 项）
> 依赖 v1.105.0 的 SMTP 渠道通用化成果与 CI 修复基线。

---

## 一、功能总览

此前平台只有「用户名 + 密码」单一登录方式。本版本接入 GitHub OAuth
（Authorization Code 流），实现：

- 登录页「使用 GitHub 登录」按钮（后端未配置凭证时自动隐藏）
- 授权回跳 `/oauth/github` 回调页 → 换平台 JWT → 按原 redirect 参数回站内页
- 账号打通三条路径：**github_id 命中直接登录 / 同邮箱自动绑定既有账号 / 全新用户自动建号**

## 二、后端改动

### 1. 数据层

- `users` 表新增 `github_id VARCHAR(64)`（可空、唯一）——
  [SchemaInitializer](../../backend/src/main/java/com/example/interview/config/SchemaInitializer.java)
  DDL 清单 + `REQUIRED_COLUMNS` 启动自检 + [schema.sql](../../backend/src/main/resources/schema.sql) 三处同步
  （本地 H2 与生产 PostgreSQL 共用同一迁移路径）
- [UserEntity](../../backend/src/main/java/com/example/interview/entity/UserEntity.java) 加 `githubId`；
  [UserRepository](../../backend/src/main/java/com/example/interview/repository/UserRepository.java) 加
  `findByGithubId` / `findByEmail`

### 2. [GithubOAuthService](../../backend/src/main/java/com/example/interview/service/GithubOAuthService.java)（新增）

| 环节 | 实现 |
|---|---|
| state | 一次性 + 10 分钟 TTL 的进程内 Map（签发时顺带清理过期项），`consumeState` 用后即焚——防 CSRF 与重放 |
| code 换 token | `POST github.com/login/oauth/access_token`（Accept: application/json），JDK HttpClient，与 MailService 同范式 |
| 用户资料 | `GET /user` + `GET /user/emails`（scope=`read:user user:email`，取 primary+verified 邮箱） |
| find-or-create | 三路径见上；邮箱绑定时校验目标账号未绑其他 GitHub 号（防抢占） |
| 新建账号 | 用户名取 GitHub login（清洗非法字符、转小写、冲突加 6 位随机后缀、钳 64）；`password_hash` 存随机串的 BCrypt——**密码登录天然不可用**，忘记密码链路也无法泄露它 |
| 封禁拦截 | github_id 命中后仍过 `banned` 名单（与密码登录同一名单，无旁路） |
| 配置开关 | `GITHUB_OAUTH_CLIENT_ID` / `GITHUB_OAUTH_CLIENT_SECRET`（可选 `GITHUB_OAUTH_REDIRECT_URI`），未配置时 `enabled=false` 全链路降级 |

### 3. [OAuthController](../../backend/src/main/java/com/example/interview/controller/OAuthController.java)（新增）

- `GET /api/auth/oauth/github/url` → `{enabled, authorizeUrl?}`（挂在 `/api/auth/**` permitAll 白名单下）
- `POST /api/auth/oauth/github` `{code, state}` → `{token, username}`——
  JWT 签发方式与 `/api/auth/login` 完全一致（同 subject/username/tokenVersion）
- 参数门卫：code/state 空直接 400，不打 service；IP 限流 10 次/小时（`PerUserRateLimiter`）
- [GlobalExceptionHandler](../../backend/src/main/java/com/example/interview/common/GlobalExceptionHandler.java)
  新增 `OAuthExchangeException` → **真 400** + 用户可读文案（state 无效/授权码过期等）

## 三、前端改动

- [OAuthCallbackView.vue](../../frontend/src/views/OAuthCallbackView.vue)（新增）：回调页三态
  （working/success/error），成功 `setAuth` 后按 redirect 回站内；GitHub octicon 图标 +
  状态化视觉
- [LoginView.vue](../../frontend/src/views/LoginView.vue)：登录表单下方「使用 GitHub 登录」
  按钮（`/github/url` 探测 enabled 才显示）；跳转前把站内 `redirect` 参数编码带回，
  登录后仍回原页面
- [router/index.ts](../../frontend/src/router/index.ts)：`/oauth/github` 公开路由 +
  AUTH_PATHS（已登录访问回首页）

## 四、测试

| 层 | 文件 | 用例 |
|---|---|---|
| Service | [GithubOAuthServiceTest](../../backend/src/test/java/com/example/interview/service/GithubOAuthServiceTest.java) | 11 例：state 一次性/未知/空、authorize URL 要素、disabled 拒绝、find-or-create 五路径（含邮箱抢占拒绝、用户名清洗与冲突后缀）、封禁 403、code 空门卫 |
| Controller | [OAuthControllerTest](../../backend/src/test/java/com/example/interview/controller/OAuthControllerTest.java) | 7 例：enabled 分流、成功签发、未配置 400、badState 真真 400、换码失败 400、参数缺失 400 |

本地验证：后端 `mvn test` 全量、前端 `vue-tsc --noEmit` + `vitest` 全量。

## 五、发布与上线配置（已完成）

1. ✅ 推送 `9a65339` → CI 全绿 → Cloudflare Pages / Render 自动部署
2. ✅ GitHub OAuth App 注册（应用 4110378，callback = `https://offergo.pages.dev/oauth/github`），
   生成 Client ID / Client Secret
3. ✅ Render 环境变量：`GITHUB_OAUTH_CLIENT_ID` / `GITHUB_OAUTH_CLIENT_SECRET`（redirect_uri
   省略，使用 OAuth App 注册的回调地址），部署 `dep-dcf9jrg473hc739tugdg`
4. ✅ 端点探测：`GET /api/auth/oauth/github/url` → `enabled:true` + 正确 authorize URL
5. ✅ **端到端验证通过**（2026-12-13 21:15，桌面 Edge 实测）：
   登录页「使用 GitHub 登录」→ GitHub 授权页（最小 scope 提示正确）→ 授权回跳
   `/oauth/github?code&state` → 新版回调页消费 code → 后端 find-or-create 自动建号
   `w020316` → 平台 JWT 签发 → 导航栏显示用户名进入登录态首页。
   同 GitHub 账号再次登录时走 github_id 命中路径，直接登录。

## 六、边界与已知限制

- Google OAuth 未做：`accounts.google.com` 在部署环境网络不可达（Brevo reCAPTCHA 同因），
  留待网络条件变化
- OAuth 账号没有可用密码：如需密码登录，可通过忘记密码链路（注册邮箱 = GitHub 主邮箱）
  设置密码
- state 存进程内存：Render 单实例部署无影响；多实例横向扩容时需改 Redis（当前 prod 已排除 Redis，
  与封禁缓存的同一权衡）
- 旧版 SPA 缓存的浏览器在 OAuth 回跳时会 404（v1.91.2 等旧 bundle 无该路由）：
  页面自带「立即刷新」横幅，刷新后回调页自动消费 URL 中的 code 完成登录，无需重新授权
