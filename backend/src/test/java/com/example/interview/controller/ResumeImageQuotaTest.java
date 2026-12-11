package com.example.interview.controller;

import com.example.interview.common.RateLimitExceededException;
import com.example.interview.service.ResumeAnalysisService;
import com.example.interview.service.ResumeImageOcrService;
import com.example.interview.service.ResumeService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 多图简历识别的「图片级」配额测试（上一轮 P2-05）。
 *
 * <p>背景：AiRateLimitFilter 按「请求」计数，而一次上传最多 5 张截图 = 5 次视觉模型调用，
 * 按请求计费会把成本低估 5 倍。这里验证控制器按实际图片数扣减配额。
 */
class ResumeImageQuotaTest {

    private static final byte[] PNG_BYTES =
            new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};

    private ResumeController controller;
    private ResumeImageOcrService ocrService;

    @BeforeEach
    void setUp() {
        ocrService = mock(ResumeImageOcrService.class);
        when(ocrService.extractText(any()))
                .thenReturn(new ResumeImageOcrService.OcrResult("教育背景", false));

        ResumeAnalysisService analysisService = mock(ResumeAnalysisService.class);
        when(analysisService.analyze(any(), any(), any())).thenReturn("{\"score\":80}");

        controller = new ResumeController();
        ReflectionTestUtils.setField(controller, "resumeImageOcrService", ocrService);
        ReflectionTestUtils.setField(controller, "resumeAnalysisService", analysisService);
        ReflectionTestUtils.setField(controller, "resumeService", mock(ResumeService.class));

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("u1", null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void initQuota(int perMinute) {
        ReflectionTestUtils.setField(controller, "imageOcrPerMinute", perMinute);
        controller.initImageOcrLimiter();
    }

    private static MockMultipartFile shot(String name) {
        return new MockMultipartFile("files", name, "image/png", PNG_BYTES);
    }

    @Test
    @DisplayName("配额按图片张数扣减：第 3 张起返回 429")
    void quota_isConsumedPerImage() {
        initQuota(2);

        controller.uploadImages(List.of(shot("p1.png")), "通用岗位");
        controller.uploadImages(List.of(shot("p2.png")), "通用岗位");

        assertThrows(RateLimitExceededException.class,
                () -> controller.uploadImages(List.of(shot("p3.png")), "通用岗位"));
    }

    @Test
    @DisplayName("一次提交 5 张按 5 份配额计：额度不足时整批拒绝，且不调用识别（不产生费用）")
    void quota_batchExceedsOnFirstCall_rejectedBeforeOcr() {
        initQuota(4);

        List<MockMultipartFile> batch = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            batch.add(shot("p" + i + ".png"));
        }

        assertThrows(RateLimitExceededException.class,
                () -> controller.uploadImages(new ArrayList<>(batch), "通用岗位"));

        verify(ocrService, never()).extractText(any());
    }

    @Test
    @DisplayName("额度充足时整批放行，5 张各识别一次")
    void quota_sufficient_batchPasses() {
        initQuota(10);

        List<MockMultipartFile> batch = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            batch.add(shot("p" + i + ".png"));
        }

        controller.uploadImages(new ArrayList<>(batch), "通用岗位");

        verify(ocrService, times(5)).extractText(any());
    }
}
