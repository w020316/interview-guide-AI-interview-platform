import { beforeEach, describe, expect, it } from 'vitest'
import {
  __resetAiTasks,
  DONE_TTL_MS,
  dismissAiTask,
  doneTasks,
  elapsedSeconds,
  finishAiTask,
  pruneDoneTasks,
  runningTasks,
  startAiTask,
  startServerAiTask,
  taskMetaForUrl,
} from './aiTasks'
import { clearAuth, setAuth } from '../auth'

/** 造一个格式合法、未过期的 JWT（setAuth 会校验格式，不做签名验证） */
function fakeJwt(): string {
  const b64 = (o: object) =>
    btoa(JSON.stringify(o)).replace(/=+$/, '').replace(/\+/g, '-').replace(/\//g, '_')
  const payload = { sub: '1', username: 'u', exp: Math.floor(Date.now() / 1000) + 3600 }
  return `${b64({ alg: 'HS256', typ: 'JWT' })}.${b64(payload)}.sig`
}

describe('aiTasks —— 全局 AI 任务注册表（N3）', () => {
  beforeEach(() => __resetAiTasks())

  it('taskMetaForUrl：长耗时 AI 任务映射到友好标签与结果页', () => {
    expect(taskMetaForUrl('/api/resume/analyze')).toEqual({ label: '简历分析', route: '/resume' })
    expect(taskMetaForUrl('/api/interview/questions')).toEqual({ label: 'AI 出题', route: '/interview' })
    expect(taskMetaForUrl('/api/job/gap')).toEqual({ label: '差距分析', route: '/job' })
  })

  it('taskMetaForUrl：智能体对话 / RAG 问答 / 普通接口不登记（避免通知刷屏）', () => {
    expect(taskMetaForUrl('/api/agent/chat')).toBeNull()
    expect(taskMetaForUrl('/api/knowledge/ask')).toBeNull()
    expect(taskMetaForUrl('/api/jobs?page=0')).toBeNull()
    expect(taskMetaForUrl(undefined)).toBeNull()
  })

  it('start → finish(成功)：从进行中移入完成通知', () => {
    const id = startAiTask('/api/resume/analyze')
    expect(id).not.toBeNull()
    expect(runningTasks.value).toHaveLength(1)
    expect(doneTasks.value).toHaveLength(0)

    finishAiTask(id, true)
    expect(runningTasks.value).toHaveLength(0)
    expect(doneTasks.value).toHaveLength(1)
    expect(doneTasks.value[0].ok).toBe(true)
    expect(doneTasks.value[0].label).toBe('简历分析')
  })

  it('非长耗时任务不登记：startAiTask 返回 null 且不产生任何状态', () => {
    expect(startAiTask('/api/jobs')).toBeNull()
    expect(runningTasks.value).toHaveLength(0)
    expect(doneTasks.value).toHaveLength(0)
  })

  it('finish：未知/空 id 幂等忽略；失败态记录原因；重复收口不产生第二条', () => {
    finishAiTask(null, true)
    finishAiTask('ai-999', true)
    expect(doneTasks.value).toHaveLength(0)

    const id = startAiTask('/api/interview/evaluate')
    finishAiTask(id, false, '服务未就绪')
    expect(doneTasks.value[0].ok).toBe(false)
    expect(doneTasks.value[0].error).toBe('服务未就绪')
    finishAiTask(id, true)
    expect(doneTasks.value).toHaveLength(1)
  })

  it('finish(cancelled=true)：标记为中断，与「失败」区分（v1.91.4 · P2-18）', () => {
    // 为什么单独锁这条：api 拦截器若漏传第 4 参，任务中心会把「用户自己停下」
    // 渲染成红框「失败」，用户以为服务坏了再重发一次 —— 白烧一份额度。
    const id = startAiTask('/api/resume/analyze')
    finishAiTask(id, false, '已取消', true)
    const task = doneTasks.value[0]
    expect(task.cancelled).toBe(true)
    expect(task.ok).toBe(false)
    // 中断不该有可点的「去看看」（没有结果可看）
    expect(task.route).toBe('/resume')
  })

  it('登出 / 换账号时清空任务中心，不把上一账号的任务留给下一个人（v1.91.4）', () => {
    // 此前 resetAiTasks 只被测试调用、生产零调用 → 换账号后仍显示「简历分析中…」。
    // 现由 businessCache 的清理注册表统一挂到 clearAuth()/setAuth() 上。
    startAiTask('/api/resume/analyze')
    expect(runningTasks.value).toHaveLength(1)

    clearAuth()
    expect(runningTasks.value).toHaveLength(0)

    const id = startAiTask('/api/resume/analyze')
    finishAiTask(id, true)
    expect(doneTasks.value).toHaveLength(1)

    setAuth(fakeJwt(), 'another-user')
    expect(runningTasks.value).toHaveLength(0)
    expect(doneTasks.value).toHaveLength(0)
  })

  it('并发多任务：各自独立收口', () => {    const a = startAiTask('/api/resume/analyze')
    const b = startAiTask('/api/interview/questions')
    expect(runningTasks.value).toHaveLength(2)

    finishAiTask(a, true)
    expect(runningTasks.value.map((t) => t.id)).toEqual([b])

    finishAiTask(b, true)
    expect(runningTasks.value).toHaveLength(0)
    expect(doneTasks.value).toHaveLength(2)
  })

  it('dismissAiTask：只关掉指定通知', () => {
    const a = startAiTask('/api/resume/analyze')
    const b = startAiTask('/api/job/analyze')
    finishAiTask(a, true)
    finishAiTask(b, true)

    dismissAiTask(a as string)
    expect(doneTasks.value.map((t) => t.id)).toEqual([b])
  })

  it('pruneDoneTasks：超过 TTL 的完成通知自动清掉', () => {
    const id = startAiTask('/api/resume/analyze')
    finishAiTask(id, true)
    const finishedAt = doneTasks.value[0].finishedAt as number

    pruneDoneTasks(finishedAt + DONE_TTL_MS - 1)
    expect(doneTasks.value).toHaveLength(1)

    pruneDoneTasks(finishedAt + DONE_TTL_MS)
    expect(doneTasks.value).toHaveLength(0)
  })

  it('elapsedSeconds：向下取整且不为负', () => {
    expect(elapsedSeconds(1000, 1000)).toBe(0)
    expect(elapsedSeconds(1000, 3999)).toBe(2)
    expect(elapsedSeconds(1000, 999)).toBe(0)
  })

  it('startServerAiTask：登记服务端任务并携带任务 id（用于取消）', () => {
    const id = startServerAiTask('AI 出题', '/interview', 7)
    expect(runningTasks.value).toHaveLength(1)
    expect(runningTasks.value[0]).toMatchObject({
      id,
      label: 'AI 出题',
      route: '/interview',
      serverTaskId: 7,
    })

    finishAiTask(id, true)
    expect(runningTasks.value).toHaveLength(0)
    expect(doneTasks.value[0].serverTaskId).toBe(7)
  })
})
