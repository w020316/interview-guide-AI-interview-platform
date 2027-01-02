<template>
  <div class="history-page">
    <WorkspaceLead chapter="面试训练" title="面试记录" scene="voice"
      summary="回看每轮面试的题目、回答和评分，挑一道题再练一次。" />

    <!-- P2-02 / M-02（v2.2.0）：统一历史入口说明与简历历史直达卡片，消除「简历复盘在历史记录里找不到」 -->
    <div class="history-cross-link" role="navigation" aria-label="历史记录分类">
      <div class="hc-left">
        <strong>历史记录分类</strong>
        <span>当前为「模拟面试」记录；简历分析报告与多版本对比在「简历历史」中查看。</span>
      </div>
      <div class="hc-tabs">
        <span class="hc-tab active" aria-current="page">面试记录</span>
        <router-link to="/resume/history" class="hc-tab link">简历分析记录 →</router-link>
      </div>
    </div>

    <!-- 加载骨架 -->
    <div v-if="loading" class="session-list">
      <div v-for="i in 3" :key="i" class="session-card skeleton-card">
        <div class="session-head">
          <div class="session-info">
            <div class="skeleton skeleton-line w-40"></div>
            <div class="skeleton skeleton-line w-60"></div>
          </div>
        </div>
      </div>
    </div>

    <!-- 空状态 -->
    <div v-else-if="loadError" class="empty-state fade-in">
      <div class="empty-icon-wrap is-warn" aria-hidden="true">
        <svg width="22" height="22" viewBox="0 0 24 24" fill="none">
          <path d="M12 9v4 M12 17h.01 M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"
            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
      </div>
      <div class="empty-title">加载失败</div>
      <div class="empty-desc">历史记录加载失败，通常是服务暂时波动，请稍后重试</div>
      <button class="retry-btn" @click="loadHistory">重新加载</button>
    </div>
    <div v-else-if="!sessions.length" class="empty-state fade-in">
      <div class="empty-icon-wrap">
        <svg width="22" height="22" viewBox="0 0 24 24" fill="none">
          <path d="M9 5H7a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2h-2 M9 5a2 2 0 0 0 2 2h2a2 2 0 0 0 2-2 M9 5a2 2 0 0 1 2-2h2a2 2 0 0 1 2 2 M9 12h6 M9 16h4"
            stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
      </div>
      <div class="empty-title">暂无面试记录</div>
      <div class="empty-desc">完成一次模拟面试后，记录会出现在这里</div>
      <BaseButton variant="gradient" @click="$router.push('/interview')">前往面试</BaseButton>
    </div>

    <!-- 会话列表 -->
    <div v-else>
      <!-- 批量管理工具条（v1.105.0，缺失功能清单 #9：会话批量清理与导出） -->
      <div v-if="batchMode" class="batch-bar" role="toolbar" aria-label="批量管理工具条">
        <label class="batch-check all">
          <input type="checkbox" :checked="allSelected" @change="toggleSelectAll" />
          <span>全选</span>
        </label>
        <span class="batch-count">已选 {{ selected.size }} / {{ sessions.length }} 场</span>
        <div class="batch-actions">
          <BaseButton variant="ghost" size="sm" :disabled="!selected.size || exporting" @click="exportSelected">
            {{ exporting ? '导出中…' : '导出所选' }}
          </BaseButton>
          <BaseButton variant="ghost" size="sm" :disabled="!selected.size || batchDeleting" class="batch-del-btn"
            @click="batchDeleteSelected">
            {{ batchDeleting ? '删除中…' : '删除所选' }}
          </BaseButton>
          <BaseButton variant="ghost" size="sm" @click="exitBatchMode">退出批量</BaseButton>
        </div>
      </div>
      <div v-else class="list-toolbar">
        <span class="list-tip">共 {{ sessions.length }} 场面试记录</span>
        <div class="list-toolbar-actions">
          <BaseButton variant="ghost" size="sm" :disabled="exporting" @click="exportAll">
            {{ exporting ? '导出中…' : '导出全部' }}
          </BaseButton>
          <BaseButton variant="ghost" size="sm" @click="enterBatchMode">批量管理</BaseButton>
        </div>
      </div>

      <!-- v2.3.0（Q16）：长期未续答的「进行中」会话提示整理，不再静默地与已完成/已过期记录混排 -->
      <div v-if="staleOngoingIds.length" class="stale-notice" role="status" data-stale-notice>
        <span>有 {{ staleOngoingIds.length }} 场「进行中」的面试已超过 48 小时未续答（最早 {{ staleOngoingMaxDays }} 天前）。你可以点「继续作答」接着练，或勾选后删除不再需要的记录。</span>
        <button type="button" class="stale-action" @click="selectStaleOngoing">选中这些陈旧会话</button>
      </div>

      <div class="session-list" v-auto-animate>
        <div v-for="s in sessions" :key="s.sessionId" class="session-card fade-in-up" :class="{ selected: batchMode && selected.has(s.sessionId) }">
          <label v-if="batchMode" class="batch-check" aria-label="选择这场面试记录">
            <input type="checkbox" :checked="selected.has(s.sessionId)" @change="toggleSelect(s.sessionId)" />
          </label>
          <div class="session-body" style="flex: 1; min-width: 0;">
            <div class="session-head" role="button" tabindex="0"
              @click="batchMode ? toggleSelect(s.sessionId) : toggleSession(s.sessionId)"
              @keydown.enter="batchMode ? toggleSelect(s.sessionId) : toggleSession(s.sessionId)"
              @keydown.space.prevent="batchMode ? toggleSelect(s.sessionId) : toggleSession(s.sessionId)">
              <div class="session-info">
                <div class="session-title">{{ s.jobDescription || '未指定岗位' }}</div>
                <div class="session-meta">
                  <span class="meta-item">
                    <span class="meta-icon" aria-hidden="true">
                      <svg width="13" height="13" viewBox="0 0 24 24" fill="none">
                        <path d="M12 8v4l3 3 M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z"
                          stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                      </svg>
                    </span>
                    {{ fmtDate(s.createdAt) }}
                  </span>
                  <span class="status-badge" :class="statusClass(s.status)">{{ statusText(s.status) }}</span>
                  <!-- v2.2.6（体验审计 P2）：进行中会话展示答题进度，与 /progress「仅统计已结束场次」口径互相印证 -->
                  <span v-if="isResumableSession(s.status) && ongoingProgressText(s.sessionId)" class="ongoing-progress">{{ ongoingProgressText(s.sessionId) }}</span>
                  <span v-if="isStaleOngoing(s)" class="stale-badge" :title="'创建于 ' + fmtDate(s.createdAt) + '，超过 48 小时未续答'">已 {{ staleDays(s) }} 天未续答</span>
                </div>
              </div>
              <div class="session-actions">
                <!-- N1 断点续面：仅「进行中」的会话给「继续作答」——
                     此前这里只有「查看题目 / 复盘报告」，未完成的面试没有回到答题现场的入口 -->
                <BaseButton v-if="isResumableSession(s.status)" variant="gradient" size="sm" @click.stop="resumeInterview(s)">
                  继续作答
                </BaseButton>
                <BaseButton variant="ghost" size="sm" :loading="loadingId === s.sessionId" @click.stop="loadQuestions(s.sessionId)">
                  {{ qMap[s.sessionId] ? '收起' : '查看题目' }}
                </BaseButton>
                <!-- 第三批 A：历史回看复用 ReportPanel（旧会话 eval_detail 为 null 时自动降级） -->
                <BaseButton variant="ghost" size="sm" @click.stop="openReport(s)">复盘报告</BaseButton>
                <!-- G2-b：删除这场面试（连带题目；收藏夹不受影响） -->
                <button class="session-del" type="button" title="删除这场面试记录"
                        aria-label="删除这场面试记录" @click.stop="askDelete(s)">
                  <svg width="15" height="15" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                    <path d="M3 6h18M8 6V4h8v2M19 6l-1 14H6L5 6" stroke="currentColor" stroke-width="2"
                          stroke-linecap="round" stroke-linejoin="round"/>
                  </svg>
                </button>
              </div>
            </div>

            <div v-if="qMap[s.sessionId]" class="question-list">
              <div v-if="!qMap[s.sessionId].length" class="empty-questions">
                该会话暂无题目记录
              </div>
              <div v-for="(q, idx) in qMap[s.sessionId]" :key="q.id" class="question-item">
                <div class="q-index">{{ idx + 1 }}</div>
                <div class="q-content">
                  <div class="q-text">{{ q.question }}</div>
                  <div v-if="q.userAnswer" class="q-answer">
                    <span class="answer-label">我的回答：</span>
                    <span class="answer-text">{{ q.userAnswer }}</span>
                  </div>
                  <div v-else class="q-answer q-answer-empty">
                    <span class="answer-label">未作答</span>
                  </div>
                  <div v-if="q.evaluationScore != null" class="q-score num-display">
                    评分 {{ q.evaluationScore }} 分
                  </div>
                  <button
                    type="button"
                    class="q-fav-btn"
                    :class="{ active: favoritedQIds.has(q.id) }"
                    @click="toggleFavoriteQ(q.id)"
                  >
                    {{ favoritedQIds.has(q.id) ? '★ 已收藏' : '☆ 收藏题目' }}
                  </button>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- 复盘报告弹窗：复用 ReportPanel（同 InterviewView），旧会话自动降级 -->
    <Teleport to="body">
      <Transition name="report-fade">
        <ReportPanel
          v-if="reportOpen"
          :evals="reportEvals"
          :job-title="reportJobTitle"
          :scope-text="reportScopeText"
          :show-history="false"
          @close="reportOpen = false"
          @go-history="reportOpen = false"
        />
      </Transition>
    </Teleport>
  </div>
