package com.example.interview.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.util.ClassUtils;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code application-prod.yml} 中 {@code spring.autoconfigure.exclude} 的配置锁。
 *
 * <h2>为什么必须有这个测试（2026-12-12 线上真实事故）</h2>
 *
 * <p>Boot 4 迁移时全量单测 1752 项全绿、CI 的后端作业也通过，但 Render 部署**失败**：
 * {@code application-prod.yml} 里仍在排除 Boot 3 的
 * {@code org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration}，
 * 而 4.x 已把该类迁到 {@code org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration}。
 *
 * <p>Boot 对「排除一个不存在或不是自动配置类的类名」是<b>硬失败</b>：
 * <pre>
 * IllegalStateException: The following classes could not be excluded because
 * they are not auto-configuration classes: [...]
 * </pre>
 * 于是应用起不来 → 健康检查失败 → 部署被标记 failure，旧实例继续对外服务。
 *
 * <p>根因不是代码，而是<b>prod 配置从未被任何测试读取</b>（本地测试跑 local/H2 配置）。
 * 本测试直接解析真实 yml（不启动 Spring 上下文，毫秒级），把这类「配置指向不存在的类」
 * 变成编译期一样的红灯，避免同类问题再次只在线上暴露。
 */
@DisplayName("application-prod.yml 自动配置排除项配置锁")
class ProdAutoConfigurationExcludeTest {

    /** surefire 的工作目录是模块根（backend/），因此用相对路径即可 */
    private static final Path PROD_YML =
            Path.of("src", "main", "resources", "application-prod.yml");

    /** 读取 spring.autoconfigure.exclude 列表（缺失时返回空列表） */
    @SuppressWarnings("unchecked")
    private static List<String> excludedClasses() throws Exception {
        try (InputStream in = Files.newInputStream(PROD_YML)) {
            Map<String, Object> root = new Yaml().load(in);
            Map<String, Object> spring = (Map<String, Object>) root.get("spring");
            Map<String, Object> autoconfigure = spring == null
                    ? null : (Map<String, Object>) spring.get("autoconfigure");
            Object exclude = autoconfigure == null ? null : autoconfigure.get("exclude");
            return exclude == null ? List.of() : (List<String>) exclude;
        }
    }

    @Test
    @DisplayName("exclude 中的每个类都必须真实存在于 classpath（Boot 4 对无效排除项是硬失败）")
    void everyExcludedClassExistsOnClasspath() throws Exception {
        List<String> excludes = excludedClasses();

        assertThat(excludes)
                .as("application-prod.yml 应保留 Redis 自动配置的排除项")
                .isNotEmpty();

        for (String name : excludes) {
            assertThat(ClassUtils.isPresent(name, getClass().getClassLoader()))
                    .as("""
                            application-prod.yml 排除了不存在（或已迁包）的自动配置类：%s
                            后果不是降级而是**应用启动失败**（IllegalStateException），
                            Render 健康检查随之失败、部署标记 failure。
                            请把它改成当前 Boot 版本的真实类名（可从 IDE 或 jar 内查找）。""",
                            name)
                    .isTrue();
        }
    }

    @Test
    @DisplayName("Redis 自动装配仍被排除（Upstash 不可达时不得拖垮整个应用启动）")
    void redisAutoConfigurationStillExcluded() throws Exception {
        List<String> excludes = excludedClasses();

        assertThat(excludes)
                .as("Redis 仅用于 AI 响应缓存：其自动装配一旦急切解析 REDIS_URL 失败，"
                        + "会导致整个上下文无法启动（历史上表现为「永远冷启动」）")
                .anyMatch(name -> name.endsWith("DataRedisAutoConfiguration"))
                .anyMatch(name -> name.endsWith("DataRedisRepositoriesAutoConfiguration"));
    }
}
