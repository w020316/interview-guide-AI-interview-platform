package com.example.interview.service.job;

import com.example.interview.config.JobAgentProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Ruby China 招聘源字段口径测试（v1.107.0）
 *
 * <p>这套断言保护的是「不编造」：城市、薪资、公司名只能来自标题/正文里**明确写出**的内容，
 * 抽不到必须是「不限 / 见岗位详情」，而不是猜一个看起来合理值。
 */
@DisplayName("Ruby China 招聘源：字段口径与招聘帖过滤")
class RubyChinaJobProviderTest {

    private final RubyChinaJobProvider provider =
            new RubyChinaJobProvider(new ObjectMapper(), new JobAgentProperties());

    @Test
    @DisplayName("looksLikeHiring：已招到 / 求职帖必须被排除")
    void looksLikeHiring_filtersClosedAndSeekerPosts() {
        assertThat(RubyChinaJobProvider.looksLikeHiring("[已招到][广州] 高级 Ruby 工程师 招聘")).isFalse();
        assertThat(RubyChinaJobProvider.looksLikeHiring("[北京] 求职：5 年 Ruby 开发")).isFalse();
        assertThat(RubyChinaJobProvider.looksLikeHiring("[上海] 某科技 招聘 后端工程师")).isTrue();
        assertThat(RubyChinaJobProvider.looksLikeHiring("[远程] We are hiring: Senior Rails Dev")).isTrue();
        assertThat(RubyChinaJobProvider.looksLikeHiring("社区闲聊：今天天气不错")).isFalse();
    }

    @Test
    @DisplayName("toDto：城市/薪资来自明确写出的内容，公司抽不到回退「见岗位详情」")
    void toDto_extractsOnlyExplicitFields() {
        String html = "<p>📍 广州·天河智慧城</p><p>💰 15–20K/月</p><p>我们正在做跨境电商 SaaS。</p>";
        JobPlatformAdapter.JobDto dto = provider.toDto("44738", "[广州] 招聘 高级全栈工程师（Ruby on Rails）", html);

        assertThat(dto.externalId()).isEqualTo("rubychina-44738");
        assertThat(dto.companyName()).isEqualTo("见岗位详情");
        assertThat(dto.location()).isEqualTo("广州");
        assertThat(dto.salary()).isEqualTo("15–20K");
        assertThat(dto.jobType()).isEqualTo("技术");
        assertThat(dto.recruitType()).isEqualTo("SOCIAL");
        assertThat(dto.applyUrl()).isEqualTo("https://ruby-china.org/topics/44738");
        assertThat(dto.deadline()).as("上游无截止信息必须留空，不推算").isNull();
        assertThat(dto.description()).contains("跨境电商");
    }

    @Test
    @DisplayName("toDto：正文缺失时也必须产出可展示的岗位（不因详情失败丢弃）")
    void toDto_withoutDetail_stillProducesJob() {
        JobPlatformAdapter.JobDto dto = provider.toDto("123", "[北京] 在线教育公司 招聘 实习后端工程师", null);

        assertThat(dto.title()).contains("实习后端工程师");
        assertThat(dto.location()).isEqualTo("北京");
        assertThat(dto.recruitType()).isEqualTo("INTERN");
        assertThat(dto.salary()).isNull();
        assertThat(dto.description()).isNull();
    }

    @Test
    @DisplayName("公司名：关键词前的片段作为公司；没有则回退「见岗位详情」")
    void companyOf_takesPrefixBeforeHiringKeyword() {
        assertThat(RubyChinaJobProvider.companyOf("[杭州] 某医疗科技 招聘 后端"))
                .isEqualTo("某医疗科技");
        assertThat(RubyChinaJobProvider.companyOf("[上海] 招聘 前端工程师"))
                .as("关键词前没有公司名，不得编造")
                .isEqualTo("见岗位详情");
    }

    @Test
    @DisplayName("国内源标记：不进「海外远程」分栏；拉丁字母标题也不被误判为海外")
    void overseasFlag_isFalse() {
        assertThat(provider.overseas()).isFalse();
        assertThat(provider.platform()).isEqualTo("Ruby China 招聘");
    }
}
