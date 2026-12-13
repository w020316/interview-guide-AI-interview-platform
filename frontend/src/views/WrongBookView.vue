<template>
  <div class="book-page">
    <header class="page-header head-row">
      <div>
        <h1>错题本</h1>
        <p>评分低于阈值的题目，重点回顾薄弱题型</p>
      </div>
      <div class="head-actions">
        <BaseButton v-if="items.length" variant="ghost" :disabled="exporting" @click="exportMd">
          {{ exporting ? '导出中…' : '导出 Markdown' }}
        </BaseButton>
        <BaseButton v-if="items.length" variant="ghost" :disabled="exporting" @click="exportCsv">
          {{ exporting ? '导出中…' : '导出 CSV' }}
        </BaseButton>
        <BaseButton v-if="items.length" variant="gradient" @click="retryWeak">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path d="M12 5v14M5 12h14" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
          </svg>
          针对错题重新练习
        </BaseButton>
      </div>
    </header>

    <!-- 阈值筛选 -->
    <section class="filter-bar fade-in-up">
      <span class="filter-label">错题阈值：</span>
      <div class="filter-chips">
        <button
          v-for="t in [50, 60, 70]"
          :key="t"
          :class="{ active: threshold === t }"
          @click="threshold = t"
        >
          低于 {{ t }} 分
        </button>
      </div>
      <span class="filter-note">共 {{ total }} 道错题</span>
    </section>

    <!-- 加载骨架 -->
    <div v-if="loading" class="list">
      <div v-for="i in 3" :key="i" class="book-card skeleton-card">
        <div class="skeleton skeleton-line w-70"></div>
        <div class="skeleton skeleton-line w-40"></div>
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
      <div class="empty-desc">错题数据加载失败，通常是服务暂时波动，请稍后重试</div>
      <button class="retry-btn" @click="load">重新加载</button>
    </div>
    <div v-else-if="!items.length" class="empty-state fade-in">
      <div class="empty-icon-wrap">
        <svg width="22" height="22" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M20.84 4.61a5.5 5.5 0 0 0-7.78 0L12 5.67l-1.06-1.06a5.5 5.5 0 0 0-7.78 7.78l1.06 1.06L12 21.23l7.78-7.78 1.06-1.06a5.5 5.5 0 0 0 0-7.78z"
            stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
      </div>
      <div class="empty-title">太棒了，没有错题</div>
      <div class="empty-desc">当前阈值下暂无低分题目，继续加油</div>
      <BaseButton variant="gradient" @click="$router.push('/interview')">再来一场面试</BaseButton>
    </div>

    <!-- 错题列表 -->
    <div v-else class="list" v-auto-animate>
      <div v-for="(q, idx) in items" :key="q.id" class="book-card fade-in-up">
        <div class="book-head">
          <div class="book-index">{{ idx + 1 }}</div>
          <div class="book-content">
            <div class="book-question">{{ q.question }}</div>
            <div class="book-tags">
              <BaseTag v-if="q.category" variant="info" size="sm">{{ q.category }}</BaseTag>
              <BaseTag v-if="q.difficulty" :variant="difficultyVariant(q.difficulty)" size="sm">{{ difficultyText(q.difficulty) }}</BaseTag>
              <BaseTag v-if="q.evaluationScore != null" variant="danger" size="sm">得分 {{ q.evaluationScore }}</BaseTag>
            </div>
          </div>
          <FavoriteToggle
            :question-id="q.id"
            :question="q.question"
            :category="q.category"
            :difficulty="q.difficulty"
            :reference-answer="q.referenceAnswer"
            :user-answer="q.userAnswer"
            :evaluation-score="q.evaluationScore"
            :session-id="q.sessionId"
          />
        </div>
        <div class="book-meta">
          <span>岗位：{{ q.jobDescription || '未指定' }}</span>
        </div>
        <div class="book-body">
          <div v-if="q.userAnswer" class="block">
            <div class="block-label">我的回答</div>
            <div class="block-text">{{ q.userAnswer }}</div>
          </div>
          <div v-if="q.referenceAnswer" class="block">
            <div class="block-label">参考答案</div>
            <div class="block-text ref">{{ q.referenceAnswer }}</div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import api, { getErrMessage } from '../api'
