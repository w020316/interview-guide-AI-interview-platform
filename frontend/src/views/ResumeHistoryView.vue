<template>
  <div class="resume-history-page">
    <WorkspaceLead chapter="简历工坊" title="简历历史" scene="paper"
      summary="对比不同版本的评分和建议，找到还需要修改的地方。">
      <div class="lead-actions">
        <button type="button" class="back-history-btn" @click="router.push('/resume')">
          <svg width="15" height="15" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path d="M19 12H5M11 6l-6 6 6 6" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
          返回简历分析
        </button>
        <button v-if="!compareMode" type="button" class="compare-toggle" @click="onCompareEntryClick">
          多版本对比
        </button>
      </div>
    </WorkspaceLead>

    <!-- 入口可发现性：不足两份时也显示入口并说明条件，不再把按钮整个隐藏 -->
    <p v-if="!loading && !compareMode && resumes.length < 2" class="compare-need-hint">
      版本对比需至少 2 份简历分析记录（当前 {{ resumes.length }} 份）——再分析一份修改后的简历即可勾选两份对比评分与建议变化。
    </p>
    <div v-if="compareEntryNote" class="compare-entry-note" role="status">
      <span>{{ compareEntryNote }}</span>
      <BaseButton variant="gradient" size="sm" @click="router.push('/resume')">去分析简历</BaseButton>
    </div>

    <!-- 对比模式工具条 -->
    <div v-if="compareMode" class="compare-bar" role="status">
      <span class="compare-hint">
        {{ selectedIds.length < 2 ? '选择两个版本进行对比' : '已选择 2 个版本，可开始对比' }}
      </span>
      <button class="compare-btn primary" :disabled="selectedIds.length !== 2 || compareLoading" @click="startCompare">
        {{ compareLoading ? '加载中…' : '开始对比' }}
      </button>
      <button class="compare-btn" @click="toggleCompareMode">取消</button>
    </div>

    <!-- 空状态 -->
    <div v-if="!loading && loadError" class="empty-state fade-in">
      <div class="empty-icon-wrap is-warn" aria-hidden="true">
        <svg width="22" height="22" viewBox="0 0 24 24" fill="none">
          <path d="M12 9v4 M12 17h.01 M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"
            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
      </div>
      <div class="empty-title">加载失败</div>
      <div class="empty-desc">简历历史加载失败，通常是服务暂时波动，请稍后重试</div>
      <button class="retry-btn" @click="loadResumes">重新加载</button>
    </div>
    <div v-else-if="!loading && !resumes.length" class="empty-state fade-in">
      <div class="empty-icon-wrap">
        <svg width="22" height="22" viewBox="0 0 24 24" fill="none">
          <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z M14 2v6h6 M9 13h6 M9 17h6"
            stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
      </div>
      <div class="empty-title">暂无简历分析记录</div>
      <div class="empty-desc">完成一次简历分析后，记录会出现在这里</div>
      <BaseButton variant="gradient" @click="router.push('/resume')">前往简历分析</BaseButton>
    </div>

    <!-- 加载骨架 -->
    <div v-if="loading" class="resume-list">
      <div v-for="i in 3" :key="i" class="skeleton-card">
        <div class="skeleton skeleton-line w-30"></div>
        <div class="skeleton skeleton-line w-60"></div>
        <div class="skeleton skeleton-line w-40"></div>
      </div>
    </div>

    <!-- 简历列表 -->
    <div v-else-if="resumes.length" class="resume-list">
      <div v-for="(r, idx) in resumes" :key="r.id"
           class="resume-card fade-in-up" :class="{ 'is-selected': compareMode && selectedIds.includes(r.id) }"
           :style="{ animationDelay: (idx * 80) + 'ms' }"
           @click="onCardClick(r)">
        <span v-if="compareMode" class="pick-dot" :class="{ on: selectedIds.includes(r.id) }" aria-hidden="true">
          <svg v-if="selectedIds.includes(r.id)" width="11" height="11" viewBox="0 0 24 24" fill="none">
            <path d="M20 6L9 17l-5-5" stroke="#fff" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
        </span>
        <div
          class="card-score"
          :class="{ 'is-failed': failedIds.has(r.id) }"
          :style="{ background: failedIds.has(r.id) ? 'var(--c-bg-alt)' : scoreBg(r.overallScore) }"
        >
          <span v-if="failedIds.has(r.id)" class="score-failed">解析失败</span>
          <template v-else>
            <span class="score-num">{{ r.overallScore ?? EMPTY }}</span>
            <span class="score-unit" v-if="r.overallScore != null">分</span>
          </template>
        </div>
        <div class="card-body">
          <div class="card-title">{{ getPreview(r) }}</div>
          <div class="card-meta">
            <span class="meta-tag">{{ r.targetJob || '未指定岗位' }}</span>
            <span class="meta-time">
              <svg width="13" height="13" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M12 8v4l3 3 M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z"
                  stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
              {{ fmtDate(r.createdAt) }}
            </span>
          </div>
        </div>
        <div class="card-action">
          <button v-if="!compareMode" class="card-del" type="button"
                  title="删除这份分析记录" aria-label="删除这份分析记录"
                  @click.stop="askDelete(r)">
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M3 6h18M8 6V4h8v2M19 6l-1 14H6L5 6" stroke="currentColor" stroke-width="2"
                    stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
          </button>
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none">
            <path d="M9 18l6-6-6-6" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
        </div>
      </div>
    </div>

    <!-- 详情弹窗 -->
    <div v-if="detailVisible" class="modal-backdrop" @click.self="detailVisible = false">
      <div class="modal fade-in-up">
        <div class="modal-header">
          <h3>简历分析详情</h3>
          <button class="modal-close" @click="detailVisible = false">×</button>
        </div>
        <div class="modal-body">
          <div v-if="detailLoading" class="loading">加载中…</div>
          <template v-else-if="detail">
            <!-- 失败态：AI 未能解析出结果时给出明确反馈，而不是渲染近乎空白的详情 -->
            <div v-if="detailFailed" class="analysis-failed">
              <div class="failed-icon" aria-hidden="true">
                <!-- R10-D03b：字符图标 ⚠ 换内联 SVG（与各页错误态同一路径） -->
                <svg width="32" height="32" viewBox="0 0 24 24" fill="none">
                  <path d="M12 9v4 M12 17h.01 M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"
                    stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
              </div>
              <div class="failed-title">本次分析未能生成有效结果</div>
              <div class="failed-desc">
                {{ parseError || 'AI 未能解析出有效的分析结果，请重新分析这份简历。' }}
              </div>
              <div class="failed-actions">
                <BaseButton variant="gradient" @click="router.push('/resume')">重新分析</BaseButton>
                <button class="failed-btn" @click="detailVisible = false">关闭</button>
              </div>
            </div>

            <template v-else>
              <div v-if="parsed.overallScore != null" class="detail-score-row">
                <div class="detail-score-circle" :style="{ '--score-color': scoreColor(parsed.overallScore) }">
                  <svg viewBox="0 0 120 120" class="score-svg">
                    <circle cx="60" cy="60" r="52" class="score-track" />
                    <circle cx="60" cy="60" r="52" class="score-fill"
                      :style="{ strokeDasharray: 327, strokeDashoffset: 327 - (327 * (parsed.overallScore || 0)) / 100 }" />
                  </svg>
                  <div class="score-value">
                    <span class="score-num">{{ parsed.overallScore }}</span>
                    <span class="score-unit">分</span>
                  </div>
                </div>
                <div>
                  <div class="detail-job">{{ detail.targetJob || '未指定岗位' }}</div>
                  <div class="detail-time">{{ fmtDate(detail.createdAt) }}</div>
                </div>
              </div>

              <div v-if="parsed.dimensions?.length" class="dim-list">
                <div v-for="(d, idx) in parsed.dimensions" :key="idx" class="dim-item">
                  <div class="dim-head">
                    <span class="dim-name">{{ d.name }}</span>
                    <!-- v1.65.1：判空 —— 与 ResumeView 口径一致，缺失时显示占位符而不是空白 -->
                    <span class="dim-score" :style="{ color: scoreColor(d.score) }">{{ d.score ?? EMPTY }}</span>
                  </div>
                  <div class="dim-bar">
                    <div class="dim-bar-fill" :style="{ width: (d.score || 0) + '%', background: scoreGradient(d.score) }"></div>
                  </div>
                  <!-- 规则化清单条目：与 ResumeView 同源（utils/resumeChecklist），
                       从落库的简历正文确定性计算，注入「含金量」维度；
                       正文缺失 / 非含金量维度时为空数组，不渲染。 -->
                  <ul v-if="dimChecklist(d.name).length" class="dim-issues">
                    <li v-for="(c, ci) in dimChecklist(d.name)" :key="ci" class="dim-issue">
                      <span class="issue-problem">{{ c.problem }}</span>
                      <span class="issue-advice">{{ c.advice }}</span>
                    </li>
                  </ul>
                  <p class="dim-suggestion">{{ d.suggestion }}</p>
                </div>
              </div>

              <div v-if="parsed.strengths?.length || parsed.improvements?.length" class="detail-grid">
                <div v-if="parsed.strengths?.length" class="detail-card detail-card-success">
                  <h4>优势</h4>
                  <ul>
                    <li v-for="(s, i) in parsed.strengths" :key="i">{{ s }}</li>
                  </ul>
                </div>
                <div v-if="parsed.improvements?.length" class="detail-card detail-card-warning">
                  <h4>改进建议</h4>
                  <ul>
                    <li v-for="(s, i) in parsed.improvements" :key="i">{{ s }}</li>
                  </ul>
                </div>
              </div>
            </template>

            <details class="raw-detail">
              <summary>查看原始返回 JSON</summary>
              <pre>{{ detail.analysisResult }}</pre>
            </details>
          </template>
        </div>
      </div>
    </div>

    <!-- 多版本对比弹窗（v1.25.0） -->
    <div v-if="compareOpen && compareData" class="modal-backdrop" @click.self="compareOpen = false">
      <div class="modal fade-in-up compare-modal">
        <div class="modal-header">
          <h3>简历版本对比</h3>
          <button class="modal-close" @click="compareOpen = false">×</button>
        </div>
        <div class="modal-body">
          <div class="cmp-versions">
            <div class="cmp-ver">
              <span class="cmp-tag">版本 A（较早）</span>
              <div class="cmp-job">{{ compareData.a.targetJob || '未指定岗位' }}</div>
              <div class="cmp-date">{{ fmtDate(compareData.a.createdAt || '') }}</div>
              <div class="cmp-score" :style="{ color: scoreColor(compareData.a.overallScore) }">
                {{ compareData.a.overallScore }}<small>分</small>
              </div>
            </div>
            <div class="cmp-arrow" :class="overallDir">
              {{ overallDiffText }}
            </div>
            <div class="cmp-ver">
              <span class="cmp-tag b">版本 B（较晚）</span>
              <div class="cmp-job">{{ compareData.b.targetJob || '未指定岗位' }}</div>
              <div class="cmp-date">{{ fmtDate(compareData.b.createdAt || '') }}</div>
              <div class="cmp-score" :style="{ color: scoreColor(compareData.b.overallScore) }">
                {{ compareData.b.overallScore }}<small>分</small>
              </div>
            </div>
          </div>

          <div class="cmp-dims">
            <div class="cmp-row cmp-head">
              <span>维度</span><span>版本 A</span><span>版本 B</span><span>变化</span>
            </div>
            <div v-for="row in compareResult.rows" :key="row.name" class="cmp-row">
              <span class="cmp-name">{{ row.name }}</span>
              <span :style="{ color: scoreColor(row.a ?? undefined) }">{{ row.a ?? EMPTY }}</span>
              <span :style="{ color: scoreColor(row.b ?? undefined) }">{{ row.b ?? EMPTY }}</span>
              <span class="cmp-diff" :class="row.better">
                {{ row.diff == null ? EMPTY : row.diff === 0 ? '持平' : (row.diff > 0 ? `+${row.diff}` : `${row.diff}`) }}
              </span>
            </div>
            <p v-if="!compareResult.rows.length" class="cmp-empty">两个版本均无维度明细，仅综合分可比</p>
          </div>

          <!-- 修改建议差异（副标题承诺对比「评分和建议」） -->
          <div class="cmp-sugg">
            <h4 class="cmp-sugg-title">修改建议对比</h4>
            <template v-if="compareResult.improvementChanges.hasSuggestionData">
              <div v-if="compareResult.improvementChanges.added.length" class="cmp-sugg-group">
                <p class="cmp-sugg-sub">新版本新增的建议（{{ compareResult.improvementChanges.added.length }} 条）</p>
                <ul><li v-for="(s, i) in compareResult.improvementChanges.added" :key="'a' + i">{{ s }}</li></ul>
              </div>
              <div v-if="compareResult.improvementChanges.removed.length" class="cmp-sugg-group">
                <p class="cmp-sugg-sub">较早版本提出、新版本已不再出现的建议（{{ compareResult.improvementChanges.removed.length }} 条）</p>
                <ul><li v-for="(s, i) in compareResult.improvementChanges.removed" :key="'r' + i">{{ s }}</li></ul>
              </div>
              <p v-if="!compareResult.improvementChanges.added.length && !compareResult.improvementChanges.removed.length" class="cmp-empty">
                两个版本的修改建议一致，没有新增或删减
              </p>
            </template>
            <p v-else class="cmp-empty">这两个历史记录未保存建议列表，暂只对比综合分与各维度评分</p>
          </div>

          <div v-if="summaryText" class="cmp-summary">{{ summaryText }}</div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import WorkspaceLead from '../components/WorkspaceLead.vue'
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import api, { getErrMessage } from '../api'
import { isConflictError } from '../utils/httpError'
import { repairAndCheck } from '../utils/jsonRepair'
import { compareResume, type ResumeVersion, type DimDiff } from '../utils/resumeCompare'
import { isParseFailed } from '../utils/resumeAnalysis'
import { checklistForDimension, type ResumeChecklistItem } from '../utils/resumeChecklist'
import { EMPTY } from '../utils/format'
import { getScoreColor, getScoreGradient } from '../utils/score'
import { BaseButton } from '../components'
import { asArray } from '../utils/safeData'

