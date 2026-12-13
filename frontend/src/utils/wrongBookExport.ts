/**
 * 错题本导出工具（v1.102.0，缺失功能清单 #7）。
 *
 * ── 为什么纯前端导出 ─────────────────────────────────────────────
 * 错题数据已经整页加载在浏览器里（/api/knowledge/wrong-questions 无分页），
 * 再开一个后端导出端点只会重复一次查询与鉴权，没有任何增量价值。
 *
 * CSV 复用 {@link ./csvExport} 的公式注入防护与 UTF-8 BOM；Markdown 直接拼接，
 * 多行答案原样保留（用户答案/参考答案都是整段文本，切表格式反而难读）。
 */
import { toCsv } from './csvExport'

export interface WrongQuestionExportItem {
  question: string
  category?: string | null
  difficulty?: string | null
  evaluationScore?: number | null
  userAnswer?: string | null
  referenceAnswer?: string | null
  jobDescription?: string | null
}

const DIFFICULTY_LABELS: Record<string, string> = {
  EASY: '简单',
  MEDIUM: '中等',
  HARD: '困难',
}

const difficultyLabel = (d: string | null | undefined) => (d ? DIFFICULTY_LABELS[d] || d : '')

/** 导出文件名：错题本-低于60分-2026-12-13.md / .csv */
export function wrongBookFileName(threshold: number, ext: 'md' | 'csv', now = new Date()): string {
  const y = now.getFullYear()
  const m = String(now.getMonth() + 1).padStart(2, '0')
  const d = String(now.getDate()).padStart(2, '0')
  return `错题本-低于${threshold}分-${y}-${m}-${d}.${ext}`
}

/** Markdown 导出：适合贴进笔记软件（Obsidian/飞书文档）直接阅读 */
export function wrongBookToMarkdown(items: WrongQuestionExportItem[], threshold: number, now = new Date()): string {
  const lines: string[] = [
    `# 错题本（低于 ${threshold} 分 · 共 ${items.length} 题）`,
    '',
    `> 导出时间：${now.toLocaleString('zh-CN', { hour12: false })}`,
    '',
  ]
  items.forEach((q, i) => {
    const meta = [
      q.category ? `分类：${q.category}` : '',
      difficultyLabel(q.difficulty) ? `难度：${difficultyLabel(q.difficulty)}` : '',
      q.evaluationScore != null ? `得分：${q.evaluationScore}` : '',
      q.jobDescription ? `岗位：${q.jobDescription}` : '',
    ].filter(Boolean).join(' · ')
    lines.push(`## ${i + 1}. ${q.question}`)
    if (meta) lines.push('', meta)
    if (q.userAnswer) lines.push('', '**我的回答**', '', q.userAnswer)
    if (q.referenceAnswer) lines.push('', '**参考答案**', '', q.referenceAnswer)
    lines.push('', '---', '')
  })
  return lines.join('\n')
}

/** CSV 导出：适合 Excel/WPS 做薄弱点透视统计 */
export function wrongBookToCsv(items: WrongQuestionExportItem[]): string {
  const rows: unknown[][] = [['序号', '题目', '分类', '难度', '得分', '岗位', '我的回答', '参考答案']]
  items.forEach((q, i) => {
    rows.push([
      i + 1,
      q.question,
      q.category ?? '',
      difficultyLabel(q.difficulty),
      q.evaluationScore ?? '',
      q.jobDescription ?? '',
      q.userAnswer ?? '',
      q.referenceAnswer ?? '',
    ])
  })
  return toCsv(rows)
}
