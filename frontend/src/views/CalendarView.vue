<template>
  <div class="calendar-page">
    <WorkspaceLead chapter="学习中心" title="面试日历" scene="plan"
      summary="选中日期，查看当天安排或添加准备事项。" />

    <!-- 顶部统计 + 新增 -->
    <section class="cal-toolbar fade-in-up">
      <div class="stats-row">
        <div class="mini-stat">
          <span class="mini-num num-display">{{ eventCount }}</span>
          <span class="mini-label">总日程</span>
        </div>
        <div class="mini-stat">
          <span class="mini-num up num-display">{{ upcomingCount }}</span>
          <span class="mini-label">待面试</span>
        </div>
        <div class="mini-stat">
          <span class="mini-num done num-display">{{ doneCount }}</span>
          <span class="mini-label">已完成</span>
        </div>
      </div>
      <div class="toolbar-actions">
        <div class="export-wrap">
          <BaseButton
            variant="ghost"
            :disabled="exporting || !events.length"
            :title="events.length ? '导出为 .ics，可导入 Google / Apple / Outlook 日历' : '暂无可导出的日程：先新增一条面试日程'"
            @click="exportIcs"
          >
            {{ exporting ? '导出中…' : '导出 .ics' }}
          </BaseButton>
          <!-- v1.106.1：按钮禁用必须给出原因，否则用户只会看到「点不动」 -->
          <span v-if="!events.length" class="export-hint">暂无日程可导出：先「新增日程」记录一场面试，即可导出并导入系统日历</span>
        </div>
        <BaseButton variant="gradient" size="md" @click="openCreate">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path d="M12 5v14M5 12h14" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
          </svg>
          新增日程
        </BaseButton>
      </div>
    </section>

    <!-- 月历主体 -->
    <section class="cal-card fade-in-up">
      <div class="cal-head">
        <button class="cal-nav" aria-label="上一月" @click="shiftMonth(-1)">‹</button>
        <span class="cal-title">{{ monthTitle }}</span>
        <button class="cal-nav" aria-label="下一月" @click="shiftMonth(1)">›</button>
        <button class="cal-today" @click="goToday">今天</button>
      </div>

      <div class="week-row">
        <div v-for="(w, i) in WEEKDAY_LABELS" :key="i" class="week-label" :class="{ 'is-weekend': i >= 5 }">{{ w }}</div>
      </div>

      <div class="day-grid">
        <button
          v-for="cell in days"
          :key="cell.date"
          class="day-cell"
          :aria-label="cell.date + '，' + dayEvents(cell.date).length + ' 项日程'"
          :aria-pressed="selectedDate === cell.date"
          :class="{
            'is-out': !cell.inMonth,
            'is-today': cell.isToday,
            'is-selected': selectedDate === cell.date,
            'has-event': dayEvents(cell.date).length > 0,
          }"
          @click="selectDate(cell.date)"
        >
          <span class="day-num" :class="{ 'num-display': cell.inMonth }">{{ cell.date.slice(8) }}</span>
          <div class="day-events">
            <div
              v-for="e in dayEvents(cell.date).slice(0, 2)"
              :key="e.id"
              class="mini-event"
              :class="`ev-${statusText(e.status)}`"
              :title="e.title"
            >{{ e.title }}</div>
            <div v-if="dayEvents(cell.date).length > 2" class="mini-more">+{{ dayEvents(cell.date).length - 2 }}</div>
          </div>
        </button>
      </div>
    </section>

    <!-- 选中日期的日程明细 -->
    <section v-if="selectedEvents.length" class="day-detail fade-in-up">
      <div class="detail-head">
        <h2>{{ selectedDate }} 的日程</h2>
        <BaseButton variant="ghost" size="sm" @click="openCreate">＋ 添加</BaseButton>
      </div>
      <div class="event-list">
        <div v-for="e in selectedEvents" :key="e.id" class="event-row">
          <span class="event-dot" :class="`dot-${statusText(e.status)}`"></span>
          <div class="event-main">
            <div class="event-title-row">
              <span class="event-title">{{ e.title }}</span>
              <BaseTag :variant="statusVariant(e.status)" size="sm">{{ statusText(e.status) }}</BaseTag>
            </div>
            <div class="event-time num-display">{{ fmtDateTime(e.interviewAt) }}</div>
            <div v-if="e.location || e.interviewer" class="event-meta">
              <span v-if="e.location" class="meta-item">
                <svg width="12" height="12" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                  <path d="M21 10c0 7-9 13-9 13s-9-6-9-13a9 9 0 0 1 18 0z M12 13a3 3 0 1 0 0-6 3 3 0 0 0 0 6z"
                    stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
                {{ e.location }}
              </span>
              <span v-if="e.interviewer" class="meta-item">· {{ e.interviewer }}</span>
            </div>
            <!-- 面试地点多为用户手填地址；线上/远程写法与多地点串会被组件自动隐藏 -->
            <MapOpenLink v-if="e.location" :keyword="e.location" />
            <div v-if="e.note" class="event-note">{{ e.note }}</div>
            <div v-if="linkedLabel(e)" class="event-linked">投递：{{ linkedLabel(e) }}</div>
          </div>
          <div class="event-actions">
            <button class="icon-btn" aria-label="标记完成" title="标记完成" @click="setStatus(e, 'DONE')">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M20 6L9 17l-5-5" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
            </button>
            <button class="icon-btn" aria-label="编辑" title="编辑" @click="openEdit(e)">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M17 3a2.83 2.83 0 0 1 4 4L7.5 20.5 2 22l1.5-5.5L17 3z"
                  stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
            </button>
            <button class="icon-btn danger" aria-label="删除" title="删除" @click="remove(e)">
              <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M3 6h18M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2m3 0v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6"
                  stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
            </button>
          </div>
        </div>
      </div>
    </section>
    <section v-else class="day-detail empty fade-in-up">
      <div class="empty-inline">
        <p>{{ selectedDate }} 暂无安排</p>
        <BaseButton variant="primary" size="sm" @click="openCreate">安排一场面试</BaseButton>
      </div>
    </section>

    <!-- 新增/编辑弹窗 -->
    <div v-if="showDialog" class="modal-mask" @click.self="closeDialog">
      <div class="modal">
        <h3 class="modal-title">{{ editingId ? '编辑日程' : '新增日程' }}</h3>
        <form class="event-form" @submit.prevent="submit" novalidate>
          <label class="field">
            <span class="field-label">面试标题 <em>*</em></span>
            <input v-model="form.title" class="field-input" placeholder="如：字节跳动 · 产品经理一面" required maxlength="60" />
          </label>
          <label class="field">
            <span class="field-label">面试时间 <em>*</em></span>
            <input v-model="form.interviewAt" type="datetime-local" class="field-input" required />
          </label>
          <div class="field-row">
            <label class="field">
              <span class="field-label">面试地点</span>
              <input v-model="form.location" class="field-input" placeholder="视频面试 / 公司地址" maxlength="60" />
            </label>
            <label class="field">
              <span class="field-label">面试官</span>
              <input v-model="form.interviewer" class="field-input" placeholder="如：HR 李女士" maxlength="30" />
            </label>
          </div>
          <label class="field">
            <span class="field-label">状态</span>
            <select v-model="form.status" class="field-input">
              <option value="UPCOMING">待面试</option>
              <option value="DONE">已完成</option>
              <option value="CANCELLED">已取消</option>
            </select>
          </label>
          <label class="field">
            <span class="field-label">关联投递记录</span>
            <select v-model="form.applicationId" class="field-input">
              <option :value="null">不关联（如笔试、宣讲会）</option>
              <option v-for="a in applications" :key="a.id" :value="a.id">
                {{ a.companyName }} · {{ a.title }}
              </option>
            </select>
            <span class="field-hint">
              关联后「投递看板」会显示「投出后几天面的」。不关联也能正常使用。
            </span>
          </label>
          <label class="field">
            <span class="field-label">备注</span>
            <textarea v-model="form.note" class="field-input field-textarea" placeholder="准备要点、携带资料、注意事项…" rows="3" maxlength="300"></textarea>
          </label>
          <p v-if="formError" class="event-form-error" role="alert">{{ formError }}</p>
          <div class="modal-actions">
            <BaseButton variant="ghost" size="md" type="button" @click="closeDialog">取消</BaseButton>
            <BaseButton variant="primary" size="md" type="submit" :loading="submitting">{{ saveFailed ? '重试保存' : '保存' }}</BaseButton>
          </div>
        </form>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { useRoute } from 'vue-router'
