package com.example.interview.service;

import com.example.interview.ai.AiConcurrencyGuard;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.Base64;
import java.util.Map;

/**
 * 模拟面试作答附图识别（v2.2.0，P2-05 修复）。
 *
 * <p>原实现把 Supabase 签名图片 URL 直接作为 Spring AI {@code Media} 塞给文本对话降级链：
 * 链上主力模型（CF glm-4.7-flash、智谱 glm-4-flash 等）均为纯文本模型，无法消费 image_url，
 * 导致每个节点依次失败 + 校验重试再跑一遍，40~45s 后返回 503；且签名 URL 带 query 参数，
 * 按后缀推断 MIME 也会误判。
 *
 * <p>本服务改为：服务端先从本系统存储下载图片字节（带短超时与大小上限），转成 base64 data URL
 * 交给免费视觉模型 {@code glm-4v-flash} 提取为中文文字描述，再由文本评估链结合描述评分。
 * 视觉识别任何失败均由调用方降级为纯文本评估，绝不阻塞整轮评分。
 */
@Service
public class InterviewImageVisionService {

    private static final Logger log = LoggerFactory.getLogger(InterviewImageVisionService.class);

    /** 与 upload-image 的 5MB 上限一致并留 1MB 余量 */
    private static final int MAX_DOWNLOAD_BYTES = 6 * 1024 * 1024;
    /** glm-4v-flash max_tokens 上限 1024 */
    private static final int MAX_OUTPUT_TOKENS = 1024;
    /** 进入评分 prompt 的图片描述上限 */
    private static final int MAX_DESC_CHARS = 3000;

    private static final String VISION_PROMPT =
            "请识别这张面试作答附图的内容，用简体中文纯文本描述："
                    + "如果是代码截图，请尽量完整提取其中的代码并指出明显的语法或逻辑问题；"
                    + "如果是白板/架构草图，请描述其中的模块、结构与连接关系；"
                    + "如果是证书或文档截图，请提取关键文字与信息。"
                    + "只输出客观识别到的内容，控制在 800 字以内，不要 Markdown 标记，不要评价回答好坏。";

    @Value("${app.ai.vision.enabled:true}")
    private boolean enabled;

    @Value("${app.ai.vision.base-url:https://open.bigmodel.cn/api/paas/v4}")
    private String baseUrl;

    @Value("${app.ai.vision.api-key:}")
    private String apiKey;

    @Value("${app.ai.vision.model:glm-4v-flash}")
    private String model;

    private final RestTemplate downloadClient = buildRestTemplate(5_000, 8_000);
    private final RestTemplate visionClient = buildRestTemplate(5_000, 18_000);
    private final ObjectMapper objectMapper;

    public InterviewImageVisionService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    private static RestTemplate buildRestTemplate(int connectMs, int readMs) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(connectMs);
        factory.setReadTimeout(readMs);
        return new RestTemplate(factory);
    }

    public boolean isEnabled() {
        return enabled && apiKey != null && !apiKey.isBlank();
    }

    /**
     * 下载本系统存储中的图片并识别为文字描述。失败抛异常，由调用方捕获降级。
     */
    public String describeImage(String imageUrl) {
        if (!isEnabled()) {
            throw new IllegalStateException("附图视觉识别未启用或未配置密钥");
        }
        if (imageUrl == null || imageUrl.isBlank()) {
            throw new IllegalArgumentException("图片地址为空");
        }
        byte[] bytes = downloadBytes(imageUrl);
        if (bytes == null || bytes.length == 0) {
            throw new IllegalStateException("下载附图失败：内容为空");
        }
        if (bytes.length > MAX_DOWNLOAD_BYTES) {
            throw new IllegalStateException("图片过大，超过附图识别上限");
        }
        String mime = ResumeImageOcrService.detectImageMime(bytes);
        if (mime == null) {
            throw new IllegalStateException("附图格式不受支持");
        }
        String dataUrl = "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
        String desc = AiConcurrencyGuard.call(() -> callVision(dataUrl));
        return desc.length() > MAX_DESC_CHARS ? desc.substring(0, MAX_DESC_CHARS) : desc;
    }

    /** 下载字节（拆出 protected 便于单测替换，避免发真实网络请求） */
    protected byte[] downloadBytes(String url) {
        try {
            ResponseEntity<byte[]> resp = downloadClient.exchange(url, HttpMethod.GET, HttpEntity.EMPTY, byte[].class);
            if (!resp.getStatusCode().is2xxSuccessful() || resp.getBody() == null) {
                throw new IllegalStateException("下载附图返回 " + resp.getStatusCode());
            }
            return resp.getBody();
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("下载附图异常：" + e.getMessage(), e);
        }
    }

    /** 调用视觉模型（拆出 protected 便于单测替换） */
    protected String callVision(String dataUrl) {
        String body;
        try {
            body = objectMapper.writeValueAsString(Map.of(
                    "model", model,
                    "max_tokens", MAX_OUTPUT_TOKENS,
                    "temperature", 0.1,
                    "messages", new Object[]{Map.of("role", "user", "content", new Object[]{
                            Map.of("type", "text", "text", VISION_PROMPT),
                            Map.of("type", "image_url", "image_url", Map.of("url", dataUrl)),
                    })}
            ));
        } catch (Exception e) {
            throw new IllegalStateException("构造视觉请求失败：" + e.getMessage(), e);
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Authorization", "Bearer " + apiKey.trim());

        try {
            ResponseEntity<String> resp = visionClient.exchange(
                    baseUrl.replaceAll("/+$", "") + "/chat/completions",
                    HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
            if (!resp.getStatusCode().is2xxSuccessful() || resp.getBody() == null) {
                throw new IllegalStateException("视觉识别返回 " + resp.getStatusCode());
            }
            JsonNode root = objectMapper.readTree(resp.getBody());
            JsonNode choice = root.path("choices").path(0);
            String content = choice.path("message").path("content").asText("").trim();
            if (content.isEmpty()) {
                throw new IllegalStateException("视觉识别返回空内容");
            }
            return content;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            log.warn("附图视觉识别失败 model={}: {}", model, e.getMessage());
            throw new IllegalStateException("附图视觉识别失败：" + e.getMessage(), e);
        }
    }
}
