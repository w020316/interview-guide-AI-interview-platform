/**
 * 面试会话导出工具（v1.105.0，缺失功能清单 #9：会话批量清理与导出）。
 *
 * ── 为什么数据走后端端点 ────────────────────────────────────────
 * 历史页只对「展开过的会话」懒加载题目，导出所选/导出全部都可能涉及
 * 未展开的会话——由 GET /api/session/export 一次性取全量（含题目/回答/评分），
 * 前端按所选 sessionId 过滤后落文件，避免逐会话 N 次请求。
 *
 * JSON 适合备份与迁移（完整结构）；Markdown 适合贴进笔记软件回顾。
 */

export interface SessionExportQuestion {
  question: string
  category?: string | null
  difficulty?: string | null
  userAnswer?: string | null
  evaluationScore?: number | null
  referenceAnswer?: string | null
  keyPoints?: string | null
  createdAt?: string | null
}

export interface SessionExportItem {
  sessionId: string
  jobDescription?: string | null
  status?: string | null
  createdAt?: string | null
  resumeId?: number | null
  questions?: SessionExportQuestion[]
}

/** 导出文件名：面试记录-2026-12-13.json / .md */
export function sessionExportFileName(ext: 'json' | 'md', now = new Date()): string {
  const y = now.getFullYear()
  const m = String(now.getMonth() + 1).padStart(2, '0')
  const d = String(now.getDate()).padStart(2, '0')
  return `面试记录-${y}-${m}-${d}.${ext}`
}

/** 按所选 sessionId 过滤；未传 selected 视为全部 */
export function filterSessions(items: SessionExportItem[], selected?: Set<string>): SessionExportItem[] {
  if (!selected || selected.size === 0) return items
  return items.filter((s) => selected.has(s.sessionId))
}

/** JSON 导出（备份/迁移）：pretty-print 便于人肉检查 */
export function sessionsToJson(items: SessionExportItem[], now = new Date()): string {
  const payload = {
    exportedFrom: 'OfferGo',
    exportedAt: now.toISOString(),
    sessionCount: items.length,
    questionCount: items.reduce((n, s) => n + (s.questions?.length ?? 0), 0),
    sessions: items,
  }
  return JSON.stringify(payload, null, 2)
}

const STATUS_LABELS: Record<string, string> = {
  FINISHED: '已完成',
  COMPLETED: '已完成',
  IN_PROGRESS: '进行中',
  ACTIVE: '进行中',
  ONGOING: '进行中',
  FAILED: '生成失败',
  GENERATION_FAILED: '生成失败',
}

const statusLabel = (s: string | null | undefined) => (s ? STATUS_LABELS[s] || s : '未知')

/** Markdown 导出（笔记软件回顾）：会话为章、题目为节，带回答与评分 */
export function sessionsToMarkdown(items: SessionExportItem[], now = new Date()): string {
  const lines: string[] = [
    `# 面试记录导出（共 ${items.length} 场）`,
    '',
    `> 导出时间：${now.toLocaleString('zh-CN', { hour12: false })}`,
    '',
  ]
  items.forEach((s, i) => {
    const qs = s.questions ?? []
    const answered = qs.filter((q) => q.userAnswer).length
    const scored = qs.filter((q) => q.evaluationScore != null)
    const avg = scored.length
      ? Math.round(scored.reduce((n, q) => n + (q.evaluationScore ?? 0), 0) / scored.length * 10) / 10
      : null
    lines.push(
      `## ${i + 1}. ${s.jobDescription || '未指定岗位'}`,
      '',
      `- 时间：${s.createdAt || '未知'}`,
      `- 状态：${statusLabel(s.status)}`,
      `- 题目：${qs.length} 题 · 已作答 ${answered}${avg != null ? ` · 平均 ${avg} 分` : ''}`,
      '',
    )
    qs.forEach((q, j) => {
      const meta = [
        q.category || '',
        q.difficulty || '',
        q.evaluationScore != null ? `得分 ${q.evaluationScore}` : '',
      ].filter(Boolean).join(' · ')
      lines.push(`### ${j + 1}. ${q.question}${meta ? `（${meta}）` : ''}`)
      if (q.userAnswer) lines.push('', '**我的回答**', '', q.userAnswer)
      if (q.referenceAnswer) lines.push('', '**参考答案**', '', q.referenceAnswer)
      lines.push('', '')
    })
    lines.push('---', '')
  })
  return lines.join('\n').replace(/\n{3,}$/g, '\n')
}
