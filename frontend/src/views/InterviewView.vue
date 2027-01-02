<template>
  <div class="interview-page">
    <WorkspaceLead chapter="面试训练" title="模拟面试" scene="voice"
      summary="选择目标岗位和难度，完成练习后查看逐题反馈。" />

    <!-- Step 1: 创建会话 -->
    <div v-if="!sessionId" class="setup-card fade-in-up">
      <!-- N1 断点续面：设置页提示「有未完成的面试」。
           此前只能从「面试历史」回看题目与复盘报告，**没有回到答题现场的入口**，
           用户会以为未完成的面试只能作废。 -->
      <div v-if="ongoingSession" class="resume-note" role="status">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M12 8v4l3 3 M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z"
            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
        <span>{{ ongoingLabel }}</span>
        <button class="resume-note-action" @click="goResume">继续作答</button>
      </div>
      <div class="form-grid">
        <div class="field-row">
          <TargetJobPicker v-model="jobDesc" />
          <div class="count-hint" data-target-job-hint>填写真实岗位名称（2–120 字，如「Java 后端开发工程师」「产品经理」），不要填「测试」「aaa」「正常字符串」等占位词；默认按简体中文出题</div>
          <!-- v2.3.0（Q04/Q05）：岗位名校验改为内联提示（输入即清），不再依赖 3 秒就消失的 toast 残留 -->
          <div v-if="jobError" class="field-error" role="alert" data-target-job-error>{{ jobError }}</div>
        </div>
        <div class="field-row">
          <label for="interview-lang">出题与评语语言</label>
          <select id="interview-lang" v-model="languagePref" class="lang-select" data-interview-lang>
            <option value="zh-CN">简体中文（默认）</option>
            <option value="en">English（英文出题）</option>
          </select>
          <div class="count-hint">中文岗位默认强制简体中文题干与评语；如需英文面试练习可切换为 English。</div>
        </div>
        <div class="field-row">
          <label for="practice-resume">简历摘要 <span class="optional">（可选）</span></label>
          <BaseTextarea id="practice-resume" v-model="resumeText" :rows="4" placeholder="粘贴简历核心内容，AI 将据此定制题目" />
        </div>
        <div class="field-row">
          <label for="practice-count">题目数量</label>
          <div class="count-stepper">
            <button aria-label="减少题目数量" @click="count = Math.max(3, count - 1)" :disabled="count <= 3">−</button>
            <input id="practice-count" class="count-input" type="number" v-model.number="count"
              min="3" max="10" @blur="count = Math.min(10, Math.max(3, count || 5))" />
            <button aria-label="增加题目数量" @click="count = Math.min(10, count + 1)" :disabled="count >= 10">+</button>
          </div>
          <div class="count-hint">建议 5 题，约 20-30 分钟（3-10 题）</div>
        </div>
        <div class="field-row">
          <label>难度偏好 <span class="optional">（自适应按历史成绩）</span></label>
          <div class="difficulty-pref">
            <button v-for="o in DIFF_OPTIONS" :key="o.value" type="button"
              class="pref-btn" :aria-pressed="difficultyPref === o.value" :class="{ active: difficultyPref === o.value }"
              @click="difficultyPref = o.value">
              {{ o.label }}
            </button>
          </div>
        </div>
        <!-- 错题本带入聚焦项时的提示 -->
        <Transition name="fade">
          <div v-if="focusNote" class="focus-note" role="status">
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M12 3a4 4 0 0 1 4 4c0 2-4 4-4 6m0 8h.01M12 19v-6" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
            </svg>
            <span>{{ focusNote }}</span>
          </div>
        </Transition>
      </div>
      <BaseButton variant="gradient" :loading="loading" :disabled="loading" @click="startInterview">
        {{ loading ? '正在准备…' : '开始面试' }}
      </BaseButton>

      <!-- 生成分步进度（v1.23.2 优化①：消除 2-3 分钟生成的"黑盒等待"） -->
      <div v-if="loading" class="gen-progress" role="status" aria-live="polite">
        <div class="gen-steps">
          <div v-for="(s, i) in GEN_STEPS" :key="s" class="gen-step"
            :class="{ active: genStep === i + 1, done: genStep > i + 1 }">
            <span class="gen-dot">
              <svg v-if="genStep > i + 1" width="12" height="12" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M20 6L9 17l-5-5" stroke="currentColor" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
              <span v-else class="gen-dot-inner" :class="{ pulse: genStep === i + 1 }"></span>
            </span>
            <span class="gen-label">{{ s }}</span>
            <span v-if="genStep === i + 1" class="gen-elapsed">{{ genElapsed }}s</span>
          </div>
        </div>
        <div class="gen-bar" aria-hidden="true">
          <div class="gen-bar-fill" :style="{ width: genProgress + '%' }"></div>
        </div>
        <p class="gen-server-status">
          <span class="gen-heartbeat" aria-hidden="true"></span>
          <span>服务端状态：{{ genServerStageText }}<template v-if="genServerProgress != null && genServerProgress > 0"> · 进度 {{ genServerProgress }}%</template><template v-if="genLastSyncAt"> · 状态已同步</template></span>
        </p>
        <p class="gen-tip">题目由 AI 生成，{{ GEN_DURATION_TEXT }}，可切去其他页面或打开「我的任务」查看，完成后自动进入答题</p>
      </div>

      <!-- C-03/C-04（v1.113.0）：出题失败/等待超时后的页面内常驻说明与明确选择 -->
      <div v-if="genError && !loading" class="gen-error-bar" role="alert" data-testid="interview-gen-error">
        <p class="gen-error-text">{{ genError }}</p>
        <div class="gen-error-actions">
          <BaseButton variant="gradient" size="sm" @click="retryGen">重新生成</BaseButton>
          <BaseButton variant="ghost" size="sm" @click="openMyTasks">打开我的任务</BaseButton>
          <BaseButton v-if="genErrorTaskId" variant="ghost" size="sm" @click="cancelFailedTask">取消后台任务</BaseButton>
        </div>
      </div>
    </div>

    <!-- Step 2: 面试进行中 -->
    <div v-else class="interview-session fade-in">
      <!-- 进度条 -->
      <div class="progress-wrap">
        <!-- v1.44.0：显示本场面试的目标岗位。
             此前从「面试历史」继续面试时，整页找不到「我在面什么岗位」——
             数据其实早在 jobDesc 里（resumeSession 已回填），只是模板没渲染。 -->
        <p v-if="jobDesc.trim()" class="session-job">
          <span class="session-job-label">目标岗位</span>
          <span class="session-job-name">{{ jobDesc.trim() }}</span>
        </p>
        <div class="progress-info">
          <span class="progress-label">面试进度</span>
          <div style="display: flex; align-items: center; gap: 12px;">
            <span class="progress-count">
              第 {{ currentMainNo }} / {{ mainTotal }} 题
              <span v-if="currentIsFollowUp" class="followup-tag">追问</span>
            </span>
            <BaseButton variant="ghost" size="sm" @click="confirmFinishEarly">结束本场</BaseButton>
          </div>
        </div>
        <div class="progress-bar" role="progressbar" :aria-valuenow="progress" aria-valuemin="0" aria-valuemax="100">
          <div class="progress-fill" :style="{ width: progress + '%' }"></div>
        </div>
      </div>

      <!-- 题目卡片 -->
      <div v-if="currentQ" class="question-card">
        <div class="q-meta">
          <span class="tag tag-category">{{ currentQ.category }}</span>
          <span class="tag" :class="diffClass(currentQ.difficulty)">{{ currentQ.difficulty }}</span>
        </div>
        <h3 class="q-title">{{ currentQ.question }}</h3>

        <!-- SSE 流式 AI 提示 -->
        <div class="hint-section">
          <button class="hint-toggle" :aria-expanded="hintOpen" aria-controls="hint-body" @click="hintOpen = !hintOpen">
            <svg class="hint-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M9 21h6 M10 18h4 M12 2a7 7 0 0 0-4 12.7c.6.5 1 1.3 1 2.1V17h6v-.2c0-.8.4-1.6 1-2.1A7 7 0 0 0 12 2z"
                stroke="var(--brand-primary)" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
            <span>AI 实时提示</span>
            <span class="hint-arrow" :class="{ open: hintOpen }">▾</span>
          </button>
          <div v-if="hintOpen" id="hint-body" class="hint-body">
            <!-- 提示不是自动拉取：给出了一句「点按钮才生成」的说明，避免空态显示成「等待获取」 -->
            <p v-if="!streamContent && !streaming" class="hint-empty">
              提示不会自动生成：点下方按钮后，AI 会结合本题与你的简历给出作答思路（可以边想边看）。
            </p>
            <div v-if="streamContent || streaming" class="stream-box md-body is-compact" v-html="streamHtml"></div>
            <div class="hint-actions">
              <BaseButton variant="ghost" size="sm" :loading="streaming" :disabled="streaming" @click="startHint">
                {{ streaming ? '获取中…' : (streamContent ? '重新获取' : '获取 AI 提示') }}
              </BaseButton>
              <BaseButton v-if="streaming" variant="ghost" size="sm" @click="stopStream">停止</BaseButton>
            </div>
          </div>
        </div>

        <!-- 答题区 -->
        <div class="answer-section">
          <label>你的回答</label>
          <!-- E-02：续做时告知「本题已作答」，避免答案框空白让用户以为记录丢失 -->
          <p v-if="currentAnsweredScore != null" class="answered-hint" role="status">
            本题此前已作答，得分 {{ currentAnsweredScore }} 分；如需重答，请输入新回答后再次提交。
          </p>
          <!-- 语音作答入口 -->
          <div v-if="speechSupported" class="speech-bar">
            <BaseButton variant="ghost" size="sm" :class="{ 'is-recording': speechRecording }"
              :loading="speechRecording" @click="toggleSpeech">
              <svg v-if="!speechRecording" width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M12 2a3 3 0 0 1 3 3v6a3 3 0 1 1-6 0V5a3 3 0 0 1 3-3z M19 10v1a7 7 0 0 1-14 0v-1 M12 18.5V21" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
              <span v-else class="rec-dot" aria-hidden="true"></span>
              {{ speechRecording ? '语音识别中… 再点一下结束' : '语音作答' }}
            </BaseButton>
            <span v-if="speechFeedback" class="speech-feedback">{{ speechFeedback }}</span>
          </div>
          <div v-else class="speech-bar speech-unsupported">
            <span>当前浏览器不支持语音识别，请使用 Chrome/Edge 开启语音作答与表达分析</span>
          </div>
          <BaseTextarea v-model="userAnswer" :rows="6" placeholder="请输入你的回答，可结合项目经验展开…（Ctrl+Enter 提交，或用上方语音作答）"
            @keydown.ctrl.enter="submitAnswer" @keydown.meta.enter="submitAnswer" />
          <!-- 内联空提交提示（体验测试 2027-01-01 · 问题2）：此前只弹 3 秒 toast，
               自动化走查里观察到提示长期残留且不随成功提交清除；改为输入框下方
               常驻内联错误，输入即清除、成功提交即清除。 -->
          <p v-if="answerError" class="answer-inline-error" role="alert">{{ answerError }}</p>

          <!-- 多模态附图（v1.30.0）：上传代码截图/白板草图/证书，AI 结合图片评估 -->
          <div class="attach-bar">
            <BaseButton variant="ghost" size="sm" :loading="imageUploading" :disabled="imageUploading" @click="pickImageFile">
              <svg v-if="!imageUploading" width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <rect x="3" y="4" width="18" height="16" rx="2" stroke="currentColor" stroke-width="2"/>
                <circle cx="9" cy="10" r="2" stroke="currentColor" stroke-width="2"/>
                <path d="M21 16l-4-4-7 7M11 19l3-3" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
              </svg>
              <span v-else class="rec-dot" aria-hidden="true"></span>
              {{ imageUrl ? '重新上传截图' : (imageUploading ? '上传中…' : '上传附图（截图/草图/证书）') }}
            </BaseButton>
            <input ref="imageInputEl" type="file" accept="image/*" hidden @change="onImageSelected" />
            <span v-if="imageUrl" class="attach-hint" title="附图将先由视觉模型识别为文字描述，再结合文字作答一起评估">已附加 1 张图片（识别后参与评估）</span>
            <template v-if="imageUrl">
              <img :src="imageSignedUrl" class="attach-preview" alt="作答附图" />
              <button class="attach-remove" aria-label="移除附图" :title="'移除附图'" @click="removeImage">×</button>
            </template>
          </div>

          <div class="action-row">
            <BaseButton variant="gradient" :loading="evalLoading" :disabled="evalLoading" @click="submitAnswer">
              {{ evalLoading ? '评估中…' : '提交回答' }}
            </BaseButton>
            <BaseButton v-if="hasNextMain" variant="ghost" :disabled="evalLoading" @click="nextQuestion">跳过本题</BaseButton>
            <BaseButton v-if="!hasNextMain" variant="success" @click="finishSession">结束面试</BaseButton>
            <BaseButton variant="ghost" :disabled="evalLoading" title="已提交的作答与分数会自动保存在云端，稍后从本页「继续作答」接着练" @click="pauseAndSaveSession">
              暂停并稍后继续
            </BaseButton>
          </div>

          <!-- E-09：评分失败 → 页面内一条提示 + 原地重试（答案与附图已保留，无需重录） -->
          <div v-if="evalFailed && !evalLoading" class="eval-failed" role="alert">
            <span class="eval-failed-text">评分失败：{{ evalFailMsg }}</span>
            <div class="eval-failed-actions">
              <BaseButton variant="gradient" size="sm" @click="submitAnswer">重试评估</BaseButton>
              <BaseButton v-if="imageUrl" variant="ghost" size="sm" data-retry-text-only @click="retryWithoutImage">
                移除图片仅按文字评估
              </BaseButton>
            </div>
          </div>

          <!-- 评分等待反馈（P2-21）：让用户看得出是在评估，而不是卡死了 -->
          <div v-if="evalLoading" class="eval-waiting" role="status" aria-live="polite">
            <span class="eval-waiting-dot" aria-hidden="true"></span>
            <span class="eval-waiting-text">
              {{ evalLongWait ? 'AI 正在深度评估你的回答，请稍候…' : 'AI 正在评估你的回答（通常 10–30 秒）…' }}
            </span>
            <span class="eval-waiting-elapsed">已用 {{ evalElapsed }}s</span>
          </div>
          <p v-if="evalLoading && evalLongWait" class="eval-waiting-hint">
            评分通常需要 10–30 秒，偶尔会更久。请勿刷新页面，以免丢失当前答题进度。
          </p>
        </div>
      </div>

      <!-- 评估结果卡片 -->
      <div v-if="evalResult" class="eval-card fade-in-up">
        <p style="font-size: 12px; color: var(--c-text-tertiary); margin-bottom: 8px;">AI 生成，仅供辅助参考</p>
        <p v-if="evalResult.imageNote" class="image-note-tip" role="status" data-image-note>{{ evalResult.imageNote }}</p>
        <div class="eval-head">
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none">
            <path d="M3 3v18h18 M7 14l4-4 4 4 5-5" stroke="var(--brand-primary)" stroke-width="2"
              stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
          <h4>AI 评估结果</h4>
        </div>
        <div class="eval-scores">
          <div class="score-item">
            <div class="score-num num-display">
              {{ evalResult.overallScore ?? EMPTY }}
            </div>
            <div class="score-name">综合</div>
          </div>
          <div class="score-divider"></div>
          <div class="score-item">
            <div class="score-num num-display">
              {{ evalResult.completeness ?? EMPTY }}
            </div>
            <div class="score-name">完整性</div>
          </div>
          <div class="score-divider"></div>
          <div class="score-item">
            <div class="score-num num-display">
              {{ evalResult.accuracy ?? EMPTY }}
            </div>
            <div class="score-name">准确性</div>
          </div>
          <div class="score-divider"></div>
          <div class="score-item">
            <div class="score-num num-display">
              {{ evalResult.expression ?? EMPTY }}
            </div>
            <div class="score-name">表达力</div>
          </div>
        </div>
        <div v-if="evalResult.improvements?.length" class="improve-list">
          <div class="improve-title">改进建议</div>
          <ul>
            <li v-for="(i, idx) in evalResult.improvements" :key="idx">{{ i }}</li>
          </ul>
        </div>
        <div class="action-row">
          <BaseButton variant="ghost" :loading="favoriting" :disabled="favoriting" @click="toggleFavorite">
            {{ isCurrentFavorited ? '已收藏' : '收藏题目' }}
          </BaseButton>
          <!-- v2.3.0（Q04）：收藏标记加载失败改为就地常驻提示 + 重试，不再弹 3 秒就飘走的全局 info -->
          <span v-if="favoriteSyncFailed" class="fav-sync-note" role="status">
            收藏状态暂未同步
            <button type="button" class="fav-sync-retry" @click="loadFavoriteIds">重试</button>
          </span>
          <BaseButton variant="ghost" :loading="followingUp" :disabled="followingUp" @click="deepFollowUp">深挖提问</BaseButton>
          <BaseButton v-if="hasNextMain" variant="gradient" :disabled="evalLoading" @click="nextQuestion">下一题</BaseButton>
          <BaseButton v-else variant="success" @click="finishSession">结束面试</BaseButton>
        </div>
      </div>
    </div>

    <!-- Step 3: 面试复盘报告弹窗（第三批 A：抽出 ReportPanel，供历史回看复用） -->
    <Teleport to="body">
      <Transition name="report-fade">
        <!-- P2-29：遮罩不再关闭报告。
             复盘报告是一次面试的核心产出物，而 reportOpen 全仓只有 finishSession 一处置真、
             resetSession 又已清空 questions/sessionId —— 一旦误点遮罩就永久失去查看入口，
             用户只能重做一场面试。关闭动作收敛到右上角 ✕ 与底部两个明确按钮。 -->
        <ReportPanel
          v-if="reportOpen && answeredCount"
          :evals="sessionEvals"
          :job-title="reportJobTitle"
          :scope-text="reportScopeText"
          :compare="reportCompareView"
          :compare-loaded="historyCompareLoaded"
          :sharing="sharing"
          @close="closeReportGoSetup"
          @go-history="closeReportGoHistory"
          @export-pdf="exportPdf"
          @share="shareCard"
        />
      </Transition>
    </Teleport>
  </div>
