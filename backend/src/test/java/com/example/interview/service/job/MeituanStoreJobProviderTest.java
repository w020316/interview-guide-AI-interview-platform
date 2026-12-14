package com.example.interview.service.job;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 美团门店与物流岗源测试（v1.107.1）
 *
 * <p>重点锁定两件事：
 * ① 请求体必须带 {@code jobShareType=2}（与主站岗位池区分，拉错池子等于这个源不存在）；
 * ② 「零售类 / 物流类」这类与系统 jobType 不等价的类别**不能硬塞**，交给分类服务。
 */
@DisplayName("美团门店与物流岗源：请求体与字段口径")
class MeituanStoreJobProviderTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final MeituanStoreJobProvider provider = new MeituanStoreJobProvider(mapper);

    @Test
    @DisplayName("请求体：jobShareType=2 + 页码透传")
    void buildBody_usesStoreChannel() {
        String body = MeituanStoreJobProvider.buildBody(3);
        assertThat(body).contains("\"jobShareType\":\"2\"");
        assertThat(body).contains("\"pageNo\":3");
        assertThat(body).doesNotContain("\"jobShareType\":\"1\"");
    }

    @Test
    @DisplayName("页数推导：ceil(total/50)，非法值回退保守上限")
    void maxPageOf_ceilsTotal() {
        assertThat(MeituanStoreJobProvider.maxPageOf(2716)).isEqualTo(55);
        assertThat(MeituanStoreJobProvider.maxPageOf(50)).isEqualTo(1);
        assertThat(MeituanStoreJobProvider.maxPageOf(0)).isEqualTo(10);
    }

    @Test
    @DisplayName("解析：externalId 带 mt2- 前缀，城市列表拼接，零售类不硬塞 jobType")
    void parse_mapsStoreJob() throws Exception {
        String json = """
                {"data":{"list":[
                  {"jobUnionId":"4508617820","name":"华南仓拣经理","jobFamily":"零售类",
                   "cityList":[{"name":"广州市"},{"name":"深圳市"}],
                   "jobDuty":"负责仓库拣货排班","jobRequirement":"3 年以上仓储经验","workYear":null},
                  {"jobUnionId":"4508617821","name":"门店店员（实习）","jobFamily":"物流类",
                   "cityList":[{"name":"北京市"}],"jobDuty":"门店收银","jobRequirement":null}
                ]}}
                """;

        List<JobPlatformAdapter.JobDto> jobs = provider.parse(mapper.readTree(json));

        assertThat(jobs).hasSize(2);
        JobPlatformAdapter.JobDto first = jobs.get(0);
        assertThat(first.externalId()).isEqualTo("mt2-4508617820");
        assertThat(first.companyName()).isEqualTo("美团");
        assertThat(first.location()).isEqualTo("广州市、深圳市");
        assertThat(first.jobType()).as("零售类与系统枚举不等价，交分类服务").isNull();
        assertThat(first.applyUrl()).contains("jobUnionId=4508617820");
        assertThat(first.description()).contains("仓库拣货");
        assertThat(jobs.get(1).recruitType()).isEqualTo("INTERN");
    }
}
