<template>
  <div class="career-page">
    <WorkspaceLead chapter="求职工具" title="求职诊断" scene="compass"
      summary="从一段真实经历出发，梳理你的优势和适合的岗位。" />

    <!-- ── 第一步：经历挖掘 ── -->
    <section class="card">
      <div class="step-head">
        <span class="step-index">1</span>
        <div>
          <div class="step-title">讲讲你真实做过的事</div>
          <div class="step-sub">越具体越好：你遇到什么问题、做了什么、结果怎样、有没有数字。口语化就行，不用写成简历。</div>
        </div>
      </div>
      <textarea
        v-model="narrative"
        class="input ta"
        rows="7"
        placeholder="例：我在学校做过一个二手交易平台，一开始没人用，后来我发现是搜索太慢，就把 MySQL 的模糊查询改成了 ES，还加了缓存，日活从 30 涨到 200 多。另外我还带过 3 个人的小组做课程设计……"
      ></textarea>
      <div class="row">
        <input v-model="targetTrack" class="input" placeholder="期望方向（可选），如：Java 后端 / 数据分析 / 产品" />
        <BaseButton variant="gradient" :disabled="mining" @click="doMine">
          {{ mining ? '正在挖掘（预计 30–60 秒）…' : '挖掘我的职业资产' }}
        </BaseButton>
      </div>
      <p v-if="mineError" class="form-err" role="alert">{{ mineError }}</p>
      <div class="hint">提示：这是 AI 分析，首次调用可能因后端冷启动需要 1–3 分钟，请耐心等待。</div>
    </section>

    <!-- 挖掘结果 -->
    <section v-if="mineResult" class="card fade-in-up">
      <div class="result-head">
        <h2>职业资产分析</h2>
        <button v-if="mineResult.assets?.length" class="link-btn" @click="useMineForPlan">用这份分析生成求职节奏计划 →</button>
      </div>

      <div v-if="mineResult.positioning" class="positioning">
        <div class="label">职业定位</div>
        <div class="positioning-text">{{ mineResult.positioning }}</div>
      </div>

      <div v-if="mineResult.assets?.length" class="assets">
        <div class="label">职业资产（{{ mineResult.assets.length }} 条）</div>
        <div v-for="(a, i) in mineResult.assets" :key="i" class="asset">
          <div class="asset-head">资产 {{ i + 1 }}</div>
          <div class="layer">
            <span class="layer-tag l1">证据</span><span class="layer-text">{{ a.evidence }}</span>
          </div>
          <div class="layer">
            <span class="layer-tag l2">行为</span><span class="layer-text">{{ a.behavior }}</span>
          </div>
          <div class="layer">
            <span class="layer-tag l3">能力</span><span class="layer-text">{{ a.capability }}</span>
          </div>
          <div class="layer">
            <span class="layer-tag l4">岗位信号</span>
            <span class="layer-text">
              <BaseTag v-for="s in a.jobSignals || []" :key="s" variant="success" size="sm">{{ s }}</BaseTag>
            </span>
          </div>
        </div>
      </div>

      <div class="two-col">
        <div v-if="mineResult.strengthTags?.length" class="mini-block">
          <div class="label">优势标签</div>
          <div class="tags"><BaseTag v-for="t in mineResult.strengthTags" :key="t" variant="info" size="sm">{{ t }}</BaseTag></div>
        </div>
        <div v-if="mineResult.blindSpots?.length" class="mini-block">
          <div class="label">信息缺口（建议补充）</div>
          <ul class="plain-list"><li v-for="t in mineResult.blindSpots" :key="t">{{ t }}</li></ul>
        </div>
      </div>

      <div v-if="mineResult.nextSteps?.length" class="mini-block">
        <div class="label">下一步行动</div>
        <ol class="plain-list"><li v-for="t in mineResult.nextSteps" :key="t">{{ t }}</li></ol>
      </div>

      <div v-if="mineResult.raw" class="warn-block">AI 返回内容未能解析为结构化结果，已原样展示。可重试一次。</div>
    </section>

    <!-- ── 第二步：岗位节奏计划 ── -->
    <section class="card">
      <div class="step-head">
        <span class="step-index">2</span>
        <div>
          <div class="step-title">有节奏地找岗位并投递</div>
          <div class="step-sub">给出目标岗位，得到「为什么适合 / 差距在哪 / 30 天补什么 case / 适合什么赛道」。</div>
        </div>
      </div>
      <textarea v-model="targetJob" class="input ta" rows="3" placeholder="目标岗位，可粘贴 JD，例：Java 后端开发（要求熟悉 Spring Boot、MySQL、Redis，有分布式经验优先）"></textarea>
      <textarea v-model="resumeText" class="input ta" rows="4" placeholder="你的简历要点 / 项目经历（可与上面一致）"></textarea>
      <div class="row">
        <BaseButton variant="gradient" :disabled="planning" @click="doPlan">
          {{ planning ? '正在生成…' : '生成 30 天求职节奏计划' }}
        </BaseButton>
      </div>
      <p v-if="planError" class="form-err" role="alert">{{ planError }}</p>
    </section>

    <!-- 计划结果 -->
    <section v-if="planResult" class="card fade-in-up">
      <h2>求职节奏计划</h2>

      <div v-if="planResult.whyFit" class="positioning">
        <div class="label">为什么适合</div>
        <div class="positioning-text">{{ planResult.whyFit }}</div>
      </div>

      <div v-if="planResult.gaps?.length" class="mini-block">
        <div class="label">差距分析</div>
        <div v-for="(g, i) in planResult.gaps" :key="i" class="gap-row">
          <BaseTag :variant="gapVariant(g.level)" size="sm">{{ g.level || 'MEDIUM' }}</BaseTag>
          <span class="gap-item">{{ g.item }}</span>
          <span class="gap-action">→ {{ g.action }}</span>
        </div>
      </div>

      <div v-if="planResult.thirtyDayPlan?.length" class="mini-block">
        <div class="label">30 天计划</div>
        <div class="week-grid">
          <div v-for="(w, i) in planResult.thirtyDayPlan" :key="i" class="week-card">
            <div class="week-title">{{ w.week || ('第 ' + (i + 1) + ' 周') }}</div>
            <div class="week-focus">{{ w.focus }}</div>
            <ul class="plain-list tight"><li v-for="t in w.tasks || []" :key="t">{{ t }}</li></ul>
            <div v-if="w.deliverable" class="week-deliverable">产出：{{ w.deliverable }}</div>
          </div>
        </div>
      </div>

      <div v-if="planResult.tracks?.length" class="mini-block">
        <div class="label">适合的赛道</div>
        <div v-for="(t, i) in planResult.tracks" :key="i" class="track-row">
          <div class="track-name">{{ t.track }}</div>
          <div class="track-companies">
            <BaseTag v-for="c in t.companies || []" :key="c" variant="warning" size="sm">{{ c }}</BaseTag>
          </div>
          <div class="track-reason">{{ t.reason }}</div>
        </div>
      </div>

      <div v-if="planResult.cadence?.length" class="mini-block">
        <div class="label">投递节奏</div>
        <ul class="plain-list"><li v-for="c in planResult.cadence" :key="c">{{ c }}</li></ul>
      </div>

      <!-- 岗位假设卡：不是推荐岗位，而是可证伪的假设（低于 60 分进观察池） -->
      <div v-if="planResult.applyAdvice" class="apply-advice">
        <div class="advice-head">
          <div class="label" style="margin-bottom: 0">岗位假设卡</div>
          <span class="advice-score" :class="adviceClass(planResult.applyAdvice)">
            {{ planResult.applyAdvice.score ?? 0 }} 分
          </span>
          <BaseTag :variant="planResult.applyAdvice.verdict === 'APPLY' ? 'success' : 'warning'" size="sm">
            {{ planResult.applyAdvice.verdict === 'APPLY' ? '建议投递' : '观察池' }}
          </BaseTag>
        </div>
        <div v-if="planResult.applyAdvice.matchedEvidence?.length" class="advice-section">
          <span class="advice-label">匹配证据：</span>
          <ul class="plain-list tight"><li v-for="e in planResult.applyAdvice.matchedEvidence" :key="e">{{ e }}</li></ul>
        </div>
        <div v-if="planResult.applyAdvice.reason" class="advice-section">
          <span class="advice-label">结论：</span>{{ planResult.applyAdvice.reason }}
        </div>
        <div class="advice-note">低于 60 分不建议投递，只进入观察池；60-74 分先补齐关键差距再投。</div>
      </div>

      <div v-if="planResult.raw" class="warn-block">AI 返回内容未能解析为结构化结果，已原样展示。可重试一次。</div>
    </section>

    <!-- ── 第三步：面试故事库 ── -->
    <section class="card">
      <div class="step-head">
        <span class="step-index">3</span>
        <div>
          <div class="step-title">面试故事库：面试不是背答案，是经得起追问</div>
          <div class="step-sub">把真实经历整理成 STAR 故事存入故事库；练习时「先回答，再追问，再复盘」，并用六项质检自查。</div>
        </div>
      </div>
      <textarea
        v-model="storyNarrative"
        class="input ta"
        rows="5"
        placeholder="把你想练的经历写出来（可与第一步相同）：做了什么、遇到什么问题、结果怎样、有没有数字。AI 将提炼成 STAR 故事候选。"
      ></textarea>
      <div class="row">
        <input v-model="storyTrack" class="input" placeholder="目标岗位/赛道（可选，质检时用于判断「是否贴合岗位」）" />
        <BaseButton variant="gradient" :disabled="extracting" @click="doExtractStories">
          {{ extracting ? '正在提炼…' : '提炼 STAR 故事候选' }}
        </BaseButton>
      </div>
      <p v-if="extractError" class="form-err" role="alert">{{ extractError }}</p>
    </section>

    <!-- 提炼候选 -->
    <section v-if="candidates.length" class="card fade-in-up">
      <h2>故事候选（{{ candidates.length }} 条）</h2>
      <div v-for="(c, i) in candidates" :key="i" class="story-card">
        <div class="story-head">
          <div class="story-title">{{ c.title }}</div>
          <BaseButton size="sm" variant="gradient" @click="saveStory(c)">存入故事库</BaseButton>
        </div>
        <div class="story-grid">
          <div class="story-item"><span class="s-tag">情境</span>{{ c.situation || '待补充' }}</div>
          <div class="story-item"><span class="s-tag">任务</span>{{ c.task || '待补充' }}</div>
          <div class="story-item"><span class="s-tag">行动</span>{{ c.action || '待补充' }}</div>
          <div class="story-item"><span class="s-tag">结果</span>{{ c.result || '待补充' }}</div>
          <div v-if="c.evidence" class="story-item"><span class="s-tag">证据</span>{{ c.evidence }}</div>
        </div>
        <div v-if="c.capabilities?.length" class="tags">
          <BaseTag v-for="t in c.capabilities" :key="t" variant="info" size="sm">{{ t }}</BaseTag>
        </div>
      </div>
    </section>

    <!-- 我的故事库 -->
    <section class="card">
      <div class="result-head">
        <h2 style="margin-bottom: 0">我的故事库（{{ stories.length }} 条）</h2>
        <button class="link-btn" @click="loadStories">刷新</button>
      </div>
      <!-- P2-19：拉取失败时不得显示「还没有存入故事」——那会把未知说成事实 -->
      <LoadErrorState
        v-if="storiesError"
        description="故事库没能取到，这不代表你的故事丢了。通常是服务暂时波动，请稍后重试。"
        @retry="loadStories"
      />
      <div v-else-if="!stories.length" class="hint">
        还没有存入故事。先在上面的输入框提炼故事候选，再点「存入故事库」。
        <p class="story-example">
          示例（STAR）：<b>S</b>·项目上线前两天核心依赖服务故障；<b>T</b>·我是当值负责人，需当天给出替代方案；<b>A</b>·拆解故障影响面，2 小时内切换到备用通道并同步各方；<b>R</b>·按时上线，事后沉淀了应急预案文档。像这样把经历写进上方输入框即可提炼。
        </p>
      </div>
      <div v-for="s in stories" :key="s.id" class="story-card">
        <div class="story-head">
          <div class="story-title">{{ s.title }}</div>
          <div class="story-actions">
            <button class="link-btn" @click="togglePractice(s.id)">{{ practicingId === s.id ? '收起练习' : '练习 / 质检' }}</button>
            <button class="link-btn" @click="startEdit(s)">{{ editingId === s.id ? '收起编辑' : '编辑' }}</button>
            <button class="link-btn danger" @click="removeStory(s.id)">删除</button>
          </div>
        </div>

        <!-- G4：行内编辑。此前 StoryBankService.update() 已实现但无任何调用方（死代码），
             用户改一句措辞只能删掉重建，连带丢掉已有的六项质检结果 -->
        <div v-if="editingId === s.id" class="practice">
          <div class="edit-grid">
            <label class="edit-field"><span>标题</span>
              <input v-model="editForm.title" class="input" maxlength="200" placeholder="例如：重构订单模块" />
            </label>
            <label class="edit-field"><span>情境（Situation）</span>
              <textarea v-model="editForm.situation" class="input ta" rows="2"></textarea>
            </label>
            <label class="edit-field"><span>任务（Task）</span>
              <textarea v-model="editForm.task" class="input ta" rows="2"></textarea>
            </label>
            <label class="edit-field"><span>行动（Action）</span>
              <textarea v-model="editForm.action" class="input ta" rows="3"></textarea>
            </label>
            <label class="edit-field"><span>结果（Result）</span>
              <textarea v-model="editForm.result" class="input ta" rows="2"></textarea>
            </label>
            <label class="edit-field"><span>证据（可核实的数字/产出）</span>
              <textarea v-model="editForm.evidence" class="input ta" rows="2"></textarea>
            </label>
            <label class="edit-field"><span>能力标签（逗号分隔）</span>
              <input v-model="editForm.capabilityTags" class="input" maxlength="500" />
            </label>
            <label class="edit-field"><span>目标赛道</span>
              <input v-model="editForm.targetTrack" class="input" maxlength="200" />
            </label>
          </div>
          <div class="edit-actions">
            <BaseButton size="sm" variant="gradient" :disabled="editSaving || !editForm.title.trim()" @click="saveEdit(s.id)">
              {{ editSaving ? '保存中…' : '保存修改' }}
            </BaseButton>
            <BaseButton size="sm" variant="ghost" @click="editingId = null">取消</BaseButton>
            <span class="edit-hint">已有质检结果会保留；改完想重新判定，点「练习 / 质检」再测一次。</span>
          </div>
        </div>
        <div class="story-grid">
          <div class="story-item"><span class="s-tag">情境</span>{{ s.situation || '待补充' }}</div>
          <div class="story-item"><span class="s-tag">任务</span>{{ s.task || '待补充' }}</div>
          <div class="story-item"><span class="s-tag">行动</span>{{ s.action || '待补充' }}</div>
          <div class="story-item"><span class="s-tag">结果</span>{{ s.result || '待补充' }}</div>
          <!-- QA 反馈（2026-12-12）：候选里有证据字段但卡片没展示，核对链路断了一环 -->
          <div v-if="s.evidence" class="story-item"><span class="s-tag">证据</span>{{ s.evidence }}</div>
        </div>
        <div v-if="s.capabilityTags" class="tags">
          <BaseTag v-for="t in s.capabilityTags.split(',').filter(Boolean)" :key="t" variant="info" size="sm">{{ t.trim() }}</BaseTag>
        </div>

        <!-- 练习面板：先回答，再追问，再复盘 -->
        <div v-if="practicingId === s.id" class="practice">
          <textarea v-model="practiceAnswer" class="input ta" rows="4"
            placeholder="用口语把这段经历讲一遍（就像面试现场回答「介绍一个你最有成就感的项目」），再点「六项质检」或「生成追问」。"></textarea>
          <div class="row">
            <BaseButton size="sm" variant="gradient" :disabled="checking || !practiceAnswer.trim()" @click="doCheck(s)">
              {{ checking ? '质检中…' : '六项质检' }}
            </BaseButton>
            <BaseButton size="sm" :disabled="following || !practiceAnswer.trim()" @click="doFollowUp(s)">
              {{ following ? '生成中…' : '生成追问' }}
            </BaseButton>
          </div>

          <div v-if="checkResult" class="check-result">
            <div class="check-score">质检得分：<b>{{ checkResult.overallScore }}</b> / 100</div>
            <div v-for="item in checkResult.items || []" :key="item.name" class="check-item">
              <BaseTag :variant="item.pass ? 'success' : 'danger'" size="sm">{{ item.pass ? '通过' : '待改进' }}</BaseTag>
              <span class="check-name">{{ item.name }}</span>
              <span class="check-comment">{{ item.comment }}</span>
            </div>
            <div v-if="checkResult.suggestion" class="check-suggestion">复盘建议：{{ checkResult.suggestion }}</div>
          </div>

          <div v-if="followups.length" class="check-result">
            <div class="check-score">追问（逐条回答，检验是否经得起下钻）</div>
            <ol class="plain-list"><li v-for="f in followups" :key="f">{{ f }}</li></ol>
          </div>
        </div>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import WorkspaceLead from '../components/WorkspaceLead.vue'
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import api, { getErrMessage } from '../api'
import { BaseButton, BaseTag, LoadErrorState } from '../components'
import { asArray } from '../utils/safeData'
import { validateRequired, firstValidationError, showFormError, clearFormError } from '../utils/formFeedback'

