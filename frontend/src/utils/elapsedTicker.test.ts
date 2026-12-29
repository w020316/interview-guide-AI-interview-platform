import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { startElapsedTicker } from './elapsedTicker'

describe('elapsedTicker 秒表心跳', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })
  afterEach(() => {
    vi.useRealTimers()
    vi.restoreAllMocks()
  })

  it('无 Worker 环境回退 setInterval，按秒推进回调', () => {
    const ticks: number[] = []
    const stop = startElapsedTicker((t) => ticks.push(t), 1000)
    expect(ticks.length).toBe(1) // 立即触发一次

    vi.advanceTimersByTime(3000)
    expect(ticks.length).toBe(4)
    stop()
    vi.advanceTimersByTime(5000)
    expect(ticks.length).toBe(4)
    stop() // 幂等，不报错
  })

  it('页面恢复可见 / 聚焦 / 点击时立即补刷，不依赖下一次定时器', () => {
    const ticks: number[] = []
    const stop = startElapsedTicker((t) => ticks.push(t), 1000)
    const before = ticks.length
    document.dispatchEvent(new Event('visibilitychange'))
    window.dispatchEvent(new Event('focus'))
    expect(ticks.length).toBe(before + 2)
    stop()
  })

  it('Worker 可用时优先走 Worker 心跳，停止时 terminate 并移除监听', () => {
    const posted: unknown[] = []
    const terminate = vi.fn()
    const instances: FakeWorker[] = []
    class FakeWorker {
      onmessage: ((e: { data: number }) => void) | null = null
      constructor(public url: string) {
        instances.push(this)
      }
      postMessage(m: unknown) { posted.push(m) }
      terminate() { terminate() }
    }
    vi.stubGlobal('Worker', FakeWorker)
    const urlCreate = URL.createObjectURL
    const urlRevoke = URL.revokeObjectURL
    URL.createObjectURL = vi.fn(() => 'blob:fake-ticker')
    URL.revokeObjectURL = vi.fn()

    try {
      const ticks: number[] = []
      const stop = startElapsedTicker((t) => ticks.push(t), 1000)
      expect(instances).toHaveLength(1)
      expect(instances[0].url).toBe('/heartbeat-worker.js')
      expect(posted).toContainEqual({ cmd: 'start', ms: 1000 })
      instances[0].onmessage?.({ data: 123456 })
      expect(ticks).toContain(123456)
      stop()
      expect(terminate).toHaveBeenCalledTimes(1)
    } finally {
      URL.createObjectURL = urlCreate
      URL.revokeObjectURL = urlRevoke
      vi.unstubAllGlobals()
    }
  })
})
