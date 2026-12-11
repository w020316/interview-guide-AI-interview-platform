package com.example.interview.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.retry.support.RetryTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AI 单节点重试「有界」契约守卫（v1.91.5）。
 *
 * <p><b>为什么需要这组测试</b>：{@code OpenAiChatModel.builder()} 不注入 {@code retryTemplate} 时，
 * Spring AI 退回 {@code RetryUtils.DEFAULT_RETRY_TEMPLATE}——<b>10 次尝试 + 指数退避（封顶 180s）</b>，
 * 即「一个节点不可用」被放大成<b>单次调用约 20 分钟</b>。这不是理论风险：
 *
 * <ul>
 *   <li>本地全量 {@code mvn test} 中，{@code AiConfigFallbackTest.emptyChain_aiCallFailsAsBusinessException}
 *       （指向 {@code 127.0.0.1:1}，必然立刻连接失败）<b>单例跑了 32 分钟仍未返回</b>，
 *       jstack 停在 {@code ExponentialBackOffPolicy.backOff → Thread.sleep}；</li>
 *   <li>线上后果更重：重试发生在<b>节点内部</b>，{@code FallbackChatModel} 实现的
 *       「1302/429 退避重试本节点、1305 立即换节点」分流<b>根本轮不到执行</b>；
 *       前端 90s AI 超时先放弃，服务端线程仍在退避睡眠并<b>持续占用
 *       {@code AiConcurrencyGuard} 的全局许可（仅 5 个）</b> → 一个坏节点即可让全站 AI 功能雪崩。</li>
 * </ul>
 *
 * <p>与 R10-F01（无超时挂起）是同一类缺陷的两个面：那次修的是「等多久」，这次修的是「试几次」。
 *
 * <p>本测试同时是<b>门禁</b>（{@link #everyChatModelBuilderInjectsBoundedRetry()}）：
 * 直接扫描源码，凡新增 {@code OpenAiChatModel.builder()} 却忘了 {@code .retryTemplate(...)} 的，
 * 一律判红——因为这类遗漏<b>不会报错、不会告警</b>，只会在某个节点抖动的那天变成线上雪崩。
 */
@DisplayName("AI 单节点重试有界性（防止 Spring AI 默认 10 次指数退避拖垮请求）")
class AiNodeRetryBoundTest {

    /** 源码根目录（测试运行时 cwd = backend/） */
    private static final Path SOURCE_ROOT = Paths.get("src/main/java");

    /**
     * {@code OpenAiChatModel.builder()} 之后允许出现 {@code .retryTemplate(...)} 的最大行距。
     * 取 25 是为了容纳中间的注释块（本仓库习惯在关键构造点写多行原因注释），
     * 同时足够小，不至于把「隔壁另一个 builder」的 retryTemplate 误认成自己的。
     */
    private static final int RETRY_LOOKAHEAD_LINES = 25;

    @Test
    @DisplayName("nodeRetryTemplate：瞬时故障的尝试次数被限制在 nodeMaxAttempts，不会退化成 Spring AI 的 10 次")
    void nodeRetryTemplate_attemptsAreBounded() {
        RetryTemplate template = AiRestClients.nodeRetryTemplate();
        AtomicInteger attempts = new AtomicInteger();

        assertThatThrownBy(() -> template.execute(ctx -> {
            attempts.incrementAndGet();
            throw new TransientAiException("模拟上游 503 / 传输中断");
        })).isInstanceOf(TransientAiException.class);

        assertThat(attempts.get())
                .as("节点层只兜瞬时抖动：首次 + 1 次重试，绝不允许放大成 Spring AI 默认的 10 次")
                .isEqualTo(AiRestClients.nodeMaxAttempts())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("nodeRetryTemplate：4xx（密钥失效 / 参数错）一次都不重试，保留 Spring AI 的 retryOn 语义")
    void nodeRetryTemplate_doesNotRetryNonTransient() {
        RetryTemplate template = AiRestClients.nodeRetryTemplate();
        AtomicInteger attempts = new AtomicInteger();

        // 这条锁的是「只写 maxAttempts + fixedBackoff 会悄悄改变语义」：
        // Spring AI 默认模板带 retryOn(TransientAiException)，4xx 不重试；
        // 漏掉 retryOn 后 RetryTemplate 默认重试所有异常，401 也会白重试一次。
        assertThatThrownBy(() -> template.execute(ctx -> {
            attempts.incrementAndGet();
            throw new NonTransientAiException("模拟上游 401 密钥失效");
        })).isInstanceOf(NonTransientAiException.class);

        assertThat(attempts.get())
                .as("确定性失败（4xx）重试毫无收益，只会白烧一次配额与退避时间")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("nodeRetryTemplate：退避是固定短退避，不是指数退避到 180s")
    void nodeRetryTemplate_backoffIsShortAndFixed() {
        // 直接断言默认值：一旦有人把默认退避调成秒级以上，这条会立刻红。
        assertThat(AiRestClients.DEFAULT_NODE_BACKOFF_MILLIS)
                .as("单节点重试退避必须远小于前端 AI 超时（90s），否则重试本身就是延迟来源")
                .isLessThanOrEqualTo(2_000L);
        assertThat(AiRestClients.nodeBackoffMillis()).isEqualTo(AiRestClients.DEFAULT_NODE_BACKOFF_MILLIS);
    }

    @Test
    @DisplayName("门禁：源码中每个 OpenAiChatModel.builder() 都必须注入有界 retryTemplate")
    void everyChatModelBuilderInjectsBoundedRetry() throws IOException {
        List<String> offenders = new ArrayList<>();

        try (Stream<Path> files = Files.walk(SOURCE_ROOT)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    // 只认真正的代码行：类注释里为了解释缺陷会引用 `OpenAiChatModel.builder()`
                    // 这段文字（本文件、AiRestClients、AiConfig 都有），那不是构造点。
                    if (isCommentLine(lines.get(i)) || !lines.get(i).contains("OpenAiChatModel.builder()")) {
                        continue;
                    }
                    int end = Math.min(lines.size(), i + RETRY_LOOKAHEAD_LINES);
                    boolean hasRetry = false;
                    for (int j = i; j < end; j++) {
                        if (isCommentLine(lines.get(j))) {
                            continue;
                        }
                        if (lines.get(j).contains(".retryTemplate(")) {
                            hasRetry = true;
                            break;
                        }
                        // 遇到下一个 builder 就停，避免把别的构造点的 retryTemplate 算进来
                        if (j > i && lines.get(j).contains("ChatModel.builder()")) {
                            break;
                        }
                    }
                    if (!hasRetry) {
                        offenders.add(SOURCE_ROOT.relativize(file) + ":" + (i + 1));
                    }
                }
            }
        }

        assertThat(offenders)
                .as("这些 ChatModel 构造点没有注入有界 retryTemplate，会退回 Spring AI 默认的"
                        + " 10 次指数退避（单次调用约 20 分钟），并长期占用 AiConcurrencyGuard 许可。"
                        + "修复方式：链式加上 .retryTemplate(AiRestClients.nodeRetryTemplate())")
                .isEmpty();
    }

    /** 注释行判定：javadoc 的 {@code *} 行与 {@code //} 行不算代码。 */
    private static boolean isCommentLine(String line) {
        String trimmed = line.trim();
        return trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*");
    }

    @Test
    @DisplayName("门禁：嵌入模型也必须走同一个重试出口，避免两条链策略各自漂移")
    void embeddingModelUsesSharedRetryTemplate() throws IOException {
        Path aiConfig = SOURCE_ROOT.resolve("com/example/interview/config/AiConfig.java");
        String source = Files.readString(aiConfig, StandardCharsets.UTF_8);

        assertThat(source)
                .as("嵌入模型此前内联了 RetryTemplate.builder().maxAttempts(2)...，"
                        + "与 ChatModel 各写一份会漂移，统一改走 AiRestClients.nodeRetryTemplate()")
                .contains("AiRestClients.nodeRetryTemplate()")
                .doesNotContain("RetryTemplate.builder().maxAttempts(2)");
    }
}
