<template>
  <div class="workspace-home">
    <section class="summit" aria-labelledby="welcome">
      <img src="../assets/summit.webp" alt="" fetchpriority="high" width="2400" height="640">
      <div class="welcome">
        <h1 id="welcome"><span class="greet-prefix">{{ greeting }}，</span><span class="welcome-name" :title="username">{{ username }}</span><svg viewBox="0 0 44 42" aria-hidden="true">
          <path d="M7 19 10 4M18 23 32 9M23 34l16-5" fill="none" stroke="var(--sun)" stroke-width="5" stroke-linecap="round"/>
        </svg></h1>
        <p>每一次认真准备，都让你离理想的 Offer 更近一步。</p>
        <div class="hero-actions">
          <RouterLink to="/interview" class="start">
            <svg viewBox="0 0 24 24"><path d="M9 6a3 3 0 0 1 6 0v6a3 3 0 0 1-6 0zM5 11a7 7 0 0 0 14 0m-7 7v3m-3 0h6"/></svg>
            开始模拟面试
          </RouterLink>
          <RouterLink to="/resume"><svg viewBox="0 0 24 24"><path :d="ICONS.resume"/></svg>分析简历</RouterLink>
        </div>
      </div>
    </section>

    <section class="launchpad">
      <header><h2>快捷入口</h2></header>
      <div class="shortcuts">
        <RouterLink v-for="item in shortcuts" :key="item.name" :to="'/' + item.name" :class="item.name">
          <DeskIcon :name="item.name" />
          <span><b>{{ item.title }}</b><small>{{ item.detail }}</small></span>
          <svg class="diagonal" viewBox="0 0 24 24"><path d="M6 18 18 6M6 6h12v12"/></svg>
        </RouterLink>
      </div>
    </section>

    <div class="desk-grid">
      <section class="desk-card plan">
        <header>
          <h2>今日任务 <small v-if="!todoLoading && !todoError" aria-live="polite">{{ hasServerTasks ? '待办提醒' : '推荐准备清单' }} · {{ checklistLabel }} {{ doneCount }} / {{ plan.length }}</small></h2>
          <RouterLink to="/history">面试记录 <svg viewBox="0 0 24 24"><path d="m9 6 6 6-6 6"/></svg></RouterLink>
        </header>
        <p v-if="todoLoading" role="status">正在整理任务…</p>
        <p v-else-if="todoError" role="alert">{{ todoError }} <button @click="loadTodo">重试</button></p>
        <template v-else>
          <p v-if="todo.failures.length">部分任务未同步 <button @click="loadTodo">重试</button></p>
          <!-- v2.2.8（M07）：勾选已升级为账号级同步（跨设备保留）；仍如实说明「不代表平台已记录完成」 -->
          <p class="plan-note">{{ checklistNote }}</p>
          <p v-if="syncNote" class="plan-sync" role="status">{{ syncNote }}</p>
          <div v-for="task in plan" :key="task.key" class="step" :class="{ checked: completed.includes(task.key) }">
            <button type="button" role="checkbox" :aria-checked="completed.includes(task.key)" :aria-label="task.title + (completed.includes(task.key) ? '，取消勾选' : '，标记为已完成')" @click="toggle(task.key)">
              <svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="10"/><path v-if="completed.includes(task.key)" d="m7 12 3 3 7-7"/></svg>
            </button>
            <RouterLink :to="task.to">
              <span>{{ task.title }}</span><small>{{ task.description }}</small>
              <svg viewBox="0 0 24 24"><path d="m9 6 6 6-6 6"/></svg>
            </RouterLink>
          </div>
        </template>
      </section>
      <PracticeWeek :now="now" />
    </div>

    <div v-if="authState.token" class="desk-grid">
      <section class="desk-card">
        <header><h2>准备进展</h2><RouterLink to="/progress">成长趋势</RouterLink></header>
        <div class="readiness-score">
          <div class="score-ring" :style="ringStyle"><b>{{ scoreLabel }}</b></div>
          <div><strong>{{ scoreDescription }}</strong><small>{{ scoreSubline }}</small></div>
        </div>
        <div v-for="item in dimensions" :key="item.label" class="dimension">
          {{ item.label }}<meter min="0" max="100" :value="item.value" :aria-label="item.label"/>{{ item.value }}
        </div>
        <RouterLink class="history" to="/history">累计练习 {{ sessionCount }} 次，查看面试记录</RouterLink>
      </section>
      <section class="desk-card">
        <header><h2>投递进展</h2><RouterLink to="/applications">打开看板</RouterLink></header>
        <p v-if="applicationsLoading" role="status">正在加载投递记录…</p>
        <p v-else-if="applicationsError">投递记录暂时无法加载，<button class="retry-btn" type="button" @click="loadApplications">重试</button>。</p>
        <div v-else-if="applications.length">
          <div v-for="app in applications.slice(0, 4)" :key="app.id" class="company">
            <span>{{ app.companyName || '未填写公司' }}<small>{{ app.title }} {{ app.location }}</small></span>
            <small>{{ statusLabel(app.status) }}</small>
          </div>
        </div>
        <p v-else>还没有投递记录，<RouterLink to="/jobs">去招聘广场发现机会</RouterLink></p>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
