<template>
  <div class="workspace-home">
    <header class="workspace-topline">
      <div class="breadcrumb">工作台 <span>/</span> <b>总览</b></div>
      <div class="today-label"><span class="today-dot" />{{ todayLabel }}</div>
    </header>

    <section class="welcome-block">
      <div>
        <p class="eyebrow">YOUR NEXT CHAPTER STARTS HERE</p>
        <h1>{{ greeting }}，{{ username }}<i>。</i></h1>
        <p class="welcome-copy">每一次准备，都会让下一次机会更近一点。</p>
      </div>
      <div class="momentum-chip"><span>✦</span> 你的求职节奏，正在稳步向前</div>
    </section>

    <section class="focus-card">
      <div class="focus-copy">
        <div class="focus-pill"><span aria-hidden="true">✳</span> 本周准备度</div>
        <h2>把努力变成看得见的<br class="desktop-break">进步。</h2>
        <p>完成一个小目标，离心仪的 offer 再近一步。</p>
        <div class="focus-actions">
          <router-link class="primary-action" to="/interview">继续今天的准备 <span aria-hidden="true">→</span></router-link>
          <router-link class="quiet-action" to="/applications">查看我的进度 ↗</router-link>
        </div>
      </div>
      <div class="readiness-card">
        <div class="readiness-head"><b>准备度概览</b><span>{{ readinessHint }}</span></div>
        <div class="readiness-score">
          <div class="score-ring" :style="ringStyle"><b>{{ scoreLabel }}</b></div>
          <div><strong>{{ scoreDescription }}</strong><small>{{ scoreSubline }}</small></div>
        </div>
        <div v-if="dimensions" class="dimension-list">
          <div v-for="item in dimensions" :key="item.label" class="dimension-row">
            <span>{{ item.label }}</span><i><b :style="{ width: `${item.value}%` }" /></i><strong>{{ item.value }}</strong>
          </div>
        </div>
        <p v-else class="score-empty">完成一次简历分析后，这里会显示真实评估结果。</p>
      </div>
      <div class="orbit orbit-one" /><div class="orbit orbit-two" />
    </section>

    <div class="dashboard-grid">
      <section class="surface task-surface">
        <div class="section-heading"><div><p class="eyebrow">YOUR NEXT STEP</p><h2>今天，从这里开始</h2></div><router-link to="/history">查看全部任务 <span aria-hidden="true">→</span></router-link></div>
        <div v-if="todoLoading" class="task-state">正在整理今天的任务…</div>
        <div v-else-if="todoError" class="task-state task-error"><span>{{ todoError }}</span><button type="button" @click="loadTodo">重试</button></div>
        <div v-else-if="tasks.length" class="task-list">
          <router-link v-for="(task, index) in tasks.slice(0, 3)" :key="task.id ?? `${task.title}-${index}`" class="task-item" :to="task.to">
            <span class="task-icon" aria-hidden="true"><svg viewBox="0 0 24 24" fill="none"><path :d="task.to.startsWith('/resume') ? 'M14 2H6a2 2 0 0 0-2 2v16h16V8zm0 0v6h6M8 13h8M8 17h8' : task.to.startsWith('/jobs') ? 'M3 3l18 18m-6-9 6-9-9 6M2 22h20' : 'M12 8v4l3 3M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z' " stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round"/></svg></span><span class="task-text"><b>{{ task.title }}</b><small>{{ task.description }}</small></span>
            <span class="task-status" :class="{ done: task.done }">{{ task.done ? '已完成' : '继续' }} <i aria-hidden="true">↗</i></span>
          </router-link>
        </div>
        <div v-else class="task-empty"><span class="empty-symbol" aria-hidden="true"><svg viewBox="0 0 24 24" fill="none"><path d="M12 5v14M5 12h14" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/></svg></span><b>今天还没有安排任务</b><small>从简历、面试练习或岗位探索开始，建立自己的节奏。</small><router-link to="/interview">开始准备 <i aria-hidden="true">→</i></router-link></div>
      </section>

      <section class="surface applications-surface">
        <div class="section-heading"><div><p class="eyebrow">APPLICATIONS</p><h2>投递进展</h2></div><router-link to="/applications">打开看板 <span aria-hidden="true">→</span></router-link></div>
        <div v-if="applicationsLoading" class="task-state">正在加载投递记录…</div>
        <div v-else-if="applications.length" class="application-list">
          <div v-for="app in applications.slice(0, 4)" :key="app.id" class="application-row">
            <span class="company-mark">{{ (app.companyName || '岗').slice(0, 1) }}</span><span class="company-meta"><b>{{ app.companyName || '未填写公司' }}</b><small>{{ app.title }}<template v-if="app.location"> · {{ app.location }}</template></small></span><span class="stage-tag" :class="stageClass(app.status)">{{ statusLabel(app.status) }}</span>
          </div>
        </div>
        <div v-else class="application-empty"><span class="empty-symbol" aria-hidden="true">↗</span><b>你的投递记录会显示在这里</b><small>先逛逛岗位，遇到合适的机会再加入看板。</small><router-link to="/jobs">发现机会 <i aria-hidden="true">→</i></router-link></div>
      </section>
    </div>

    <div class="dashboard-grid secondary-grid">
      <section class="surface rhythm-surface">
        <div class="section-heading"><div><p class="eyebrow">PRACTICE RHYTHM</p><h2>练习节奏</h2></div><router-link to="/history">面试历史 <span aria-hidden="true">→</span></router-link></div>
        <div class="rhythm-summary"><span class="rhythm-number">{{ sessionCount }}</span><span>次<br>累计练习</span><span class="rhythm-divider"/><span class="rhythm-note">{{ sessionCount ? '每一次练习，都在积累下一次从容。' : '开始一次模拟面试，建立你的练习记录。' }}</span></div>
        <router-link class="rhythm-cta" to="/interview">{{ sessionCount ? '继续练习' : '开始第一次练习' }} <span aria-hidden="true">↗</span></router-link>
      </section>
      <section class="surface shortcuts-surface">
        <div class="section-heading"><div><p class="eyebrow">YOUR TOOLKIT</p><h2>求职工具</h2></div></div>
        <div class="shortcut-grid">
          <router-link v-for="item in shortcuts" :key="item.to" :to="item.to" class="shortcut-item"><span aria-hidden="true"><svg viewBox="0 0 24 24" fill="none"><path :d="item.to === '/resume' ? 'M14 2H6a2 2 0 0 0-2 2v16h16V8zm0 0v6h6M8 13h8M8 17h8' : item.to === '/career' ? 'M12 2v4m0 12v4m-10-10h4m12 0h4M5 5l3 3m8 8 3 3M19 5l-3 3m-8 8-3 3m3-7a4 4 0 1 0 8 0 4 4 0 0 0-8 0z' : item.to === '/knowledge' ? 'M4 19.5A2.5 2.5 0 0 1 6.5 17H20M6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5v-15z' : 'M8 2v4m8-4v4M3 10h18M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z'" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"/></svg></span><b>{{ item.label }}</b><small>{{ item.detail }}</small><i aria-hidden="true">↗</i></router-link>
        </div>
      </section>
    </div>
    <footer class="closing-note"><span aria-hidden="true">✳</span> 为你的下一步，<b>认真准备。</b></footer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import api from '../api'
