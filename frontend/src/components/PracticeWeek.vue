<template>
  <section class="desk-card week">
    <header>
      <h2>面试日历</h2>
      <div class="week-controls">
        <button aria-label="上一周" @click="offset--"><svg viewBox="0 0 24 24"><path d="m15 6-6 6 6 6"/></svg></button>
        <span class="month-label" aria-live="polite">{{ month }}</span>
        <button aria-label="下一周" @click="offset++"><svg viewBox="0 0 24 24"><path d="m9 6 6 6-6 6"/></svg></button>
      </div>
    </header>
    <div class="week-grid" aria-live="polite">
      <RouterLink v-for="day in days" :key="day.key" :to="{ path: '/calendar', query: { date: day.key } }"
        :class="{ today: day.today, booked: day.count }" :aria-current="day.today ? 'date' : undefined"
        :aria-label="day.key + (day.count ? '，有' + day.count + '项安排' : '')">
        <span>{{ day.label }}</span><b>{{ day.value }}</b>
      </RouterLink>
    </div>
    <RouterLink class="agenda" to="/calendar">
      <svg viewBox="0 0 24 24"><path d="M4 5h16v16H4zM8 3v4m8-4v4M4 10h16m-8 3v5m-2.5-2.5h5"/></svg>
      {{ status }}
      <svg viewBox="0 0 24 24"><path d="m9 6 6 6-6 6"/></svg>
    </RouterLink>
  </section>
</template>
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { authState } from '../auth'
import api from '../api'
import { toDateString } from '../utils/calendar'

const props = defineProps<{ now: Date }>()
const offset = ref(0)
const appointments = ref<string[]>([])
const failed = ref(false)
const loading = ref(!!authState.token)
// Build dates in local time. Adding 24h in milliseconds would skip dates around DST.
const days = computed(() => Array.from('一二三四五六日', (label, i) => {
  const date = new Date(props.now)
  date.setDate(date.getDate() - (date.getDay() + 6) % 7 + offset.value * 7 + i)
  const key = toDateString(date)
  return { label, key, value: date.getDate(), month: date.getMonth() + 1, year: date.getFullYear(),
    today: key === toDateString(props.now), count: appointments.value.filter(d => d === key).length }
}))
const month = computed(() => {
  const first = days.value[0], last = days.value[6]
  if (first.year === last.year && first.month === last.month) return first.year + '年' + first.month + '月'
  if (first.year === last.year) return first.year + '年' + first.month + '—' + last.month + '月'
  return first.year + '.' + first.month + ' — ' + last.year + '.' + last.month
})
const status = computed(() => {
  if (!authState.token) return '登录后管理面试日程'
  if (loading.value) return '正在同步日程…'
  if (failed.value) return '日程同步失败，打开日历重试'
  const count = days.value.reduce((n, day) => n + day.count, 0)
  return count ? '这周有 ' + count + ' 项安排，查看日历' : '这周暂无安排，添加日程'
})
onMounted(async () => {
  if (!authState.token) return
  try {
    const data: unknown = await api.get('/api/calendar/event/list')
    if (!Array.isArray(data)) throw new Error('Invalid list')
    appointments.value = data.map(e => String(e?.interviewAt).slice(0, 10))
  } catch { failed.value = true }
  finally { loading.value = false }
})
</script>
<style scoped>
.week-controls, .week-controls button, .agenda { display:flex; align-items:center; justify-content:center; }
.week-controls { margin-right:-12px; }
.week-controls .month-label { padding:0 10px; min-width:135px; text-align:center; color:var(--c-text-secondary); font-size:14px; }
.week-controls button { background:none; border:none; font:500 14px var(--font-sans); color:var(--c-text-secondary); border-radius:var(--radius-md); }
.week-controls button:hover, .agenda:hover { color:var(--brand-primary); background:var(--brand-primary-50); }
.week svg { width:18px; height:18px; fill:none; stroke:currentColor; stroke-width:1.8; stroke-linejoin:round; stroke-linecap:round; }
.week-grid { display:grid; grid-template-columns:repeat(7,minmax(0,1fr)); margin:14px -6px 22px; }
.week-grid a { display:grid; justify-items:center; gap:8px; color:var(--c-text-tertiary); font-size:13px; }
.week-grid b { position:relative; display:grid; place-items:center; width:38px; height:38px; border-radius:50%; font-size:16px; font-weight:550; color:var(--c-text); }
.week-grid .booked b::after { content:''; position:absolute; bottom:-7px; width:5px; height:5px; border-radius:50%; background:var(--sun); }
.week-grid a:hover b { background:var(--brand-primary-50); }
.week-grid .today, .week-grid a:hover { color:var(--brand-primary); }
.week-grid .today b, .week-grid .today:hover b { background:var(--brand-primary); color:var(--c-on-primary); }
.week .agenda { gap:10px; padding:14px; border-radius:var(--radius-lg); color:var(--c-text-secondary); font-size:14px; background:var(--c-bg); }
.agenda svg:last-child { margin-left:auto; }
@media (max-width:480px) {
  .week .week-grid { margin-inline:-16px; }
  .week-controls { margin-right:-14px; }
}
</style>