</template>

<script setup lang="ts">
import WorkspaceLead from '../components/WorkspaceLead.vue'
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import api, { getErrMessage } from '../api'
import {
  filterSessions,
  sessionExportFileName,
  sessionsToJson,
  sessionsToMarkdown,
  type SessionExportItem,
} from '../utils/sessionExport'

const favoritedQIds = ref<Set<number>>(new Set())

async function toggleFavoriteQ(questionId: number) {
  try {
    await api.post('/api/favorite/toggle', { questionId })
    const next = new Set(favoritedQIds.value)
    if (next.has(questionId)) {
      next.delete(questionId)
      ElMessage.success('已取消收藏')
    } else {
      next.add(questionId)
      ElMessage.success('已收藏到题库')
    }
    favoritedQIds.value = next
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '收藏操作失败'))
  }
}
import { BaseButton } from '../components'
import ReportPanel from '../components/ReportPanel.vue'
import { EMPTY } from '../utils/format'
import { isResumableSession } from '../utils/interviewResume'
import type { ReportEvalInput } from '../utils/reportView'
import { asArray } from '../utils/safeData'

const router = useRouter()

interface Session {
  sessionId: string
  jobDescription: string
  status: string
  createdAt: string
}

interface Question {
  id: number
  question: string
  category?: string
  difficulty?: string
  userAnswer?: string
  evaluationScore?: number | null
  /** 第三批 A：维度明细（JSON 文本或对象）。**旧会话为 null** —— 报告据此降级，不补 0 */
  evalDetail?: unknown
}

