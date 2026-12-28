package com.example.interview.ai;

import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;

/**
 * AI 上游响应诊断拦截器（OkHttp 实现，Spring AI 2.0 迁移后）
 *
 * ── 为什么需要它（2026-09-19 真机验证发现）─────────────────────────────
 * 现象：AI 全链路失败时，用户只看到「AI 服务暂时不可用」，日志里只有
 *       `RestClientException: Error while extracting response ... content type [application/json]`
 *       —— 这一句话对排障毫无价值。
 *
 * 根因：上游 AI 网关（如 Agnes）在鉴权失败时返回 **HTTP 401** + 可读错误体：
 *         {"error":{"code":"","message":"Invalid token (request id: ...)","type":"AgnesAI_error"}}
 *       而默认传输层在鉴权失败下会吞掉响应体，Spring AI 侧只剩「Error while extracting response」，
 *       异常 cause 链实测为 0 层，「密钥失效」这个明确需要人工介入的配置故障被彻底隐藏。
 *
 * 本拦截器在响应进入解析逻辑**之前**读一份响应体快照，命中错误关键字时
 * 记录 WARN/ERROR 日志，让「Invalid token / insufficient balance / model not found」这类
 * 配置故障在运维日志里直接可见。
 *
 * ── Spring AI 2.0 迁移（2026-12-11，S4）────────────────────────────────
 * 2.0 的传输层换成官方 OpenAI Java SDK（内部 OkHttp），Spring 的
 * {@code ClientHttpRequestInterceptor} 不再处于请求链路上，因此本类改为实现
 * {@link Interceptor}，由 {@code AiRestClients} 统一挂到
 * {@code SpringAiOpenAiHttpClient.builder().interceptor(...)}。
 *
 * ── 实现要点 ─────────────────────────────────────────────────────────
 * - 用 {@link Response#peekBody(long)} 取快照：它是**非消费式**读取，原响应体仍可被
 *   SDK 完整读取，因此不需要再手工包装响应体。
 * - 只对「看起来不是正常 chat completion」的响应做日志（JSON 顶层出现 error 字段，
 *   或非 2xx）。正常响应不产生任何日志噪音。
 * - **流式（SSE）响应绝不嗅探**：peekBody 会阻塞到凑满上限或流结束，而 SSE 的结束
 *   可能在数十秒之后，嗅探会把流式问答变成同步阻塞。
 * - 任何诊断异常都吞掉：诊断逻辑绝不能影响主流程；但连接层异常必须原样上抛。
 */
public class AiResponseDiagnosticInterceptor implements Interceptor {

    private static final Logger log = LoggerFactory.getLogger(AiResponseDiagnosticInterceptor.class);

    /** 单次记录的最大响应体长度，避免大响应撑爆日志 */
    private static final int MAX_SNIPPET = 600;

    /**
     * 单次最多嗅探的响应体字节数。
     *
     * <p>纯诊断用途，不需要读全量；64KB 足以覆盖任何厂商的错误体（实测都在 1KB 内）。
     */
    static final long MAX_SNIFF_BYTES = 64 * 1024L;

    /** 判定为「上游错误体」的关键字（大小写敏感的低层匹配 + 小写匹配双保险） */
    private static final String[] ERROR_HINTS = {
            "\"error\"", "Invalid token", "invalid_api_key", "insufficient",
            "balance", "quota", "rate limit", "model_not_found", "not found",
            "Unauthorized", "unauthorized", "authentication"
    };

    /**
     * 需要人工介入的「配置类故障」特征词。
     *
     * <p>命中这些词的 4xx 属于**必须改配置才能恢复**（密钥失效/欠费/模型下线），
     * 与「上游临时抖动、重试即可」区分开：前者 ERROR 级别（要求运维介入），
     * 后者 WARN 级别（可能自愈）。这个分级让告警规则可以直接按级别配置。
     */
    private static final String[] CONFIG_FAULT_HINTS = {
            "invalid token", "invalid_api_key", "invalid api key", "incorrect api key", "unauthorized",
            "authentication", "insufficient", "balance", "quota", "model_not_found"
    };

