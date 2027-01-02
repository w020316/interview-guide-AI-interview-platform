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

/** sessionStorage 中的账号级缓存（简历分析结果、面试带入的简历摘要、个人中心统计 SWR 缓存） */
const SESSION_KEYS = [
  'offergo_last_resume_analysis',
  'interview_prefill_resume',
  'offergo_profile_stats_cache',
]

/**
 * 模块级内存缓存的清理回调（v1.91.4）。
 *
 * <p><b>为什么需要注册表</b>：上面的 SESSION_KEYS 只能覆盖 sessionStorage。
 * 项目里还有一批**模块级单例**状态（`utils/aiTasks.ts` 的任务中心列表，
 * 以及将来可能出现的「未提交内容草稿」），它们活在 JS 内存里，
 * `clearUserBusinessCache()` 根本看不见 —— SPA 内换账号（不关标签页）时，
 * 新账号会直接看到上一个账号的任务/草稿。这正是 P0-1 的同一个故障形态，
 * 只是从 storage 搬进了内存。
 *
 * <p><b>为什么用注册表而不是在这里逐个 import</b>：反向依赖会让本模块
 * 依赖一堆业务模块，且新增一个内存缓存时极易漏掉这一步。注册表把
 * 「我要在登出时被清」的责任放回各模块自己声明。
 */
const clearers = new Set<() => void>()

/** 注册一个「登出/换账号时必须清空」的内存缓存清理器（重复注册同一函数只生效一次） */
export function registerUserCacheClear(fn: () => void): void {
  clearers.add(fn)
}

/** 清空当前账号的业务级本地缓存；存储不可用时静默忽略 */
export function clearUserBusinessCache(): void {
  try {
    SESSION_KEYS.forEach((key) => sessionStorage.removeItem(key))
  } catch {
    // 隐私模式 / 存储被禁用：没有缓存可清，忽略
  }
  // 逐个 try/catch：一个清理器抛错不能让后面的全部跳过 ——
  // 「登出只清了一半」比完全不清更难排查（用户会看到部分数据还在）。
  clearers.forEach((fn) => {
    try {
      fn()
    } catch {
      /* 单个清理器失败不阻断其它 */
    }
  })
}