const router = useRouter()

interface Resume {
  id: number
  userId: string
  content: string
  fileUrl?: string
  targetJob?: string
  overallScore?: number | null
  analysisResult?: string
  createdAt: string
}

interface AnalysisResult {
  /** 综合分；缺失/无法解析时为 null（不要用 0 冒充「无评分」） */
  overallScore: number | null
  dimensions: Array<{ name: string; score: number; suggestion: string }>
  strengths: string[]
  improvements: string[]
}

const resumes = ref<Resume[]>([])
const loadError = ref(false)
const loading = ref(true)
const detailVisible = ref(false)
const detailLoading = ref(false)
const detail = ref<Resume | null>(null)
const parseError = ref('')

onMounted(() => loadResumes())

/**
 * 删除一条简历分析记录（G2）。
 *
 * <p>为什么要二次确认，而且第二段确认是分开的：后端在「该简历已派生出面试会话」时
 * 会返回 409 而不是直接删——因为 `interview_session.resume_id` 是没有 ON DELETE 的外键，
 * 静默级联会连带清掉用户真实的面试复盘。**先拒绝、再让用户明确同意**，
 * 比"点了删除就把面试记录一起干掉了"要安全得多。
 */
async function askDelete(r: Resume) {
  try {
    await ElMessageBox.confirm(
      '删除后不可恢复，这份分析记录会从历史中移除。',
      '删除这份简历记录？',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return // 用户取消（ElMessageBox 取消时 reject 一个 'cancel'）
  }
  await deleteResume(r, false)
}

async function deleteResume(r: Resume, cascade: boolean) {
  try {
    const res = (await api.delete(
      `/api/resume/${r.id}`,
      cascade ? { params: { cascade: true } } : undefined,
    )) as unknown as { deletedSessions?: number }
    const n = res?.deletedSessions ?? 0
    ElMessage.success(n > 0 ? `已删除，并清理 ${n} 场关联面试` : '已删除')
    await loadResumes()
  } catch (e: unknown) {
    if (!cascade && isConflictError(e)) {
      try {
        await ElMessageBox.confirm(
          `${getErrMessage(e, '这份简历已被面试引用')}。继续删除会同时清除这些面试记录（含题目与评分），不可恢复。`,
          '这份简历与面试记录关联',
          { confirmButtonText: '一并删除', cancelButtonText: '保留', type: 'warning' },
        )
      } catch {
        return
      }
      await deleteResume(r, true)
      return
    }
    ElMessage.error(getErrMessage(e, '删除失败，请稍后再试'))
  }
}

async function loadResumes() {  loading.value = true
  try {
    const data = await api.get('/api/resume/history') as unknown as Resume[]
    resumes.value = asArray<Resume>(data)
  } catch (e: unknown) {
    loadError.value = true
    ElMessage.error(getErrMessage(e, '加载简历历史失败'))
  } finally {
    loading.value = false
  }
}

async function openDetail(r: Resume) {
  detailVisible.value = true
  detail.value = null
  detailLoading.value = true
  parseError.value = ''
  try {
    const data = await api.get(`/api/resume/${r.id}`) as unknown as Resume
    // 加载详情后立即尝试修复，保证 parsed computed 能正常解析
    if (data.analysisResult) {
      const { repaired, valid } = repairAndCheck(data.analysisResult)
      if (valid && repaired !== data.analysisResult) {
        data.analysisResult = repaired // 用修复后的内容替换
      }
      if (!valid) {
        try {
          JSON.parse(data.analysisResult)
        } catch (e) {
          parseError.value = 'AI 返回内容无法解析为标准 JSON。错误：' + (e as Error).message
        }
      }
    }
    detail.value = data
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '加载详情失败'))
    detailVisible.value = false
  } finally {
    detailLoading.value = false
  }
}

