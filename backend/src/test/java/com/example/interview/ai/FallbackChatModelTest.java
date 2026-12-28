package com.example.interview.ai;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 多模型降级链 ChatModel 单测
 *
 * <p>覆盖：主模型成功不降级、主模型失败自动降级、全链失败抛 BusinessException、
 * 流式调用（成功/降级/中途失败不降级）、默认选项透传与 toString。
 */
@DisplayName("多模型降级链测试")
class FallbackChatModelTest {

    private final ChatModel primary = mock(ChatModel.class);
    private final ChatModel secondary = mock(ChatModel.class);

    private static ChatResponse response(String text) {
        return new ChatResponse(List.of(new Generation(new org.springframework.ai.chat.messages.AssistantMessage(text))));
    }

    @Test
    @DisplayName("call: 空降级链直接拒绝构造")
    void emptyChain_rejected() {
        assertThatThrownBy(() -> new FallbackChatModel(List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("降级链不能为空");
    }

    @Test
    @DisplayName("call: 主模型成功不触发降级")
    void call_primarySuccess() {
        when(primary.call(any(Prompt.class))).thenReturn(response("主模型回答"));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        assertThat(model.call(new Prompt("问")).getResult().getOutput().getText()).isEqualTo("主模型回答");
        verify(secondary, times(0)).call(any(Prompt.class));
    }

    @Test
    @DisplayName("call: 主模型失败自动降级到备模型")
    void call_primaryFails_fallsBack() {
        when(primary.call(any(Prompt.class))).thenThrow(new RuntimeException("限流 429"));
        when(secondary.call(any(Prompt.class))).thenReturn(response("备模型回答"));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        assertThat(model.call(new Prompt("问")).getResult().getOutput().getText()).isEqualTo("备模型回答");
        verify(secondary, times(1)).call(any(Prompt.class));
    }

    @Test
    @DisplayName("call: 全链失败抛 BusinessException（U1 业务语义）")
    void call_allFail_businessException() {
        when(primary.call(any(Prompt.class))).thenThrow(new RuntimeException("超时"));
        when(secondary.call(any(Prompt.class))).thenThrow(new RuntimeException("网关 502"));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        assertThatThrownBy(() -> model.call(new Prompt("问")))
                .isInstanceOf(com.example.interview.common.BusinessException.class)
                .hasMessageContaining("AI 服务暂时不可用")
                .hasRootCauseInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("stream: 主模型流式成功不降级")
    void stream_primarySuccess() {
        when(primary.stream(any(Prompt.class))).thenReturn(Flux.just(response("流式A"), response("流式B")));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        assertThat(model.stream(new Prompt("问")).collectList().block(Duration.ofSeconds(5))).hasSize(2);
        verify(secondary, times(0)).stream(any(Prompt.class));
    }

    @Test
    @DisplayName("stream: 主模型流式失败（未发出 token）自动降级")
    void stream_primaryFails_fallsBack() {
        when(primary.stream(any(Prompt.class))).thenReturn(Flux.error(new RuntimeException("主模型挂了")));
        when(secondary.stream(any(Prompt.class))).thenReturn(Flux.just(response("备流式")));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        assertThat(model.stream(new Prompt("问")).collectList().block(Duration.ofSeconds(5))).hasSize(1);
        verify(secondary, times(1)).stream(any(Prompt.class));
    }

    @Test
    @DisplayName("stream: 主模型发出 token 后中途失败，不降级（P2 修复）")
    void stream_midStreamFailure_noFallback() {
        when(primary.stream(any(Prompt.class)))
                .thenReturn(Flux.just(response("前半段")).concatWith(Flux.error(new RuntimeException("中途断流"))));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        assertThatThrownBy(() -> model.stream(new Prompt("问")).collectList().block(Duration.ofSeconds(5)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("中途断流");
        verify(secondary, times(0)).stream(any(Prompt.class));
    }

    @Test
    @DisplayName("stream: 全链流式失败向上传播错误")
    void stream_allFail_propagatesError() {
        when(primary.stream(any(Prompt.class))).thenReturn(Flux.error(new RuntimeException("主挂")));
        when(secondary.stream(any(Prompt.class))).thenReturn(Flux.error(new RuntimeException("备挂")));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        assertThatThrownBy(() -> model.stream(new Prompt("问")).collectList().block(Duration.ofSeconds(5)))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("getDefaultOptions: 透传主模型默认选项；toString 含模型名单")
    void defaultOptions_andToString() {
        ChatOptions options = ChatOptions.builder().temperature(0.7).build();
        when(primary.getDefaultOptions()).thenReturn(options);
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("gpt-x", "glm-y"));

        assertThat(model.getDefaultOptions()).isSameAs(options);
        assertThat(model.toString()).isEqualTo("FallbackChatModel[gpt-x, glm-y]");
    }

    // ─────────── 失败诊断（2026-09-19 真机验证：上游错误被吞成笼统 503）───────────

    @Test
    @DisplayName("describeFailure: 从多层包装中挖出上游错误原文（HTTP 200 + error 体的典型形态）")
    void describeFailure_extractsUpstreamError() {
        // 真实形态：上游以 200 返回 {"error":{"message":"Invalid token"}}，
        // Spring AI 反序列化失败，把原文埋成 Jackon 的 cause 消息
        Throwable root = new RuntimeException(
                "Cannot deserialize value of type `OpenAiApi$ChatCompletion` "
                        + "from Object value (token `JsonToken.START_OBJECT`); "
                        + "content: {\"error\":{\"message\":\"Invalid token (request id: abc)\"}");
        Throwable mid = new RuntimeException(
                "Error while extracting response for type [OpenAiApi$ChatCompletion] "
                        + "and content type [application/json;charset=utf-8]", root);

        String detail = FallbackChatModel.describeFailure(mid);

        // 关键：必须命中含上游错误关键字的那一层，而不是外层的无信息量包装
        assertThat(detail).contains("Invalid token");
    }

    @Test
    @DisplayName("describeFailure: 额度耗尽 / 模型名错误同样可辨认")
    void describeFailure_recognizesQuotaAndModelErrors() {
        assertThat(FallbackChatModel.describeFailure(
                new RuntimeException("wrapped", new IllegalStateException(
                        "{\"error\":{\"message\":\"insufficient balance\"}} (quota exceeded)"))))
                .contains("insufficient balance");

        assertThat(FallbackChatModel.describeFailure(
                new RuntimeException("wrapped", new IllegalStateException(
                        "The model `glm-9.9-turbo` does not exist"))))
                .contains("model");
    }

    @Test
    @DisplayName("describeFailure: 无 cause 链时回退到自身消息；空消息回退到类名")
    void describeFailure_fallbacks() {
        assertThat(FallbackChatModel.describeFailure(new RuntimeException("连接被拒绝")))
                .isEqualTo("连接被拒绝");
        assertThat(FallbackChatModel.describeFailure(new RuntimeException())).isNotEmpty();
    }

    @Test
    @DisplayName("describeFailure: 超长消息被截断，避免日志被大段 JSON 淹没")
    void describeFailure_truncatesLongMessage() {
        String huge = "x".repeat(3000);
        String detail = FallbackChatModel.describeFailure(new RuntimeException(huge));
        assertThat(detail.length()).isLessThanOrEqualTo(504);
        assertThat(detail).endsWith("...");
    }

    @Test
    @DisplayName("call: 全链失败时抛 BusinessException（503 语义），且不因诊断逻辑改变行为")
    void call_allFail_throwsBusinessException() {
        when(primary.call(any(Prompt.class)))
                .thenThrow(new RuntimeException("Error while extracting response",
                        new IllegalStateException("{\"error\":{\"message\":\"Invalid token\"}}")));
        when(secondary.call(any(Prompt.class))).thenThrow(new RuntimeException("备挂"));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        assertThatThrownBy(() -> model.call(new Prompt("问")))
                .isInstanceOf(com.example.interview.common.BusinessException.class)
                .hasMessageContaining("AI 服务暂时不可用");
    }

    // ────────────── 空正文防护（2026-09-20 免费模型实测发现）──────────────
    // 背景：智谱 glm-4.7-flash / glm-4.5-flash 默认开启思考模式，reasoning_content
    // 吃光 max_tokens 后 content 返回空字符串。HTTP 200 + usage 正常，Spring AI 不抛异常。
    // 若照原样返回，用户会拿到「成功状态下的空白答案」——比报错更糟。

    @Test
    @DisplayName("call: 主模型返回空正文时应降级，而不是把空答案当成功返回")
    void call_emptyContent_degradesToNextModel() {
        when(primary.call(any(Prompt.class))).thenReturn(response(""));       // 假成功：空正文
        when(secondary.call(any(Prompt.class))).thenReturn(response("正常答案"));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        ChatResponse resp = model.call(new Prompt("问"));

        assertThat(resp.getResult().getOutput().getText()).isEqualTo("正常答案");
        verify(secondary, times(1)).call(any(Prompt.class));
    }

    @Test
    @DisplayName("call: 仅空白字符的正文同样判为不可用")
    void call_blankContent_degrades() {
        when(primary.call(any(Prompt.class))).thenReturn(response("   \n\t "));
        when(secondary.call(any(Prompt.class))).thenReturn(response("兜底答案"));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        assertThat(model.call(new Prompt("问")).getResult().getOutput().getText())
                .isEqualTo("兜底答案");
    }

    @Test
    @DisplayName("call: 全链都返回空正文时抛 BusinessException，绝不返回空答案")
    void call_allEmptyContent_throwsBusinessException() {
        when(primary.call(any(Prompt.class))).thenReturn(response(""));
        when(secondary.call(any(Prompt.class))).thenReturn(response(""));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        assertThatThrownBy(() -> model.call(new Prompt("问")))
                .isInstanceOf(com.example.interview.common.BusinessException.class)
                .hasMessageContaining("AI 服务暂时不可用");
    }

    @Test
    @DisplayName("hasUsableContent: null 结构、null 文本、空串、空白一律判不可用")
    void hasUsableContent_rejectsEmptyStructures() {
        assertThat(FallbackChatModel.hasUsableContent(null)).isFalse();
        assertThat(FallbackChatModel.hasUsableContent(response(""))).isFalse();
        assertThat(FallbackChatModel.hasUsableContent(response("  "))).isFalse();
        assertThat(FallbackChatModel.hasUsableContent(response("有内容"))).isTrue();
    }

    // ────── 流式路径空正文防护（v1.34.1 P1 修复回归）──────
    // 背景：空正文判定此前只加在 call 路径，stream 路径漏改——上游「思考模式耗尽 max_tokens」
    // 返回 HTTP 200 + 空正文时，用户会看到「成功状态下的空白回答」且无任何错误提示。
    // 两条路径的判据现统一为 hasUsableContent。

    @Test
    @DisplayName("stream: 主模型流为空正文时应降级，而不是把空白回答当成功返回（P1 回归）")
    void stream_primaryEmptyContent_degradesToNextModel() {
        when(primary.stream(any(Prompt.class))).thenReturn(Flux.just(response("")));
        when(secondary.stream(any(Prompt.class))).thenReturn(Flux.just(response("备流式正文")));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        List<ChatResponse> out = model.stream(new Prompt("问")).collectList().block(Duration.ofSeconds(5));

        assertThat(out).hasSize(1);
        assertThat(out.get(0).getResult().getOutput().getText()).isEqualTo("备流式正文");
        verify(secondary, times(1)).stream(any(Prompt.class));
    }

    @Test
    @DisplayName("stream: 纯空白正文同样触发降级")
    void stream_blankContent_degrades() {
        when(primary.stream(any(Prompt.class))).thenReturn(Flux.just(response("   \n\t ")));
        when(secondary.stream(any(Prompt.class))).thenReturn(Flux.just(response("兜底")));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        List<ChatResponse> out = model.stream(new Prompt("问")).collectList().block(Duration.ofSeconds(5));

        assertThat(out).hasSize(1);
        assertThat(out.get(0).getResult().getOutput().getText()).isEqualTo("兜底");
    }

    @Test
    @DisplayName("stream: 全链都返回空正文时抛 BusinessException（503 语义），不返回空白")
    void stream_allEmptyContent_throwsBusinessException() {
        when(primary.stream(any(Prompt.class))).thenReturn(Flux.just(response("")));
        when(secondary.stream(any(Prompt.class))).thenReturn(Flux.just(response("")));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        assertThatThrownBy(() -> model.stream(new Prompt("问")).collectList().block(Duration.ofSeconds(5)))
                .isInstanceOf(com.example.interview.common.BusinessException.class)
                .hasMessageContaining("AI 服务暂时不可用");
    }

    @Test
    @DisplayName("stream: 空正文 chunk 被过滤，下游只收到有内容的 token")
    void stream_emptyChunksFilteredOut() {
        when(primary.stream(any(Prompt.class))).thenReturn(Flux.just(
                response(""), response("  "), response("第一个字"), response("后续内容")));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        List<ChatResponse> out = model.stream(new Prompt("问")).collectList().block(Duration.ofSeconds(5));

        assertThat(out).hasSize(2);
        assertThat(out.get(0).getResult().getOutput().getText()).isEqualTo("第一个字");
        assertThat(out.get(1).getResult().getOutput().getText()).isEqualTo("后续内容");
        verify(secondary, times(0)).stream(any(Prompt.class));
    }

    @Test
    @DisplayName("stream: 首节点空正文→降级中途失败时仍向上传播错误（不吞异常）")
    void stream_emptyThenFailure_propagatesError() {
        when(primary.stream(any(Prompt.class))).thenReturn(Flux.just(response("")));
        when(secondary.stream(any(Prompt.class)))
                .thenReturn(Flux.error(new RuntimeException("备节点不可用")));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("主", "备"));

        assertThatThrownBy(() -> model.stream(new Prompt("问")).collectList().block(Duration.ofSeconds(5)))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("备节点不可用");
    }

    // ══════════ v1.48.0（第六轮 P1）：按厂商 RPM 令牌桶 + 错误码语义 ══════════

    /** 记录退避等待时长（免真实等待），用于断言「退避后重试本节点」 */
    private FallbackChatModel withPolicy(List<ChatModel> delegates, List<String> names,
                                         List<String> keys, AiRateLimiter limiter,
                                         List<Long> sleeps, int maxRetries) {
        return new FallbackChatModel(delegates, names, keys, limiter, sleeps::add, maxRetries);
    }

    @Test
    @DisplayName("classifyFailure: 1305 平台过载 / 1302 与 429 账户限流 / 其它")
    void classifyFailure_kinds() {
        assertThat(FallbackChatModel.classifyFailure(new RuntimeException(
                "{\"error\":{\"code\":\"1305\",\"message\":\"该模型当前访问量过大\"}}")))
                .isEqualTo(FallbackChatModel.FailureKind.PLATFORM_OVERLOAD);
        assertThat(FallbackChatModel.classifyFailure(new RuntimeException(
                "{\"error\":{\"code\":\"1302\",\"message\":\"触发账户速率限制\"}}")))
                .isEqualTo(FallbackChatModel.FailureKind.ACCOUNT_RATE_LIMIT);
        assertThat(FallbackChatModel.classifyFailure(new RuntimeException("HTTP 429 Too Many Requests")))
                .isEqualTo(FallbackChatModel.FailureKind.ACCOUNT_RATE_LIMIT);
        assertThat(FallbackChatModel.classifyFailure(new RuntimeException("网关 502")))
                .isEqualTo(FallbackChatModel.FailureKind.OTHER);
    }

    @Test
    @DisplayName("classifyFailure: 免费档额度耗尽单列为 QUOTA_EXHAUSTED，优先于泛化的 rate limit")
    void classifyFailure_quotaExhausted() {
        // 该文案本身含 "rate limit"，若按泛化规则会落进 ACCOUNT_RATE_LIMIT 并触发无意义的退避重试
        assertThat(FallbackChatModel.classifyFailure(new RuntimeException(
                "You've reached the API rate limit for free users")))
                .isEqualTo(FallbackChatModel.FailureKind.QUOTA_EXHAUSTED);
        // 包在多层 cause 里同样要认出来
        assertThat(FallbackChatModel.classifyFailure(new RuntimeException("wrapped",
                new IllegalStateException("429 You've reached the API RATE LIMIT FOR FREE USERS"))))
                .isEqualTo(FallbackChatModel.FailureKind.QUOTA_EXHAUSTED);
        // v1.113.2：Agnes 免费档当日额度耗尽的 429 rate_limit_exceeded 文案
        assertThat(FallbackChatModel.classifyFailure(new RuntimeException(
                "429 {\"error\":{\"message\":\"You have used up today's text quota and are now limited to 1 request every 5 minutes. Try again after 14:01:57.\",\"code\":\"rate_limit_exceeded\"}}")))
                .isEqualTo(FallbackChatModel.FailureKind.QUOTA_EXHAUSTED);
    }

    @Test
    @DisplayName("classifyFailure: 1305 优先于同时出现的 429（全局过载应立即换节点）")
    void classifyFailure_overloadTakesPrecedenceOver429() {
        Throwable e = new RuntimeException("HTTP 429", new IllegalStateException(
                "{\"error\":{\"code\":\"1305\",\"message\":\"平台服务过载\"}}"));
        assertThat(FallbackChatModel.classifyFailure(e)).isEqualTo(FallbackChatModel.FailureKind.PLATFORM_OVERLOAD);
    }

    @Test
    @DisplayName("1302 账户限流：退避后重试本节点，重试成功则不再降级")
    void accountRateLimit_1302_retriesSameNodeThenSucceeds() {
        List<Long> sleeps = new java.util.ArrayList<>();
        RuntimeException limited = new RuntimeException("{\"error\":{\"code\":\"1302\",\"message\":\"触发账户速率限制\"}}");
        when(primary.call(any(Prompt.class)))
                .thenThrow(limited).thenThrow(limited).thenReturn(response("重试成功"));
        FallbackChatModel model = withPolicy(List.of(primary, secondary), List.of("智谱", "备"),
                null, null, sleeps, 2);

        assertThat(model.call(new Prompt("问")).getResult().getOutput().getText()).isEqualTo("重试成功");
        verify(primary, times(3)).call(any(Prompt.class));
        verify(secondary, times(0)).call(any(Prompt.class));
        assertThat(sleeps).as("应有 2 次退避（1s / 2s 量级）").hasSize(2);
        assertThat(sleeps.get(0)).isBetween(1000L, 1300L);
        assertThat(sleeps.get(1)).isBetween(2000L, 2600L);
    }

    @Test
    @DisplayName("429 免费档限流：退避重试耗尽后降级到下一节点")
    void accountRateLimit_429_retriesThenDegrades() {
        List<Long> sleeps = new java.util.ArrayList<>();
        when(primary.call(any(Prompt.class))).thenThrow(new RuntimeException("限流 429"));
        when(secondary.call(any(Prompt.class))).thenReturn(response("备模型回答"));
        FallbackChatModel model = withPolicy(List.of(primary, secondary), List.of("Agnes", "备"),
                null, null, sleeps, 2);

        assertThat(model.call(new Prompt("问")).getResult().getOutput().getText()).isEqualTo("备模型回答");
        verify(primary, times(3)).call(any(Prompt.class)); // 1 次原始 + 2 次退避重试
        verify(secondary, times(1)).call(any(Prompt.class));
        assertThat(sleeps).hasSize(2);
    }

    @Test
    @DisplayName("1305 平台过载：立即换下一节点，不重试、不等待")
    void platformOverload_1305_degradesImmediately() {
        List<Long> sleeps = new java.util.ArrayList<>();
        when(primary.call(any(Prompt.class))).thenThrow(new RuntimeException(
                "{\"error\":{\"code\":\"1305\",\"message\":\"该模型当前访问量过大\"}}"));
        when(secondary.call(any(Prompt.class))).thenReturn(response("备模型回答"));
        FallbackChatModel model = withPolicy(List.of(primary, secondary), List.of("智谱", "备"),
                null, null, sleeps, 2);

        assertThat(model.call(new Prompt("问")).getResult().getOutput().getText()).isEqualTo("备模型回答");
        verify(primary, times(1)).call(any(Prompt.class)); // 不重试本节点
        verify(secondary, times(1)).call(any(Prompt.class));
        assertThat(sleeps).as("平台过载不应退避等待").isEmpty();
    }

    // ══════════ v1.92.1（2026-12-12）：额度耗尽不重试 + 节点冷却 ══════════
    // 背景：Agnes 免费档额度耗尽返回 "You've reached the API rate limit for free users"，
    // 旧逻辑把它当普通 429 退避重试 2 次（约 1s+2s + 2 次额外往返），每个请求白付 5~8s。
    // 现改为不重试、立即降级，并在一段时间内整段跳过该节点。

    /** 可拨动的假时钟（免真实等待） */
    private static final class FakeClock {
        private final java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong(0L);

        long get() {
            return now.get();
        }

        void advance(long millis) {
            now.addAndGet(millis);
        }
    }

    private FallbackChatModel withCooldown(List<ChatModel> delegates, List<String> names,
                                          List<Long> sleeps, long cooldownMillis, FakeClock clock) {
        return new FallbackChatModel(delegates, names, null, null, sleeps::add, 2,
                cooldownMillis, clock::get);
    }

    @Test
    @DisplayName("降级链总预算：首节点耗时超上限后停止尝试后续节点（v1.113.3）")
    void chainDeadlineStopsFurtherNodes() {
        List<Long> sleeps = new java.util.ArrayList<>();
        FakeClock clock = new FakeClock();
        when(primary.call(any(Prompt.class))).thenAnswer(inv -> {
            clock.advance(60_000L);
            throw new RuntimeException("上游读超时");
        });
        var model = withCooldown(List.of(primary, secondary), List.of("p", "s"),
                sleeps, 60_000L, clock);
        assertThatThrownBy(() -> model.call(new Prompt("hi")))
                .isInstanceOf(com.example.interview.common.BusinessException.class);
        verify(secondary, never()).call(any(Prompt.class));
    }

    @Test
    @DisplayName("单节点预算硬切断：慢节点挂起不会吃光链预算，后续健康节点仍能在预算内返回（v1.113.5）")
    void slowNodeIsCutOffByNodeBudgetAndFallsBackToHealthyNode() {
        when(primary.call(any(Prompt.class))).thenAnswer(inv -> {
            Thread.sleep(3000);
            return response("迟到的主模型");
        });
        when(secondary.call(any(Prompt.class))).thenReturn(response("健康的备用模型"));
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("慢主", "健备"));
        org.springframework.test.util.ReflectionTestUtils.setField(model, "chainTimeoutSeconds", 5L);
        org.springframework.test.util.ReflectionTestUtils.setField(model, "nodeBudgetSeconds", 1L);

        long t0 = System.nanoTime();
        String out = model.call(new Prompt("问")).getResult().getOutput().getText();
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;

        assertThat(out).isEqualTo("健康的备用模型");
        assertThat(elapsedMs).as("应在单节点 1s 预算切断后立即降级，而非等满 3s").isLessThan(2400L);
        verify(primary, times(1)).call(any(Prompt.class));
        verify(secondary, times(1)).call(any(Prompt.class));
    }

    @Test
    @DisplayName("全链挂死硬预算：所有节点都不返回时，call 在链总预算附近硬返回 503（v1.113.5）")
    void allNodesHangReturnsWithinHardChainBudget() {
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        when(primary.call(any(Prompt.class))).thenAnswer(inv -> {
            latch.await(10, java.util.concurrent.TimeUnit.SECONDS);
            return response("不应到达");
        });
        when(secondary.call(any(Prompt.class))).thenAnswer(inv -> {
            latch.await(10, java.util.concurrent.TimeUnit.SECONDS);
            return response("不应到达");
        });
        FallbackChatModel model = new FallbackChatModel(List.of(primary, secondary), List.of("挂1", "挂2"));
        org.springframework.test.util.ReflectionTestUtils.setField(model, "chainTimeoutSeconds", 1L);
        org.springframework.test.util.ReflectionTestUtils.setField(model, "nodeBudgetSeconds", 10L);
        try {
            long t0 = System.nanoTime();
            assertThatThrownBy(() -> model.call(new Prompt("问")))
                    .isInstanceOf(com.example.interview.common.BusinessException.class)
                    .hasMessage("AI 服务暂时不可用，请稍后重试");
            long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
            assertThat(elapsedMs).as("全链挂死也必须在 1s 链预算 + 少量调度开销内收敛").isLessThan(2500L);
        } finally {
            latch.countDown();
        }
    }

    @Test
    @DisplayName("额度耗尽：不重试本节点、立即降级，冷却期内整段跳过，到期后重新尝试")
    void quotaExhausted_noRetry_thenCooldownSkipAndRecover() {
        List<Long> sleeps = new java.util.ArrayList<>();
        FakeClock clock = new FakeClock();
        when(primary.call(any(Prompt.class)))
                .thenThrow(new RuntimeException("You've reached the API rate limit for free users"));
        when(secondary.call(any(Prompt.class))).thenReturn(response("备模型回答"));
        FallbackChatModel model = withCooldown(List.of(primary, secondary), List.of("Agnes", "备"),
                sleeps, 60_000L, clock);

        // ① 首次：只调用一次 primary（无退避重试），直接落到 secondary
        assertThat(model.call(new Prompt("问")).getResult().getOutput().getText()).isEqualTo("备模型回答");
        verify(primary, times(1)).call(any(Prompt.class));
        assertThat(sleeps).as("额度耗尽不应退避等待").isEmpty();

        // ② 冷却期内（30s）：完全不碰 primary，直接 secondary
        clock.advance(30_000L);
        assertThat(model.call(new Prompt("问")).getResult().getOutput().getText()).isEqualTo("备模型回答");
        verify(primary, times(1)).call(any(Prompt.class));
        verify(secondary, times(2)).call(any(Prompt.class));

        // ③ 冷却到期（累计 61s）：重新尝试 primary
        clock.advance(31_000L);
        assertThat(model.call(new Prompt("问")).getResult().getOutput().getText()).isEqualTo("备模型回答");
        verify(primary, times(2)).call(any(Prompt.class));
    }

    @Test
    @DisplayName("额度耗尽：冷却关闭（0s）时退化为「不重试但每次都试」，不残留状态")
    void quotaExhausted_cooldownDisabled_stillNoRetry() {
        List<Long> sleeps = new java.util.ArrayList<>();
        FakeClock clock = new FakeClock();
        when(primary.call(any(Prompt.class)))
                .thenThrow(new RuntimeException("You've reached the API rate limit for free users"));
        when(secondary.call(any(Prompt.class))).thenReturn(response("备模型回答"));
        FallbackChatModel model = withCooldown(List.of(primary, secondary), List.of("Agnes", "备"),
                sleeps, 0L, clock);

        model.call(new Prompt("问"));
        model.call(new Prompt("问"));

        verify(primary, times(2)).call(any(Prompt.class));
        assertThat(sleeps).isEmpty();
    }

    @Test
    @DisplayName("stream: 额度耗尽同样不重试，且冷却期内流式跳过该节点")
    void stream_quotaExhausted_coolsDownNode() {
        FakeClock clock = new FakeClock();
        when(primary.stream(any(Prompt.class))).thenReturn(Flux.error(
                new RuntimeException("You've reached the API rate limit for free users")));
        when(secondary.stream(any(Prompt.class))).thenReturn(Flux.just(response("备流式")));
        FallbackChatModel model = withCooldown(List.of(primary, secondary), List.of("Agnes", "备"),
                new java.util.ArrayList<>(), 60_000L, clock);

        List<ChatResponse> first = model.stream(new Prompt("问")).collectList().block(Duration.ofSeconds(5));
        assertThat(first).hasSize(1);
        assertThat(first.get(0).getResult().getOutput().getText()).isEqualTo("备流式");

        clock.advance(10_000L);
        List<ChatResponse> second = model.stream(new Prompt("问")).collectList().block(Duration.ofSeconds(5));
        assertThat(second).hasSize(1);
        assertThat(second.get(0).getResult().getOutput().getText()).isEqualTo("备流式");

        // 冷却期内 primary 只被碰过一次（首次失败），第二次整段跳过
        verify(primary, times(1)).stream(any(Prompt.class));
        verify(secondary, times(2)).stream(any(Prompt.class));
    }

    @Test
    @DisplayName("本地 RPM 令牌桶触顶：不调用该节点，直接降级")
    void localRpmExhausted_degradesWithoutCalling() {
        // rpm=1：第一次调用消耗掉唯一令牌，第二次必然触顶
        AiRateLimiter limiter = new AiRateLimiter(java.util.Map.of("agnes", 1));
        when(primary.call(any(Prompt.class))).thenReturn(response("首次成功"));
        when(secondary.call(any(Prompt.class))).thenReturn(response("降级成功"));
        FallbackChatModel model = withPolicy(List.of(primary, secondary), List.of("Agnes", "备"),
                List.of("agnes", "nvidia"), limiter, new java.util.ArrayList<>(), 0);

        assertThat(model.call(new Prompt("问")).getResult().getOutput().getText()).isEqualTo("首次成功");
        // 第二次：agnes 桶已空 → 跳过 primary，直接用 secondary
        assertThat(model.call(new Prompt("问")).getResult().getOutput().getText()).isEqualTo("降级成功");
        verify(primary, times(1)).call(any(Prompt.class));
        verify(secondary, times(1)).call(any(Prompt.class));
    }

    @Test
    @DisplayName("反向对照：RPM 不限流（rpm=0）时两次都走主节点，不被跳过")
    void reverseControl_unlimitedRpm_neverSkips() {
        // 与 localRpmExhausted_degradesWithoutCalling 唯一差别：rpm=0（不限流）。
        // 若把限流阈值调成无限，上面那条「触顶降级」测试即失效——本条锁死该对照关系。
        AiRateLimiter limiter = new AiRateLimiter(java.util.Map.of("agnes", 0));
        when(primary.call(any(Prompt.class))).thenReturn(response("主节点回答"));
        FallbackChatModel model = withPolicy(List.of(primary, secondary), List.of("Agnes", "备"),
                List.of("agnes", "nvidia"), limiter, new java.util.ArrayList<>(), 0);

        assertThat(model.call(new Prompt("问")).getResult().getOutput().getText()).isEqualTo("主节点回答");
        assertThat(model.call(new Prompt("问")).getResult().getOutput().getText()).isEqualTo("主节点回答");
        verify(primary, times(2)).call(any(Prompt.class));
        verify(secondary, times(0)).call(any(Prompt.class));
    }

    @Test
    @DisplayName("stream: 本地 RPM 触顶时流式跳过该节点并降级")
    void stream_localRpmExhausted_degrades() {
        AiRateLimiter limiter = new AiRateLimiter(java.util.Map.of("agnes", 1));
        when(primary.stream(any(Prompt.class))).thenReturn(Flux.just(response("主流式")));
        when(secondary.stream(any(Prompt.class))).thenReturn(Flux.just(response("备流式")));
        FallbackChatModel model = withPolicy(List.of(primary, secondary), List.of("Agnes", "备"),
                List.of("agnes", "nvidia"), limiter, new java.util.ArrayList<>(), 0);

        List<ChatResponse> first = model.stream(new Prompt("问")).collectList().block(Duration.ofSeconds(5));
        List<ChatResponse> second = model.stream(new Prompt("问")).collectList().block(Duration.ofSeconds(5));
        assertThat(first).hasSize(1);
        assertThat(first.get(0).getResult().getOutput().getText()).isEqualTo("主流式");
        assertThat(second).hasSize(1);
        assertThat(second.get(0).getResult().getOutput().getText()).isEqualTo("备流式");
        verify(primary, times(1)).stream(any(Prompt.class));
        verify(secondary, times(1)).stream(any(Prompt.class));
    }

    // ══════════ v1.92.0（2026-12-12 线上事故回归）：Prompt 选项类型适配 ══════════
    // 背景：Spring AI 2.0 的 OpenAiChatModel.createRequest 无条件强转
    //   (OpenAiChatOptions) prompt.getOptions()，而 ChatClient 塞进去的是 DefaultChatOptions
    //   → 所有 ChatClient 链路 ClassCastException，降级链 4 个节点全挂，接口统一 503。
    //   单测用 mock ChatModel 不经过真实模型，故必须显式锁住「降级链已把选项换成节点自身类型」。

    /** 记录最近一次收到的 Prompt，并按构造时给定的默认选项实现 getDefaultOptions() */
    private static final class CapturingChatModel implements ChatModel {
        private final ChatOptions defaultOptions;
        private Prompt lastPrompt;

        private CapturingChatModel(ChatOptions defaultOptions) {
            this.defaultOptions = defaultOptions;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            this.lastPrompt = prompt;
            return response("ok");
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            this.lastPrompt = prompt;
            return Flux.just(response("ok"));
        }

        @Override
        public ChatOptions getDefaultOptions() {
            return defaultOptions;
        }
    }

    private static OpenAiChatOptions nodeOptions(String model) {
        return OpenAiChatOptions.builder().model(model).temperature(0.3).apiKey(() -> "sk-node").build();
    }

    @Test
    @DisplayName("call: 调用方 DefaultChatOptions 会被换成节点自身类型，且不带上调用方的 model")
    void call_adaptsRuntimeOptionsToNodeType() {
        CapturingChatModel node = new CapturingChatModel(nodeOptions("node-model"));
        FallbackChatModel model = new FallbackChatModel(List.of(node), List.of("节点"));

        model.call(new Prompt("问", ChatOptions.builder().temperature(0.9).maxTokens(64).build()));

        assertThat(node.lastPrompt.getOptions()).isInstanceOf(OpenAiChatOptions.class);
        OpenAiChatOptions got = (OpenAiChatOptions) node.lastPrompt.getOptions();
        assertThat(got.getTemperature()).isEqualTo(0.9);
        assertThat(got.getMaxTokens()).isEqualTo(64);
        // 节点专属字段必须保留：model 用节点自己的，apiKey 丢了会直接报「缺少凭据」
        assertThat(got.getModel()).isEqualTo("node-model");
        assertThat(got.getApiKey()).isEqualTo("sk-node");
    }

    @Test
    @DisplayName("call: 选项类型已一致时原样透传，不额外造 Prompt")
    void call_sameOptionsType_passesThrough() {
        OpenAiChatOptions opts = nodeOptions("node-model");
        CapturingChatModel node = new CapturingChatModel(opts);
        FallbackChatModel model = new FallbackChatModel(List.of(node), List.of("节点"));
        Prompt prompt = new Prompt("问", opts);

        model.call(prompt);

        assertThat(node.lastPrompt).isSameAs(prompt);
    }

    @Test
    @DisplayName("stream: 流式路径同样做选项类型适配")
    void stream_adaptsRuntimeOptionsToNodeType() {
        CapturingChatModel node = new CapturingChatModel(nodeOptions("node-model"));
        FallbackChatModel model = new FallbackChatModel(List.of(node), List.of("节点"));

        model.stream(new Prompt("问", ChatOptions.builder().temperature(0.5).build()))
                .collectList().block(Duration.ofSeconds(5));

        assertThat(node.lastPrompt.getOptions()).isInstanceOf(OpenAiChatOptions.class);
        assertThat(((OpenAiChatOptions) node.lastPrompt.getOptions()).getTemperature()).isEqualTo(0.5);
    }
}