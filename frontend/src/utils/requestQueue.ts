/**
 * 前端请求并发闸门（v2.3.0 · 体验问题 Q03）。
 *
 * <h2>要解决的问题</h2>
 * 页面一加载就并发 6–9 个接口（首页 9、个人中心 9、管理后台 6），后端唤醒后瞬间
 * 集中放行，叠加同 IP 限流（60 次/分钟）容易触发 429 —— 用户看到的是一排失败提示。
 * 与其等 429 之后补救，不如在客户端把并发压到后端能从容处理的档位：
 * 同时在途最多 {@link queueConfig.maxConcurrent} 个，其余在队列里排队，
 * 前一个结束立即放行下一个。
 *
 * <h2>边界</h2>
 * - 只约束「同时在途数量」，不重试、不缓存、不改变请求语义；
 * - 释放必须幂等（同一个请求可能走到多个返回分支，重复调用只释放一次）；
 * - 队列严格 FIFO，避免某个请求被持续饿死。
 */

export const queueConfig = {
  /** 同时在途的最大请求数 */
  maxConcurrent: 4,
}

let active = 0
const waiters: Array<() => void> = []

/** 获取一个并发名额；返回幂等的释放函数 */
export function acquireRequestSlot(): Promise<() => void> {
  return new Promise((resolve) => {
    const grant = () => {
      active += 1
      let released = false
      resolve(() => {
        if (released) return
        released = true
        active -= 1
        const next = waiters.shift()
        if (next) next()
      })
    }
    if (active < queueConfig.maxConcurrent) grant()
    else waiters.push(grant)
  })
}

/** 当前在途数（调试 / 单测） */
export function activeRequestCount(): number {
  return active
}

/** 队列中等待数（调试 / 单测） */
export function queuedRequestCount(): number {
  return waiters.length
}

/** 单测用：重置状态 */
export function __resetRequestQueueForTest(): void {
  active = 0
  waiters.length = 0
}
