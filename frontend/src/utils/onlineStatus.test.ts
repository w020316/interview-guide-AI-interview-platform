import { afterEach, describe, expect, it } from 'vitest'
import { isOnline } from './onlineStatus'

describe('onlineStatus 共享在线状态（P3-08）', () => {
  afterEach(() => {
    window.dispatchEvent(new Event('online'))
  })

  it('默认跟随 navigator.onLine，收到 offline/online 事件时同步更新', () => {
    window.dispatchEvent(new Event('offline'))
    expect(isOnline.value).toBe(false)
    window.dispatchEvent(new Event('online'))
    expect(isOnline.value).toBe(true)
  })
})
