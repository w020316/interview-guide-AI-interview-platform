package com.example.interview.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 自动备份快照实体（v1.103.0，缺失功能清单 #11：数据自动定时备份）。
 *
 * <p>每日凌晨由 {@code AutoBackupService} 为每个有数据的用户生成一份
 * {@link com.example.interview.service.BackupService#export} 快照（同一 JSON 格式，
 * 可直接用「从备份导入」恢复）。滚动保留最近 7 份，更早的由清理任务删除。
 */
@Data
@NoArgsConstructor
@Entity
@Table(name = "auto_backup", indexes = {
        @Index(name = "idx_auto_backup_user", columnList = "user_id")
})
public class AutoBackupEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 用户 ID（JWT subject） */
    @Column(name = "user_id", nullable = false, length = 64)
    private String userId;

    /** 备份 JSON（BackupService.export 的完整结构，恢复走既有导入链路） */
    @Column(name = "data_json", nullable = false, columnDefinition = "TEXT")
    private String dataJson;

    /** 快照内数据总条数（用于列表展示，不必解析 JSON） */
    @Column(name = "item_count", nullable = false)
    private Integer itemCount = 0;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @PrePersist
    void prePersist() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
