import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'

/**
 * 首页「今日任务」账号同步测试（v2.2.8，M07）。
 * 锁定：登录用户从 /api/todo/checklist 读取勾选、勾选走 PUT 落账号、失败时保留本机暂存并如实提示。
 */
const { get, put } = vi.hoisted(() => ({ get: vi.fn(), put: vi.fn() }))
vi.mock('../api', () => ({
  default: { get, put },
  getErrMessage: (_e: unknown, fallback: string) => fallback,
}))

import WorkspaceHome from './WorkspaceHome.vue'
import { authState } from '../auth'

function todoResponse() {
  return {
    generatedAt: 1,
    partialFailures: [],
    groups: [
      {
        key: 'FOLLOW_UP',
        label: '待跟进投递',
        count: 1,
        available: true,
        items: [
          { id: 9, title: '示例公司 · 后端开发', subtitle: '已投递 8 天无更新', reason: '待跟进', route: '/applications', routeQuery: { focus: 9 } },
        ],
      },
    ],
  }
}

function stubGet(serverKeys: string[]) {
  get.mockImplementation((url: string) => {
    if (url === '/api/todo/today') return Promise.resolve(todoResponse())
    if (url === '/api/todo/checklist') return Promise.resolve({ date: '2027-01-02', keys: serverKeys, count: serverKeys.length })
    if (url === '/api/application/list') return Promise.resolve([])
    if (url === '/api/resume/history') return Promise.resolve([])
    if (url === '/api/session/list') return Promise.resolve([])
    return Promise.resolve(null)
  })
}

function mountHome() {
  return mount(WorkspaceHome, {
    global: {
      stubs: {
        RouterLink: { props: ['to'], template: '<a><slot /></a>' },
        PracticeWeek: true,
        DeskIcon: true,
      },
    },
  })
}

describe('WorkspaceHome 今日任务账号同步', () => {
  beforeEach(() => {
    get.mockReset()
    put.mockReset()
    localStorage.clear()
    authState.token = 'mock-token'
    authState.username = 'alice'
  })

  it('登录用户从服务端加载已勾选任务，显示「账号同步」', async () => {
    stubGet(['FOLLOW_UP:9'])
    const wrapper = mountHome()
    await flushPromises()

    expect(get).toHaveBeenCalledWith('/api/todo/checklist', expect.objectContaining({ params: expect.any(Object) }))
    expect(wrapper.text()).toContain('账号同步 1 / 1')
    expect(wrapper.find('[role="checkbox"]').attributes('aria-checked')).toBe('true')
    expect(wrapper.text()).not.toContain('本机清单')
  })

  it('勾选后调用 PUT 落账号，并以服务端返回的清单为准', async () => {
    stubGet(['FOLLOW_UP:9'])
    put.mockResolvedValue({ date: '2027-01-02', keys: [], count: 0 })
    const wrapper = mountHome()
    await flushPromises()

    await wrapper.find('[role="checkbox"]').trigger('click')
    await flushPromises()

    expect(put).toHaveBeenCalledWith('/api/todo/checklist', expect.objectContaining({
      key: 'FOLLOW_UP:9',
      done: false,
    }))
    expect(wrapper.text()).toContain('账号同步 0 / 1')
    expect(wrapper.find('[role="checkbox"]').attributes('aria-checked')).toBe('false')
  })

  it('PUT 失败时保留本机乐观状态、提示本机暂存，并写入本机缓存', async () => {
    stubGet([])
    put.mockRejectedValue(new Error('network'))
    const wrapper = mountHome()
    await flushPromises()

    await wrapper.find('[role="checkbox"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('本机暂存 1 / 1')
    expect(wrapper.text()).toContain('同步到账号失败')
    expect(wrapper.find('[role="checkbox"]').attributes('aria-checked')).toBe('true')
    const cached = JSON.parse(localStorage.getItem('offergo:daily:alice') || '{}')
    expect(cached.keys).toContain('FOLLOW_UP:9')
  })

  it('旧版本仅存在本机的勾选会迁移到服务端', async () => {
    const today = new Date()
    const date = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(today.getDate()).padStart(2, '0')}`
    localStorage.setItem('offergo:daily:alice', JSON.stringify({ date, keys: ['FOLLOW_UP:9'] }))
    stubGet([])
    put.mockResolvedValue({ date, keys: ['FOLLOW_UP:9'], count: 1 })
    const wrapper = mountHome()
    await flushPromises()

    expect(put).toHaveBeenCalledWith('/api/todo/checklist', expect.objectContaining({ date, key: 'FOLLOW_UP:9', done: true }))
    expect(wrapper.text()).toContain('账号同步 1 / 1')
  })
})