/** 数字转换：无法解析为有限数字时返回 null（不要把缺失分数硬转成 0） */
function toScore(v: unknown): number | null {
  if (typeof v === 'number') return Number.isFinite(v) ? v : null
  if (typeof v === 'string' && v.trim() !== '') {
    const n = Number(v)
    return Number.isFinite(n) ? n : null
  }
  return null
}

const parsed = computed<AnalysisResult>(() => {
  if (!detail.value?.analysisResult) {
    return { overallScore: null, dimensions: [], strengths: [], improvements: [] }
  }
  try {
    const obj = JSON.parse(detail.value.analysisResult)
    const overallScore = toScore(obj.overallScore)
    const dimensions = Array.isArray(obj.dimensions) ? obj.dimensions.map((d: any) => ({
      name: String(d?.name ?? ''),
      score: toScore(d?.score) ?? 0,
      suggestion: String(d?.suggestion ?? ''),
    })) : []
    const strengths = Array.isArray(obj.strengths) ? obj.strengths.map((s: any) => String(s)) : []
    const improvements = Array.isArray(obj.improvements) ? obj.improvements.map((s: any) => String(s)) : []
    return { overallScore, dimensions, strengths, improvements }
  } catch {
    return { overallScore: null, dimensions: [], strengths: [], improvements: [] }
  }
})

