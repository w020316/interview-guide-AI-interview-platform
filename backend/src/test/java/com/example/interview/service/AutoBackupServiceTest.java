package com.example.interview.service;

import com.example.interview.entity.AutoBackupEntity;
import com.example.interview.entity.UserEntity;
import com.example.interview.repository.AutoBackupRepository;
import com.example.interview.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AutoBackupService 单元测试（v1.103.0 · 数据自动定时备份）")
class AutoBackupServiceTest {

    @Mock
    private BackupService backupService;

    @Mock
    private UserRepository userRepository;

    @Mock
    private AutoBackupRepository repository;

    @Spy
    private ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private AutoBackupService service;

    @BeforeEach
    void setUp() {
        lenientExport(Map.of("counts", Map.of("resumes", 0)));
    }

    /** stub backupService.export 返回指定结构（默认全空 → 应跳过） */
    private void lenientExport(Map<String, Object> exported) {
        org.mockito.Mockito.lenient().when(backupService.export(any()))
                .thenReturn(new java.util.LinkedHashMap<>(exported));
    }

    @Test
    @DisplayName("snapshot：全空数据用户跳过（不落库）")
    void snapshot_skipsEmptyUser() {
        assertThat(service.snapshot("42")).isNull();
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("snapshot：有数据用户保存 JSON 与条数")
    void snapshot_savesData() {
        lenientExport(Map.of("counts", Map.of(
                "resumes", 2, "sessions", 1, "questions", 5,
                "applications", 0, "events", 0, "favoriteQuestions", 0,
                "storyBank", 0, "jobFavorites", 0)));

        AutoBackupEntity saved = new AutoBackupEntity();
        saved.setId(9L);
        when(repository.save(any())).thenAnswer(inv -> {
            AutoBackupEntity e = inv.getArgument(0);
            e.setId(9L);
            return e;
        });

        AutoBackupEntity e = service.snapshot("42");
        assertThat(e).isNotNull();
        ArgumentCaptor<AutoBackupEntity> cap = ArgumentCaptor.forClass(AutoBackupEntity.class);
        verify(repository).save(cap.capture());
        assertThat(cap.getValue().getUserId()).isEqualTo("42");
        assertThat(cap.getValue().getItemCount()).isEqualTo(8); // 2+1+5
        assertThat(cap.getValue().getDataJson()).contains("\"resumes\":2");
    }

    @Test
    @DisplayName("runDaily：逐用户串行，单人异常不影响他人")
    void runDaily_isolatesFailures() {
        UserEntity u1 = UserEntity.builder().id(1L).username("a").passwordHash("h").build();
        UserEntity u2 = UserEntity.builder().id(2L).username("b").passwordHash("h").build();
        when(userRepository.findAll()).thenReturn(List.of(u1, u2));
        // 注意顺序：any() 通配 stub 必须先注册，doThrow("1") 后注册才能覆盖它（后声明优先）
        lenientExport(Map.of("counts", Map.of("resumes", 3)));
        org.mockito.Mockito.doThrow(new RuntimeException("bad user"))
                .when(backupService).export("1");
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        service.runDaily();

        ArgumentCaptor<AutoBackupEntity> cap = ArgumentCaptor.forClass(AutoBackupEntity.class);
        verify(repository).save(cap.capture());
        assertThat(cap.getValue().getUserId()).isEqualTo("2"); // 只有用户 2 成功
        verify(repository).deleteByCreatedAtBefore(any());
    }

    @Test
    @DisplayName("mySnapshots：映射为元信息（不含 JSON 正文）")
    void mySnapshots_mapsMeta() {
        AutoBackupEntity b = new AutoBackupEntity();
        b.setId(5L);
        b.setUserId("42");
        b.setDataJson("{\"counts\":{}}");
        b.setItemCount(3);
        when(repository.findTop7ByUserIdOrderByCreatedAtDesc("42")).thenReturn(List.of(b));

        List<Map<String, Object>> items = service.mySnapshots("42");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).get("id")).isEqualTo(5L);
        assertThat(items.get(0).get("itemCount")).isEqualTo(3);
        assertThat(items.get(0).get("sizeBytes")).isEqualTo(b.getDataJson().length());
        assertThat(items.get(0)).doesNotContainKey("dataJson");
    }

    @Test
    @DisplayName("snapshotPayload：归属不符或不存在 → null（防 IDOR）")
    void snapshotPayload_checksOwnership() {
        AutoBackupEntity b = new AutoBackupEntity();
        b.setId(5L);
        b.setUserId("42");
        b.setDataJson("{}");
        when(repository.findById(5L)).thenReturn(Optional.of(b));

        assertThat(service.snapshotPayload("42", 5L)).isEqualTo("{}");
        assertThat(service.snapshotPayload("99", 5L)).isNull();
        when(repository.findById(6L)).thenReturn(Optional.empty());
        assertThat(service.snapshotPayload("42", 6L)).isNull();
    }
}
