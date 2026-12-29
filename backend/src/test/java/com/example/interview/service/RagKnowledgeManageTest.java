package com.example.interview.service;

import com.example.interview.ai.PersistentSimpleVectorStore;
import com.example.interview.common.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("RagSearchService 知识管理（编辑/分类/批删）与检索真实性")
class RagKnowledgeManageTest {

    private static final String USER = "user-100";
    private static final String OTHER = "user-200";
    private static final String D1 = UUID.fromString("11111111-1111-1111-1111-111111111111").toString();
    private static final String D2 = UUID.fromString("22222222-2222-2222-2222-222222222222").toString();
    private static final String D3 = UUID.fromString("33333333-3333-3333-3333-333333333333").toString();

    private PersistentSimpleVectorStore pvs;
    private RagSearchService service;

    @BeforeEach
    void setUp() {
        pvs = mock(PersistentSimpleVectorStore.class);
        service = new RagSearchService();
        ReflectionTestUtils.setField(service, "vectorStore", pvs);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(service, "jdbcTemplate", null);
        ReflectionTestUtils.setField(service, "maxDocuments", 500);
    }

    private Document doc(String id, String owner, String cat, String text) {
        Map<String, Object> meta = owner == null ? Map.of("category", cat) : Map.of("userId", owner, "category", cat);
        return Document.builder().id(id).text(text).metadata(meta).build();
    }

    @Test
    @DisplayName("PersistentSimpleVectorStore.findDocument / listAllDocuments 直接读内存 store")
    void persistentStoreFindMethods() {
        PersistentSimpleVectorStore real = new PersistentSimpleVectorStore(mock(org.springframework.ai.embedding.EmbeddingModel.class), "/tmp/nonexist.json");
        Map<String, Document> backing = new java.util.concurrent.ConcurrentHashMap<>();
        backing.put("a", doc("a", USER, "Java", "t"));
        ReflectionTestUtils.setField(real, "store", backing);
        assertThat(real.findDocument("a").getId()).isEqualTo("a");
        assertThat(real.findDocument("missing")).isNull();
        assertThat(real.findDocument(null)).isNull();
        assertThat(real.listAllDocuments()).hasSize(1);
    }

    @Test
    @DisplayName("myItems：只统计本人条目，分类计数准确，支持按分类过滤")
    void myItemsFiltersOwnedAndCountsCategories() {
        when(pvs.listAllDocuments()).thenReturn(List.of(
                doc(D1, USER, "Spring", "s1"), doc(D2, USER, "Java", "j1"),
                doc(D3, USER, "Spring", "s2"), doc("d-shared", null, "Java", "shared")));

        var all = service.myItems(null, USER, 50);
        assertThat(all.totalOwned()).isEqualTo(3);
        assertThat(all.items()).hasSize(3);
        assertThat(all.categories()).extracting(m -> m.get("name")).containsExactly("Java", "Spring");

        var springOnly = service.myItems("Spring", USER, 50);
        assertThat(springOnly.items()).extracting(RagSearchService.OwnedItem::id).containsExactlyInAnyOrder(D1, D3);
        // totalOwned 是全部个人条目数，categories 仍是全局个人分类计数
        assertThat(springOnly.totalOwned()).isEqualTo(3);
    }

    @Test
    @DisplayName("编辑条目：非本人/不存在返回 false；非法长度抛 400；本人成功覆盖并清缓存")
    void updateOwnedDocument_checksOwnershipAndValidation() {
        when(pvs.findDocument(D1)).thenReturn(doc(D1, OTHER, "Java", "别人条目"));
        assertThat(service.updateOwnedDocument(D1, "新内容", "Java", USER)).isFalse();

        when(pvs.findDocument(D2)).thenReturn(null);
        assertThat(service.updateOwnedDocument(D2, "新内容", "Java", USER)).isFalse();

        assertThatThrownBy(() -> service.updateOwnedDocument(D1, "  ", "Java", USER))
                .isInstanceOf(BusinessException.class).hasMessageContaining("不能为空");
        assertThatThrownBy(() -> service.updateOwnedDocument(D1, "x".repeat(8193), "Java", USER))
                .isInstanceOf(BusinessException.class).hasMessageContaining("8192");
        assertThatThrownBy(() -> service.updateOwnedDocument(D1, "正文", "c".repeat(61), USER))
                .isInstanceOf(BusinessException.class).hasMessageContaining("分类名称");

        when(pvs.findDocument(D1)).thenReturn(doc(D1, USER, "Java", "旧内容"));
        assertThat(service.updateOwnedDocument(D1, "  更新后的正文  ", " ", USER)).isTrue();
        org.mockito.ArgumentCaptor<List<Document>> cap = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(pvs).add(cap.capture());
        Document saved = cap.getValue().get(0);
        assertThat(saved.getId()).isEqualTo(D1);
        assertThat(saved.getText()).isEqualTo("更新后的正文");
        assertThat(saved.getMetadata().get("category")).isEqualTo("通用");

        doThrow(new IllegalStateException("embed down")).when(pvs).add(anyList());
        assertThatThrownBy(() -> service.updateOwnedDocument(D1, "正文", "Java", USER))
                .isInstanceOf(BusinessException.class).hasMessageContaining("向量化服务暂时不可用");
    }