</template>

<script setup lang="ts">
import WorkspaceLead from '../components/WorkspaceLead.vue'
import { ref, computed, onMounted, onUnmounted, watch } from 'vue'
import { useRouter, useRoute, onBeforeRouteLeave } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import api, { AI_TIMEOUT, getErrMessage, apiBaseUrl } from '../api'
import { authState, isTokenValid, clearAuth } from '../auth'
import TargetJobPicker from '../components/TargetJobPicker.vue'
import renderMarkdown from '../utils/markdown'
import { createSpeechRecorder, isSpeechSupported } from '../utils/speech'
import { compareWithHistory, suggestNextTarget } from '../utils/reportCompare'
import { nextGenProgress } from '../utils/genProgress'
import { EMPTY } from '../utils/format'
import { isAnswered, isResumableSession, resumeStartIndex } from '../utils/interviewResume'
import { buildReportView, buildScopeText, findDim, type ReportCompareView, type ReportEvalInput } from '../utils/reportView'
import { BaseButton, BaseInput, BaseTextarea } from '../components'
import ReportPanel from '../components/ReportPanel.vue'
// P2-17：复用已有的增量 SSE 解析器（状态在实例上，天然支持跨 chunk 的事件）
import { AgentSseParser } from '../utils/agentSse'
import { buildEvaluateBody, buildSessionAnswerBody, snapshotQuestion } from '../utils/interviewAnswer'
import { validateJobTitle } from '../utils/jobTitle'
import { cancelServerTask, runServerTask } from '../utils/serverTask'
import { openTaskDrawer } from '../utils/myTasks'
import { startElapsedTicker } from '../utils/elapsedTicker'
import { requestCloseTargetJobPicker } from '../utils/uiEvents'

const router = useRouter()
const route = useRoute()

/**
 * 从错题本等入口带入的聚焦参数：
 * - focus：需重点考察的薄弱分类（逗号分隔），作为本次出题的 focusCategories
 * - job：预填目标岗位
 * - count：预填题目数量
 * - difficulty：预填难度偏好
 * 仅在携带 query 时生效；直接进入面试页时为空，走历史自适应逻辑。
 */
const FOCUS_OVERRIDE = typeof route.query.focus === 'string' ? route.query.focus.trim() : ''
const routeJob = typeof route.query.job === 'string' ? route.query.job : ''
const routeCount = typeof route.query.count === 'string' ? Number(route.query.count) : NaN
const routeDiff = typeof route.query.difficulty === 'string' ? route.query.difficulty : ''

/** 难度偏好选项：''=自适应（按历史成绩），其余向对应难度倾斜 */
const DIFF_OPTIONS = [
  { value: '', label: '自适应' },
  { value: 'EASY', label: '打基础' },
  { value: 'MEDIUM', label: '稳中有升' },
  { value: 'HARD', label: '挑战自我' },
]

interface Question {
  id?: number
  question: string
  category: string
  difficulty: string
  referenceAnswer?: string
  /**
   * 后端返回字段：已持久化的用户回答与评分（P2-26 用于统计会话累计作答量）。
   * 此前接口未声明这两个字段，导致「从历史恢复时该会话已有几题作答」这一信息在前端不可见。
   */
  userAnswer?: string | null
  evaluationScore?: number | null
  /** 服务端已落库的维度明细（JSON 字符串）；E-03 用于续做后恢复复盘报告 */
  evalDetail?: string | null
  /**
   * 是否为「深挖提问」产生的追问（P1-7）。
   * 追问只作为当前题的附加作答，不占用本场题量，也不改变「第 X / N 题」的语义。
   */
  isFollowUp?: boolean
}

interface EvalResult {
  overallScore?: number
  completeness?: number
  accuracy?: number
  expression?: number
  improvements?: string[]
  /** P2-05：附图识别降级时后端返回的说明（本次按文字作答评估） */
  imageNote?: string
}

const jobDesc = ref(routeJob)
const resumeText = ref('')

// v2.3.0（Q04/Q05）：目标岗位内联错误（输入即清）+ 占位词校验
const jobError = ref('')
watch(jobDesc, () => { if (jobError.value) jobError.value = '' })

// 简历分析页"带着这份简历去模拟面试"带入的简历摘要（v1.23.2 优化③，读取后即清除）
const PREFILL_RESUME_KEY = 'interview_prefill_resume'
try {
  const prefillResume = sessionStorage.getItem(PREFILL_RESUME_KEY)
  if (prefillResume) {
    resumeText.value = prefillResume
    sessionStorage.removeItem(PREFILL_RESUME_KEY)
  }
} catch {
  /* sessionStorage 不可用时忽略 */
}

const count = ref(!Number.isNaN(routeCount) ? Math.min(10, Math.max(3, routeCount)) : 5)
const difficultyPref = ref(routeDiff && DIFF_OPTIONS.some((o) => o.value === routeDiff) ? routeDiff : '')
const languagePref = ref<'zh-CN' | 'en'>('zh-CN')
const targetJobErr = ref('')
const loading = ref(false)

// ── 生成分步进度（v1.23.2 优化①）──
/**
 * AI 生成题目的耗时口径 —— **唯一真源**（Y-01）。
 * 步骤文案与下方 `.gen-tip` 都引用它：此前两处各写一份，v1.66.0 只改了步骤文案，
 * tip 仍停在「2-3 分钟」，同一事实在同屏自相矛盾。抽成常量后从结构上杜绝再次漂移。
 */
const GEN_DURATION_TEXT = '通常 20 秒 – 2 分钟（上游繁忙时可能更久）'
/** 生成流程各阶段文案，genStep 取值 1-4 对应数组下标 0-3 */
const GEN_STEPS = ['连接后端服务', '分析历史成绩', `AI 生成题目（${GEN_DURATION_TEXT}）`, '保存题目'] as const
const genStep = ref(0)
const genElapsed = ref(0)
/** AI 生成阶段的感知进度条：渐近逼近 95%，完成后置 100 */
const genProgress = ref(0)
let stopGenTicker: (() => void) | null = null
let genStartAt = 0
/** 服务端任务真实状态与进度（每次轮询回写，不受前端定时器节流影响） */
const genServerStatus = ref('')
const genServerProgress = ref<number | null>(null)
const genLastSyncAt = ref(0)
const genServerStageText = computed(() => {
  const st = genServerStatus.value
  if (st === 'QUEUED') return '排队等待生成资源'
  if (st === 'RUNNING') return 'AI 正在后台生成题目'
  if (st === 'SUCCEEDED') return '题目已生成，正在保存'
  return genStep.value >= 3 ? '正在请求 AI 出题服务' : '正在连接与准备上下文'
})

