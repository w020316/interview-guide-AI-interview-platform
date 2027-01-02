/**
 * Excel（.xlsx）懒加载解析（第三批 F）—— **保证首屏主包不含 read-excel-file**。
 *
 * <p>`read-excel-file` 仅在用户真正选中 `.xlsx` 文件时才通过动态 `import()` 加载，
 * 由打包器拆成独立 chunk。因此 `dist/assets/index-*.js`（主包）中不会出现该依赖；
 * 构建后可用 `grep -l "read-excel-file" dist/assets/index-*.js` 验证（应为空）。
 *
 * <p><b>合规（R1）</b>：解析在客户端本地完成，不上传文件、不联网。
 */

/** 单元格原始值类型（read-excel-file 的 `CellValue` 子集） */
export type CellValue = string | number | boolean | Date | null | undefined

/** 日期单元格格式化为 `yyyy-MM-dd`（本地时区，避免 UTC 偏移） */
export function formatDateCell(d: Date): string {
  const y = d.getFullYear()
  const m = String(d.getMonth() + 1).padStart(2, '0')
  const day = String(d.getDate()).padStart(2, '0')
  return `${y}-${m}-${day}`
}

/** 单元格 → 字符串（null/undefined → 空串；布尔 → TRUE/FALSE；日期 → yyyy-MM-dd） */
export function cellToString(v: CellValue): string {
  if (v === null || v === undefined) return ''
  if (v instanceof Date) return formatDateCell(v)
  if (typeof v === 'boolean') return v ? 'TRUE' : 'FALSE'
  return String(v)
}

/** 二维单元格网格 → 二维字符串网格 */
export function normalizeXlsxRows(rows: CellValue[][]): string[][] {
  return rows.map((r) => (Array.isArray(r) ? r.map(cellToString) : []))
}

/** 读取失败时的显式引导（.xlsx 损坏等场景；旧版 .xls 已由 SheetJS 原生解析，见 parseXlsRows） */
export const XLSX_READ_ERROR_HINT =
  'Excel 读取失败：请确认文件未损坏、未设置打开密码；也可尝试「另存为 CSV (.csv)」后再导入'

/**
 * 解析 `.xlsx` 文件为字符串网格（**动态加载** read-excel-file）。
 *
 * @throws 读取失败（文件损坏 / 非 .xlsx / 旧版 .xls）时抛出，由调用方展示
 *         {@link XLSX_READ_ERROR_HINT}
 */
export async function parseXlsxRows(file: File): Promise<string[][]> {
  const mod = await import('read-excel-file')
  const readXlsxFile = ((mod as { default?: unknown }).default ?? mod) as unknown as
    (input: File | Blob) => Promise<CellValue[][]>
  const rows = await readXlsxFile(file)
  return normalizeXlsxRows(rows)
}

/**
 * 解析旧版 `.xls`（BIFF）为字符串网格（v2.2.7，体验审计 M02）——**动态加载 SheetJS**。
 *
 * <p>此前 .xls 只能 best-effort 用 read-excel-file 尝试（它只认 .xlsx zip 容器），
 * 失败后引导"另存为 CSV"。现在用 SheetJS（xlsx 包，官方 CDN 分发的 0.20.3 修复版）
 * 原生解析 BIFF2-8 全系格式，用户不再需要手动转存。同样只在用户选中 .xls 时
 * 才动态 import，主包不含该依赖。
 *
 * <p>合规（R1）不变：解析在客户端本地完成，不上传文件、不联网。
 */
export async function parseXlsRows(file: File): Promise<string[][]> {
  const XLSX = await import('xlsx')
  const data = await file.arrayBuffer()
  const wb = XLSX.read(data, { type: 'array', cellDates: true })
  const sheetName = wb.SheetNames[0]
  const sheet = sheetName ? wb.Sheets[sheetName] : null
  if (!sheet) return []
  // header:1 → 二维数组；defval 补齐空洞列；blankrows 去掉中间空行
  const rows = XLSX.utils.sheet_to_json<CellValue[]>(sheet, {
    header: 1,
    raw: true,
    defval: null,
    blankrows: false,
  })
  return normalizeXlsxRows(rows as CellValue[][])
}