const sessions = ref<Session[]>([])
const qMap = ref<Record<string, Question[]>>({})
const loadingId = ref('')
const loadError = ref(false)
const loading = ref(false)

// ── 批量管理（v1.105.0，缺失功能清单 #9）──
const batchMode = ref(false)
const selected = ref<Set<string>>(new Set())
const exporting = ref(false)
const batchDeleting = ref(false)

const allSelected = computed(() => sessions.value.length > 0 && selected.value.size === sessions.value.length)

function toggleSelect(sessionId: string) {
  const next = new Set(selected.value)
  if (next.has(sessionId)) next.delete(sessionId)
  else next.add(sessionId)
  selected.value = next
}

function toggleSelectAll() {
  selected.value = allSelected.value ? new Set() : new Set(sessions.value.map((s) => s.sessionId))
}

function enterBatchMode() {
  batchMode.value = true
  selected.value = new Set()
}

/** v2.3.0（Q16）：超过 48 小时未续答的「进行中」会话视为陈旧会话，提示用户整理 */
const STALE_ONGOING_MS = 48 * 60 * 60 * 1000
function isStaleOngoing(s: { status: string; createdAt?: string | null }): boolean {
  if (!isResumableSession(s.status)) return false
  const t = s.createdAt ? new Date(s.createdAt).getTime() : NaN
  return Number.isFinite(t) && Date.now() - t > STALE_ONGOING_MS
}
function staleDays(s: { createdAt?: string | null }): number {
  const t = s.createdAt ? new Date(s.createdAt).getTime() : NaN
  return Number.isFinite(t) ? Math.max(1, Math.floor((Date.now() - t) / 86400000)) : 0
}
const staleOngoingIds = computed(() => sessions.value.filter(isStaleOngoing).map((s) => s.sessionId))
const staleOngoingMaxDays = computed(() => Math.max(0, ...sessions.value.filter(isStaleOngoing).map(staleDays)))
function selectStaleOngoing() {
  batchMode.value = true
  selected.value = new Set(staleOngoingIds.value)
}

