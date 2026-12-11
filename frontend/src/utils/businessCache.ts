/**
 * 账号级业务缓存清理。
 *
 * 背景（2026-12-11 全站体验测试 P0-1）：
 * `/resume` 会把「最近一次简历分析结果」写进 sessionStorage，登出时只清了 token，
 * 这个缓存被留了下来。同一浏览器换账号登录后，新账号会直接看到上一个账号的
 * 分析结果（跨账号数据泄露），同时 `/resume/history` 又是空的，两处互相矛盾。
 *
 * 这里集中列出所有「属于当前登录用户」的本地缓存键，登录/登出时统一清空。
 * 只清业务缓存，不动主题、记住用户名、PWA 版本标记等与账号无关的偏好。
 */

/** sessionStorage 中的账号级缓存（简历分析结果、面试带入的简历摘要） */
const SESSION_KEYS = [
  'offergo_last_resume_analysis',
  'interview_prefill_resume',
]

/** 清空当前账号的业务级本地缓存；存储不可用时静默忽略 */
export function clearUserBusinessCache(): void {
  try {
    SESSION_KEYS.forEach((key) => sessionStorage.removeItem(key))
  } catch {
    // 隐私模式 / 存储被禁用：没有缓存可清，忽略
  }
}
