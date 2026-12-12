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
| `AiChainRequestWiringTest` | ✅ S4 修复后 4 项全过（含「诊断拦截器恰好调用 1 次」） |
| `SecurityConfigTest` | ✅ S5 修复后 15 项全过 |
| 全量 1762 项 | ⏳ S6 执行中 |

## 九点五、S4–S5 实施记录（2026-12-11 续）

### S4：上游响应诊断从 Spring 拦截器迁到 OkHttp

| 项 | 内容 |
|---|---|
| 根因 | 2.0 的传输层是官方 OpenAI Java SDK（内部 OkHttp），`ClientHttpRequestInterceptor` 已不在请求链路上，401 响应体重新变成「不可见」 |
| 做法 | `AiResponseDiagnosticInterceptor` 改为实现 `okhttp3.Interceptor`；`AiRestClients` 在建 `SpringAiOpenAiHttpClient` 时统一 `.interceptor(DIAGNOSTIC)`，五条链路（降级链节点 / spring-ai 兜底 / Embedding / 用户自持 Key / Key 连通性测试）自动获得诊断，不再依赖各调用点手工挂载 |
| 关键实现 | 用 `Response.peekBody(64KB)` **非消费式**读快照，替代 1.x「读空 body 再包装」；**SSE 响应完全跳过嗅探**（`peekBody` 会阻塞到流结束，会把流式问答变成同步阻塞）；连接层异常原样上抛 |
| 验证 | `AiResponseDiagnosticInterceptorTest` 重写为 11 项 OkHttp 用例（含「下游仍能读到完整 body」「SSE 不嗅探」「异常上抛」）；`AiChainRequestWiringTest` 4 项全过 |
| 顺带清理 | 删除 `RestClientBuilderCloneExperiment`（其前提「AiConfig 用 clone 挂拦截器」已不存在）；`AiConfig` 里四段讲 RestClient 拦截器的历史注释与两个已无用途的 `RestClient.Builder`/`WebClient.Builder` 入参一并移除 |

### S5：`SecurityConfigTest` 3 项 401 —— 这是**真实生产缺陷**，不是测试问题

| 项 | 内容 |
|---|---|
| 现象 | 带合法 token 访问受保护接口返回 401；管理员访问 `/actuator/metrics` 也 401 |
| 排查证据 | 安全链过滤器顺序正常（`JwtAuthFilter` 在链内），但探针显示 `JwtAuthFilter` 的**执行时刻早于 `FilterChainProxy`**：它作为 `@Component` 被 Boot 额外自动注册成了普通 Servlet 过滤器，先于安全链执行；写入的 `SecurityContext` 随即被安全链首端的 `SecurityContextHolderFilter` 重新加载覆盖为空，而链内那一份又因 `OncePerRequestFilter`「本请求已过滤」被跳过 |
| 为什么 3.x 没炸 | Boot 3.x 安全链（order=-100）先执行 → 链内那份完成认证，链外那份被跳过；Boot 4 的过滤器注册顺序变化后变成「链外先跑」，于是**所有带 Bearer token 的请求都会 401** |
| 修复 | `SecurityConfig` 新增 `FilterRegistrationBean<JwtAuthFilter>` 并 `setEnabled(false)`，禁止重复注册，只保留安全链内的一份 |
| 验证 | `SecurityConfigTest` 15 项全过 |

### S6：全量回归暴露的两个系统性问题（已修）

| 问题 | 现象（首轮全量：1752 项，13 失败 / 271 错误） | 根因 | 修复 |
|---|---|---|---|
| Jackson 2 的 `ObjectMapper` 不再被自动装配 | `ApplicationContextSmokeTest` 上下文加载失败（`knowledgeSeedInitializer → ragSearchService → objectMapper` 注入不到）；271 个 `@WebMvcTest` 切片用例连锁报错 | Boot 4 的 Web 序列化默认换成 **Jackson 3**（`tools.jackson.*`），自动配置只提供 Jackson 3 的 `JsonMapper`，不再有 `com.fasterxml.jackson.databind.ObjectMapper` Bean；本项目 40+ 处业务代码仍直接注入 Jackson 2 的 `ObjectMapper` | pom 增加 Boot 官方兼容模块 **`spring-boot-jackson2`**（提供 Jackson 2 的 `ObjectMapper`/Builder/`@JsonComponent` 自动配置，主应用与测试切片同时生效）。**不是**在自有 `@Configuration` 里 new 一个 Bean——那种写法 `@WebMvcTest` 切片扫不到，切片仍会缺 Bean（已实测） |
| 测试里「预先设置 `SecurityContextHolder`」不再生效 | `AdminControllerTest` 13 项全部 401 | Spring Security 7 的 `SecurityContextHolderFilter` 会用请求仓库加载到的（空）上下文覆盖测试线程预置的认证。**已用 `main` 基线工作树实测确认**：同一测试在 Boot 3.3 上 13/13 通过，属框架行为收紧，不是测试写错 | 该测试改为走真实链路：mock `JwtUtil` + 携带 `Authorization: Bearer`，由 `JwtAuthFilter` 在安全链内完成认证（与线上一致）。其余 30+ 个切片测试不受影响——它们排除了安全自动配置或不加载 `SecurityConfig` |

