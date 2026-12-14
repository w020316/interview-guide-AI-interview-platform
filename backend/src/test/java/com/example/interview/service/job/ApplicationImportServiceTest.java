package com.example.interview.service.job;

import com.example.interview.entity.JobApplicationEntity;
import com.example.interview.repository.JobApplicationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ApplicationImportService 单元测试（第三批 F · 原子导入）")
class ApplicationImportServiceTest {

    @Mock private JobApplicationRepository repository;
    @Mock private PlatformTransactionManager transactionManager;
    @InjectMocks private ApplicationImportService service;

    @BeforeEach
    void setUp() {
        service.initWriteTemplate();
        lenient().when(transactionManager.getTransaction(any()))
                .thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus());
    }

    private Map<String, Object> row(String company, String title) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("companyName", company);
        m.put("title", title);
        return m;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> summary(Map<String, Object> result) {
        return (Map<String, Object>) result.get("summary");
    }

    @Test
    @DisplayName("dryRun：零写库，四类分类正确（新增/跳过/错误）")
    void dryRun_zeroWriteAndClassification() {
        JobApplicationEntity existing = JobApplicationEntity.builder()
                .id(1L).userId("u1").jobId(1L)
                .companyName("美团").title("后端").status("PLANNED").build();
        when(repository.findByUserIdOrderByUpdatedAtDesc("u1")).thenReturn(List.of(existing));

        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row("字节跳动", "Java 后端"));        // ADD
        rows.add(row("美团", "后端"));                 // SKIP（已在台账）
        rows.add(row("腾讯", "前端"));                 // ADD
        Map<String, Object> bad = new LinkedHashMap<>();
        bad.put("title", "缺公司");
        rows.add(bad);                                 // ERROR

        Map<String, Object> result = service.run("u1", "csv", rows, true);

        assertThat(result.get("dryRun")).isEqualTo(true);
        assertThat(result.get("canApply")).isEqualTo(false);
        Map<String, Object> s = summary(result);
        assertThat(s.get("added")).isEqualTo(2);
        assertThat(s.get("skipped")).isEqualTo(1);
        assertThat(s.get("errors")).isEqualTo(1);

        // dryRun 必须零写库
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("dryRun：去重键大小写/空格不敏感")
    void dryRun_dedupeNormalization() {
        JobApplicationEntity existing = JobApplicationEntity.builder()
                .id(1L).userId("u1").jobId(1L)
                .companyName("ByteDance").title("Java").status("PLANNED").build();
        when(repository.findByUserIdOrderByUpdatedAtDesc("u1")).thenReturn(List.of(existing));

        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row(" bytedance ", " java "));  // 归一化后与已有一致 → SKIP

        Map<String, Object> result = service.run("u1", "csv", rows, true);

        assertThat(summary(result).get("skipped")).isEqualTo(1);
        assertThat(summary(result).get("added")).isEqualTo(0);
    }

    @Test
    @DisplayName("dryRun：批次内重复行只计一次新增，其余跳过")
    void dryRun_batchDuplicate() {
        when(repository.findByUserIdOrderByUpdatedAtDesc("u1")).thenReturn(List.of());

        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row("字节", "Java"));
        rows.add(row("字节", "Java"));

        Map<String, Object> result = service.run("u1", "paste", rows, true);

        assertThat(summary(result).get("added")).isEqualTo(1);
        assertThat(summary(result).get("skipped")).isEqualTo(1);
    }

    @Test
    @DisplayName("apply：单事务原子写入，新增行落库；致命错误则不写")
    void apply_writesNewRows() {
        when(repository.findByUserIdOrderByUpdatedAtDesc("u1")).thenReturn(List.of());

        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row("字节跳动", "Java 后端"));
        rows.add(row("腾讯", "前端"));

        Map<String, Object> result = service.run("u1", "csv", rows, false);

        assertThat(result.get("applied")).isEqualTo(true);
        ArgumentCaptor<JobApplicationEntity> captor = ArgumentCaptor.forClass(JobApplicationEntity.class);
        verify(repository, org.mockito.Mockito.times(2)).save(captor.capture());
        assertThat(captor.getAllValues()).extracting(JobApplicationEntity::getCompanyName)
                .containsExactlyInAnyOrder("字节跳动", "腾讯");
        assertThat(captor.getAllValues().get(0).getJobId()).isNegative();
    }

    @Test
    @DisplayName("apply：存在致命错误行 → applied=false，message 明确，且零写库")
    void apply_fatalError_zeroWrite() {
        when(repository.findByUserIdOrderByUpdatedAtDesc("u1")).thenReturn(List.of());

        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row("字节跳动", "Java 后端"));
        Map<String, Object> bad = new LinkedHashMap<>();
        bad.put("companyName", "腾讯"); // 缺 title
        rows.add(bad);

        Map<String, Object> result = service.run("u1", "csv", rows, false);

        assertThat(result.get("canApply")).isEqualTo(false);
        assertThat(result.get("applied")).isEqualTo(false);
        assertThat(result.get("message").toString()).contains("未写入任何数据");
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("P1-7：字段超长在落库前被拦，给出可定位的行级原因（不是通用 500）")
    void apply_overlongField_reportsRowLevelReason() {
        when(repository.findByUserIdOrderByUpdatedAtDesc("u1")).thenReturn(List.of());

        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row("字节跳动", "Java 后端"));
        Map<String, Object> overlong = new LinkedHashMap<>();
        overlong.put("companyName", "腾讯");
        overlong.put("title", "x".repeat(320));      // 上限 200 —— 先命中
        overlong.put("location", "y".repeat(150));   // 上限 100 —— 被 title 抢先
        rows.add(overlong);

        Map<String, Object> result = service.run("u1", "xlsx", rows, false);

        assertThat(result.get("canApply")).isEqualTo(false);
        assertThat(result.get("applied")).isEqualTo(false);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fatal = (List<Map<String, Object>>) result.get("fatalErrors");
        assertThat(fatal).hasSize(1);
        assertThat(fatal.get(0).get("index")).isEqualTo(1);
        assertThat(fatal.get(0).get("message").toString())
                .contains("岗位名称超长")
                .contains("320/200");
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("P1-7：地点超长同样被拦（上限 100，不是只校验标题）")
    void apply_overlongLocation_reported() {
        when(repository.findByUserIdOrderByUpdatedAtDesc("u1")).thenReturn(List.of());

        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Object> bad = row("腾讯", "后端");
        bad.put("location", "深圳市南山区".repeat(30)); // 180 字 > 100
        rows.add(bad);

        Map<String, Object> result = service.run("u1", "xlsx", rows, false);

        assertThat(result.get("canApply")).isEqualTo(false);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> fatal = (List<Map<String, Object>>) result.get("fatalErrors");
        assertThat(fatal).hasSize(1);
        assertThat(fatal.get(0).get("message").toString()).contains("工作地点超长");
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("MERGE：仅补缺失字段，不覆盖已有值（R7）")
    void apply_mergeFillsOnlyMissingFields() {
        JobApplicationEntity existing = JobApplicationEntity.builder()
                .id(1L).userId("u1").jobId(1L)
                .companyName("字节").title("Java")
                .location("北京")           // 已有，不得覆盖
                .salary(null)               // 缺失，可补
                .applyUrl(null)             // 缺失，可补
                .status("PLANNED").build();
        when(repository.findByUserIdOrderByUpdatedAtDesc("u1")).thenReturn(List.of(existing));

        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Object> m = row("字节", "Java");
        m.put("location", "上海");      // 不应覆盖
        m.put("salary", "30k");
        m.put("applyUrl", "https://x");
        rows.add(m);

        Map<String, Object> result = service.run("u1", "csv", rows, true);

        assertThat(summary(result).get("merged")).isEqualTo(1);
        // dryRun 不落库、不改动实体
        verify(repository, never()).save(any());
        assertThat(existing.getLocation()).isEqualTo("北京");
        assertThat(existing.getSalary()).isNull();
    }

    @Test
    @DisplayName("状态/日期归一：非法状态回落 PLANNED，多格式日期解析")
    void normalization_statusAndDate() {
        assertThat(ApplicationImportService.parseStatus("applied")).isEqualTo("APPLIED");
        assertThat(ApplicationImportService.parseStatus("BAD")).isEqualTo("PLANNED");
        assertThat(ApplicationImportService.parseStatus(null)).isEqualTo("PLANNED");
        assertThat(ApplicationImportService.parseDate("2026-10-08")).isEqualTo(LocalDate.of(2026, 10, 8));
        assertThat(ApplicationImportService.parseDate("2026/10/8")).isEqualTo(LocalDate.of(2026, 10, 8));
        assertThat(ApplicationImportService.parseDate("不是日期")).isNull();
        assertThat(ApplicationImportService.parseDate("")).isNull();
    }

    @Test
    @DisplayName("v1.106.1 B4：中文「阶段/状态」必须被识别，不能静默重置为待投递")
    void parseStatus_chineseLabels_areRecognized() {
        assertThat(ApplicationImportService.parseStatus("已投递")).isEqualTo("APPLIED");
        assertThat(ApplicationImportService.parseStatus("面试中")).isEqualTo("INTERVIEW");
        assertThat(ApplicationImportService.parseStatus("已拿 Offer")).isEqualTo("OFFER");
        assertThat(ApplicationImportService.parseStatus("已拿offer")).isEqualTo("OFFER");
        assertThat(ApplicationImportService.parseStatus("已笔试")).isEqualTo("WRITTEN_TEST");
        assertThat(ApplicationImportService.parseStatus("已淘汰")).isEqualTo("REJECTED");
        assertThat(ApplicationImportService.parseStatus("已放弃")).isEqualTo("WITHDRAWN");
        assertThat(ApplicationImportService.parseStatus("有回复")).isEqualTo("REPLIED");
        assertThat(ApplicationImportService.parseStatus("待投递")).isEqualTo("PLANNED");
        // 未识别值仍回落 PLANNED，但必须能被 isStatusRecognized 判出来（用于给出可见警告）
        assertThat(ApplicationImportService.parseStatus("去面试了")).isEqualTo("PLANNED");
        assertThat(ApplicationImportService.isStatusRecognized("去面试了")).isFalse();
        assertThat(ApplicationImportService.isStatusRecognized("面试中")).isTrue();
        assertThat(ApplicationImportService.isStatusRecognized(null)).isTrue();
    }

    @Test
    @DisplayName("v1.106.1 B4：未识别状态在 dryRun 汇总里计入 warnings，且行级给出可读原因")
    @SuppressWarnings("unchecked")
    void dryRun_unrecognizedStatus_producesVisibleWarning() {
        when(repository.findByUserIdOrderByUpdatedAtDesc("u1")).thenReturn(List.of());

        List<Map<String, Object>> rows = new ArrayList<>();
        Map<String, Object> ok = row("字节跳动", "Java 后端");
        ok.put("status", "面试中");
        rows.add(ok);
        Map<String, Object> weird = row("腾讯", "前端");
        weird.put("status", "去面试了");
        rows.add(weird);

        Map<String, Object> result = service.run("u1", "csv", rows, true);

        assertThat(summary(result).get("errors")).isEqualTo(0);
        assertThat(summary(result).get("warnings")).isEqualTo(1);
        List<Map<String, Object>> planRows = (List<Map<String, Object>>) result.get("rows");
        assertThat(planRows).hasSize(2);
        assertThat(planRows.get(0)).doesNotContainKey("warning");
        assertThat((String) planRows.get(1).get("warning")).contains("去面试了").contains("待投递");
        // 已识别的中文状态按真实状态落库（预览 normalized 里就能看到）
        Map<String, Object> normalized = (Map<String, Object>) planRows.get(0).get("normalized");
        assertThat(normalized.get("status")).isEqualTo("INTERVIEW");
    }

    @Test
    @DisplayName("去重键归一化：去空格 + 大小写不敏感")
    void dedupeKey_normalization() {
        assertThat(ApplicationImportService.dedupeKey(" Byte ", "Java"))
                .isEqualTo(ApplicationImportService.dedupeKey("byte", " java "));
    }

    @Test
    @DisplayName("合成 jobId：稳定且不同内容不碰撞")
    void syntheticJobId_stableAndDistinct() {
        long a1 = ApplicationImportService.syntheticJobId("字节", "Java");
        long a2 = ApplicationImportService.syntheticJobId("字节", "Java");
        long b = ApplicationImportService.syntheticJobId("腾讯", "Java");
        assertThat(a1).isEqualTo(a2).isNegative();
        assertThat(a1).isNotEqualTo(b);
    }
}
