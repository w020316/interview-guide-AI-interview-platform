import { describe, it, expect } from 'vitest'
import {
  checklistStorageKey,
  mergeChecklistKeys,
  normalizeServerKeys,
  parseLocalChecklist,
  serializeLocalChecklist,
  toggleChecklistKey,
} from './taskChecklist'

describe('taskChecklist（M07 今日任务账号同步）', () => {
  it('storage key 沿用旧前缀并区分账号', () => {
    expect(checklistStorageKey('alice')).toBe('offergo:daily:alice')
    expect(checklistStorageKey('')).toBe('offergo:daily:guest')
  })

  it('normalizeServerKeys 过滤非法值、去空白、去重并保持顺序', () => {
    expect(normalizeServerKeys(['a', ' a ', '', 1, null, 'b', 'a'])).toEqual(['a', 'b'])
    expect(normalizeServerKeys('not-array')).toEqual([])
    expect(normalizeServerKeys(undefined)).toEqual([])
  })

  it('本机缓存只在日期匹配时生效，损坏 JSON 不抛错', () => {
    const raw = serializeLocalChecklist('2027-01-02', ['resume', 'resume', 'job'])
    expect(raw).toContain('"date":"2027-01-02"')
    expect(parseLocalChecklist(raw, '2027-01-02')).toEqual(['resume', 'job'])
    expect(parseLocalChecklist(raw, '2027-01-03')).toEqual([])
    expect(parseLocalChecklist('{bad json', '2027-01-02')).toEqual([])
    expect(parseLocalChecklist(null, '2027-01-02')).toEqual([])
    expect(parseLocalChecklist(JSON.stringify({ date: '2027-01-02', keys: 'x' }), '2027-01-02')).toEqual([])
  })

  it('mergeChecklistKeys：服务端优先，本机独有键进入 migrated 供补写', () => {
    const merged = mergeChecklistKeys(['a', 'b'], ['b', 'c', 'c'])
    expect(merged.keys).toEqual(['a', 'b', 'c'])
    expect(merged.migrated).toEqual(['c'])
  })

  it('mergeChecklistKeys：服务端为空或非法时等于纯本机数据', () => {
    expect(mergeChecklistKeys(null, ['x'])).toEqual({ keys: ['x'], migrated: ['x'] })
    expect(mergeChecklistKeys([], [])).toEqual({ keys: [], migrated: [] })
  })

  it('toggleChecklistKey：添加/移除均幂等且不修改原数组', () => {
    const base = ['a']
    expect(toggleChecklistKey(base, 'b', true)).toEqual(['a', 'b'])
    expect(toggleChecklistKey(base, 'a', true)).toEqual(['a'])
    expect(toggleChecklistKey(['a', 'b'], 'a', false)).toEqual(['b'])
    expect(toggleChecklistKey(['a'], 'z', false)).toEqual(['a'])
    expect(base).toEqual(['a'])
  })
})
