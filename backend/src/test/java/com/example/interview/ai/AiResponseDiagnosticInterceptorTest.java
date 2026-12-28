package com.example.interview.ai;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import okhttp3.Call;
import okhttp3.Connection;
import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AI 上游响应诊断拦截器测试（OkHttp 版，Spring AI 2.0 迁移后）
 *
 * <p>回归背景（2026-09-19 真机验证）：AI 全链路失败时日志只有
 * `RestClientException: Error while extracting response ... content type [application/json]`，
 * 完全看不出是「密钥失效」「模型名错误」还是「额度耗尽」。上游网关在鉴权失败时会返回
 * **HTTP 401** + 可读错误体，但旧传输层会把它吞掉。
 *
 * <p>Spring AI 2.0 起传输层换成官方 SDK（内部 OkHttp），拦截器实现随之从 Spring 的
 * {@code ClientHttpRequestInterceptor} 改为 OkHttp {@link Interceptor}。本类锁定三条不变式：
 * <ol>
 *   <li>错误识别与分级（配置类故障 ERROR / 可自愈抖动 WARN）保持不变；</li>
 *   <li><b>不破坏响应</b>：快照读取用 {@code peekBody}（非消费式），下游仍能读到完整 body；</li>
 *   <li><b>不阻塞流式</b>：SSE 响应绝不嗅探；连接层异常必须原样上抛。</li>
 * </ol>
 */
class AiResponseDiagnosticInterceptorTest {

    private final AiResponseDiagnosticInterceptor interceptor = new AiResponseDiagnosticInterceptor();

    private static final String URL = "https://apihub.agnes-ai.com/v1/chat/completions";

    /** 构造一个只提供 request()/proceed() 的最小 Chain（本拦截器只用这两个方法） */
    private static Interceptor.Chain chainFor(Response response) {
        return new Interceptor.Chain() {
            @Override public Request request() { return response.request(); }
            @Override public Response proceed(Request request) { return response; }
            @Override public Connection connection() { return null; }
            @Override public Call call() { throw new UnsupportedOperationException(); }
            @Override public int connectTimeoutMillis() { return 0; }
            @Override public Interceptor.Chain withConnectTimeout(int timeout, TimeUnit unit) { return this; }
            @Override public int readTimeoutMillis() { return 0; }
            @Override public Interceptor.Chain withReadTimeout(int timeout, TimeUnit unit) { return this; }
            @Override public int writeTimeoutMillis() { return 0; }
            @Override public Interceptor.Chain withWriteTimeout(int timeout, TimeUnit unit) { return this; }
        };
    }

    private static Response response(int status, String body, String contentType) {
        Request request = new Request.Builder().url(URL).build();
        Response.Builder builder = new Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(status)
                .message(status == 200 ? "OK" : "ERR");
        if (body != null) {
            builder.body(ResponseBody.create(body, MediaType.get(contentType)));
        }
        return builder.build();
    }

    private static Response json(int status, String body) {
        return response(status, body, "application/json");
    }

    /** 挂一个 ListAppender 后执行，返回拦截器日志条数（含级别不敏感） */
    private int logsWhile(ThrowingRunnable action) throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(AiResponseDiagnosticInterceptor.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
        }
        return appender.list.size();
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    @Test
    @DisplayName("识别上游错误体：HTTP 200 + {\"error\":{\"message\":\"Invalid token\"}}")
    void detectsInvalidTokenBody() {
        String body = "{\"error\":{\"code\":\"\",\"message\":\"Invalid token (request id: abc)\","
                + "\"type\":\"AgnesAI_error\"}}";
        assertThat(AiResponseDiagnosticInterceptor.looksLikeError(body)).isTrue();
    }

