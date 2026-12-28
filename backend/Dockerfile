# 后端 Dockerfile（适配 Render 免费层 512MB）
# 多阶段构建，减小最终镜像体积
#
# 注意：Render 免费层构建时间有限制（500 分钟/月）
# 此 Dockerfile 优化了构建速度

# ===== 阶段 1：构建 =====
FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /build

# 先复制 pom.xml 与镜像设置，利用 Docker 缓存加速依赖下载
COPY pom.xml .
# 使用阿里云公共镜像（v1.113.0）：Render 构建节点直连 Maven Central 偶发不可达，
# 曾导致「Non-resolvable parent POM」部署失败
COPY settings.xml .
RUN mvn -s settings.xml dependency:go-offline -B

# 再复制源码，仅编译
COPY src ./src
RUN mvn -s settings.xml clean package -DskipTests -B -q

# ===== 阶段 2：运行 =====
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# 安装必要工具
RUN apk add --no-cache curl tzdata && \
    cp /usr/share/zoneinfo/Asia/Shanghai /etc/localtime && \
    echo "Asia/Shanghai" > /etc/timezone

# 复制构建产物
COPY --from=builder /build/target/interview-guide.jar app.jar

# 暴露端口（Render 会注入 PORT 环境变量）
EXPOSE 8080

# JVM 参数（适配 Render 免费层：512MB 内存 + 极低 CPU 配额）
#
# ⚠️ 运行时真正生效的是 Render 上的 JAVA_OPTS 环境变量（见 render.yaml 第 8 节），
#    这里的 ENV 只是「没配环境变量时的默认值」。改参数请**两处同步**。
#
# -XX:TieredStopAtLevel=1（2026-09-22 新增）：JIT 只用 C1、不创建 C2 编译线程。
#   免费层 CPU 被严重限制，冷启动实测 209~488s（中位 ~256s），耗时几乎全在
#   JVM 启动 + Spring 上下文刷新；省下 C2 编译线程的 CPU 争抢能实打实加速启动。
#
# ⚠️ 2026-12-12（Boot 4 迁移，第二次线上部署失败后修复）：Metaspace 128m **不够用了**。
#   实测证据（本地按 prod 的 JVM 参数复现，日志顺序与 Render 完全一致）：
#     Started InterviewGuideApplication → Application run failed:
#     java.lang.OutOfMemoryError: Metaspace → GracefulShutdown → Hikari 关闭
#   二分实测：128m 必失败；144m / 160m / 176m 均可正常启动
#   → Boot 4.1 + Spring AI 2.0 的类元数据比 Boot 3.3 多约 15%，128m 已贴到天花板。
#   现取 192m（相对实测下限留约 33% 余量，覆盖 prod 专属类：
#   PgVectorStore 自动装配 / PostgreSQL 驱动 / Hibernate 7 方言）。
#
#   同时给另外两块「隐式无上限」的原生内存加上限，避免它们在 512MB 容器里失控：
#     -XX:MaxDirectMemorySize=64m  不设时默认等于 -Xmx（220m），Netty/HTTP 客户端
#                                 的直接缓冲可把容器顶爆
#     -XX:ReservedCodeCacheSize=96m 默认 240m 预留（TieredStopAtLevel=1 下实际提交很小）
#   容器 512MB 的分配意图：堆 220m（RAG 500 条的上限按此标定，勿随意下调）
#                          + Metaspace 实测约 145m + 其余原生约 80m。
#
# 已移除 -XX:+UseContainerSupport：它是 JDK 10+ 的默认行为，显式写无收益，
#   且部分 JDK 21 构建（实测本机 Oracle 21.0.8）直接报
#   "Unrecognized VM option 'UseContainerSupport'" 导致 JVM 起不来。
ENV JAVA_OPTS="-Xmx220m -XX:MaxMetaspaceSize=192m -XX:MaxDirectMemorySize=64m -XX:ReservedCodeCacheSize=96m -XX:+UseSerialGC -XX:TieredStopAtLevel=1"
ENV SPRING_PROFILES_ACTIVE=prod

# 启动命令（显式指定 prod profile，避免环境变量未生效）
#
# ⚠️ Metaspace / 直接内存 / CodeCache 三项在 $JAVA_OPTS 之后**再写一遍**是刻意为之：
#    HotSpot 对同名参数「后出现的生效」，这样即使 Render 面板上的 JAVA_OPTS
#    还是旧值（Blueprint 管理的服务改 render.yaml 后需要人工点一次 Sync 才同步到面板），
#    本次部署也不会因旧值 128m 再次启动失败。面板值只影响非冲突参数。
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -XX:MaxMetaspaceSize=192m -XX:MaxDirectMemorySize=64m -XX:ReservedCodeCacheSize=96m -jar app.jar --spring.profiles.active=prod --server.port=${PORT:-8080}"]
