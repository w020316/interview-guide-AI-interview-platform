import { ref } from 'vue'

/** 全局意见反馈弹窗可见状态（页脚、404 页、登录态均可直接唤起） */
export const feedbackDialogVisible = ref(false)

export function openFeedbackDialog(): void {
  feedbackDialogVisible.value = true
}
