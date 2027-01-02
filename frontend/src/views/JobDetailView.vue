<template>
  <div class="job-detail-page">
    <!-- 加载态 -->
    <div v-if="loading" class="detail-skeleton">
      <div class="skeleton skeleton-line w-40"></div>
      <div class="skeleton skeleton-line w-70"></div>
      <div class="skeleton skeleton-line w-60"></div>
    </div>

    <!-- 加载失败（P2-19 口径：未知 ≠ 不存在） -->
    <LoadErrorState
      v-else-if="loadError"
      description="岗位详情没能取到，这不代表岗位已下架。通常是服务暂时波动，请稍后重试。"
      @retry="load"
    />

    <!-- 不存在 / 已下架 -->
    <div v-else-if="!job" class="detail-empty">
      <h1>岗位不存在或已下架</h1>
      <p>该岗位可能已过期，或链接中的编号不正确。</p>
      <!-- v2.2.6（体验审计 C10）：给「下一步」——页内直接搜相似岗位，不必回列表重新找入口 -->
      <div class="empty-search">
        <input
          v-model="similarKeyword"
          class="empty-search-input"
          placeholder="输入岗位名 / 公司名，搜索相似岗位"
          aria-label="搜索相似岗位"
          @keyup.enter="searchSimilar"
        />
        <BaseButton variant="primary" @click="searchSimilar">搜索相似岗位</BaseButton>
      </div>
      <BaseButton variant="ghost" style="margin-top: 12px;" @click="goList">返回招聘广场</BaseButton>
    </div>

    <!-- 详情 -->
    <template v-else>
      <header class="detail-header">
        <JourneyArt scene="compass" />
        <div class="detail-top">
          <BaseTag size="sm">{{ job.platform || '岗位来源' }}</BaseTag>
          <span v-if="job.recruitType" class="detail-type">{{ recruitTypeLabel(job.recruitType) }}</span>
        </div>
        <h1 class="detail-title">{{ job.title }}</h1>
        <p class="detail-company">{{ job.companyName }}</p>
        <div class="detail-meta">
          <span v-if="job.location">地点：{{ job.location }}</span>
          <span v-if="job.salary">薪资：{{ job.salary }}</span>
          <span v-if="job.degree">学历：{{ job.degree }}</span>
          <span v-if="job.experience">经验：{{ job.experience }}</span>
          <span v-if="job.deadline">截止：{{ job.deadline }}</span>
        </div>
        <!-- G-02：applyUrl 来自外部源，必须过协议白名单后再渲染 -->
        <a
          v-if="safeExternalUrl(job.applyUrl)"
          :href="safeExternalUrl(job.applyUrl)!"
          target="_blank"
          rel="noopener noreferrer"
          class="detail-apply"
          @click="onApplyClick($event)"
        >前往官方申请入口 →</a>
        <p v-else class="detail-no-url">该岗位没有可安全打开的投递链接，请回到原平台搜索岗位名。</p>
      </header>

      <!-- E-01：详情页此前只有「前往官方申请」与「返回列表」，从抽屉跳来后收藏/入台账动作全部丢失。
           这里补齐与抽屉一致的动作，接口完全复用（/api/jobs/favorite/toggle、/api/application/draft）。 -->
      <div class="detail-actions">
        <BaseButton variant="primary" :loading="planLoading" :disabled="planned" @click="addToPlan">
          {{ planned ? '已加入投递计划' : '加入投递计划' }}
        </BaseButton>
        <BaseButton variant="ghost" :loading="favLoading" @click="toggleFavorite">
          {{ favorited ? '已收藏（点击取消）' : '收藏岗位' }}
        </BaseButton>
        <BaseButton v-if="planned" variant="ghost" @click="goBoard">查看投递看板</BaseButton>
      </div>

      <!-- 标签 -->
      <section v-if="tagList.length" class="detail-section">
        <h2>岗位标签</h2>
        <div class="tag-row">
          <BaseTag v-for="(t, i) in tagList" :key="i" size="sm">{{ t }}</BaseTag>
        </div>
      </section>

      <!-- 与列表详情弹窗同口径：地图搜索 / 内容体检 / 来源与申请入口诊断 -->
      <section v-if="job.location" class="detail-section">
        <h2>工作地点地图</h2>
        <MapOpenLink :keyword="job.location" />
      </section>

      <JobPostingScanBlock v-if="detailScan" :report="detailScan" :company-name="job.companyName" :job-title="job.title" />

      <section class="detail-section">
        <h2>数据来源说明与申请入口诊断</h2>
        <div class="trust-rows">
          <div class="trust-row">
            <span class="trust-key">来源渠道</span>
            <span class="trust-val">{{ job.platform || '未知来源' }}</span>
          </div>
          <div class="trust-row">
            <span class="trust-key">来源类型</span>
            <span class="trust-val">
              <span class="tag-pill">{{ trustOf(job).kindLabel }}</span>
              <span class="trust-note">{{ trustOf(job).kindHint }}</span>
            </span>
          </div>
          <div class="trust-row">
            <span class="trust-key">有效期</span>
            <span class="trust-val">
              <span class="tag-pill" :class="{ 'is-warn': freshnessOf(job).urgent }">{{ freshnessOf(job).label }}</span>
            </span>
          </div>
          <div class="trust-row">
            <span class="trust-key">入口诊断</span>
            <span class="trust-val">
              <span class="tag-pill" :class="{ 'is-warn': !safeApplyUrl }">{{ trustOf(job).applyLabel }}</span>
              <span class="trust-note">{{ applyDiagnosisText }}</span>
            </span>
          </div>
        </div>
        <p v-if="trustOf(job).needsVerify" class="trust-warn">
          该岗位来自社区发帖且没有直达申请入口，岗位详情由发帖人提供，建议点开原始链接核实后再投递。
        </p>
      </section>

      <!-- JD 正文：保留换行（详情页的核心价值就是完整 JD） -->
      <section v-if="job.description" class="detail-section">
        <h2>岗位描述</h2>
        <div class="detail-body">{{ job.description }}</div>
      </section>

      <section v-if="job.requirements" class="detail-section">
        <h2>任职要求</h2>
        <div class="detail-body">{{ job.requirements }}</div>
      </section>

      <footer class="detail-footer">
        <BaseButton variant="ghost" @click="goList">返回招聘广场</BaseButton>
      </footer>
    </template>
  </div>
