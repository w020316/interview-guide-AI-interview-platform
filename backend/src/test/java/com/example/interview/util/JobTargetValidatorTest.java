package com.example.interview.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JobTargetValidatorTest {

    @Test
    @DisplayName("P3-13：合法岗位名称通过（含英文缩写、中文岗位、2 字岗位）")
    void validTargetsPass() {
        assertThat(JobTargetValidator.isValid("Java 后端开发工程师")).isTrue();
        assertThat(JobTargetValidator.isValid("AI")).isTrue();
        assertThat(JobTargetValidator.isValid("算法工程师")).isTrue();
        assertThat(JobTargetValidator.validateError(" Java 后端 ")).isNull();
    }

    @Test
    @DisplayName("P3-13：空值、过短、超长、占位词、纯数字符号均被拒绝并给出明确原因")
    void invalidTargetsRejected() {
        assertThat(JobTargetValidator.validateError(null)).contains("不能为空");
        assertThat(JobTargetValidator.validateError("  ")).contains("不能为空");
        assertThat(JobTargetValidator.validateError("J")).contains("至少 2 个字");
        assertThat(JobTargetValidator.validateError("a".repeat(121))).contains("最长 120 个字");
        assertThat(JobTargetValidator.validateError("正常字符串")).contains("真实的岗位名称");
        assertThat(JobTargetValidator.validateError("Test")).contains("真实的岗位名称");
        assertThat(JobTargetValidator.validateError("123456")).contains("只有数字或符号");
        assertThat(JobTargetValidator.validateError("---")).contains("只有数字或符号");
    }

    @Test
    @DisplayName("P3-13：出题主题校验允许长 JD 与 1 字母夹具，但拦截占位词与纯符号")
    void topicValidationAllowsJdAndShortLetter() {
        assertThat(JobTargetValidator.validateTopicError("j")).isNull();
        assertThat(JobTargetValidator.validateTopicError("Java 后端工程师，负责分布式交易系统 ".repeat(50))).isNull();
        assertThat(JobTargetValidator.validateTopicError("正常字符串")).contains("真实的岗位名称");
        assertThat(JobTargetValidator.validateTopicError("   ")).isEqualTo("简历和岗位描述不能为空");
        assertThat(JobTargetValidator.validateTopicError("!!!")).contains("中英文");
        assertThat(JobTargetValidator.validateTopicError("a".repeat(2001))).contains("过长");
        assertThat(JobTargetValidator.validateTopicError(null)).isNotNull();
    }
}
