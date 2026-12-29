import { describe, expect, it } from 'vitest'
import { isWeakNetworkInfo } from './networkQuality'

describe('networkQuality 弱网识别', () => {
  it('slow-2g / 2g 判为弱网', () => {
    expect(isWeakNetworkInfo({ effectiveType: 'slow-2g' })).toBe(true)
    expect(isWeakNetworkInfo({ effectiveType: '2g' })).toBe(true)
  })

  it('downlink 滚动估算值波动不误报（3g/4g 即使估算带宽偏低也不亮横幅）', () => {
    expect(isWeakNetworkInfo({ effectiveType: '3g', downlink: 1.2 })).toBe(false)
    expect(isWeakNetworkInfo({ effectiveType: '4g', downlink: 1.1 })).toBe(false)
    expect(isWeakNetworkInfo({ effectiveType: '4g', downlink: 10 })).toBe(false)
  })

  it('不支持 Network Information API 或数据缺失时不误报', () => {
    expect(isWeakNetworkInfo(null)).toBe(false)
    expect(isWeakNetworkInfo({})).toBe(false)
    expect(isWeakNetworkInfo({ effectiveType: '3g', downlink: 2.5 })).toBe(false)
  })
})
