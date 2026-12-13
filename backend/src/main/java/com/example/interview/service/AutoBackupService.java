package com.example.interview.service;

import com.example.interview.entity.AutoBackupEntity;
import com.example.interview.repository.AutoBackupRepository;
import com.example.interview.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 数据自动定时备份服务（v1.103.0，缺失功能清单 #11）。
 *
 * <h2>口径</h2>
 * 每日 03:30 串行为每个用户生成 {@link BackupService#export} 快照（与手动导出同一 JSON
 * 结构，可直接用「从备份导入」恢复），滚动保留最近 7 份。用户量级小（免费层单实例），
 * 逐用户串行 + 每用户独立 try/catch，单人失败不影响他人。
 *
 * <h2>内存约束（512MB）</h2>
 * export 内建截断上限（200 会话 / 2000 条），单份 JSON 峰值几百 KB；串行处理及时释放，
 * 不并发堆积。全空数据用户跳过（没有要备份的东西，纯占行）。
 */
@Service
public class AutoBackupService {

    private static final Logger log = LoggerFactory.getLogger(AutoBackupService.class);

    /** 快照保留份数（每日一份，即最近 7 天） */
    static final int KEEP_SNAPSHOTS = 7;

    @Autowired
    private BackupService backupService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AutoBackupRepository repository;

    @Autowired
    private ObjectMapper objectMapper;

    /** 每日自动备份（03:30，错开 04:00 的用量清理） */
    @Scheduled(cron = "0 30 3 * * *")
    public void runDaily() {
        try {
            List<Long> userIds = userRepository.findAll().stream().map(u -> u.getId()).toList();
            int created = 0;
            int skipped = 0;
            for (Long id : userIds) {
                try {
                    if (snapshot(String.valueOf(id)) != null) {
                        created++;
                    } else {
                        skipped++;
                    }
                } catch (Exception e) {
                    // 单人失败不影响他人（数据异常/超限等）
                    log.warn("自动备份单用户失败：userId={} 原因={}", id, e.getMessage());
                }
            }
            int cleaned = repository.deleteByCreatedAtBefore(
                    LocalDateTime.now().minusDays(KEEP_SNAPSHOTS + 1));
            log.info("自动备份完成：生成 {} 份，跳过空数据 {} 人，清理过期 {} 份", created, skipped, cleaned);
        } catch (Exception e) {
            log.warn("自动备份任务失败：{}", e.getMessage());
        }
    }

    /**
     * 为单个用户生成一份快照；全空数据返回 null（不落库）。
     *
     * <p>统计口径：备份 counts 里除 profile 外全部为 0 视为「无数据」。
     */
    public AutoBackupEntity snapshot(String userId) {
        Map<String, Object> exported = backupService.export(userId);
        @SuppressWarnings("unchecked")
        Map<String, Object> counts = (Map<String, Object>) exported.getOrDefault("counts", Map.of());
        long totalItems = counts.values().stream()
                .filter(v -> v instanceof Number n)
                .mapToLong(v -> ((Number) v).longValue())
                .sum();
        // counts 含 resumes/sessions/questions/...（profile 不在 counts 里），
        // questions 由服务端计出非 0 也算「有数据」；全部为 0 则跳过
        if (totalItems <= 0) {
            return null;
        }
        String json = objectMapper.valueToTree(exported).toString();

        AutoBackupEntity e = new AutoBackupEntity();
        e.setUserId(userId);
        e.setDataJson(json);
        e.setItemCount((int) Math.min(totalItems, Integer.MAX_VALUE));
        e.setCreatedAt(LocalDateTime.now());
        return repository.save(e);
    }

    /** 我的历史快照（不含 JSON 正文，供列表展示） */
    public List<Map<String, Object>> mySnapshots(String userId) {
        return repository.findTop7ByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(b -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", b.getId());
                    item.put("createdAt", b.getCreatedAt());
                    item.put("itemCount", b.getItemCount());
                    item.put("sizeBytes", b.getDataJson().length());
                    return item;
                })
                .toList();
    }

    /** 取一份快照的完整 JSON；归属不符或不存在返回 null（防 IDOR） */
    public String snapshotPayload(String userId, Long id) {
        return repository.findById(id)
                .filter(b -> b.getUserId().equals(userId))
                .map(AutoBackupEntity::getDataJson)
                .orElse(null);
    }
}