    @Test
    @DisplayName("批量删除：逐条归属过滤，共享/他人/非 UUID 不删，只删本人有效条目")
    void batchDeleteOwnedDocuments_filtersOwnership() {
        ReflectionTestUtils.setField(service, "jdbcTemplate", null);
        // jdbcTemplate == null 时 deleteOwnedDocument 走直接删除分支：传入 2 个合法 UUID + 1 个非 UUID
        int removed = service.batchDeleteOwnedDocuments(List.of(D1, D1, D2, "not-uuid", "  "), USER);
        assertThat(removed).isEqualTo(2);
        verify(pvs).delete(List.of(D1));
        verify(pvs).delete(List.of(D2));
        assertThat(service.batchDeleteOwnedDocuments(null, USER)).isZero();
    }

    @Test
    @DisplayName("分类重命名：空名/超长 400；无匹配返回 0；匹配条目批量改分类")
    void renameOwnedCategory_paths() {
        assertThatThrownBy(() -> service.renameOwnedCategory("A", "  ", USER)).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.renameOwnedCategory("A", "x".repeat(61), USER)).isInstanceOf(BusinessException.class);

        when(pvs.listAllDocuments()).thenReturn(List.of(doc(D1, USER, "Java", "t1"), doc(D2, USER, "Spring", "t2")));
        assertThat(service.renameOwnedCategory("不存在分类", "新", USER)).isZero();
        assertThat(service.renameOwnedCategory("Java", "Java 进阶", USER)).isEqualTo(1);
        verify(pvs).add(argThatList());
    }

    @SuppressWarnings("unchecked")
    private static List<Document> argThatList() {
        return org.mockito.ArgumentMatchers.argThat(l -> l.size() == 1
                && "Java 进阶".equals(l.get(0).getMetadata().get("category")));
    }

    @Test
    @DisplayName("search 异常抛 BusinessException 并标记检索不健康；成功检索后恢复健康并带 category 字段")
    @SuppressWarnings("unchecked")
    void searchFailureMarksUnhealthyAndCategoryInResult() throws Exception {
        ObjectMapper om = new ObjectMapper();
        Document d = doc(D1, USER, "MySQL", "InnoDB 事务");
        // distance 字段由 extractDistance 从 metadata 读取
        Document withScore = Document.builder().id(D1).text("InnoDB 事务")
                .metadata(Map.of("userId", USER, "category", "MySQL", "distance", 0.2)).build();
        when(pvs.similaritySearch(any(SearchRequest.class)))
                .thenThrow(new IllegalStateException("embedding timeout"))
                .thenReturn(List.of(withScore));

        assertThatThrownBy(() -> service.search("InnoDB", 3, USER))
                .isInstanceOf(BusinessException.class).hasMessageContaining("检索服务暂时不可用");
        assertThat(service.hasSearchSample()).isTrue();
        assertThat(service.retrievalHealthy()).isFalse();
        assertThat(service.lastSearchErrorReason()).contains("embedding");

        String json = service.search("InnoDB", 3, USER);
        assertThat(service.retrievalHealthy()).isTrue();
        assertThat(service.lastSearchErrorReason()).isNull();
        List<Map<String, Object>> arr = om.readValue(json, List.class);
        assertThat(arr.get(0).get("category")).isEqualTo("MySQL");
        assertThat(d.getText()).isEqualTo("InnoDB 事务");
    }
}
