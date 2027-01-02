/**
 * 全局错误提示治理（v2.3.0 · 缺失功能 / 体验问题 Q02、C01）。
 *
 * <h2>要解决的问题</h2>
 * 后端休眠/限流期间，同一句网络错误会被页面上 6~9 个并发请求各自弹一次
 * （全站 200+ 处 `ElMessage.error(getErrMessage(e, …))`），实测移动端一次堆 6 条以上、
 * 占满视口并盖住「重新加载」按钮。各个调用点只负责「报错」，去重与上限是全局职责，
 * 不应该要求每个页面各写一遍。
 *
 * <h2>契约</h2>
 * <ol>
 *   <li><b>同一文案在窗口期内只展示一次</b>（默认 3.5s，与 toast 默认停留时长同量级）；
 *       窗口期内再次出现直接复用现存句柄，不新建实例；</li>
 *   <li><b>同屏最多 3 条</b>：超过时先关闭最早的一条（而不是把新提示丢掉 ——
 *       新错误往往更接近用户刚做的操作）；</li>
 *   <li>不改变调用方签名：`ElMessage.error('x')` / `ElMessage.error({ message: 'x' })` 照常工作，
 *       返回值仍是带 `close()` 的句柄。</li>
 * </ol>
 *
 * <h2>为什么在 ElMessage 上做包装，而不是新增一个 shareError 函数</h2>
 * 调用点分布在 40+ 个视图里，逐个替换既容易漏（新页面还会继续写 ElMessage.error），
 * 也无法约束第三方组件内部的提示。在入口包装一次，所有调用点自动获得同一治理规则。
 *
 * <p>本模块只在应用入口安装（main.ts），单测环境不安装，不影响既有对 ElMessage 的 spy 断言。
 */
import { ElMessage } from 'element-plus'

type MessageArg = string | { message?: unknown; grouping?: boolean; [key: string]: unknown }

interface MessageHandle {
  close: () => void
}

interface Entry {
  text: string
  handle: MessageHandle
  closed: boolean
  createdAt: number
}

export const toastGovernorConfig = {
  /** 同一文案的去重窗口（毫秒） */
  dedupeWindowMs: 3500,
  /** 同屏最多保留的 error/warning 数量（超出关闭最早的） */
  maxVisible: 3,
}

const entries: Entry[] = []
const lastShownAt = new Map<string, number>()
let installed = false

function extractText(arg: MessageArg): string {
  if (typeof arg === 'string') return arg.trim()
  if (arg && typeof arg === 'object' && typeof arg.message === 'string') return arg.message.trim()
  return ''
}

function dummyHandle(): MessageHandle {
  return { close: () => undefined }
}

function prune(now: number): void {
  for (let i = entries.length - 1; i >= 0; i--) {
    if (entries[i].closed) entries.splice(i, 1)
  }
  // 清理过期的去重记录，避免 Map 无限增长
  for (const [text, ts] of lastShownAt) {
    if (now - ts > toastGovernorConfig.dedupeWindowMs * 4) lastShownAt.delete(text)
  }
}

function activeEntries(): Entry[] {
  return entries.filter((e) => !e.closed)
}

/**
 * 安装治理包装（幂等）。返回卸载函数，主要供单测使用。
 */
export function installToastGovernor(): () => void {
  if (installed) return () => undefined
  installed = true

  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  const M = ElMessage as any
  const originals: Record<string, (...args: unknown[]) => unknown> = {}
  for (const level of ['error', 'warning'] as const) {
    originals[level] = M[level]
    M[level] = (arg: MessageArg, ...rest: unknown[]) => governed(level, arg, rest)
  }

  function governed(level: 'error' | 'warning', arg: MessageArg, rest: unknown[]): unknown {
    const now = Date.now()
    prune(now)
    const text = extractText(arg)

    if (text) {
      const lastTs = lastShownAt.get(text)
      if (lastTs !== undefined && now - lastTs < toastGovernorConfig.dedupeWindowMs) {
        // 同一文案已在窗口期内展示过：复用现存句柄，不再新建
        const active = activeEntries().find((e) => e.text === text)
        return active ? active.handle : dummyHandle()
      }
    }

    // 同屏上限：先关闭最早的一条
    while (activeEntries().length >= toastGovernorConfig.maxVisible) {
      const oldest = activeEntries()[0]
      if (!oldest) break
      oldest.closed = true
      try { oldest.handle.close() } catch { /* ignore */ }
    }

    const entry: Entry = { text, handle: dummyHandle(), closed: false, createdAt: now }
    entries.push(entry)

    // 统一转成带 grouping 的 options 对象，并挂上 onClose 以同步「已关闭」状态
    const base: Record<string, unknown> =
      typeof arg === 'string' ? { message: arg } : { ...(arg || {}) }
    const origOnClose = typeof base.onClose === 'function' ? (base.onClose as () => void) : undefined
    const options = {
      ...base,
      grouping: base.grouping === undefined ? true : base.grouping,
      onClose: () => {
        entry.closed = true
        try { origOnClose?.() } catch { /* ignore */ }
      },
    }

    let raw: unknown
    try {
      raw = originals[level].call(M, options, ...rest)
    } catch (e) {
      entry.closed = true
      throw e
    }

    const handle: MessageHandle =
      raw && typeof (raw as MessageHandle).close === 'function' ? (raw as MessageHandle) : dummyHandle()
    // 包一层 close：外部主动关闭时同步标记，释放「同屏名额」
    entry.handle = {
      close: () => {
        entry.closed = true
        try { handle.close() } catch { /* ignore */ }
      },
    }

    if (text) lastShownAt.set(text, now)
    return entry.handle
  }

  return () => {
    for (const level of ['error', 'warning'] as const) {
      M[level] = originals[level]
    }
    entries.length = 0
    lastShownAt.clear()
    installed = false
  }
}

/** 单测用：重置状态（不卸载包装） */
export function __resetToastGovernorForTest(): void {
  entries.length = 0
  lastShownAt.clear()
}

/** 当前未关闭的提示数量（单测/调试用） */
export function activeToastCount(): number {
  return activeEntries().length
}