### 最终验证（S6 完成）

| 项 | 结果 |
|---|---|
| `mvn -o -B -ntp test`（全量） | ✅ **1752 项，0 失败 / 0 错误 / 0 跳过** |
| JaCoCo 0.8.16 `report` + `check` | ✅ `All coverage checks have been met`（跑前删过陈旧的 `%TEMP%/interview-guide-jacoco.exec`） |
| 前端 | 未改动（本轮全部为后端依赖迁移） |
| 分支 | `feat/boot4-springai2`（未合并 `main`、未部署） |

<p>说明：第二轮全量曾出现 3 项 `UserAiKeyServiceTest` 失败（`baseUrl 无法解析有效主机`）。该测试的校验链路会真实解析 `api.x.com` 做 SSRF 判定，属**高强度并发跑测时的 DNS 瞬时失败**，单独重跑 9/9 通过，非代码回归；API Key 与 baseUrl 的校验文案与分支逻辑均未改动。</p>

### S7：线上部署失败与修复（2026-12-12）

首次推送 `main` 后 Render 部署被标记 **failure**（旧实例继续服务），根因不在代码：

| 项 | 内容 |
|---|---|
| 现象 | 全量 1752 项单测通过、CI 后端作业也通过，但 Render 部署失败；`/api/info` 始终是旧版本 |
| 根因 | `application-prod.yml` 的 `spring.autoconfigure.exclude` 仍在排除 Boot 3 的 `org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration`；Boot 4 已把该类迁到 `org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration`。Boot 对「排除不存在/非自动配置类」是**硬失败**：`IllegalStateException: The following classes could not be excluded because they are not auto-configuration classes` |
| 为什么测试没拦住 | 所有测试（含 `ApplicationContextSmokeTest`）走 `local` + H2 配置，**prod 配置从未被任何用例读取** |
| 修复 | 改为 4.x 的真实类名（`DataRedisAutoConfiguration` / `DataRedisRepositoriesAutoConfiguration`） |
| 防复发 | 新增 `ProdAutoConfigurationExcludeTest`：解析真实 `application-prod.yml`，断言 exclude 中每个类都存在于 classpath，并锁定「Redis 自动装配必须继续被排除」 |

### S8：第二次部署失败 —— Metaspace 128m 撑不住（2026-12-12）

Redis 排除项修好后再推，部署仍 failure。这次**应用代码没问题，是 JVM 内存参数到期了**：

| 项 | 内容 |
|---|---|
| 现象 | Render 顶部提示 `Timed out after waiting for internal health check to return a successful response code at: interview-guide-backend.onrender.com:10000/actuator/health`；日志尾部是 `Started InterviewGuideApplication` → `Application run failed: java.lang.OutOfMemoryError: Metaspace` → `GracefulShutdown` → `HikariPool-1 - Shutdown completed` |
| 根因 | `JAVA_OPTS` 里的 `-XX:MaxMetaspaceSize=128m` 是 Boot 3.3 时代的实测值；Boot 4.1 + Spring AI 2.0 的类元数据多出约 15%，128m 已贴天花板。**应用确实跑到连库那一步**，是上下文刷新后段类加载把 Metaspace 撑爆，进程退出 → 健康检查必然超时 |
| 为什么本地看不出 | 本地机器内存充足且默认不设 Metaspace 上限，只有显式按 prod 参数启动才会复现 |
| 修复 | Metaspace 提到 192m（本地二分：128m 必失败，144/160/176m 正常，取 192m 留 33% 余量）；同时给默认等于 `-Xmx` 的 `MaxDirectMemorySize` 和 CodeCache 加上限；移除冗余且部分 JDK 21 构建会直接报 `Unrecognized VM option` 的 `-XX:+UseContainerSupport` |
| 防复发 | `backend/Dockerfile` 的 ENTRYPOINT 在 `$JAVA_OPTS` 之后再写一遍内存参数（HotSpot 同名参数后者生效）——Blueprint 管理的服务改 `render.yaml` 后需人工点 Sync 才同步到面板，这样即便面板仍是旧值 128m 也不会再失败。本地已用「旧面板值 + 尾部覆盖」场景实测通过 |