import WorkspaceLead from '../components/WorkspaceLead.vue'
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import api, { getErrMessage } from '../api'
import { isConflictError } from '../utils/httpError'
import { useEscClose } from '../utils/escClose'
import { BaseButton, BaseTag, MapOpenLink } from '../components'
import {
  WEEKDAY_LABELS, fmtDateTime, isSameDate, monthMatrix,
  statusText, statusVariant, toDatetimeLocal, toDateString,
} from '../utils/calendar'
import { asArray } from '../utils/safeData'
import { createLatestGuard } from '../utils/latestRequest'
import { eventsToIcs, icsFileName } from '../utils/icsExport'

interface CalendarEvent {
  id: number
  title: string
  interviewer?: string | null
  location?: string | null
  note?: string | null
  interviewAt: string
  status: string
  /** v1.61.0：关联的投递记录 ID；null = 手工日程（如笔试、宣讲会） */
  applicationId?: number | null
}

/** 投递台账中的一条（用于「关联投递记录」下拉） */
interface ApplicationOption {
  id: number
  title: string
  companyName: string
}

// A date selected on the dashboard opens the exact local day, including adjacent months.
const requested = useRoute().query.date
const parsed = typeof requested === 'string' ? new Date(requested + 'T12:00:00') : null
const now = parsed && Number.isFinite(parsed.getTime()) && toDateString(parsed) === requested ? parsed : new Date()
const viewYear = ref(now.getFullYear())
const viewMonth = ref(now.getMonth())
const selectedDate = ref(toDateString(now))
const events = ref<CalendarEvent[]>([])
/** 投递台账选项（v1.61.0）。取不到就只显示「不关联」，不影响日历本身使用 */
const applications = ref<ApplicationOption[]>([])