/** 列表里哪些记录是「解析失败」——卡片渲染失败态而非「0 分」 */
const failedIds = computed(() => {
  const ids = new Set<number>()
  for (const r of resumes.value) {
    if (isParseFailed(r)) ids.add(r.id)
  }
  return ids
})

/** 当前详情是否为解析失败 */
const detailFailed = computed(() => isParseFailed(detail.value))

/* ── 规则化清单条目（vNext 叙事转向）──
 * 与 ResumeView 同源：从落库的简历正文（content）确定性计算，
 * 注入「含金量」维度。正文以「[上传文件] 」前缀标记来源，先剥掉再统计。 */

/** 详情对应的简历原文；缺失 / 空时为 ''，checklistForDimension 会安全返回空数组 */
const detailResumeText = computed(() => (detail.value?.content ?? '').replace(/^\[上传文件\]\s*/, ''))

/** 某维度应注入的规则化清单条目（仅含金量维度） */
function dimChecklist(name: string): ResumeChecklistItem[] {
  return checklistForDimension(name, detailResumeText.value)
}

function getPreview(r: Resume): string {
  if (!r.content) return '简历记录'
  const text = maskPii(r.content.replace(/^\[上传文件\]\s*/, ''))
  return text.length > 40 ? text.slice(0, 40) + '…' : text
}

/**
 * 卡片预览的 PII 遮挡（v1.106.1）。
 *
 * <p>简历原文里通常带手机号与邮箱，卡片预览会把它们直接铺在列表上——
 * 投屏、共享屏幕或截图分享时会泄露。这里只在**预览**里遮挡，
 * 点进详情仍展示原文（用户自己要看的完整内容不能丢）。
 */
