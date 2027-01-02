import { describe, it, expect } from 'vitest'
import { validateJobTitle, JOB_TITLE_PLACEHOLDERS } from './jobTitle'

describe('utils/jobTitle 目标岗位占位词校验（Q05 / C04）', () => {
  it('空值给出「请填写目标岗位」', () => {
    expect(validateJobTitle('')).toBe('请填写目标岗位')
    expect(validateJobTitle('   ')).toBe('请填写目标岗位')
  })

  it('过短 / 过长被拦截', () => {
    expect(validateJobTitle('测')).toMatch(/至少 2 个字/)
    expect(validateJobTitle('岗'.repeat(121))).toMatch(/最长 120 字/)
  })

  it.each(['测试', '测试岗位', '正常字符串', '字符串', '测试字符串', 'placeholder', 'AAA', 'xxx', '123', 'asdf', '岗位'])(
    '占位词「%s」被拦截', (word) => {
      expect(validateJobTitle(word)).toMatch(/真实的岗位名称/)
    },
  )

  it('大小写与空白不影响占位词判定', () => {
    expect(validateJobTitle('  PlaceHolder  ')).toMatch(/真实的岗位名称/)
    expect(validateJobTitle('正 常 字 符 串')).toMatch(/真实的岗位名称/)
  })

  it('单字符重复与纯符号被拦截', () => {
    expect(validateJobTitle('哈哈哈')).toMatch(/真实的岗位名称/)
    expect(validateJobTitle('。。。')).toMatch(/真实的岗位名称/)
    expect(validateJobTitle('11111')).toMatch(/真实的岗位名称/)
  })

  it('真实岗位名通过（含带「测试」的真实岗位，不能误伤）', () => {
    for (const ok of ['Java 后端开发工程师', '产品经理', '测试工程师', '前端开发工程师', 'UI/UX 设计师', 'C++ 开发工程师', 'AI 应用开发', '数据分析师']) {
      expect(validateJobTitle(ok)).toBeNull()
    }
  })

  it('整段 JD 粘贴被拦截并引导分框填写', () => {
    const jd = '岗位职责：负责后端服务研发，参与系统设计。任职要求：熟悉 Java 与 Spring Boot。'
    expect(validateJobTitle(jd)).toMatch(/岗位描述请放到/)
  })

  it('占位词清单包含本次实测暴露的全部词', () => {
    for (const w of ['测试', '正常字符串', '字符串', '测试字符串', 'placeholder']) {
      expect(JOB_TITLE_PLACEHOLDERS).toContain(w)
    }
  })
})