import { BaseButton, BaseTag, FavoriteToggle } from '../components'
import { extractWeakCategories, mostFrequentJob } from '../utils/weakCategories'
import { createLatestGuard } from '../utils/latestRequest'
import { wrongBookFileName, wrongBookToCsv, wrongBookToMarkdown, type WrongQuestionExportItem } from '../utils/wrongBookExport'

interface WrongQuestion {
  id: number
  question: string
  category?: string | null
  difficulty?: string | null
  userAnswer?: string | null
  referenceAnswer?: string | null
  evaluationScore?: number | null
  sessionId?: string | null
  jobDescription?: string | null
}

const router = useRouter()

const threshold = ref(60)
const items = ref<WrongQuestion[]>([])
const total = ref(0)
const loadError = ref(false)
const loading = ref(true)

onMounted(() => load())

watch(threshold, () => load())

/** C1：拖动分数阈值会连续触发 load，先发后至的旧结果不得覆盖新阈值下的错题 */
const loadGuard = createLatestGuard()

async function load() {
  const ticket = loadGuard.begin()
  loading.value = true
  try {
    const data = (await api.get('/api/knowledge/wrong-questions', {
      params: { threshold: threshold.value },
    })) as unknown as { total?: number; questions?: WrongQuestion[] }
    if (!loadGuard.isLatest(ticket)) return
    items.value = data?.questions || []
    total.value = data?.total || items.value.length
    // 失败后成功重载必须能收起错误态，否则一次抖动会永久留下「加载失败」面板
    loadError.value = false
  } catch (e: unknown) {
    if (!loadGuard.isLatest(ticket)) return
    loadError.value = true
    ElMessage.error(getErrMessage(e, '加载错题失败'))
  } finally { if (loadGuard.isLatest(ticket)) loading.value = false }
}

/**
 * 针对错题重新练习：
 * 聚合错题中最薄弱的前 3 个分类作为聚焦项，并带上出现最多的岗位，
 * 携带 query 跳转到面试准备页，由 InterviewView 预填岗位并聚焦薄弱分类出题。
 */
function retryWeak() {
  if (!items.value.length) {
    ElMessage.warning('当前阈值下暂无错题可重练')
    return
  }
  const focus = extractWeakCategories(items.value)
  const job = mostFrequentJob(items.value)
  if (!focus.length) {
    ElMessage.warning('错题缺少分类信息，无法聚焦薄弱项')
    return
  }
  const query: Record<string, string> = { focus: focus.join(',') }
  if (job) query.job = job
  router.push({ path: '/interview', query })
}

function difficultyVariant(d: string) {
  if (d === 'HARD') return 'danger'
  if (d === 'MEDIUM') return 'warning'
  return 'success'
}
function difficultyText(d: string) {
  if (d === 'HARD') return '困难'
  if (d === 'MEDIUM') return '中等'
  return '简单'
}

// ── 导出（v1.102.0，缺失功能清单 #7：错题本 Markdown/CSV 导出） ────────────
// 数据已整页加载在浏览器，纯前端生成文件即可，无需再打后端。
const exporting = ref(false)

function downloadBlob(content: string, filename: string, mime: string) {
  const url = URL.createObjectURL(new Blob([content], { type: mime }))
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  a.click()
  URL.revokeObjectURL(url)
}

async function exportBook(kind: 'md' | 'csv') {
  if (!items.value.length) {
    ElMessage.warning('当前阈值下暂无错题可导出')
    return
  }
  exporting.value = true
  try {
    const rows: WrongQuestionExportItem[] = items.value
    if (kind === 'md') {
      downloadBlob(wrongBookToMarkdown(rows, threshold.value),
        wrongBookFileName(threshold.value, 'md'), 'text/markdown;charset=utf-8')
    } else {
      downloadBlob(wrongBookToCsv(rows),
        wrongBookFileName(threshold.value, 'csv'), 'text/csv;charset=utf-8')
    }
    ElMessage.success(`已导出 ${rows.length} 道错题`)
  } finally {
    exporting.value = false
  }
}

function exportMd() { return exportBook('md') }
function exportCsv() { return exportBook('csv') }
</script>

<style scoped>
.book-page { max-width: 900px; margin: 0 auto; }
.page-header { margin-bottom: 24px; }
.page-header h1 { font-size: 28px; font-weight: 700; color: var(--c-text); margin: 0 0 6px; letter-spacing: -0.5px; }
.page-header p { font-size: 14px; color: var(--c-text-secondary); margin: 0; }

