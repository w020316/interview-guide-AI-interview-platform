/**
 * 工具结果历史（v2.2.6，体验审计缺失功能 M05/M06）。
 *
 * <p>此前 JD 拆解 / 差距诊断 / 求职信生成 / 谈薪助手都是「一次性」AI 调用，
 * 结果离开页面即丢失。现在 AI 调用成功后由前端显式保存到 `/api/tool-history`，
 * 各页面提供历史面板：回看结果、复用输入、删除。
 *
 * <p>保存策略：
 * <ul>
 *   <li>只在拿到「确认有效」的结果后保存（空壳 JSON / 失败不入库，与页面渲染口径一致）；</li>
 *   <li>未登录用户直接跳过（接口本就要 JWT，提前拦截避免 401 噪音）；</li>
 *   <li>保存失败静默——历史留存是增强能力，不能因为它打扰刚拿到结果的用户。</li>
 * </ul>
 */
import { ref, type Ref } from 'vue'
import api from '../api'
import { isLoggedIn } from '../auth'

export type ToolKind = 'JD_ANALYZE' | 'GAP' | 'LETTER' | 'SALARY'

export interface ToolHistoryItem {
  id: number
  tool: ToolKind
  title: string
  payload: string | null
  result: string | null
  createdAt: string
}

/** 保存一条历史；失败静默返回 null（不打扰用户） */
export async function saveToolHistory(
  tool: ToolKind,
  title: string,
  result: string,
  payload?: string,
): Promise<void> {
  if (!isLoggedIn()) return
  try {
    await api.post('/api/tool-history', { tool, title, result, payload })
  } catch {
    // 历史保存失败不影响主流程：结果已经在页面上，用户可手动重试
  }
}

/**
 * 某一工具的历史列表状态。
 *
 * @param tool 当前工具类型（可传 ref/computed：页内按 tab 切换工具时列表跟随刷新）
 */
export function useToolHistory(tool: Ref<ToolKind> | (() => ToolKind)) {
  const items = ref<ToolHistoryItem[]>([])
  const loading = ref(false)
  const error = ref('')

  function toolNow(): ToolKind {
    return typeof tool === 'function' ? tool() : tool.value
  }

  async function load(): Promise<void> {
    if (!isLoggedIn()) return
    loading.value = true
    error.value = ''
    try {
      const list = (await api.get(`/api/tool-history?tool=${toolNow()}`)) as unknown as ToolHistoryItem[]
      items.value = Array.isArray(list) ? list : []
    } catch {
      error.value = '历史记录加载失败（可能是服务暂时波动）'
    } finally {
      loading.value = false
    }
  }

  async function remove(id: number): Promise<void> {
    await api.delete(`/api/tool-history/${id}`)
    items.value = items.value.filter((i) => i.id !== id)
  }

  return { items, loading, error, load, remove }
}