const mineError = ref('')
const planError = ref('')
const extractError = ref('')

interface Asset {
  evidence?: string
  behavior?: string
  capability?: string
  jobSignals?: string[]
}
interface MineResult {
  positioning?: string
  assets?: Asset[]
  strengthTags?: string[]
  blindSpots?: string[]
  nextSteps?: string[]
  raw?: string
}
interface Gap { item?: string; level?: string; action?: string }
interface Week { week?: string; focus?: string; tasks?: string[]; deliverable?: string }
interface Track { track?: string; companies?: string[]; reason?: string }
interface ApplyAdvice {
  score?: number
  matchedEvidence?: string[]
  verdict?: string
  reason?: string
}
interface PlanResult {
  whyFit?: string
  gaps?: Gap[]
  thirtyDayPlan?: Week[]
  tracks?: Track[]
  cadence?: string[]
  applyAdvice?: ApplyAdvice
  raw?: string
}
// ── v1.36.0 面试故事库 ──
interface StoryCandidate {
  title?: string
  situation?: string
  task?: string
  action?: string
  result?: string
  evidence?: string
  capabilities?: string[]
}
interface StoryItem {
  id: number
  title: string
  situation?: string
  task?: string
  action?: string
  result?: string
  evidence?: string
  capabilityTags?: string
  targetTrack?: string
}
interface CheckItem { name?: string; pass?: boolean; comment?: string }
interface CheckResult { items?: CheckItem[]; overallScore?: number; suggestion?: string }

