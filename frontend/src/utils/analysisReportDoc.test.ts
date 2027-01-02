import { describe, it, expect } from 'vitest'
import { buildAnalysisReportDoc, analysisReportFilename } from './analysisReportDoc'

describe('utils/analysisReportDoc 评分报告文档映射（M05）', () => {
  const base = {
    targetJob: 'Java 后端开发工程师',
    overallScore: 79.6,
    dimensions: [
      { name: '完整性', score: 82, suggestion: '补充项目量化指标' },
      { name: '相关性', score: null, suggestion: '' },
    ],
    strengths: ['项目经历清晰', '技术栈匹配'],
    improvements: ['量化成果', '精简自我评价'],
    exportedAt: '2027-01-02',
  }

  it('标题与摘要带目标岗位、总分与导出日期', () => {
    const doc = buildAnalysisReportDoc(base)
    expect(doc.basics.name).toBe('简历分析评估报告')
    expect(doc.basics.title).toContain('Java 后端开发工程师')
    expect(doc.summary).toContain('80 / 100')
    expect(doc.summary).toContain('2027-01-02')
  })

  it('各维度映射为可读条目：有分数写分数，无分数写「未评分」而不是 0', () => {
    const doc = buildAnalysisReportDoc(base)
    expect(doc.projects).toHaveLength(2)
    expect(doc.projects[0]).toMatchObject({ name: '完整性', role: '82 分' })
    expect(doc.projects[0].bullets).toEqual(['补充项目量化指标'])
    expect(doc.projects[1].role).toBe('未评分')
    expect(doc.projects[1].bullets[0]).toContain('暂无')
  })

  it('优势与改进写入附加区块', () => {
    const doc = buildAnalysisReportDoc(base)
    expect(doc.extras.find((e) => e.title === '优势亮点')?.desc).toContain('项目经历清晰')
    expect(doc.extras.find((e) => e.title === '改进建议')?.desc).toContain('量化成果')
  })

  it('缺失数据时降级而不报错、不编造 0 分', () => {
    const doc = buildAnalysisReportDoc({ overallScore: null, targetJob: '', dimensions: [] })
    expect(doc.summary).toContain('暂无')
    expect(doc.summary).toContain('未指定')
    expect(doc.projects).toEqual([])
    expect(doc.extras).toEqual([])
  })

  it('文件名去非法字符并带岗位与日期', () => {
    const name = analysisReportFilename('Java/后端:开发"工程师')
    expect(name).toMatch(/^简历分析报告-Java后端开发工程师-\d{4}-\d{2}-\d{2}\.pdf$/)
    expect(analysisReportFilename('')).toMatch(/^简历分析报告-通用-/)
  })
})
