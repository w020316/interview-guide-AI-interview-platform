# 依赖升级评估：Spring Boot 4.1 + Spring AI 2.0（2026-12-11）

> 结论：**可行**，但这是一次「整代迁移」——Boot 3.x 与 Spring AI 2.x 互不兼容，没法与 AI 单独升级。
> 本文件是动手前的评审材料：目标坐标、影响面清单、分步方案、验证与回滚、风险与未决项。

## 一、为什么必须动

| 组件 | 当前 | 该线最后一版 | 最新稳定 | 支持状态 |
|---|---|---|---|---|
| Spring Boot | 3.3.13 | 3.5.16 | 4.2.0（4.1.3 亦可） | 3.5 的 OSS 支持已于 **2026-06-30 结束**；3.3 更早 |
| Spring AI | 1.1.8 | 1.1.8 | 2.1.0（2.0.3 亦可） | 1.x 只能配 Boot 3；2.0 要求 Boot 4.0/4.1；2.1 要求 Boot 4.2 |

依据：Maven Central `maven-metadata.xml`（2026-12-11 实测）、Spring 官方 3.5.16 停维护公告、Spring AI 2.0 GA 公告。

## 二、目标坐标（B 稳态路线）

```xml
<parent> org.springframework.boot:spring-boot-starter-parent **4.1.3** </parent>
<spring-ai.version>**2.0.3**</spring-ai.version>     <!-- 2.0 GA 已稳定半年 -->
<springdoc.version>**3.2.1**</springdoc.version>     <!-- Boot 4 需 3.x，2.6.0 会启动失败 -->
```

同时**删除** `pom.xml:37-40` 的四组版本覆盖（tomcat/postgres/logback/netty）——
它们是为 3.3.13 打 CVE 补丁用的，Boot 4 自带更新版本，保留反而会压住新版本。

## 三、影响面（本项目实测，非估算）

| 区域 | 规模 | 关键文件 |
|---|---|---|
| AI 调用层 | **24 个主代码文件 + 16 个测试** import `org.springframework.ai` | `config/AiConfig.java`、`ai/FallbackChatModel.java`、`ai/SelfKeyAwareChatModel.java`、`service/UserAiKeyService.java` |
| Jackson | **5 文件 / 8 处** `com.fasterxml.jackson` | `common/Result.java`、`controller/AgentController.java`、`ai/DisableThinkingInterceptor.java`、`config/AiRateLimitConfig.java` |
| OpenAPI | 1 处坐标 | `springdoc-openapi-starter-webmvc-ui` 2.6.0 → 3.x |
| 构建 | 父 POM + 4 组属性覆盖 | `backend/pom.xml:9-10、22、37-40` |
| 测试网 | 后端 1762 项 | 其中 AI 相关 16 个测试类需逐个复核 |

### 3.1 高风险点（按风险从高到低）

1. **`OpenAiChatModel.builder()` 三处**：`AiConfig.java:235`、`AiConfig.java:305`、`SelfKeyAwareChatModel.java:149`、`UserAiKeyService.java:170`。
   2.0 的 OpenAI 集成走新 SDK（`OpenAI Java SDK Transition`），builder 入参（`OpenAiApi` 构造、`RestClient.Builder`、`retryTemplate`）可能全部变更。
   → **这是整个升级最可能返工的地方**，建议第一步就单独验证。
2. **`DisableThinkingInterceptor`**：它是为「1.0 的 `OpenAiChatOptions` 没有 `extraBody`」写的补丁（类注释已写明）。
   2.x 原生支持 extraBody，该拦截器可能变成无效代码，需要删除或改写。
3. **`ChatOptions` 不可变**：`FallbackChatModel:397`、`SelfKeyAwareChatModel:197` 的 `getDefaultOptions()` 实现要按 2.0 的「Options Immutability and Default Values」调整。
4. **Jackson 3**：Boot 4 默认 `tools.jackson.*`。可选两条路：
   - 先用 `spring-boot-jackson2` 兼容层保住编译（改动最小），后续单独迁；
   - 直接迁 8 处 import（干净，但要连 `JsonMapper` 语义一起改）。
5. **springdoc 3.x**：2.6.0 与 Boot 4 不兼容，必须同步换，否则应用起不来。

### 3.2 低风险（比预估好）

- **向量库**：项目实际用的是自研 `PersistentSimpleVectorStore`，没有直接用 `PgVectorStore`；`spring-ai-starter-vector-store-pgvector` 仅作依赖存在。
  只要 `EmbeddingModel` 接口签名不变，RAG 链路风险可控。
- **AI 业务调用**：`ChatClient.prompt()...call()` 这类基础用法在 2.x 仍保留（`ChatClient Options Now Require a Builder` 只影响传 Options 的方式，项目已是 builder 写法）。

## 四、分步迁移方案（每步独立提交、独立验证）

