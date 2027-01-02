import { reactive } from 'vue'
import { ensureAwake } from './backendWake'

/**
 * 全站服务降级状态（v2.3.0 · 缺失功能 M03 / 体验问题 Q01、Q03）。
 *
 * <h2>为什么需要</h2>
 * 后端 Render 免费实例休眠唤醒失败时，/api/health 会连续 3–4 分钟返回 503
 * （`x-render-routing: hibernate-wake-error`）；页面并发 6–9 个接口同时失败。
 * 此前每个失败各自弹一条 toast，用户只能在满屏错误里盲猜「是网断了还是服务挂了」。
 *
 * <h2>职责</h2>
 * - 统计窗口内失败次数，按类型判定是否进入「全局降级」：
 *   - `wake`（冷启动/休眠唤醒 502/503/504/超时）：立即降级，展示唤醒进度；
 *   - `limit`（429）：立即降级，展示「约 N 秒后可重试」倒计时；
 *   - `network`（无 HTTP 响应的网络层失败）：10s 内 ≥2 次才降级（排除单次偶发抖动）；
 *   - `error`（服务端 5xx 业务失败）：10s 内 ≥3 次才降级。
 * - 任意一次成功响应即视为恢复：`recovered=true`，由横幅提示「服务已恢复，重新加载」。
 *
 * <p>本模块只维护状态，不发请求；探测恢复由 App 层的横幅组件驱动（`ensureAwake` 单飞）。
 * api 层只调用 {@link reportNetworkFailure} / {@link reportNetworkSuccess}。
 */

export type DegradedKind = 'wake' | 'limit' | 'network' | 'error'

export const netState = reactive({
  /** 当前是否处于全局降级态 */
  degraded: false,
  /** 本次降级的原因分类（'' = 未降级） */
  kind: '' as '' | DegradedKind,
  /** 降级开始时间戳 */
  since: 0,
  /** 429 等场景下允许重试的时间戳（0 = 无倒计时限制） */
  retryAt: 0,
  /** 最近一次失败文案（供横幅展示上下文） */
  message: '',
  /** 是否刚刚从降级中恢复（横幅展示「服务已恢复」提示） */
  recovered: false,
  /** 从哪个原因恢复（用于恢复文案） */
  recoveredFrom: '' as '' | DegradedKind,
})

export const netConfig = {
  /** 失败统计窗口 */
  windowMs: 10_000,
  /** network 类达到多少次降级 */
  networkThreshold: 2,
  /** error 类达到多少次降级 */
  errorThreshold: 3,
  /** 429 未携带 Retry-After 时的默认等待秒数 */
  defaultRetryAfterSec: 15,
}

let failureTimes: number[] = []

function countInWindow(now: number): number {
  failureTimes = failureTimes.filter((t) => now - t <= netConfig.windowMs)
  return failureTimes.length
}

/**
 * 上报一次请求失败。
 *
 * @param kind 失败分类（见模块注释）
 * @param message 已本地化的错误文案（仅用于展示上下文）
 * @param retryAfterSec 429 场景的 Retry-After 秒数
 */
export function reportNetworkFailure(kind: DegradedKind, message = '', retryAfterSec?: number): void {
  const now = Date.now()
  failureTimes.push(now)
  const count = countInWindow(now)

  let shouldDegrade = false
  if (kind === 'wake' || kind === 'limit') shouldDegrade = true
  else if (kind === 'network') shouldDegrade = count >= netConfig.networkThreshold
  else if (kind === 'error') shouldDegrade = count >= netConfig.errorThreshold

  if (!shouldDegrade) return

  if (!netState.degraded) {
    netState.degraded = true
    netState.kind = kind
    netState.since = now
    netState.recovered = false
    netState.recoveredFrom = ''
  }
  netState.message = message || netState.message

  if (kind === 'limit') {
    // 限流更具体、可操作：已有降级态时也切换为 limit，并刷新倒计时
    netState.kind = 'limit'
    const sec = Number.isFinite(retryAfterSec) && (retryAfterSec as number) > 0
      ? Math.min(retryAfterSec as number, 600)
      : netConfig.defaultRetryAfterSec
    netState.retryAt = now + sec * 1000
  } else {
    // limit 已给出明确倒计时时不退回泛化的 wake/network/error 态
    const currentKind = netState.kind as DegradedKind | ''
    if (currentKind !== 'limit') netState.kind = kind
  }
}

/** 上报一次成功响应：清空失败计数，若此前处于降级则标记为「已恢复」 */
export function reportNetworkSuccess(): void {
  failureTimes = []
  if (netState.degraded) {
    netState.recoveredFrom = netState.kind
    netState.degraded = false
    netState.kind = ''
    netState.retryAt = 0
    netState.recovered = true
  }
}

/** 关闭「服务已恢复」提示 */
export function dismissRecovery(): void {
  netState.recovered = false
  netState.recoveredFrom = ''
}

/**
 * 手动 / 自动探测恢复：复用 backendWake 的单飞唤醒器。
 * 探测成功即上报成功（触发 recovered 态）；失败保持降级。
 */
export async function probeRecovery(): Promise<boolean> {
  try {
    const ok = await ensureAwake()
    if (ok) {
      reportNetworkSuccess()
      return true
    }
    return false
  } catch {
    return false
  }
}

/** 单测用：重置模块状态 */
export function __resetNetworkStatusForTest(): void {
  netState.degraded = false
  netState.kind = ''
  netState.since = 0
  netState.retryAt = 0
  netState.message = ''
  netState.recovered = false
  netState.recoveredFrom = ''
  failureTimes = []
}
