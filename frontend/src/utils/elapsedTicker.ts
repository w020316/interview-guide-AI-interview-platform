/**
 * 抗节流的秒表心跳工具。
 *
 * 背景（QA 2026-12-29 P1-2）：模拟面试出题与右下角任务中心此前各自用主线程
 * `setInterval(1000)` 刷新秒数。浏览器对后台 / 被遮挡标签页做定时器节流时，
 * 回调会被挂起数十秒，DOM 秒数停在原地（如 8s 一动不动），任务结束时又直接
 * 跳到 79s，用户极易误判页面卡死。
 *
 * 做法：优先用专用 Web Worker 的定时器产生心跳（Worker 不受页面隐藏节流影响，
 * 消息事件直达主线程），Worker 不可用时回退 `setInterval`；同时在页面恢复可见、
 * 窗口聚焦、用户点击/按键时立即补一次刷新。
 */

const WORKER_SOURCE = `
let timer = null;
self.onmessage = function (e) {
  if (e.data === 'stop') {
    if (timer !== null) clearInterval(timer);
    timer = null;
    self.close();
    return;
  }
  if (timer !== null) return;
  timer = setInterval(function () { self.postMessage(Date.now()); }, ${'${ms}'});
};
`

/** 启动秒表心跳，立即回调一次并定期回调当前时间戳；返回停止函数（幂等） */
export function startElapsedTicker(
  onTick: (now: number) => void,
  intervalMs = 1000,
): () => void {
  let stopped = false
  let worker: Worker | null = null
  let timer: number | undefined
  let objectUrl: string | null = null

  const emit = () => {
    if (!stopped) onTick(Date.now())
  }

  const safeEmit = (t: number) => {
    if (!stopped) onTick(Number.isFinite(t) ? t : Date.now())
  }

  try {
    if (typeof Worker !== 'undefined' && typeof Blob !== 'undefined' && typeof URL?.createObjectURL === 'function') {
      const src = WORKER_SOURCE.replace('${ms}', String(intervalMs))
      objectUrl = URL.createObjectURL(new Blob([src], { type: 'application/javascript' }))
      worker = new Worker(objectUrl)
      worker.onmessage = (e: MessageEvent) => safeEmit(Number(e.data))
      worker.postMessage('start')
      // 脚本已读入 worker，原始 object URL 即可释放
      URL.revokeObjectURL(objectUrl)
      objectUrl = null
    }
  } catch {
    worker = null
  }

  if (!worker) {
    timer = window.setInterval(emit, intervalMs)
  }

  const onWake = () => emit()
  document.addEventListener('visibilitychange', onWake)
  window.addEventListener('focus', onWake)
  window.addEventListener('pageshow', onWake)
  window.addEventListener('pointerdown', onWake, { passive: true })
  window.addEventListener('keydown', onWake)

  emit()

  return () => {
    if (stopped) return
    stopped = true
    try {
      if (worker) {
        worker.postMessage('stop')
        worker.terminate()
      }
      if (timer !== undefined) window.clearInterval(timer)
    } catch { /* 忽略销毁异常 */ }
    if (objectUrl) {
      try { URL.revokeObjectURL(objectUrl) } catch { /* ignore */ }
    }
    document.removeEventListener('visibilitychange', onWake)
    window.removeEventListener('focus', onWake)
    window.removeEventListener('pageshow', onWake)
    window.removeEventListener('pointerdown', onWake)
    window.removeEventListener('keydown', onWake)
  }
}
