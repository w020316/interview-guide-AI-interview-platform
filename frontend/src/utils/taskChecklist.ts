/**
 * 首页「今日任务」勾选工具（v2.2.8，体验审计缺失功能 M07）
 *
 * <p>勾选状态从「仅 localStorage」升级为「账号级同步」：
 * - 登录用户：读写 `/api/todo/checklist`，同一账号跨设备可见；
 * - 未登录 / 同步失败：回落到本机缓存，保证勾选不丢。
 *
 * <p>本文件只放纯函数（解析 / 合并 / 切换），便于单测覆盖边界；
 * 网络调用与乐观更新留在 `WorkspaceHome.vue`。
 */

/** 本机缓存的 key 前缀（历史上已用 `offergo:daily:`，保持兼容以便迁移旧勾选） */
export function checklistStorageKey(username: string): string {
  return 'offergo:daily:' + (username || 'guest')
}

/** 规范化服务端返回的 keys：只保留非空字符串、去重、保持顺序 */
export function normalizeServerKeys(raw: unknown): string[] {
  if (!Array.isArray(raw)) return []
  const out: string[] = []
  const seen = new Set<string>()
  for (const item of raw) {
    if (typeof item !== 'string') continue
    const key = item.trim()
    if (!key || seen.has(key)) continue
    seen.add(key)
    out.push(key)
  }
  return out
}

/**
 * 解析本机缓存快照：只有日期匹配当天的 keys 才算数（跨天自动清空）。
 */
export function parseLocalChecklist(raw: string | null | undefined, date: string): string[] {
  if (!raw) return []
  try {
    const parsed = JSON.parse(raw) as { date?: unknown; keys?: unknown } | null
    if (!parsed || parsed.date !== date) return []
    return normalizeServerKeys(parsed.keys)
  } catch {
    return []
  }
}

/** 生成本机缓存文件内容 */
export function serializeLocalChecklist(date: string, keys: string[]): string {
  return JSON.stringify({ date, keys: normalizeServerKeys(keys) })
}

/**
 * 合并服务端与旧本机缓存的勾选：
 * - 服务端 keys 在前（权威顺序），本机独有的键追加在后；
 * - `migrated` 是「本机有、服务端没有」的键，调用方应补写到服务端完成迁移。
 */
export function mergeChecklistKeys(
  serverKeys: unknown,
  localKeys: string[],
): { keys: string[]; migrated: string[] } {
  const server = normalizeServerKeys(serverKeys)
  const serverSet = new Set(server)
  const local = normalizeServerKeys(localKeys)
  const migrated = local.filter((k) => !serverSet.has(k))
  return { keys: [...server, ...migrated], migrated }
}

/** 勾选 / 取消勾选后的新数组（不修改入参；幂等） */
export function toggleChecklistKey(keys: string[], key: string, done: boolean): string[] {
  const current = normalizeServerKeys(keys)
  if (done) {
    return current.includes(key) ? current : [...current, key]
  }
  return current.filter((k) => k !== key)
}