function exitBatchMode() {
  batchMode.value = false
  selected.value = new Set()
}

function downloadText(content: string, filename: string, mime: string) {
  const url = URL.createObjectURL(new Blob([content], { type: mime }))
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  a.click()
  URL.revokeObjectURL(url)
}

/** 拉取全量导出数据并按所选过滤后下载；exportAll=true 时不过滤 */
async function exportSessionsFile(exportAll: boolean) {
  exporting.value = true
  try {
    const data = (await api.get('/api/session/export')) as unknown as SessionExportItem[]
    const all = Array.isArray(data) ? data : []
    const chosen = exportAll ? all : filterSessions(all, selected.value)
    if (!chosen.length) {
      ElMessage.warning(exportAll ? '暂无面试记录可导出' : '所选会话没有可导出的数据')
      return
    }
    downloadText(sessionsToJson(chosen), sessionExportFileName('json'), 'application/json;charset=utf-8')
    downloadText(sessionsToMarkdown(chosen), sessionExportFileName('md'), 'text/markdown;charset=utf-8')
    ElMessage.success(`已导出 ${chosen.length} 场会话（JSON + Markdown）`)
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '导出失败，请稍后再试'))
  } finally {
    exporting.value = false
  }
}

function exportAll() {
  exportSessionsFile(true)
}

function exportSelected() {
  exportSessionsFile(false)
}

/**
 * 批量删除所选会话（#9）。文案与单条删除对齐：说明连带题目、收藏夹不受影响。
 */
async function batchDeleteSelected() {
  const ids = Array.from(selected.value)
  if (!ids.length) return
  try {
    await ElMessageBox.confirm(
      `删除后不可恢复：已选 ${ids.length} 场面试的题目、回答与评分都会移除。收藏夹里已收藏的题目不受影响。`,
      `删除 ${ids.length} 场面试记录？`,
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return // 用户取消
  }
  batchDeleting.value = true
  try {
    const res = (await api.post('/api/session/batch-delete', { sessionIds: ids })) as unknown as {
      deletedSessions?: number
      deletedQuestions?: number
    }
    const s = res?.deletedSessions ?? ids.length
    const q = res?.deletedQuestions ?? 0
    ElMessage.success(q > 0 ? `已删除 ${s} 场会话，同时移除 ${q} 道题` : `已删除 ${s} 场会话`)
    selected.value = new Set()
    await loadHistory()
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '批量删除失败，请稍后再试'))
  } finally {
    batchDeleting.value = false
  }
}

// ── 复盘报告（第三批 A）──
const reportOpen = ref(false)
const reportSessionId = ref('')
const reportJobTitle = ref('')
const reportScopeText = ref('')

