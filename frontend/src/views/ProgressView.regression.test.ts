import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const { get, errMock } = vi.hoisted(() => ({ get: vi.fn(), errMock: vi.fn() }))

vi.mock('element-plus', () => ({
  ElMessage: { error: errMock, warning: vi.fn(), success: vi.fn(), info: vi.fn() },
}))
vi.mock('../api', () => ({
  default: { get },
  getErrMessage: (e: unknown, fallback: string) => (e instanceof Error && e.message ? e.message : fallback),
}))
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn() }),
  useRoute: () => ({ query: {} }),
  RouterLink: { props: ['to'], template: '<a><slot /></a>' },
}))
vi.mock('../auth', () => ({
  authState: { token: '', username: 'qa_progress' },
}))

import ProgressView from './ProgressView.vue'

function point(score: number, label: string, id = 's1') {
  return { seq: 1, date: label, label, score, questionCount: 5, jobTitle: 'Java 后端', sessionId: id }
}

function deferred<T>() {
  let resolve!: (v: T) => void
  const promise = new Promise<T>((r) => { resolve = r })
  return { promise, resolve }
}

async function mountProgress(weekPromise?: Promise<unknown>) {
  get.mockImplementation((url: string) => {
    if (url.startsWith('/api/stats/trend?dimension=WEEK')) {
      return weekPromise ?? Promise.resolve([point(53, '12-28~1-3')])
    }
    if (url.startsWith('/api/stats/trend?dimension=MONTH')) {
      return Promise.resolve([point(88, '2026-12 月', 'm1')])
    }
    if (url.startsWith('/api/stats/trend')) {
      return Promise.resolve([point(53, '2026-12-29', 'd1')])
    }
    if (url === '/api/knowledge/question-summary') {
      return Promise.resolve({
        byCategory: [
          { category: 'Java', total: 2, answered: 1, avgScore: 53 },
          { category: 'Redis', total: 1, answered: 0, avgScore: null },
        ],
      })
    }
    if (url === '/api/stats/dashboard') {
      // 注意：dashboard 的 avgInterviewScore 是「全部题目均分（含未完成场次）」= 71，
      // 已完成场次综合均分是 53 —— 页面必须统一用 53，不能再显示两个互相打架的平均分。
      return Promise.resolve({ resumeCount: 1, avgResumeScore: 82, finishedSessionCount: 1, avgInterviewScore: 71 })
    }
    if (url === '/api/jobs/favorite') return Promise.resolve({ items: [] })
    if (url === '/api/application/list') return Promise.resolve({ items: [] })
    if (url === '/api/story-bank') return Promise.resolve([])
    return Promise.resolve({})
  })

  const wrapper = mount(ProgressView, {
    global: {
      stubs: { WorkspaceLead: true, RouterLink: true, 'router-link': true },
      mocks: { $router: { push: vi.fn() } },
    },
  })
  await flushPromises()
  return wrapper
}

describe('ProgressView 统计口径与维度切换（QA 2026-12-29 P1-3）', () => {
  beforeEach(() => {
    get.mockReset()
    localStorage.clear()
  })

  it('准备度「模拟面试平均分」与统计卡「平均得分」同源一致，维度掌握度「—」有解释', async () => {
    const wrapper = await mountProgress()
    const cards = wrapper.findAll('.stat-card')
    expect(cards[0].find('.stat-value').text()).toBe('1')
    expect(cards[1].find('.stat-value').text()).toBe('53')

    const avgItem = wrapper.findAll('.readiness-item').find((li) => li.text().includes('模拟面试平均分'))
    expect(avgItem).toBeDefined()
    expect(avgItem!.find('.ri-evidence').text()).toBe('当前 53 分')

    expect(wrapper.text()).toContain('「—」表示该分类暂无已评分作答')
    expect(wrapper.text()).toContain('—（1 题）')
    wrapper.unmount()
  })

  it('切「按周」加载中统计卡不归零、提示不变「积累第一次数据」，慢响应也不覆盖后切的「按月」', async () => {
    const wk = deferred<unknown>()
    const wrapper = await mountProgress(wk.promise)
    const dimBtns = wrapper.findAll('.dim-switch button')
    const weekBtn = dimBtns.find((b) => b.text() === '按周')!
    const monthBtn = dimBtns.find((b) => b.text() === '按月')!

    await weekBtn.trigger('click')
    expect(wrapper.find('.chart-updating').exists()).toBe(true)
    let cards = wrapper.findAll('.stat-card')
    expect(cards[0].find('.stat-value').text()).toBe('1')
    expect(cards[1].find('.stat-value').text()).toBe('53')
    expect(wrapper.text()).not.toContain('积累第一次数据')

    // 按周还没回来就切按月：按月先返回
    await monthBtn.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('88 分')

    // 按周迟到返回（且给了不同分数），绝不能覆盖当前按月图表
    wk.resolve([point(11, '按周迟到数据', 'wk-late')])
    await flushPromises()
    expect(wrapper.text()).not.toContain('11 分')
    expect(wrapper.text()).toContain('88 分')
    wrapper.unmount()
  })

  it('目标追踪可设定并持久化，且进度由真实均分计算', async () => {
    const wrapper = await mountProgress()
    const track = wrapper.find('[data-goal-track]')
    expect(track.text()).toContain('目标追踪')

    const buttons = track.findAll('button')
    await buttons.find((b) => b.text() === '一键采用 80 分 / 5 场目标')!.trigger('click')
    await flushPromises()

    expect(track.text()).toContain('当前 53 / 目标 80 分')
    expect(track.text()).toContain('已完成 1 / 目标 5 场')

    await track.findAll('button').find((b) => b.text() === '清除目标')!.trigger('click')
    await flushPromises()
    expect(track.text()).toContain('还没有设定个人目标')
    wrapper.unmount()
  })
})
