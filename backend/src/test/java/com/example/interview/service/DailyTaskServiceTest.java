package com.example.interview.service;

import com.example.interview.entity.DailyTaskCheckEntity;
import com.example.interview.repository.DailyTaskCheckRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link DailyTaskService} 单测（v2.2.8，M07）。
 */
@ExtendWith(MockitoExtension.class)
class DailyTaskServiceTest {

    @Mock
    private DailyTaskCheckRepository repository;

    private DailyTaskService service;

    @BeforeEach
    void setUp() {
        service = new DailyTaskService(repository);
    }

    private static DailyTaskCheckEntity entity(String key) {
        return DailyTaskCheckEntity.builder()
                .userId("u1")
                .taskDate(LocalDate.now())
                .taskKey(key)
                .build();
    }

    @Test
    @DisplayName("checklist：按勾选顺序返回 keys 与 count，缺省日期取服务器当天")
    void checklist_returnsKeysAndCount() {
        String today = LocalDate.now().toString();
        when(repository.findByUserIdAndTaskDateOrderByCreatedAtAscIdAsc("u1", LocalDate.now()))
                .thenReturn(List.of(entity("resume"), entity("FOLLOW_UP:2")));

        Map<String, Object> result = service.checklist("u1", null);

        assertThat(result.get("date")).isEqualTo(today);
        assertThat(result.get("keys")).isEqualTo(List.of("resume", "FOLLOW_UP:2"));
        assertThat(result.get("count")).isEqualTo(2);
    }

    @Test
    @DisplayName("resolveDate：非法格式与超过 1 天的日期被拒绝，相邻时区日期放行")
    void resolveDate_validation() {
        LocalDate today = LocalDate.now();
        assertThat(service.resolveDate(today.toString())).isEqualTo(today);
        assertThat(service.resolveDate(today.plusDays(1).toString())).isEqualTo(today.plusDays(1));
        assertThat(service.resolveDate(today.minusDays(1).toString())).isEqualTo(today.minusDays(1));
        assertThatThrownBy(() -> service.resolveDate(today.plusDays(2).toString()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("只能同步今天");
        assertThatThrownBy(() -> service.resolveDate("2027/01/02"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("YYYY-MM-DD");
    }

    @Test
    @DisplayName("toggle(done=true)：尚不存在时写入一行并返回最新清单")
    void toggle_done_writesWhenAbsent() {
        LocalDate today = LocalDate.now();
        DailyTaskCheckEntity saved = entity("resume");
        when(repository.existsByUserIdAndTaskDateAndTaskKey("u1", today, "resume")).thenReturn(false);
        when(repository.findByUserIdAndTaskDateOrderByCreatedAtAscIdAsc("u1", today))
                .thenReturn(List.of())
                .thenReturn(List.of(saved));

        Map<String, Object> result = service.toggle("u1", today.toString(), "  resume  ", true);

        ArgumentCaptor<DailyTaskCheckEntity> captor = ArgumentCaptor.forClass(DailyTaskCheckEntity.class);
        verify(repository).saveAndFlush(captor.capture());
        assertThat(captor.getValue().getUserId()).isEqualTo("u1");
        assertThat(captor.getValue().getTaskDate()).isEqualTo(today);
        assertThat(captor.getValue().getTaskKey()).isEqualTo("resume");
        assertThat(result.get("keys")).isEqualTo(List.of("resume"));
        assertThat(result.get("count")).isEqualTo(1);
        verify(repository, never()).deleteByUserIdAndTaskDateAndTaskKey(any(), any(), any());
    }

    @Test
    @DisplayName("toggle(done=true)：已存在时不重复写入（幂等）")
    void toggle_done_existingIsIdempotent() {
        LocalDate today = LocalDate.now();
        when(repository.existsByUserIdAndTaskDateAndTaskKey("u1", today, "resume")).thenReturn(true);
        when(repository.findByUserIdAndTaskDateOrderByCreatedAtAscIdAsc("u1", today))
                .thenReturn(List.of(entity("resume")));

        Map<String, Object> result = service.toggle("u1", null, "resume", true);

        verify(repository, never()).saveAndFlush(any());
        assertThat(result.get("keys")).isEqualTo(List.of("resume"));
    }

    @Test
    @DisplayName("toggle(done=false)：按 用户+日期+标识 删除，未勾选过也视为成功")
    void toggle_undone_deletes() {
        LocalDate today = LocalDate.now();
        when(repository.findByUserIdAndTaskDateOrderByCreatedAtAscIdAsc("u1", today)).thenReturn(List.of());

        Map<String, Object> result = service.toggle("u1", today.toString(), "resume", false);

        verify(repository).deleteByUserIdAndTaskDateAndTaskKey("u1", today, "resume");
        assertThat(result.get("keys")).isEqualTo(List.of());
        assertThat(result.get("count")).isEqualTo(0);
    }

    @Test
    @DisplayName("toggle：空标识 / 超长标识 / 单日超上限均被拒绝")
    void toggle_inputValidation() {
        assertThatThrownBy(() -> service.toggle("u1", null, "   ", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不能为空");
        assertThatThrownBy(() -> service.toggle("u1", null, "x".repeat(201), true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("过长");

        LocalDate today = LocalDate.now();
        when(repository.existsByUserIdAndTaskDateAndTaskKey("u1", today, "new-key")).thenReturn(false);
        List<DailyTaskCheckEntity> full = IntStream.range(0, DailyTaskService.MAX_KEYS_PER_DAY)
                .mapToObj(i -> entity("k" + i))
                .toList();
        when(repository.findByUserIdAndTaskDateOrderByCreatedAtAscIdAsc("u1", today)).thenReturn(full);

        assertThatThrownBy(() -> service.toggle("u1", today.toString(), "new-key", true))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("上限");
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("toggle：并发双击触发唯一约束冲突时按幂等成功处理")
    void toggle_concurrentDuplicate_treatedAsSuccess() {
        LocalDate today = LocalDate.now();
        when(repository.existsByUserIdAndTaskDateAndTaskKey("u1", today, "resume")).thenReturn(false);
        when(repository.findByUserIdAndTaskDateOrderByCreatedAtAscIdAsc("u1", today)).thenReturn(List.of());
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        Map<String, Object> result = service.toggle("u1", today.toString(), "resume", true);

        assertThat(result.get("count")).isEqualTo(0);
    }
}
