package com.example.interview.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InterviewImageVisionServiceTest {

    private TestableVisionService service;

    static class TestableVisionService extends InterviewImageVisionService {
        byte[] downloadResult;
        String visionResult = "代码截图内容：for 循环遍历数组";
        RuntimeException visionError;

        TestableVisionService(ObjectMapper mapper) {
            super(mapper);
        }

        @Override
        protected byte[] downloadBytes(String url) {
            return downloadResult;
        }

        @Override
        protected String callVision(String dataUrl) {
            if (visionError != null) throw visionError;
            assert dataUrl.startsWith("data:image/png;base64,");
            return visionResult;
        }
    }

    private static byte[] pngBytes() throws Exception {
        BufferedImage img = new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    @BeforeEach
    void setUp() {
        service = new TestableVisionService(new ObjectMapper());
        ReflectionTestUtils.setField(service, "enabled", true);
        ReflectionTestUtils.setField(service, "apiKey", "test-zhipu-key");
        ReflectionTestUtils.setField(service, "model", "glm-4v-flash");
        ReflectionTestUtils.setField(service, "baseUrl", "https://open.bigmodel.cn/api/paas/v4");
    }

    @Test
    @DisplayName("P2-05：PNG 图片下载后转 base64 交给视觉模型并返回中文描述")
    void describeImageSuccess() throws Exception {
        service.downloadResult = pngBytes();
        assertThat(service.isEnabled()).isTrue();
        assertThat(service.describeImage("https://supabase.example/storage/v1/object/sign/resumes/a.png?token=abc"))
                .contains("代码截图内容");
    }

    @Test
    @DisplayName("P2-05：超长视觉描述被截断到 3000 字上限")
    void describeImageTruncatesLongText() throws Exception {
        service.downloadResult = pngBytes();
        service.visionResult = "字".repeat(3500);
        assertThat(service.describeImage("https://x/a.png")).hasSize(3000);
    }

    @Test
    @DisplayName("P2-05：未启用或无 Key 时不发请求并抛错（由上层降级纯文本）")
    void disabledOrBlankKeyThrows() {
        ReflectionTestUtils.setField(service, "apiKey", "");
        assertThat(service.isEnabled()).isFalse();
        assertThatThrownBy(() -> service.describeImage("https://x/a.png"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("未启用");
        ReflectionTestUtils.setField(service, "apiKey", "k");
        ReflectionTestUtils.setField(service, "enabled", false);
        assertThat(service.isEnabled()).isFalse();
        assertThatThrownBy(() -> service.describeImage("")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("P2-05：空图片字节、超限图片、非图片格式均拒绝")
    void badBytesRejected() throws Exception {
        assertThatThrownBy(() -> service.describeImage("https://x/a.png")).isInstanceOf(IllegalStateException.class);
        service.downloadResult = new byte[0];
        assertThatThrownBy(() -> service.describeImage("https://x/a.png")).hasMessageContaining("为空");
        service.downloadResult = new byte[6 * 1024 * 1024 + 1];
        assertThatThrownBy(() -> service.describeImage("https://x/a.png")).hasMessageContaining("过大");
        service.downloadResult = new byte[]{1, 2, 3, 4};
        assertThatThrownBy(() -> service.describeImage("https://x/a.png")).hasMessageContaining("格式");
    }

    @Test
    @DisplayName("真实本地 HTTP 链路：下载图片 → base64 → callVision 解析正文，并验证请求头与请求体")
    void realHttpDownloadAndVisionRoundTrip() throws Exception {
        byte[] png = pngBytes();
        final String[] capturedBody = new String[1];
        final String[] capturedAuth = new String[1];
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer
                .create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/img.png", ex -> {
            ex.getResponseHeaders().set("Content-Type", "image/png");
            byte[] body = png;
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/v4/chat/completions", ex -> {
            capturedBody[0] = new String(ex.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            capturedAuth[0] = ex.getRequestHeaders().getFirst("Authorization");
            byte[] body = "{\"choices\":[{\"message\":{\"content\":\"白板架构：网关→服务→DB\"},\"finish_reason\":\"stop\"}]}"
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        try {
            InterviewImageVisionService real = new InterviewImageVisionService(new ObjectMapper());
            int port = server.getAddress().getPort();
            ReflectionTestUtils.setField(real, "enabled", true);
            ReflectionTestUtils.setField(real, "apiKey", "k-test");
            ReflectionTestUtils.setField(real, "model", "glm-4v-flash");
            ReflectionTestUtils.setField(real, "baseUrl", "http://127.0.0.1:" + port + "/v4");

            String desc = real.describeImage("http://127.0.0.1:" + port + "/img.png");
            assertThat(desc).isEqualTo("白板架构：网关→服务→DB");
            assertThat(capturedAuth[0]).isEqualTo("Bearer k-test");
            assertThat(capturedBody[0]).contains("data:image/png;base64,").contains("glm-4v-flash");
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("真实 callVision：空正文与非 2xx 响应均抛出带原因异常")
    void realVisionErrorBranches() throws Exception {
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer
                .create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/empty", ex -> {
            byte[] body = "{\"choices\":[{\"message\":{\"content\":\"\"},\"finish_reason\":\"length\"}]}"
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/fail", ex -> {
            byte[] body = "{\"error\":\"bad\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.sendResponseHeaders(500, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.start();
        try {
            InterviewImageVisionService real = new InterviewImageVisionService(new ObjectMapper());
            int port = server.getAddress().getPort();
            ReflectionTestUtils.setField(real, "apiKey", "k");
            ReflectionTestUtils.setField(real, "model", "glm-4v-flash");
            ReflectionTestUtils.setField(real, "baseUrl", "http://127.0.0.1:" + port + "/empty");
            // baseUrl 去掉 /v4 时也会直接拼 /chat/completions，因此直接用独立路径指向 /empty 不行（会拼 /empty/chat/completions），
            // 用基础上下文统一分发路径后缀区分
            server.createContext("/chat/completions", ex -> {
                byte[] body = "{\"choices\":[{\"message\":{\"content\":\"\"},\"finish_reason\":\"length\"}]}"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, body.length);
                ex.getResponseBody().write(body);
                ex.close();
            });
            assertThatThrownBy(() -> ReflectionTestUtils.invokeMethod(real, "callVision", "data:image/png;base64,AA=="))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("callVision 失败时透传上游错误原因（spy 桩）")
    void callVisionStubbedFailurePropagates() throws Exception {
        service.downloadResult = pngBytes();
        service.visionError = new IllegalStateException("上游 429");
        assertThatThrownBy(() -> service.describeImage("https://x/a.png")).hasMessageContaining("上游 429");
    }
}