| 步骤 | 内容 | 完成判据 |
|---|---|---|
| S1 依赖切换 | 父 POM 4.1.3、AI BOM 2.0.3、springdoc 3.2.1、删除四组版本覆盖 | `mvn -U compile` 通过（需联网拉新包） |
| S2 Jackson 决策 | 先挂 jackson2 兼容层保证可编译；或直接迁 `tools.jackson` | `mvn compile` 通过；`Result` 序列化行为不变 |
| S3 OpenAI 模型构造 | 按 2.x 新 SDK 重写三处 `OpenAiChatModel.builder()` 与 `OpenAiChatOptions` | 单测 `AiConfigFallbackTest`、`SelfKeyAwareChatModelTest`、`FallbackChatModelTest` 通过 |
| S4 拦截器与降级链 | 评估 `DisableThinkingInterceptor` 去留；验证多节点降级、用户自持 Key 链路 | 三个相关测试类通过 + 本地实网调用一次成功 |
| S5 配置键核对 | `spring.ai.*` 键名逐项对照 2.x 文档；启动自检 `ApplicationContextSmokeTest` | 上下文启动成功、`/api/info` 正常 |
| S6 全量回归 | 1762 项后端测试 + 前端不受影响（前端独立部署） | 全绿；无新增失败 |
| S7 部署灰度 | 先部署 Render，观察启动时间/内存/AI 成功率；再做三条 AI 主链路手工冒烟 | 线上冒烟通过后保留 24h 观察 |

**分支策略**：在 `feat/boot4-springai2` 上做，全部通过后才合 `main`；任一步失败可单独 revert 该步。

## 五、验证与回滚

- 回归门禁沿用现有 CI：后端 `mvn test`、前端不变；
- 冒烟清单：注册/登录 → 简历分析 → 出题 → 回答评估 → RAG 问答（各一次真实调用）；
- 回滚：Render 回滚到上一 commit 的镜像即可；数据库无 schema 变更，回滚无数据风险。

## 六、风险表

| 风险 | 概率 | 影响 | 对策 |
|---|---|---|---|
| OpenAI SDK 换代导致三处 builder 编译/行为不符 | 高 | AI 全链路 | S3 单独做、单独测；必要时改用自建 `RestClient` 直连（项目已有 `AiRestClients` 基础） |
| Jackson 3 语义差异（`JsonMapper` 不可变、配置项迁移） | 中 | JSON 序列化/反序列化 | 先挂兼容层；逐接口比对响应体 |
| springdoc 3.x 与 Boot 4.1 版本错配 | 中 | 启动失败 | 按 springdoc 官方兼容矩阵确认 3.2.1；起不来再降 3.0.x |
| Render 免费层 512MB 内存不足 | 低–中 | 部署失败/OOM | 升级后对比启动内存；必要时降 JVM 堆参数 |
| Boot 4 移除/改名的自动配置 | 中 | 局部功能静默失效 | 依赖 `ApplicationContextSmokeTest` + 逐模块冒烟 |
| 升级期间线上仍在 3.3.13（EOL） | 确定 | 无新 CVE 补丁 | 升级窗口尽量短；期间不改 AI 依赖版本 |

## 七、关于「换掉 Spring AI」

不建议换（LangChain4j 等）。理由：

1. 项目只用到「对话 + 向量检索」，Spring AI 2.x 完全覆盖；
2. 换框架 = 重写 24 个主文件 + 16 个测试 + 向量层适配，且失去 Spring 原生自动装配；
3. 真正的诉求是「版本可控」，用一层自有 `AiGateway` 接口收敛即可，成本远低于换框架。

## 八、待实测确认（动手前先验，不臆断）

1. `spring-ai-starter-vector-store-pgvector` 在 2.0.3 的坐标是否保留；
2. `spring-boot-jackson2` 兼容层在 4.1.3 是否仍提供；
3. springdoc 3.2.1 对 Boot 4.1.3 的官方兼容声明；
4. Boot 4.1.3 在 Render 免费层的实际启动内存与时间。

## 九、实施记录（S1–S3，2026-12-11 执行）

分支：`feat/boot4-springai2`（未合并）

### 已完成

| 步骤 | 实际改动 |
|---|---|
| S1 依赖 | parent → 4.1.3；`spring-ai` → 2.0.3；`springdoc` → 3.2.1；删除 tomcat/postgres/logback/netty 四组覆盖；**新增** `okhttp.version=4.12.0`（Boot 4 BOM 不再管理 okhttp）；**新增** `spring-boot-webmvc-test`、`spring-boot-data-jpa-test` 两个测试切片依赖；JaCoCo 0.8.12 → 0.8.16 |
| S2 Jackson | **未动**：Jackson 2 仍可编译（pom 显式声明 jackson-databind），Boot 4 的 Jackson 3 迁移留到后续步骤 |
| S3 AI 模型构造 | 重写 `AiRestClients`：从 `RestClient + RetryTemplate` 改为官方 SDK `OpenAIClient`（`SpringAiOpenAiHttpClient` + `ClientOptions`，超时/重试上限在 ClientOptions 上设置）；`AiConfig`、`SelfKeyAwareChatModel`、`UserAiKeyService`、`AgentService` 四处适配；`ChatClient.options(...)` 改为传 Builder |

