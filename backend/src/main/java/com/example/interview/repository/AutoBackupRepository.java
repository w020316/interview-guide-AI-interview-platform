package com.example.interview.repository;

import com.example.interview.entity.AutoBackupEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface AutoBackupRepository extends JpaRepository<AutoBackupEntity, Long> {

    /** 我的历史快照（最新在前，保留窗口内最多 7 份） */
    List<AutoBackupEntity> findTop7ByUserIdOrderByCreatedAtDesc(String userId);

    /** 最新一份（给「最近自动备份时间」展示） */
    AutoBackupEntity findFirstByUserIdOrderByCreatedAtDesc(String userId);

    /** 保留清理：删除早于 before 的快照 */
    @Modifying
    @Query("delete from AutoBackupEntity b where b.createdAt < :before")
    int deleteByCreatedAtBefore(@Param("before") LocalDateTime before);
}