import PracticeWeek from '../components/PracticeWeek.vue'
import DeskIcon from '../components/DeskIcon.vue'
import { ICONS } from '../navigation'
import { toDateString } from '../utils/calendar'
import { computed, onMounted, ref } from 'vue'
import api from '../api'
import { authState } from '../auth'
import { buildTodoView, type TodoTodayResponse } from '../utils/todo'
import {
  checklistStorageKey,
  mergeChecklistKeys,
  normalizeServerKeys,
  parseLocalChecklist,
  serializeLocalChecklist,
  toggleChecklistKey,
} from '../utils/taskChecklist'

interface ApplicationItem { id: number; companyName?: string; title?: string; location?: string | null; status?: string }
const username = computed(() => authState.username || '同学')
const now = new Date()
const greeting = computed(() => {
  const hour = now.getHours()
  if (hour < 11) return '早上好'
  if (hour < 13) return '中午好'
  if (hour < 18) return '下午好'
  return '晚上好'
})
const shortcuts = [
  { name: 'resume', title: '简历分析', detail: '定位简历短板' },
  { name: 'job', title: 'JD 拆解', detail: '提炼岗位要求' },
  { name: 'jobs', title: '招聘广场', detail: '发现心仪岗位' },
  { name: 'agent', title: 'AI 助手', detail: '解答求职疑问' },
] as const

