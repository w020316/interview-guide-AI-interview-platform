import { describe, expect, it } from 'vitest'
import {
  filterSessions,
  sessionExportFileName,
  sessionsToMarkdown,
  sessionsToJson,
  type SessionExportItem,
} from './sessionExport'

const item = (over: Partial<SessionExportItem> = {}): SessionExportItem => ({
  sessionId: 'abc-123',
  jobDescription: 'Java 后端',
  status: 'FINISHED',
  createdAt: '2026-12-01T10:00:00',
  questions: [
    {
      question: 'HashMap 的底层实现？',
      category: 'Java基础',
      difficulty: 'MEDIUM',
      userAnswer: '数组 + 链表 + 红黑树',
      evaluationScore: 85,
      referenceAnswer: '见 JDK 源码',
    },
    { question: '未作答的题', userAnswer: null, evaluationScore: null },
  ],
  ...over,
})

describe('sessionExportFileName', () => {
  it('含日期与扩展名', () => {
    expect(sessionExportFileName('json', new Date(2026, 11, 13))).toBe('面试记录-2026-12-13.json')
    expect(sessionExportFileName('md', new Date(2026, 11, 13))).toBe('面试记录-2026-12-13.md')
  })
})

describe('filterSessions', () => {
  it('未传 selected 时返回全部', () => {
    const all = [item(), item({ sessionId: 'b' })]
    expect(filterSessions(all)).toHaveLength(2)
    expect(filterSessions(all, new Set())).toHaveLength(2)
  })
  it('按所选 sessionId 过滤，保持原顺序', () => {
    const all = [item({ sessionId: 'a' }), item({ sessionId: 'b' }), item({ sessionId: 'c' })]
    const out = filterSessions(all, new Set(['c', 'a']))
    expect(out.map((s) => s.sessionId)).toEqual(['a', 'c'])
  })
})

describe('sessionsToJson', () => {
  it('包含元信息与会话明细，且为合法 JSON', () => {
    const json = sessionsToJson([item()])
    const parsed = JSON.parse(json)
    expect(parsed.exportedFrom).toBe('OfferGo')
    expect(parsed.sessionCount).toBe(1)
    expect(parsed.questionCount).toBe(2)
    expect(parsed.sessions[0].sessionId).toBe('abc-123')
    expect(parsed.sessions[0].questions[0].evaluationScore).toBe(85)
  })
  it('空列表输出零计数骨架', () => {
    const parsed = JSON.parse(sessionsToJson([]))
    expect(parsed.sessionCount).toBe(0)
    expect(parsed.sessions).toEqual([])
  })
})

describe('sessionsToMarkdown', () => {
  it('会话为章、题目为节，含回答/评分/统计', () => {
    const md = sessionsToMarkdown([item()])
    expect(md).toContain('# 面试记录导出（共 1 场）')
    expect(md).toContain('## 1. Java 后端')
    expect(md).toContain('状态：已完成')
    expect(md).toContain('### 1. HashMap 的底层实现？（Java基础 · MEDIUM · 得分 85）')
    expect(md).toContain('**我的回答**')
    expect(md).toContain('数组 + 链表 + 红黑树')
    expect(md).toContain('平均 85 分')
  })
  it('未作答题不产生回答块；无评分不出现平均分', () => {
    const md = sessionsToMarkdown([item({
      questions: [{ question: '只有一题', userAnswer: null, evaluationScore: null }],
    })])
    expect(md).toContain('### 1. 只有一题')
    expect(md).not.toContain('**我的回答**')
    expect(md).not.toContain('平均')
    expect(md).toContain('已作答 0')
  })
  it('jobDescription 为空显示「未指定岗位」', () => {
    const md = sessionsToMarkdown([item({ jobDescription: null })])
    expect(md).toContain('## 1. 未指定岗位')
  })
})