function maskPii(text: string): string {
  return text
    .replace(/\b1[3-9]\d{9}\b/g, (m) => `${m.slice(0, 3)}****${m.slice(-4)}`)
    .replace(/[\w.+-]+@[\w-]+(\.[\w-]+)+/g, (m) => {
      const [user, domain] = m.split('@')
      const head = user.slice(0, Math.min(2, user.length))
      return `${head}***@${domain}`
    })
}

function fmtDate(dt: string): string {
  if (!dt) return EMPTY
  const d = new Date(dt)
  if (isNaN(d.getTime())) return EMPTY
  return d.toLocaleString('zh-CN', { hour12: false })
}

function scoreColor(s?: number | null): string {
  return getScoreColor(s)
}

function scoreGradient(s?: number | null): string {
  if (s == null) return 'var(--c-border)'
  return getScoreGradient(s)
}

function scoreBg(s?: number | null): string {
  if (s == null) return 'var(--c-bg-alt)'
  // 柔色底由评分令牌派生，随主题切换（历史实现写死 8 个浅色 hex，深色下会亮成一块）
  return `color-mix(in srgb, ${getScoreColor(s)} 14%, var(--c-bg-alt))`
}

// ── 多版本对比（v1.25.0）──
const compareMode = ref(false)
const selectedIds = ref<number[]>([])
const compareOpen = ref(false)
const compareLoading = ref(false)
const compareEntryNote = ref('')
const compareData = ref<{ a: ResumeVersion; b: ResumeVersion } | null>(null)

function toggleCompareMode() {
  compareMode.value = !compareMode.value
  selectedIds.value = []
  compareEntryNote.value = ''
}

function onCompareEntryClick() {
  if (resumes.value.length < 2) {
    compareEntryNote.value = `当前只有 ${resumes.value.length} 份简历分析记录，至少保存 2 份后才能对比。你可以修改简历后再做一次分析，两次评分与建议都会保留。`
    return
  }
  compareEntryNote.value = ''
  toggleCompareMode()
}

/** 对比模式下点击卡片切换选中态；普通模式打开详情 */
function onCardClick(r: Resume) {
  if (compareMode.value) {
    const arr = selectedIds.value
    const i = arr.indexOf(r.id)
    if (i >= 0) arr.splice(i, 1)
    else if (arr.length < 2) arr.push(r.id)
    else ElMessage.info('最多选择两个版本进行对比')
  } else {
    openDetail(r)
  }
}

/** 解析简历记录为对比版本（综合分 + 维度 + 修改建议，数字强制转换） */
function parseVersion(r: Resume): ResumeVersion {
  let obj: {
    overallScore?: unknown
    dimensions?: Array<{ name?: unknown; score?: unknown }>
    improvements?: unknown
  } = {}
  try {
    obj = JSON.parse(r.analysisResult || '{}')
  } catch {
    // 解析失败保持空对象，仅综合分可比
  }
  const num = (v: unknown): number =>
    typeof v === 'number' ? v : typeof v === 'string' ? (Number(v) || 0) : 0
  const improvements = Array.isArray(obj.improvements)
    ? obj.improvements.filter((x): x is string => typeof x === 'string').map((s) => s.trim()).filter(Boolean)
    : undefined
  return {
    id: r.id,
    targetJob: r.targetJob,
    createdAt: r.createdAt,
    overallScore: num(obj.overallScore),
    dimensions: Array.isArray(obj.dimensions)
      ? obj.dimensions.map((d) => ({ name: String(d?.name ?? ''), score: num(d?.score) }))
      : [],
    improvements,
  }
}

async function startCompare() {
  if (selectedIds.value.length !== 2 || compareLoading.value) return
  compareLoading.value = true
  try {
    // 按 createdAt 升序确定 A（较早）→ B（较晚）
    const picked = resumes.value
      .filter((r) => selectedIds.value.includes(r.id))
      .sort((x, y) => new Date(x.createdAt).getTime() - new Date(y.createdAt).getTime())
    const versions: ResumeVersion[] = []
    for (const r of picked) {
      try {
        const data = await api.get(`/api/resume/${r.id}`) as unknown as Resume
        if (data.analysisResult) {
          const { repaired, valid } = repairAndCheck(data.analysisResult)
          if (valid) data.analysisResult = repaired
        }
        versions.push(parseVersion(data))
      } catch {
        versions.push(parseVersion(r)) // 详情加载失败时降级用列表快照
      }
    }
    compareData.value = { a: versions[0], b: versions[1] }
    compareOpen.value = true
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '加载对比数据失败'))
  } finally {
    compareLoading.value = false
  }
}

const compareResult = computed(() =>
  compareData.value
    ? compareResume(compareData.value.a, compareData.value.b)
    : {
        overallDiff: 0,
        rows: [] as DimDiff[],
        improvementChanges: { added: [] as string[], removed: [] as string[], hasSuggestionData: false },
      },
)

const overallDiffText = computed(() => {
  const d = compareResult.value.overallDiff
  if (d > 0) return `↑ +${d}`
  if (d < 0) return `↓ ${d}`
  return '持平'
})

const overallDir = computed(() => {
  const d = compareResult.value.overallDiff
  return d > 0 ? 'up' : d < 0 ? 'down' : 'flat'
})

