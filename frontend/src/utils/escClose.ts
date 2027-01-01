import { watch, onBeforeUnmount, type Ref } from 'vue'

/**
 * 自定义弹窗（modal-mask 手写遮罩）的 Esc 关闭（体验测试 2027-01-01 · 问题4）。
 *
 * <p><b>要解决的问题</b>：全站有多个手写 `.modal-mask` 弹窗（投递通知识别、表格导入、
 * 日历事件、收藏对比、知识库编辑等），此前只支持点 × / 遮罩关闭，按 Esc 无效；
 * 与 el-dialog（LegalDialog 等）的键盘行为不一致。
 *
 * <p>用法：`useEscClose(visibleRef, () => { visibleRef.value = false })`。
 * 仅在弹窗打开期间挂全局 keydown 监听，关闭/卸载时移除；不干预其它按键。
 */
export function useEscClose(visible: Ref<boolean>, close: () => void): void {
  const handler = (e: KeyboardEvent): void => {
    if (e.key !== 'Escape') return
    if (!visible.value) return
    e.stopPropagation()
    close()
  }
  watch(visible, (open) => {
    if (open) document.addEventListener('keydown', handler, true)
    else document.removeEventListener('keydown', handler, true)
  }, { immediate: true })
  onBeforeUnmount(() => {
    document.removeEventListener('keydown', handler, true)
  })
}
