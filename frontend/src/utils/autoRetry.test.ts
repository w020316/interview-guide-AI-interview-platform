import { describe, it, expect, vi } from 'vitest'
import { withAutoRetry, defaultShouldRetry, describeRetryFailure } from './autoRetry'

describe('utils/autoRetry 只读请求自动重试（Q14/M03）', () => {
  it('默认对超时/5xx 重试一次', async () => {
    const fn = vi.fn()
      .mockRejectedValueOnce(Object.assign(new Error('Request failed with status code 502'), { response: { status: 502 } }))
      .mockResolvedValueOnce('ok')
    const onRetry = vi.fn()
    const res = await withAutoRetry(fn, { delayMs: 0, onRetry })
    expect(res).toBe('ok')
    expect(fn).toHaveBeenCalledTimes(2)
    expect(onRetry).toHaveBeenCalledWith(1)
  })

  it('429 限流不自动重试（避免加重限流）', async () => {
    expect(defaultShouldRetry({ response: { status: 429 } })).toBe(false)
    const fn = vi.fn().mockRejectedValue({ response: { status: 429 } })
    await expect(withAutoRetry(fn, { delayMs: 0 })).rejects.toMatchObject({ response: { status: 429 } })
    expect(fn).toHaveBeenCalledTimes(1)
  })

  it('4xx 业务错误不重试，超时（无 response）可重试', async () => {
    expect(defaultShouldRetry({ response: { status: 400 } })).toBe(false)
    expect(defaultShouldRetry({ code: 'ECONNABORTED', message: 'timeout' })).toBe(true)
    const fn = vi.fn().mockRejectedValue({ response: { status: 404 } })
    await expect(withAutoRetry(fn, { delayMs: 0 })).rejects.toBeTruthy()
    expect(fn).toHaveBeenCalledTimes(1)
  })

  it('重试仍失败时抛出最后一次错误', async () => {
    const fn = vi.fn().mockRejectedValue({ response: { status: 503 } })
    await expect(withAutoRetry(fn, { delayMs: 0, retries: 1 })).rejects.toMatchObject({ response: { status: 503 } })
    expect(fn).toHaveBeenCalledTimes(2)
  })

  it('失败归因区分超时与限流', () => {
    expect(describeRetryFailure({ code: 'ECONNABORTED' }, 15, 'AI 用量统计')).toContain('超过 15 秒未返回')
    expect(describeRetryFailure({ response: { status: 429 } }, 15, 'AI 用量统计')).toContain('限流')
    expect(describeRetryFailure(new Error('boom'), 15, '反馈')).toContain('已自动重试 1 次')
  })
})