const showDialog = ref(false)
// Esc 关闭（体验测试问题4）：日历事件弹窗此前仅支持点遮罩/×关闭
useEscClose(showDialog, () => { if (!submitting.value) showDialog.value = false })
const submitting = ref(false)
const formError = ref('')
const editingId = ref<number | null>(null)
const form = reactive({
  title: '', interviewAt: '', location: '', interviewer: '', status: 'UPCOMING', note: '',
  applicationId: null as number | null,
})

const days = computed(() => monthMatrix(viewYear.value, viewMonth.value))
const monthTitle = computed(() => `${viewYear.value} 年 ${viewMonth.value + 1} 月`)

const eventCount = computed(() => events.value.length)
const upcomingCount = computed(() => events.value.filter((e) => e.status === 'UPCOMING').length)
const doneCount = computed(() => events.value.filter((e) => e.status === 'DONE').length)
const selectedEvents = computed(() =>
  events.value.filter((e) => isSameDate(e.interviewAt.slice(0, 10), selectedDate.value))
    .sort((a, b) => a.interviewAt.localeCompare(b.interviewAt)),
)

function dayEvents(date: string): CalendarEvent[] {
  return events.value.filter((e) => isSameDate(e.interviewAt.slice(0, 10), date))
}

/**
 * 关联投递的展示文案（v1.61.0）。
 *
 * <p>台账里找不到该 id 时返回空串——可能对应记录已被移除（本平台允许用户在台账里
 * 清掉不再追踪的投递）。此时**不显示任何关联信息**，而不是显示 ID 数字或「未知记录」：
 * 前者对用户无意义，后者会让人以为出了故障。
 */
function linkedLabel(e: CalendarEvent): string {
  if (e.applicationId == null) return ''
  const a = applications.value.find((x) => x.id === e.applicationId)
  return a ? `${a.companyName} · ${a.title}` : ''
}

function shiftMonth(n: number) {
  const d = new Date(viewYear.value, viewMonth.value + n, 1)
  viewYear.value = d.getFullYear()
  viewMonth.value = d.getMonth()
}

function goToday() {
  const t = new Date()
  viewYear.value = t.getFullYear()
  viewMonth.value = t.getMonth()
  selectedDate.value = toDateString(t)
}

function selectDate(date: string) {
  selectedDate.value = date
}

// ── .ics 导出（v1.102.0，缺失功能清单 #8）──────────────────────────────
// 纯前端生成：日程数据已在页面内，导出到 Google/Apple/Outlook 日历即可获得
// 系统级提醒（此前缺失功能清单指出「仅手动新增，无日历软件集成」）。
const exporting = ref(false)

