import { describe, it, expect, vi, beforeEach } from 'vitest'

const { postMock, loggedIn } = vi.hoisted(() => ({
  postMock: vi.fn(),
  loggedIn: { value: true },
}))
vi.mock('../api', () => ({ default: { post: postMock } }))
vi.mock('../auth', () => ({ isLoggedIn: () => loggedIn.value }))

import { trackExternalApply } from './applyTracking'

describe('utils/applyTracking 官方申请自动回填（M06）', () => {
  beforeEach(() => {
    postMock.mockReset()
    loggedIn.value = true
  })

  it('未登录不发请求', async () => {
    loggedIn.value = false
    const res = await trackExternalApply(1)
    expect(postMock).not.toHaveBeenCalled()
    expect(res.tracked).toBe(false)
  })

  it('点击申请：幂等建档后推进为已投递', async () => {
    postMock
      .mockResolvedValueOnce({ id: 88, status: 'PLANNED' })
      .mockResolvedValueOnce({ id: 88, status: 'APPLIED' })
    const res = await trackExternalApply(12)
    expect(postMock).toHaveBeenNthCalledWith(1, '/api/application/draft', { jobId: 12 })
    expect(postMock).toHaveBeenNthCalledWith(2, '/api/application/88/confirm')
    expect(res).toMatchObject({ tracked: true, changed: true })
    expect(res.message).toContain('已投递')
  })

  it('已在看板且已投递：不重复确认', async () => {
    postMock.mockResolvedValueOnce({ id: 9, status: 'APPLIED' })
    const res = await trackExternalApply(12)
    expect(postMock).toHaveBeenCalledTimes(1)
    expect(res).toMatchObject({ tracked: true, changed: false })
  })

  it('状态推进失败仍保留建档结果', async () => {
    postMock
      .mockResolvedValueOnce({ id: 7, status: 'PLANNED' })
      .mockRejectedValueOnce(new Error('boom'))
    const res = await trackExternalApply(3)
    expect(res.tracked).toBe(true)
    expect(res.message).toContain('待确认')
  })

  it('建档失败静默返回（不抛错，不阻断外链跳转）', async () => {
    postMock.mockRejectedValueOnce(new Error('network'))
    const res = await trackExternalApply(5)
    expect(res).toEqual({ tracked: false, changed: false, message: '' })
  })
})
