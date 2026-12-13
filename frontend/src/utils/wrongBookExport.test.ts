import { describe, expect, it } from 'vitest'
import { wrongBookFileName, wrongBookToCsv, wrongBookToMarkdown, type WrongQuestionExportItem } from './wrongBookExport'

const item = (over: Partial<WrongQuestionExportItem> = {}): WrongQuestionExportItem => ({
  question: 'HashMap 的底层原理是什么？',
  category: 'Java 基础',
  difficulty: 'MEDIUM',
  evaluationScore: 45,
  userAnswer: '基于数组加链表',
  referenceAnswer: 'JDK 8 后采用数组+链表+红黑树',
  jobDescription: 'Java 后端',
  ...over,
})

describe('wrongBookFileName', () => {
  it('文件名含阈值与日期，扩展名正确', () => {
    const name = wrongBookFileName(60, 'md', new Date(2026, 11, 13))
    expect(name).toBe('错题本-低于60分-2026-12-13.md')
    expect(wrongBookFileName(70, 'csv', new Date(2026, 11, 13))).toBe('错题本-低于70分-2026-12-13.csv')
  })
})

describe('wrongBookToMarkdown', () => {
  it('含标题、总数、导出时间与逐题结构', () => {
    const md = wrongBookToMarkdown([item()], 60, new Date(2026, 11, 13, 15, 0))
    expect(md).toContain('# 错题本（低于 60 分 · 共 1 题）')
    expect(md).toContain('导出时间：2026/12/13')
    expect(md).toContain('## 1. HashMap 的底层原理是什么？')
    expect(md).toContain('分类：Java 基础')
    expect(md).toContain('难度：中等')
    expect(md).toContain('得分：45')
    expect(md).toContain('**我的回答**')
    expect(md).toContain('**参考答案**')
  })

  it('缺失字段（无分类/无答案）不出现空标签', () => {
    const md = wrongBookToMarkdown([item({ category: null, difficulty: null, userAnswer: null, referenceAnswer: null, jobDescription: null })], 70)
    expect(md).not.toContain('分类：')
    expect(md).not.toContain('难度：')
    expect(md).not.toContain('我的回答')
    expect(md).not.toContain('参考答案')
    expect(md).toContain('## 1. HashMap 的底层原理是什么？')
  })
})

describe('wrongBookToCsv', () => {
  it('表头 8 列，数据行序号递增、难度转中文', () => {
    const csv = wrongBookToCsv([item(), item({ question: 'Redis 持久化方式？', difficulty: 'EASY' })])
    const lines = csv.replace(/^\uFEFF/, '').split('\r\n')
    expect(lines[0]).toContain('"序号"')
    expect(lines[0]).toContain('"参考答案"')
    expect(lines[1]).toContain('"中等"')
    expect(lines[2]).toContain('"简单"')
    expect(lines[2]).toContain('"Redis 持久化方式？"')
  })

  it('公式注入防护：以 = 开头的题目被前置单引号', () => {
    const csv = wrongBookToCsv([item({ question: '=SUM(A1:A2)' })])
    expect(csv).toContain("'=SUM(A1:A2)")
  })

  it('含引号与换行的答案被正确转义', () => {
    const csv = wrongBookToCsv([item({ userAnswer: '他说"冗余"\n然后沉默' })])
    expect(csv).toContain('""冗余""')
    expect(csv).toContain('\n然后沉默')
  })
})