/* margin-bottom 18 → 16：全站纵向节奏走 4/8 栅格，18 会让筛选条与列表差半格 */
.filter-bar { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; background: var(--c-surface); border: 1px solid var(--c-border-light); border-radius: var(--radius-lg); padding: 14px 18px; margin-bottom: 16px; box-shadow: var(--shadow-sm); }
.filter-label { font-size: 13px; color: var(--c-text-secondary); }
/* 切换控件 · 独立胶囊按钮（DESIGN.md §5「带计数的筛选」idiom）
 * v1.66.3：由 .radio-row / .radio-chip 收敛而来 —— 此前是第 4 种写法，
 * 与 JobsView 的 .filter-chips 同形态却各起一名，命名掩盖了「同一 idiom」。 */
.filter-chips { display: flex; gap: 8px; flex-wrap: wrap; }
.filter-chips button { padding: 8px 18px; font-size: 14px; color: var(--c-text); background: transparent; border: 1px solid var(--c-border); border-radius: var(--radius-full); cursor: pointer; transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast); }
.filter-chips button:hover { border-color: var(--brand-primary); color: var(--brand-primary); }
.filter-chips button.active { background: var(--brand-primary); border-color: var(--brand-primary); color: var(--c-on-primary); }
.filter-note { margin-left: auto; font-size: 12px; color: var(--c-text-tertiary); }

.list { display: flex; flex-direction: column; gap: 12px; }

.book-card { background: var(--c-surface); border: 1px solid var(--c-border-light); border-radius: var(--radius-lg); box-shadow: var(--shadow-sm); padding: 18px 20px; }
.book-head { display: flex; gap: 14px; align-items: flex-start; }
.book-index { flex-shrink: 0; width: 26px; height: 26px; background: var(--c-danger-light); color: var(--c-danger); border-radius: 50%; font-size: 12px; font-weight: 700; display: flex; align-items: center; justify-content: center; }
.book-content { flex: 1; min-width: 0; }
.book-question { font-family: var(--font-title); font-size: 15px; font-weight: 600; color: var(--c-text); line-height: 1.5; margin-bottom: 8px; }
.book-tags { display: flex; gap: 8px; flex-wrap: wrap; }
.book-meta { margin: 10px 0 0 40px; font-size: 12px; color: var(--c-text-tertiary); }
.book-body { margin: 12px 0 0 40px; display: flex; flex-direction: column; gap: 12px; border-top: 1px dashed var(--c-border); padding-top: 12px; }
.block-label { font-size: 12px; font-weight: 600; color: var(--c-text-tertiary); margin-bottom: 4px; }
.block-text { font-size: 13px; line-height: 1.7; color: var(--c-text-secondary); white-space: pre-wrap; }
.block-text.ref { color: var(--c-info); }

.skeleton-card { padding: 18px 20px; }
.skeleton { background: linear-gradient(90deg, var(--c-bg-alt) 25%, var(--c-border-light) 37%, var(--c-bg-alt) 63%); background-size: 400% 100%; animation: skeleton-loading 1.4s ease infinite; border-radius: var(--radius-sm); }
.skeleton-line { height: 14px; margin-bottom: 8px; }
.skeleton-line.w-70 { width: 70%; }
.skeleton-line.w-40 { width: 40%; }
.skeleton-line:last-child { margin-bottom: 0; }
@keyframes skeleton-loading { 0% { background-position: 100% 50%; } 100% { background-position: 0 50%; } }

.empty-state { text-align: center; padding: 64px 24px; background: var(--c-surface); border: 1px solid var(--c-border-light); border-radius: var(--radius-lg); box-shadow: var(--shadow-sm); }
.empty-title { font-size: 18px; font-weight: 600; color: var(--c-text); margin-bottom: 6px; }
.empty-desc { font-size: 14px; color: var(--c-text-tertiary); margin-bottom: 24px; }

.head-actions { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; }

@media (max-width: 640px) {
  .book-head { flex-wrap: wrap; }
  .book-meta, .book-body { margin-left: 0; }
}

.retry-btn { padding: 8px 20px; border: 1px solid var(--c-accent); background: transparent; color: var(--c-accent); border-radius: var(--radius-md); cursor: pointer; font-size: 14px; transition: color 0.2s, background-color 0.2s, border-color 0.2s, box-shadow 0.2s, transform 0.2s, opacity 0.2s; }
.retry-btn:hover { background: var(--c-accent-soft); }
</style>