/** 当前报告会话的作答（仅纳入有评分的题；维度明细原样透传给 ReportPanel 判定降级） */
const reportEvals = computed<ReportEvalInput[]>(() => {
  const list = qMap.value[reportSessionId.value] || []
  return list
    .filter((q) => q.evaluationScore != null)
    .map((q) => ({
      question: q.question,
      category: q.category,
      overallScore: q.evaluationScore ?? null,
      evalDetail: q.evalDetail ?? null,
    }))
})

/** 打开复盘报告：先确保题目已加载，再交给 ReportPanel */
async function openReport(s: Session) {
  if (!qMap.value[s.sessionId]) {
    loadingId.value = s.sessionId
    try {
      const data = (await api.get(`/api/session/${s.sessionId}/questions`)) as unknown as Question[]
      qMap.value = { ...qMap.value, [s.sessionId]: asArray<Question>(data) }
    } catch (e: unknown) {
      ElMessage.error(getErrMessage(e, '加载题目失败'))
      return
    } finally {
      loadingId.value = ''
    }
  }
  const list = qMap.value[s.sessionId] || []
  const answered = list.filter((q) => q.evaluationScore != null)
  if (!answered.length) {
    ElMessageBox.confirm('该会话暂无评分记录，是否回到答题现场继续完成这场面试？', '暂无复盘记录', {
      confirmButtonText: '继续这场面试',
      cancelButtonText: '取消',
      type: 'info',
    }).then(() => {
      router.push({ path: '/interview', query: { resume: s.sessionId } })
    }).catch(() => {})
    return
  }
  reportJobTitle.value = s.jobDescription || ''
  reportScopeText.value = `本场共 ${list.length} 题 · 已作答 ${answered.length} · 历史回看`
  reportSessionId.value = s.sessionId
  reportOpen.value = true
}

onMounted(() => loadHistory())

/**
 * 删除一场面试记录（G2-b）。
 *
 * <p>文案里明写「收藏夹里的题目不受影响」：后端刻意不删 `favorite_question`
 * （那是题目快照，语义上不属于会话），但用户不一定知道，所以要在确认框里说清楚——
 * **不解释的"安全"会被当成"删漏了"**。
 */
async function askDelete(s: Session) {
  try {
    await ElMessageBox.confirm(
      '删除后不可恢复：这场面试的题目、你的回答与评分都会移除。收藏夹里已收藏的题目不受影响。',
      '删除这场面试记录？',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return // 用户取消
  }
  try {
    const res = (await api.delete(`/api/session/${s.sessionId}`)) as unknown as { deletedQuestions?: number }
    const n = res?.deletedQuestions ?? 0
    ElMessage.success(n > 0 ? `已删除，同时移除 ${n} 道题` : '已删除')
    await loadHistory()
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '删除失败，请稍后再试'))
  }
}

async function loadHistory() {
  loading.value = true
  try {
    // userId 由后端从 token 提取，前端不传
    const data = await api.get('/api/session/list') as unknown as Session[]
    sessions.value = asArray<Session>(data)
    // v2.2.6（体验审计 P2）：「进行中」会话补展示已答/已评分题数——
    // 此前进行中记录只有状态角标，用户看不出"答了 90 分却不在 /progress 里"是口径问题还是丢数据。
    void fillOngoingProgress()
  } catch (e: unknown) {
    loadError.value = true
    ElMessage.error(getErrMessage(e, '加载历史失败'))
  } finally { loading.value = false }
}

/** 进行中会话的答题进度（懒加载，量少：只有 ONGOING/IN_PROGRESS 状态才发请求） */
const ongoingProgress = ref<Record<string, { answered: number; scored: number; total: number }>>({})

async function fillOngoingProgress() {
  const ongoing = sessions.value.filter((s) => isResumableSession(s.status))
  if (!ongoing.length) return
  await Promise.all(ongoing.map(async (s) => {
    try {
      const qs = await api.get(`/api/session/${s.sessionId}/questions`) as unknown as Question[]
      const list = asArray<Question>(qs)
      ongoingProgress.value = {
        ...ongoingProgress.value,
        [s.sessionId]: {
          answered: list.filter((q) => (q.userAnswer || '').trim()).length,
          scored: list.filter((q) => q.evaluationScore != null).length,
          total: list.length,
        },
      }
    } catch {
      // 进度补齐是增强信息，失败不影响列表展示
    }
  }))
}

