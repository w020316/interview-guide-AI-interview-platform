import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

const { post, get, msgMock } = vi.hoisted(() => ({
  post: vi.fn(),
  get: vi.fn(),
  msgMock: { warning: vi.fn(), error: vi.fn(), success: vi.fn(), info: vi.fn() },
}))

vi.mock('element-plus', () => ({
  ElMessage: msgMock,
  // LoginView 现挂载 LegalDialog（注册条款可点击，v2.2.4），测试需提供 ElDialog 桩
  ElDialog: {
    props: ['modelValue'],
    emits: ['update:modelValue'],
    template: '<div v-if="modelValue" class="fake-legal-dialog"><slot /><slot name="footer" /></div>',
  },
}))
vi.mock('../api', () => ({
  default: { post, get },
  getErrMessage: (e: unknown, fallback: string) => (e instanceof Error && e.message ? e.message : fallback),
  isColdStartError: () => false,
}))
vi.mock('../auth', () => ({
  setAuth: vi.fn(),
  clearAuth: vi.fn(),
}))
vi.mock('../utils/backendWake', () => ({
  wakeState: { status: 'idle', errorKind: '', elapsedMs: 0 },
  isBackendKnownReady: () => true,
  ensureAwake: vi.fn(async () => true),
  cancelWake: vi.fn(),
  prewarmBackend: vi.fn(),
}))
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  useRoute: () => ({ query: {} }),
  RouterLink: { props: ['to'], template: '<a><slot /></a>' },
}))

import LoginView from './LoginView.vue'

async function mountAuth() {
  const wrapper = mount(LoginView, {
    global: { stubs: { RouterLink: true, 'router-link': true } },
  })
  await flushPromises()
  return wrapper
}

describe('LoginView 错误去重与注册动态缺失项（QA 2026-12-29 P2）', () => {
  beforeEach(() => {
    post.mockReset()
    get.mockReset()
    Object.values(msgMock).forEach((fn) => fn.mockReset())
    localStorage.clear()
    sessionStorage.clear()
  })

  it('登录空提交只显示内联错误，不再同时弹同文案 toast', async () => {
    const wrapper = await mountAuth()
    await wrapper.find('form.auth-form').trigger('submit')
    expect(wrapper.find('.auth-error-tip').text()).toContain('请填写用户名和密码')
    expect(msgMock.warning).not.toHaveBeenCalled()
    expect(msgMock.error).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('密码错误登录失败只显示内联错误，不再叠加 ElMessage.error', async () => {
    post.mockRejectedValue(new Error('用户名或密码错误'))
    const wrapper = await mountAuth()
    const inputs = wrapper.findAll('form.auth-form input')
    await inputs[0].setValue('qa_user')
    await inputs[1].setValue('wrong-password')
    await wrapper.find('form.auth-form').trigger('submit')
    await flushPromises()

    expect(wrapper.find('.auth-error-tip').text()).toContain('用户名或密码错误')
    expect(msgMock.error).not.toHaveBeenCalledWith('用户名或密码错误')
    wrapper.unmount()
  })

  it('注册按钮未填完也可点击；动态列出缺失项，点击后给出内联原因且不发请求', async () => {
    const wrapper = await mountAuth()
    await wrapper.findAll('.tab-switch button').find((b) => b.text() === '注册')!.trigger('click')
    await flushPromises()
    const regForm = wrapper.findAll('form.auth-form').find((f) => f.find('input[name="email"]').exists())
    expect(regForm).toBeDefined()
    const submitBtn = regForm!.find('button[type="submit"]')
    expect(submitBtn.attributes('disabled')).toBeUndefined()
    expect(regForm!.text()).toContain('还差')

    await regForm!.trigger('submit')
    await flushPromises()
    expect(wrapper.find('.auth-error-tip').text()).toContain('完成以下步骤后即可注册')
    expect(wrapper.find('.auth-error-tip').text()).toContain('填写用户名')
    expect(wrapper.find('.auth-error-tip').text()).toContain('勾选同意')
    expect(post).not.toHaveBeenCalled()
    expect(msgMock.warning).not.toHaveBeenCalled()

    // 填入合法用户名/密码并勾选协议后，缺失项提示变为可提交
    const textInputs = regForm!.findAll('input[type="text"]')
    await textInputs[0].setValue('valid_user_01')
    await regForm!.find('input[type="password"]').setValue('Passw0rd123')
    await regForm!.find('input[type="checkbox"]').setValue(true)
    await flushPromises()
    expect(regForm!.text()).toContain('信息已填写完整')
    wrapper.unmount()
  })
})
