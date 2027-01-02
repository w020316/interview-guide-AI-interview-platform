/**
 * 表单草稿保护（v2.3.0 · 缺失功能 M03「草稿队列」）。
 *
 * <h2>要解决的问题</h2>
 * 后端降级 / 429 / 冷启动期间，用户填了一半的长文本（反馈内容、投递备注等）如果因提交失败
 * 或误关页面丢失，损失感最强。这里提供最小可用的草稿保护：
 * <ul>
 *   <li>输入即自动暂存到 localStorage（带作用域与用户隔离，上限 20k 字符防撑爆配额）；</li>
 *   <li>重新进入页面时由调用方按需恢复；</li>
 *   <li>提交成功后由调用方清除；</li>
 *   <li>读写失败一律静默（隐私模式 / 配额满不应阻断输入）。</li>
 * </ul>
 */
const PREFIX = 'offergo:draft:'
const MAX_LEN = 20_000

export function draftKey(scope: string, owner?: string | null): string {
  const who = (owner || 'anon').replace(/[^\w\u4e00-\u9fa5-]/g, '').slice(0, 32) || 'anon'
  return `${PREFIX}${scope}:${who}`
}

export function saveDraft(key: string, value: string): void {
  try {
    const v = String(value ?? '')
    if (!v.trim()) {
      localStorage.removeItem(key)
      return
    }
    localStorage.setItem(key, v.slice(0, MAX_LEN))
  } catch {
    /* 存储不可用：静默降级，不打断输入 */
  }
}

export function loadDraft(key: string): string {
  try {
    return localStorage.getItem(key) || ''
  } catch {
    return ''
  }
}

export function clearDraft(key: string): void {
  try {
    localStorage.removeItem(key)
  } catch {
    /* ignore */
  }
}