</template>

<script setup lang="ts">
import JourneyArt from '../components/JourneyArt.vue'
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import api, { getErrMessage } from '../api'
import { BaseButton, BaseTag, LoadErrorState, MapOpenLink } from '../components'
import JobPostingScanBlock from '../components/JobPostingScanBlock.vue'
import { recruitTypeLabel } from '../utils/recruitType'
import { safeExternalUrl } from '../utils/safeLink'
import { guardApplyClick } from '../utils/insecureLink'
import { trackExternalApply } from '../utils/applyTracking'
import { isLoggedIn } from '../auth'
import { jobTrust, jobFreshness, classifySource } from '../utils/jobTrust'
import { scanJobPosting } from '../utils/jobPostingScan'

/**
 * 岗位详情页（公开可读，完整 JD + 可分享 URL）。
 *
 * SecurityConfig 已对 GET `/api/jobs/**` permitAll，因此未登录访客可直接浏览 JD、
 * 地图、内容体检、来源与申请入口诊断；仅收藏 / 加入投递计划等个人动作要求登录，
 * 未登录点击时引导去登录，绝不匿名请求 `/api/jobs/favorite` 制造控制台 401。
 */

interface JobDetail {
  id: number
  platform?: string | null
  title: string
  companyName: string
  location?: string | null
  salary?: string | null
  degree?: string | null
  experience?: string | null
  recruitType?: string | null
  deadline?: string | null
  applyUrl?: string | null
  description?: string | null
  requirements?: string | null
  tags?: string | null
}

const route = useRoute()
const router = useRouter()
const job = ref<JobDetail | null>(null)
const loading = ref(true)
const loadError = ref(false)

// E-01：收藏 / 投递计划状态。只在本页展示与操作，接口与招聘广场完全一致。
const favorited = ref(false)
const favLoading = ref(false)
const planLoading = ref(false)
const planned = ref(false)

function jobId(): number {
  return Number(route.params.id)
}

const detailScan = computed(() => (job.value
  ? scanJobPosting({
      title: job.value.title,
      companyName: job.value.companyName,
      description: job.value.description ?? null,
      requirements: job.value.requirements ?? null,
      salary: job.value.salary ?? null,
      applyUrl: job.value.applyUrl ?? null,
      platform: job.value.platform ?? null,
    })
  : null))
const safeApplyUrl = computed(() => (job.value ? safeExternalUrl(job.value.applyUrl) : null))

