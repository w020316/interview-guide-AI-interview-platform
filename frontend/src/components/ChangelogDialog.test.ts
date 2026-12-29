import { describe, it, expect, beforeEach } from 'vitest'
import { mount } from '@vue/test-utils'
import ChangelogDialog from './ChangelogDialog.vue'
import { CHANGELOG, CURRENT_VERSION } from '../changelog'

const SKIP_KEY = 'interview_guide_skipped_version'
const SEEN_KEY = 'interview_guide_seen_version'

function mountDialog(visible = true) {
  return mount(ChangelogDialog, {
    props: { visible },
    global: {
      stubs: {
        ElDialog: {
          props: ['modelValue'],
          emits: ['update:modelValue', 'close'],
          template: '<div v-if="modelValue" class="fake-dialog"><slot /><slot name="footer" /></div>',
        },
      },
    },
  })
}

describe('ChangelogDialog 新版交互', () => {
  beforeEach(() => {
    localStorage.clear()
    sessionStorage.clear()
  })

  it('展示新版本号、分类统计胶囊与显式历史版本 Tab', () => {
    const w = mountDialog()
    expect(w.find('.cl-version').text()).toBe(`v${CURRENT_VERSION}`)
    expect(w.findAll('.cl-stat-pill').length).toBeGreaterThan(0)
    const tabs = w.findAll('.cl-tab')
    expect(tabs.length).toBe(2)
    expect(tabs[0].attributes('aria-selected')).toBe('true')
    expect(CHANGELOG[1].version.length).toBeGreaterThan(0)
  })

  it('点击历史版本 Tab 展开历史条目并标记选中态', async () => {
    const w = mountDialog()
    await w.findAll('.cl-tab')[1].trigger('click')
    expect(w.findAll('.cl-tab')[1].attributes('aria-selected')).toBe('true')
    expect(w.findAll('.hist-item').length).toBeGreaterThan(0)
    expect(w.text()).toContain(CHANGELOG[1].version)
  })

  it('勾选「不再提醒此版本」后点我知道了：写入跳过键；下次打开自动回显选中态', async () => {
    const w = mountDialog()
    const cb = w.find('.dont-show input')
    await cb.setValue(true)
    expect(w.find('.dont-show').classes()).toContain('is-checked')
    expect(w.find('.dont-state').text()).toBe('已勾选')
    expect(w.find('.dont-feedback').text()).toContain(`v${CURRENT_VERSION}`)

    await w.find('.btn-confirm').trigger('click')
    expect(localStorage.getItem(SKIP_KEY)).toBe(CURRENT_VERSION)
    expect(localStorage.getItem(SEEN_KEY)).toBe(CURRENT_VERSION)
    w.unmount()

    // 再次打开手动弹窗时，勾选框必须如实回显「已勾选」而不是默认 false
    const w2 = mountDialog(false)
    await w2.setProps({ visible: true })
    const input2 = w2.find('.dont-show input').element as HTMLInputElement
    expect(input2.checked).toBe(true)
  })

  it('取消勾选后关闭：清除跳过键', async () => {
    localStorage.setItem(SKIP_KEY, CURRENT_VERSION)
    localStorage.setItem(SEEN_KEY, CURRENT_VERSION)
    const w = mountDialog()
    await w.setProps({ visible: true })
    await w.find('.dont-show input').setValue(false)
    expect(w.find('.dont-feedback').text()).toContain('已取消跳过')
    await w.find('.btn-confirm').trigger('click')
    expect(localStorage.getItem(SKIP_KEY)).toBeNull()
  })
})
