/**
 * 简历分析结果 → 评分报告 PDF 文档映射（v2.3.0 · 缺失功能 M05）。
 *
 * <h2>为什么复用简历 PDF 模板而不是新写一套排版</h2>
 * 服务端已有可靠的文字层 PDF 渲染（PDFBox + 内置中文字体 + 模板目录），
 * 新建一套排版意味着重新处理字体、分页与页边距。这里把分析结果（总分 / 各维度评分与建议 /
 * 优势 / 改进项）映射成既有 {@link ResumeDoc} 结构，走同一导出接口即可得到可检索文字的
 * 「简历分析评估报告」——结果页不再只有「去模板编辑器才能导出」这一条路。
 *
 * <p>数据缺失时保持「无数据 ≠ 0」：没有评分的维度不写 0 分，只展示维度名与建议。
 */
import type { ResumeDoc } from './resumeDoc'

export interface AnalysisReportDimension {
  name: string
  score?: number | null
  suggestion?: string | null
}

export interface AnalysisReportInput {
  targetJob?: string | null
  overallScore?: number | null
  dimensions?: AnalysisReportDimension[]
  strengths?: string[]
  improvements?: string[]
  /** 导出时间文案（默认当前日期 YYYY-MM-DD） */
  exportedAt?: string
}

function clean(s: unknown): string {
  return typeof s === 'string' ? s.trim() : ''
}

function today(): string {
  const d = new Date()
  const mm = String(d.getMonth() + 1).padStart(2, '0')
  const dd = String(d.getDate()).padStart(2, '0')
  return `${d.getFullYear()}-${mm}-${dd}`
}

export function buildAnalysisReportDoc(input: AnalysisReportInput): ResumeDoc {
  const targetJob = clean(input.targetJob)
  const score = typeof input.overallScore === 'number' && Number.isFinite(input.overallScore)
    ? Math.max(0, Math.min(100, Math.round(input.overallScore)))
    : null
  const dims = Array.isArray(input.dimensions) ? input.dimensions.filter((d) => clean(d?.name)) : []
  const strengths = (input.strengths || []).map(clean).filter(Boolean)
  const improvements = (input.improvements || []).map(clean).filter(Boolean)

  const summaryLines = [
    score == null ? '综合评分：暂无（本次分析未返回总分）' : `综合评分：${score} / 100`,
    targetJob ? `目标岗位：${targetJob}` : '目标岗位：未指定（按通用简历评估）',
    `报告生成时间：${clean(input.exportedAt) || today()}`,
    '说明：评分与建议由 AI 基于你提交的简历文本生成，仅供求职准备参考。',
  ]

  const projects = dims.map((d) => {
    const hasScore = typeof d.score === 'number' && Number.isFinite(d.score)
    const suggestion = clean(d.suggestion)
    return {
      name: clean(d.name),
      role: hasScore ? `${Math.round(d.score as number)} 分` : '未评分',
      start: '',
      end: '',
      tech: [],
      bullets: suggestion ? [suggestion] : ['本维度暂无补充建议'],
    }
  })

  const extras: ResumeDoc['extras'] = []
  if (strengths.length) extras.push({ title: '优势亮点', date: '', desc: strengths.join('；') })
  if (improvements.length) extras.push({ title: '改进建议', date: '', desc: improvements.join('；') })

  return {
    basics: {
      name: '简历分析评估报告',
      title: targetJob ? `目标岗位：${targetJob}` : '通用简历评估',
      phone: '',
      email: '',
      location: '',
      links: [],
    },
    summary: summaryLines.join('\n'),
    education: [],
    experience: [],
    projects,
    skills: [],
    extras,
  }
}

/** 报告下载文件名（去掉非法字符，限制长度） */
export function analysisReportFilename(targetJob?: string | null): string {
  const job = clean(targetJob).replace(/[\\/:*?"<>|\u0000-\u001f]/g, '').slice(0, 30)
  return `简历分析报告-${job || '通用'}-${today()}.pdf`
}