function exportIcs() {
  if (!events.value.length) {
    ElMessage.warning('暂无日程可导出')
    return
  }
  exporting.value = true
  try {
    const ics = eventsToIcs(events.value)
    const url = URL.createObjectURL(new Blob([ics], { type: 'text/calendar;charset=utf-8' }))
    const a = document.createElement('a')
    a.href = url
    a.download = icsFileName()
    a.click()
    URL.revokeObjectURL(url)
    ElMessage.success(`已导出 ${events.value.length} 条日程，可在日历应用中订阅或导入`)
  } finally {
    exporting.value = false
  }
}

/** C1：保存/改状态/删除都会触发重载，先发后至的旧响应不得覆盖新日程 */
const loadGuard = createLatestGuard()

async function load() {
  const ticket = loadGuard.begin()
  try {
    await itemsReload(ticket) // 必须等待，否则异常逃逸为 unhandled rejection，页面静默空数据
  } catch (e: unknown) {
    if (loadGuard.isLatest(ticket)) ElMessage.error(getErrMessage(e, '加载日程失败'))
  }
  if (!loadGuard.isLatest(ticket)) return
  // 台账选项单独加载：它是「关联」这个可选增强的输入源，
  // 取不到时退化为「只能选不关联」，不该影响日历主功能。
  await loadApplications(ticket)
}

/** 不传票据时自动领取新票据（写操作后的单列表刷新即应作废此前所有在途请求） */
async function itemsReload(ticket: number = loadGuard.begin()) {
  const data = (await api.get('/api/calendar/event/list')) as unknown as CalendarEvent[]
  if (!loadGuard.isLatest(ticket)) return
  events.value = asArray<CalendarEvent>(data)
}

async function loadApplications(ticket: number = loadGuard.begin()) {
  try {
    const data = (await api.get('/api/application/list')) as unknown as { items?: ApplicationOption[] }
    if (!loadGuard.isLatest(ticket)) return
    applications.value = asArray<ApplicationOption>(data?.items)
  } catch {
    if (loadGuard.isLatest(ticket)) applications.value = []
  }
}

function openCreate() {
  editingId.value = null
  formError.value = ''
  form.title = ''
  form.interviewAt = toDatetimeLocal(new Date(`${selectedDate.value}T09:00`))
  form.location = ''
  form.interviewer = ''
  form.status = 'UPCOMING'
  form.note = ''
  form.applicationId = null
  showDialog.value = true
}

function openEdit(e: CalendarEvent) {
  editingId.value = e.id
  formError.value = ''
  form.title = e.title
  form.interviewAt = e.interviewAt.slice(0, 16)
  form.location = e.location || ''
  form.interviewer = e.interviewer || ''
  form.status = e.status || 'UPCOMING'
  form.note = e.note || ''
  form.applicationId = e.applicationId ?? null
  showDialog.value = true
}

function closeDialog() {
  if (submitting.value) return
  formError.value = ''
  showDialog.value = false
}

/** 将写接口返回的实体立即落到本地列表（本地先行，随后后台静默对齐服务端） */
function upsertLocalEvent(ev: CalendarEvent) {
  if (!ev || ev.id == null) return
  const idx = events.value.findIndex((x) => x.id === ev.id)
  if (idx >= 0) events.value.splice(idx, 1, ev)
  else events.value.push(ev)
}

function focusDateOf(iso: string) {
  const day = (iso || '').slice(0, 10)
  if (!/^\d{4}-\d{2}-\d{2}$/.test(day)) return
  const [y, m] = day.split('-').map(Number)
  viewYear.value = y
  viewMonth.value = m - 1
  selectedDate.value = day
}

const saveFailed = ref(false)