function trackServerTaskProgress(info: { status: string; progress: number | null }) {
  genServerStatus.value = info.status
  genServerProgress.value = info.progress
  genLastSyncAt.value = Date.now()
}
/** 出题失败/超时的常驻说明（C-03）与仍可能在后台运行的 taskId（C-04） */
const genError = ref('')
const genErrorTaskId = ref<number | null>(null)

function retryGen() {
  genError.value = ''
  genErrorTaskId.value = null
  void startInterview()
}
function openMyTasks() {
  openTaskDrawer()
}
async function cancelFailedTask() {
  if (genErrorTaskId.value) await cancelServerTask(genErrorTaskId.value)
  genErrorTaskId.value = null
  ElMessage.success('已请求取消后台任务')
}

function syncGenElapsed() {
  if (!genStartAt) return
  genElapsed.value = Math.max(0, Math.floor((Date.now() - genStartAt) / 1000))
  if (genStep.value >= 3) {
    genProgress.value = nextGenProgress(genProgress.value)
  }
}

function startGenProgress() {
  genStep.value = 1
  genElapsed.value = 0
  genProgress.value = 4
  genServerStatus.value = ''
  genServerProgress.value = null
  genLastSyncAt.value = 0
  genStartAt = Date.now()
  if (stopGenTicker) stopGenTicker()
  stopGenTicker = startElapsedTicker(() => syncGenElapsed(), 1000)
}

function stopGenProgress(success = false) {
  if (stopGenTicker) {
    stopGenTicker()
    stopGenTicker = null
  }
  genStartAt = 0
  if (success) {
    genStep.value = GEN_STEPS.length + 1 // 全部打勾
    genProgress.value = 100
  }
}

/** 由错题本带入聚焦项时的提示文案 */
const focusNote = computed(() => FOCUS_OVERRIDE ? `已聚焦薄弱分类：${FOCUS_OVERRIDE}` : '')
const sessionId = ref('')
const questions = ref<Question[]>([])
/** 本场计划题量（深挖追问不计入）：用于「第 X / N 题」与复盘报告口径 */
const planCount = ref(0)
const qIndex = ref(0)
const userAnswer = ref('')
const evalLoading = ref(false)
const evalResult = ref<EvalResult | null>(null)
/** 空提交内联错误（问题2）：输入内容变化或提交成功时自动清除，不残留 */
const answerError = ref('')
// 输入即清除内联错误 —— 错误文案只描述「此刻不能提交的原因」，原因消失文案就消失
watch(userAnswer, () => { if (answerError.value) answerError.value = '' })
/** 「结束本场」确认弹窗防重入标志（问题5）：确认未完成时忽略再次点击 */
const finishConfirmBusy = ref(false)
// E-09：评分失败的内联状态（含可重试按钮），替代两条重复 Toast
const evalFailed = ref(false)
const evalFailMsg = ref('')

// ── 评分等待反馈（P2-21）──
/**
 * 评分耗时实测 11s ~ 71s（同一题三次独立评分也有 1.4x 波动），而此前界面上只有
 * 按钮 loading，用户无法区分「AI 正在评估」与「已经卡死」；长尾场景下用户会刷新页面，
 * 反而丢失当前答题进度。这里给出已用时长与长等待文案。
 */
const evalElapsed = ref(0)
let evalTimer: ReturnType<typeof setInterval> | null = null
let evalStartAt = 0
/** 超过该秒数后切换为「深度评估」文案 */
const EVAL_LONG_WAIT_SEC = 15
const evalLongWait = computed(() => evalElapsed.value >= EVAL_LONG_WAIT_SEC)

function syncEvalElapsed() {
  if (!evalStartAt) return
  evalElapsed.value = Math.max(0, Math.floor((Date.now() - evalStartAt) / 1000))
}

function startEvalTimer() {
  evalElapsed.value = 0
  evalStartAt = Date.now()
  if (evalTimer) clearInterval(evalTimer)
  evalTimer = setInterval(syncEvalElapsed, 1000)
  document.addEventListener('visibilitychange', syncEvalElapsed)
}

function stopEvalTimer() {
  if (evalTimer) {
    clearInterval(evalTimer)
    evalTimer = null
  }
  evalStartAt = 0
  document.removeEventListener('visibilitychange', syncEvalElapsed)
  evalElapsed.value = 0
}
const streaming = ref(false)
const streamContent = ref('')
const hintOpen = ref(false)

// ── 多模态附图（v1.30.0）──
const imageInputEl = ref<HTMLInputElement | null>(null)
const imageUrl = ref('')
// P2-06：预览专用签名 URL（bucket 转私有后公开 URL 无法直接展示）
const imageSignedUrl = ref('')
const imageUploading = ref(false)
function pickImageFile() {
  imageInputEl.value?.click()
}
async function onImageSelected(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = '' // 允许重复选择同一文件
  if (!file) return
  if (!file.type.startsWith('image/')) return ElMessage.warning('请选择图片文件')
  if (file.size > 5 * 1024 * 1024) return ElMessage.warning('图片不能超过 5MB')
  imageUploading.value = true
  try {
    const form = new FormData()
    form.append('file', file)
    const res = await api.post('/api/interview/upload-image', form) as unknown as { url?: string; signedUrl?: string }
    if (!res?.url) throw new Error('未返回图片地址')
    imageUrl.value = res.url
    // P2-06：bucket 转私有后公开 URL 无法直接预览，优先使用后端签发的短时效签名 URL 展示
    imageSignedUrl.value = res.signedUrl || res.url
    ElMessage.success('附图已上传，提交后 AI 将结合图片评估')
  } catch (err: unknown) {
    ElMessage.error(getErrMessage(err, '图片上传失败'))
  } finally {
    imageUploading.value = false
  }
}
function removeImage() {
  imageUrl.value = ''
  imageSignedUrl.value = ''
}

/**
 * 处理 ?taskId=（含 regenerate=1）入口，返回是否接管了本次路由。
 *
 * <p>任务中心是浮层抽屉：在 /interview 页内点「去看看 / 重新生成」只会改变 query，
 * 组件不会重新挂载。只在 onMounted 处理会让「重新生成」静默无效
 * （2026-10-31 演练实测：任务确实新建了，但页面没有任何反应），故同时挂 watch。
 */
function handleTaskQuery(): boolean {
  // P1-2：从任务中心「去看看」回来时带 ?taskId=，直接取回结果并重建会话
  const rawTaskId = typeof route.query.taskId === 'string' ? route.query.taskId : ''
  const taskId = Number(rawTaskId)
  if (!rawTaskId || !Number.isInteger(taskId) || taskId <= 0) return false
  // P1-3：抽屉里的「重新生成」会带上 regenerate=1，用原任务入参快照重跑一次
  const regenerate = route.query.regenerate === '1'
  void recoverFromTask(taskId, regenerate)
  // 与 sessionId 同口径：清掉 query，避免刷新重复触发（重复恢复会多建出空会话）
  const q = { ...route.query }
  delete q.taskId
  delete q.regenerate
  router.replace({ path: '/interview', query: q }).catch(() => {})
  return true
}

// 同页任务入口：query 变化不会重新挂载组件，必须靠 watch 触发
watch(
  () => [route.query.taskId, route.query.regenerate],
  () => { handleTaskQuery() },
)

// 通过 ?sessionId= 载入指定会话（从收藏题库发起面试等入口进入时直接答题）
onMounted(() => {
  void loadFavoriteIds()
  if (handleTaskQuery()) return
  const sid = typeof route.query.sessionId === 'string' ? route.query.sessionId : ''
  if (sid) {
    resumeSession(sid)
    // 载入后清理 query 中的 sessionId，避免刷新重复触发
    const q = { ...route.query }
    delete q.sessionId
    router.replace({ path: '/interview', query: q }).catch(() => {})
  } else {
    // N1：没指定会话时，看看有没有未完成的面试可以直接继续
    loadOngoingSession()
  }
})

/**
 * N1 断点续面：设置页的「未完成面试」提示。
 *
 * <p>为什么需要它：此前只能从「面试历史」回看题目与复盘报告，**没有回到答题现场的入口**，
 * 用户会以为未完成的面试只能作废。
 *
 * <p>⚠️ **只按 status 判是不够的** —— 真实站点实测发现存在 **ONGOING 但题目数为 0** 的会话
 * （会话已创建、题目没落库，例如生成中断）。点「继续作答」只会得到「该会话暂无题目」
 * 并弹回本页，而本页又会再次提示 → **死循环**。所以必须顺带确认它真的有题目。
 * 只探前 {@link MAX_PROBE} 个候选（会话多时不打一串请求）；任何异常都按「不可用」处理。
 *
 * <p>失败静默 —— 这只是附加信息，不该因为接口失败就打扰用户或阻塞开始面试。
 */
const ongoingSession = ref<{ sessionId: string; jobDescription: string } | null>(null)

const MAX_PROBE = 3

async function loadOngoingSession() {
  try {
    const list = (await api.get('/api/session/list')) as unknown as Array<{
      sessionId: string
      jobDescription?: string
      status?: string
    }>
    const candidates = (Array.isArray(list) ? list : [])
      .filter((s) => isResumableSession(s.status))
      .slice(0, MAX_PROBE)
    for (const s of candidates) {
      const qs = (await api.get(`/api/session/${s.sessionId}/questions`)) as unknown as unknown[]
      if (Array.isArray(qs) && qs.length > 0) {
        ongoingSession.value = { sessionId: s.sessionId, jobDescription: s.jobDescription || '' }
        return
      }
    }
    ongoingSession.value = null
  } catch {
    ongoingSession.value = null
  }
}

const ongoingLabel = computed(() => {
  const s = ongoingSession.value
  if (!s) return ''
  return `你有一次未完成的面试${s.jobDescription ? `（${s.jobDescription}）` : ''}`
})

function goResume() {
  const s = ongoingSession.value
  if (s) resumeSession(s.sessionId)
}

/** 载入一个已存在会话的题目集并进入答题（不复用旧回答，从头作答） */
async function resumeSession(targetId: string) {
  loading.value = true
  try {
    // P3-27：同时取会话元信息回填岗位描述。此前只取题目数组（该接口不含 jobDescription），
    // 于是 jobDesc 保持空串，复盘报告副题 / 导出 PDF 页眉 / 分享卡片主标题与文件名
    // 四处都会显示「未指定岗位」。
    const [qs, meta] = await Promise.all([
      api.get(`/api/session/${targetId}/questions`, { timeout: AI_TIMEOUT }) as unknown as Question[],
      (api.get(`/api/session/${targetId}`, { timeout: AI_TIMEOUT }) as unknown as Promise<{ jobDescription?: string }>)
        .catch(() => null)
    ])
    if (!Array.isArray(qs) || qs.length === 0) {
      ElMessage.warning('该会话暂无题目')
      // N1：同时清掉设置页的提示，避免「提示 → 点击 → 弹回 → 又提示」的死循环
      ongoingSession.value = null
      router.replace('/interview')
      return
    }
    sessionId.value = targetId
    // 已进入续做答题：清掉设置页的「未完成面试」入口缓存，避免结束面试返回设置页后仍显示旧提示
    ongoingSession.value = null
    questions.value = qs
    planCount.value = qs.length
    // E-02：落点 = 首个未作答的题；若全部已作答，落到最后一题（那里才有「结束面试」入口）。
    // 边界（跳题 / 全部答完 / 0 分算已答）由 utils/interviewResume 的单测锁定。
    qIndex.value = resumeStartIndex(qs)
    if (meta?.jobDescription) {
      jobDesc.value = meta.jobDescription
    }
    // E-03：把服务端已落库的评分与维度明细恢复成页面级 sessionEvals。
    // 此前 sessionEvals 只统计本次页面作答，从历史续做后「结束面试」判定 hasReport=false，
    // 复盘报告（本场核心产出）被隐藏，只剩一句「结果已保存」。
    sessionEvals.value = qs.filter((q) => isAnswered(q)).map((q) => ({
      question: q.question,
      category: q.category,
      difficulty: q.difficulty,
      overallScore: q.evaluationScore as number,
      evalDetail: q.evalDetail ?? null,
    }))
    // P2-26：记录该会话「此前已作答」的题数，供复盘报告抬头说明覆盖范围
    const answered = sessionEvals.value.length
    historyAnsweredCount.value = answered
    ElMessage.success(
      answered >= qs.length
        ? `已载入 ${qs.length} 道题，本场已全部作答，可直接「结束面试」查看复盘`
        : answered > 0
          ? `已载入 ${qs.length} 道题，从第 ${qIndex.value + 1} 题继续（前 ${answered} 题已作答）`
          : `已载入 ${qs.length} 道题，开始面试！`,
    )
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '载入面试失败'))
    router.replace('/interview')
  } finally {
    loading.value = false
  }
}

