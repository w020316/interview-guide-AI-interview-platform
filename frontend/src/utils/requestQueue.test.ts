import { describe, it, expect, beforeEach } from 'vitest'
import {
  acquireRequestSlot,
  activeRequestCount,
  queuedRequestCount,
  queueConfig,
  __resetRequestQueueForTest,
} from './requestQueue'

describe('utils/requestQueue 并发闸门', () => {
  beforeEach(() => {
    __resetRequestQueueForTest()
  })

  it('不超过并发上限时立即放行', async () => {
    const releases = await Promise.all(
      Array.from({ length: queueConfig.maxConcurrent }, () => acquireRequestSlot()),
    )
    expect(activeRequestCount()).toBe(queueConfig.maxConcurrent)
    expect(queuedRequestCount()).toBe(0)
    releases.forEach((r) => r())
    expect(activeRequestCount()).toBe(0)
  })

  it('超过上限的请求排队，前一个释放后按 FIFO 放行', async () => {
    const first: Array<() => void> = []
    for (let i = 0; i < queueConfig.maxConcurrent; i++) first.push(await acquireRequestSlot())
    let granted = false
    const pending = acquireRequestSlot().then((release) => {
      granted = true
      return release
    })
    await Promise.resolve()
    expect(granted).toBe(false)
    expect(queuedRequestCount()).toBe(1)

    first[0]()
    const release = await pending
    expect(granted).toBe(true)
    expect(queuedRequestCount()).toBe(0)
    // 释放的是被放行的名额
    release()
    first.slice(1).forEach((r) => r())
    expect(activeRequestCount()).toBe(0)
  })

  it('释放函数幂等：重复调用不会多释放名额', async () => {
    const slots: Array<() => void> = []
    for (let i = 0; i < queueConfig.maxConcurrent; i++) slots.push(await acquireRequestSlot())
    // 填满后第 5 个排队
    let p5Done = false
    const p5 = acquireRequestSlot().then((r) => { p5Done = true; return r })
    await Promise.resolve()
    expect(p5Done).toBe(false)

    // 对同一个名额重复释放 3 次：只有第一次生效，只放行 p5
    slots[0](); slots[0](); slots[0]()
    const r5 = await p5
    expect(p5Done).toBe(true)
    expect(activeRequestCount()).toBe(queueConfig.maxConcurrent)

    // 第 6 个仍在排队（重复释放没有额外腾出名额）
    let p6Done = false
    const p6 = acquireRequestSlot().then((r) => { p6Done = true; return r })
    await Promise.resolve()
    expect(p6Done).toBe(false)

    slots[1]()
    const r6 = await p6
    expect(p6Done).toBe(true)
    slots.slice(2).forEach((r) => r())
    r5(); r6()
    expect(activeRequestCount()).toBe(0)
  })
})
