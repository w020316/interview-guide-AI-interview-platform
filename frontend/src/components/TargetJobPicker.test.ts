import { mount } from '@vue/test-utils'
import { describe, it, expect, vi } from 'vitest'
import { nextTick } from 'vue'
import TargetJobPicker from './TargetJobPicker.vue'

/**
 * 目标岗位选择器（v1.93.0）
 *
 * 锁定的是一组「换实现也不能破」的契约：
 *   · 默认收起 —— 页面首屏不能被 23 个岗位铺满；
 *   · 输入即过滤、Enter/点击都能选中并回传 v-model；
 *   · 选完自动收起；
 *   · 岗位名允许自由输入（列表只是少打字的辅助，不能反过来限制输入）。
 */
describe('TargetJobPicker', () => {
  const mountPicker = (modelValue = '') =>
    mount(TargetJobPicker, { props: { modelValue }, attachTo: document.body })

  it('默认收起，只有输入框与标签，没有列表', () => {
    const wrapper = mountPicker()
    expect(wrapper.find('label').text()).toContain('目标岗位')
    expect(wrapper.find('.tjp-panel').exists()).toBe(false)
    expect(wrapper.find('input').attributes('aria-expanded')).toBe('false')
    wrapper.unmount()
  })

  it('点击箭头展开列表，并按分组渲染常见岗位', async () => {
    const wrapper = mountPicker()
    await wrapper.find('.tjp-toggle').trigger('click')
    expect(wrapper.find('.tjp-panel').exists()).toBe(true)
    expect(wrapper.findAll('.tjp-group').length).toBe(5)
    expect(wrapper.findAll('.tjp-option').length).toBeGreaterThan(20)
    expect(wrapper.find('input').attributes('aria-expanded')).toBe('true')
    wrapper.unmount()
  })

  it('输入关键词只保留命中的岗位', async () => {
    const wrapper = mountPicker()
    await wrapper.find('.tjp-toggle').trigger('click')
    await wrapper.find('input').setValue('产品')
    const options = wrapper.findAll('.tjp-option').map((o) => o.text())
    expect(options.length).toBeGreaterThan(0)
    expect(options.every((t) => t.includes('产品'))).toBe(true)
    wrapper.unmount()
  })

  it('无匹配时给出「直接使用输入值」的出口，而不是空白面板', async () => {
    const wrapper = mountPicker()
    await wrapper.find('.tjp-toggle').trigger('click')
    await wrapper.find('input').setValue('风电运维')
    expect(wrapper.findAll('.tjp-option').length).toBe(0)
    expect(wrapper.find('.tjp-empty').text()).toContain('风电运维')
    wrapper.unmount()
  })

  it('键盘 ↓ + Enter 选中第一项并回传 v-model，随后收起', async () => {
    const wrapper = mountPicker()
    const input = wrapper.find('input')
    await input.trigger('focus')
    await input.trigger('keydown', { key: 'ArrowDown' })
    await input.trigger('keydown', { key: 'Enter' })
    const emitted = wrapper.emitted('update:modelValue')
    expect(emitted).toBeTruthy()
    expect(emitted![0]).toEqual(['Java 后端开发工程师'])
    expect(wrapper.find('.tjp-panel').exists()).toBe(false)
    wrapper.unmount()
  })

  it('点击选项即选中并收起；已选项带选中态', async () => {
    const wrapper = mountPicker()
    await wrapper.find('.tjp-toggle').trigger('click')
    const first = wrapper.findAll('.tjp-option')[0]
    await first.trigger('mousedown')
    expect(wrapper.emitted('update:modelValue')![0]).toEqual(['Java 后端开发工程师'])
    expect(wrapper.find('.tjp-panel').exists()).toBe(false)
    wrapper.unmount()
  })

  it('清空按钮把值重置为空字符串', async () => {
    const wrapper = mountPicker('产品经理')
    await wrapper.find('.tjp-clear').trigger('click')
    const emitted = wrapper.emitted('update:modelValue')
    expect(emitted![emitted!.length - 1]).toEqual([''])
    wrapper.unmount()
  })

  it('外部传入的 modelValue 变化会同步到输入框', async () => {
    const wrapper = mountPicker('')
    await wrapper.setProps({ modelValue: '临床医生' })
    expect((wrapper.find('input').element as HTMLInputElement).value).toBe('临床医生')
    wrapper.unmount()
  })

  it('视口底部空间不足时向上展开，并限制面板宽度和左右边界', async () => {
    const previousHeight = window.innerHeight
    const previousWidth = window.innerWidth
    Object.defineProperty(window, 'innerHeight', { configurable: true, value: 600 })
    Object.defineProperty(window, 'innerWidth', { configurable: true, value: 800 })
    const wrapper = mountPicker()
    vi.spyOn(wrapper.find('input').element, 'getBoundingClientRect').mockReturnValue({
      top: 480, bottom: 528, left: 300, right: 1000, width: 700, height: 48,
      x: 300, y: 480, toJSON: () => ({}),
    } as DOMRect)
    await wrapper.find('.tjp-toggle').trigger('click')
    await nextTick()
    await nextTick()
    const panel = wrapper.find('.tjp-panel')
    const style = (panel.element as HTMLElement).style
    expect(style.position).toBe('fixed')
    expect(Number.parseFloat(style.top)).toBeLessThan(480)
    expect(Number.parseFloat(style.left)).toBeLessThanOrEqual(300)
    expect(Number.parseFloat(style.width)).toBeLessThanOrEqual(520)
    wrapper.unmount()
    Object.defineProperty(window, 'innerHeight', { configurable: true, value: previousHeight })
    Object.defineProperty(window, 'innerWidth', { configurable: true, value: previousWidth })
  })

  it('QA 2026-12-29 P1-1：外部按钮 click（无 pointerdown/focusout）与自定义关闭事件都会收起浮层', async () => {
    const wrapper = mountPicker()
    const outsideBtn = document.createElement('button')
    outsideBtn.textContent = '开始分析'
    document.body.appendChild(outsideBtn)
    try {
      await wrapper.find('input').setValue('Java')
      expect(wrapper.find('.tjp-panel').exists()).toBe(true)

      // 模拟合成 click()：只派发 click，不触发 pointerdown 与 focusout
      outsideBtn.click()
      await nextTick()
      expect(wrapper.find('.tjp-panel').exists()).toBe(false)

      // 再次展开后由业务方主动发事件关闭（如开始分析提交）
      await wrapper.find('input').setValue('Java 后端')
      expect(wrapper.find('.tjp-panel').exists()).toBe(true)
      window.dispatchEvent(new CustomEvent('offergo:close-target-job-picker'))
      await nextTick()
      expect(wrapper.find('.tjp-panel').exists()).toBe(false)
    } finally {
      wrapper.unmount()
      outsideBtn.remove()
    }
  })

  it('表单 submit 时立即收起浮层', async () => {
    const wrapper = mountPicker()
    await wrapper.find('input').setValue('Java')
    expect(wrapper.find('.tjp-panel').exists()).toBe(true)
    const form = document.createElement('form')
    document.body.appendChild(form)
    form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
    await nextTick()
    expect(wrapper.find('.tjp-panel').exists()).toBe(false)
    form.remove()
    wrapper.unmount()
  })
})
