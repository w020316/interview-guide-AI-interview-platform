import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
const DialogStub = { props: ['modelValue'], template: '<div class="dlg-stub"><slot /></div>' }

const postMock = vi.fn()
vi.mock('vue-router', () => ({
  useRoute: () => ({ fullPath: '/interview' }),
  useRouter: () => ({ push: vi.fn() }),
}))
vi.mock('../api', () => ({
  default: { post: (...args: unknown[]) => postMock(...args) },
}))

import FeedbackDialog from './FeedbackDialog.vue'
import { authState } from '../auth'

describe('FeedbackDialog（P2-04 游客与登录反馈双路径）', () => {
  beforeEach(() => {
    postMock.mockReset()
    postMock.mockResolvedValue({ id: 1 })
    authState.token = ''
  })

  it('游客提交走 /api/feedback/public 并附带页面路径，成功后显示确认态', async () => {
    const wrapper = mount(FeedbackDialog, {
      props: { visible: true },
      global: { stubs: { 'el-dialog': DialogStub, ElDialog: DialogStub } },
    })
    const ta = wrapper.find('textarea')
    await ta.setValue('这是一个足够长度的游客体验反馈内容')
    await wrapper.find('form').trigger('submit.prevent')
    await flushPromises()

    expect(postMock).toHaveBeenCalledTimes(1)
    const [url, body] = postMock.mock.calls[0]
    expect(url).toBe('/api/feedback/public')
    expect(body).toMatchObject({ type: 'BUG', content: '这是一个足够长度的游客体验反馈内容' })
    expect(typeof (body as Record<string, unknown>).page).toBe('string')
    expect(wrapper.text()).toContain('反馈已提交')
  })

  it('登录用户提交走 /api/feedback，提供查看反馈进度入口', async () => {
    authState.token = 'test-jwt-token'
    const wrapper = mount(FeedbackDialog, {
      props: { visible: true },
      global: { stubs: { 'el-dialog': DialogStub, ElDialog: DialogStub } },
    })
    await wrapper.find('textarea').setValue('登录状态下提交功能建议反馈内容')
    await wrapper.find('form').trigger('submit.prevent')
    await flushPromises()

    expect(postMock.mock.calls[0][0]).toBe('/api/feedback')
    expect(wrapper.text()).toContain('查看我的反馈进度')
  })

  it('少于 10 字不发请求并给出内联错误', async () => {
    const wrapper = mount(FeedbackDialog, {
      props: { visible: true },
      global: { stubs: { 'el-dialog': DialogStub, ElDialog: DialogStub } },
    })
    await wrapper.find('textarea').setValue('太短')
    await wrapper.find('form').trigger('submit.prevent')
    await flushPromises()

    expect(postMock).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('至少填写 10 个字')
  })
})