function ongoingProgressText(sessionId: string): string {
  const p = ongoingProgress.value[sessionId]
  if (!p) return ''
  if (!p.total) return '尚未出题'
  return `已答 ${p.answered}/${p.total} 题 · 已评分 ${p.scored} 题`
}

async function loadQuestions(sessionId: string) {
  // 若已展开，点击则收起
  if (qMap.value[sessionId]) {
    delete qMap.value[sessionId]
    qMap.value = { ...qMap.value }
    return
  }
  loadingId.value = sessionId
  try {
    const data = await api.get(`/api/session/${sessionId}/questions`) as unknown as Question[]
    qMap.value = { ...qMap.value, [sessionId]: asArray<Question>(data) }
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '加载题目失败'))
  } finally { loadingId.value = '' }
}

function toggleSession(sessionId: string) {
  if (qMap.value[sessionId]) {
    delete qMap.value[sessionId]
    qMap.value = { ...qMap.value }
  } else {
    loadQuestions(sessionId)
  }
}

function fmtDate(dt: string) {
  if (!dt) return EMPTY
  const d = new Date(dt)
  if (isNaN(d.getTime())) return EMPTY
  return d.toLocaleString('zh-CN', { hour12: false })
}

/** N1 断点续面：跳到面试页并从该会话的断点继续（InterviewView 读 ?sessionId= 后自动定位到第一道未作答的题） */
function resumeInterview(s: Session) {
  router.push({ path: '/interview', query: { sessionId: s.sessionId } })
}

function statusClass(status: string) {
  if (!status) return ''
  if (status === 'FINISHED' || status === 'COMPLETED') return 'status-success'
  if (status === 'IN_PROGRESS' || status === 'ACTIVE' || status === 'ONGOING') return 'status-info'
  if (status === 'FAILED' || status === 'GENERATION_FAILED') return 'status-error'
  return 'status-default'
}

function statusText(status: string) {
  if (!status) return '未知'
  const map: Record<string, string> = {
    FINISHED: '已完成',
    COMPLETED: '已完成',
    IN_PROGRESS: '进行中',
    ACTIVE: '进行中',
    ONGOING: '进行中', // U3：ONGOING 此前回显英文原文，与全中文界面不一致
    EXPIRED: '已过期',
    CANCELLED: '已取消',
    FAILED: '生成失败',
    GENERATION_FAILED: '生成失败',
  }
  return map[status] || status
}
</script>

<style scoped>

/* P2-02：历史记录分类切换条 */
.history-cross-link { display:flex; justify-content:space-between; align-items:center; gap:14px; flex-wrap:wrap; margin:14px 0 20px; padding:12px 16px; border:1px solid var(--c-border); border-radius:var(--radius-md); background:var(--c-surface); }
.hc-left { display:flex; flex-direction:column; gap:4px; color:var(--c-text); font-size:14px; }
.hc-left span { font-size:12px; color:var(--c-text-secondary); }
.hc-tabs { display:flex; gap:8px; align-items:center; }
.hc-tab { padding:6px 12px; border-radius:var(--radius-md); font-size:13px; text-decoration:none; color:var(--c-text-secondary); }
.hc-tab.active { background:var(--brand-primary-50); color:var(--brand-primary); font-weight:600; }
.hc-tab.link { border:1px solid var(--c-border); background:var(--c-bg-alt); color:var(--brand-primary); font-weight:600; }

.history-page {
  max-width: 900px;
  margin: 0 auto;
}

/* ── 空状态 ── */
.empty-state {
  text-align: center;
  padding: 64px 24px;
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-sm);
}

.empty-title {
  font-size: 18px;
  font-weight: 600;
  color: var(--c-text);
  margin-bottom: 6px;
}