const narrative = ref('')
const targetTrack = ref('')
const mining = ref(false)
const mineResult = ref<MineResult | null>(null)

const targetJob = ref('')
const resumeText = ref('')
const planning = ref(false)
const planResult = ref<PlanResult | null>(null)

// ── v1.36.0 面试故事库状态 ──
const storyNarrative = ref('')
const storyTrack = ref('')
const extracting = ref(false)
const candidates = ref<StoryCandidate[]>([])
const stories = ref<StoryItem[]>([])
/** P2-19：故事库加载失败标记（与「确实没有故事」区分） */
const storiesError = ref(false)
const practicingId = ref<number | null>(null)
const practiceAnswer = ref('')
const checking = ref(false)
const following = ref(false)
const checkResult = ref<CheckResult | null>(null)
const followups = ref<string[]>([])

onMounted(() => {
  loadStories()
})

/** 职业资产四层挖掘 */
async function doMine() {
  if (mining.value) return
  clearFormError(mineError)
  const n = narrative.value.trim()
  const err = firstValidationError(validateRequired(n, '个人经历描述（必填）'))
  if (err) return showFormError(mineError, err)
  if (n.length < 10) return showFormError(mineError, '请至少写 10 个字的具体经历（如做了什么、结果如何），方便 AI 挖掘证据')
  mining.value = true
  try {
    mineResult.value = (await api.post('/api/career/mine', {
      narrative: n,
      targetTrack: targetTrack.value.trim() || null,
    })) as unknown as MineResult
    if (!mineResult.value?.assets?.length && !mineResult.value?.raw) {
      ElMessage.warning('没有挖到足够具体的证据，试着补充「做了什么、结果是什么、有没有数字」')
    } else {
      ElMessage.success('挖掘完成')
    }
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '挖掘失败，请稍后重试'))
  } finally {
    mining.value = false
  }
}

