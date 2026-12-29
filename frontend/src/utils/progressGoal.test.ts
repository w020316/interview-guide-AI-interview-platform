import { beforeEach, describe, expect, it } from 'vitest'
import {
  clearProgressGoal,
  computeGoalProgress,
  loadProgressGoal,
  sanitizeGoal,
  saveProgressGoal,
  validateGoalForm,
} from './progressGoal'

describe('progressGoal 目标追踪', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  it('默认未启用目标追踪，引导用户设定', () => {
    const g = loadProgressGoal('u1')
    expect(g.active).toBe(false)
    expect(g.targetScore).toBe(80)
    expect(g.targetSessions).toBe(5)
  })

  it('保存后按账号隔离读取，清除后恢复默认', () => {
    saveProgressGoal({ targetScore: 85, targetSessions: 10, deadline: '2026-12-31', active: true }, 'u1')
    expect(loadProgressGoal('u1')).toMatchObject({ targetScore: 85, targetSessions: 10, deadline: '2026-12-31', active: true })
    expect(loadProgressGoal('u2').active).toBe(false)
    clearProgressGoal('u1')
    expect(loadProgressGoal('u1').active).toBe(false)
  })

  it('越界数值自动收敛到合法区间，非法日期清空', () => {
    const g = sanitizeGoal({ targetScore: 200, targetSessions: 0, deadline: 'not-a-date', active: true })
    expect(g.targetScore).toBe(100)
    expect(g.targetSessions).toBe(1)
    expect(g.deadline).toBe('')
  })

  it('表单校验给出明确错误原因', () => {
    expect(validateGoalForm(40, 5, '')).toContain('60-100')
    expect(validateGoalForm(80, 0, '')).toContain('1-100')
    expect(validateGoalForm(80, 5, '2026/12/01')).toContain('日期格式')
    expect(validateGoalForm(80, 5, '2026-12-31')).toBe('')
  })

  it('进度计算与真实均分/场次对齐，两项达标才判 allDone', () => {
    const goal = { targetScore: 80, targetSessions: 4, deadline: '', active: true }
    const half = computeGoalProgress(goal, 60, 2, '2026-12-29')
    expect(half.scorePct).toBe(75)
    expect(half.sessionPct).toBe(50)
    expect(half.allDone).toBe(false)

    const done = computeGoalProgress(goal, 82, 5, '2026-12-29')
    expect(done.scoreDone && done.sessionsDone && done.allDone).toBe(true)

    const noData = computeGoalProgress(goal, null, 0)
    expect(noData.scorePct).toBe(0)
    expect(noData.scoreDone).toBe(false)
  })

  it('截止日期剩余天数正确计算，逾期返回负数', () => {
    const goal = { targetScore: 80, targetSessions: 5, deadline: '2026-12-31', active: true }
    expect(computeGoalProgress(goal, 80, 5, '2026-12-29').daysLeft).toBe(2)
    expect(computeGoalProgress(goal, 80, 5, '2027-01-02').daysLeft).toBeLessThan(0)
  })
})
