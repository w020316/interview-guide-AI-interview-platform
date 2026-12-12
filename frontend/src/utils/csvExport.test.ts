import { describe, expect, it } from 'vitest'
import { csvCell, toCsv } from './csvExport'

describe('csvCell', () => {
  it('普通文本加引号', () => {
    expect(csvCell('字节跳动')).toBe('"字节跳动"')
  })

  it('内部双引号转义为两个双引号', () => {
    expect(csvCell('他说"你好"')).toBe('"他说""你好"""')
  })

  it('null / undefined 输出空单元格', () => {
    expect(csvCell(null)).toBe('""')
    expect(csvCell(undefined)).toBe('""')
  })

  it('公式注入前缀被前置单引号（= + - @ 与制表符）', () => {
    expect(csvCell('=cmd|\' /C calc\'!A0')).toBe('"\'=cmd|\' /C calc\'!A0"')
    expect(csvCell('+1+1')).toBe('"\'+1+1"')
    expect(csvCell('-2+3')).toBe('"\'-2+3"')
    expect(csvCell('@SUM(A1)')).toBe('"\'@SUM(A1)"')
    expect(csvCell('\t=1+1')).toBe('"\'	=1+1"')
  })

  it('日期/普通数字不误伤', () => {
    expect(csvCell('2026-12-12')).toBe('"2026-12-12"')
    expect(csvCell(20)).toBe('"20"')
  })
})

describe('toCsv', () => {
  it('带 UTF-8 BOM，行用 CRLF 分隔', () => {
    const text = toCsv([['公司', '岗位'], ['腾讯', '后端']])
    expect(text.startsWith('\uFEFF')).toBe(true)
    expect(text).toBe('\uFEFF"公司","岗位"\r\n"腾讯","后端"')
  })

  it('单元格内的换行不被当成新行', () => {
    const text = toCsv([['备注'], ['第一行\n第二行']])
    expect(text).toBe('\uFEFF"备注"\r\n"第一行\n第二行"')
  })
})