import { authState } from '../auth'
import { buildTodoView, type TodoTodayResponse } from '../utils/todo'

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
const todayLabel = new Intl.DateTimeFormat('zh-CN', { weekday: 'long', month: 'long', day: 'numeric' }).format(now)
const todoLoading = ref(true)
const todoError = ref('')
const todoData = ref<TodoTodayResponse | null>(null)
const applicationsLoading = ref(true)
const applications = ref<ApplicationItem[]>([])
const sessionCount = ref(0)
const score = ref<number | null>(null)
const scoreAt = ref('')
const dimensions = ref<Array<{ label: string; value: number }> | null>(null)
const tasks = computed(() => buildTodoView(todoData.value).groups.flatMap((group) => group.items.map((item) => {
  const to = item.route || '/interview'
  return { id: item.id, title: item.title, description: item.subtitle || item.reason || group.label, done: false, to, icon: to.startsWith('/resume') ? '▤' : to.startsWith('/jobs') ? '⌕' : '◉' }
})))
const scoreLabel = computed(() => score.value == null ? '—' : String(score.value))
const scoreDescription = computed(() => score.value == null ? '从一个小目标开始' : score.value >= 80 ? '状态不错，继续保持' : '稳步积累，继续前进')
const scoreSubline = computed(() => score.value == null ? '完成简历分析，建立准备度基线' : scoreAt.value ? '简历评估 · ' + new Date(scoreAt.value).toLocaleDateString('zh-CN') : '来自最近一次简历评估')
const readinessHint = computed(() => score.value == null ? '等待首次评估' : '根据最近评估更新')
const ringStyle = computed(() => ({ background: `conic-gradient(var(--brand-primary) ${score.value ?? 0}%, var(--wb-hero-border) ${score.value ?? 0}%)` }))
const shortcuts = [
  { to: '/resume', label: '简历诊断', detail: '打磨经历表达', icon: '▤' },
  { to: '/career', label: '求职规划', detail: '规划下一步', icon: '↗' },
  { to: '/knowledge', label: '面试知识库', detail: '查找准备资料', icon: '✳' },
  { to: '/learning', label: '学习中心', detail: '持续积累技能', icon: '⌘' },
]
function statusLabel(status?: string) { return ({ PLANNED: '待投递', APPLIED: '已投递', VIEWED: '已查看', INTERVIEW: '面试中', OFFER: '已获 Offer', REJECTED: '未通过', WITHDRAWN: '已结束' } as Record<string, string>)[status || ''] || status || '跟进中' }
function stageClass(status?: string) { return status === 'INTERVIEW' || status === 'OFFER' ? 'stage-active' : status === 'VIEWED' ? 'stage-viewed' : '' }
async function loadTodo() {
  todoLoading.value = true; todoError.value = ''
  try {
    todoData.value = await api.get('/api/todo/today', { params: { days: 3 } }) as unknown as TodoTodayResponse
  } catch { todoError.value = '今日任务暂时无法加载。'; }
  finally { todoLoading.value = false }
}
onMounted(async () => {
  if (!authState.token) {
    todoLoading.value = false
    applicationsLoading.value = false
    return
  }
  void loadTodo()
  const jobs = api.get('/api/application/list').then((raw) => {
    const data = raw as unknown as { items?: ApplicationItem[] }
    applications.value = Array.isArray(data) ? data as unknown as ApplicationItem[] : Array.isArray(data?.items) ? data.items : []
  }).catch(() => { applications.value = [] }).finally(() => { applicationsLoading.value = false })
  const stats = Promise.all([api.get('/api/resume/history').catch(() => []), api.get('/api/session/list').catch(() => [])]).then(([resumeRaw, sessionRaw]) => {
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
  })
  await Promise.all([jobs, stats])
})
</script>

