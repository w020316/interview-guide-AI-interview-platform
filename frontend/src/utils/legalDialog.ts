import { ref } from 'vue'

/**
 * 全站共享的「法务/帮助弹窗」状态（体验测试 2027-01-01 · 问题8）。
 *
 * <p><b>要解决的问题</b>：此前 openLegalDialog 是 App.vue 的私有函数，登录页注册表单的
 * 「我已阅读并同意《用户协议》和《隐私政策》」是纯文本，无法点开协议内容；
 * 提取成模块级单例后，任意视图（登录页、注册页、页脚）都能用同一个入口打开
 * 同一个 LegalDialog，行为与样式完全一致。
 */
export type LegalDocType = 'terms' | 'privacy' | 'faq' | 'about'

export const legalDialogVisible = ref(false)
export const legalDialogType = ref<LegalDocType>('terms')

/** 打开法务/帮助弹窗；type='feedback' 时转投意见反馈（与页脚行为一致） */
export function openLegalDialog(type: LegalDocType | 'feedback'): void {
  if (type === 'feedback') {
    // 延迟引入避免初始化顺序问题（feedbackDialog 不依赖本模块）
    void import('./feedbackDialog').then((m) => m.openFeedbackDialog())
    return
  }
  legalDialogType.value = type
  legalDialogVisible.value = true
}