const summaryText = computed(() => {
  if (!compareData.value) return ''
  const { overallDiff, rows } = compareResult.value
  const up = rows.filter((r) => r.better === 'b').map((r) => r.name)
  const down = rows.filter((r) => r.better === 'a').map((r) => r.name)
  const parts: string[] = []
  parts.push(overallDiff >= 0 ? `综合分较早期版本${overallDiff === 0 ? '持平' : `提升 ${overallDiff} 分`}` : `综合分下降 ${-overallDiff} 分`)
  if (up.length) parts.push(`${up.join('、')}有提升`)
  if (down.length) parts.push(`${down.join('、')}有所回落，可针对性优化`)
  return parts.join('；') + '。'
})
</script>

<style scoped>
.resume-history-page {
  max-width: 900px;
  margin: 0 auto;
}

/* ── 多版本对比（v1.25.0）── */
.lead-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.back-history-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 40px;
  padding: 8px 14px;
  font-size: 13px;
  font-weight: 500;
  font-family: var(--font-sans);
  color: var(--c-text-secondary);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), border-color var(--transition-fast);
}
.back-history-btn:hover { color: var(--brand-primary); border-color: var(--brand-primary); }
.compare-need-hint {
  margin: -8px 0 16px;
  font-size: 12px;
  color: var(--c-text-tertiary);
  line-height: 1.6;
}
.compare-entry-note {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 16px;
  padding: 12px 16px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: var(--c-bg-alt);
  font-size: 13px;
  color: var(--c-text-secondary);
}
.cmp-sugg { margin-top: 18px; padding-top: 14px; border-top: 1px solid var(--c-border-light); }
.cmp-sugg-title { margin: 0 0 10px; font-size: 14px; font-weight: 600; color: var(--c-text); }
.cmp-sugg-group { margin-bottom: 12px; }
.cmp-sugg-sub { margin: 0 0 6px; font-size: 13px; font-weight: 500; color: var(--c-text-secondary); }
.cmp-sugg-group ul { margin: 0; padding-left: 18px; font-size: 13px; line-height: 1.7; color: var(--c-text); }

.compare-toggle {
  padding: 9px 18px;
  font-size: 13px;
  font-weight: 500;
  font-family: var(--font-sans);
  color: var(--brand-primary);
  background: var(--brand-primary-light);
  border: 1px solid var(--brand-primary);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}
.compare-toggle:hover {
  background: var(--brand-primary);
  color: var(--c-on-primary);
}
.compare-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 16px;
  margin-bottom: 16px;
  background: var(--c-bg-alt);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-md);
  flex-wrap: wrap;
}
.compare-hint {
  flex: 1;
  font-size: 13px;
  color: var(--c-text-secondary);
}
.compare-btn {
  padding: 8px 16px;
  font-size: 13px;
  font-weight: 600;
  font-family: var(--font-sans);
  color: var(--c-text-secondary);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}
.compare-btn.primary {
  color: var(--c-on-primary);
  background: var(--brand-primary);
  border-color: var(--brand-primary);
}
.compare-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.resume-card.is-selected {
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 2px var(--brand-primary-light);
}
.pick-dot {
  width: 22px;
  height: 22px;
  border-radius: var(--radius-full);
  border: 2px solid var(--c-border);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}
.pick-dot.on {
  border-color: var(--brand-primary);
  background: var(--brand-primary);
}
.compare-modal {
  max-width: 680px;
}
.cmp-versions {
  display: grid;
  grid-template-columns: 1fr auto 1fr;
  gap: 14px;
  align-items: center;
  padding: 16px;
  background: var(--c-bg-alt);
  border-radius: var(--radius-md);
  margin-bottom: 16px;
}
.cmp-ver {
  text-align: center;
  min-width: 0;
}
.cmp-tag {
  display: inline-block;
  font-size: 12px;
  font-weight: 600;
  color: var(--c-text-tertiary);
  background: var(--c-surface);
  padding: 2px 10px;
  border-radius: var(--radius-full);
  margin-bottom: 6px;
}
.cmp-tag.b {
  color: var(--brand-primary);
}
.cmp-job {
  font-size: 14px;
  font-weight: 600;
  color: var(--c-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.cmp-date {
  font-size: 12px;
  color: var(--c-text-tertiary);
  margin-bottom: 8px;
}
.cmp-score {
  font-size: 34px;
  font-weight: 800;
  line-height: 1;
}
.cmp-score small {
  font-size: 14px;
  font-weight: 600;
  margin-left: 2px;
}
.cmp-arrow {
  font-size: 20px;
  font-weight: 800;
  padding: 8px 12px;
  border-radius: var(--radius-full);
  white-space: nowrap;
}
.cmp-arrow.up { color: var(--c-success); background: var(--c-success-light); }
.cmp-arrow.down { color: var(--c-danger); background: rgba(239, 68, 68, 0.1); }
.cmp-arrow.flat { color: var(--c-text-tertiary); background: var(--c-surface); }
.cmp-dims {
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-md);
  overflow: hidden;
  margin-bottom: 14px;
}
.cmp-row {
  display: grid;
  grid-template-columns: 1.6fr 1fr 1fr 1fr;
  gap: 8px;
  padding: 10px 14px;
  font-size: 13px;
  color: var(--c-text);
  align-items: center;
}
.cmp-row + .cmp-row {
  border-top: 1px solid var(--c-border-light);
}
.cmp-row.cmp-head {
  background: var(--c-bg-alt);
  font-size: 12px;
  font-weight: 600;
  color: var(--c-text-secondary);
}
.cmp-name {
  font-weight: 500;
}
.cmp-diff {
  font-weight: 700;
  text-align: right;
}
.cmp-diff.b { color: var(--c-success); }
.cmp-diff.a { color: var(--c-danger); }
.cmp-diff.tie { color: var(--c-text-tertiary); }
.cmp-empty {
  padding: 16px;
  font-size: 13px;
  color: var(--c-text-tertiary);
  text-align: center;
}
.cmp-summary {
  font-size: 13px;
  line-height: 1.7;
  color: var(--c-text-secondary);
  background: var(--c-accent-soft);
  border-left: 3px solid var(--c-accent);
  border-radius: var(--radius-sm);
  padding: 12px 14px;
}
@media (max-width: 640px) {
  .cmp-versions {
    grid-template-columns: 1fr;
    text-align: center;
  }
  .cmp-arrow {
    justify-self: center;
  }
}

/* ── 空状态 ── */
.empty-state {
  text-align: center;
  padding: 64px 24px;
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-xs);
}