async function submit() {
  if (submitting.value) return
  formError.value = ''
  saveFailed.value = false
  if (!form.title.trim()) {
    formError.value = '请填写面试标题（必填），例如「字节跳动 · 产品经理一面」'
    return
  }
  if (!form.interviewAt || Number.isNaN(new Date(form.interviewAt).getTime())) {
    formError.value = '请选择有效的面试时间（必填）'
    return
  }
  submitting.value = true
  let saved: CalendarEvent | null = null
  try {
    const payload = {
      title: form.title.trim(),
      interviewAt: form.interviewAt.length === 16 ? `${form.interviewAt}:00` : form.interviewAt,
      location: form.location.trim(),
      interviewer: form.interviewer.trim(),
      status: form.status,
      note: form.note.trim(),
      applicationId: form.applicationId,
    }
    if (editingId.value) {
      saved = (await api.put(`/api/calendar/event/${editingId.value}`, payload)) as unknown as CalendarEvent
    } else {
      saved = (await api.post('/api/calendar/event', payload)) as unknown as CalendarEvent
    }
  } catch (e: unknown) {
    if (isConflictError(e)) {
      formError.value = '日历中已存在「同标题 + 同时刻」的日程，请修改标题或时间后重试（内容已保留）'
    } else {
      saveFailed.value = true
      formError.value = `${getErrMessage(e, '保存失败，请稍后重试')}（你填写的内容已保留在弹窗中，点击「重试保存」可直接再次提交）`
    }
    submitting.value = false
    return
  }
  submitting.value = false
  // 写库已成功：立即本地落位 + 聚焦到该日程所在日期，用户马上就能看到，不再依赖二次拉取
  if (saved) {
    upsertLocalEvent(saved)
    focusDateOf(saved.interviewAt || form.interviewAt)
  }
  showDialog.value = false
  ElMessage.success(editingId.value ? '日程已更新' : '日程已添加')
  // 后台静默对齐：失败只提示同步稍后重试，绝不把已成功保存的日程从界面上抹掉或误报「保存失败」
  try {
    await itemsReload()
  } catch (e: unknown) {
    ElMessage.warning(`日程已保存到服务器，但列表自动刷新未完成（${getErrMessage(e, '网络波动')}），可稍后手动刷新页面核对`)
  }
}

function setStatus(e: CalendarEvent, status: string) {
  api.put(`/api/calendar/event/${e.id}`, { status })
    .then(async () => {
      ElMessage.success('状态已更新')
      await itemsReload()
    })
    .catch((err: unknown) => ElMessage.error(getErrMessage(err, '更新失败')))
}

function remove(e: CalendarEvent) {
  ElMessageBox.confirm(`确定删除「${e.title}」吗？此操作不可恢复。`, '删除日程', {
    confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning',
  }).then(async () => {
    await api.delete(`/api/calendar/event/${e.id}`)
    ElMessage.success('已删除')
    await itemsReload()
  }).catch(() => { /* 取消 */ })
}

onMounted(load)
</script>

<style scoped>
.calendar-page { max-width: 1080px; margin: 0 auto; }
/* 工具行 */
.cal-toolbar { display: flex; align-items: center; justify-content: space-between; gap: 16px; flex-wrap: wrap; background: var(--c-surface); border: 1px solid var(--c-border-light); border-radius: var(--radius-lg); padding: 16px 20px; margin-bottom: 16px; box-shadow: var(--shadow-sm); }
.toolbar-actions { display: flex; gap: 10px; align-items: center; flex-wrap: wrap; }
.export-wrap { display: flex; flex-direction: column; align-items: flex-start; gap: 4px; }
.export-hint { font-size: 12px; color: var(--c-text-tertiary); line-height: 1.5; max-width: 260px; }
.stats-row { display: flex; gap: 28px; }
.mini-stat { display: flex; flex-direction: column; }
.mini-num { font-size: 24px; font-weight: 700; color: var(--c-text); line-height: 1.1; }
.mini-num.up { color: var(--c-info); }
.mini-num.done { color: var(--c-success); }
.mini-label { font-size: 12px; color: var(--c-text-tertiary); margin-top: 2px; }

/* 月历卡片 */
.cal-card { background: var(--c-surface); border: 1px solid var(--c-border-light); border-radius: var(--radius-lg); padding: 18px 20px 20px; box-shadow: var(--shadow-sm); }
.cal-head { display: flex; align-items: center; gap: 10px; margin-bottom: 14px; }
.cal-title { font-family: var(--font-title); font-size: 18px; font-weight: 600; color: var(--c-text); flex: 1; text-align: center; }
.cal-nav { width: 32px; height: 32px; border-radius: var(--radius-md); border: 1px solid var(--c-border); background: transparent; color: var(--c-text-secondary); font-size: 18px; line-height: 1; cursor: pointer; transition: color var(--transition-fast), border-color var(--transition-fast), background-color var(--transition-fast); }
.cal-nav:hover { color: var(--brand-primary); border-color: var(--brand-primary); background: var(--brand-primary-light); }
.cal-today { margin-left: auto; padding: 6px 14px; font-size: 12px; font-weight: 600; color: var(--brand-primary); background: var(--brand-primary-light); border: 1px solid var(--brand-primary-200); border-radius: var(--radius-full); cursor: pointer; transition: color var(--transition-fast), border-color var(--transition-fast), background-color var(--transition-fast); }
.cal-today:hover { background: var(--brand-primary); color: var(--c-on-primary); }

