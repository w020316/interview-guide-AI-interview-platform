import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

const { ensureAwakeMock } = vi.hoisted(() => ({ ensureAwakeMock: vi.fn(() => Promise.resolve(true)) }))
vi.mock('./backendWake', () => ({ ensureAwake: () => ensureAwakeMock() }))

import {
  netState,
  netConfig,
  reportNetworkFailure,
  reportNetworkSuccess,
  dismissRecovery,
  probeRecovery,
  __resetNetworkStatusForTest,
} from './networkStatus'

describe('utils/networkStatus 全局降级状态', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2027-01-02T23:10:00+08:00'))
    __resetNetworkStatusForTest()
    ensureAwakeMock.mockReset()
    ensureAwakeMock.mockResolvedValue(true)
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('503/唤醒信号（wake）一次即进入降级', () => {
    reportNetworkFailure('wake', '后端正在唤醒')
    expect(netState.degraded).toBe(true)
    expect(netState.kind).toBe('wake')
  })

  it('429（limit）立即降级并带 Retry-After 倒计时', () => {
    reportNetworkFailure('limit', '操作过于频繁', 30)
    expect(netState.degraded).toBe(true)
    expect(netState.kind).toBe('limit')
    expect(netState.retryAt).toBe(Date.now() + 30_000)
  })

  it('429 缺省 Retry-After 使用默认 15 秒倒计时', () => {
    reportNetworkFailure('limit', '限流')
    expect(netState.retryAt).toBe(Date.now() + netConfig.defaultRetryAfterSec * 1000)
  })

  it('网络层单次失败不降级，窗口内第 2 次才降级', () => {
    reportNetworkFailure('network', '请求未收到响应')
    expect(netState.degraded).toBe(false)
    reportNetworkFailure('network', '请求未收到响应')
    expect(netState.degraded).toBe(true)
    expect(netState.kind).toBe('network')
  })

  it('超过统计窗口后重新计数（不会因历史失败误降级）', () => {
    reportNetworkFailure('network', 'x')
    vi.advanceTimersByTime(netConfig.windowMs + 1000)
    reportNetworkFailure('network', 'x')
    expect(netState.degraded).toBe(false)
    reportNetworkFailure('network', 'x')
    expect(netState.degraded).toBe(true)
  })

  it('普通 5xx 需连续 3 次才降级', () => {
    reportNetworkFailure('error', 'e')
    reportNetworkFailure('error', 'e')
    expect(netState.degraded).toBe(false)
    reportNetworkFailure('error', 'e')
    expect(netState.degraded).toBe(true)
    expect(netState.kind).toBe('error')
  })

  it('成功响应解除降级并记录 recovered，可手动关闭', () => {
    reportNetworkFailure('wake', 'w')
    reportNetworkSuccess()
    expect(netState.degraded).toBe(false)
    expect(netState.recovered).toBe(true)
    expect(netState.recoveredFrom).toBe('wake')
    dismissRecovery()
    expect(netState.recovered).toBe(false)
  })

  it('探测成功会把降级态转为已恢复', async () => {
    reportNetworkFailure('wake', 'w')
    const ok = await probeRecovery()
    expect(ok).toBe(true)
    expect(netState.degraded).toBe(false)
    expect(netState.recovered).toBe(true)
  })

  it('探测失败保持降级态', async () => {
    ensureAwakeMock.mockResolvedValue(false)
    reportNetworkFailure('wake', 'w')
    const ok = await probeRecovery()
    expect(ok).toBe(false)
    expect(netState.degraded).toBe(true)
  })
})
