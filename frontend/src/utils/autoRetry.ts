/**
 * 只读请求的自动重试（v2.3.0 · 体验问题 Q14 / M03）。
 *
 * <p>管理后台「AI 用量」「反馈」等聚合查询首次统计可能 6–12 秒，此前失败只能手动点重试；
 * 这里给只读 GET 提供「超时 + 自动重试一次」的统一能力：限流 429、鉴权/权限/参数类 4xx
 * 不重试（重试只会加重限流或永远失败），网络抖动 / 超时 / 5xx 才重试。
 */

export interface AutoRetryOptions {
  /** 额外重试次数（默认 1，总计最多 2 次尝试） */
  retries?: number
  /** 两次尝试之间的间隔毫秒（默认 1500） */
  delayMs?: number
  /** 每次重试前回调（参数为即将进行的第几次重试，从 1 开始） */
  onRetry?: (attempt: number) => void
}

/** 哪些错误值得重试：429 与 4xx 明确不重试；其余（超时、断网、5xx）可重试 */
export function defaultShouldRetry(e: unknown): boolean {
  const status = Number((e as { response?: { status?: unknown } } | null)?.response?.status)
  if (!Number.isFinite(status) || status === 0) return true
  if (status === 429) return false
  if (status >= 400 && status < 500) return false
  return true
}

export async function withAutoRetry<T>(
  fn: () => Promise<T>,
  opts: AutoRetryOptions = {},
): Promise<T> {
  const retries = Math.max(0, opts.retries ?? 1)
  const delayMs = Math.max(0, opts.delayMs ?? 1500)
  let lastErr: unknown
  for (let attempt = 0; attempt <= retries; attempt++) {
    try {
      return await fn()
    } catch (e) {
      lastErr = e
      if (attempt >= retries || !defaultShouldRetry(e)) throw e
      opts.onRetry?.(attempt + 1)
      if (delayMs > 0) await new Promise((r) => setTimeout(r, delayMs))
    }
  }
  throw lastErr
}

/** 失败归因文案：区分「超时（后端可能唤醒中/查询慢）」与一般失败（Q14 / C10） */
export function describeRetryFailure(e: unknown, waitedSeconds: number, label: string): string {
  const err = e as { code?: string; message?: string } | null
  const isTimeout = err?.code === 'ECONNABORTED' || /timeout/i.test(String(err?.message || ''))
  if (isTimeout) {
    return `${label}超过 ${Math.max(1, waitedSeconds)} 秒未返回（已自动重试 1 次）：后端可能正在唤醒或查询较慢，请稍后重试`
  }
  const status = Number((err as { response?: { status?: unknown } } | null)?.response?.status)
  if (status === 429) return `${label}触发了限流（已停止自动重试）：请稍等片刻后再试`
  return `${label}暂时失败（已自动重试 1 次）：${err?.message || '请稍后重试'}`
}
