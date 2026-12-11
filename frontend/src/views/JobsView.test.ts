import { describe, it, expect, vi, beforeEach } from 'vitest'
import { mount, flushPromises, type VueWrapper } from '@vue/test-utils'

vi.mock('element-plus', () => ({
  ElMessage: { warning: vi.fn(), error: vi.fn(), success: vi.fn() },
}))
vi.mock('../api', () => ({
  default: { get: vi.fn(), post: vi.fn() },
  getErrMessage: (e: unknown, fallback: string) =>
    e instanceof Error && e.message ? e.message : fallback,
}))
vi.mock('vue-router', () => ({
  RouterLink: { props: ['to'], template: '<a><slot /></a>' },
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  useRoute: () => ({ query: {} }),
}))
vi.mock('../auth', () => ({ isLoggedIn: vi.fn() }))

import api from '../api'
import { isLoggedIn } from '../auth'
import JobsView from './JobsView.vue'

const get = vi.mocked(api.get)
const loggedIn = vi.mocked(isLoggedIn)

/** 岗位卡渲染所需的最小字段集合（其余字段模板都做了 v-if 兜底） */
function job(id: number, title: string) {
  return {
    id,
    title,
    companyName: `公司 ${id}`,
    salary: '20-30k',
    location: '深圳',
    degree: '本科',
    experience: '3-5 年',
    industry: '互联网',
    jobType: '社招',
    platform: 'BOSS直聘',
    applyUrl: `https://example.com/jobs/${id}`,
    tags: '双休,五险一金',
  }
}

function mockApi(items: ReturnType<typeof job>[], total: number) {
  get.mockImplementation((async (url: string) => {
    if (url === '/api/jobs') return { total, items }
    if (url === '/api/jobs/meta') return {}
    if (url === '/api/jobs/favorite') return { items: [] }
    return {}
  }) as unknown as typeof get)
}

function mountView(): VueWrapper {
  return mount(JobsView, {
    global: {
      stubs: { MapOpenLink: true, JobPostingScanBlock: true },
      directives: { autoAnimate: {} },
    },
  })
}

beforeEach(() => {
  get.mockReset()
  loggedIn.mockReturnValue(false)
})

describe('JobsView —— 岗位列表渲染契约（P0 回归）', () => {
  it('有结果时：结果计数条与岗位列表必须同时存在', async () => {
    mockApi([job(1, 'Java 后端'), job(2, '前端工程师')], 2)
    const w = mountView()
    await flushPromises()

    expect(w.findAll('.job-card')).toHaveLength(2)
    expect(w.find('.list-summary').exists()).toBe(true)
    // 回归点：列表曾经是计数条的 v-else，导致「有结果时列表被隐藏」
    expect(w.find('.job-list').exists()).toBe(true)
  })

  it('有结果时：岗位标题可点（列表真的挂载了内容，而不是只有容器）', async () => {
    mockApi([job(7, 'Go 工程师')], 1)
    const w = mountView()
    await flushPromises()

    const titles = w.findAll('.job-title-btn')
    expect(titles).toHaveLength(1)
    expect(titles[0].text()).toContain('Go 工程师')
  })

  it('零结果时：显示空态，且不渲染空列表容器', async () => {
    mockApi([], 0)
    const w = mountView()
    await flushPromises()

    expect(w.find('.empty-state').exists()).toBe(true)
    expect(w.find('.job-list').exists()).toBe(false)
    // CLS 契约：计数行常驻占位，零结果时高度也在，避免数据到达后下推列表
    expect(w.find('.list-summary').exists()).toBe(true)
    expect(w.find('.list-summary').text().trim()).toBe('')
  })
})

describe('JobsView —— 详情弹层的键盘可达性', () => {
  it('弹层具备 dialog 语义，Esc 可关闭，打开后焦点落在关闭按钮', async () => {
    mockApi([job(1, 'Java 后端')], 1)
    const w = mount(JobsView, {
      attachTo: document.body,
      global: {
        stubs: { MapOpenLink: true, JobPostingScanBlock: true },
        directives: { autoAnimate: {} },
      },
    })
    await flushPromises()

    await w.find('.job-title-btn').trigger('click')
    await flushPromises()

    const mask = w.find('.modal-mask')
    expect(mask.exists()).toBe(true)
    expect(mask.attributes('role')).toBe('dialog')
    expect(mask.attributes('aria-modal')).toBe('true')
    expect(mask.attributes('aria-labelledby')).toBe('job-detail-title')
    expect(mask.find('#job-detail-title').exists()).toBe(true)
    // 焦点进入弹层，键盘用户不必 Tab 穿越整页
    expect(document.activeElement).toBe(w.find('.modal-close').element)

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await flushPromises()
    expect(w.find('.modal-mask').exists()).toBe(false)

    w.unmount()
  })
})

describe('JobsView —— 收藏接口的登录态短路', () => {
  const calledUrls = () => get.mock.calls.map((c) => String(c[0]))

  it('未登录时完全不请求收藏接口，避免匿名 401 噪声', async () => {
    mockApi([job(1, 'Java 后端')], 1)
    mountView()
    await flushPromises()

    expect(calledUrls()).toContain('/api/jobs')
    expect(calledUrls()).not.toContain('/api/jobs/favorite')
  })

  it('已登录时正常请求收藏接口', async () => {
    loggedIn.mockReturnValue(true)
    mockApi([job(1, 'Java 后端')], 1)
    mountView()
    await flushPromises()

    expect(calledUrls()).toContain('/api/jobs/favorite')
  })
})
