import { describe, it, expect, beforeEach } from 'vitest'
import { draftKey, saveDraft, loadDraft, clearDraft } from './draftStash'

describe('utils/draftStash 表单草稿保护（M03）', () => {
  beforeEach(() => localStorage.clear())

  it('按作用域与用户隔离草稿键', () => {
    expect(draftKey('feedback', '小吴同学')).not.toBe(draftKey('feedback', 'alice'))
    expect(draftKey('feedback', '')).toContain(':anon')
    expect(draftKey('feedback', '小吴同学').startsWith('offergo:draft:feedback:')).toBe(true)
  })

  it('保存后可读回，清空内容等价于删除草稿', () => {
    const k = draftKey('feedback', 'alice')
    saveDraft(k, '这是一段还没提交的反馈')
    expect(loadDraft(k)).toBe('这是一段还没提交的反馈')
    saveDraft(k, '   ')
    expect(loadDraft(k)).toBe('')
  })

  it('超长输入被截断到上限，避免撑爆 localStorage', () => {
    const k = draftKey('feedback', 'alice')
    saveDraft(k, 'x'.repeat(30000))
    expect(loadDraft(k).length).toBe(20000)
  })

  it('clearDraft 后读不到', () => {
    const k = draftKey('feedback', 'alice')
    saveDraft(k, 'draft')
    clearDraft(k)
    expect(loadDraft(k)).toBe('')
  })
})