.empty-title {
  font-size: 18px;
  font-weight: 600;
  color: var(--c-text);
  margin-bottom: 6px;
}

.empty-desc {
  font-size: 13px;
  color: var(--c-text-secondary);
  margin-bottom: 24px;
}

/* ── 简历卡片 ── */
.resume-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.resume-card {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 20px;
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  cursor: pointer;
  transition: color var(--transition-base), background-color var(--transition-base), border-color var(--transition-base), box-shadow var(--transition-base), transform var(--transition-base), opacity var(--transition-base);
  box-shadow: var(--shadow-xs);
}

.resume-card:hover {
  transform: translateY(-2px);
  box-shadow: var(--shadow-md);
  border-color: var(--c-border);
}

.card-score {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  width: 64px;
  height: 64px;
  border-radius: var(--radius-md);
  flex-shrink: 0;
}

/* 解析失败的记录：中性底色 + 文字说明，不套低分红底、不显示 0 分 */
.card-score.is-failed {
  background: var(--c-bg-alt);
}

.score-failed {
  padding: 0 4px;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.2;
  text-align: center;
  color: var(--c-text-quaternary);
}

.score-num {
  font-size: 22px;
  font-weight: 800;
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
  color: var(--c-accent);
  line-height: 1;
}

.score-unit {
  font-size: 12px;
  color: var(--c-text-secondary);
  margin-top: 2px;
}

.card-body {
  flex: 1;
  min-width: 0;
}

.card-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--c-text);
  margin-bottom: 6px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.card-meta {
  display: flex;
  gap: 12px;
  align-items: center;
}

.meta-tag {
  font-size: 12px;
  padding: 2px 10px;
  background: var(--brand-primary-50);
  color: var(--brand-primary);
  border-radius: var(--radius-full);
  font-weight: 500;
}

.meta-time {
  font-size: 12px;
  color: var(--c-text-tertiary);
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.card-action {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--c-text-tertiary);
  flex-shrink: 0;
  transition: color var(--transition-fast);
}

/* 删除按钮（G2）：图标按钮，hover 才显红；保留 focus-visible 焦点环（键盘可达） */
.card-del {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: none;
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--c-text-tertiary);
  cursor: pointer;
  transition: color var(--transition-fast), background var(--transition-fast);
}

.card-del:hover {
  color: var(--c-danger);
  background: var(--c-danger-light);
}

.card-del:focus-visible {
  outline: 2px solid var(--brand-primary);
  outline-offset: 2px;
}

.resume-card:hover .card-action {
  color: var(--brand-primary);
}

/* ── Skeleton ── */
.skeleton-card {
  padding: 20px;
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
}

.skeleton-line {
  height: 14px;
  margin-bottom: 10px;
  border-radius: var(--radius-sm);
}

.skeleton-line.w-30 { width: 30%; }
.skeleton-line.w-60 { width: 60%; }
.skeleton-line.w-40 { width: 40%; }

/* ── 详情弹窗 ── */
.modal-backdrop {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.5);
  backdrop-filter: blur(4px);
  -webkit-backdrop-filter: blur(4px);
  z-index: var(--z-modal-backdrop);
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
}

.modal {
  background: var(--c-surface);
  border-radius: var(--radius-xl);
  max-width: 720px;
  width: 100%;
  max-height: 85vh;
  overflow: hidden;
  box-shadow: var(--shadow-2xl);
  z-index: var(--z-modal);
  display: flex;
  flex-direction: column;
}

.modal-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 20px 24px;
  border-bottom: 1px solid var(--c-border-light);
}

.modal-header h3 {
  font-size: 18px;
  font-weight: 600;
  font-family: var(--font-title);
  margin: 0;
  color: var(--c-text);
}

.modal-close {
  width: 32px;
  height: 32px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: transparent;
  border: none;
  border-radius: var(--radius-sm);
  cursor: pointer;
  color: var(--c-text-secondary);
  font-size: 20px;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}

.modal-close:hover {
  background: var(--c-bg-alt);
  color: var(--c-text);
}

.modal-body {
  padding: 24px;
  overflow-y: auto;
}

.loading {
  padding: 48px 24px;
  text-align: center;
  color: var(--c-text-secondary);
}

/* ── 解析失败态（P0：不再渲染近乎空白的详情）── */
.analysis-failed {
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
  gap: 8px;
  padding: 40px 24px;
  margin-bottom: 16px;
  background: var(--c-warning-light);
  border: 1px solid var(--c-warning);
  border-radius: var(--radius-lg);
}

