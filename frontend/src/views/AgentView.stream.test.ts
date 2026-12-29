import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const { messageMock } = vi.hoisted(() => ({
  messageMock: { error: vi.fn(), warning: vi.fn(), success: vi.fn(), info: vi.fn() },
}))

vi.mock('element-plus', () => ({
  ElMessage: messageMock,
  ElMessageBox: { confirm: vi.fn(async () => true) },
}))
vi.mock('../api', () => ({ apiBaseUrl: 'http://agent.test' }))
vi.mock('../auth', () => ({
  authState: { token: 'valid-test-token', username: 'qa_agent' },
  isTokenValid: () => true,
  clearAuth: vi.fn(),
}))
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn() }),
  useRoute: () => ({ query: {} }),
  RouterLink: { props: ['to'], template: '<a><slot /></a>' },
}))

import AgentView from './AgentView.vue'

interface ControlledSse {
  sse: (event: string, data: string) => void
  close: () => void
}

const originalFetch = globalThis.fetch

function setupFetchMock() {
  const streams: ControlledSse[] = []
  const enc = new TextEncoder()
  const fetchMock = vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input)
    if (url.endsWith('/api/agent/chat/stream') && init?.method === 'POST') {
      let ctrl!: ReadableStreamDefaultController<Uint8Array>
      const body = new ReadableStream<Uint8Array>({
        start(c) {
          ctrl = c
        },
      })
      const signal = init?.signal
      signal?.addEventListener('abort', () => {
        try { ctrl.error(new DOMException('Aborted', 'AbortError')) } catch { /* 已关闭 */ }
      })
      streams.push({
        sse: (event, data) => {
          try { ctrl.enqueue(enc.encode(`event:${event}\ndata:${data}\n\n`)) } catch { /* 已关闭 */ }
        },
        close: () => { try { ctrl.close() } catch { /* 已关闭 */ } },
      })
      return Promise.resolve({ ok: true, status: 200, body } as Response)
    }
    if (url.endsWith('/api/agent/conversations') && !init?.method) {
      return Promise.resolve({
        ok: true,
        status: 200,
        json: async () => ({ data: [] }),
      } as Response)
    }
    return Promise.resolve({ ok: true, status: 200, json: async () => ({ data: [] }) } as Response)
  })
  globalThis.fetch = fetchMock as typeof globalThis.fetch
  return { streams, fetchMock }
}

describe('AgentView 流式状态隔离（QA 2026-12-29 P1-4）', () => {
  beforeEach(() => {
    messageMock.error.mockReset()
    messageMock.warning.mockReset()
  })
  afterEach(() => {
    globalThis.fetch = originalFetch
  })

  it('流式中点「＋ 新对话」：终止旧流、清空思考态，欢迎页不再残留「正在分析并调用工具」', async () => {
    const { streams } = setupFetchMock()
    const wrapper = mount(AgentView, {
      global: { stubs: { WorkspaceLead: true, RouterLink: true } },
    })
    await flushPromises()

    await wrapper.find('.suggest-btn').trigger('click')
    await flushPromises()
    expect(streams).toHaveLength(1)
    streams[0].sse('meta', JSON.stringify({ conversationId: 501 }))
    streams[0].sse('token', '旧会话回复片段')
    await flushPromises()

    // 流进行中直接点新对话
    await wrapper.find('.new-conv-btn').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('你好，我是你的求职智能体')
    expect(wrapper.text()).not.toContain('正在分析并调用工具')
    expect(wrapper.findAll('.msg-row')).toHaveLength(0)
    expect(wrapper.find('.chat-input').attributes('disabled')).toBeUndefined()

    // 旧流即便随后吐 meta/结束，也不得污染新对话
    streams[0].sse('meta', JSON.stringify({ conversationId: 502 }))
    streams[0].close()
    await flushPromises()
    expect(wrapper.findAll('.msg-row')).toHaveLength(0)
    expect(wrapper.text()).toContain('你好，我是你的求职智能体')
    wrapper.unmount()
  })

  it('旧流结束后 finally 不会把新流的 streaming 状态误清掉', async () => {
    const { streams } = setupFetchMock()
    const wrapper = mount(AgentView, {
      global: { stubs: { WorkspaceLead: true, RouterLink: true } },
    })
    await flushPromises()

    // 第一次发送
    await wrapper.findAll('.suggest-btn')[0].trigger('click')
    await flushPromises()
    expect(streams).toHaveLength(1)

    // 新对话后立即发第二条
    await wrapper.find('.new-conv-btn').trigger('click')
    await wrapper.findAll('.suggest-btn')[1].trigger('click')
    await flushPromises()
    expect(streams).toHaveLength(2)

    // 第二条仍在进行时，第一条关闭/迟到回调执行
    streams[0].close()
    await flushPromises()

    // 新流的输入框仍处于禁用（streaming=true），且按钮是「停止生成」而非「发送」
    expect(wrapper.find('.chat-input').attributes('disabled')).toBeDefined()
    const actionBtns = wrapper.findAll('.input-bar button')
    expect(actionBtns.some((b) => b.text() === '停止生成')).toBe(true)

    streams[1].sse('meta', JSON.stringify({ conversationId: 601 }))
    streams[1].sse('token', '新会话独立回复')
    streams[1].sse('done', '{}')
    streams[1].close()
    await flushPromises()

    expect(wrapper.text()).toContain('新会话独立回复')
    wrapper.unmount()
  })
})