/** 把挖掘结果回填到计划输入，保持两步分析对齐 */
function useMineForPlan() {
  const r = mineResult.value
  if (!r) return
  const lines: string[] = []
  if (r.positioning) lines.push(`定位：${r.positioning}`)
  for (const a of r.assets || []) {
    lines.push(`- 证据：${a.evidence || ''}；行为：${a.behavior || ''}；能力：${a.capability || ''}；岗位信号：${(a.jobSignals || []).join('/')}`)
  }
  resumeText.value = lines.join('\n')
  ElMessage.success('已回填挖掘结果，请填写目标岗位后生成计划')
  window.scrollTo({ top: document.body.scrollHeight, behavior: 'smooth' })
}

/** 岗位节奏计划 */
async function doPlan() {
  if (planning.value) return
  clearFormError(planError)
  const job = targetJob.value.trim()
  const err = validateRequired(job, '目标岗位')
  if (err) return showFormError(planError, err)
  planning.value = true
  try {
    planResult.value = (await api.post('/api/career/plan', {
      targetJob: job,
      resumeText: resumeText.value.trim(),
      mineSummary: mineResult.value ? JSON.stringify(mineResult.value).slice(0, 1500) : '',
    })) as unknown as PlanResult
    ElMessage.success('计划已生成')
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '生成失败，请稍后重试'))
  } finally {
    planning.value = false
  }
}