### 迁移中确认的事实（与文档预估的差异）

1. **`OpenAiApi` 已不存在**：`OpenAiChatModel.Builder` 只接受 `com.openai.client.OpenAIClient`，且构造时 **即使注入了 client，`build()` 仍会校验 `OpenAiChatOptions` 里的 apiKey**，缺省直接抛
   `IllegalStateException: At least one credential source must be specified` —— 必须同时 `options.apiKey(() -> key)`。
2. **两个 1.x 补丁可以删除**：`DisableThinkingInterceptor`（改为 2.0 原生 `options.extraBody({"thinking":{"type":"disabled"}})`）、
   `VersionPathRewriteInterceptor`（改为在 `AiRestClients.versionedBaseUrl` 里直接算版本段，因为官方 SDK 不再硬拼 `/v1`）。两个类与对应测试已移除。
3. **测试注解整体迁移**：`@WebMvcTest`/`@AutoConfigureMockMvc` → `org.springframework.boot.webmvc.test.autoconfigure.*`（33 个文件）；
   `@MockBean` → `@MockitoBean`（`org.springframework.test.context.bean.override.mockito`）；`@DataJpaTest` → `org.springframework.boot.data.jpa.test.autoconfigure.*`（5 个文件）。
4. **Framework 7 接口收紧**：`HttpRequest` 新增 `getAttributes()`；`NoResourceFoundException` 构造器多一个参数 —— 已修测试侧实现。
5. **JaCoCo 报 `Unknown block type c0`**：不是版本问题，是 `${java.io.tmpdir}/interview-guide-jacoco.exec` **陈旧数据**导致；删除该文件后 report/check 恢复正常。

### 当前验证状态

| 项 | 结果 |
|---|---|
| `mvn compile` | ✅ 通过 |
| `mvn test-compile` | ✅ 通过 |
| `AiConfigFallbackTest` / `SelfKeyAwareChatModelTest` / `FallbackChatModelTest` / `AiRestClientsTest` | ✅ **51 项全部通过** |
| `AiChainRequestWiringTest` | ❌ 1 项失败：仍断言「诊断拦截器恰好调用 1 次」，而该拦截器已随 RestClient 一起退场 → S4 补回（计划挂到 OkHttp 拦截器） |
| `SecurityConfigTest` | ❌ 3 项失败：`/actuator/metrics` 与带合法 token 的受保护接口返回 401 而非 200/403 → 疑似 Spring Security 7 的测试切片装配变化，需 S5 排查 |
| 全量 1762 项 | 未执行（S6） |

### 下一步（S4–S6）

1. S4：把响应诊断挂到 `SpringAiOpenAiHttpClient.builder().interceptor(...)`，恢复「401 原文可读」能力，并让 `AiChainRequestWiringTest` 重新成立；
2. S5：排查 `SecurityConfigTest` 的 401 回归（优先看 `@WebMvcTest` 切片是否还需引入 security 测试自动配置）；
3. S6：全量回归 → 修完剩余失败 → 灰度部署 Render。

## 十、来源


- [Maven Central · spring-boot-starter-parent 元数据](https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-starter-parent/maven-metadata.xml)（最新 4.2.0，3.x 末版 3.5.16）
- [Maven Central · spring-ai-bom 元数据](https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-bom/maven-metadata.xml)（最新 2.1.0，2.0 线 2.0.3）
- [Maven Central · springdoc-openapi-starter-webmvc-ui 元数据](https://repo1.maven.org/maven2/org/springdoc/springdoc-openapi-starter-webmvc-ui/maven-metadata.xml)（最新 3.2.1）
- [Spring Boot 3.5.16 发布公告（3.5 OSS 支持结束）](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/)
- [Spring AI 2.0.0 GA 公告（基于 Boot 4.0/4.1 + Framework 7）](https://spring.io/blog/2026/06/12/spring-ai-2-0-0-GA-available-now/)
- [Spring AI 2.1.0-M1 公告（基线升至 Boot 4.2）](https://spring.io/blog/2026/09/25/spring-ai-2-1-0-M1-available-now/)
- [Spring AI Upgrade Notes](https://docs.spring.io/spring-ai/reference/upgrade-notes.html)
- [Introducing Jackson 3 support in Spring](https://spring.io/blog/2025/10/07/introducing-jackson-3-support-in-spring/)
