/**
 * 简历多版本对比（v1.25.0 新功能）
 * 纯逻辑：对齐两个版本的维度并计算差异，供对比弹窗渲染，可单测。
 */

export interface ResumeVersion {
  id: number
  targetJob?: string | null
  createdAt?: string | null
  overallScore: number
  dimensions: Array<{ name: string; score: number }>
  /** 修改建议列表（analysisResult.improvements），可选 */
  improvements?: string[]
}

export interface DimDiff {
  name: string
  /** 版本 A（较早）分数，缺省为 null */
  a: number | null
  /** 版本 B（较晚）分数，缺省为 null */
  b: number | null
  /** B - A，任一缺省为 null */
  diff: number | null
  /** 哪边更好：a/b/tie；任一缺省为 none */
  better: 'a' | 'b' | 'tie' | 'none'
}

export interface ImprovementChanges {
  /** 版本 B 相比版本 A 新增的建议 */
  added: string[]
  /** 版本 A 有、版本 B 已不再出现的建议（可能已解决或表达调整） */
  removed: string[]
  /** 两个版本是否都提供了建议列表数据 */
  hasSuggestionData: boolean
}

export interface CompareResult {
  /** 综合分差异 B - A，四舍五入取整 */
  overallDiff: number
  rows: DimDiff[]
  /** 修改建议的差异（副标题承诺「对比评分和建议」） */
  improvementChanges: ImprovementChanges
}

function normList(list?: string[]): string[] {
  if (!Array.isArray(list)) return []
  const seen = new Set<string>()
  const out: string[] = []
  for (const item of list) {
    const s = typeof item === 'string' ? item.trim() : ''
    if (s && !seen.has(s)) {
      seen.add(s)
      out.push(s)
    }
  }
  return out
}

/** 维度对齐 + 差异计算：A 为基线（较早），B 为对比（较晚） */
export function compareResume(a: ResumeVersion, b: ResumeVersion): CompareResult {
  const overallDiff = Math.round((b.overallScore || 0) - (a.overallScore || 0))

  const byName = new Map<string, { a?: number; b?: number }>()
  for (const d of a.dimensions || []) {
    if (!d?.name) continue
    byName.set(d.name, { a: d.score })
  }
  for (const d of b.dimensions || []) {
    if (!d?.name) continue
    const row = byName.get(d.name)
    if (row) row.b = d.score
    else byName.set(d.name, { b: d.score })
  }

  const rows: DimDiff[] = [...byName.entries()].map(([name, v]) => {
    const hasBoth = v.a != null && v.b != null
    const diff = hasBoth ? Math.round((v.b! - v.a!) * 10) / 10 : null
    const better: DimDiff['better'] = !hasBoth
      ? 'none'
      : diff! > 0 ? 'b' : diff! < 0 ? 'a' : 'tie'
    return { name, a: v.a ?? null, b: v.b ?? null, diff, better }
  })

  const aImp = normList(a.improvements)
  const bImp = normList(b.improvements)
  const improvementChanges: ImprovementChanges = {
    added: bImp.filter((s) => !aImp.includes(s)),
    removed: aImp.filter((s) => !bImp.includes(s)),
    hasSuggestionData: a.improvements != null || b.improvements != null,
  }

  return { overallDiff, rows, improvementChanges }
}
