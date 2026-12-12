package com.example.interview.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code application-prod.yml} 的「JPA / 连接池」配置锁（v1.96.0，B-24）。
 *
 * <h2>为什么需要这个测试</h2>
 *
 * <p>生产环境曾经是「Hikari 池 2 + OSIV 开着」。OSIV（open-in-view）会把
 * EntityManager 绑到整个 HTTP 请求上，连接在「查完库 → 调 AI」的整段 AI 调用期间
 * 都被这个 session 占着（出题/评分/简历分析都是 10~240s）。池只有 2 条时，
 * 两个用户同时点「开始面试」，第三个用户的所有请求都要等到 30s 超时。
 *
 * <p>这类缺陷只在生产 profile 暴露（本地/CI 跑的是 local + H2），代码看起来完全正常，
 * 所以必须把「配置本身」锁住：任何一次回退（重新打开 OSIV、把池改回 2）都在 CI 变红。
 */
@DisplayName("application-prod.yml JPA/连接池配置锁（B-24）")
class ProdJpaPoolConfigLockTest {

    /** surefire 的工作目录是模块根（backend/），因此用相对路径即可 */
    private static final Path PROD_YML =
            Path.of("src", "main", "resources", "application-prod.yml");

    @SuppressWarnings("unchecked")
    private Map<String, Object> prodConfig() throws Exception {
        try (InputStream in = Files.newInputStream(PROD_YML)) {
            return new Yaml().loadAs(in, Map.class);
        }
    }

    @SuppressWarnings("unchecked")
    private static Object at(Map<String, Object> root, String... path) {
        Object cur = root;
        for (String key : path) {
            if (!(cur instanceof Map<?, ?> map)) {
                return null;
            }
            cur = map.get(key);
        }
        return cur;
    }

    /** 从 {@code ${ENV:default}} 里取出默认值；没有占位符时原样返回 */
    private static String placeholderDefault(Object raw) {
        String text = String.valueOf(raw);
        int colon = text.indexOf(':');
        int end = text.lastIndexOf('}');
        if (text.startsWith("${") && colon > 0 && end > colon) {
            return text.substring(colon + 1, end);
        }
        return text;
    }

    @Test
    @DisplayName("prod 必须关闭 OSIV：否则 AI 调用期间一直占着池连接")
    void openInViewMustBeDisabled() throws Exception {
        Object value = at(prodConfig(), "spring", "jpa", "open-in-view");
        assertThat(value)
                .as("application-prod.yml 必须显式 spring.jpa.open-in-view: false")
                .isNotNull();
        assertThat(String.valueOf(value))
                .as("OSIV 打开时，长耗时 AI 请求会长时间占用连接，池很容易被打满")
                .isEqualTo("false");
    }

    @Test
    @DisplayName("prod 连接池默认不低于 5，且不再配置 connection-test-query")
    void poolSizeAndValidationAreSane() throws Exception {
        Object raw = at(prodConfig(), "spring", "datasource", "hikari", "maximum-pool-size");
        assertThat(raw).as("必须显式配置 maximum-pool-size").isNotNull();
        int defaultSize = Integer.parseInt(placeholderDefault(raw).trim());
        assertThat(defaultSize)
                .as("池默认值应 ≥ 5（Supabase Session pooler 免费额度 ≥ 15）")
                .isGreaterThanOrEqualTo(5);

        Object testQuery = at(prodConfig(), "spring", "datasource", "hikari", "connection-test-query");
        assertThat(testQuery)
                .as("对 PostgreSQL 配置 connection-test-query 属反模式，会让 Hikari 放弃 JDBC4 isValid()")
                .isNull();
    }
}