// ── 语音作答（ASR）──
const speechSupported = isSpeechSupported()
const speechRecording = ref(false)
const speechFeedback = ref('')
// 识别器仅在打开语音时按需创建，避免占用麦克风资源
let speechRec: ReturnType<typeof createSpeechRecorder> | null = null

// ── 面试复盘报告（第三批 A：视图模型统一由 utils/reportView.ts 纯函数派生）──
/**
 * 本次页面内新作答的题目（含综合分与维度明细）。
 * 维度明细以 `evalDetail` 原始对象承载——**不在此处 `?? 0` 兜底**，
 * 缺失交由 {@link buildReportView} 判定降级（RK1「无数据 ≠ 0」）。
 */
const sessionEvals = ref<ReportEvalInput[]>([])
/** P1-18：题目缺 id 导致答案无法上报时，每次会话只提示一次，避免逐题刷屏 */
const persistWarned = ref(false)
/**
 * P2-26：从历史会话恢复时，该会话「此前已作答」的题数。
 * sessionEvals 是页面级状态，只统计本次新作答；不复用服务端既有得分的前提下，
 * 至少在报告抬头如实体现会话累计量，避免出现「服务端 4 题、报告说 1 题」的割裂。
 */
const historyAnsweredCount = ref(0)
const reportOpen = ref(false)

// ── 复盘报告进阶：多轮成绩对比 ──
/** 历史各场综合得分（不含本轮，从 trend 过滤当前会话） */
const historyScores = ref<number[]>([])
const historyCompareLoaded = ref(false)
/**
 * P2-20：历史对比必须区分三种状态，此前三者被压成同一个「首次」——
 * ① 真的没有历史会话；② 有历史会话但 trend 返回空（数据异常）；③ 加载失败。
 * ②③ 都会让有历史的老用户看到与事实完全相反的「你是首次」。
 */
const compareFailed = ref(false)
const hasPastSessions = ref(false)
/** 下一轮目标分（无综合分时按 0 起步，仅影响建议值） */
const nextTarget = computed(() => suggestNextTarget(reportView.value.overall ?? 0))
/** 与历史对比结论（含 P2-20 的三态修正） */
const reportCompare = computed(() => {
  const base = compareWithHistory(reportView.value.overall ?? 0, historyScores.value)
  if (compareFailed.value) {
    return { ...base, hint: '历史成绩加载失败，本次未参与对比。可稍后重开报告重试。' }
  }
  if (base.status === 'unknown' && hasPastSessions.value) {
    return { ...base, hint: '历史数据暂不可用（未能读取既有会话的成绩），本次未参与对比。' }
  }
  return base
})
/** 对比状态的中文标签 */
const compareStatusLabel = computed(() => {
  // P2-20：加载失败时不再谎称「首次」
  if (compareFailed.value) return '数据异常'
  switch (reportCompare.value.status) {
    case 'improved': return '进步'
    case 'declined': return '待加强'
    case 'steady': return '持平'
    default: return '首次'
  }
})
/** 传给 ReportPanel 的对比视图（仅在历史对比加载完成后提供） */
const reportCompareView = computed<ReportCompareView | null>(() => {
  if (!historyCompareLoaded.value) return null
  return {
    status: reportCompare.value.status,
    label: compareStatusLabel.value,
    hint: reportCompare.value.hint,
    nextTarget: nextTarget.value,
  }
})

// AbortController 用于取消 SSE 流式请求
let abortController: AbortController | null = null
// 冷启动重试标记：AI 提示流在 Render 冷启动网络断开时，唤醒后端后自动重试一次
let hintColdRetryCount = 0

const currentQ = computed(() => questions.value[qIndex.value])
/** 当前题在服务端已作答时的得分（续做回填用；null 表示未作答） */
const currentAnsweredScore = computed(() => {
  const q = currentQ.value as Question | undefined
  return q && typeof q.evaluationScore === 'number' ? q.evaluationScore : null
})
// 修复进度条：第一题不为 0%，最后一题能到 100%
// P1-7：进度按「计划题量」计算，深挖追问不计入题量与进度，避免出现「第 6 / 6 题」。
const mainTotal = computed(() =>
  planCount.value || questions.value.filter((q) => !q.isFollowUp).length
)
/** 当前题目在本场计划中的序号（从 1 开始；追问仍归属它对应的主题目） */
const currentMainNo = computed(() =>
  questions.value.slice(0, qIndex.value + 1).filter((q) => !q.isFollowUp).length
)
const currentIsFollowUp = computed(() => !!currentQ.value?.isFollowUp)
/** 是否还有下一道「主题目」；追问不提供「下一题」，避免绕过剩余题目 */
const hasNextMain = computed(() =>
  questions.value.slice(qIndex.value + 1).some((q) => !q.isFollowUp)
)
const progress = computed(() =>
  Math.round((currentMainNo.value / Math.max(mainTotal.value, 1)) * 100)
)
const streamHtml = computed(() =>
  streamContent.value ? renderMarkdown(streamContent.value) : ''
)

// ── 复盘报告计算属性 ──
const answeredCount = computed(() => sessionEvals.value.length)

/**
 * 报告覆盖范围说明（P3-03 口径修正）。
 *
 * <p>旧的单一口径（「基于本次 N 道作答」）把「本场总题数 / 本次新作答 / 历史已答」三件事
 * 压成一句话，从历史恢复作答时尤其误导。现改为三段式：
 * 「本场共 N 题 · 本次作答 X · 历史已答 Y」。
 *
 * <p>用快照 ref 承载：`finishSession()` 会在 `resetSession()` **之前**求值写入，
 * 避免被清空的 questions / historyAnsweredCount 让报告抬头显示成 0。
 */
const reportScopeText = ref('')

/**
 * 复盘报告抬头里的岗位名（v1.44.0）。
 *
 * <p>取不到时**不渲染**，而不是显示「未指定岗位」——报告是要转发给别人的产物，
 * 与其印一行占位文案，不如不占这一行。（分享卡片/导出 PDF 有文件名等约束，
 * 仍保留 `|| '未指定岗位'` 的兜底，两者取舍不同。）
 */
const reportJobTitle = computed(() => jobDesc.value.trim())
/**
 * 复盘报告视图模型（单一来源）。
 *
 * <p>降级判定、维度条、综合评价、改进建议全部由 {@link buildReportView} 派生——
 * 组件与导出/分享都读同一份结果，避免各处重复实现（尤其杜绝在组件层 `?? 0` 补零）。
 * 实时面试的维度明细恒为真，故 `degraded` 通常为 false；历史回看才可能出现降级。
 */
const reportView = computed(() => buildReportView(sessionEvals.value))

function diffClass(d: string) {
  if (d === 'HARD') return 'tag-danger'
  if (d === 'MEDIUM') return 'tag-warning'
  return 'tag-success'
}

/** JSON.parse 失败时返回 fallback，不抛异常 */
function safeParse<T>(str: string, fallback: T): T {
  try { return JSON.parse(str) as T } catch { return fallback }
}

interface CategoryStat { category: string; total: number; avgScore: number }
interface TrendPoint { score?: number; sessionId?: string }

/**
 * 跨场自适应出题目标：
 * - 用户手动选难度（EASY/MEDIUM/HARD）时直接采用，并附带聚焦弱项
 * - 选「自适应」时按历史平均分推断难度，并聚焦历史弱项分类
 * 任一步骤失败均降级为默认值，不阻塞面试创建
 */
async function resolveAdaptiveTarget(): Promise<{ difficulty: string; focusCategories: string }> {
  let difficulty = difficultyPref.value
  let focusCategories = FOCUS_OVERRIDE

  // 从错题本等入口带入聚焦项时直接采用，不再拉取历史分类
  if (!focusCategories) {
    try {
      // 聚焦历史薄弱分类（avgScore < 70 且有一定样本量的前 3 项）
      const summary = await api.get('/api/knowledge/question-summary') as unknown as { byCategory?: CategoryStat[] }
      focusCategories = (summary?.byCategory || [])
        .filter((c) => c.total >= 1 && (c.avgScore ?? 100) < 70)
        .sort((a, b) => (a.avgScore ?? 100) - (b.avgScore ?? 100))
        .slice(0, 3)
        .map((c) => c.category)
        .join(',')
    } catch (e: unknown) {
      console.warn('聚焦薄弱分类解析失败，忽略：', e)
    }
  }

  // 自适应时按历史平均分推断难度（仅当用户未手动指定）
  if (!difficulty) {
    try {
      const trend = await api.get('/api/stats/trend') as unknown as TrendPoint[]
      const scores = trend.map((p) => p.score ?? 0)
      if (scores.length >= 1) {
        const avg = scores.reduce((a, b) => a + b, 0) / scores.length
        if (avg < 62) difficulty = 'EASY'
        else if (avg > 82) difficulty = 'HARD'
        else difficulty = 'MEDIUM'
      }
    } catch (e: unknown) {
      console.warn('难度推断失败，使用默认：', e)
    }
  }
  return { difficulty, focusCategories }
}

// ── 语音作答：录制转写 + 表达分析 ──
function ensureSpeechRec() {
  if (!speechRec) {
    speechRec = createSpeechRecorder({
      onFinalText: (text) => {
        // 将识别好的文本追加到回答输入框（失败时保留已有文本）
        userAnswer.value = (userAnswer.value.trim() ? userAnswer.value.trim() + '\n' : '') + text.trim()
      },
      onMetrics: (metrics) => {
        // P3-30：无有效语音时不显示语速判定——此前会拼出自相矛盾的「语速 适中（0 字/分）· 时长 0s」
        //（rateVerdict 在 durationSec===0 时兜底为「适中」，与 0 字/分并列展示）。
        // 同时优先使用 speech.ts 里按场景写好的 feedback（该字段此前从未被读取，指引文案被白白浪费）。
        if (metrics.charCount === 0 || metrics.durationSec === 0) {
          speechFeedback.value = metrics.feedback
        } else {
          speechFeedback.value =
            `语速 ${metrics.rateVerdict}（${metrics.ratePerMin} 字/分）· 时长 ${metrics.durationSec.toFixed(0)}s` +
            (metrics.pauseCount ? ` · 停顿 ${metrics.pauseCount} 次` : '')
        }
      },
      onError: (msg) => {
        speechRecording.value = false
        ElMessage.error(msg)
      },
      onEnd: () => {
        // P2-28：识别正常结束（含静音自动结束）时复位按钮状态。
        // 此前只有 onError 会复位，onend 路径漏掉 → speechRecording 永久为 true，
        // 按钮带 loading 显示「语音识别中… 再点一下结束」，
        // 而 BaseButton 在 loading 时静默 return 点击处理器 → 按钮彻底不可用，只能刷新页面。
        speechRecording.value = false
      },
    })
  }
  return speechRec!
}

function toggleSpeech() {
  const rec = ensureSpeechRec()
  if (rec.isRecording()) {
    speechRecording.value = false
    speechFeedback.value = ''
    rec.stop()
    return
  }
  speechFeedback.value = ''
  const ok = rec.start()
  if (!ok) {
    ElMessage.error('语音识别启动失败，请允许麦克风权限后重试')
    return
  }
  speechRecording.value = true
}

// ── 导出复盘报告 PDF（按需动态加载，减小面试页首屏包体） ──
function exportPdf() {
  const v = reportView.value
  // 无作答则无可导出内容；维度缺失交由导出模块降级处理（不在此处补 0）。
  if (!v.answeredCount) {
    ElMessage.warning('本场还没有作答记录，暂无可导出的复盘报告')
    return
  }
  const dim = (name: string) => findDim(v, name)
  // 动态 import：仅在点击导出时拉取 PDF 生成模块，避免其进入 Interview 首屏 chunk
  void import('../utils/reportPdf').then(({ exportReportToPdf }) => {
    exportReportToPdf({
      jobTitle: jobDesc.value.trim() || '未指定岗位',
      answeredCount: v.answeredCount,
      overall: v.overall,
      completeness: dim('完整性'),
      accuracy: dim('准确性'),
      expression: dim('表达力'),
      questions: v.questions.map((q) => ({
        question: q.question,
        category: q.category,
        overallScore: q.overallScore,
      })),
      improvements: v.improvements.map((i) => i.text),
      summary: v.summary,
    })
    ElMessage.success('已打开打印窗口：在打印目标里选择「另存为 PDF」即可保存')
  }).catch(() => ElMessage.error('导出 PDF 模块加载失败，请重试'))
}