.failed-icon {
  display: flex;
  justify-content: center;
  line-height: 1;
}

.failed-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--c-text);
}

.failed-desc {
  font-size: 13px;
  line-height: 1.6;
  color: var(--c-text-secondary);
  max-width: 420px;
}

.failed-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 10px;
}

.failed-btn {
  padding: 8px 18px;
  font-size: 14px;
  font-family: var(--font-sans);
  color: var(--c-text-secondary);
  background: transparent;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}

.failed-btn:hover {
  background: var(--c-bg-alt);
  color: var(--c-text);
}

.detail-score-row {
  display: flex;
  align-items: center;
  gap: 20px;
  margin-bottom: 24px;
}

.detail-score-circle {
  position: relative;
  width: 100px;
  height: 100px;
  flex-shrink: 0;
  color: var(--score-color, var(--brand-primary));
}

.score-svg {
  width: 100%;
  height: 100%;
  transform: rotate(-90deg);
}

.score-track {
  fill: none;
  stroke: var(--c-border);
  stroke-width: 8;
}

.score-fill {
  fill: none;
  stroke: var(--score-color, var(--brand-primary));
  stroke-width: 8;
  stroke-linecap: round;
  transition: stroke-dashoffset 1s ease;
}

.score-value {
  position: absolute;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
}

.score-value .score-num {
  font-size: 24px;
  font-weight: 800;
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
  color: var(--c-accent);
}

.score-value .score-unit {
  font-size: 12px;
  color: var(--c-text-secondary);
}

.detail-job {
  font-size: 16px;
  font-weight: 600;
  color: var(--c-text);
  margin-bottom: 4px;
}

.detail-time {
  font-size: 13px;
  color: var(--c-text-secondary);
}

.dim-list {
  display: flex;
  flex-direction: column;
  gap: 16px;
  margin-bottom: 24px;
}

.dim-head {
  display: flex;
  justify-content: space-between;
  margin-bottom: 6px;
}

.dim-name {
  font-size: 14px;
  font-weight: 500;
  color: var(--c-text);
}

.dim-score {
  font-size: 14px;
  font-weight: 700;
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
}

.dim-bar {
  height: 6px;
  background: var(--c-bg-alt);
  border-radius: var(--radius-full);
  overflow: hidden;
  margin-bottom: 8px;
}

.dim-bar-fill {
  height: 100%;
  border-radius: var(--radius-full);
  transition: width 0.6s ease;
}

/* ── 规则化清单条目（与 ResumeView 同源：utils/resumeChecklist）── */
.dim-issues {
  list-style: none;
  padding: 0;
  margin: 10px 0 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.dim-issue {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 8px 10px;
  background: var(--c-bg-alt);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-sm);
}

.issue-problem {
  font-size: 13px;
  font-weight: 600;
  line-height: 1.5;
  color: var(--c-text);
}

.issue-advice {
  font-size: 12px;
  line-height: 1.6;
  color: var(--c-text-secondary);
}

.dim-suggestion {
  font-size: 13px;
  color: var(--c-text-secondary);
  line-height: 1.5;
  margin: 0;
}

.detail-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
  margin-bottom: 16px;
}

.detail-card {
  padding: 16px;
  border-radius: var(--radius-md);
  border: 1px solid var(--c-border-light);
}

.detail-card h4 {
  font-size: 14px;
  font-weight: 600;
  font-family: var(--font-title);
  margin: 0 0 10px;
}

.detail-card-success {
  border-color: var(--c-accent-line);
  background: var(--c-accent-soft);
}

.detail-card-success h4 {
  color: var(--c-accent);
}

.detail-card-warning h4 {
  color: var(--c-warning);
}

.detail-card ul {
  margin: 0;
  padding-left: 20px;
  font-size: 13px;
  color: var(--c-text-secondary);
  line-height: 1.6;
}

.detail-card-success ul {
  list-style: none;
  padding-left: 18px;
}

.detail-card-success li {
  position: relative;
  padding-left: 4px;
}

.detail-card-success li::before {
  content: '★';
  position: absolute;
  left: -16px;
  color: var(--c-accent);
  font-size: 10px;
}

.raw-detail {
  margin-top: 16px;
  padding: 12px;
  background: var(--c-bg-alt);
  border-radius: var(--radius-md);
  font-size: 12px;
}

.raw-detail summary {
  cursor: pointer;
  color: var(--c-text-secondary);
  font-weight: 500;
}

.raw-detail pre {
  margin: 8px 0 0;
  white-space: pre-wrap;
  word-break: break-all;
  color: var(--c-text-secondary);
  font-family: var(--font-mono);
  font-size: 12px;
}

@media (max-width: 640px) {
  .detail-grid {
    grid-template-columns: 1fr;
  }
  .detail-score-row {
    flex-direction: column;
    align-items: flex-start;
    text-align: left;
  }
  .modal {
    max-height: 90vh;
    max-height: 90dvh;
  }
}

.retry-btn { padding: 8px 20px; border: 1px solid var(--c-accent); background: transparent; color: var(--c-accent); border-radius: var(--radius-md); cursor: pointer; font-size: 14px; transition: color 0.2s, background-color 0.2s, border-color 0.2s, box-shadow 0.2s, transform 0.2s, opacity 0.2s; }
.retry-btn:hover { background: var(--c-accent-soft); }
</style>
