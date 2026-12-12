package com.example.interview.repository;

import com.example.interview.entity.JobPostingEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 岗位仓库「历史重复岗位下架」测试（v1.94.0，体验审计 #3）。
 *
 * <p>用真实的 H2 仓库验证 {@link JobPostingRepository#deactivateDuplicates()}：
 * <ol>
 *   <li>同 platform + 公司 + 岗位 + 地点的重复行只保留一行，其余下架；</li>
 *   <li>不同公司 / 不同岗位 / 不同地点 / 不同平台互不影响；</li>
 *   <li>下架而非删除（总行数不变，可恢复）；</li>
 *   <li>幂等——再调用一次必须返回 0。</li>
 * </ol>
 */
@DataJpaTest
@ActiveProfiles("local")
@DisplayName("岗位仓库：历史重复岗位下架")
class JobPostingRepositoryDuplicatesTest {

    @Autowired
    private JobPostingRepository repository;

    @Autowired
    private PlatformTransactionManager txManager;

    private static JobPostingEntity job(String platform, String externalId,
                                        String company, String title, String location) {
        return JobPostingEntity.builder()
                .platform(platform)
                .externalId(externalId)
                .title(title)
                .companyName(company)
                .location(location)
                .recruitType("AUTUMN")
                .active(true)
                .build();
    }

    private void seed() {
        repository.saveAll(List.of(
                // 同公司同岗位同地点，externalId 不同 → 历史重复（保留 1 行）
                job("内置精选", "a1", "字节跳动", "2027 届秋季校园招聘·技术类", "北京"),
                job("内置精选", "a2", "字节跳动", "2027 届秋季校园招聘·技术类", "北京"),
                job("内置精选", "a3", "字节跳动", "2027 届秋季校园招聘·技术类", "北京"),
                // 同公司同岗位但地点不同 → 不算重复
                job("内置精选", "a4", "字节跳动", "2027 届秋季校园招聘·技术类", "深圳"),
                // 同平台同岗位但公司不同 → 不算重复
                job("内置精选", "a5", "腾讯", "2027 届秋季校园招聘·技术类", "北京"),
                // 同公司同岗位但平台不同 → 不算重复
                job("智联招聘", "a6", "字节跳动", "2027 届秋季校园招聘·技术类", "北京"),
                // 无重复的独立岗位
                job("内置精选", "a7", "美团", "Java 后端工程师", "上海")));
        repository.flush();
    }

    private Integer deactivateDuplicates() {
        return new TransactionTemplate(txManager).execute(status ->
                repository.deactivateDuplicates());
    }

    private List<JobPostingEntity> activeByExternalId(String externalId) {
        return repository.findAll().stream()
                .filter(j -> externalId.equals(j.getExternalId()))
                .toList();
    }

    @Test
    @DisplayName("同公司+同岗位+同地点的 3 行只保留 1 行；不同地点/公司/平台的互不影响")
    void deactivateDuplicates_keepsOneRowPerGroup() {
        seed();

        Integer affected = deactivateDuplicates();

        assertThat(affected).isEqualTo(2);
        // 表内总行数不变：下架可恢复，不物理删除
        assertThat(repository.count()).isEqualTo(7);

        // 重复组（内置精选 + 字节跳动 + 同岗位 + 北京 = a1/a2/a3）内恰好剩 1 行 active
        List<String> activeIdsInGroup = repository.findAll().stream()
                .filter(j -> "内置精选".equals(j.getPlatform())
                        && "字节跳动".equals(j.getCompanyName())
                        && "2027 届秋季校园招聘·技术类".equals(j.getTitle())
                        && "北京".equals(j.getLocation()))
                .filter(j -> Boolean.TRUE.equals(j.getActive()))
                .map(JobPostingEntity::getExternalId)
                .toList();
        assertThat(activeIdsInGroup)
                .as("重复组内仍 active 的行；全部行状态: %s", repository.findAll().stream()
                        .map(j -> j.getExternalId() + "=" + j.getActive())
                        .toList())
                .containsExactly("a3");

        // 其余岗位全部保持 active
        for (String id : List.of("a4", "a5", "a6", "a7")) {
            assertThat(activeByExternalId(id).get(0).getActive()).isTrue();
        }
    }

    @Test
    @DisplayName("幂等：第二次调用返回 0")
    void deactivateDuplicates_isIdempotent() {
        seed();

        assertThat(deactivateDuplicates()).isEqualTo(2);
        assertThat(deactivateDuplicates()).isZero();
        assertThat(repository.count()).isEqualTo(7);
    }
}