.empty-desc {
  font-size: 14px;
  color: var(--c-text-tertiary);
  margin-bottom: 24px;
}

/* ── 会话列表 ── */
.session-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

/* ── 批量管理（v1.105.0 #9）── */
.list-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.list-tip {
  font-size: 13px;
  color: var(--c-text-tertiary);
}

.list-toolbar-actions {
  display: flex;
  gap: 8px;
}

.batch-bar {
  display: flex;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
  padding: 10px 16px;
  margin-bottom: 12px;
  background: var(--brand-primary-light);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-md);
}

.batch-check {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
  cursor: pointer;
  font-size: 13px;
  color: var(--c-text-secondary);
}

.batch-check input {
  width: 15px;
  height: 15px;
  accent-color: var(--brand-primary);
  cursor: pointer;
}

.batch-count {
  font-size: 13px;
  color: var(--c-text-tertiary);
}

.batch-actions {
  display: flex;
  gap: 8px;
  margin-left: auto;
}

.batch-del-btn {
  color: var(--c-danger);
}

.session-card.selected {
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 1px var(--brand-primary);
}

/* 批量模式下卡片改为「勾选框 + 卡片体」横排 */
.session-card {
  display: flex;
  align-items: stretch;
}

.session-card > .batch-check {
  padding: 0 4px 0 16px;
}

.session-card {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-sm);
  overflow: hidden;
  transition: box-shadow var(--transition-fast);
}

.session-card:hover {
  box-shadow: var(--shadow-md);
}

.session-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 18px 24px;
  cursor: pointer;
  transition: background var(--transition-fast);
}

.session-head:hover {
  background: var(--c-bg-alt);
}

.session-head:focus-visible {
  outline: 2px solid var(--brand-primary);
  outline-offset: -2px;
}

/* ── 加载骨架 ── */
.skeleton-card {
  cursor: default;
}

.skeleton-card .session-head {
  cursor: default;
}

.skeleton-card .session-head:hover {
  background: transparent;
}

.skeleton {
  background: linear-gradient(90deg, var(--c-bg-alt) 25%, var(--c-border-light) 37%, var(--c-bg-alt) 63%);
  background-size: 400% 100%;
  animation: skeleton-loading 1.4s ease infinite;
  border-radius: var(--radius-sm);
}

@keyframes skeleton-loading {
  0% { background-position: 100% 50%; }
  100% { background-position: 0 50%; }
}

.skeleton-line {
  height: 14px;
  margin-bottom: 8px;
}

.skeleton-line.w-40 { width: 40%; }
.skeleton-line.w-60 { width: 60%; }

.skeleton-line:last-child {
  margin-bottom: 0;
}

.session-info {
  flex: 1;
  min-width: 0;
}

/* 会话卡右侧操作区：查看题目 + 复盘报告 */
.session-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

/* G2-b：删除按钮。图标按钮与「查看题目/复盘报告」这些文字按钮并排，
   用 30×30 的方形点击区保证触控目标，hover 才显红，避免常态抢眼。 */
.session-del {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  padding: 0;
  border: none;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--c-text-tertiary);
  cursor: pointer;
  transition: color var(--transition-fast), background var(--transition-fast);
}

.session-del:hover {
  color: var(--c-danger);
  background: var(--c-danger-light);
}

.session-del:focus-visible {
  outline: 2px solid var(--brand-primary);
  outline-offset: 2px;
}

