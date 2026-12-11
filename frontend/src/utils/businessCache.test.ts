import { describe, it, expect, beforeEach } from 'vitest'
import { clearUserBusinessCache } from './businessCache'

/**
 * 账号级缓存清理（P0-1）。
 *
 * 背景：`/resume` 的分析结果曾跨账号残留，导致新账号看到上一位用户的数据。
 * 这里锁定「登出/登录时必须清掉哪些键」，防止后续新增缓存时漏清。
 */
describe('clearUserBusinessCache', () => {
  beforeEach(() => sessionStorage.clear())

  it('清空简历分析结果与面试带入的简历摘要', () => {
    sessionStorage.setItem('offergo_last_resume_analysis', '{"result":"x"}')
    sessionStorage.setItem('interview_prefill_resume', '简历原文')
    clearUserBusinessCache()
    expect(sessionStorage.getItem('offergo_last_resume_analysis')).toBeNull()
    expect(sessionStorage.getItem('interview_prefill_resume')).toBeNull()
  })

  it('不误删主题、已见版本等非账号级偏好', () => {
    sessionStorage.setItem('interview-theme', 'dark')
    clearUserBusinessCache()
    expect(sessionStorage.getItem('interview-theme')).toBe('dark')
  })
})
