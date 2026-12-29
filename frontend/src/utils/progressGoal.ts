/**
 * 成长趋势「目标追踪」纯函数层。
 *
 * 目标保存在本机浏览器（按账号区分 key），不上传服务器、不消耗 AI 配额；
 * 进度完全由真实统计（已评分场次平均分 / 已评分场次次数）确定性推导。
 */

export interface ProgressGoal {
  /** 目标平均分（60-100） */
  targetScore: number
  /** 目标已评分面试场次（1-100） */
  targetSessions: number
  /** 可选目标日期 YYYY-MM-DD（空串 = 不设截止日期） */
  deadline: string
  /** 是否已启用目标追踪（false = 用户尚未设定，展示引导态） */
  active: boolean
}

export interface GoalProgress {
  goal: ProgressGoal
  /** 0-100 平均分达成百分比；无已评分数据时为 0（展示层另行提示暂无成绩） */
  scorePct: number
  /** 0-100 场次达成百分比 */
  sessionPct: number
  scoreDone: boolean
  sessionsDone: boolean
  allDone: boolean
  /** 剩余天数（有截止日期且可解析时），无日期为 null；负数表示已逾期 */
  daysLeft: number | null
}

export const GOAL_SCORE_RANGE = { min: 60, max: 100 } as const
export const GOAL_SESSIONS_RANGE = { min: 1, max: 100 } as const

export function defaultProgressGoal(): ProgressGoal {
  return { targetScore: 80, targetSessions: 5, deadline: '', active: false }
}

export function goalStorageKey(userKey?: string | null): string {
  return `offergo:progress-goal:${(userKey || 'guest').trim() || 'guest'}`
}

export function sanitizeGoal(raw: Partial<ProgressGoal> | null | undefined): ProgressGoal {
  const def = defaultProgressGoal()
  const num = (v: unknown, fallback: number) => (typeof v === 'number' && Number.isFinite(v) ? v : fallback)
  const score = Math.round(num(raw?.targetScore, def.targetScore))
  const sessions = Math.round(num(raw?.targetSessions, def.targetSessions))
  const deadlineRaw = typeof raw?.deadline === 'string' ? raw.deadline.trim() : ''
  const deadline = /^\d{4}-\d{2}-\d{2}$/.test(deadlineRaw) ? deadlineRaw : ''
  return {
    targetScore: Math.min(GOAL_SCORE_RANGE.max, Math.max(GOAL_SCORE_RANGE.min, score)),
    targetSessions: Math.min(GOAL_SESSIONS_RANGE.max, Math.max(GOAL_SESSIONS_RANGE.min, sessions)),
    deadline,
    active: raw?.active === true,
  }
}

export function loadProgressGoal(userKey?: string | null): ProgressGoal {
  try {
    if (typeof localStorage === 'undefined') return defaultProgressGoal()
    const raw = localStorage.getItem(goalStorageKey(userKey))
    if (!raw) return defaultProgressGoal()
    return sanitizeGoal(JSON.parse(raw) as Partial<ProgressGoal>)
  } catch {
    return defaultProgressGoal()
  }
}

export function saveProgressGoal(goal: ProgressGoal, userKey?: string | null): ProgressGoal {
  const clean = sanitizeGoal({ ...goal, active: true })
  try {
    if (typeof localStorage !== 'undefined') {
      localStorage.setItem(goalStorageKey(userKey), JSON.stringify(clean))
    }
  } catch { /* 隐私模式等写入失败：内存态仍然生效 */ }
  return clean
}

export function clearProgressGoal(userKey?: string | null): ProgressGoal {
  try {
    if (typeof localStorage !== 'undefined') localStorage.removeItem(goalStorageKey(userKey))
  } catch { /* ignore */ }
  return defaultProgressGoal()
}

/** 校验表单输入，返回错误文案（无错误返回空串） */
export function validateGoalForm(targetScore: number, targetSessions: number, deadline: string): string {
  if (!Number.isFinite(targetScore) || targetScore < GOAL_SCORE_RANGE.min || targetScore > GOAL_SCORE_RANGE.max) {
    return `目标平均分需在 ${GOAL_SCORE_RANGE.min}-${GOAL_SCORE_RANGE.max} 分之间`
  }
  if (!Number.isFinite(targetSessions) || targetSessions < GOAL_SESSIONS_RANGE.min || targetSessions > GOAL_SESSIONS_RANGE.max) {
    return `目标面试场次需为 ${GOAL_SESSIONS_RANGE.min}-${GOAL_SESSIONS_RANGE.max} 之间的整数`
  }
  if (deadline) {
    const d = new Date(`${deadline}T00:00:00`)
    if (!/^\d{4}-\d{2}-\d{2}$/.test(deadline) || Number.isNaN(d.getTime())) {
      return '目标日期格式不正确'
    }
  }
  return ''
}

export function computeGoalProgress(
  goal: ProgressGoal,
  avgScore: number | null,
  finishedCount: number,
  todayIso?: string,
): GoalProgress {
  const clean = sanitizeGoal(goal)
  const safeAvg = avgScore != null && Number.isFinite(avgScore) ? avgScore : null
  const safeCount = Number.isFinite(finishedCount) && finishedCount > 0 ? finishedCount : 0
  const scorePct = safeAvg == null ? 0 : Math.min(100, Math.round((safeAvg / clean.targetScore) * 100))
  const sessionPct = Math.min(100, Math.round((safeCount / clean.targetSessions) * 100))
  const scoreDone = safeAvg != null && safeAvg >= clean.targetScore
  const sessionsDone = safeCount >= clean.targetSessions

  let daysLeft: number | null = null
  if (clean.deadline) {
    const now = todayIso ? new Date(`${todayIso}T00:00:00`) : new Date()
    const target = new Date(`${clean.deadline}T00:00:00`)
    if (!Number.isNaN(now.getTime()) && !Number.isNaN(target.getTime())) {
      daysLeft = Math.ceil((target.getTime() - now.getTime()) / 86_400_000)
    }
  }

  return { goal: clean, scorePct, sessionPct, scoreDone, sessionsDone, allDone: scoreDone && sessionsDone, daysLeft }
}
