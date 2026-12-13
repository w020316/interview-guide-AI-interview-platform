package com.example.interview.repository;

import com.example.interview.entity.FeedbackEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface FeedbackRepository extends JpaRepository<FeedbackEntity, Long> {

    /** 我的反馈（最新在前） */
    List<FeedbackEntity> findByUserIdOrderByCreatedAtDesc(String userId);

    /** 管理后台分页（可按状态过滤，status 为 null 时查全部） */
    Page<FeedbackEntity> findByStatusIgnoreCase(String status, Pageable pageable);

    long countByStatusIgnoreCase(String status);
}
