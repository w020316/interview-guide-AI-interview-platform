import { describe, expect, it } from 'vitest'
import { eventsToIcs, icsFileName, icsLocalTime, type IcsCalendarEvent } from './icsExport'

const evt = (over: Partial<IcsCalendarEvent> = {}): IcsCalendarEvent => ({
  id: 7,
  title: '字节跳动 一面',
  interviewAt: '2026-12-20T14:00:00',
  location: '飞书会议',
  interviewer: '张工',
  note: '手撕算法，重点动态规划',
  ...over,
})

describe('icsLocalTime', () => {
  it('ISO 本地时间转浮动时间格式', () => {
    expect(icsLocalTime('2026-12-20T14:00:00')).toBe('20261220T140000')
    expect(icsLocalTime('2026-12-20T14:00')).toBe('20261220T1400')
  })
})

describe('eventsToIcs', () => {
  it('基础结构：VCALENDAR 包裹、UID/DTSTAMP/DTSTART/DTEND/SUMMARY 齐全', () => {
    // 用 Date.UTC 构造绝对时刻：DTSTAMP 走 getUTC*，任何时区的 CI 环境都得到 20261213T040000Z
    // （本地 new Date(y,m,d,h) 依赖运行环境时区，UTC runner 上会得到 120000Z 而非 040000Z）
    const ics = eventsToIcs([evt()], new Date(Date.UTC(2026, 11, 13, 4, 0, 0)))
    expect(ics).toContain('BEGIN:VCALENDAR')
    expect(ics).toContain('VERSION:2.0')
    expect(ics).toContain('PRODID:-//OfferGo//Interview Calendar//CN')
    expect(ics).toContain('UID:offergo-event-7@offergo')
    expect(ics).toContain('DTSTART:20261220T140000')
    // 默认 1 小时时长
    expect(ics).toContain('DTEND:20261220T150000')
    expect(ics).toContain('SUMMARY:字节跳动 一面')
    expect(ics).toContain('DTSTAMP:20261213T040000Z')
    expect(ics).toContain('END:VCALENDAR')
    expect(ics.endsWith('\r\n')).toBe(true)
  })

  it('文本转义：逗号/分号/换行被转义，LOCATION/DESCRIPTION 正确输出', () => {
    const ics = eventsToIcs([evt({
      title: 'A,B;C',
      location: '楼 1, 层 2;区 3',
      note: '第一点\n第二点',
    })])
    expect(ics).toContain('SUMMARY:A\\,B\\;C')
    expect(ics).toContain('LOCATION:楼 1\\, 层 2\\;区 3')
    expect(ics).toContain('DESCRIPTION:面试官：张工\\n第一点\\n第二点')
  })

  it('反斜杠转义不二次处理', () => {
    const ics = eventsToIcs([evt({ title: 'C:\\path' })])
    expect(ics).toContain('SUMMARY:C:\\\\path')
  })

  it('多事件逐条展开；缺省字段不产生空行属性', () => {
    const ics = eventsToIcs([evt({ id: 1 }), evt({ id: 2, location: null, interviewer: null, note: null })])
    expect((ics.match(/BEGIN:VEVENT/g) || []).length).toBe(2)
    const second = ics.split('offergo-event-2@offergo')[1]
    expect(second).not.toContain('LOCATION:')
    expect(second).not.toContain('DESCRIPTION:')
  })

  it('长标题按 75 字符折叠，续行以空格开头且解折叠后内容无损', () => {
    const longTitle = '长'.repeat(200)
    const ics = eventsToIcs([evt({ title: longTitle })])
    const unfolded = ics.replace(/\r\n /g, '')
    expect(unfolded).toContain(`SUMMARY:${longTitle}`)
    for (const line of ics.split('\r\n')) {
      expect(line.length).toBeLessThanOrEqual(75)
    }
  })

  it('空日程也输出合法 VCALENDAR 骨架', () => {
    const ics = eventsToIcs([])
    expect(ics).toContain('BEGIN:VCALENDAR')
    expect(ics).toContain('END:VCALENDAR')
    expect(ics).not.toContain('BEGIN:VEVENT')
  })
})

describe('icsFileName', () => {
  it('含日期', () => {
    expect(icsFileName(new Date(2026, 11, 13))).toBe('OfferGo面试日程-20261213.ics')
  })
})
