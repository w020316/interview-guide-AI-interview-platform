/**
 * 跨组件 UI 事件（无 Pinia 时的轻量通知通道）。
 */

/** 请求立即收起所有「目标岗位」自动补全浮层（开始分析 / 开始面试提交时触发） */
export const CLOSE_TARGET_JOB_PICKER_EVENT = 'offergo:close-target-job-picker'

export function requestCloseTargetJobPicker(): void {
  try {
    if (typeof window !== 'undefined') {
      window.dispatchEvent(new CustomEvent(CLOSE_TARGET_JOB_PICKER_EVENT))
    }
  } catch {
    /* 极端环境（无 window）静默忽略 */
  }
}
