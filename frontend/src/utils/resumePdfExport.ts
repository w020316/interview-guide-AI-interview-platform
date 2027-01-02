/**
 * 简历服务端 PDF 导出（v2.2.8，体验审计缺失功能 M03）
 *
 * <p>与浏览器打印不同：这里由服务端（PDFBox）直接生成带真实文字层的 PDF，
 * 支持纸张 / 页边距 / 字号参数，移动端 WebView 也能一键下载。
 * 文件通过 Blob 下载，文件名由前端生成（`姓名-简历.pdf`）。
 */
import api from '../api'
import type { ResumeDoc } from './resumeDoc'

export type PdfPageSize = 'A4' | 'LETTER'
export type PdfMargin = 'compact' | 'normal' | 'wide'
export type PdfFontScale = 'small' | 'normal' | 'large'

export interface ResumePdfOptions {
  pageSize: PdfPageSize
  margin: PdfMargin
  fontScale: PdfFontScale
}

export const DEFAULT_RESUME_PDF_OPTIONS: ResumePdfOptions = {
  pageSize: 'A4',
  margin: 'normal',
  fontScale: 'normal',
}

const PAGE_SIZES: readonly PdfPageSize[] = ['A4', 'LETTER']
const MARGINS: readonly PdfMargin[] = ['compact', 'normal', 'wide']
const FONT_SCALES: readonly PdfFontScale[] = ['small', 'normal', 'large']

/** 选项中文标签（弹窗与测试共用同一份） */
export const RESUME_PDF_OPTION_LABELS = {
  pageSize: {
    A4: 'A4（210 × 297 mm）',
    LETTER: 'Letter（216 × 279 mm）',
  } as Record<PdfPageSize, string>,
  margin: {
    compact: '紧凑（10mm）',
    normal: '标准（15mm）',
    wide: '宽松（20mm）',
  } as Record<PdfMargin, string>,
  fontScale: {
    small: '偏小（0.9×）',
    normal: '标准（1.0×）',
    large: '偏大（1.15×）',
  } as Record<PdfFontScale, string>,
} as const

function pickOption<T extends string>(raw: unknown, allowed: readonly T[], fallback: T): T {
  return typeof raw === 'string' && (allowed as readonly string[]).includes(raw) ? (raw as T) : fallback
}

/** 规范化导出参数：非法/缺省值一律回落到默认（与后端 PdfOptions 白名单一致） */
export function normalizePdfOptions(raw?: Partial<ResumePdfOptions> | null): ResumePdfOptions {
  return {
    pageSize: pickOption(raw?.pageSize, PAGE_SIZES, DEFAULT_RESUME_PDF_OPTIONS.pageSize),
    margin: pickOption(raw?.margin, MARGINS, DEFAULT_RESUME_PDF_OPTIONS.margin),
    fontScale: pickOption(raw?.fontScale, FONT_SCALES, DEFAULT_RESUME_PDF_OPTIONS.fontScale),
  }
}

/** 下载文件名：去掉路径/非法字符，缺姓名时用「我的」 */
export function resumePdfFilename(doc: ResumeDoc): string {
  const raw = String(doc?.basics?.name || '').trim()
  const safe = raw.replace(/[\\/:*?"<>|\u0000-\u001f]/g, '').trim().slice(0, 40)
  return `${safe || '我的'}-简历.pdf`
}

async function blobToText(blob: Blob): Promise<string> {
  if (typeof blob.text === 'function') {
    try {
      return await blob.text()
    } catch {
      /* 回退 FileReader */
    }
  }
  return new Promise((resolve) => {
    try {
      const reader = new FileReader()
      reader.onload = () => resolve(String(reader.result || ''))
      reader.onerror = () => resolve('')
      reader.readAsText(blob)
    } catch {
      resolve('')
    }
  })
}

async function messageFromBlob(blob: Blob): Promise<string> {
  const text = await blobToText(blob)
  if (!text) return ''
  try {
    const parsed = JSON.parse(text) as { message?: unknown }
    return typeof parsed?.message === 'string' ? parsed.message : ''
  } catch {
    return ''
  }
}

/**
 * 从失败响应中提取用户可读文案：
 * 本接口 responseType=blob，后端错误 JSON 会被包成 Blob，需要先读文本再解析 message。
 */
export async function extractPdfErrorMessage(e: unknown, fallback: string): Promise<string> {
  const err = e as { response?: { data?: unknown }; message?: string }
  const data = err?.response?.data
  if (typeof Blob !== 'undefined' && data instanceof Blob) {
    const msg = await messageFromBlob(data)
    if (msg) return msg
  } else if (typeof data === 'string') {
    try {
      const parsed = JSON.parse(data) as { message?: unknown }
      if (typeof parsed?.message === 'string') return parsed.message
    } catch {
      /* 非 JSON 字符串，交给后续兜底 */
    }
  } else if (data && typeof data === 'object' && typeof (data as { message?: unknown }).message === 'string') {
    return (data as { message: string }).message
  }
  if (typeof err?.message === 'string' && err.message.trim()) return err.message
  return fallback
}

function triggerDownload(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  a.style.display = 'none'
  document.body.appendChild(a)
  a.click()
  a.remove()
  // 与 utils/resumeExport.ts 一致：立即 revoke 会让部分浏览器下载中断
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

/**
 * 请求服务端生成 PDF 并触发浏览器下载。
 *
 * @throws Error 携带后端中文提示（如「简历内容为空…」「导出太频繁了…」）
 */
export async function downloadResumePdf(
  doc: ResumeDoc,
  templateId: string,
  rawOptions?: Partial<ResumePdfOptions> | null,
  filenameOverride?: string,
): Promise<{ filename: string; options: ResumePdfOptions }> {
  const options = normalizePdfOptions(rawOptions)
  let result: unknown
  try {
    result = await api.post(
      '/api/resume/export/pdf',
      { templateId, doc, options },
      { responseType: 'blob', timeout: 60_000 },
    )
  } catch (e) {
    throw new Error(await extractPdfErrorMessage(e, '导出 PDF 失败，请稍后重试'))
  }
  if (!(result instanceof Blob) || result.size === 0) {
    throw new Error('导出 PDF 失败：服务端未返回有效文件，请稍后重试')
  }
  if ((result.type || '').toLowerCase().includes('json')) {
    const msg = await messageFromBlob(result)
    throw new Error(msg || '导出 PDF 失败，请稍后重试')
  }
  // v2.3.0：允许调用方指定文件名（评分报告等非简历场景不能都叫「姓名-简历.pdf」）
  const filename = filenameOverride || resumePdfFilename(doc)
  triggerDownload(result, filename)
  return { filename, options }
}
