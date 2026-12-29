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
  // 线上实测发现：`downlink` 是浏览器按最近下载样本滚动估算的，正常宽带在首屏/缓存命中时
  // 估算值也会短暂跌到 1.2Mbps 左右，导致弱网横幅误亮。这里只认浏览器明确分类的 2g / slow-2g，
  // 宁可少提示也不对正常用户误报。
  const type = (info.effectiveType || '').toLowerCase()
  return type === 'slow-2g' || type === '2g'
}
