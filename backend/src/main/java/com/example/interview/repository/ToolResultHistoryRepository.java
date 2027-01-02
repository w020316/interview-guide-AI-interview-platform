package com.example.interview.repository;

import com.example.interview.entity.ToolResultHistoryEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 工具结果历史仓库（v2.2.6，体验审计缺失功能 M05/M06）。
 *
 * <p>对应 {@code tool_result_history} 表：JD 拆解 / 差距诊断 / 求职信 / 谈薪的结果留存。
 * 列表查询按时间倒序、由服务层限制返回条数；删除必须带 userId 条件（IDOR 防线）。
 */
public interface ToolResultHistoryRepository extends JpaRepository<ToolResultHistoryEntity, Long> {

    List<ToolResultHistoryEntity> findTop50ByUserIdAndToolOrderByCreatedAtDesc(String userId, String tool);

    /**
     * 删除本人的一条历史（带 userId 条件，防越权删除他人记录）。
     *
     * @return 删除的行数（0 = 记录不存在或不属于该用户）
     */
    @Transactional
    long deleteByIdAndUserId(Long id, String userId);
}