const suggestions = [
  { key: 'resume', title: '完成一次简历分析', description: '约 5 分钟', to: '/resume' },
  { key: 'job', title: '拆解一个目标岗位', description: '约 5 分钟', to: '/job' },
  { key: 'practice', title: '进行一场模拟面试', description: '约 15 分钟', to: '/interview' },
]
const applicationsError = ref(false)
const todoLoading = ref(true)
const todoError = ref('')
const todoData = ref<TodoTodayResponse | null>(null)
const applicationsLoading = ref(true)
const applications = ref<ApplicationItem[]>([])
const sessionCount = ref(0)
const score = ref<number | null>(null)
const scoreAt = ref('')
const dimensions = ref<Array<{ label: string; value: number }> | null>(null)
const todo = computed(() => buildTodoView(todoData.value))
// A checkmark records today's preparation progress. Server tasks keep their
// original destinations and query parameters, never mutating application status.
const plan = computed(() => {
  const tasks = todo.value.groups.flatMap(group => group.items.map((item, i) => ({
    key: group.key + ':' + (item.id ?? i),
    title: item.title,
    description: item.subtitle || item.reason || group.label,
    to: { path: item.route || '/interview', query: item.routeQuery ?? {} },
  })))
  return tasks.length ? tasks : suggestions
})
const progressKey = checklistStorageKey(authState.username)
const date = toDateString(now)
const completed = ref<string[]>([])
const checklistSynced = ref(false)
const syncNote = ref('')
let loadingChecklist = false
function readLocalChecklist(): string[] {
  try { return parseLocalChecklist(localStorage.getItem(progressKey), date) }
  catch { return [] /* Storage is optional in private browsing. */ }
}
function writeLocalChecklist(keys: string[]) {
  try { localStorage.setItem(progressKey, serializeLocalChecklist(date, keys)) }
  catch { /* Keep the in-memory checklist usable. */ }
}
completed.value = readLocalChecklist()
const doneCount = computed(() => plan.value.filter(task => completed.value.includes(task.key)).length)
/** 服务端是否真的返回了待办（投递催办 / 日程 / 截止）；否则展示的是推荐准备清单 */
const hasServerTasks = computed(() => todo.value.groups.some(group => group.items.length > 0))
const checklistLabel = computed(() => {
  if (!authState.token) return '本机清单'
  return checklistSynced.value ? '账号同步' : '本机暂存'
})
// v2.3.0（Q07）：说明文案必须与「当前展示的是哪类任务」一致 ——
// 未登录 / 无待办时是推荐准备清单，有服务端待办时是投递与日程提醒（勾选不改投递状态）。
const checklistNote = computed(() => {
  if (!authState.token) {
    return '未登录时显示推荐的准备清单，勾选只保存在本机浏览器；登录后会自动同步到你的账号。仅用于自我提醒，不代表平台已记录完成。'
  }
  if (hasServerTasks.value) {
    return '以上条目来自你的投递 / 日程提醒：勾选表示你已跟进或已知晓，会同步到你的账号（换设备可见）。勾选只是自我提醒，不会改变投递状态或面试进度。'
  }
  return '今日暂无待办提醒，以下为推荐的准备清单；勾选会同步到你的账号，换设备或换浏览器也能看到，仅用于自我提醒，不代表平台已记录完成。'
})
async function loadChecklist() {
  if (!authState.token || loadingChecklist) return
  loadingChecklist = true
  try {
    const res = await api.get('/api/todo/checklist', { params: { date } }) as unknown as { keys?: unknown }
    const { keys, migrated } = mergeChecklistKeys(res?.keys, readLocalChecklist())
    completed.value = keys
    checklistSynced.value = true
    writeLocalChecklist(keys)
    if (migrated.length) {
      // 旧版本只存在本机的勾选：补写到账号，失败下次打开页面再迁移（本机缓存保留）
      let failed = 0
      for (const k of migrated) {
        try { await api.put('/api/todo/checklist', { date, key: k, done: true }) }
        catch { failed++ }
      }
      if (failed > 0) {
        checklistSynced.value = false
        syncNote.value = '部分本机勾选尚未同步到账号，重新打开页面时会再次尝试。'
      }
    }
  } catch {
    checklistSynced.value = false
    syncNote.value = '账号同步暂不可用，已使用本机缓存；恢复后重新打开页面会自动同步。'
  } finally {
    loadingChecklist = false
  }
}
async function toggle(key: string) {
  const next = !completed.value.includes(key)
  completed.value = toggleChecklistKey(completed.value, key, next)
  writeLocalChecklist(completed.value)
  if (!authState.token) return
  try {
    const res = await api.put('/api/todo/checklist', { date, key, done: next }) as unknown as { keys?: unknown }
    completed.value = normalizeServerKeys(res?.keys)
    checklistSynced.value = true
    syncNote.value = ''
    writeLocalChecklist(completed.value)
  } catch {
    checklistSynced.value = false
    syncNote.value = '同步到账号失败，本次勾选已暂存在本机；重新打开页面时会再次尝试同步。'
  }
}
const scoreLabel = computed(() => score.value == null ? '—' : String(score.value))
const scoreDescription = computed(() => score.value == null ? '从一个小目标开始' : score.value >= 80 ? '状态不错，继续保持' : '稳步积累，继续前进')
const scoreSubline = computed(() => score.value == null ? '完成简历分析，建立准备度基线' : scoreAt.value ? '简历评估 · ' + new Date(scoreAt.value).toLocaleDateString('zh-CN') : '来自最近一次简历评估')
const ringStyle = computed(() => ({ background: `conic-gradient(var(--brand-primary) ${score.value ?? 0}%, var(--wb-hero-border) ${score.value ?? 0}%)` }))
function statusLabel(status?: string) { return ({ PLANNED: '待投递', APPLIED: '已投递', VIEWED: '已查看', INTERVIEW: '面试中', OFFER: '已获 Offer', REJECTED: '未通过', WITHDRAWN: '已结束' } as Record<string, string>)[status || ''] || status || '跟进中' }
async function loadTodo() {
  todoLoading.value = true; todoError.value = ''
  try {
    todoData.value = await api.get('/api/todo/today', { params: { days: 3 } }) as unknown as TodoTodayResponse
  } catch { todoError.value = '今日任务暂时无法加载。'; }
  finally { todoLoading.value = false }
}
/**
 * 首屏数据兜底（体验测试 2027-01-01 · 问题9）。
 *
 * <p><b>要解决的问题</b>：首次登录进工作台偶发「累计练习 0 次 / 正在整理任务…」，
 * 二次进入才有数据 —— Render 冷启动/慢响应时请求还在路上，页面已渲染出空态。
 * 现在给每条首屏请求加 20s 超时（axios timeout）+ 自动重试一次（1.2s 退避），
 * 大多数慢响应会在超时前返回；彻底失败时保留明确错误态与重试按钮，不再假装「0 次」。
 */