function gapVariant(level?: string) {
  if (level === 'HIGH') return 'danger'
  if (level === 'LOW') return 'success'
  return 'warning'
}

// ── v1.36.0 面试故事库 ──

/** 岗位假设卡样式（分数颜色） */
function adviceClass(a: ApplyAdvice) {
  const score = a.score ?? 0
  if (score >= 75 && a.verdict === 'APPLY') return 'good'
  if (score >= 60) return 'mid'
  return 'low'
}

// ── G4（2026-10-18）：故事行内编辑 ──
const editingId = ref<number | null>(null)
const editSaving = ref(false)
const editForm = reactive({
  title: '', situation: '', task: '', action: '',
  result: '', evidence: '', capabilityTags: '', targetTrack: '',
})

/** 进入编辑：把当前故事整份拷进表单（不直接绑 s，避免取消后界面已被改动） */
function startEdit(s: StoryItem) {
  if (editingId.value === s.id) {
    editingId.value = null
    return
  }
  editingId.value = s.id
  editForm.title = s.title || ''
  editForm.situation = s.situation || ''
  editForm.task = s.task || ''
  editForm.action = s.action || ''
  editForm.result = s.result || ''
  editForm.evidence = s.evidence || ''
  editForm.capabilityTags = s.capabilityTags || ''
  editForm.targetTrack = s.targetTrack || ''
  // 编辑与练习面板互斥，否则同屏两个输入区会让人分不清在改什么
  practicingId.value = null
}

/**
 * 保存修改。后端是**部分更新语义**（只覆盖非 null 字段），
 * 这里整份提交，语义等价且在「清空某个字段」时行为可预期。
 * 注意：`checkResult` 不在提交范围内——它是针对内容的质检快照，不该被前端覆盖。
 */
async function saveEdit(id: number) {
  if (!editForm.title.trim()) {
    ElMessage.warning('标题不能为空')
    return
  }
  editSaving.value = true
  try {
    await api.put(`/api/story-bank/${id}`, { ...editForm })
    ElMessage.success('已保存')
    editingId.value = null
    await loadStories()
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '保存失败，请稍后再试'))
  } finally {
    editSaving.value = false
  }
}

