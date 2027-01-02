import { describe, it, expect } from 'vitest'
import { mount, type VueWrapper } from '@vue/test-utils'
import ResumePdfDialog from './ResumePdfDialog.vue'

function mountDialog(visible = true, busy = false): VueWrapper {
  return mount(ResumePdfDialog, {
    props: { visible, busy },
    global: {
      stubs: {
        'el-dialog': {
          props: ['modelValue'],
          template: '<div v-if="modelValue" class="dialog-stub"><slot /><slot name="footer" /></div>',
        },
      },
    },
  })
}

describe('ResumePdfDialog（M03 服务端导出选项）', () => {
  it('未打开时不渲染内容', () => {
    expect(mountDialog(false).find('.dialog-stub').exists()).toBe(false)
  })

  it('默认选项为 A4 / 标准边距 / 标准字号，并展示服务端文字层 PDF 说明', () => {
    const wrapper = mountDialog()
    const text = wrapper.text()
    expect(text).toContain('带文字层')
    expect(text).toContain('自动续页')
    const selects = wrapper.findAll('select')
    expect(selects.map((s) => (s.element as HTMLSelectElement).value)).toEqual(['A4', 'normal', 'normal'])
    expect((wrapper.find('select[aria-label="纸张大小"]').element as HTMLSelectElement).selectedOptions[0].text).toContain('210')
  })

  it('改动选项后点「生成并下载」按所选参数 confirm', async () => {
    const wrapper = mountDialog()
    await wrapper.find('select[aria-label="纸张大小"]').setValue('LETTER')
    await wrapper.find('select[aria-label="页边距"]').setValue('compact')
    await wrapper.find('select[aria-label="字号"]').setValue('large')
    const btn = wrapper.findAll('button').find((b) => b.text().includes('生成并下载'))!
    await btn.trigger('click')

    expect(wrapper.emitted('confirm')?.[0]?.[0]).toEqual({
      pageSize: 'LETTER',
      margin: 'compact',
      fontScale: 'large',
    })
  })

  it('空简历（Q20/C07）：弹窗内展示内联引导并禁用「生成并下载」', async () => {
    const wrapper = mountDialog()
    expect(wrapper.find('[data-pdf-empty-hint]').exists()).toBe(false)
    await wrapper.setProps({ empty: true })
    expect(wrapper.find('[data-pdf-empty-hint]').text()).toContain('简历还是空的')
    const btn = wrapper.findAll('button').find((b) => b.text().includes('生成并下载'))!
    expect(btn.attributes('disabled')).toBeDefined()
    await btn.trigger('click')
    expect(wrapper.emitted('confirm')).toBeUndefined()
  })

  it('生成中：按钮禁用并显示「正在生成…」，取消也禁用', () => {
    const wrapper = mountDialog(true, true)
    const buttons = wrapper.findAll('button')
    expect(buttons.find((b) => b.text().includes('正在生成'))?.attributes('disabled')).toBeDefined()
    expect(buttons.find((b) => b.text() === '取消')?.attributes('disabled')).toBeDefined()
  })

  it('关闭后重新打开会重置为默认选项', async () => {
    const wrapper = mountDialog()
    await wrapper.find('select[aria-label="纸张大小"]').setValue('LETTER')
    await wrapper.setProps({ visible: false })
    await wrapper.setProps({ visible: true })
    expect((wrapper.find('select[aria-label="纸张大小"]').element as HTMLSelectElement).value).toBe('A4')
  })

  it('取消 / 关闭按钮 emit update:visible=false', async () => {
    const wrapper = mountDialog()
    const cancel = wrapper.findAll('button').find((b) => b.text() === '取消')!
    await cancel.trigger('click')
    expect(wrapper.emitted('update:visible')?.[0]).toEqual([false])
  })
})
