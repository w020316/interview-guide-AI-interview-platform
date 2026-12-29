/**
 * 同源专用秒表心跳 Worker（P2-01，v2.2.0）。
 *
 * 与 blob: Worker 相比，同源脚本不依赖 CSP 的 blob: 豁免，也不会在严格 CSP 下
 * 触发控制台报错。intervalMs 由主线程启动时通过 postMessage({ cmd: 'start', ms }) 传入。
 */
let timer = null

self.onmessage = function (event) {
  const data = event.data
  if (data === 'stop' || (data && data.cmd === 'stop')) {
    if (timer !== null) clearInterval(timer)
    timer = null
    self.close()
    return
  }
  const ms = data && typeof data.ms === 'number' && data.ms > 0 ? data.ms : 1000
  if (timer !== null) return
  timer = setInterval(function () {
    self.postMessage(Date.now())
  }, ms)
}