/** 加载我的故事库（P2-19：失败要显式标出，不能静默渲染成空态） */
async function loadStories() {
  storiesError.value = false
  try {
    stories.value = asArray<StoryItem>(await api.get('/api/story-bank'))
  } catch {
    storiesError.value = true
  }
}

/** 提炼 STAR 故事候选（不入库，由用户确认后保存） */
async function doExtractStories() {
  if (extracting.value) return
  clearFormError(extractError)
  const n = storyNarrative.value.trim()
  const err = validateRequired(n, '经历描述')
  if (err) return showFormError(extractError, err)
  extracting.value = true
  try {
    const r = (await api.post('/api/story-bank/extract', {
      narrative: n,
      targetTrack: storyTrack.value.trim() || null,
    })) as unknown as { stories?: StoryCandidate[]; raw?: string }
    candidates.value = asArray<StoryCandidate>(r.stories)
    if (!candidates.value.length) {
      ElMessage.warning(r.raw ? 'AI 返回内容未能解析，可重试一次' : '这段描述还提炼不出完整故事，试着补充具体动作和结果')
    } else {
      ElMessage.success(`提炼出 ${candidates.value.length} 条故事候选`)
    }
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '提炼失败，请稍后重试'))
  } finally {
    extracting.value = false
  }
}

/** 把候选存入故事库 */
async function saveStory(c: StoryCandidate) {
  if (!c.title?.trim()) return ElMessage.warning('该候选缺少标题，无法保存')
  try {
    const saved = await api.post('/api/story-bank', {
      title: c.title.trim(),
      situation: c.situation || null,
      task: c.task || null,
      action: c.action || null,
      result: c.result || null,
      evidence: c.evidence || null,
      capabilityTags: (c.capabilities || []).join(',') || null,
      targetTrack: storyTrack.value.trim() || null,
    }) as unknown as StoryItem
    ElMessage.success('已存入故事库')
    candidates.value = candidates.value.filter(x => x !== c)
    // QA 反馈（2026-12-12）：保存成功后列表立即反映新故事——用后端返回的实体做乐观更新，
    // 不再依赖第二次 GET 往返；同时后台再同步一次，保证排序/计数与库完全一致
    if (saved && saved.id) {
      if (!stories.value.some(s => s.id === saved.id)) {
        stories.value = [saved, ...stories.value]
      }
      storiesError.value = false
    }
    await loadStories()
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '保存失败，请稍后重试'))
  }
}

/** 删除故事（P2-20：二次确认，避免误点即永久删除） */
async function removeStory(id: number) {
  const story = stories.value.find((s) => s.id === id)
  try {
    await ElMessageBox.confirm(
      `确定删除故事「${story?.title || '未命名'}」吗？删除后不可恢复。`,
      '删除故事',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
    )
  } catch {
    return // 用户取消
  }
  try {
    await api.delete(`/api/story-bank/${id}`)
    ElMessage.success('已删除')
    if (practicingId.value === id) {
      practicingId.value = null
    }
    loadStories()
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '删除失败，请稍后重试'))
  }
}

/** 展开/收起练习面板 */
function togglePractice(id: number) {
  if (practicingId.value === id) {
    practicingId.value = null
    return
  }
  practicingId.value = id
  practiceAnswer.value = ''
  checkResult.value = null
  followups.value = []
}

/** 六项质检：结构/证据/贴合岗位/废话/风险表达/经得起追问 */
async function doCheck(s: StoryItem) {
  const a = practiceAnswer.value.trim()
  if (!a) return ElMessage.warning('请先输入你的模拟回答')
  checking.value = true
  try {
    checkResult.value = (await api.post(`/api/story-bank/${s.id}/check`, { answer: a })) as unknown as CheckResult
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '质检失败，请稍后重试'))
  } finally {
    checking.value = false
  }
}

/** 追问链：先回答，再追问，再复盘 */
async function doFollowUp(s: StoryItem) {
  const a = practiceAnswer.value.trim()
  if (!a) return ElMessage.warning('请先输入你的模拟回答')
  following.value = true
  try {
    const r = (await api.post(`/api/story-bank/${s.id}/followup`, { answer: a })) as unknown as { followups?: string[] }
    followups.value = asArray<string>(r.followups)
    if (!followups.value.length) ElMessage.warning('没有生成追问，可重试一次')
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '生成追问失败，请稍后重试'))
  } finally {
    following.value = false
  }
}
</script>

<style scoped>
.career-page { max-width: 900px; margin: 0 auto; }
.card { background: var(--c-surface); border: 1px solid var(--c-border-light); border-radius: var(--radius-lg); box-shadow: var(--shadow-sm); padding: 20px 22px; margin-bottom: 16px; }
.card h2 { font-family: var(--font-title); font-size: 19px; font-weight: 700; color: var(--c-text); margin: 0 0 16px; }