    @Override
    public Response intercept(Chain chain) throws IOException {
        Request request = chain.request();

        // 连接层异常（DNS/建连/TLS/超时）必须原样上抛，交给 FallbackChatModel 分流，
        // 这里不能包 try/catch 吞掉。
        Response response = chain.proceed(request);

        try {
            sniff(request, response);
        } catch (Throwable t) {
            // 诊断失败绝不影响主流程（此时 response 仍未被消费，可正常返回）
            log.debug("AI 响应诊断拦截器异常（已忽略，不影响主流程）：{}", t.toString());
        }
        return response;
    }

    /** 读一份响应体快照并按需记录日志；不消费原响应体。 */
    private void sniff(Request request, Response response) {
        int status = response.code();
        boolean suspiciousStatus = status < 200 || status >= 300;

        ResponseBody body = response.body();
        if (body == null || isStreaming(body)) {
            // 流式响应不能嗅探（会阻塞到流结束）；无 body 也没有可诊断内容。
            // 注意：非 2xx 且无 body 的极端场景会失去一条日志，但绝不牺牲流式可用性。
            return;
        }

        String text;
        try {
            // 非消费式读取：OkHttp 用 source().peek() 实现，下游仍能读到完整 body。
            // 这是相比 1.x 时代「读空 body 再包装」更安全的做法。
            text = response.peekBody(MAX_SNIFF_BYTES).string();
        } catch (Exception e) {
            log.warn("AI 上游响应体读取失败：url={}, status={}, 原因={}",
                    safeUrl(request), status, e.toString());
            return;
        }

        if (!looksLikeError(text) && !suspiciousStatus) {
            return;
        }
        if (status == 429 && isTransientQuotaLimit(text)) {
            // 免费档当日额度耗尽 / 每 5 分钟限 1 次：属可自愈的限流，
            // 由 FallbackChatModel 冷却并降级到下一厂商，不该打成「需人工处理」的 ERROR
            log.warn("AI 上游额度/限流（已自动降级）：url={}, status={}, body={}",
                    safeUrl(request), status, snippet(text));
        } else if (isConfigFault(text)) {
            // 配置类故障：不改配置永远好不了，用 ERROR 让告警能直接命中
            log.error("AI 上游返回配置类故障（需人工处理，通常是 API Key 失效/欠费/模型下线）："
                            + "url={}, status={}, body={}",
                    safeUrl(request), status, snippet(text));
        } else {
            log.warn("AI 上游返回异常响应：url={}, status={}, body={}",
                    safeUrl(request), status, snippet(text));
        }
    }

    /** SSE / 事件流：绝不 peek，否则会阻塞到流结束 */
    private static boolean isStreaming(ResponseBody body) {
        MediaType contentType = body.contentType();
        return contentType != null && contentType.toString().toLowerCase().contains("text/event-stream");
    }

    /** URL 取值本身也不该影响主流程，兜底返回占位串 */
    private static String safeUrl(Request request) {
        try {
            return request.url().toString();
        } catch (Throwable t) {
            return "<unknown>";
        }
    }

    /** 响应体是否含上游错误标记 */
    static boolean looksLikeError(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        String lower = text.toLowerCase();
        for (String hint : ERROR_HINTS) {
            if (text.contains(hint) || lower.contains(hint.toLowerCase())) {
                return true;
            }
        }
        return false;
    }

    /** 429 且为厂商免费档临时额度限制（区别于密钥失效/欠费等永久配置故障） */
    static boolean isTransientQuotaLimit(String text) {
        if (text == null || text.isEmpty()) return false;
        String lower = text.toLowerCase();
        return lower.contains("rate_limit_exceeded")
                || (lower.contains("quota") && (lower.contains("try again after") || lower.contains("limited to")));
    }

    /** 是否属于「必须人工改配置」的故障（区别于可自愈的抖动） */
    static boolean isConfigFault(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        String lower = text.toLowerCase();
        for (String hint : CONFIG_FAULT_HINTS) {
            if (lower.contains(hint)) {
                return true;
            }
        }
        return false;
    }

    /** 截断超长响应体，并压掉换行让日志单行可读 */
    static String snippet(String text) {
        if (text == null) {
            return "";
        }
        String one = text.replaceAll("\\s+", " ").trim();
        return one.length() > MAX_SNIPPET ? one.substring(0, MAX_SNIPPET) + "..." : one;
    }
}