const FIRST_SCREEN_TIMEOUT_MS = 20_000
async function getWithRetry<T>(fn: () => Promise<T>, retries = 1): Promise<T> {
  let lastErr: unknown
  for (let attempt = 0; attempt <= retries; attempt++) {
    try {
      return await fn()
    } catch (e) {
      lastErr = e
      if (attempt < retries) await new Promise((r) => setTimeout(r, 1200))
    }
  }
  throw lastErr
}

async function loadApplications() {
  applicationsLoading.value = true
  applicationsError.value = false
  try {
    const raw = await getWithRetry(() =>
      api.get('/api/application/list', { timeout: FIRST_SCREEN_TIMEOUT_MS }))
    const data = raw as unknown as { items?: ApplicationItem[] }
    applications.value = Array.isArray(data) ? data as unknown as ApplicationItem[] : Array.isArray(data?.items) ? data.items : []
  } catch {
    applicationsError.value = true
  } finally {
    applicationsLoading.value = false
  }
}

async function loadPreparationStats() {
  const [resumeRaw, sessionRaw] = await Promise.all([
    getWithRetry(() => api.get('/api/resume/history', { timeout: FIRST_SCREEN_TIMEOUT_MS })).catch(() => []),
    getWithRetry(() => api.get('/api/session/list', { timeout: FIRST_SCREEN_TIMEOUT_MS })).catch(() => []),
  ])
  const resumes = Array.isArray(resumeRaw) ? resumeRaw as Array<{ overallScore?: number | null; analysisResult?: string; createdAt?: string; updatedAt?: string }> : []
  const latest = resumes.find((item) => item?.overallScore != null)
  if (latest) {
    score.value = Math.max(0, Math.min(100, Number(latest.overallScore)))
    scoreAt.value = latest.createdAt || latest.updatedAt || ''
    try {
      const parsed = JSON.parse(latest.analysisResult || '{}') as { dimensions?: Array<{ name?: string; score?: number }> }
      const values = ['简历表达', '项目经历', '技能匹配'].map((label, i) => {
        const key = ['表述', '项目', '技术'][i]
        const dimension = parsed.dimensions?.find((item) => item.name?.includes(key))
        const value = Number(dimension?.score)
        return Number.isFinite(value) ? { label, value: Math.max(0, Math.min(100, value)) } : null
      })
      if (values.every(Boolean)) dimensions.value = values as Array<{ label: string; value: number }>
    } catch { /* 未提供结构化维度时只展示总分 */ }
  }
  sessionCount.value = Array.isArray(sessionRaw) ? sessionRaw.length : 0
}

onMounted(async () => {
  if (!authState.token) {
    todoLoading.value = false
    applicationsLoading.value = false
    return
  }
  void loadTodo()
  void loadChecklist()
  const jobs = loadApplications()
  const stats = loadPreparationStats()
  await Promise.all([jobs, stats])
})
</script>

<style src="../styles/desk.css">
.plan-note {
  margin: 0 0 8px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--c-text-tertiary);
}
.plan-sync {
  margin: 0 0 8px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--c-warning);
}
/* 重试按钮（问题9）：首屏数据加载失败时的就近重试入口 */
.retry-btn {
  padding: 2px 10px;
  margin: 0 4px;
  font: inherit;
  color: var(--brand-primary);
  background: transparent;
  border: 1px solid var(--brand-primary);
  border-radius: var(--radius-sm);
  cursor: pointer;
}
.retry-btn:hover { background: var(--brand-primary-50); }
</style>
