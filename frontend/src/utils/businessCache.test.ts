import { describe, it, expect, beforeEach } from 'vitest'
import { clearUserBusinessCache, registerUserCacheClear } from './businessCache'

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

  // ── 内存缓存注册表（v1.91.4）─────────────────────────────────────────
  // 背景：sessionStorage 之外还有模块级单例状态（任务中心等），换账号时不会被
  // 上面的 SESSION_KEYS 清掉 —— P0-1 的同一故障形态，只是从 storage 搬进了内存。

  it('注册的清理器会在清理时被调用', () => {
    let called = 0
    registerUserCacheClear(() => { called += 1 })
    clearUserBusinessCache()
    expect(called).toBe(1)
  })

  it('某个清理器抛错不会阻断其它清理器（避免「登出只清了一半」）', () => {
    let secondCalled = 0
    registerUserCacheClear(() => { throw new Error('boom') })
    registerUserCacheClear(() => { secondCalled += 1 })
    expect(() => clearUserBusinessCache()).not.toThrow()
    expect(secondCalled).toBe(1)
  })
})