function trustOf(j: { platform?: string | null; applyUrl?: string | null }) {
  return jobTrust(j.platform, j.applyUrl)
}
function freshnessOf(j: { deadline?: string | null; platform?: string | null }) {
  return jobFreshness(j.deadline, new Date(), classifySource(j.platform))
}
const applyDiagnosisText = computed(() => {
  const j = job.value
  if (!j) return ''
  const raw = (j.applyUrl || '').trim()
  if (!raw) return '该岗位未附带直达申请链接：这不代表已下架，建议到来源渠道搜索「公司名 + 岗位名」核实。'
  if (!safeApplyUrl.value) return '原始申请链接协议不合法（仅允许 http/https），已拦截直接跳转以防风险。'
  if (trustOf(j).kind === 'community') return '链接指向社区招聘原帖而非官方投递表单，进入后请先核实帖内的投递方式与邮箱再投。'
  return '链接通过 http/https 协议白名单校验，可新标签页打开官方申请入口；跳转后请核对域名是否为招聘方官网。'
})

async function promptLogin(action: string): Promise<boolean> {
  return ElMessageBox.confirm(
    `${action}需要先登录账号。登录成功后会回到当前岗位详情页。`,
    '请先登录',
    { confirmButtonText: '前往登录', cancelButtonText: '暂不', type: 'info' },
  ).then(() => {
    router.push({ path: '/login', query: { redirect: `/jobs/${jobId()}` } })
    return true
  }).catch(() => false)
}

/** 读取收藏状态（仅登录后请求，未登录不发匿名请求） */
async function loadFavoriteState() {
  if (!isLoggedIn()) {
    favorited.value = false
    return
  }
  try {
    const res = (await api.get('/api/jobs/favorite')) as unknown as {
      items?: Array<{ jobId?: number }>
    }
    favorited.value = Array.isArray(res?.items) && res.items.some((f) => f.jobId === jobId())
  } catch {
    favorited.value = false
  }
}

async function toggleFavorite() {
  if (!isLoggedIn()) {
    await promptLogin('收藏岗位并接收截止提醒')
    return
  }
  favLoading.value = true
  try {
    const res = (await api.post('/api/jobs/favorite/toggle', { jobId: jobId() })) as unknown as {
      favorited?: boolean
    }
    favorited.value = !!res?.favorited
    ElMessage.success(favorited.value ? '已收藏，截止前会提醒你' : '已取消收藏')
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '收藏操作失败'))
  } finally {
    favLoading.value = false
  }
}

/** v2.3.0（M06）：点击官方申请入口时自动记入投递看板并标记已投递（已存在则跳过） */
async function onApplyClick(e: MouseEvent) {
  await guardApplyClick(e, job.value?.applyUrl)
  if (e.defaultPrevented) return
  if (!isLoggedIn() || !job.value) return
  const res = await trackExternalApply(jobId())
  if (res.tracked) {
    planned.value = true
    if (res.message) ElMessage.success(res.message + '，可在「投递看板」查看')
  }
}

async function addToPlan() {
  // P2-21：防止双击造成重复请求与重复 toast
  if (planLoading.value || planned.value) return
  if (!isLoggedIn()) {
    await promptLogin('加入投递计划')
    return
  }
  planLoading.value = true
  try {
    await api.post('/api/application/draft', { jobId: jobId() })
    planned.value = true
    ElMessage.success('已加入投递计划，可在「投递看板」跟踪进度')
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '加入投递计划失败'))
  } finally {
    planLoading.value = false
  }
}

function goBoard() {
  router.push('/applications')
}

const tagList = computed(() =>
  (job.value?.tags || '')
    .split(/[,，、|]/)
    .map((t) => t.trim())
    .filter(Boolean)
    .slice(0, 12),
)

async function load() {
  const id = String(route.params.id || '')
  if (!/^\d+$/.test(id)) {
    job.value = null
    loading.value = false
    return
  }
  loading.value = true
  loadError.value = false
  try {
    job.value = (await api.get(`/api/jobs/${id}`)) as unknown as JobDetail
    // 动作状态与详情并行获取（互不阻塞；收藏失败不阻断详情展示）
    void loadFavoriteState()
  } catch (e: unknown) {
    // 404 是确定性结论（岗位不存在），其余按加载失败处理并保留重试
    const status = (e as { response?: { status?: number } })?.response?.status
    if (status === 404) {
      job.value = null
    } else {
      loadError.value = true
      console.warn(getErrMessage(e, '加载岗位详情失败'))
    }
  } finally {
    loading.value = false
  }
}