<style scoped>
.workspace-home{max-width:1080px;margin:auto;padding:27px clamp(24px,4.3vw,70px) 38px;color:var(--c-text);font-family:var(--font-sans)}
.workspace-topline{height:43px;display:flex;align-items:center;justify-content:space-between;margin-bottom:34px}.breadcrumb{font-size:12px;color:var(--c-text-tertiary)}.breadcrumb span{padding:0 9px;color:var(--c-border-strong)}.breadcrumb b{font-weight:600;color:var(--c-text)}.today-label{display:flex;align-items:center;gap:8px;color:var(--c-text-tertiary);font-size:12px}.today-dot{width:7px;height:7px;background:var(--c-accent);border-radius:50%}.welcome-block{display:flex;align-items:flex-end;justify-content:space-between;gap:18px;margin-bottom:25px}.eyebrow{margin:0 0 7px;color:var(--wb-hero-ink);font-size:10px;font-weight:700;letter-spacing:.14em}.welcome-block h1{margin:0;font:700 clamp(29px,3vw,39px)/1.2 var(--font-title);letter-spacing:-.05em;color:var(--c-text)}.welcome-block h1 i{font-style:normal;color:var(--c-accent)}.welcome-copy{margin:8px 0 0;color:var(--c-text-tertiary);font-size:13px}.momentum-chip{display:flex;align-items:center;gap:8px;padding:9px 13px;background:var(--c-surface);border:1px solid var(--c-border);border-radius:var(--radius-full);color:var(--c-text-secondary);font-size:11px;white-space:nowrap}.momentum-chip span{color:var(--c-accent);font-size:15px}
.focus-card{position:relative;isolation:isolate;overflow:hidden;display:grid;grid-template-columns:1.06fr .94fr;gap:24px;align-items:center;min-height:250px;margin-bottom:18px;padding:30px 35px;border-radius:var(--radius-2xl);background:var(--wb-hero)}.focus-card:before,.focus-card:after{position:absolute;z-index:-1;content:'';border:1px solid var(--wb-hero-border);border-radius:50%;pointer-events:none}.focus-card:before{width:310px;height:310px;right:12%;top:-174px}.focus-card:after{width:380px;height:380px;right:9%;top:-211px}.focus-copy{position:relative;z-index:1}.focus-pill{display:inline-flex;align-items:center;gap:7px;padding:6px 10px;border-radius:var(--radius-full);background:var(--brand-primary-100);color:var(--wb-hero-ink);font-size:10px;font-weight:700}.focus-pill span{color:var(--c-accent)}.focus-copy h2{margin:15px 0 6px;font:700 25px/1.35 var(--font-title);letter-spacing:-.04em;color:var(--c-text)}.focus-copy>p{margin:0;color:var(--c-text-secondary);font-size:12px}.focus-actions{display:flex;align-items:center;gap:16px;margin-top:20px}.primary-action{padding:11px 15px;border-radius:var(--radius-md);background:var(--wb-sidebar);box-shadow:var(--shadow-sm);color:var(--wb-sidebar-text);font-size:11px;font-weight:700}.primary-action:hover{background:var(--brand-primary-hover);color:var(--c-on-primary);transform:translateY(-1px)}.primary-action span{margin-left:8px}.quiet-action{color:var(--wb-hero-ink);font-size:11px;font-weight:700}.readiness-card{position:relative;z-index:1;justify-self:end;width:min(365px,100%);padding:18px 19px;border:1px solid var(--wb-glass-border);border-radius:var(--radius-xl);background:var(--wb-glass);box-shadow:0 10px 26px var(--wb-shadow);backdrop-filter:blur(10px);transform:rotate(.8deg)}.readiness-head{display:flex;align-items:center;justify-content:space-between;gap:10px;font-size:11px}.readiness-head span{color:var(--c-text-tertiary);font-size:9px;font-weight:400}.readiness-score{display:flex;align-items:center;gap:13px;margin:16px 0 12px}.score-ring{position:relative;display:grid;width:62px;height:62px;flex:none;place-items:center;border-radius:50%;background:conic-gradient(var(--brand-primary) 0%,var(--wb-hero-border) 0%)}.score-ring:before{position:absolute;inset:6px;border-radius:50%;background:var(--wb-glass);content:''}.score-ring b{position:relative;color:var(--brand-primary);font:800 17px var(--font-mono)}.readiness-score strong{font-size:11px}.readiness-score small{display:block;margin-top:4px;color:var(--c-text-tertiary);font-size:9px}.dimension-list{display:grid;gap:7px}.dimension-row{display:grid;grid-template-columns:67px 1fr 22px;align-items:center;gap:8px;color:var(--c-text-tertiary);font-size:9px}.dimension-row i{height:5px;overflow:hidden;border-radius:var(--radius-full);background:var(--wb-hero-border)}.dimension-row i b{display:block;height:100%;border-radius:var(--radius-full);background:var(--brand-primary)}.dimension-row strong{text-align:right;color:var(--c-text-secondary);font-size:9px}.score-empty{margin:0;color:var(--c-text-tertiary);font-size:10px;line-height:1.55}
.dashboard-grid{display:grid;grid-template-columns:1.45fr 1fr;gap:18px}.secondary-grid{grid-template-columns:1fr 1fr;margin-top:18px}.surface{min-width:0;padding:19px 20px;border:1px solid var(--c-border);border-radius:var(--radius-xl);background:var(--c-surface);box-shadow:var(--shadow-xs)}.section-heading{display:flex;align-items:center;justify-content:space-between;gap:12px;margin-bottom:16px}.section-heading .eyebrow{margin-bottom:3px}.section-heading h2{margin:0;color:var(--c-text);font-size:14px;font-weight:700;letter-spacing:-.025em}.section-heading>a{color:var(--c-text-tertiary);font-size:10px;font-weight:600;white-space:nowrap}.section-heading>a:hover{color:var(--brand-primary)}.section-heading>a span{margin-left:3px}.task-list{display:grid}.task-item{display:flex;align-items:center;gap:12px;min-height:65px;padding:9px 0;border-bottom:1px solid var(--c-border-light);color:inherit}.task-item:last-child{border-bottom:0}.task-icon{display:grid;width:32px;height:32px;flex:none;place-items:center;border-radius:var(--radius-md);background:var(--brand-primary-50);color:var(--brand-primary);font-size:15px}.task-text{display:grid;min-width:0;gap:2px}.task-text b,.company-meta b{overflow:hidden;color:var(--c-text);font-size:11px;text-overflow:ellipsis;white-space:nowrap}.task-text small,.company-meta small{overflow:hidden;color:var(--c-text-tertiary);font-size:9px;text-overflow:ellipsis;white-space:nowrap}.task-status{margin-left:auto;color:var(--c-warning);font-size:9px;white-space:nowrap}.task-status.done{color:var(--c-success)}.task-status i{margin-left:4px;font-style:normal}.task-state{padding:22px 4px;color:var(--c-text-tertiary);font-size:11px}.task-error{display:flex;align-items:center;justify-content:space-between;gap:10px}.task-error button{padding:7px 12px;border:1px solid var(--c-border);border-radius:var(--radius-md);background:var(--c-surface);color:var(--brand-primary)}.task-empty,.application-empty{display:grid;justify-items:start;gap:6px;padding:17px 2px}.task-empty>span,.empty-symbol{display:grid;width:34px;height:34px;place-items:center;border-radius:var(--radius-md);background:var(--brand-primary-50);color:var(--brand-primary)}.task-empty>b,.application-empty>b{font-size:11px}.task-empty>small,.application-empty>small{max-width:330px;color:var(--c-text-tertiary);font-size:10px;line-height:1.6}.task-empty>a,.application-empty>a{margin-top:3px;color:var(--brand-primary);font-size:10px;font-weight:700}.application-list{display:grid}.application-row{display:grid;grid-template-columns:35px minmax(0,1fr) auto;align-items:center;gap:10px;padding:8px 0;border-bottom:1px solid var(--c-border-light)}.application-row:last-child{border:0}.company-mark{display:grid;width:32px;height:32px;place-items:center;border-radius:var(--radius-md);background:var(--brand-primary-50);color:var(--brand-primary);font-size:13px;font-weight:800}.company-meta{display:grid;min-width:0;gap:2px}.stage-tag{padding:5px 8px;border-radius:var(--radius-full);background:var(--c-bg-alt);color:var(--c-text-secondary);font-size:9px;white-space:nowrap}.stage-active{background:var(--c-success-light);color:var(--c-success)}.stage-viewed{background:var(--c-info-light);color:var(--c-info)}.application-empty{padding-top:13px}.rhythm-summary{display:flex;align-items:center;gap:12px;padding:8px 2px 16px}.rhythm-number{color:var(--brand-primary);font:700 37px/1 var(--font-title);letter-spacing:-.06em}.rhythm-summary>span:nth-child(2){color:var(--c-text-tertiary);font-size:9px;line-height:1.5}.rhythm-divider{width:1px;height:35px;margin:0 4px;background:var(--c-border)}.rhythm-note{max-width:190px;color:var(--c-text-secondary);font-size:10px;line-height:1.6}.rhythm-cta{display:inline-flex;align-items:center;gap:8px;padding:9px 12px;border-radius:var(--radius-md);background:var(--brand-primary-50);color:var(--brand-primary);font-size:10px;font-weight:700}.shortcut-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:8px}.shortcut-item{position:relative;display:grid;min-height:78px;align-content:start;gap:3px;padding:11px;border:1px solid var(--c-border-light);border-radius:var(--radius-lg);background:var(--c-bg);color:var(--c-text)}.shortcut-item>span{position:absolute;top:10px;right:10px;color:var(--brand-primary);font-size:14px}.shortcut-item>b{font-size:10px}.shortcut-item>small{color:var(--c-text-tertiary);font-size:9px}.shortcut-item>i{position:absolute;right:10px;bottom:8px;color:var(--c-text-quaternary);font-size:11px;font-style:normal}.shortcut-item:hover{border-color:var(--brand-primary-200);transform:translateY(-1px)}.closing-note{display:flex;align-items:center;justify-content:center;gap:8px;margin-top:23px;color:var(--c-text-quaternary);font-size:10px}.closing-note b{color:var(--brand-primary);font-weight:600}
@media(max-width:1023px){.workspace-home{padding-inline:26px}.focus-card{grid-template-columns:1fr 1fr}.dashboard-grid{grid-template-columns:1fr}.secondary-grid{grid-template-columns:1fr 1fr}}
@media(max-width:768px){.workspace-home{padding:18px 16px 34px}.workspace-topline{margin-bottom:23px}.today-label{font-size:10px}.welcome-block{align-items:flex-start;margin-bottom:18px}.welcome-block h1{font-size:28px}.welcome-copy{font-size:12px}.momentum-chip{display:none}.focus-card{display:block;min-height:0;padding:22px 20px 19px}.focus-copy h2{font-size:21px}.focus-actions{gap:12px;margin-top:17px}.primary-action{padding:11px 12px}.quiet-action{font-size:10px}.readiness-card{width:100%;margin-top:22px;transform:none}.focus-card:before{right:-175px}.focus-card:after{right:-205px}.dashboard-grid,.secondary-grid{grid-template-columns:1fr;gap:12px}.surface{padding:16px}.secondary-grid{margin-top:12px}.task-item{min-height:62px}.section-heading h2{font-size:13px}.closing-note{margin-top:18px}}
@media(prefers-reduced-motion:reduce){.primary-action,.shortcut-item{transition:none}}
</style>
