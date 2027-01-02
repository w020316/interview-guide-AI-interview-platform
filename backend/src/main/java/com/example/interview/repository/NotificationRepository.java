package com.example.interview.repository;

import com.example.interview.entity.NotificationEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface NotificationRepository extends JpaRepository<NotificationEntity, Long> {

    /** 我的最近通知（最新在前，前端默认拉 20 条） */
    List<NotificationEntity> findByUserIdOrderByCreatedAtDesc(String userId, Pageable pageable);

    List<NotificationEntity> findByUserIdOrderByCreatedAtDesc(String userId);

    long countByUserIdAndReadFalse(String userId);

    boolean existsByUserIdAndTypeAndRefId(String userId, String type, String refId);

    /** 标记单条已读（归属校验由调用方按 userId 条件保证） */
    @Modifying
    @Query("update NotificationEntity n set n.read = true where n.id = :id and n.userId = :userId")
    int markRead(@Param("id") Long id, @Param("userId") String userId);

    /** 全部已读 */
    @Modifying
    @Query("update NotificationEntity n set n.read = true where n.userId = :userId and n.read = false")
    int markAllRead(@Param("userId") String userId);

    /** 删除单条（归属校验：必须同时匹配 userId，防 IDOR）v2.3.0 M04 */
    @Modifying
    @Query("delete from NotificationEntity n where n.id = :id and n.userId = :userId")
    int deleteOne(@Param("id") Long id, @Param("userId") String userId);

    /** 清空我的全部通知 v2.3.0 M04 */
    @Modifying
    @Query("delete from NotificationEntity n where n.userId = :userId")
    int deleteAllByUserId(@Param("userId") String userId);

    /** 保留清理：删除早于 before 的通知 */
    @Modifying
    @Query("delete from NotificationEntity n where n.createdAt < :before")
    int deleteByCreatedAtBefore(@Param("before") LocalDateTime before);
}
