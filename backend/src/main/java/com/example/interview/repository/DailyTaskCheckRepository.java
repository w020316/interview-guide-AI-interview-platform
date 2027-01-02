package com.example.interview.repository;

import com.example.interview.entity.DailyTaskCheckEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

/**
 * 每日任务勾选仓库（v2.2.8，体验审计缺失功能 M07）。
 */
public interface DailyTaskCheckRepository extends JpaRepository<DailyTaskCheckEntity, Long> {

    /** 某用户某日的全部已勾选任务（按勾选时间正序，返回顺序稳定便于前端渲染） */
    List<DailyTaskCheckEntity> findByUserIdAndTaskDateOrderByCreatedAtAscIdAsc(String userId, LocalDate taskDate);

    boolean existsByUserIdAndTaskDateAndTaskKey(String userId, LocalDate taskDate, String taskKey);

    /** 取消勾选（带 userId 条件，防越权删除他人记录）；返回删除行数 */
    @Transactional
    long deleteByUserIdAndTaskDateAndTaskKey(String userId, LocalDate taskDate, String taskKey);
}