// ── 生成分享卡片（v1.25.0：canvas 成绩海报 + PNG 下载，动态加载） ──
const sharing = ref(false)
function shareCard() {
  if (sharing.value) return
  const v = reportView.value
  if (!v.answeredCount) return
  const dim = (name: string) => findDim(v, name)
  sharing.value = true
  void import('../utils/reportShare').then(({ generateShareCard }) =>
    generateShareCard({
      jobTitle: jobDesc.value.trim() || '未指定岗位',
      answeredCount: v.answeredCount,
      overall: v.overall,
      completeness: dim('完整性'),
      accuracy: dim('准确性'),
      expression: dim('表达力'),
    }),
  ).then(() => ElMessage.success('分享卡片已生成并下载'))
    .catch((e: unknown) => ElMessage.error((e as Error)?.message || '分享卡片生成失败，请重试'))
    .finally(() => { sharing.value = false })
}

/**
 * 建会话并把题目落库（出题主链路与「任务结果回填」共用）。
 *
 * <p>为什么必须共用同一段：题目只有落进 session / question 表，历史、错题本、
 * 成长趋势才有数据。若回填只把题目塞进内存状态，这次面试就是「看得见、查不到」的孤岛，
 * 而且用户毫不知情。
 *
 * @returns 新建的会话 id
 */
async function persistQuestions(parsed: Question[], jobDescription: string): Promise<string> {
  const sess = await api.post('/api/session/create',
    { jobDescription }, { timeout: AI_TIMEOUT }) as unknown as { sessionId: string }
  const createdSessionId = sess.sessionId
  try {
    const saved = await api.post(`/api/session/${createdSessionId}/questions`,
      parsed, { timeout: AI_TIMEOUT }) as unknown as Question[]
    if (Array.isArray(saved) && saved.length === parsed.length) {
      // 用后端返回的带 id 题目替换，后续 saveAnswer 需要 questionId
      parsed.splice(0, parsed.length, ...saved)
    }
  } catch (persistErr) {
    console.warn('题目持久化失败，历史回顾将不可用：', persistErr)
    // P1-18：持久化失败此前只写 console.warn，用户拿到一份「看起来完整」的面试，
    // 却没有任何数据落库（历史/错题本/趋势全空），且毫不知情。
    // 这里显式提示，让失败可见——「不阻断流程」不等于「可以不告诉用户」。
    ElMessage.warning('题目保存失败：本次作答将不会记入面试历史与错题本')
  }
  return createdSessionId
}

/**
 * 从任务中心的任务取回出题结果并重建面试（P1-2）。
 *
 * <p>为什么需要：出题结果只存在 {@code ai_task.result_text}，页内轮询在用户离开页面后
 * 就已经结束。没有这条路径，「可离开页面、回来看结果」就只兑现了「回来看通知」——
 * 用户点「去看看」会落在空表单上，只能重新生成、再烧一次 AI 配额。
 *
 * <p>岗位描述从任务 payload 快照里取回：此刻用户表单可能已被清空，
 * 而建会话需要它（否则历史里的这次面试没有岗位信息）。
 */
async function recoverFromTask(taskId: number, regenerate = false) {
  if (loading.value) return
  loading.value = true
  startGenProgress()
  try {
    genStep.value = 3
    const task = await api.get(`/api/tasks/${taskId}`) as unknown as { payload?: string } | null
    // 入参快照：重新生成时用它重发一次，用户此刻的表单可能已清空
    const snapshot = safeParse<{
      resumeText?: string
      jobDescription?: string
      count?: number
      difficulty?: string
      focusCategories?: string
      language?: string
    }>(task?.payload ?? '', {})
    const jobDescription = snapshot.jobDescription ?? ''

    let qs: string
    if (regenerate) {
      // P1-3：后端在幂等键里掺随机量，这里必须显式带 regenerate，否则会拿回同一批题
      const body = {
        resumeText: snapshot.resumeText ?? '',
        jobDescription,
        count: snapshot.count ?? 5,
        difficulty: snapshot.difficulty ?? '',
        focusCategories: snapshot.focusCategories ?? '',
        language: snapshot.language ?? languagePref.value,
      }
      qs = await runServerTask({
        createPath: '/api/tasks/interview/questions',
        body: { ...body, regenerate: true },
        label: 'AI 出题',
        route: '/interview',
        onProgress: trackServerTaskProgress,
        fallback: () => api.post('/api/interview/questions', { ...body, regenerate: true },
          { timeout: AI_TIMEOUT }) as unknown as Promise<string>,
      })
    } else {
      const result = await api.get(`/api/tasks/${taskId}/result`) as unknown as { resultText?: string } | null
      qs = result?.resultText ?? ''
    }

    const parsed = safeParse<Question[]>(qs, [])
    if (!parsed.length) {
      ElMessage.error(regenerate ? '重新生成失败，请稍后再试' : '任务已完成但题目内容为空，请重新生成')
      return
    }
    genStep.value = 4
    const createdSessionId = await persistQuestions(parsed, jobDescription)
    sessionId.value = createdSessionId
    questions.value = parsed
    planCount.value = parsed.length
    ElMessage.success(regenerate
      ? `已重新生成 ${questions.value.length} 道题目`
      : `已恢复 ${questions.value.length} 道题目，继续面试`)
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, regenerate ? '重新生成失败' : '恢复任务结果失败'))
  } finally {
    loading.value = false
    stopGenProgress()
  }
}

async function startInterview() {
  requestCloseTargetJobPicker()
  const jobTrim = jobDesc.value.trim()
  // v2.3.0（Q05）：统一占位词校验（测试 / aaa / 正常字符串 / 纯数字…），结果写内联错误而非 toast
  const jobErr = validateJobTitle(jobTrim)
  if (jobErr) {
    jobError.value = jobErr
    return
  }
  jobError.value = ''
  if (loading.value) return // 防止重复点击
  loading.value = true
  genError.value = ''
  genErrorTaskId.value = null
  startGenProgress()
  try {
    // 1. 先生成面试题（U2：先出题后建会话——出题失败不再留下"已完成"的空会话）
    genStep.value = 2
    const { difficulty, focusCategories } = await resolveAdaptiveTarget()
    genStep.value = 3
    // M3：优先走异步任务中心（可离开页面）；任务中心关闭时 runServerTask 自动回退同步接口
    const qs = await runServerTask({
      createPath: '/api/tasks/interview/questions',
      body: { resumeText: resumeText.value || jobDesc.value, jobDescription: jobDesc.value, count: count.value, difficulty, focusCategories, language: languagePref.value },
      label: 'AI 出题',
      route: '/interview',
      onProgress: trackServerTaskProgress,
      fallback: () => api.post('/api/interview/questions',
        { resumeText: resumeText.value || jobDesc.value, jobDescription: jobDesc.value, count: count.value, difficulty, focusCategories, language: languagePref.value },
        { timeout: AI_TIMEOUT }) as unknown as Promise<string>,
    })
    genStep.value = 4

    // 2. 解析题目
    const parsed = safeParse<Question[]>(qs, [])
    if (!parsed.length) {
      ElMessage.error('面试题生成失败，请检查岗位描述后重试')
      return
    }

    // 3. 出题成功后再创建会话并持久化题目（与「任务结果回填」共用同一段逻辑）
    const createdSessionId = await persistQuestions(parsed, jobDesc.value)

    // 4. 题目成功后设置状态，切换到面试页
    sessionId.value = createdSessionId
    questions.value = parsed
    planCount.value = parsed.length
    ElMessage.success(`已生成 ${questions.value.length} 道题目，开始面试！`)
  } catch (e: unknown) {
    const msg = getErrMessage(e, '创建面试失败')
    genError.value = msg
    const tid = (e as { taskId?: unknown } | null)?.taskId
    genErrorTaskId.value = typeof tid === 'number' ? tid : null
    ElMessage.error(msg)
  } finally {
    loading.value = false
    stopGenProgress()
  }
}

// 用户手动触发提示入口：重置冷启动重试配额，避免上一次失败残留导致后续不再重试
function startHint() {
  hintColdRetryCount = 0
  streamHint()
}

async function streamHint() {
  if (!currentQ.value) return
  if (streaming.value) {
    abortController?.abort()
    await new Promise(r => setTimeout(r, 50))
  }
  streaming.value = true
  streamContent.value = ''
  abortController = new AbortController()
  // 60s 超时兜底，防止 SSE 无限挂起
  const timeoutId = setTimeout(() => abortController?.abort(), 60000)
  let reader: ReadableStreamDefaultReader<Uint8Array> | null = null
  try {
    const token = authState.token
    if (!isTokenValid(token)) {
      ElMessage.error('登录已过期，请重新登录')
      clearAuth()
      return
    }
    const resp = await fetch(`${apiBaseUrl}/api/interview/ask/stream`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'Authorization': `Bearer ${token}`
      },
      body: JSON.stringify({ question: currentQ.value.question }),
      signal: abortController.signal
    })
    if (!resp.ok) {
      // P2-16：401 才清会话跳登录；403 是业务无权（如权益不足），保留会话与已输入内容
      if (resp.status === 401) {
        ElMessage.error('登录已过期，请重新登录')
        clearAuth()
        if (window.location.pathname !== '/login') {
          window.location.href = '/login?redirect=' + encodeURIComponent(window.location.pathname)
        }
      } else if (resp.status === 403) {
        ElMessage.error('当前账号没有权限使用该功能。会话已保留，请检查账号状态后重试')
      } else {
        ElMessage.error(`AI 提示请求失败（HTTP ${resp.status}）`)
      }
      return
    }
    if (!resp.body) throw new Error('Response body is null')
    reader = resp.body.getReader()
    const decoder = new TextDecoder()
    // P2-17：事件状态必须跨 chunk 保存。原实现在每个 chunk 内声明 currentEvent，
    // 网络把一个事件切在两块时 `event:token` 与 `data:...` 会分家，事件类型丢失。
    const parser = new AgentSseParser()
    const handleEvents = async (events: { event: string; data: string }[]) => {
      for (const evt of events) {
        if (evt.event === 'error') {
          // QA 反馈（2026-12-12）：失败只有一句「AI 服务异常」缺少重试引导。
          // 补充：可重试 + 不影响已作答的评分与追问（降低焦虑、给出下一步）
          ElMessage.error(evt.data && evt.data !== 'AI 服务异常，请重试'
            ? evt.data
            : 'AI 提示暂时不可用，请点击「获取提示」重试；不影响你已作答的评分与追问')
          await reader?.cancel()
          return 'stop'
        }
        if (evt.event === 'done' || evt.data === '[DONE]') {
          await reader?.cancel()
          return 'stop'
        }
        if (evt.event === 'token' && evt.data) {
          streamContent.value += evt.data
        }
        // start 事件与心跳注释忽略
      }
      return 'continue'
    }
    while (true) {
      const { done, value } = await reader.read()
      if (done) {
        // 流结束但最后一行可能没有结尾空行：冲刷残余事件
        if ((await handleEvents(parser.flush())) === 'stop') return
        break
      }
      const fed = parser.feed(decoder.decode(value, { stream: true }))
      if ((await handleEvents(fed)) === 'stop') return
    }
  } catch (e: unknown) {
    if ((e as Error).name === 'AbortError') {
      // 用户主动取消或超时，静默
    } else if (e instanceof TypeError && hintColdRetryCount < 1) {
      // 冷启动自动重试：网络层断开（后端休眠），唤醒后再试一次（每次用户触发仅允许一次）
      hintColdRetryCount += 1
      try {
        ElMessage.info('后端服务正在冷启动（通常 1–3 分钟），正在唤醒，请稍候...')
        const wake = new AbortController()
        const wakeTimer = setTimeout(() => wake.abort(), 100000)
        await fetch(`${apiBaseUrl}/api/info`, { signal: wake.signal })
        clearTimeout(wakeTimer)
        // P2-22：递归前先清除外层 60s 兜底定时器——唤醒最多耗时 100s 计入外层超时后，
        // 定时器触发 abort 的是递归内新建的 controller，重试流会被静默掐断
        clearTimeout(timeoutId)
        await streamHint()
        return
      } catch {
        ElMessage.error('唤醒后端失败，请检查网络后重试')
      }
    } else {
      ElMessage.error(getErrMessage(e, '流式请求失败'))
    }
  } finally {
    clearTimeout(timeoutId)
    if (reader) {
      try { await reader.cancel() } catch { /* 已关闭 */ }
    }
    streaming.value = false
    abortController = null
  }
}

function stopStream() {
  abortController?.abort()
  streaming.value = false
}