    @Test
    @DisplayName("识别额度/模型类错误体")
    void detectsQuotaAndModelErrors() {
        assertThat(AiResponseDiagnosticInterceptor.looksLikeError(
                "{\"error\":{\"message\":\"insufficient balance\"}}")).isTrue();
        assertThat(AiResponseDiagnosticInterceptor.looksLikeError(
                "{\"error\":{\"message\":\"The model does not exist\"}}")).isTrue();
        assertThat(AiResponseDiagnosticInterceptor.looksLikeError(
                "{\"error\":{\"message\":\"rate limit exceeded\"}}")).isTrue();
        assertThat(AiResponseDiagnosticInterceptor.looksLikeError(
                "{\"error\":{\"message\":\"Unauthorized\"}}")).isTrue();
    }

    @Test
    @DisplayName("正常响应体不被误判（避免正常请求产生日志噪音）")
    void ignoresNormalBody() {
        String normal = "{\"id\":\"chatcmpl-1\",\"object\":\"chat.completion\",\"choices\":"
                + "[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"你好\"}}]}";
        assertThat(AiResponseDiagnosticInterceptor.looksLikeError(normal)).isFalse();
        assertThat(AiResponseDiagnosticInterceptor.looksLikeError("")).isFalse();
        assertThat(AiResponseDiagnosticInterceptor.looksLikeError(null)).isFalse();
    }

    @Test
    @DisplayName("正常响应：body 被完整保留供下游读取，且不产生任何日志")
    void preservesBodyForDownstream() throws Exception {
        String normal = "{\"id\":\"chatcmpl-1\",\"choices\":[]}";
        Response original = json(200, normal);

        int logs = logsWhile(() -> {
            Response returned = interceptor.intercept(chainFor(original));
            // 关键：peekBody 必须是非消费式读取，否则 Spring AI 的解析会被搞坏
            assertThat(returned.body().string()).isEqualTo(normal);
            assertThat(returned.code()).isEqualTo(200);
        });

        assertThat(logs).as("正常响应不应产生诊断日志").isZero();
    }

    @Test
    @DisplayName("200 但响应体是错误体（假成功）：日志记录且 body 仍可读")
    void logsFakeSuccessButKeepsBody() throws Exception {
        String err = "{\"error\":{\"message\":\"Invalid token\"}}";
        Response original = json(200, err);

        int logs = logsWhile(() -> {
            Response returned = interceptor.intercept(chainFor(original));
            assertThat(returned.body().string()).isEqualTo(err);
        });

        assertThat(logs).isEqualTo(1);
    }

    @Test
    @DisplayName("非 2xx 状态即使响应体为空，也走诊断日志（状态码不被吞掉）")
    void logsOnNon2xxEvenWithEmptyBody() throws Exception {
        int[] status = new int[1];
        int logs = logsWhile(() -> {
            Response returned = interceptor.intercept(chainFor(json(401, "")));
            status[0] = returned.code();
        });

        assertThat(status[0]).as("拦截器绝不能改写状态码，否则上层无法判定失败").isEqualTo(401);
        assertThat(logs).isEqualTo(1);
    }

    @Test
    @DisplayName("流式（SSE）响应绝不嗅探：不阻塞、不记日志、body 保持可读")
    void neverSniffsStreamingResponses() throws Exception {
        String sse = "data: {\"error\":\"Invalid token\"}\n\n";
        int logs = logsWhile(() -> {
            Response returned = interceptor.intercept(
                    chainFor(response(401, sse, "text/event-stream")));
            assertThat(returned.body().string()).isEqualTo(sse);
        });

        assertThat(logs).as("SSE 一旦被 peek 就会阻塞到流结束，必须完全跳过").isZero();
    }