/* 1fr 的最小值是 min-content：日格里的标签/事件文本会把列撑宽，
   375 档实测 12 个日格越过视口右边界（第七列被切掉）。
   改成 minmax(0, 1fr) 让列可以真正收缩，配合单元格 min-width: 0。 */
.week-row { display: grid; grid-template-columns: repeat(7, minmax(0, 1fr)); gap: 6px; margin-bottom: 6px; }
.week-label { text-align: center; font-size: 12px; font-weight: 600; color: var(--c-text-tertiary); padding: 4px 0; }
.week-label.is-weekend { color: var(--c-danger); }

.day-grid { display: grid; grid-template-columns: repeat(7, minmax(0, 1fr)); gap: 6px; }
.day-cell { min-width: 0; min-height: 84px; padding: 6px; display: flex; flex-direction: column; align-items: stretch; gap: 3px; background: var(--c-bg-alt); border: 1px solid var(--c-border-light); border-radius: var(--radius-md); cursor: pointer; text-align: left; transition: border-color var(--transition-fast), background-color var(--transition-fast), transform var(--transition-fast); }
.day-cell:hover { border-color: var(--brand-primary-200); }
/* F-03：日格已是原生 <button>（键盘可达），补可见焦点环，键盘用户才能看清当前焦点 */
.day-cell:focus-visible { outline: 2px solid var(--brand-primary); outline-offset: 2px; }
.day-cell.is-out { opacity: 0.4; background: transparent; }
.day-cell.is-today .day-num { background: var(--brand-primary); color: var(--c-on-primary); }
.day-cell.is-selected { border-color: var(--brand-primary); box-shadow: 0 0 0 1px var(--brand-primary); }
.day-num { width: 24px; height: 24px; display: inline-flex; align-items: center; justify-content: center; border-radius: 50%; font-size: 12px; color: var(--c-text-secondary); flex-shrink: 0; }
.day-events { display: flex; flex-direction: column; gap: 2px; overflow: hidden; }
.mini-event { font-size: 10px; line-height: 1.3; padding: 1px 4px; border-radius: var(--radius-xs); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.mini-event.ev-待面试 { background: var(--c-info-light); color: var(--c-info); }
.mini-event.ev-已完成 { background: var(--c-success-light); color: var(--c-success); }
.mini-event.ev-已取消 { background: var(--c-danger-light); color: var(--c-danger); text-decoration: line-through; }
.mini-more { font-size: 10px; color: var(--c-text-tertiary); padding-left: 4px; }

/* 当日明细 */
.day-detail { margin-top: 16px; background: var(--c-surface); border: 1px solid var(--c-border-light); border-radius: var(--radius-lg); padding: 18px 20px; box-shadow: var(--shadow-sm); }
.detail-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 12px; }
.detail-head h2 { font-size: 16px; font-weight: 600; color: var(--c-text); margin: 0; }
.event-list { display: flex; flex-direction: column; gap: 10px; }
.event-row { display: flex; gap: 12px; padding: 12px 14px; border: 1px solid var(--c-border-light); border-radius: var(--radius-md); background: var(--c-bg-alt); }
.event-dot { width: 8px; height: 8px; border-radius: 50%; margin-top: 6px; flex-shrink: 0; }
.dot-待面试 { background: var(--c-info); }
.dot-已完成 { background: var(--c-success); }
.dot-已取消 { background: var(--c-danger); }
.event-main { flex: 1; min-width: 0; }
.event-title-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.event-title { font-family: var(--font-title); font-size: 15px; font-weight: 600; color: var(--c-text); }
.event-time { font-size: 13px; color: var(--c-info); margin-top: 4px; }
.event-meta { display: flex; gap: 10px; flex-wrap: wrap; font-size: 12px; color: var(--c-text-tertiary); margin-top: 4px; }
.meta-item { display: inline-flex; align-items: center; gap: 3px; }
.event-note { font-size: 12px; color: var(--c-text-secondary); margin-top: 4px; white-space: pre-wrap; }
.event-linked { font-size: 12px; color: var(--brand-primary); margin-top: 4px; }
.event-actions { display: flex; gap: 4px; align-items: flex-start; }
.icon-btn { width: 28px; height: 28px; border: 1px solid var(--c-border); border-radius: var(--radius-sm); background: transparent; color: var(--c-text-secondary); cursor: pointer; transition: color var(--transition-fast), border-color var(--transition-fast), background-color var(--transition-fast); font-size: 13px; }
.icon-btn:hover { color: var(--brand-primary); border-color: var(--brand-primary); background: var(--brand-primary-light); }
.icon-btn.danger:hover { color: var(--c-danger); border-color: var(--c-danger); background: var(--c-danger-light); }