async function submitAnswer() {
  if (evalLoading.value) return // 防并发：Ctrl+Enter 可绕过按钮 disabled，此处兜底
  // 空提交：内联错误（输入/成功即清除），不再用一闪而过又可能残留的 toast（问题2）
  if (!userAnswer.value.trim()) {
    answerError.value = '请输入回答后再提交：可结合项目经验展开，或使用语音作答'
    return
  }
  answerError.value = ''
  // P1-06：在 await 之前**快照**被评估的题面、题号与作答。
  // 原实现在 await 之后继续读 currentQ.value —— 评估通常 3-15s，这期间用户点「下一题」
  // 就会把 A 题的回答与评分写到 B 题名下（历史回顾错配、A 题永远「未作答」，且事后无法自动修复）。
  const answered = snapshotQuestion(currentQ.value)
  const answeredText = userAnswer.value
  const answeredImageUrl = imageUrl.value
  evalLoading.value = true
  evalResult.value = null
  // E-09：重试时先清掉上一次的失败提示
  evalFailed.value = false
  evalFailMsg.value = ''
  startEvalTimer()
  try {
    // 1. 评估回答（AI 返回评分 + 改进建议；可选携带附图 imageUrl 做多模态评估 v1.30.0）
    //    M3：纯文本评分优先走异步任务中心；带附图必须走同步——异步队列等待会让
    //    服务端 10 分钟短时效签名 URL 过期，AI 抓不到图（见后端 InterviewTaskController）
    const evalBody = buildEvaluateBody(answered, answeredText, answeredImageUrl)
    const execEval = () =>
      answeredImageUrl
        ? (api.post('/api/interview/evaluate', evalBody) as unknown as Promise<string>)
        : runServerTask({
            createPath: '/api/tasks/interview/evaluate',
            body: evalBody,
            label: '作答评分',
            route: '/interview',
            fallback: () => api.post('/api/interview/evaluate', evalBody) as unknown as Promise<string>,
          })

    let data: string
    try {
      data = await execEval()
    } catch (firstErr: unknown) {
      const status = (firstErr as { response?: { status?: number } })?.response?.status
      const code = (firstErr as { code?: number })?.code
      const msg = getErrMessage(firstErr, '')
      const is503 = status === 503 || code === 503 || msg.includes('503') || msg.includes('暂时不可用')
      if (!is503) throw firstErr
      await new Promise((r) => setTimeout(r, 1500))
      data = await execEval()
    }
    evalResult.value = safeParse<EvalResult>(data, {})

    // 维度明细（第三批 A）：以原始对象承载，**不在此处 `?? 0` 兜底**——
    // 缺失交由 utils/reportView.ts 判定降级（RK1「无数据 ≠ 0」）。
    const evalDetail = evalResult.value
      ? {
          completeness: evalResult.value.completeness,
          accuracy: evalResult.value.accuracy,
          expression: evalResult.value.expression,
          improvements: evalResult.value.improvements ?? [],
        }
      : undefined

    // 收集本次回答的评估结果，供面试结束后的综合复盘报告使用
    if (evalResult.value && typeof evalResult.value.overallScore === 'number') {
      // 只用快照：切题后 currentQ 已指向下一题，读它会污染复盘数据
      const entry: ReportEvalInput = {
        question: answered.question,
        category: answered.category,
        difficulty: answered.difficulty,
        overallScore: evalResult.value.overallScore,
        evalDetail,
      }
      // E-03：续做时 sessionEvals 已由服务端回填，同一题重答要替换而不是追加，
      // 否则复盘报告会把同一道题算两次
      const exist = sessionEvals.value.findIndex((e) => e.question === answered.question)
      if (exist >= 0) sessionEvals.value[exist] = entry
      else sessionEvals.value.push(entry)
    }

    // 2. 持久化用户答案 + 评估分 + 维度明细到后端（关联 questionId）
    //    失败不阻塞流程，仅记录日志（历史回顾会缺失本次答题记录）
    const persistBody = buildSessionAnswerBody(
      answered, answeredText, evalResult.value.overallScore, evalDetail)
    if (persistBody) {
      try {
        await api.post('/api/session/answer', persistBody)
      } catch (persistErr) {
        console.warn('答案持久化失败，历史回顾将缺失本次记录：', persistErr)
        ElMessage.warning('本次回答保存失败，不会记入面试历史与错题本')
      }
    } else if (!persistWarned.value) {
      // P1-18：题目没有 id（通常源于出题入库失败）时，此前是「静默什么都不做」——
      // 用户答完整场面试，服务端一条记录都没有，界面上也毫无提示。
      // 这里在首次命中时明确告知，避免「看起来正常、实际全丢」。
      persistWarned.value = true
      ElMessage.warning('该题未成功入库，本次回答不会记入面试历史与错题本')
    }
  } catch (e: unknown) {
    // E-09：评分失败改为**页面内一条可操作提示**（含「重试评估」按钮），
    // 不再让顶部「AI 服务暂时不可用」与右下「作答评分失败」两条 Toast 重复出现。
    // 答案与附图保留在输入框里，重试直接复用，无需重新录入。
    evalFailed.value = true
    const status = (e as { response?: { status?: number } })?.response?.status
    const code = (e as { code?: number })?.code
    const rawMsg = getErrMessage(e, '评分失败')
    if (answeredImageUrl) {
      // P2-05 / C-19：带图失败明确指出附图可能诱因，并提供一键「移除图片仅按文字评估」降级入口
      evalFailMsg.value = `带附图评估未成功${status || code === 503 ? '（503）' : ''}：可能是附图识别服务繁忙、超时或图片过大。您的作答与附图均已保留，可点击「重试评估」，或直接点「移除图片仅按文字评估」立即完成评分`
    } else if (status === 503 || code === 503 || rawMsg.includes('503') || rawMsg.includes('暂时不可用')) {
      evalFailMsg.value = 'AI 评估服务暂时繁忙（503），您的作答内容已保留，请稍后点击「重试评估」'
    } else {
      evalFailMsg.value = rawMsg
    }
  } finally {
    stopEvalTimer()
    evalLoading.value = false
  }
}

/** P2-05：带图评估失败时一键移除附图并立即按文字评估（作答文字保留） */
function retryWithoutImage() {
  imageUrl.value = ''
  imageSignedUrl.value = ''
  void submitAnswer()
}

function nextQuestion() {
  // P1-06 兜底：评估进行中禁止切题（Ctrl+Enter 等快捷路径同样被挡住）。
  // 评估通常 3-15s，这期间切题会让返回的答案/评分写到「下一题」名下。
  if (evalLoading.value) return
  // P1-7：下一题只跳到下一道「主题目」，不落在追问上（追问是当前题的延伸）
  const nextIndex = questions.value.findIndex((q, i) => i > qIndex.value && !q.isFollowUp)
  if (nextIndex >= 0) {
    qIndex.value = nextIndex
    userAnswer.value = ''
    evalResult.value = null
    imageUrl.value = '' // 切题时清除上一题附图
    imageSignedUrl.value = ''
    // 切题时终止上一题的提示流，避免旧题 token 继续写入新题的 streamContent
    abortController?.abort()
    streaming.value = false
    streamContent.value = ''
  }
}

const followingUp = ref(false)
const favoriting = ref(false)
const favoritedQIds = ref<Set<number>>(new Set())
const isCurrentFavorited = computed(() =>
  currentQ.value?.id != null && favoritedQIds.value.has(currentQ.value.id)
)

/** 载入已收藏题目 ID，避免把「已收藏」显示成「收藏题目」并误触发取消收藏 */
const favoriteSyncFailed = ref(false)
async function loadFavoriteIds() {
  try {
    const ids = await api.get('/api/favorite/ids') as unknown as number[]
    favoritedQIds.value = new Set(Array.isArray(ids) ? ids : [])
    favoriteSyncFailed.value = false
  } catch {
    // v2.3.0（Q04）：此前每次失败都弹一条 info toast，离开页面还在页面上飘着；
    // 改为收藏按钮旁的就地提示 + 重试入口，何时消失由用户决定。
    favoriteSyncFailed.value = true
  }
}

async function toggleFavorite() {
  const q = currentQ.value
  if (!q?.id || favoriting.value) return
  favoriting.value = true
  try {
    // P0-3：后端 toggle 首次收藏需要「题目快照」（question 必填），
    // 此前只传 questionId，导致每次收藏都被 400「收藏时题目内容不能为空」拒绝。
    await api.post('/api/favorite/toggle', {
      questionId: q.id,
      sessionId: sessionId.value,
      question: q.question,
      category: q.category,
      difficulty: q.difficulty,
      referenceAnswer: q.referenceAnswer ?? null,
      userAnswer: userAnswer.value.trim() || null,
      evaluationScore: typeof evalResult.value?.overallScore === 'number'
        ? evalResult.value.overallScore
        : null,
    })
    const next = new Set(favoritedQIds.value)
    if (next.has(q.id)) {
      next.delete(q.id)
      ElMessage.success('已取消收藏')
    } else {
      next.add(q.id)
      ElMessage.success('已收藏到题库')
    }
    favoritedQIds.value = next
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '收藏操作失败'))
  } finally {
    favoriting.value = false
  }
}

/** 深挖提问（v1.28.0 追问链）：基于本题回答+简历生成针对性追问，追加进会话继续作答 */
async function deepFollowUp() {
  if (!currentQ.value || !sessionId.value || followingUp.value) return
  followingUp.value = true
  try {
    const q = (await api.post('/api/interview/followup', {
      question: currentQ.value.question,
      userAnswer: userAnswer.value.trim(),
      resumeText: resumeText.value || '',
    }, { timeout: AI_TIMEOUT })) as unknown as string
    if (!q || !q.trim()) {
      ElMessage.warning('未能生成追问，请稍后重试')
      return
    }
    // 持久化到当前会话（获取带 id 的新题），再追加到题目列表继续作答
    const saved = (await api.post(`/api/session/${sessionId.value}/questions`,
      [{ question: q.trim(), category: currentQ.value.category, difficulty: currentQ.value.difficulty }],
      { timeout: AI_TIMEOUT })) as unknown as Question[]
    if (Array.isArray(saved) && saved.length) {
      // P1-7：追问标记为附加题，紧随当前题插入。
      // 这样「下一题」仍能回到原计划的下一道主题目，不会把剩余题目跳过。
      const insertAt = qIndex.value + 1
      questions.value.splice(insertAt, 0, { ...saved[0], isFollowUp: true })
      qIndex.value = insertAt
      userAnswer.value = ''
      evalResult.value = null
      streamContent.value = ''
      hintOpen.value = false
      hintColdRetryCount = 0
      ElMessage.success('已生成深挖追问')
    } else {
      ElMessage.warning('追问已生成但保存失败')
    }
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '生成追问失败'))
  } finally {
    followingUp.value = false
  }
}

/**
 * 拉取历史各场得分用于复盘对比。
 * 通过 trend(DAY) 获取已完成会话，并剔除当前会话（避免把本轮算进基数）。
 * 失败时降级为“无历史”，不影响报告展示。
 */
async function loadHistoryCompare(currentSessionId: string) {
  historyCompareLoaded.value = false
  compareFailed.value = false
  try {
    const [trendRaw, sessionsRaw] = await Promise.all([
      api.get('/api/stats/trend', { params: { dimension: 'DAY' } }),
      // 其它已完成会话是否存在 —— 用于把「真首次」与「有历史但趋势为空」区分开（P2-20）。
      // 该请求失败不应让整段对比失败，故单独 catch 成空数组。
      api.get('/api/session/list').catch(() => []),
    ])
    const trend = (trendRaw || []) as unknown as TrendPoint[]
    const sessions = (sessionsRaw || []) as unknown as Array<{ sessionId?: string; status?: string }>
    historyScores.value = trend
      .filter((p) => p.sessionId !== currentSessionId)
      .map((p) => p.score ?? 0)
    hasPastSessions.value = sessions.some(
      (s) => s.sessionId !== currentSessionId && s.status === 'FINISHED',
    )
  } catch (e: unknown) {
    // P2-20：不再把「加载失败」静默降级成「你是首次」——那会把异常伪装成事实
    console.warn('历史成绩加载失败：', e)
    compareFailed.value = true
    historyScores.value = []
    hasPastSessions.value = false
  } finally {
    historyCompareLoaded.value = true
  }
}