### S9：第三次部署成功，但 AI 全链路 503（2026-12-12）

`/api/info` 已变成 `Spring Boot 4.1 + Spring AI 2.0`，但 `POST /api/interview/questions` 稳定 503 且只耗时 2~3 秒：

| 项 | 内容 |
|---|---|
| 现象 | 每次请求 4 个节点全部失败，日志：`AI 模型 agnes-primary/agnes-3.0-flash 调用失败，尝试降级：class org.springframework.ai.chat.prompt.DefaultChatOptions cannot be cast to class org.springframework.ai.openai.OpenAiChatOptions` |
| 根因 | Spring AI 2.0 的 `OpenAiChatModel.createRequest(Prompt, boolean)` 是**无条件强转** `(OpenAiChatOptions) prompt.getOptions()`（已用 `javap -c` 核实字节码），而 2.0 的 `ChatClient` 在没有显式模型选项时塞进 Prompt 的是 `DefaultChatOptions`。1.x 由 `ModelOptionsUtils.copyToTarget` 兜住，2.0 已删掉这条兼容路径（只剩 `mergeOption`） |
| 为什么测试没拦住 | 全部 AI 单测都用 mock `ChatModel`，请求在进入真实 `OpenAiChatModel` 之前就被拦掉；`ApplicationContextSmokeTest` 只验证上下文能起来。**这一条只有真机调用能暴露** |
| 修复 | `FallbackChatModel#promptFor(节点, Prompt)`：用节点自己的默认选项 `mutate()` 派生 Builder 重建选项，只搬运通用采样参数（temperature / maxTokens / topP / topK / 惩罚项 / stop），**刻意不透传 model**（否则降级链所有节点会被打到同一个模型名上）；`SelfKeyAwareChatModel` 的自持 Key 路径同步适配 |
| 验证 | 新增 3 项单测（含「选项类型一致时原样透传」「stream 路径同样适配」）；全量 1757 项回归通过；本地用真实密钥端到端调用出题接口返回 200（Agnes 失败后按预期降级到 NVIDIA） |

### 下一步

1. ~~合并 `feat/boot4-springai2` → `main` 与线上灰度部署~~：已完成，线上 `a69fa1c` 起为 Boot 4.1；
2. 三项冒烟已完成：`/api/info` 200（描述为 Spring Boot 4.1 + Spring AI 2.0 / Java 21）、`/api/interview/questions` 200（10s）、`/api/interview/evaluate` 200（5.5s，返回结构化评分）；
3. 遗留观察项：Agnes 免费档经常 429 限流（日志 `You've reached the API rate limit for free users`），现由 NVIDIA / 智谱节点接管，属既有降级设计；若长期高频可考虑调低 `agnes-primary` 的 RPM 或提高后两位的权重。

## 十、来源


- [Maven Central · spring-boot-starter-parent 元数据](https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-starter-parent/maven-metadata.xml)（最新 4.2.0，3.x 末版 3.5.16）
- [Maven Central · spring-ai-bom 元数据](https://repo1.maven.org/maven2/org/springframework/ai/spring-ai-bom/maven-metadata.xml)（最新 2.1.0，2.0 线 2.0.3）
- [Maven Central · springdoc-openapi-starter-webmvc-ui 元数据](https://repo1.maven.org/maven2/org/springdoc/springdoc-openapi-starter-webmvc-ui/maven-metadata.xml)（最新 3.2.1）
- [Spring Boot 3.5.16 发布公告（3.5 OSS 支持结束）](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/)
- [Spring AI 2.0.0 GA 公告（基于 Boot 4.0/4.1 + Framework 7）](https://spring.io/blog/2026/06/12/spring-ai-2-0-0-GA-available-now/)
- [Spring AI 2.1.0-M1 公告（基线升至 Boot 4.2）](https://spring.io/blog/2026/09/25/spring-ai-2-1-0-M1-available-now/)
- [Spring AI Upgrade Notes](https://docs.spring.io/spring-ai/reference/upgrade-notes.html)
- [Introducing Jackson 3 support in Spring](https://spring.io/blog/2025/10/07/introducing-jackson-3-support-in-spring/)
