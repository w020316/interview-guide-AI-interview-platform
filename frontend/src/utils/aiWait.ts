import { computed, getCurrentInstance, onBeforeUnmount, ref, type ComputedRef, type Ref } from 'vue'
import { isRequestCanceled } from '../api'

/**
 * AI 长任务的「等待态」统一封装（v1.91.4 · 体验审计 P2-18）。
 *
 * ── 为什么需要它 ────────────────────────────────────────────────────
 * 简历分析 / JD 拆解 / 差距诊断 / 求职信生成都是**同步接口**（无服务端任务 id），
 * 实测 10-20s，冷启动可达 1-2 分钟。此前只有骨架屏和一句「请耐心等待」：
 * 没有已用时长、没有出口，用户唯一能做的就是怀疑卡死然后刷新。
 *
 * ── 关键取舍：取消只能叫「停止等待」，不能叫「取消分析」──────────────
 * 同步链路没有 taskId，前端 abort 只是**放弃等待**，服务端仍在算（额度照扣）。
 * 文案若写「取消分析」就是在骗人 —— 用户会以为省下了额度。
 *
 * ── 为什么取消按钮延迟出现（默认 8s）────────────────────────────────
 * 实测中位 ≈7s。低于中位就摆一个「停止等待」，等于鼓励用户在马上出结果时误触；
 * 超过 8s 用户才开始怀疑卡死。8s 是「误触」与「焦虑」的分界。
 *
 * ── 为什么不做假进度条 ───────────────────────────────────────────────
 * 没有真实进度时，假百分比比转圈更焦虑（卡在 90% 会让人以为永久卡住），
 * 且违反「不确定就说不知道」。这里只报**已用时长**，不报剩余时间。
 */
export type AiWaitPhase = 'idle' | 'running' | 'cancelled'

export type AiWaitResult<T> =
  | { ok: true; value: T }
  | { ok: false; cancelled: true }
  | { ok: false; cancelled: false; error: unknown }

export interface AiWaitHandle {
  phase: Ref<AiWaitPhase>
  /** 已用毫秒数（每 500ms 推进一次） */
  elapsedMs: Ref<number>
  /** 已用时长的可读文案：`12s` / `1:24` */
  elapsedLabel: ComputedRef<string>
  /** 是否显示「停止等待」（默认等待超过 8s 才出现） */
  cancelVisible: ComputedRef<boolean>
  /** 用户主动停止等待 */
  cancel: () => void
  /** 执行一次可取消的等待 */
  run: <T>(fn: (signal: AbortSignal) => Promise<T>) => Promise<AiWaitResult<T>>
  /** 回到初始态（重新开始时自动调用，一般无需手动） */
  reset: () => void
}

export function useAiWait(options: { cancelAfterMs?: number } = {}): AiWaitHandle {
  const cancelAfterMs = options.cancelAfterMs ?? 8000

  const phase = ref<AiWaitPhase>('idle')
  const elapsedMs = ref(0)

  let controller: AbortController | null = null
  let timer: ReturnType<typeof setInterval> | null = null
  let startedAt = 0

  const elapsedLabel = computed(() => {
    const total = Math.max(0, Math.floor(elapsedMs.value / 1000))
    const minutes = Math.floor(total / 60)
    const seconds = total % 60
    return minutes > 0 ? `${minutes}:${String(seconds).padStart(2, '0')}` : `${seconds}s`
  })

  const cancelVisible = computed(
    () => phase.value === 'running' && elapsedMs.value >= cancelAfterMs
  )

  function stopTimer(): void {
    if (timer !== null) {
      clearInterval(timer)
      timer = null
    }
  }

  async function run<T>(fn: (signal: AbortSignal) => Promise<T>): Promise<AiWaitResult<T>> {
    // 上一轮若还在等（重复点击 / 换参数重试），必须先中止：
    // 否则它的响应回来会写进新一轮的状态，且旧请求会继续占用 AI 额度。
    controller?.abort()
    const myController = new AbortController()
    controller = myController
    const signal = myController.signal
    phase.value = 'running'
    startedAt = Date.now()
    elapsedMs.value = 0
    stopTimer()
    // 500ms 粒度：秒数不跳变，又不至于每秒重渲染两次
    timer = setInterval(() => {
      elapsedMs.value = Date.now() - startedAt
    }, 500)

    try {
      const value = await fn(signal)
      return { ok: true, value }
    } catch (error) {
      if (isRequestCanceled(error)) return { ok: false, cancelled: true }
      return { ok: false, cancelled: false, error }
    } finally {
      // 只有「当前这一轮」才有权收尾：被新一轮顶掉的旧 run 结束后
      // 不能停掉新轮的计时器，也不能把新轮的 phase 改回 idle。
      if (controller === myController) {
        stopTimer()
        // 取消时 phase 已被 cancel() 置为 'cancelled'，不要覆盖回 idle
        if (phase.value === 'running') phase.value = 'idle'
        controller = null
      }
    }
  }

  function cancel(): void {
    if (!controller) return
    // 先改状态再 abort：abort 会同步触发 catch/finally，顺序反了会先被判成 idle
    phase.value = 'cancelled'
    controller.abort()
  }

  function reset(): void {
    stopTimer()
    phase.value = 'idle'
    elapsedMs.value = 0
  }

  // 离页即停：组件卸载后定时器不能继续跑（内存泄漏 + 对已卸载组件的写入）。
  // 用 getCurrentInstance 守卫：在纯逻辑环境（单测 / 非组件上下文）调用时没有
  // 组件实例，注册生命周期钩子会触发 Vue 警告，此时由调用方负责 abort。
  if (getCurrentInstance()) {
    onBeforeUnmount(() => {
      stopTimer()
      controller?.abort()
    })
  }

  return { phase, elapsedMs, elapsedLabel, cancelVisible, cancel, run, reset }
}