async function confirmFinishEarly() {
  // 防重入（体验测试 2027-01-01 · 问题5）：连点/合成双击会排队两个 ElMessageBox，
  // 取消第一个后第二个仍在屏幕上，表现为「点『继续答题』弹窗不关闭」。
  // 进行中的确认未完成前忽略再次触发。
  if (finishConfirmBusy.value) return
  finishConfirmBusy.value = true
  try {
    const unanswered = Math.max(0, questions.value.length - sessionEvals.value.length)
    if (unanswered > 0) {
      try {
        await ElMessageBox.confirm(
          `还有 ${unanswered} 道题未作答，确定现在结束本场面试吗？`,
          '结束面试',
          { confirmButtonText: '确定结束', cancelButtonText: '继续答题', type: 'warning' }
        )
      } catch {
        return
      }
    }
    await finishSession()
  } finally {
    finishConfirmBusy.value = false
  }
}

onBeforeRouteLeave(async () => {
  if (sessionId.value && questions.value.length > 0 && !reportOpen.value) {
    try {
      await ElMessageBox.confirm(
        '当前面试尚未结束，确定要离开吗？',
        '离开确认',
        { confirmButtonText: '确定离开', cancelButtonText: '留在面试', type: 'warning' }
      )
      return true
    } catch {
      return false
    }
  }
  return true
})

async function finishSession() {
  const finishedSessionId = sessionId.value
  if (!finishedSessionId) return
  try {
    await api.put(`/api/session/${finishedSessionId}/finish`)
    const hasReport = sessionEvals.value.length > 0
    // 有作答记录则弹出综合复盘报告，否则仅提示完成
    if (hasReport) {
      // P3-03：在 resetSession() 清空 questions/historyAnsweredCount 之前先算好抬头口径
      // P1-7：题量按计划题量统计，追问单独注明，避免把追问算成「本场第 6 题」
      const followUpCount = questions.value.filter((q) => q.isFollowUp).length
      // 口径互不重叠：sessionEvals 在续做时已包含历史已答题，故「本次作答」只计新增部分
      // （本次新作答 = 当前已评总数 - 进入时已答历史数），避免「本次 1 + 历史 1 = 2」重复计数。
      const historyN = Math.min(historyAnsweredCount.value, sessionEvals.value.length)
      const newN = Math.max(0, sessionEvals.value.length - historyN)
      reportScopeText.value = buildScopeText(
        planCount.value || questions.value.length,
        newN,
        historyN,
      ) + (followUpCount > 0 ? ` · 含追问 ${followUpCount}` : '')
      reportOpen.value = true
      // 拉取历史成绩用于“多轮对比”展示（在当前会话 id 被清空前传入）
      loadHistoryCompare(finishedSessionId)
    } else {
      ElMessage.success('面试结束，结果已保存！')
    }
    resetSession()
  } catch (e: unknown) {
    // 失败时提供"重试"与"强制退出"两个选项，避免用户卡死
    try {
      await ElMessageBox.confirm(
        getErrMessage(e, '结束面试失败') + '。是否强制退出当前面试？（后端记录可能未保存）',
        '结束失败',
        { confirmButtonText: '强制退出', cancelButtonText: '重试', type: 'warning' }
      )
      // 用户选择强制退出，清本地状态
      resetSession()
    } catch {
      // 用户选择重试，不清理状态
    }
  }
}

/** 清空本地面试状态，进入报名准备页 */
function resetSession() {
  sessionId.value = ''
  qIndex.value = 0
  questions.value = []
  planCount.value = 0
  userAnswer.value = ''
  evalResult.value = null
  streamContent.value = ''
  persistWarned.value = false
  historyAnsweredCount.value = 0
  // 重新从服务端拉取未完成会话：刚结束的会话已 FINISHED，提示不会残留；
  // 若强制退出且后端未保存结束状态，仍按真实状态提示可继续作答。
  void loadOngoingSession()
}

/** 模拟面试「暂停并稍后继续 / 保存退出」：已作答题目均已在提交评分时落库，本地退回设置页并置顶该场续做入口 */
async function pauseAndSaveSession() {
  if (!sessionId.value || evalLoading.value) return
  if (userAnswer.value.trim() && !evalResult.value) {
    try {
      await ElMessageBox.confirm(
        '当前题目还有未提交的作答草稿，「保存并退出」只保留已提交并评分的作答，未提交草稿不会保存。确定先暂停吗？',
        '暂停并稍后继续',
        { confirmButtonText: '保存已提交进度并退出', cancelButtonText: '继续作答本题', type: 'info' },
      )
    } catch {
      return
    }
  }
  const sid = sessionId.value
  const jd = jobDesc.value
  const hasQuestions = questions.value.length > 0
  resetSession()
  // 优先把刚暂停的会话设为续做候选（后端状态仍为 ONGOING），立即就能一键接着练
  if (hasQuestions) {
    ongoingSession.value = { sessionId: sid, jobDescription: jd }
  }
  ElMessage.success('已保存并退出答题。已提交的作答分数均保留，点上方「继续作答」即可接着练')
}

/**
 * 关闭报告并回到面试准备页。
 *
 * <p>注意：关闭后<b>没有</b>重新打开的入口——reportOpen 只在 finishSession 中置真，
 * 且同一函数内已调用 resetSession 清空 questions/sessionId。
 * 因此遮罩点击不再触发本函数（P2-29），关闭动作只保留右上角 ✕ 与底部两个明确按钮，
 * 避免一次误点造成不可逆的入口丢失。
 */
function closeReportGoSetup() {
  reportOpen.value = false
}

/** 关闭报告并跳转历史回顾 */
function closeReportGoHistory() {
  reportOpen.value = false
  router.push('/history')
}

// 组件卸载时取消流式请求
onUnmounted(() => {
  abortController?.abort()
  // 组件卸载时释放麦克风资源，避免持续占用
  if (speechRec?.isRecording()) speechRec.cancel()
  // 清理生成进度计时器
  stopGenProgress()
  // 清理评分等待计时器（P2-21）
  stopEvalTimer()
})
</script>

<style scoped>

.lang-select { min-height:44px; padding:0 12px; border:1px solid var(--c-border); border-radius:var(--radius-md); background:var(--c-surface); color:var(--c-text); font:inherit; }
.eval-failed-actions { display:flex; gap:8px; flex-wrap:wrap; align-items:center; flex-shrink:0; }
.image-note-tip { margin:0 0 12px; padding:8px 10px; border-radius:var(--radius-md); background:var(--brand-primary-50); color:var(--brand-primary); font-size:12px; line-height:1.5; }

.interview-page {
  max-width: 900px;
  margin: 0 auto;
}

/* ── Step 1: 创建会话 ── */
.setup-card {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  padding: 32px;
  box-shadow: var(--shadow-sm);
}

/* N1 断点续面：设置页的「未完成面试」提示条（失败时整条不渲染） */
.resume-note {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 20px;
  padding: 12px 16px;
  font-size: 13px;
  color: var(--c-text);
  background: var(--brand-primary-50);
  border: 1px solid var(--brand-primary-200);
  border-radius: var(--radius-md);
}

.resume-note-action {
  margin-left: auto;
  padding: 6px 14px;
  font-size: 13px;
  font-weight: 600;
  color: var(--c-on-primary);
  background: var(--brand-primary);
  border: none;
  border-radius: var(--radius-full);
  cursor: pointer;
  transition: opacity var(--transition-fast);
}

.resume-note-action:hover {
  opacity: 0.9;
}

.form-grid {
  display: flex;
  flex-direction: column;
  gap: 20px;
  margin-bottom: 24px;
}

.field-row {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.field-row label {
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text);
}

.optional {
  color: var(--c-text-tertiary);
  font-weight: 400;
}

.field-row input,
.field-row textarea {
  padding: 11px 14px;
  font-size: 14px;
  font-family: var(--font-sans);
  color: var(--c-text);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  outline: none;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  resize: vertical;
}

.field-row input::placeholder,
.field-row textarea::placeholder {
  color: var(--c-text-tertiary);
}

.field-row input:focus,
.field-row textarea:focus {
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 3px rgba(15, 118, 110, 0.12);
}

/* ── 题目数量步进器 ── */
.count-stepper {
  display: inline-flex;
  align-items: center;
  gap: 16px;
  background: var(--c-bg-alt);
  border-radius: var(--radius-md);
  padding: 6px;
  width: fit-content;
}

.count-stepper button {
  width: 32px;
  height: 32px;
  border: none;
  background: var(--c-surface);
  border-radius: var(--radius-sm);
  font-size: 18px;
  color: var(--c-text);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  display: flex;
  align-items: center;
  justify-content: center;
}

.count-stepper button:hover:not(:disabled) {
  background: var(--brand-primary);
  color: var(--c-on-primary);
}

.count-stepper button:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.count-value {
  font-size: 18px;
  font-weight: 600;
  color: var(--c-text);
  min-width: 24px;
  text-align: center;
}

.count-input {
  width: 48px;
  font-size: 16px;
  font-weight: 600;
  color: var(--c-text);
  text-align: center;
  border: none;
  background: transparent;
  outline: none;
  -moz-appearance: textfield;
}
.count-input::-webkit-outer-spin-button,
.count-input::-webkit-inner-spin-button {
  -webkit-appearance: none;
  margin: 0;
}

.count-hint {
  font-size: 12px;
  color: var(--c-text-tertiary);
  margin-top: 2px;
}
/* v2.3.0（Q04/Q05）：目标岗位内联错误（输入即清） */
.field-error {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--c-danger);
}
/* v2.3.0（Q04）：收藏状态同步失败的就地提示 */
.fav-sync-note {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: var(--c-warning);
}
.fav-sync-retry {
  padding: 2px 6px;
  border: 1px solid currentColor;
  border-radius: var(--radius-sm);
  background: transparent;
  color: inherit;
  font: inherit;
  cursor: pointer;
}

/* ── 难度偏好（自适应出题）── */
.difficulty-pref {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.pref-btn {
  padding: 8px 18px;
  font-size: 13px;
  color: var(--c-text-secondary);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-full);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  font-family: var(--font-sans);
}
.pref-btn:hover {
  border-color: var(--brand-primary);
  color: var(--brand-primary);
}
.pref-btn.active {
  background: var(--brand-primary);
  border-color: var(--brand-primary);
  color: var(--c-on-primary);
  font-weight: 600;
}
.focus-note {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--brand-primary);
  background: var(--c-bg-alt);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-md);
  padding: 10px 14px;
  line-height: 1.5;
}

/* ── 生成分步进度（v1.23.2 优化①）── */
.gen-progress {
  margin-top: 16px;
  padding: 16px 18px;
  background: var(--c-bg-alt);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-md);
}
.gen-steps {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin-bottom: 14px;
}
.gen-step {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 13px;
  color: var(--c-text-tertiary);
  transition: color var(--transition-fast);
}
.gen-step.active,
.gen-step.done {
  color: var(--c-text);
}
.gen-step.active .gen-label {
  font-weight: 600;
  color: var(--brand-primary);
}
.gen-dot {
  width: 18px;
  height: 18px;
  border-radius: var(--radius-full);
  border: 2px solid var(--c-border);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  color: var(--brand-primary);
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}
.gen-step.done .gen-dot {
  border-color: var(--brand-primary);
  background: var(--brand-primary);
  color: var(--c-on-primary);
}
.gen-step.active .gen-dot {
  border-color: var(--brand-primary);
}
.gen-dot-inner {
  width: 8px;
  height: 8px;
  border-radius: var(--radius-full);
  background: var(--c-border);
}
.gen-dot-inner.pulse {
  background: var(--brand-primary);
  animation: gen-pulse 1.2s ease-in-out infinite;
}
@keyframes gen-pulse {
  0%, 100% { opacity: 1; transform: scale(1); }
  50% { opacity: 0.4; transform: scale(0.75); }
}
.gen-elapsed {
  margin-left: auto;
  font-size: 12px;
  font-weight: 600;
  color: var(--c-text-tertiary);
  font-variant-numeric: tabular-nums;
}
.gen-server-status {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 10px 0 0;
  font-size: 12px;
  color: var(--c-text-secondary);
}
.gen-heartbeat {
  flex: none;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--brand-primary);
  animation: gen-pulse 1.2s ease-in-out infinite;
}
.gen-bar {
  height: 6px;
  background: var(--brand-primary-50);
  border-radius: var(--radius-full);
  overflow: hidden;
}
.gen-bar-fill {
  height: 100%;
  background: var(--brand-gradient);
  border-radius: var(--radius-full);
  transition: width 1s linear;
}
.gen-tip {
  margin: 10px 0 0;
  font-size: 12px;
  color: var(--c-text-tertiary);
  line-height: 1.5;
}

