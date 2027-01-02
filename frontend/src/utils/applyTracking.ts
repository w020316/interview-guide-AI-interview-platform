/**
 * 官方申请 → 投递看板自动回填（v2.3.0 · 缺失功能 M06）。
 *
 * <h2>背景</h2>
 * 招聘广场「立即申请」只是打开官方申请页（平台不代投递），此前用户点完之后投递看板
 * 空空如也，需要再手动「新增投递 / 粘贴通知识别」，闭环缺口明显。
 *
 * <h2>行为</h2>
 * 已登录用户点击官方申请入口时（浏览器照常在后台打开官方页面，不阻断跳转）：
 * <ol>
 *   <li>调用 `POST /api/application/draft {jobId}` —— 后端幂等：已有记录直接返回，不重复创建；</li>
 *   <li>若记录仍为「待投递」，再调用 `POST /api/application/{id}/confirm` 推进为「已投递」；</li>
 *   <li>失败静默返回结果对象，由调用方给出轻量提示（不弹错误弹窗打断申请）。</li>
 * </ol>
 * 未登录访客不做任何请求（避免匿名 401），由页面既有登录引导负责。
 */
import api from '../api'
import { isLoggedIn } from '../auth'

export interface ApplyTrackResult {
  /** 是否已进入/更新投递台账 */
  tracked: boolean
  /** 是否由本次点击触发（true = 已记录或已推进状态） */
  changed: boolean
  message: string
}

export async function trackExternalApply(jobId: number | string | null | undefined): Promise<ApplyTrackResult> {
  if (jobId == null || jobId === '') return { tracked: false, changed: false, message: '' }
  if (!isLoggedIn()) return { tracked: false, changed: false, message: '' }
  try {
    const draft = (await api.post('/api/application/draft', { jobId })) as unknown as {
      id?: number
      status?: string
    }
    if (draft?.id == null) {
      return { tracked: false, changed: false, message: '' }
    }
    if (draft.status === 'APPLIED' || draft.status === 'INTERVIEW' || draft.status === 'OFFER') {
      return { tracked: true, changed: false, message: '已在投递看板中' }
    }
    try {
      await api.post(`/api/application/${draft.id}/confirm`)
    } catch {
      // 建档成功但状态推进失败：记录仍在看板（待投递），不阻断用户申请
      return { tracked: true, changed: true, message: '已记入投递看板（待确认投递状态）' }
    }
    return { tracked: true, changed: true, message: '已自动记入投递看板并标记为「已投递」' }
  } catch {
    return { tracked: false, changed: false, message: '' }
  }
}
