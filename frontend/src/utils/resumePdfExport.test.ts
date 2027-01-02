import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'

const { post } = vi.hoisted(() => ({ post: vi.fn() }))
vi.mock('../api', () => ({ default: { post } }))

import {
  DEFAULT_RESUME_PDF_OPTIONS,
  RESUME_PDF_OPTION_LABELS,
  downloadResumePdf,
  extractPdfErrorMessage,
  normalizePdfOptions,
  resumePdfFilename,
} from './resumePdfExport'
import { emptyResumeDoc, type ResumeDoc } from './resumeDoc'

function sampleDoc(): ResumeDoc {
  const doc = emptyResumeDoc()
  doc.basics.name = '张三 / 后端:*?'
  return doc
}

describe('resumePdfExport（M03 服务端 PDF 导出）', () => {
  beforeEach(() => {
    post.mockReset()
    vi.stubGlobal('URL', {
      ...URL,
      createObjectURL: vi.fn(() => 'blob:mock-url'),
      revokeObjectURL: vi.fn(),
    })
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
  })

  afterEach(() => {
    vi.unstubAllGlobals()
    vi.restoreAllMocks()
  })

  it('normalizePdfOptions：缺省/非法值回落默认，合法值保留', () => {
    expect(normalizePdfOptions()).toEqual(DEFAULT_RESUME_PDF_OPTIONS)
    expect(normalizePdfOptions(null)).toEqual(DEFAULT_RESUME_PDF_OPTIONS)
    expect(normalizePdfOptions({ pageSize: 'B5' as never, margin: 'huge' as never, fontScale: 'xl' as never }))
      .toEqual(DEFAULT_RESUME_PDF_OPTIONS)
    expect(normalizePdfOptions({ pageSize: 'LETTER', margin: 'compact', fontScale: 'large' }))
      .toEqual({ pageSize: 'LETTER', margin: 'compact', fontScale: 'large' })
  })

  it('选项标签覆盖全部取值', () => {
    expect(Object.keys(RESUME_PDF_OPTION_LABELS.pageSize)).toEqual(['A4', 'LETTER'])
    expect(Object.keys(RESUME_PDF_OPTION_LABELS.margin)).toEqual(['compact', 'normal', 'wide'])
    expect(Object.keys(RESUME_PDF_OPTION_LABELS.fontScale)).toEqual(['small', 'normal', 'large'])
    expect(RESUME_PDF_OPTION_LABELS.margin.normal).toContain('15mm')
  })

  it('resumePdfFilename：去掉非法字符，缺姓名时兜底「我的」', () => {
    expect(resumePdfFilename(sampleDoc())).toBe('张三  后端-简历.pdf')
    const noName = emptyResumeDoc()
    expect(resumePdfFilename(noName)).toBe('我的-简历.pdf')
  })

  it('extractPdfErrorMessage：优先解析 Blob 里的后端 message，其次 string/对象/Error/兜底', async () => {
    const blob = new Blob([JSON.stringify({ code: 400, message: '简历内容为空，请先填写内容后再导出 PDF' })], {
      type: 'application/json',
    })
    expect(await extractPdfErrorMessage({ response: { data: blob } }, 'fallback')).toBe('简历内容为空，请先填写内容后再导出 PDF')
    expect(await extractPdfErrorMessage({ response: { data: '{"message":"参数错误"}' } }, 'fallback')).toBe('参数错误')
    expect(await extractPdfErrorMessage({ response: { data: { message: '服务繁忙' } } }, 'fallback')).toBe('服务繁忙')
    expect(await extractPdfErrorMessage(new Error('登录已过期'), 'fallback')).toBe('登录已过期')
    expect(await extractPdfErrorMessage({}, 'fallback')).toBe('fallback')
    expect(await extractPdfErrorMessage({ response: { data: 'not-json' } }, 'fallback')).toBe('fallback')
  })

  it('downloadResumePdf：POST 到 /api/resume/export/pdf（blob）并触发下载', async () => {
    const pdf = new Blob(['%PDF-1.4'], { type: 'application/pdf' })
    post.mockResolvedValue(pdf)

    const res = await downloadResumePdf(sampleDoc(), 'classic-single', { margin: 'compact' })

    expect(post).toHaveBeenCalledWith(
      '/api/resume/export/pdf',
      expect.objectContaining({
        templateId: 'classic-single',
        options: { pageSize: 'A4', margin: 'compact', fontScale: 'normal' },
        doc: expect.objectContaining({ basics: expect.any(Object) }),
      }),
      expect.objectContaining({ responseType: 'blob', timeout: 60000 }),
    )
    expect(res.filename).toBe('张三  后端-简历.pdf')
    expect(res.options.margin).toBe('compact')
    expect(URL.createObjectURL).toHaveBeenCalledWith(pdf)
    expect(HTMLAnchorElement.prototype.click).toHaveBeenCalledTimes(1)
  })

  it('后端 HTTP 400（Blob 包 JSON）：抛出后端中文提示，不触发下载', async () => {
    const errBlob = new Blob([JSON.stringify({ code: 400, message: '导出太频繁了，请一分钟后再试' })], {
      type: 'application/json',
    })
    post.mockRejectedValue({ response: { data: errBlob } })

    await expect(downloadResumePdf(sampleDoc(), 'classic-single')).rejects.toThrow('导出太频繁了，请一分钟后再试')
    expect(URL.createObjectURL).not.toHaveBeenCalled()
  })

  it('200 却返回 JSON Blob / 空内容：按失败处理，不静默下载坏文件', async () => {
    post.mockResolvedValueOnce(new Blob([JSON.stringify({ code: 503, message: 'PDF 生成失败，请稍后重试' })], {
      type: 'application/json',
    }))
    await expect(downloadResumePdf(sampleDoc(), 'classic-single')).rejects.toThrow('PDF 生成失败，请稍后重试')

    post.mockResolvedValueOnce(new Blob([], { type: 'application/pdf' }))
    await expect(downloadResumePdf(sampleDoc(), 'classic-single')).rejects.toThrow('未返回有效文件')

    post.mockResolvedValueOnce('not-a-blob')
    await expect(downloadResumePdf(sampleDoc(), 'classic-single')).rejects.toThrow('未返回有效文件')
  })
})
