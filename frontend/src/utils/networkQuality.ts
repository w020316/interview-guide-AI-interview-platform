/**
 * 弱网环境识别（纯函数，基于浏览器 Network Information API 快照）。
 * 不支持 Network Information API 的浏览器返回 false（不误报）。
 */
export interface ConnectionLike {
  effectiveType?: string
  downlink?: number
}

export function isWeakNetworkInfo(info: ConnectionLike | null | undefined): boolean {
  if (!info) return false
  const type = (info.effectiveType || '').toLowerCase()
  if (type === 'slow-2g' || type === '2g') return true
  if (typeof info.downlink === 'number' && info.downlink > 0 && info.downlink < 1.5) return true
  return false
}