/* 编辑式编号（v1.63.1）：与首页 HomeView 的 .step-index 统一为同一形态 ——
 * 等宽小字 + 字距，**不再用填充圆形数字徽章**（DESIGN.md §3 明令禁止的「装饰性圆形数字」）。
 * 同一个「步骤」概念此前在首页与求职诊断里是两套形态，这是本轮最刺眼的一致性缺口。
 * 这里不额外加顶部长细线：步骤已在卡片内，再加一条会与卡片描边重复。 */
.step-head { margin-bottom: 14px; }
.step-index {
  display: block;
  font-family: var(--font-mono);
  font-size: 12px;
  font-weight: 500;
  letter-spacing: 0.16em;
  color: var(--c-text-quaternary);
  margin-bottom: 10px;
}
.step-title { font-size: 16px; font-weight: 600; color: var(--c-text); }
.step-sub { font-size: 13px; color: var(--c-text-tertiary); line-height: 1.6; margin-top: 2px; }

.input { width: 100%; padding: 9px 12px; font-size: 14px; color: var(--c-text); background: var(--c-bg); border: 1px solid var(--c-border-light); border-radius: var(--radius-md); transition: border-color var(--transition-fast); box-sizing: border-box; }
.input:focus { outline: none; border-color: var(--brand-primary); }
.input.ta { resize: vertical; min-height: 72px; font-family: inherit; line-height: 1.7; margin-bottom: 10px; }
.row { display: flex; gap: 12px; align-items: center; }
.row .input { flex: 1; }
.hint { font-size: 12px; color: var(--c-text-quaternary); margin-top: 10px; }
/* v2.2.6：空故事库的 STAR 示例（帮助用户理解输入格式） */
.story-example { margin-top: 8px; line-height: 1.8; color: var(--c-text-tertiary); }
.story-example b { color: var(--brand-primary); }
.form-err { font-size: 13px; color: var(--c-danger); margin: 8px 0 0; line-height: 1.5; }

.result-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 16px; }
/* v1.76.0：原先 padding:0 → 命中区只有 13px 文字高（实测 26×17），
   鼠标都要瞄；补纵向内边距到 24px（WCAG 2.5.8 AA 指针目标下限）。 */
.link-btn { background: transparent; border: none; color: var(--brand-primary); font-size: 13px; font-weight: 500; cursor: pointer; padding: 4px 2px; min-height: 24px; }
.link-btn:hover { text-decoration: underline; }
/* 移动端：scoped 类的 min-height:24 会压过全局 button 的 48，这里显式抬档 */
@media (max-width: 768px) {
  .link-btn { min-height: 48px; }
}

.label { font-size: 12px; font-weight: 600; color: var(--c-text-tertiary); margin-bottom: 8px; letter-spacing: 0.3px; }
.positioning { background: var(--brand-primary-light); border-left: 3px solid var(--brand-primary); border-radius: var(--radius-sm); padding: 12px 14px; margin-bottom: 18px; }
.positioning-text { font-size: 14px; line-height: 1.8; color: var(--c-text-secondary); }

.assets { margin-bottom: 18px; }
.asset { border: 1px solid var(--c-border-light); border-radius: var(--radius-md); padding: 14px 16px; margin-bottom: 10px; background: var(--c-bg-soft); }
.asset-head { font-size: 13px; font-weight: 700; color: var(--brand-primary); margin-bottom: 10px; }
.layer { display: flex; gap: 10px; margin-bottom: 8px; align-items: flex-start; }
.layer:last-child { margin-bottom: 0; }
.layer-tag { flex: none; width: 62px; font-size: 12px; font-weight: 600; padding: 2px 0; text-align: center; border-radius: var(--radius-sm); }
.layer-tag.l1 { background: var(--brand-primary-50); color: var(--brand-primary); }
.layer-tag.l2 { background: var(--brand-primary-100); color: var(--brand-primary); }
.layer-tag.l3 { background: var(--brand-primary-100); color: var(--brand-primary-hover); }
.layer-tag.l4 { background: var(--brand-primary-200); color: var(--brand-primary-active); }
.layer-text { font-size: 13px; line-height: 1.7; color: var(--c-text-secondary); display: flex; flex-wrap: wrap; gap: 6px; }

.two-col { display: grid; grid-template-columns: 1fr 1fr; gap: 16px; }
/* R10-D10：720 → 768（最近标准档；折叠更早发生，方向更保守） */
@media (max-width: 768px) { .two-col { grid-template-columns: 1fr; } }
.mini-block { margin-bottom: 16px; }
.tags { display: flex; flex-wrap: wrap; gap: 6px; }
.plain-list { margin: 0; padding-left: 20px; font-size: 13px; line-height: 1.8; color: var(--c-text-secondary); }
.plain-list.tight { line-height: 1.6; padding-left: 18px; }