/* ── 语音作答 ── */
.speech-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 10px;
  flex-wrap: wrap;
}
.speech-feedback {
  font-size: 12px;
  color: var(--c-text-tertiary);
}
.speech-unsupported {
  font-size: 12px;
  color: var(--c-danger);
}
.rec-dot {
  width: 8px;
  height: 8px;
  border-radius: var(--radius-full);
  background: var(--c-danger);
  display: inline-block;
  margin-right: 6px;
  animation: rec-blink 1s ease-in-out infinite;
}
.speech-bar :deep(.base-btn).is-recording {
  border-color: var(--c-danger);
  color: var(--c-danger);
}
@keyframes rec-blink {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.25; }
}

/* ── 按钮 ── */
.btn-primary {
  padding: 12px 28px;
  font-size: 15px;
  font-weight: 600;
  color: #fff;
  background: var(--brand-gradient);
  border: none;
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  box-shadow: 0 4px 12px rgba(15, 118, 110, 0.25);
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.btn-primary:hover:not(:disabled) {
  transform: translateY(-1px);
  box-shadow: 0 6px 16px rgba(15, 118, 110, 0.35);
}

.btn-primary:disabled {
  opacity: 0.7;
  cursor: not-allowed;
}

.btn-success {
  padding: 12px 28px;
  font-size: 15px;
  font-weight: 600;
  color: #fff;
  background: linear-gradient(135deg, var(--c-success), color-mix(in srgb, var(--c-success) 78%, #000));
  border: none;
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  box-shadow: 0 4px 12px rgba(16, 185, 129, 0.25);
}

.btn-success:hover {
  transform: translateY(-1px);
  box-shadow: 0 6px 16px rgba(16, 185, 129, 0.35);
}

.btn-ghost {
  padding: 11px 22px;
  font-size: 14px;
  font-weight: 500;
  color: var(--c-text);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.btn-ghost:hover:not(:disabled) {
  border-color: var(--brand-primary);
  color: var(--brand-primary);
  background: var(--brand-primary-light);
}

.btn-ghost:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.btn-sm {
  padding: 7px 14px;
  font-size: 13px;
}

.spinner {
  width: 16px;
  height: 16px;
  /* R10-F09：随主题翻转（同 AdminView 的 .spinner） */
  border: 2px solid color-mix(in srgb, currentColor 40%, transparent);
  border-top-color: currentColor;
  border-radius: 50%;
  animation: spin 0.6s linear infinite;
}

.spinner-sm {
  width: 13px;
  height: 13px;
  border: 2px solid rgba(15, 118, 110, 0.3);
  border-top-color: var(--brand-primary);
  border-radius: 50%;
  animation: spin 0.6s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

/* ── Step 2: 面试进行中 ── */
.interview-session {
  display: flex;
  flex-direction: column;
  gap: 20px;
}

/* ── 进度条 ── */
.progress-wrap {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  padding: 16px 20px;
  box-shadow: var(--shadow-sm);
}

/* 本场面试的目标岗位（v1.44.0）。
   放在进度条上方，用最轻的一行交代「这场面的是什么岗位」——
   从面试历史继续面试时，此前整页都没有这个信息。 */
.session-job {
  display: flex;
  align-items: baseline;
  gap: 8px;
  margin: 0 0 10px;
  padding-bottom: 10px;
  border-bottom: 1px dashed var(--c-border-light);
  min-width: 0;
}

.session-job-label {
  flex-shrink: 0;
  font-size: 12px;
  color: var(--c-text-tertiary);
}

.session-job-name {
  font-family: var(--font-title);
  font-size: 15px;
  font-weight: 700;
  letter-spacing: -0.2px;
  color: var(--c-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.progress-info {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
}

.progress-label {
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text-secondary);
}

.progress-count {
  font-size: 13px;
  font-weight: 600;
  color: var(--brand-primary);
}

/* 追问标记：说明当前题不在计划题量内，避免用户误以为题量被改 */
.followup-tag {
  display: inline-block;
  margin-left: 6px;
  padding: 1px 6px;
  border-radius: var(--radius-sm);
  background: var(--c-accent-soft);
  color: var(--c-accent-hover);
  font-size: 11px;
  font-weight: 600;
  vertical-align: middle;
}

.progress-bar {
  height: 8px;
  background: var(--brand-primary-50);
  border-radius: var(--radius-full);
  overflow: hidden;
}

.progress-fill {
  height: 100%;
  background: var(--brand-primary);
  border-radius: var(--radius-full);
  transition: width 0.4s ease;
}

/* ── 题目卡片 ── */
.question-card {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  padding: 28px;
  box-shadow: var(--shadow-sm);
}

.q-meta {
  display: flex;
  gap: 8px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}

.tag {
  display: inline-flex;
  align-items: center;
  padding: 4px 12px;
  font-size: 12px;
  font-weight: 500;
  border-radius: var(--radius-full);
  letter-spacing: 0.3px;
}

.tag-category {
  background: var(--brand-primary-light);
  color: var(--brand-primary);
}

.tag-success {
  background: rgba(16, 185, 129, 0.1);
  color: var(--c-success);
}

.tag-warning {
  background: rgba(245, 158, 11, 0.1);
  color: var(--c-warning);
}

.tag-danger {
  background: rgba(239, 68, 68, 0.1);
  color: var(--c-danger);
}

.q-title {
  font-size: 19px;
  font-weight: 600;
  color: var(--c-text);
  margin: 0 0 24px;
  line-height: 1.5;
  letter-spacing: -0.2px;
}

/* ── AI 提示区 ── */
.hint-section {
  background: var(--c-bg-alt);
  border-radius: var(--radius-md);
  margin-bottom: 24px;
  overflow: hidden;
}

.hint-toggle {
  width: 100%;
  padding: 12px 16px;
  background: transparent;
  border: none;
  font-size: 14px;
  font-weight: 500;
  color: var(--c-text);
  cursor: pointer;
  display: flex;
  align-items: center;
  gap: 8px;
  transition: background var(--transition-fast);
}

.hint-toggle:hover {
  background: rgba(15, 118, 110, 0.04);
}

.hint-icon {
  font-size: 16px;
}

.hint-arrow {
  margin-left: auto;
  font-size: 12px;
  color: var(--c-text-tertiary);
  transition: transform var(--transition-fast);
}

.hint-arrow.open {
  transform: rotate(180deg);
}

.hint-body {
  padding: 0 16px 16px;
}

/* 未生成提示时的说明文案（不再用「等待获取…」占位） */
.hint-empty {
  margin: 0 0 10px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--c-text-tertiary);
}

/* 容器只管「盒子」；markdown 元素排版统一由 styles/markdown.css 的 .md-body 提供。
 * 这里叠 is-compact：提示流只有 240px 高，标题用完整档位会把可见内容挤掉。
 * 此前这里自写了 24 条 :deep 规则（全仓最完整的一套），但只有它有、其余三处没有，
 * 且它自己也漏了 table（模型输出的表格全站零样式）。字号 / 行高 / 文字色已交给
 * .md-body —— 同元素两套规则靠样式加载顺序决胜是隐患，不再保留重复声明。 */
.stream-box {
  max-height: 240px;
  overflow-y: auto;
  background: var(--c-surface);
  padding: 14px 16px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--c-border-light);
  margin-bottom: 10px;
}

.hint-actions {
  display: flex;
  gap: 8px;
}

/* ── 答题区 ── */
.answer-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.answer-section label {
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text);
}

.answered-hint {
  margin: 0;
  padding: 10px 12px;
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-md);
  background: var(--c-bg-alt);
  color: var(--c-text-secondary);
  font-size: 13px;
  line-height: 1.6;
}

.answer-section textarea {
  padding: 14px 16px;
  font-size: 14px;
  font-family: var(--font-sans);
  color: var(--c-text);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  outline: none;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  resize: vertical;
  line-height: 1.6;
}

.answer-section textarea::placeholder {
  color: var(--c-text-tertiary);
}

.answer-section textarea:focus {
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 3px rgba(15, 118, 110, 0.12);
}

.action-row {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  margin-top: 4px;
}

/* ── 评分等待反馈（P2-21）──
   评分耗时 11s~71s 波动大，此前界面上只有按钮 loading，
   用户无法区分「AI 正在评估」与「已经卡死」。 */
/* E-09：评分失败提示（一条 + 原地重试），与等待条同一视觉族 */
.eval-failed {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 12px;
  padding: 10px 14px;
  border-radius: var(--radius-md);
  background: var(--c-danger-light);
  border: 1px solid var(--c-danger);
  font-size: 13px;
  color: var(--c-danger);
  line-height: 1.6;
}

.eval-failed-text {
  flex: 1;
  min-width: 200px;
}

.eval-waiting {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
  padding: 10px 14px;
  border-radius: var(--radius-md);
  background: var(--c-bg-alt);
  border: 1px solid var(--c-border-light);
  font-size: 13px;
  color: var(--c-text-secondary);
}

.eval-waiting-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--brand-primary);
  animation: eval-pulse 1.2s ease-in-out infinite;
}

@keyframes eval-pulse {
  0%, 100% { opacity: 0.35; transform: scale(0.85); }
  50% { opacity: 1; transform: scale(1); }
}

.eval-waiting-elapsed {
  margin-left: auto;
  font-variant-numeric: tabular-nums;
  color: var(--c-text-tertiary);
}

.eval-waiting-hint {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--c-text-tertiary);
}

/* ── 多模态附图（v1.30.0）── */
.attach-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-top: 10px;
}
.attach-hint {
  font-size: 12px;
  color: var(--c-text-secondary);
}
.attach-preview {
  width: 64px;
  height: 64px;
  object-fit: cover;
  border-radius: var(--radius-md);
  border: 1px solid var(--c-border-light);
}
.attach-remove {
  width: 20px;
  height: 20px;
  border-radius: 50%;
  border: none;
  background: var(--c-danger);
  color: #fff;
  font-size: 13px;
  line-height: 1;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

/* ── 评估结果卡片 ── */
.eval-card {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  padding: 28px;
  box-shadow: var(--shadow-sm);
}

.eval-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 20px;
}

.eval-icon {
  font-size: 22px;
}

.eval-head h4 {
  font-size: 17px;
  font-weight: 600;
  color: var(--c-text);
  margin: 0;
}

.eval-scores {
  display: flex;
  align-items: center;
  justify-content: space-around;
  background: var(--c-bg-alt);
  border-radius: var(--radius-md);
  padding: 20px;
  margin-bottom: 20px;
}

.score-item {
  text-align: center;
  flex: 1;
}

.score-num {
  font-size: 32px;
  font-weight: 700;
  line-height: 1;
  margin-bottom: 6px;
  letter-spacing: -1px;
}

.score-name {
  font-size: 13px;
  color: var(--c-text-secondary);
  font-weight: 500;
}

.score-divider {
  width: 1px;
  height: 40px;
  background: var(--c-border);
}

.improve-list {
  background: var(--c-accent-soft);
  border-left: 3px solid var(--c-accent);
  padding: 14px 18px;
  border-radius: var(--radius-sm);
  margin-bottom: 20px;
}

.improve-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--c-accent-hover);
  margin-bottom: 8px;
}

.improve-list ul {
  margin: 0;
  padding-left: 18px;
}

.improve-list li {
  font-size: 13px;
  color: var(--c-text-secondary);
  line-height: 1.7;
  margin-bottom: 4px;
}

/* ── 响应式 ── */
@media (max-width: 640px) {
  .interview-page {
    padding: 0 4px;
  }
  .setup-card,
  .question-card,
  .eval-card {
    padding: 20px;
  }
  .eval-scores {
    padding: 14px 8px;
  }
  .score-num {
    font-size: 26px;
  }
}
</style>

<!-- 复盘报告弹窗被 Teleport 到 body：报告本体已抽到 components/ReportPanel.vue（自带头部/维度/对比/逐题/建议全量样式）。
     此处仅保留父级 <Transition name="report-fade"> 所需的过渡类（全局作用，避免在子组件内重复定义）。 -->
<style>
.report-fade-enter-active,
.report-fade-leave-active {
  transition: opacity 0.25s ease;
}
.report-fade-enter-from,
.report-fade-leave-to {
  opacity: 0;
}

.gen-error-bar {
  margin-top: 12px;
  padding: 12px 14px;
  border-radius: var(--radius-lg);
  border: 1px solid var(--c-danger-border);
  background: var(--c-danger-light);
  color: var(--c-danger);
}
.gen-error-text {
  margin: 0 0 10px;
  font-size: 14px;
  line-height: 1.6;
}
.gen-error-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
/* 空提交内联错误（问题2）：紧贴答题输入框，输入/成功提交即清除 */
.answer-inline-error {
  margin: 6px 0 0;
  font-size: 13px;
  line-height: 1.5;
  color: var(--c-danger);
}
</style>