.day-detail.empty .empty-inline { text-align: center; padding: 24px; color: var(--c-text-tertiary); }
.empty-inline p { margin: 0 0 12px; font-size: 14px; }

/* 弹窗 */
.modal-mask { position: fixed; inset: 0; z-index: var(--z-modal); background: rgba(0, 0, 0, 0.4); display: flex; align-items: center; justify-content: center; padding: 20px; }
.modal { width: 100%; max-width: 520px; max-height: 90vh; max-height: 90dvh; overflow-y: auto; background: var(--c-surface); border-radius: var(--radius-lg); padding: 26px; box-shadow: var(--shadow-md); }
.modal-title { font-family: var(--font-title); font-size: 20px; font-weight: 600; color: var(--c-text); margin: 0 0 18px; }
.event-form { display: flex; flex-direction: column; gap: 14px; }
.field { display: flex; flex-direction: column; gap: 6px; }
.field-label { font-size: 13px; font-weight: 500; color: var(--c-text-secondary); }
.field-label em { color: var(--c-danger); font-style: normal; }
.field-hint { font-size: 12px; color: var(--c-text-tertiary); line-height: 1.6; margin-top: 2px; }
.field-input { font-family: inherit; padding: 9px 12px; font-size: 14px; color: var(--c-text); background: var(--c-bg-alt); border: 1px solid var(--c-border); border-radius: var(--radius-md); transition: border-color var(--transition-fast), box-shadow var(--transition-fast); }
.field-input:focus { outline: none; border-color: var(--brand-primary); box-shadow: 0 0 0 3px var(--brand-primary-100); }
.field-textarea { resize: vertical; min-height: 64px; }
.field-row { display: grid; grid-template-columns: 1fr 1fr; gap: 12px; }
.event-form-error { margin: 0; font-size: 13px; color: var(--c-danger); line-height: 1.5; }
.modal-actions { display: flex; justify-content: flex-end; gap: 10px; margin-top: 6px; }

@media (max-width: 640px) {
  .day-cell { min-height: 64px; padding: 0; display:grid; place-items:center; }
  .day-grid,.week-row { gap: clamp(2px, 1vw, 6px); }
  .day-events { display:none; }
  .day-cell.has-event::after { bottom: 5px; }
  .cal-card { padding: 14px 10px; }
  .cal-nav { width:48px; min-width:48px; height:48px; }
  .cal-today { min-width:48px; min-height:48px; }
  .mini-event { display: none; }
  .day-cell.has-event .day-num { font-weight: 700; }
  .day-cell.has-event::after { content: ''; width: 5px; height: 5px; border-radius: 50%; background: var(--brand-primary); position: absolute; bottom: 5px; left: 50%; transform: translateX(-50%); }
  .day-cell { position: relative; }
  .field-row { grid-template-columns: 1fr; }
  .stats-row { gap: 18px; }
}

/* ── 触控目标 ≥44px（v1.63.2）──
 * 移动端没有 hover，28px 的图标按钮手指很容易点错。
 * ⚠️ 这里**放大实际尺寸**，而不是用伪元素扩热区：`.icon-btn` 三个按钮（完成/编辑/删除）
 * 在同一事件行里是**相邻**的，用伪元素把热区扩到 44px 会让它们互相重叠、抢彼此的点击。
 * 放大实际尺寸会让布局自然重排，不会重叠。桌面端保持紧凑。 */
@media (max-width: 768px) {
  .icon-btn,
  .cal-nav { width: 48px; height: 48px; }
  .cal-today { min-height: 48px; padding: 12px 18px; }
}
</style>