function goList() {
  router.push('/jobs')
}

/** v2.2.6（体验审计 C10）：404 空态内直接搜相似岗位（带关键词跳广场） */
const similarKeyword = ref('')
function searchSimilar() {
  const kw = similarKeyword.value.trim()
  router.push({ path: '/jobs', query: kw ? { q: kw } : undefined })
}

watch(() => route.params.id, () => { void load() })
onMounted(load)
</script>

<style scoped>
/* v2.2.6：404 空态的相似岗位搜索 */
.empty-search {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  justify-content: center;
  margin-top: 16px;
}
.empty-search-input {
  min-width: 220px;
  padding: 8px 12px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: var(--c-surface);
  color: var(--c-text);
  font: inherit;
}
.empty-search-input:focus {
  outline: none;
  border-color: var(--brand-primary);
}
.job-detail-page {
  /* designGuards：页面容器只允许 900（阅读/编辑列）/ 1080（宽页面）两档 */
  max-width: 900px;
  margin: 0 auto;
  padding: 8px 0 40px;
}

.detail-header {
  padding: 24px;
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  background: var(--c-surface);
  box-shadow: var(--shadow-sm);
  margin-bottom: 20px;
}

.detail-top {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}

.detail-type {
  font-size: 12px;
  color: var(--c-text-tertiary);
}

.detail-title {
  margin: 0 0 6px;
  font-size: 26px;
  font-weight: 700;
  letter-spacing: -0.4px;
  color: var(--c-text);
}

.detail-company {
  margin: 0 0 12px;
  font-size: 15px;
  color: var(--c-text-secondary);
}

.detail-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 18px;
  font-size: 13px;
  color: var(--c-text-tertiary);
  margin-bottom: 18px;
}

.detail-apply {
  display: inline-flex;
  align-items: center;
  padding: 10px 18px;
  border-radius: var(--radius-md);
  background: var(--brand-primary);
  /* 品牌实色底上必须用随主题翻转的 on-primary，不能写死白字（暗色会看不清） */
  color: var(--c-on-primary);
  font-size: 14px;
  font-weight: 600;
  text-decoration: none;
  transition: filter var(--transition-fast);
}
.detail-apply:hover {
  filter: brightness(1.06);
}

.detail-no-url {
  margin: 0;
  font-size: 13px;
  color: var(--c-text-tertiary);
}

.detail-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 16px;
}

.detail-section {
  padding: 22px 24px;
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  background: var(--c-surface);
  margin-bottom: 16px;
}

.detail-section h2 {
  margin: 0 0 12px;
  font-size: 16px;
  font-weight: 600;
  color: var(--c-text);
}

.tag-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.tag-row :deep(*) { white-space: nowrap; }
.trust-rows { display: flex; flex-direction: column; gap: 10px; }
.trust-row { display: flex; gap: 12px; align-items: flex-start; font-size: 13px; }
.trust-key { flex: 0 0 68px; color: var(--c-text-tertiary); }
.trust-val { flex: 1; color: var(--c-text); display: flex; flex-wrap: wrap; gap: 8px; align-items: baseline; }
.trust-note { color: var(--c-text-tertiary); font-size: 12px; line-height: 1.6; }
.tag-pill { display: inline-block; padding: 2px 8px; border: 1px solid var(--c-border); border-radius: var(--radius-sm); font-size: 12px; color: var(--c-text-secondary); }
.tag-pill.is-warn { color: var(--c-warning); border-color: var(--c-warning-border); }
.trust-warn { margin: 12px 0 0; padding: 10px 12px; border-radius: var(--radius-md); background: var(--c-warning-light); color: var(--c-text-secondary); font-size: 13px; line-height: 1.7; }

/* 完整 JD 必须保留换行：列表/抽屉里被压成一段正是本页要解决的问题 */
.detail-body {
  font-size: 14px;
  line-height: 1.8;
  color: var(--c-text);
  white-space: pre-wrap;
  word-break: break-word;
}

.detail-footer {
  display: flex;
  justify-content: flex-start;
  margin-top: 8px;
}

.detail-empty {
  padding: 48px 24px;
  text-align: center;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
}
.detail-empty h1 {
  margin: 0 0 8px;
  font-size: 20px;
}
.detail-empty p {
  margin: 0 0 20px;
  color: var(--c-text-secondary);
}

.detail-skeleton {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
</style>
