/**
 * 面试日程 .ics 导出（v1.102.0，缺失功能清单 #8）。
 *
 * ── 口径说明 ────────────────────────────────────────────────────
 * · RFC 5545 要求 CRLF 行尾与文本值转义（逗号/分号/反斜杠/换行）；
 * · DTSTART/DTEND 用「浮动本地时间」（无 Z 后缀）：日程本来就是用户本地时区录入的，
 *   写成 UTC 反而会平移；主流客户端（Google/Apple/Outlook）都按本地时区解释浮动时间；
 * · 无结束时间字段，默认 1 小时时长（面试常用粒度，可在客户端自行调整）；
 * · 长行按 RFC 5545 §3.1 折叠为 75 字节（按字符数近似折叠，中文标题场景足够）。
 */

const PRODID = '-//OfferGo//Interview Calendar//CN'
const DEFAULT_DURATION_MINUTES = 60
/** 每行折叠上限（RFC 5545 为 75 octets，中文按字符近似即可满足主流客户端） */
const MAX_LINE_CHARS = 74

/** 转义 ics 文本值：反斜杠最先处理，避免二次转义 */
function icsEscape(text: string): string {
  return text
    .replace(/\\/g, '\\\\')
    .replace(/;/g, '\\;')
    .replace(/,/g, '\\,')
    .replace(/\r?\n/g, '\\n')
}

/** "2026-12-13T14:00:00" → "20261213T140000"（浮动本地时间） */
export function icsLocalTime(iso: string): string {
  return iso.replace(/[-:]/g, '').slice(0, 15)
}

/** 浮动本地时间加 N 分钟（用于 DTEND） */
function plusMinutes(floating: string, minutes: number): string {
  const y = Number(floating.slice(0, 4))
  const mo = Number(floating.slice(4, 6)) - 1
  const d = Number(floating.slice(6, 8))
  const h = Number(floating.slice(9, 11))
  const mi = Number(floating.slice(11, 13))
  const s = Number(floating.slice(13, 15) || '0')
  const t = new Date(y, mo, d, h, mi, s).getTime() + minutes * 60_000
  const e = new Date(t)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${e.getFullYear()}${p(e.getMonth() + 1)}${p(e.getDate())}T${p(e.getHours())}${p(e.getMinutes())}${p(e.getSeconds())}`
}

/** UTC 时间戳（DTSTAMP）："20261213T080000Z" */
function icsUtcStamp(now = new Date()): string {
  const p = (n: number) => String(n).padStart(2, '0')
  return `${now.getUTCFullYear()}${p(now.getUTCMonth() + 1)}${p(now.getUTCDate())}T${p(now.getUTCHours())}${p(now.getUTCMinutes())}${p(now.getUTCSeconds())}Z`
}

/** 折叠超长行：续行以空格开头 */
function fold(line: string): string {
  if (line.length <= MAX_LINE_CHARS) return line
  const parts: string[] = [line.slice(0, MAX_LINE_CHARS)]
  let rest = line.slice(MAX_LINE_CHARS)
  while (rest.length > MAX_LINE_CHARS) {
    parts.push(' ' + rest.slice(0, MAX_LINE_CHARS))
    rest = rest.slice(MAX_LINE_CHARS)
  }
  if (rest) parts.push(' ' + rest)
  return parts.join('\r\n')
}

export interface IcsCalendarEvent {
  id: number
  title: string
  interviewAt: string
  location?: string | null
  interviewer?: string | null
  note?: string | null
}

export function eventsToIcs(events: IcsCalendarEvent[], now = new Date()): string {
  const stamp = icsUtcStamp(now)
  const lines: string[] = [
    'BEGIN:VCALENDAR',
    'VERSION:2.0',
    `PRODID:${PRODID}`,
    'CALSCALE:GREGORIAN',
    'X-WR-CALNAME:OfferGo 面试日程',
  ]
  for (const e of events) {
    const start = icsLocalTime(e.interviewAt)
    const descParts = [
      e.interviewer ? `面试官：${e.interviewer}` : '',
      e.note || '',
    ].filter(Boolean)
    lines.push(
      'BEGIN:VEVENT',
      `UID:offergo-event-${e.id}@offergo`,
      `DTSTAMP:${stamp}`,
      `DTSTART:${start}`,
      `DTEND:${plusMinutes(start, DEFAULT_DURATION_MINUTES)}`,
      `SUMMARY:${icsEscape(e.title || '面试')}`,
    )
    if (e.location) lines.push(`LOCATION:${icsEscape(e.location)}`)
    if (descParts.length) lines.push(`DESCRIPTION:${icsEscape(descParts.join('\n'))}`)
    lines.push('END:VEVENT')
  }
  lines.push('END:VCALENDAR')
  return lines.map(fold).join('\r\n') + '\r\n'
}

export function icsFileName(now = new Date()): string {
  const p = (n: number) => String(n).padStart(2, '0')
  return `OfferGo面试日程-${now.getFullYear()}${p(now.getMonth() + 1)}${p(now.getDate())}.ics`
}