.session-title {
  font-family: var(--font-title);
  font-size: 15px;
  font-weight: 600;
  color: var(--c-text);
  margin-bottom: 6px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.session-meta {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.meta-item {
  font-size: 13px;
  color: var(--c-text-tertiary);
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.meta-icon {
  font-size: 12px;
}

.status-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 10px;
  font-size: 12px;
  font-weight: 500;
  border-radius: var(--radius-full);
}

.status-success {
  background: rgba(16, 185, 129, 0.1);
  color: var(--c-success);
}

.status-info {
  background: rgba(59, 130, 246, 0.1);
  color: var(--c-info);
}

.status-error {
  background: var(--c-danger-light);
  color: var(--c-danger);
}

.status-default {
  background: var(--c-bg-alt);
  color: var(--c-text-secondary);
}

/* v2.2.6：进行中会话的答题进度小字（紧随状态角标） */
.ongoing-progress {
  font-size: 12px;
  color: var(--c-text-tertiary);
}

/* ── 题目列表 ── */
.question-list {
  padding: 0 24px 20px;
  border-top: 1px solid var(--c-border-light);
  padding-top: 16px;
  margin-top: 0;
  background: var(--c-bg);
}

.empty-questions {
  text-align: center;
  font-size: 13px;
  color: var(--c-text-tertiary);
  padding: 24px 0;
}

.question-item {
  display: flex;
  gap: 14px;
  padding: 16px 0;
  border-bottom: 1px dashed var(--c-border-light);
}

.question-item:last-child {
  border-bottom: none;
}

.q-index {
  flex-shrink: 0;
  width: 28px;
  height: 28px;
  background: var(--brand-primary-light);
  color: var(--brand-primary);
  border-radius: 50%;
  font-size: 13px;
  font-weight: 600;
  display: flex;
  align-items: center;
  justify-content: center;
}

.q-content {
  flex: 1;
  min-width: 0;
}

.q-text {
  font-size: 14px;
  font-weight: 500;
  color: var(--c-text);
  line-height: 1.6;
  margin-bottom: 6px;
}

.q-answer {
  font-size: 13px;
  line-height: 1.6;
  color: var(--c-text-secondary);
  margin-bottom: 6px;
}

.q-answer-empty {
  color: var(--c-text-tertiary);
  font-style: italic;
}

.answer-label {
  font-weight: 500;
  color: var(--c-text);
}

.q-score {
  display: inline-block;
  font-size: 13px;
  font-weight: 600;
  padding: 2px 10px;
  color: var(--c-accent);
  background: var(--c-accent-soft);
  border: 1px solid var(--c-accent-line);
  border-radius: var(--radius-full);
}

.q-fav-btn {
  display: inline-flex;
  align-items: center;
  margin-left: 8px;
  padding: 2px 10px;
  font-size: 12px;
  color: var(--c-text-secondary);
  background: transparent;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-full);
  cursor: pointer;
}
.q-fav-btn:hover,
.q-fav-btn.active {
  color: var(--c-accent);
  border-color: var(--c-accent-line);
  background: var(--c-accent-soft);
}

/* ── 按钮（已迁移至 BaseButton，保留响应式） ── */

/* ── 响应式 ── */
@media (max-width: 640px) {
  .session-head {
    padding: 16px;
    flex-direction: column;
    align-items: flex-start;
    gap: 12px;
  }
  .question-list {
    padding: 16px;
  }
  .session-title {
    white-space: normal;
  }
}

.retry-btn { padding: 8px 20px; border: 1px solid var(--c-accent); background: transparent; color: var(--c-accent); border-radius: var(--radius-md); cursor: pointer; font-size: 14px; transition: color 0.2s, background-color 0.2s, border-color 0.2s, box-shadow 0.2s, transform 0.2s, opacity 0.2s; }
.retry-btn:hover { background: var(--c-accent-soft); }

/* v2.3.0（Q16）：陈旧「进行中」会话提示条与徽标 */
.stale-notice {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  margin: 0 0 12px;
  padding: 10px 12px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--c-text-secondary);
  background: var(--c-warning-light);
  border: 1px solid var(--c-warning-border);
  border-radius: var(--radius-md);
}
.stale-action {
  padding: 4px 10px;
  font: inherit;
  font-size: 12px;
  color: var(--brand-primary);
  background: var(--c-surface);
  border: 1px solid var(--brand-primary);
  border-radius: var(--radius-sm);
  cursor: pointer;
  min-height: 30px;
}
.stale-badge {
  display: inline-block;
  padding: 0 6px;
  font-size: 11px;
  line-height: 1.7;
  color: var(--c-warning);
  background: var(--c-warning-light);
  border-radius: var(--radius-full);
}
</style>
