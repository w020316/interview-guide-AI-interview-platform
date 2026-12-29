package com.example.interview.controller;

import com.example.interview.common.ResourceNotFoundException;
import com.example.interview.common.Result;
import com.example.interview.service.RagHealthTracker;
import com.example.interview.service.RagSearchService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("KnowledgeController 新端点与检索状态判定")
class KnowledgeControllerExtrasTest {

    private final RagSearchService rag = mock(RagSearchService.class);
    private KnowledgeController controller;

    @BeforeEach
    void setUp() {
        controller = new KnowledgeController();
        ReflectionTestUtils.setField(controller, "ragSearchService", rag);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("user-1", null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("search 空关键词 → 400 而非空数组")
    void searchBlankQuery400() {
        assertThat(controller.search("  ", 5).code()).isEqualTo(400);
        assertThat(controller.search(null, 5).code()).isEqualTo(400);
    }

    @Test
    @DisplayName("my-items / 编辑 / 批删 / 分类重命名 控制器契约")
    void manageEndpoints() {
        var view = new RagSearchService.MyItemsView(
                List.of(new RagSearchService.OwnedItem("id1", "c", "Java")),
                List.of(Map.of("name", "Java", "count", 1)), 1);
        when(rag.myItems("Java", "user-1", 50)).thenReturn(view);
        Result<Map<String, Object>> mine = controller.myItems("Java", 50);
        assertThat(mine.data().get("totalOwned")).isEqualTo(1);

        when(rag.updateOwnedDocument("id1", "正文", "Java", "user-1")).thenReturn(true, false);
        assertThat(controller.updateDocument("id1", Map.of("content", "正文", "category", "Java")).code()).isEqualTo(200);
        assertThatThrownBy(() -> controller.updateDocument("id1", Map.of("content", "正文")))
                .isInstanceOf(ResourceNotFoundException.class);

        assertThat(controller.batchDelete(Map.of("ids", List.of())).code()).isEqualTo(400);
        assertThat(controller.batchDelete(Map.of("ids", List.of(1, 2))).code()).isEqualTo(400);
        when(rag.batchDeleteOwnedDocuments(List.of("a", "b"), "user-1")).thenReturn(2);
        assertThat(controller.batchDelete(Map.of("ids", List.of("a", "b"))).data().get("removed")).isEqualTo(2);

        when(rag.renameOwnedCategory("旧", "新", "user-1")).thenReturn(3);
        assertThat(controller.renameCategory(Map.of("from", "旧", "to", "新")).data().get("updated")).isEqualTo(3);
    }

    @Test
    @DisplayName("status：有真实检索样本时以检索健康为准（导入/播种历史失败不误报检索不可用）")
    void statusUsesRealRetrievalHealth() {
        when(rag.storedCount()).thenReturn(10);
        when(rag.maxDocuments()).thenReturn(500);
        when(rag.hasSearchSample()).thenReturn(true, true);
        when(rag.retrievalHealthy()).thenReturn(false, true);

        Map<String, Object> down = controller.status().data();
        assertThat(down.get("available")).isEqualTo(false);
        assertThat(String.valueOf(down.get("notice"))).contains("重试检索");

        Map<String, Object> up = controller.status().data();
        assertThat(up.get("available")).isEqualTo(true);
        assertThat(up.get("notice")).isNull();
    }

    @Test
    @DisplayName("status：无检索样本且播种失败/无健康记录时按快照与默认逻辑处理")
    void statusWithoutSearchSampleUsesSnapshot() {
        when(rag.storedCount()).thenReturn(5);
        when(rag.maxDocuments()).thenReturn(500);
        when(rag.hasSearchSample()).thenReturn(false, false, false);

        RagHealthTracker tracker = mock(RagHealthTracker.class);
        ReflectionTestUtils.setField(controller, "ragHealthTracker", tracker);
        when(tracker.snapshot(5, 500)).thenReturn(Map.of("status", "UP"))
                .thenReturn(Map.of("status", "DEGRADED"))
                .thenReturn(Map.of("status", "DISABLED"));

        assertThat(controller.status().data().get("available")).isEqualTo(true);
        // DEGRADED 且 embeddingBaseUrl 未配置（探测不可达）→ unavailable
        assertThat(controller.status().data().get("available")).isEqualTo(false);
        assertThat(controller.status().data().get("available")).isEqualTo(true);
    }
}