    @Test
    @DisplayName("连接层异常必须原样上抛（交给 FallbackChatModel 按错误码分流）")
    void propagatesTransportFailure() {
        Response response = json(200, "{}");
        Interceptor.Chain broken = new Interceptor.Chain() {
            @Override public Request request() { return response.request(); }
            @Override public Response proceed(Request request) throws IOException {
                throw new IOException("simulated transport failure");
            }
            @Override public Connection connection() { return null; }
            @Override public Call call() { throw new UnsupportedOperationException(); }
            @Override public int connectTimeoutMillis() { return 0; }
            @Override public Interceptor.Chain withConnectTimeout(int timeout, TimeUnit unit) { return this; }
            @Override public int readTimeoutMillis() { return 0; }
            @Override public Interceptor.Chain withReadTimeout(int timeout, TimeUnit unit) { return this; }
            @Override public int writeTimeoutMillis() { return 0; }
            @Override public Interceptor.Chain withWriteTimeout(int timeout, TimeUnit unit) { return this; }
        };

        assertThatThrownBy(() -> interceptor.intercept(broken))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("simulated transport failure");
    }

    @Test
    @DisplayName("snippet：超长响应体被截断、换行被压平，保证日志单行可读")
    void snippetTruncatesAndFlattens() {
        String longBody = ("x".repeat(2000) + "\n\nyy").replace("\n", "\n");
        String s = AiResponseDiagnosticInterceptor.snippet(longBody);
        assertThat(s.length()).isLessThanOrEqualTo(603);
        assertThat(s).doesNotContain("\n");
        assertThat(s).endsWith("...");
    }

    // ───────────────────────── 分级：配置类故障 vs 可自愈抖动 ─────────────────────────

    @Test
    @DisplayName("配置类故障：密钥失效/欠费/模型下线 → 判为需人工处理（ERROR 级别）")
    void classifiesConfigFaults() {
        assertThat(AiResponseDiagnosticInterceptor.isConfigFault(
                "{\"error\":{\"message\":\"Invalid token (request id: 202609191553414084817114b4wgvaY)\"}}"))
                .isTrue();
        assertThat(AiResponseDiagnosticInterceptor.isConfigFault(
                "{\"error\":{\"message\":\"Incorrect API key provided\"}}")).isTrue();
        assertThat(AiResponseDiagnosticInterceptor.isConfigFault(
                "{\"error\":{\"message\":\"You exceeded your current quota\"}}")).isTrue();
        assertThat(AiResponseDiagnosticInterceptor.isConfigFault(
                "{\"error\":{\"message\":\"insufficient balance\"}}")).isTrue();
        assertThat(AiResponseDiagnosticInterceptor.isConfigFault(
                "{\"error\":{\"message\":\"model_not_found\"}}")).isTrue();
    }

    @Test
    @DisplayName("429 免费档临时额度限制：识别为可降级限流，不打成配置类 ERROR")
    void transientQuotaLimit() {
        String agnes = "{\"error\":{\"message\":\"You have used up today's text quota and are now limited to 1 request every 5 minutes. Try again after 14:01:57.\",\"code\":\"rate_limit_exceeded\"}}";
        assertThat(AiResponseDiagnosticInterceptor.isTransientQuotaLimit(agnes)).isTrue();
        assertThat(AiResponseDiagnosticInterceptor.isConfigFault(
                "{\"error\":{\"message\":\"Invalid API key\"}}")).isTrue();
        assertThat(AiResponseDiagnosticInterceptor.isTransientQuotaLimit("Invalid API key")).isFalse();
    }

    @Test
    @DisplayName("可自愈抖动：限流/临时不可用 → 不判为配置故障（WARN 级别即可）")
    void doesNotClassifyTransientIssuesAsConfigFault() {
        assertThat(AiResponseDiagnosticInterceptor.isConfigFault(
                "{\"error\":{\"message\":\"rate limit exceeded, please retry\"}}")).isFalse();
        assertThat(AiResponseDiagnosticInterceptor.isConfigFault(
                "{\"error\":{\"message\":\"upstream temporarily unavailable\"}}")).isFalse();
        assertThat(AiResponseDiagnosticInterceptor.isConfigFault("")).isFalse();
        assertThat(AiResponseDiagnosticInterceptor.isConfigFault(null)).isFalse();
    }
}
