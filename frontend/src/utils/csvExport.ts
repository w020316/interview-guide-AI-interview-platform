/**
 * CSV 导出工具（v1.96.0）
 *
 * ── 为什么需要单独一个模块 ─────────────────────────────────────────
 * 投递台账的公司 / 岗位 / 备注来自第三方岗位源与用户输入，而 Excel 打开 CSV 时
 * 会把 `=` `+` `-` `@` 开头的单元格**当公式执行**（CSV/公式注入）。一个恶意岗位标题
 * （例如 `=cmd|' /C calc'!A0`）导进台账后，用户「导出 CSV → 用 Excel 打开」就会触发。
 *
 * 处理方式：命中上述前缀的单元格前置一个单引号，Excel/Numbers 会按纯文本处理，
 * 而 WPS 也会保留为文本；同时对引号做标准 CSV 转义（`"` → `""`）。
 */

/** Excel 会当作公式起始的字符（\t / \r 开头同样会被吞掉前导空白后当公式） */
const FORMULA_PREFIX = /^[=+\-@\t\r]/

/**
 * 把单个值转义成 CSV 单元格。
 *
 * @param value 任意值（null/undefined 输出空串）
 * @returns 已加引号、已转义、并做过公式注入防护的单元格文本
 */
export function csvCell(value: unknown): string {
  let text = String(value ?? '')
  if (FORMULA_PREFIX.test(text)) {
    text = `'${text}`
  }
  return `"${text.replace(/"/g, '""')}"`
}

/**
 * 二维数组转 CSV 文本（含 UTF-8 BOM，保证 Excel 打开中文不乱码）。
 *
 * @param rows 第一行通常为表头
 * @param lineEnding 行结束符，默认 CRLF（Excel 兼容性最好）
 */
export function toCsv(rows: unknown[][], lineEnding = '\r\n'): string {
  return '\uFEFF' + rows.map((row) => row.map(csvCell).join(',')).join(lineEnding)
}
