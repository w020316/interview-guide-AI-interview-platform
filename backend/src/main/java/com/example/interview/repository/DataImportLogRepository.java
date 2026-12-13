package com.example.interview.repository;

import com.example.interview.entity.DataImportLogEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

/**
 * 数据导入幂等日志 Repository（第三批 C）。
 */
@Repository
public interface DataImportLogRepository extends JpaRepository<DataImportLogEntity, Long> {

    /** 按（用户, importId）查询幂等记录，判断该导入是否已提交过 */
    Optional<DataImportLogEntity> findByUserIdAndImportId(String userId, String importId);

    /** 注销账号（v1.100.0）：删除该用户全部导入幂等日志，返回删除条数（须在调用方事务内） */
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("delete from DataImportLogEntity e where e.userId = :userId")
    int deleteByUserId(@org.springframework.data.repository.query.Param("userId") String userId);
}