.gap-row { display: flex; gap: 8px; align-items: baseline; flex-wrap: wrap; padding: 8px 0; border-bottom: 1px dashed var(--c-border-light); font-size: 13px; }
.gap-row:last-child { border-bottom: none; }
.gap-item { color: var(--c-text); font-weight: 500; }
.gap-action { color: var(--c-text-tertiary); }

.week-grid { display: grid; grid-template-columns: repeat(2, 1fr); gap: 12px; }
/* R10-D10：720 → 768（同上） */
@media (max-width: 768px) { .week-grid { grid-template-columns: 1fr; } }
.week-card { border: 1px solid var(--c-border-light); border-radius: var(--radius-md); padding: 12px 14px; background: var(--c-bg-soft); }
.week-title { font-size: 13px; font-weight: 700; color: var(--brand-primary); margin-bottom: 4px; }
.week-focus { font-size: 13px; color: var(--c-text); font-weight: 500; margin-bottom: 6px; }
.week-deliverable { margin-top: 8px; font-size: 12px; color: var(--c-accent); background: var(--c-accent-soft); border-radius: var(--radius-sm); padding: 6px 8px; line-height: 1.6; }

.track-row { border-bottom: 1px dashed var(--c-border-light); padding: 10px 0; }
.track-row:last-child { border-bottom: none; }
.track-name { font-size: 14px; font-weight: 600; color: var(--c-text); margin-bottom: 6px; }
.track-companies { display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 6px; }
.track-reason { font-size: 13px; color: var(--c-text-tertiary); line-height: 1.6; }

.warn-block { background: var(--c-warning-light); border: 1px solid var(--c-warning); border-radius: var(--radius-md); padding: 12px 14px; font-size: 13px; color: var(--c-warning); }

/* ── v1.36.0：岗位假设卡 ── */
.apply-advice { background: var(--brand-primary-light); border: 1px solid var(--c-border-light); border-radius: var(--radius-md); padding: 14px 16px; margin-bottom: 16px; }
.advice-head { display: flex; align-items: center; gap: 12px; margin-bottom: 10px; }
.advice-score { font-family: var(--font-mono); font-size: 22px; font-weight: 700; }
.advice-score.good { color: var(--c-success); }
.advice-score.mid { color: var(--c-warning); }
.advice-score.low { color: var(--c-danger); }
.advice-section { font-size: 13px; line-height: 1.7; color: var(--c-text-secondary); margin-bottom: 6px; }
.advice-label { font-weight: 600; color: var(--c-text); }
.advice-note { font-size: 12px; color: var(--c-text-quaternary); margin-top: 6px; }

/* ── v1.36.0：面试故事库 ── */
.story-card { border: 1px solid var(--c-border-light); border-radius: var(--radius-md); padding: 14px 16px; margin-bottom: 12px; background: var(--c-bg-soft); }
.story-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; margin-bottom: 10px; }
.story-title { font-size: 15px; font-weight: 700; color: var(--c-text); }
.story-actions { display: flex; gap: 14px; }
.link-btn.danger { color: var(--c-danger); }
.story-grid { display: grid; grid-template-columns: 1fr; gap: 6px; margin-bottom: 8px; }
.story-item { font-size: 13px; line-height: 1.7; color: var(--c-text-secondary); display: flex; gap: 8px; align-items: baseline; }
.s-tag { flex: none; width: 34px; font-size: 12px; font-weight: 600; text-align: center; padding: 1px 0; border-radius: var(--radius-sm); background: var(--brand-primary-50); color: var(--brand-primary); }

.practice { margin-top: 12px; border-top: 1px dashed var(--c-border-light); padding-top: 12px; }
.check-result { background: var(--c-surface); border: 1px solid var(--c-border-light); border-radius: var(--radius-md); padding: 12px 14px; margin-top: 10px; }
.check-score { font-size: 13px; font-weight: 600; color: var(--c-text); margin-bottom: 8px; }
.check-score b { color: var(--brand-primary); font-size: 16px; }
.check-item { display: flex; gap: 8px; align-items: baseline; font-size: 13px; padding: 4px 0; flex-wrap: wrap; }
.check-name { font-weight: 600; color: var(--c-text); flex: none; }
.check-comment { color: var(--c-text-tertiary); }
.check-suggestion { font-size: 13px; line-height: 1.7; color: var(--c-text-secondary); background: var(--brand-primary-light); border-radius: var(--radius-sm); padding: 8px 10px; margin-top: 8px; }

/* ── G4：故事行内编辑 ──
   刻意不用 @media：项目门禁只允许已登记的断点，而 auto-fit + minmax 本身就能自适应列数，
   既不新增断点，也不用为「桌面两列 / 移动一列」各写一套。 */
.edit-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(260px, 1fr));
  gap: 0 14px;
}
.edit-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.edit-field > span {
  font-size: 12px;
  color: var(--c-text-tertiary);
}
.edit-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-top: 4px;
}
.edit-hint {
  font-size: 12px;
  line-height: 1.6;
  color: var(--c-text-tertiary);
}
</style>
