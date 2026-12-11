import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest'
import { defineComponent, h, nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import { useAiWait } from './aiWait'

/**
 * useAiWait（v1.91.4 · 体验审计 P2-18）
 *
 * 锁住三件事，都是「看起来对、改一行就坏」的：
 * 1. 取消后 phase 必须停在 'cancelled'（finally 里不能把它覆盖回 idle）；
 * 2. 「停止等待」在 8s 之前不出现（低于实测中位就是误触陷阱）；
 * 3. 组件卸载必须 abort —— 否则请求继续跑、回调写进已卸载组件。
 */
describe('useAiWait', () => {
  beforeEach(() => {
    vi.useFakeTimers()
  })
  afterEach(() => {
    vi.useRealTimers()
  })

  it('成功后回到 idle，并返回结果', async () => {
    const wait = useAiWait()
    const r = await wait.run(async () => 'OK')
    expect(r).toEqual({ ok: true, value: 'OK' })
    expect(wait.phase.value).toBe('idle')
  })

  it('abort 后判定为「已取消」而不是失败，且 phase 停在 cancelled', async () => {
    const wait = useAiWait()
    const pending = wait.run(
      (signal) =>
        new Promise<string>((_resolve, reject) => {
          signal.addEventListener('abort', () => {
            const err = new Error('canceled') as Error & { code?: string }
            err.code = 'ERR_CANCELED'
            reject(err)
          })
        })
    )
    expect(wait.phase.value).toBe('running')
    wait.cancel()
    const r = await pending
    expect(r).toEqual({ ok: false, cancelled: true })
    // 关键回归点：finally 不能把 cancelled 覆盖回 idle
    expect(wait.phase.value).toBe('cancelled')
  })

  it('非取消的异常判定为失败，并带回原始错误', async () => {
    const wait = useAiWait()
    const boom = new Error('后端 500')
    const r = await wait.run(async () => {
      throw boom
    })
    expect(r).toEqual({ ok: false, cancelled: false, error: boom })
    expect(wait.phase.value).toBe('idle')
  })

  it('「停止等待」默认等待 8s 后才出现', async () => {
    const wait = useAiWait()
    void wait.run(() => new Promise<string>(() => {}))
    expect(wait.cancelVisible.value).toBe(false)

    vi.advanceTimersByTime(7_000)
    await nextTick()
    expect(wait.cancelVisible.value).toBe(false)

    vi.advanceTimersByTime(1_500)
    await nextTick()
    expect(wait.cancelVisible.value).toBe(true)
  })

  it('已用时长按 秒 / 分:秒 两种形态展示', async () => {
    const wait = useAiWait()
    void wait.run(() => new Promise<string>(() => {}))

    vi.advanceTimersByTime(12_000)
    await nextTick()
    expect(wait.elapsedLabel.value).toBe('12s')

    vi.advanceTimersByTime(72_000)
    await nextTick()
    expect(wait.elapsedLabel.value).toBe('1:24')
  })

  it('组件卸载时自动 abort，请求信号变为 aborted', async () => {
    let captured: AbortSignal | null = null
    const Comp = defineComponent({
      setup() {
        const wait = useAiWait()
        void wait.run((signal) => {
          captured = signal
          return new Promise<string>(() => {})
        })
        return () => h('div')
      },
    })
    const wrapper = mount(Comp)
    await nextTick()
    expect(captured).not.toBeNull()
    expect(captured!.aborted).toBe(false)

    wrapper.unmount()
    expect(captured!.aborted).toBe(true)
  })
})
