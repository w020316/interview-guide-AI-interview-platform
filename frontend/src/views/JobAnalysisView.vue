<template>
  <div class="job-page">
    <WorkspaceLead chapter="岗位探索" title="JD 拆解" scene="compass"
      summary="读懂岗位要求，对照简历找出差距，再起草求职信。" />

    <!-- Tab 切换 -->
    <div class="tab-switch">
      <button :aria-pressed="tab === 'analyze'" :class="{ active: tab === 'analyze' }" @click="tab = 'analyze'">JD 岗位分析</button>
      <button :aria-pressed="tab === 'gap'" :class="{ active: tab === 'gap' }" @click="tab = 'gap'">差距诊断</button>
      <button :aria-pressed="tab === 'letter'" :class="{ active: tab === 'letter' }" @click="tab = 'letter'">求职信生成</button>
    </div>

    <!-- Tab 1: JD 岗位分析 -->
    <div v-if="tab === 'analyze'" class="tab-panel">
      <div class="input-card">
        <label>粘贴岗位描述（JD）</label>

        <!-- v1.58.0：从岗位链接导入。放在 textarea 之上——
             它只是「更快地填满下面那个框」，不是一条独立的替代路径。 -->
        <div class="url-import">
          <BaseInput
            v-model="jdUrl"
            aria-label="岗位链接"
            placeholder="或粘贴岗位链接（https://...），自动抓取 JD 正文"
            @keyup.enter="importFromUrl"
          />
          <BaseButton
            variant="ghost"
            :loading="urlLoading"
            :disabled="urlLoading || !jdUrl.trim()"
            @click="importFromUrl"
          >
            {{ urlLoading ? '抓取中...' : '从链接导入' }}
          </BaseButton>
        </div>
        <p class="url-hint">
          支持 <strong>Ashby / Greenhouse</strong> 托管的岗位页（很多科技公司用它们发布官方岗位，
          示例格式：<code>jobs.ashbyhq.com/公司名/职位ID</code>、<code>boards.greenhouse.io/公司名/jobs/职位ID</code>）。
          这类页面能从官方公开接口读到完整 JD 原文。
          BOSS直聘、拉勾、牛客等 App 内页面为动态渲染，服务端读不到正文——
          <strong>请直接复制正文粘贴到下方输入框</strong>，不要在这里白试。
        </p>
        <div v-if="importError" class="import-error" role="alert" data-testid="import-error">
          <div class="import-error-body">
            <span class="import-error-text">{{ importError }}</span>
            <span class="import-error-sub">若链接不是 Ashby / Greenhouse 托管的公开岗位页（如 example.com、BOSS 直聘等），服务端读不到正文：请改用下方输入框手动粘贴 JD。已保留你输入的链接，可直接重试。</span>
            <span class="import-error-actions">
              <button type="button" class="import-error-retry" :disabled="urlLoading || !jdUrl.trim()" @click="importFromUrl">重新导入</button>
              <button type="button" class="import-error-paste" @click="focusJdInput">改为手动粘贴 JD</button>
            </span>
          </div>
          <button type="button" class="import-error-close" aria-label="关闭提示" @click="importError = ''">×</button>
        </div>
        <div v-if="importedFrom" class="imported-badge">
          已从链接导入
          <span v-if="importSource === 'Ashby' || importSource === 'Greenhouse'" class="badge-source">
            · {{ importSource }} 官方接口（原文）
          </span>
          <span v-if="importedTitle">· {{ importedTitle }}</span>
          <span v-if="importedCompany">@ {{ importedCompany }}</span>
        </div>

        <BaseTextarea v-model="jdText" :rows="10" :error="jdOverLimit" aria-label="岗位描述" placeholder="把招聘网站上的岗位描述全文粘贴到这里..." />
        <p class="field-count" :class="{ 'is-over': jdOverLimit }" :aria-live="'polite'">
          {{ jdText.length }}/{{ MAX_TEXT_LEN }}<template v-if="jdOverLimit"> · 已超出 4000 字上限</template>
        </p>
        <div v-if="jdOverLimit" class="jd-limit-bar" role="alert">
          <span>已超出 {{ jdText.length - MAX_TEXT_LEN }} 字，删减到 4000 字以内才能开始分析（全文已为你保留）。</span>
          <button type="button" class="jd-trim-btn" @click="trimTextToLimit('jd')">截取前 4000 字</button>
        </div>
        <!-- v2.3.0（Q04）：JD 过短/为空改为内联校验（输入即清），不再弹 3 秒 toast -->
        <div v-if="jdValidationError" class="jd-limit-bar" role="alert" data-testid="jd-length-error">
          <span>{{ jdValidationError }}</span>
        </div>
        <BaseButton variant="gradient" :loading="loading" :disabled="loading" @click="analyzeJd">
          {{ loading ? '分析中...' : '开始分析' }}
        </BaseButton>
      </div>

      <div v-if="loading" class="loading-state">
        <div class="loading-card">
          <div class="loading-spinner"></div>
          <div class="loading-text">AI 正在拆解岗位要求</div>
          <div class="loading-hint">通常 10–30 秒；上游繁忙或首次调用可能需 1–3 分钟</div>
          <AiWaitHint
            :elapsed-label="jdElapsedLabel"
            :cancel-visible="jdCancelVisible"
            hint="通常 10–30s"
            @cancel="cancelJd"
          />
        </div>
      </div>
      <p v-if="jdPhase === 'cancelled' && !loading" class="ai-cancelled-note" role="status">
        已停止等待，本次分析结果未保留。岗位描述仍在，可重新点击「开始分析」。
      </p>

      <!-- C-03（v1.113.0）：失败后在表单内保留常驻错误条，不再只靠 3 秒消失的 toast -->
      <div v-if="jdError && !loading" class="import-error jd-error-bar" role="alert" data-testid="jd-error-bar">
        <span class="import-error-text">上次分析失败：{{ jdError }}。岗位描述已保留，可直接重试，或到个人中心配置自持 AI Key 提高稳定性。</span>
        <span class="jd-error-actions">
          <button type="button" class="jd-error-retry" @click="analyzeJd">重试</button>
          <router-link to="/profile" class="jd-error-link">去配置自持 Key</router-link>
          <button type="button" class="import-error-close" aria-label="关闭提示" @click="jdError = ''">×</button>
        </span>
      </div>

      <!-- 空结果兜底（v1.99.0）：AI 返回 200 但内容无效时给出明确重试引导 -->
      <div v-if="jdEmpty && !loading" class="ai-empty-fallback" role="alert">
        <p>AI 没有返回有效的分析结果（可能是模型暂时不稳定或响应被截断）。</p>
        <p>岗位描述仍保留在输入框中，请直接点击「开始分析」重试。</p>
      </div>

      <div v-if="jdResult && !loading" class="result-section fade-in-up">
        <div class="result-summary">
          <h3>{{ jdResult.jobTitle || '岗位分析' }}</h3>
          <p>{{ jdResult.summary }}</p>
          <div class="meta-tags">
            <span v-if="jdResult.seniorityLevel" class="tag tag-info">{{ jdResult.seniorityLevel }}</span>
            <span v-if="jdResult.salaryRange && jdResult.salaryRange !== '未知'" class="tag tag-success">{{ jdResult.salaryRange }}</span>
          </div>
        </div>

        <div v-if="jdResult.responsibilities?.length" class="block">
          <h4 class="block-title">核心职责</h4>
          <ul class="list-card">
            <li v-for="(r, i) in jdResult.responsibilities" :key="i">{{ r }}</li>
          </ul>
        </div>

        <div class="block-grid">
          <div v-if="jdResult.hardSkills?.length" class="block">
            <h4 class="block-title">硬技能要求</h4>
            <div class="skill-tags">
              <span v-for="(s, i) in jdResult.hardSkills" :key="i" class="tag tag-hard">{{ s }}</span>
            </div>
          </div>
          <div v-if="jdResult.softSkills?.length" class="block">
            <h4 class="block-title">软技能要求</h4>
            <div class="skill-tags">
              <span v-for="(s, i) in jdResult.softSkills" :key="i" class="tag tag-soft">{{ s }}</span>
            </div>
          </div>
        </div>

        <div v-if="jdResult.hiddenRequirements?.length" class="block">
          <h4 class="block-title">隐性条件（JD 没明说但 HR 会看）</h4>
          <ul class="list-card list-warning">
            <li v-for="(r, i) in jdResult.hiddenRequirements" :key="i">{{ r }}</li>
          </ul>
        </div>

        <div v-if="jdResult.keywords?.length" class="block">
          <h4 class="block-title">ATS 关键词</h4>
          <div class="skill-tags">
            <span v-for="(k, i) in jdResult.keywords" :key="i" class="tag tag-keyword">{{ k }}</span>
          </div>
        </div>

        <div v-if="jdResult.matchTips?.length" class="block block-tips">
          <h4 class="block-title">简历优化建议</h4>
          <ul class="list-card list-success">
            <li v-for="(t, i) in jdResult.matchTips" :key="i">{{ t }}</li>
          </ul>
        </div>
      </div>
    </div>

    <!-- Tab 2: 差距诊断 -->
    <div v-if="tab === 'gap'" class="tab-panel">
      <div class="input-card">
        <div class="field-row">
          <label>岗位描述（JD）</label>
          <BaseTextarea v-model="jdText" :rows="6" :error="jdOverLimit" aria-label="岗位描述" placeholder="粘贴岗位描述..." />
          <p class="field-count" :class="{ 'is-over': jdOverLimit }">
            {{ jdText.length }}/{{ MAX_TEXT_LEN }}<template v-if="jdOverLimit"> · 已超出 4000 字上限</template>
          </p>
          <p v-if="jdOverLimit" class="jd-limit-inline" role="alert">请删减 {{ jdText.length - MAX_TEXT_LEN }} 字后再提交</p>
        </div>
        <div class="field-row">
          <label>你的简历</label>
          <div class="resume-input-group">
            <BaseTextarea v-model="resumeText" :rows="8" :error="resumeOverLimit" placeholder="粘贴简历内容，或点击下方按钮上传简历文件..." />
            <div class="resume-upload-bar">
              <el-upload accept=".pdf,.txt,.html,.htm,.md,.markdown,application/pdf,text/plain,text/html,text/markdown"
                :before-upload="handleResumeUpload" :show-file-list="false" :http-request="() => {}">
                <button class="btn-upload-resume" type="button">
                  <svg width="15" height="15" viewBox="0 0 24 24" fill="none">
                    <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4 M17 8l-5-5-5 5 M12 3v12"
                      stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                  </svg>
                  上传简历文件
                </button>
              </el-upload>
              <span v-if="resumeFileName" class="resume-file-name">{{ resumeFileName }}</span>
              <button v-if="resumeFileName" class="btn-clear-resume" @click="clearResumeFile">清除</button>
            </div>
            <p v-if="resumePrefillNote" class="field-hint resume-prefill-note" role="status" aria-live="polite">{{ resumePrefillNote }}</p>
          </div>
        </div>
        <BaseButton variant="gradient" :loading="gapLoading" :disabled="gapLoading || !jdText.trim() || !resumeText.trim()" @click="diagnoseGap">
          {{ gapLoading ? '诊断中...' : '开始诊断' }}
        </BaseButton>
      </div>

      <div v-if="gapLoading" class="loading-state">
        <div class="loading-card">
          <div class="loading-spinner"></div>
          <div class="loading-text">AI 正在逐条对比简历与岗位</div>
          <div class="loading-hint">分析需要 20-40 秒，请耐心等待</div>
          <AiWaitHint
            :elapsed-label="gapElapsedLabel"
            :cancel-visible="gapCancelVisible"
            hint="典型 20-40s"
            @cancel="cancelGap"
          />
        </div>
      </div>
      <p v-if="gapPhase === 'cancelled' && !gapLoading" class="ai-cancelled-note" role="status">
        已停止等待，本次诊断结果未保留。简历与岗位描述仍在，可重新点击「开始诊断」。
      </p>

      <!-- 空结果兜底（v1.99.0）：AI 返回 200 但内容无效时，不再渲染一屏「—」让用户干等 -->
      <div v-if="gapEmpty && !gapLoading" class="ai-empty-fallback" role="alert">
        <p>AI 没有返回有效的诊断结果（可能是模型暂时不稳定或响应被截断）。</p>
        <p>简历与岗位描述仍保留在输入框中，请直接点击「开始诊断」重试。</p>
      </div>

      <div v-if="gapResult && !gapLoading" class="result-section fade-in-up">
        <div class="match-score-hero" :style="{ '--score-color': getScoreColor(gapResult.overallMatchScore, MATCH_THRESHOLDS) }">
          <div class="match-score-num">{{ gapResult.overallMatchScore ?? EMPTY }}</div>
          <div class="match-score-label">综合匹配度</div>
          <p class="match-summary">{{ gapResult.summary }}</p>
        </div>

        <div v-if="gapResult.items?.length" class="block">
          <h4 class="block-title">逐条诊断</h4>
          <div v-for="(item, i) in gapResult.items" :key="i" class="gap-item" :class="gapStatusClass(item.status)">
            <div class="gap-status-icon">
              <svg v-if="item.status === 'strong'" width="18" height="18" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M5 12l5 5L20 7" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
              <svg v-else-if="item.status === 'weak'" width="18" height="18" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M12 9v4 M12 17h.01" stroke="currentColor" stroke-width="2.5" stroke-linecap="round"/>
                <path d="M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"
                  stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
              <svg v-else width="18" height="18" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M6 6l12 12 M18 6L6 18" stroke="currentColor" stroke-width="2.5" stroke-linecap="round"/>
              </svg>
            </div>
            <div class="gap-content">
              <div class="gap-requirement">{{ item.requirement }}</div>
              <div v-if="item.evidence" class="gap-evidence">证据：{{ item.evidence }}</div>
              <div v-if="item.suggestion" class="gap-suggestion">建议：{{ item.suggestion }}</div>
            </div>
          </div>
        </div>

        <div class="block-grid">
          <div v-if="gapResult.strengths?.length" class="block">
            <h4 class="block-title">核心优势</h4>
            <ul class="list-card list-success">
              <li v-for="(s, i) in gapResult.strengths" :key="i">{{ s }}</li>
            </ul>
          </div>
          <div v-if="gapResult.gaps?.length" class="block">
            <h4 class="block-title">需补充的缺口</h4>
            <ul class="list-card list-danger">
              <li v-for="(g, i) in gapResult.gaps" :key="i">{{ g }}</li>
            </ul>
          </div>
        </div>

        <div v-if="gapResult.actionItems?.length" class="block block-tips">
          <h4 class="block-title">下一步行动</h4>
          <ul class="list-card list-info">
            <li v-for="(a, i) in gapResult.actionItems" :key="i">{{ a }}</li>
          </ul>
        </div>
      </div>
    </div>

    <!-- Tab 3: 求职信生成 -->
    <div v-if="tab === 'letter'" class="tab-panel">
      <div class="input-card">
        <div class="field-row">
          <label>岗位描述（JD）</label>
          <BaseTextarea v-model="jdText" :rows="6" :error="jdOverLimit" aria-label="岗位描述" placeholder="粘贴岗位描述..." />
          <p class="field-count" :class="{ 'is-over': jdOverLimit }">
            {{ jdText.length }}/{{ MAX_TEXT_LEN }}<template v-if="jdOverLimit"> · 已超出 4000 字上限</template>
          </p>
          <p v-if="jdOverLimit" class="jd-limit-inline" role="alert">请删减 {{ jdText.length - MAX_TEXT_LEN }} 字后再提交</p>
        </div>
        <div class="field-row">
          <label>你的简历</label>
          <BaseTextarea v-model="resumeText" :rows="8" :error="resumeOverLimit" placeholder="粘贴简历内容..." />
          <p class="field-count" :class="{ 'is-over': resumeOverLimit }">
            {{ resumeText.length }}/{{ MAX_TEXT_LEN }}<template v-if="resumeOverLimit"> · 已超出 4000 字上限</template>
          </p>
          <p v-if="resumePrefillNote" class="field-hint resume-prefill-note" role="status" aria-live="polite">{{ resumePrefillNote }}</p>
        </div>
        <div class="field-row">
          <label>生成类型</label>
          <div class="letter-type-switch">
            <button :class="{ active: letterType === 'coverLetter' }" @click="letterType = 'coverLetter'">求职信</button>
            <button :class="{ active: letterType === 'email' }" @click="letterType = 'email'">申请邮件</button>
            <button :class="{ active: letterType === 'referral' }" @click="letterType = 'referral'">内推私信</button>
          </div>
        </div>
        <BaseButton variant="gradient" :loading="letterLoading" :disabled="letterLoading || !jdText.trim() || !resumeText.trim()" @click="generateLetter">
          {{ letterLoading ? '生成中...' : '生成' }}
        </BaseButton>
        <p v-if="!jdText.trim() || !resumeText.trim()" class="field-hint" style="margin-top: 8px; color: var(--c-text-tertiary); font-size: 13px;">
          {{ !jdText.trim() ? '请先填写岗位描述（JD）' : '请先填写简历内容' }}
        </p>
      </div>

      <div v-if="letterLoading" class="loading-state">
        <div class="loading-card">
          <div class="loading-spinner"></div>
          <div class="loading-text">AI 正在撰写{{ letterTypeLabel }}</div>
          <div class="loading-hint">生成需要 15-30 秒</div>
          <AiWaitHint
            :elapsed-label="letterElapsedLabel"
            :cancel-visible="letterCancelVisible"
            hint="典型 15-30s"
            @cancel="cancelLetter"
          />
        </div>
      </div>
      <p v-if="letterPhase === 'cancelled' && !letterLoading" class="ai-cancelled-note" role="status">
        已停止等待，本次内容未保留。可重新点击生成。
      </p>

      <div v-if="letterResult && !letterLoading" class="result-section fade-in-up">
        <p style="font-size: 12px; color: var(--c-text-tertiary); margin-bottom: 8px;">AI 生成，仅供辅助参考</p>
        <div class="letter-toolbar">
          <h4 class="block-title">{{ letterTypeLabel }}预览</h4>
          <div class="letter-actions">
            <BaseButton variant="ghost" size="sm" @click="generateLetter">重新生成</BaseButton>
            <BaseButton variant="ghost" size="sm" @click="copyLetter">复制</BaseButton>
            <BaseButton variant="ghost" size="sm" @click="downloadLetter">下载 .md</BaseButton>
          </div>
        </div>
        <div class="letter-preview md-body is-document" v-html="letterHtml"></div>
      </div>
    </div>

    <!-- 结果历史（v2.2.6，体验审计 M05）：JD 拆解 / 差距诊断 / 求职信生成结果不再"离开即丢" -->
    <section class="tool-history fade-in-up" aria-label="结果历史">
      <button type="button" class="history-toggle" :aria-expanded="historyOpen" @click="toggleHistory">
        {{ historyOpen ? '收起历史' : '结果历史' }}
        <span v-if="historyOpen && historyItems.length" class="history-count">{{ historyItems.length }} 条</span>
      </button>
      <div v-if="historyOpen" class="history-body">
        <p v-if="historyLoading" class="history-note">正在加载历史…</p>
        <p v-else-if="historyError" class="history-note">{{ historyError }}</p>
        <p v-else-if="!historyItems.length" class="history-note">
          还没有历史结果。每次成功生成（岗位分析 / 差距诊断 / 求职信）都会自动留存在这里，可回看、复用输入或删除。
        </p>
        <ul v-else class="history-list">
          <li v-for="h in historyItems" :key="h.id" class="history-item">
            <div class="history-main">
              <span class="history-tool">{{ h.tool === 'GAP' ? '差距诊断' : h.tool === 'LETTER' ? '求职信' : '岗位分析' }}</span>
              <span class="history-title" :title="h.title">{{ h.title }}</span>
              <span class="history-time">{{ fmtHistoryDate(h.createdAt) }}</span>
            </div>
            <div class="history-actions">
              <button type="button" class="link-btn" @click="viewHistoryItem(h)">查看结果</button>
              <button type="button" class="link-btn" @click="reuseHistoryInput(h)">复用输入</button>
              <button type="button" class="link-btn danger" :disabled="historyBusyId === h.id" @click="deleteHistoryItem(h)">删除</button>
            </div>
          </li>
        </ul>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import WorkspaceLead from '../components/WorkspaceLead.vue'
import { ref, computed, watch, onMounted, nextTick } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import api, { AI_TIMEOUT, getErrMessage } from '../api'
import { repairAndCheck } from '../utils/jsonRepair'
import { EMPTY } from '../utils/format'
import { getScoreColor, MATCH_THRESHOLDS } from '../utils/score'
import renderMarkdown from '../utils/markdown'
import { BaseButton, BaseTextarea, BaseInput } from '../components'
import AiWaitHint from '../components/AiWaitHint.vue'
import { useAiWait } from '../utils/aiWait'
import { isLoggedIn } from '../auth'
import { saveToolHistory, useToolHistory, type ToolHistoryItem } from '../utils/toolHistory'

/**
 * 三处长耗时 AI 调用各自的等待态（v1.91.4 · P2-18）。
 *
 * <p>分开建实例而不是共用一个：三个入口互斥性靠按钮禁用保证，但用户仍可能在
 * 一个跑着时切 Tab 触发另一个；共用一份状态会让「已等待」串到另一条请求上。
 */
const {
  phase: jdPhase,
  elapsedLabel: jdElapsedLabel,
  cancelVisible: jdCancelVisible,
  cancel: cancelJd,
  reset: resetJd,
  run: runJd,
} = useAiWait()

const {
  phase: gapPhase,
  elapsedLabel: gapElapsedLabel,
  cancelVisible: gapCancelVisible,
  cancel: cancelGap,
  run: runGap,
} = useAiWait()

const {
  phase: letterPhase,
  elapsedLabel: letterElapsedLabel,
  cancelVisible: letterCancelVisible,
  cancel: cancelLetter,
  run: runLetter,
} = useAiWait()

// ── 公共状态 ──
const tab = ref<'analyze' | 'gap' | 'letter'>('analyze')

/**
 * QA 反馈（2026-12-12）：三个 tab 本就共享同一份 jdText/resumeText（同一 ref），
 * 但页面刷新/浏览器直达会让输入丢失，表现为「切 tab 后清空、重复粘贴 3 次」。
 * 把 JD 与简历输入持久化到 sessionStorage（会话级）：刷新、误关标签页后重进都还在。
 */
const JD_DRAFT_KEY = 'offergo_jd_draft'
const RESUME_DRAFT_KEY = 'offergo_resume_draft'

function restoreDraft(key: string): string {
  try {
    return sessionStorage.getItem(key) ?? ''
  } catch {
    return ''
  }
}

function persistDraft(key: string, value: string) {
  try {
    sessionStorage.setItem(key, value)
  } catch {
    // 存储不可用（隐私模式）：仅当前会话内存生效
  }
}

const jdText = ref(restoreDraft(JD_DRAFT_KEY))
const resumeText = ref(restoreDraft(RESUME_DRAFT_KEY))
watch(jdText, (v) => persistDraft(JD_DRAFT_KEY, v))
watch(resumeText, (v) => persistDraft(RESUME_DRAFT_KEY, v))

// v2.3.0（Q04）：JD 长度校验的内联提示（输入即清），替代此前会与其它动作叠加的 toast
const jdValidationError = ref('')
watch(jdText, () => { if (jdValidationError.value) jdValidationError.value = '' })

/** 把焦点移到 JD 输入框（「改为手动粘贴 JD」按钮） */
function focusJdInput() {
  importError.value = ''
  const el = document.querySelector<HTMLTextAreaElement>('.job-page .input-card textarea')
  el?.focus()
  el?.scrollIntoView({ block: 'center', behavior: 'smooth' })
}

/**
 * 输入长度上限（P2-06）：与后端 `JobAnalysisService.MAX_TEXT_LEN` 同口径。
 * 后端超限返回 400，前端 maxlength 让用户根本输入不进去，并显示实时字数，
 * 避免「粘贴 8000 字 → 后端静默截断一半」的旧行为。
 */
const MAX_TEXT_LEN = 4000
/**
 * QA（2026-12-29 P2）：maxlength 只能约束键盘输入，脚本注入 / 某些剪贴板写入仍会产生超长文本，
 * 且只设 maxlength 会让粘贴超长 JD 被静默截断、用户毫不知情。
 * 现在不硬截断粘贴内容：超限即时计数变红 + 明确文案 + 一键裁剪 + 提交前前端拦截（不打后端）。
 */
const jdOverLimit = computed(() => jdText.value.length > MAX_TEXT_LEN)
const resumeOverLimit = computed(() => resumeText.value.length > MAX_TEXT_LEN)

function trimTextToLimit(which: 'jd' | 'resume') {
  if (which === 'jd') jdText.value = jdText.value.slice(0, MAX_TEXT_LEN)
  else resumeText.value = resumeText.value.slice(0, MAX_TEXT_LEN)
}

/** 提交前统一长度校验；超长时内联提示已可见，这里聚焦输入框并返回 false（不重复弹 toast） */
function guardTextLength(which: 'jd' | 'resume'): boolean {
  const over = which === 'jd' ? jdOverLimit.value : resumeOverLimit.value
  if (!over) return true
  const idx = which === 'jd' ? 0 : 1
  const areas = document.querySelectorAll<HTMLTextAreaElement>('.job-page .tab-panel textarea')
  areas[idx]?.focus()
  return false
}

// ── Tab 1: JD 分析 ──
const loading = ref(false)
const jdResult = ref<Record<string, any> | null>(null)
/** 空结果兜底（v1.99.0）：JD 分析同样可能拿到空壳 JSON */
const jdEmpty = ref(false)
/** 上次 JD 分析失败原因（C-03 常驻错误条） */
const jdError = ref('')

// ── Tab 1: 从链接导入（v1.58.0） ──
const jdUrl = ref('')
const urlLoading = ref(false)
/** 导入成功后展示来源，让用户知道这段 JD 是从哪个链接来的（可回溯、可核对） */
const importedFrom = ref('')
const importedTitle = ref('')
const importedCompany = ref('')
/**
 * 导入失败的常驻提示。不只是弹个 toast —— 抓取失败时用户需要**照着做**（改用复制粘贴），
 * 而 toast 几秒就没了。这里把它留在页面上，直到下一次尝试。
 */
const importError = ref('')
/** 数据来源标识（Ashby / Greenhouse / web）—— 让用户知道这段 JD 是怎么来的、可信度如何 */
const importSource = ref('')

// ── Tab 2: 差距诊断 ──
const gapLoading = ref(false)
const gapResult = ref<Record<string, any> | null>(null)
/** 空结果兜底（v1.99.0）：AI 返回 200 但内容无效时置位，展示重试引导而非空壳 */
const gapEmpty = ref(false)

// ── Tab 3: 求职信 ──
const letterLoading = ref(false)
const letterType = ref<'coverLetter' | 'email' | 'referral'>('coverLetter')
const letterResult = ref('')
const letterHtml = computed(() => renderMarkdown(letterResult.value))
const letterTypeLabel = computed(() => {
  if (letterType.value === 'email') return '申请邮件'
  if (letterType.value === 'referral') return '内推私信'
  return '求职信'
})

/** JSON 安全解析 */
function safeParse<T>(str: string, fallback: T): T {
  try { return JSON.parse(str) as T } catch { return fallback }
}

/** JSON 修复解析（后端返回的 JSON 可能不标准） */
function repairAndParse<T>(str: string, fallback: T): T {
  try { return JSON.parse(str) as T } catch {
    const { repaired, valid } = repairAndCheck(str)
    if (valid) {
      try { return JSON.parse(repaired) as T } catch { /* ignore */ }
    }
    return fallback
  }
}

/**
 * AI 返回的 JSON 是否为有效业务结果（v1.99.0，空结果兜底）。
 *
 * <p><b>要解决的问题</b>：模型偶发返回空壳 JSON（如 {} 或字段全空）时，后端修复后
 * 仍是合法 JSON、HTTP 200，前端此前会原样渲染——差距诊断页出现一屏「— 综合匹配度」，
 * 没有任何错误提示与重试引导（线上实测：首次点击 20s+ 无内容，第二次才出结果）。
 * 现在按「至少一个业务字段有实质内容」判定有效性，无效时不再渲染结果区，
 * 改为展示带重试引导的兜底提示。
 */
function isMeaningfulAiResult(obj: Record<string, any> | null, keys: string[]): boolean {
  if (!obj || typeof obj !== 'object') return false
  if (obj.error) return false
  return keys.some((k) => {
    const v = obj[k]
    if (Array.isArray(v)) return v.length > 0
    return v !== null && v !== undefined && String(v).trim() !== ''
  })
}

/** 差距诊断结果的有效性判定：分数或任一诊断板块有内容即视为有效 */
function isMeaningfulGap(r: Record<string, any> | null): boolean {
  return isMeaningfulAiResult(r, ['overallMatchScore', 'items', 'strengths', 'gaps', 'actionItems'])
}

/** JD 分析结果的有效性判定 */
function isMeaningfulJd(r: Record<string, any> | null): boolean {
  return isMeaningfulAiResult(r, ['jobTitle', 'summary', 'responsibilities', 'hardSkills', 'softSkills', 'keywords'])
}

// ── 简历上传（差距诊断用） ──
const resumeFileName = ref('')

/** 上传简历文件，解析为纯文本填入 textarea */
async function handleResumeUpload(file: File) {
  if (file.size > 10 * 1024 * 1024) {
    ElMessage.error('文件大小不能超过 10MB')
    return false
  }
  const allowed = ['.pdf', '.txt', '.html', '.htm', '.md', '.markdown']
  const ext = file.name.toLowerCase().match(/\.[^.]+$/)?.[0] || ''
  if (!allowed.includes(ext)) {
    ElMessage.error('仅支持 PDF / HTML / MD / TXT 格式')
    return false
  }

  // 上传到后端解析为纯文本（复用 /api/resume/upload 但仅取 resumeText）
  const form = new FormData()
  form.append('file', file)
  form.append('targetJob', '通用岗位')
  try {
    ElMessage.info('正在解析简历文件...')
    const data = await api.post('/api/resume/upload', form, { timeout: AI_TIMEOUT }) as unknown as { resumeText?: string; analysis?: string }
    if (data?.resumeText) {
      resumeText.value = data.resumeText
      resumeFileName.value = file.name
      ElMessage.success(`已加载：${file.name}`)
    } else {
      ElMessage.error('简历解析失败，请尝试直接粘贴文本')
    }
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '上传失败，请尝试直接粘贴文本'))
  }
  return false
}

/** 清除上传的简历文件 */
function clearResumeFile() {
  resumeText.value = ''
  resumeFileName.value = ''
  resumePrefillNote.value = ''
}

// ── 最近简历自动载入（v2.2.6，体验审计 P2：差距诊断/求职信体验断层）──
// 此前切到「差距诊断 / 求职信生成」时简历框为空、提示"请先填写简历内容"，
// 而简历分析页、模板编辑器、招聘广场匹配均支持自动载入最近简历——同一份简历要重复粘贴。
// 现在与模板编辑器对齐：进入 gap/letter 且简历为空时自动载入最近一份，可一键清除/替换。
const resumePrefillNote = ref('')
let resumePrefillAttempted = false // 每次进入页面只自动尝试一次，失败不反复打扰

async function prefillLatestResume() {
  if (resumePrefillAttempted || resumeText.value.trim()) return
  resumePrefillAttempted = true
  if (!isLoggedIn()) {
    resumePrefillNote.value = ''
    return
  }
  try {
    const list = (await api.get('/api/resume/history')) as unknown as Array<{ id?: number; fileName?: string; title?: string }>
    const latest = Array.isArray(list) ? list.find((r) => r?.id != null) : null
    if (latest?.id == null) return // 没有历史简历：保持空态与原有提示，不打扰
    const detail = (await api.get(`/api/resume/${latest.id}`)) as unknown as { content?: string }
    const text = (detail?.content || '').trim()
    if (!text) return
    resumeText.value = text.slice(0, MAX_TEXT_LEN)
    resumeFileName.value = latest.fileName || latest.title || '最近一次简历'
    await nextTick()
    resumePrefillNote.value = '已自动载入最近一次简历内容，可直接开始；也可清除后重新粘贴或上传。'
    ElMessage.success('已自动载入最近一份简历')
  } catch {
    // 静默降级：自动载入是增强能力，失败时保持原有"请粘贴简历内容"引导
  }
}

watch(tab, (t) => {
  if (t === 'gap' || t === 'letter') void prefillLatestResume()
  // 历史面板开着时切 tab：列表跟随当前工具刷新
  if (historyOpen.value) void loadToolHistory()
})
onMounted(() => {
  if (tab.value === 'gap' || tab.value === 'letter') void prefillLatestResume()
})

// ── 结果历史（v2.2.6，体验审计 M05：JD 拆解/差距诊断/求职信历史留存）──
const historyTool = (): ToolHistoryItem['tool'] =>
  tab.value === 'gap' ? 'GAP' : tab.value === 'letter' ? 'LETTER' : 'JD_ANALYZE'
const { items: historyItems, loading: historyLoading, error: historyError, load: loadToolHistory, remove: removeToolHistory } = useToolHistory(historyTool)
const historyOpen = ref(false)
const historyBusyId = ref(0)

function toggleHistory() {
  historyOpen.value = !historyOpen.value
  if (historyOpen.value) void loadToolHistory()
}

function fmtHistoryDate(dt: string): string {
  if (!dt) return ''
  const d = new Date(dt)
  return isNaN(d.getTime()) ? dt : d.toLocaleString('zh-CN', { hour12: false })
}

/** AI 调用成功且结果有效后保存（payload 存输入快照，供复用） */
function snapshotPayload(): string {
  return JSON.stringify({ jd: jdText.value, resume: resumeText.value })
}

/** 回看一条历史：把结果灌回对应 tab 的结果区 */
function viewHistoryItem(item: ToolHistoryItem) {
  if (!item.result) return
  tab.value = item.tool === 'GAP' ? 'gap' : item.tool === 'LETTER' ? 'letter' : 'analyze'
  const parsed = repairAndParse<Record<string, any>>(item.result, { error: '解析失败' })
  if (item.tool === 'LETTER') {
    letterResult.value = item.result
    letterType.value = (parsed?.type as never) || 'coverLetter'
    jdEmpty.value = false
  } else if (item.tool === 'GAP') {
    gapResult.value = parsed
    gapEmpty.value = !isMeaningfulGap(parsed)
  } else {
    jdResult.value = parsed
    jdEmpty.value = !isMeaningfulJd(parsed)
  }
  ElMessage.success('已载入历史结果')
}

/** 复用一条历史的输入（JD / 简历快照回填，不覆盖用户当前未保存内容时先确认） */
async function reuseHistoryInput(item: ToolHistoryItem) {
  if (!item.payload) return
  let snap: { jd?: string; resume?: string } = {}
  try { snap = JSON.parse(item.payload) } catch { return }
  if ((jdText.value.trim() || resumeText.value.trim())) {
    try {
      await ElMessageBox.confirm('回填会覆盖当前输入框中的 JD 与简历内容。继续？', '复用历史输入', { type: 'warning' })
    } catch { return }
  }
  jdText.value = snap.jd || ''
  resumeText.value = snap.resume || ''
  ElMessage.success('已回填该次的 JD 与简历输入')
}

async function deleteHistoryItem(item: ToolHistoryItem) {
  try {
    await ElMessageBox.confirm('删除这条历史记录？结果将不可恢复。', '删除历史', { type: 'warning' })
  } catch { return }
  historyBusyId.value = item.id
  try {
    await removeToolHistory(item.id)
    ElMessage.success('已删除')
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '删除失败'))
  } finally {
    historyBusyId.value = 0
  }
}

// ── Tab 1: JD 分析 ──

/**
 * 从岗位链接导入 JD（v1.58.0）。
 *
 * 成功只做一件事：**把 JD 正文回填进输入框**，不自动开始分析。
 * 理由：抓取结果天然含噪声，自动分析会让用户来不及核对就拿到基于脏文本的结论；
 * 回填后由用户确认/编辑，再点「开始分析」——这是本项目一贯的「不替用户下判断」。
 */
async function importFromUrl() {
  const url = jdUrl.value.trim()
  if (!url) return ElMessage.warning('请粘贴岗位链接')
  urlLoading.value = true
  try {
    const data = await api.post('/api/job/import-url',
      { url },
      { timeout: AI_TIMEOUT }) as unknown as {
        extracted: string | Record<string, string>
        sourceUrl: string
        pageText: string
        source?: string
        location?: string
      }

    // 后端两条路径返回形态不同，这里统一成对象：
    // - ATS 路径（Ashby/Greenhouse）：extracted 已是结构化对象，字段直接取自官方公开接口
    // - HTML 抓取路径：extracted 是 AI 返回的 JSON 字符串，需修复 + 解析
    const extracted: Record<string, string> =
      typeof data?.extracted === 'string'
        ? repairAndParse<Record<string, string>>(data.extracted, {})
        : (data?.extracted ?? {})

    // 优先用 JD 正文；它为空时回退到原始抓取正文（用户仍拿到可编辑的文本）
    const jd = (extracted.jobDescription || '').trim()
    const text = jd || (data?.pageText || '').trim()
    if (!text) {
      ElMessage.warning('已获取页面，但没有识别出岗位正文，请手动复制粘贴')
      return
    }

    jdText.value = text
    importedFrom.value = data?.sourceUrl || url
    // 岗位名/公司可能确实为空（页面上没写）——此时留空，不编造
    importedTitle.value = (extracted.jobTitle || '').trim()
    importedCompany.value = (extracted.company || '').trim()
    importSource.value = data?.source || ''
    importError.value = ''

    const who = [importedCompany.value, importedTitle.value].filter(Boolean).join(' · ')
    const via = importSource.value === 'Ashby' || importSource.value === 'Greenhouse'
      ? `（来自 ${importSource.value} 官方接口）`
      : ''
    ElMessage.success(who ? `已导入${via}：${who}` : `已导入岗位正文${via}，请核对后点击「开始分析」`)
  } catch (e: unknown) {
    // 后端已把「抓不到」细分出 reason（需要登录 / 动态渲染 / 反爬 / 链接贴错）。
    // v2.3.0（Q09）：失败原因只落在页面常驻提示（含「仅支持 Ashby / Greenhouse」说明与重试入口），
    // 不再额外弹 toast —— 此前 toast + 横幅 + 并发请求会产生多条重复的泛化网络错误。
    importError.value = getErrMessage(e, '导入失败，请改为手动复制粘贴 JD 正文')
  } finally {
    urlLoading.value = false
  }
}

/**
 * JD 正文最小长度（体验测试 2027-01-01 · 问题3）。
 * 只输入 "Java" 这类几个字的 JD 也会调 AI，产出的「隐性条件」「ATS 关键词」
 * 全是模型对噪声文本的虚构 —— 既浪费额度又误导求职决策，必须在前端拦截。
 * 50 字约等于一句完整职责描述；低于它 AI 无法做出可信拆解。
 */
const MIN_JD_LEN = 50

/** 三个 Tab 共用的 JD 下限校验：过短即拦截，不发 AI 请求（问题3） */
function guardJdMinLength(): boolean {
  const jd = jdText.value.trim()
  if (!jd) {
    resetJd()
    // v2.3.0（Q04）：内联提示 + 同一文案由全局 toast 治理合并（此前两处触发会出现两条相同 toast）
    jdValidationError.value = '请粘贴岗位描述（完整 JD 正文，至少 50 字）'
    return false
  }
  if (jd.length < MIN_JD_LEN) {
    resetJd()
    jdValidationError.value = `JD 内容太短（当前 ${jd.length} 字）：请粘贴至少 ${MIN_JD_LEN} 字的完整岗位描述（岗位职责 + 任职要求），内容太少 AI 只能虚构，结果不可信`
    return false
  }
  jdValidationError.value = ''
  return true
}

async function analyzeJd() {
  // 校验失败时复位等待态，避免切 Tab 后残留「岗位分析中…」幽灵提示（问题1）
  if (!guardJdMinLength()) return
  if (!guardTextLength('jd')) return
  loading.value = true
  jdResult.value = null
  jdEmpty.value = false
  jdError.value = ''
  try {
    const r = await runJd((signal) =>
      api.post(
        '/api/job/analyze',
        { jobDescription: jdText.value },
        { timeout: AI_TIMEOUT, signal }
      ) as unknown as Promise<string>
    )
    if (r.ok) {
      jdResult.value = repairAndParse<Record<string, any>>(r.value, { error: '解析失败' })
      if (jdResult.value?.error) {
        jdResult.value = null
        jdEmpty.value = true
      } else if (!isMeaningfulJd(jdResult.value)) {
        // v1.99.0：空壳 JSON（HTTP 200 但字段全空）不再渲染一屏「—」
        jdResult.value = null
        jdEmpty.value = true
      } else {
        // v2.2.6（体验审计 M05）：结果有效才入库，离开页面不再丢失
        void saveToolHistory('JD_ANALYZE', jdText.value.slice(0, 80), r.value, snapshotPayload())
      }
    } else if (!r.cancelled) {
      jdError.value = getErrMessage(r.error, '分析失败')
      ElMessage.error(jdError.value)
    }
  } finally { loading.value = false }
}

// ── Tab 2: 差距诊断 ──
async function diagnoseGap() {
  if (!guardJdMinLength()) return
  if (!resumeText.value.trim()) return ElMessage.warning('请粘贴简历内容')
  if (!guardTextLength('jd') || !guardTextLength('resume')) return
  gapLoading.value = true
  gapResult.value = null
  gapEmpty.value = false
  try {
    const r = await runGap((signal) =>
      api.post(
        '/api/job/gap',
        { resumeText: resumeText.value, jobDescription: jdText.value },
        { timeout: AI_TIMEOUT, signal }
      ) as unknown as Promise<string>
    )
    if (r.ok) {
      gapResult.value = repairAndParse<Record<string, any>>(r.value, { error: '解析失败' })
      if (gapResult.value?.error) {
        gapResult.value = null
        gapEmpty.value = true
      } else if (!isMeaningfulGap(gapResult.value)) {
        // v1.99.0：空壳 JSON（HTTP 200 但字段全空）给出重试引导而非静默空结果
        gapResult.value = null
        gapEmpty.value = true
      } else {
        // v2.2.6（体验审计 M05）：结果有效才入库，离开页面不再丢失
        void saveToolHistory('GAP', jdText.value.slice(0, 80), r.value, snapshotPayload())
      }
    } else if (!r.cancelled) {
      ElMessage.error(getErrMessage(r.error, '诊断失败'))
    }
  } finally { gapLoading.value = false }
}

// ── Tab 3: 求职信 ──
async function generateLetter() {
  if (!guardJdMinLength()) return
  if (!resumeText.value.trim()) return ElMessage.warning('请粘贴简历内容')
  if (!guardTextLength('jd') || !guardTextLength('resume')) return
  letterLoading.value = true
  letterResult.value = ''
  try {
    const r = await runLetter((signal) =>
      api.post(
        '/api/job/letter',
        { resumeText: resumeText.value, jobDescription: jdText.value, type: letterType.value },
        { timeout: AI_TIMEOUT, signal }
      ) as unknown as Promise<string>
    )
    if (r.ok) {
      letterResult.value = typeof r.value === 'string' ? r.value : String(r.value)
      ElMessage.success(`${letterTypeLabel.value}已生成`)
      // v2.2.6（体验审计 M05）：求职信历史留存
      void saveToolHistory('LETTER', `${letterTypeLabel.value} · ${jdText.value.slice(0, 60)}`, letterResult.value, snapshotPayload())
    } else if (!r.cancelled) {
      ElMessage.error(getErrMessage(r.error, '生成失败'))
    }
  } finally { letterLoading.value = false }
}

/**
 * 离页保护（v1.91.4 · 体验审计 P2-18）：只在「填了东西、还没出任何结果」时拦。
 * 正在分析时不拦（拦了也保不住结果，只是把离开变成两次点击）；
 * 已有任一结果或完全没输入时不拦。
 */
onBeforeRouteLeave(() => {
  if (loading.value || gapLoading.value || letterLoading.value) return true
  const hasInput = Boolean(jdText.value.trim() || resumeText.value.trim())
  const hasResult = Boolean(jdResult.value || gapResult.value || letterResult.value)
  if (!hasInput || hasResult) return true
  return ElMessageBox.confirm(
    '你填写的岗位描述 / 简历内容还没有分析，离开后不会保留。',
    '离开这一页？',
    { confirmButtonText: '仍然离开', cancelButtonText: '留在此页', type: 'warning' }
  ).then(() => true).catch(() => false)
})

async function copyLetter() {
  if (!letterResult.value) return
  try {
    await navigator.clipboard.writeText(letterResult.value)
    ElMessage.success('已复制到剪贴板')
  } catch {
    ElMessage.error('复制失败，请手动选择文本复制')
  }
}

function downloadLetter() {
  if (!letterResult.value) return
  const blob = new Blob([letterResult.value], { type: 'text/markdown;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `${letterTypeLabel.value}-${formatDate()}.md`
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  URL.revokeObjectURL(url)
}

function formatDate() {
  const d = new Date()
  return `${d.getFullYear()}${String(d.getMonth() + 1).padStart(2, '0')}${String(d.getDate()).padStart(2, '0')}`
}

// ── 工具函数 ──
function gapStatusClass(status: string): string {
  if (status === 'strong') return 'gap-strong'
  if (status === 'weak') return 'gap-weak'
  return 'gap-missing'
}
</script>

<style scoped>
.job-page {
  max-width: 900px;
  margin: 0 auto;
}

/* ── Tab 切换 ── */
.tab-switch {
  display: inline-flex;
  max-width: 100%;
  background: var(--c-bg-alt);
  border-radius: var(--radius-md);
  padding: 4px;
  margin-bottom: 24px;
}

.tab-switch button {
  flex: none;
  padding: 8px 18px;
  font-size: 14px;
  font-weight: 500;
  white-space: nowrap;
  color: var(--c-text-secondary);
  background: transparent;
  border: none;
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}

.tab-switch button.active {
  background: var(--c-surface);
  color: var(--c-text);
  box-shadow: var(--shadow-sm);
}

@media (max-width: 480px) {
  .tab-switch button {
    padding: 8px 12px;
    font-size: 13px;
  }
}

/* ── 输入区 ── */
.input-card {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  padding: 28px;
  box-shadow: var(--shadow-sm);
  margin-bottom: 24px;
}

.input-card label,
.field-row label {
  display: block;
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text);
  margin-bottom: 8px;
}

/* 字数计数（P2-06）：右对齐、低对比，只在接近上限时才需要被注意 */
.field-count {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.4;
  text-align: right;
  color: var(--c-text-tertiary);
}
.field-count.is-over {
  color: var(--c-danger);
  font-weight: 600;
}
.jd-limit-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px;
  margin: 6px 0 12px;
  padding: 8px 12px;
  border-radius: var(--radius-md);
  background: var(--c-danger-light);
  border: 1px solid var(--c-danger-border);
  font-size: 12px;
  color: var(--c-danger);
}
.jd-trim-btn {
  padding: 4px 10px;
  font-size: 12px;
  font-family: var(--font-sans);
  color: var(--c-danger);
  background: transparent;
  border: 1px solid var(--c-danger);
  border-radius: var(--radius-sm);
  cursor: pointer;
  white-space: nowrap;
}
.jd-trim-btn:hover { background: var(--c-bg-alt); }
.jd-limit-inline { margin: 4px 0 0; font-size: 12px; color: var(--c-danger); }

.input-card textarea,
.field-row textarea {
  width: 100%;
  padding: 12px 14px;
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
  box-sizing: border-box;
}

.input-card textarea:focus,
.field-row textarea:focus {
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 3px rgba(15, 118, 110, 0.12);
}

/* ── 结果历史（v2.2.6，M05） ── */
.tool-history {
  margin-top: 16px;
}
.history-toggle {
  background: transparent;
  border: 1px dashed var(--c-border);
  border-radius: var(--radius-md);
  color: var(--c-text-secondary);
  font: inherit;
  font-size: 13px;
  padding: 8px 14px;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.history-toggle:hover { color: var(--brand-primary); border-color: var(--brand-primary); }
.history-count {
  font-size: 12px;
  padding: 1px 8px;
  border-radius: var(--radius-full);
  background: var(--brand-primary-50);
}
.history-body { margin-top: 10px; }
.history-note { font-size: 13px; color: var(--c-text-tertiary); }
.history-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.history-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 12px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: var(--c-surface);
  flex-wrap: wrap;
}
.history-main {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex: 1;
}
.history-tool {
  flex-shrink: 0;
  font-size: 12px;
  padding: 2px 8px;
  border-radius: var(--radius-full);
  background: var(--c-bg-alt);
  color: var(--c-text-secondary);
}
.history-title {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  color: var(--c-text);
}
.history-time { flex-shrink: 0; font-size: 12px; color: var(--c-text-tertiary); }
.history-actions { display: flex; gap: 12px; flex-shrink: 0; }
.history-actions .link-btn {
  background: transparent;
  border: none;
  padding: 0;
  font-size: 13px;
  color: var(--brand-primary);
  cursor: pointer;
}
.history-actions .link-btn.danger { color: var(--c-danger); }

/* ── 从链接导入（v1.58.0） ── */
.url-import {
  display: flex;
  gap: 8px;
  align-items: center;
  margin-bottom: 6px;
}

/* 输入框占满剩余宽度；按钮保持自然宽度不被挤压 */
.url-import :deep(.base-input),
.url-import > :first-child {
  flex: 1;
  min-width: 0;
}

.url-import > :last-child {
  flex: 0 0 auto;
}

.url-hint {
  margin: 0 0 14px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--c-text-tertiary);
}

.url-hint strong {
  font-weight: 600;
  color: var(--c-text-secondary);
}

/* 导入成功后的来源标记：让用户能确认「这段 JD 是从哪来的」 */
.imported-badge {
  display: inline-block;
  margin-bottom: 12px;
  padding: 4px 10px;
  font-size: 12px;
  color: var(--c-info);
  background: var(--c-info-light);
  border: 1px solid var(--c-info-border);
  border-radius: var(--radius-sm);
}

/* 数据来源标识（Ashby/Greenhouse 官方接口）——强于普通说明，因为它是「原文可信」的信号 */
.badge-source {
  font-weight: 600;
}

/* 导入失败的常驻提示：比 toast 活得久，用户能照着步骤做 */
.import-error {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-bottom: 12px;
  padding: 8px 10px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--c-text-secondary);
  background: var(--c-warning-light);
  border: 1px solid var(--c-warning-border);
  border-radius: var(--radius-sm);
}

.import-error-text {
  flex: 1;
}

/* v2.3.0（Q09）：导入失败常驻卡内的说明与重试操作 */
.import-error-body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.import-error-body .import-error-text {
  flex: none;
  font-weight: 600;
}
.import-error-sub {
  color: var(--c-text-tertiary);
}
.import-error-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 2px;
}
.import-error-retry,
.import-error-paste {
  padding: 3px 10px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--c-border-strong);
  background: var(--c-surface);
  color: var(--c-text);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
  min-height: 28px;
}
.import-error-retry:disabled { opacity: .55; cursor: not-allowed; }

.import-error-close {
  flex: 0 0 auto;
  padding: 0 2px;
  font-size: 14px;
  line-height: 1;
  color: inherit;
  background: none;
  border: none;
  cursor: pointer;
  opacity: 0.6;
}

.jd-error-bar {
  margin-top: 12px;
  align-items: flex-start;
  gap: 10px;
}
.jd-error-actions {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
}
.jd-error-retry {
  border: 1px solid currentColor;
  background: transparent;
  color: inherit;
  border-radius: var(--radius-md);
  padding: 4px 10px;
  font-size: 13px;
  cursor: pointer;
}
.jd-error-link {
  font-size: 13px;
  color: var(--brand-primary);
  text-decoration: underline;
}
.import-error-close:hover {
  opacity: 1;
}

/* 窄屏下按钮换行，避免挤压输入框到不可用 */
@media (max-width: 640px) {
  .url-import {
    flex-direction: column;
    align-items: stretch;
  }
}

/* ── 简历上传组合（差距诊断用） ── */
.resume-input-group {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.resume-upload-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.btn-upload-resume {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 8px 16px;
  font-size: 13px;
  font-weight: 500;
  color: var(--brand-primary);
  background: var(--brand-primary-50);
  border: 1px solid var(--brand-primary-100);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}

.btn-upload-resume:hover {
  background: var(--brand-primary-100);
}

.resume-file-name {
  font-size: 13px;
  color: var(--c-text-secondary);
  background: var(--c-bg-alt);
  padding: 4px 10px;
  border-radius: var(--radius-sm);
  max-width: 200px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.btn-clear-resume {
  padding: 4px 10px;
  font-size: 12px;
  color: var(--c-text-tertiary);
  background: transparent;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}

.btn-clear-resume:hover {
  color: var(--c-danger);
  border-color: var(--c-danger);
}

.input-card textarea::placeholder,
.field-row textarea::placeholder {
  color: var(--c-text-tertiary);
}

.field-row {
  margin-bottom: 18px;
}

.btn-primary {
  margin-top: 16px;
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

.btn-ghost {
  padding: 7px 14px;
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text-secondary);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}

.btn-ghost:hover {
  border-color: var(--brand-primary);
  color: var(--brand-primary);
  background: var(--brand-primary-50);
}

.btn-sm {
  padding: 6px 12px;
  font-size: 12px;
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

@keyframes spin {
  to { transform: rotate(360deg); }
}

/* ── 加载状态 ── */
.loading-state {
  margin-top: 24px;
}

.loading-card {
  text-align: center;
  padding: 48px 24px;
  background: var(--c-surface);
  border-radius: var(--radius-lg);
  border: 1px solid var(--c-border-light);
}

.loading-spinner {
  width: 40px;
  height: 40px;
  border: 3px solid var(--c-border);
  border-top-color: var(--brand-primary);
  border-radius: 50%;
  margin: 0 auto 20px;
  animation: spin 0.8s linear infinite;
}

.loading-text {
  font-size: 16px;
  font-weight: 600;
  color: var(--c-text);
  margin-bottom: 6px;
}

.loading-hint {
  font-size: 13px;
  color: var(--c-text-tertiary);
}

/* 中断回执（P2-18）：中性色，用户自己停下来不是异常 */
.ai-cancelled-note {
  margin: 16px 0 0;
  padding: 12px 16px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: var(--c-bg-alt);
  font-size: 13px;
  color: var(--c-text-secondary);
}

/* ── 空结果兜底（v1.99.0）── */
.ai-empty-fallback {
  margin: 16px 0 0;
  padding: 14px 16px;
  border: 1px dashed var(--c-border);
  border-radius: var(--radius-md);
  background: var(--c-bg-alt);
  font-size: 13px;
  color: var(--c-text-secondary);
}
.ai-empty-fallback p {
  margin: 0 0 6px;
}
.ai-empty-fallback p:last-child {
  margin-bottom: 0;
  color: var(--c-text);
}

/* ── 结果区 ── */
.result-section {
  margin-top: 32px;
}

.result-summary {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  padding: 24px;
  box-shadow: var(--shadow-sm);
  margin-bottom: 20px;
}

.result-summary h3 {
  font-size: 20px;
  font-weight: 600;
  color: var(--c-text);
  margin: 0 0 8px;
  font-family: var(--font-title);
}

.result-summary p {
  font-size: 14px;
  color: var(--c-text-secondary);
  margin: 0 0 12px;
  line-height: 1.6;
}

.meta-tags {
  display: flex;
  gap: 8px;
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
  border: 1px solid transparent;
}

.tag-info {
  background: var(--brand-primary-50);
  color: var(--brand-primary);
  border: 1px solid var(--brand-primary-100);
}

.tag-success {
  background: var(--c-accent-soft);
  color: var(--c-accent);
  border: 1px solid var(--c-accent-line);
}

.tag-hard {
  background: var(--brand-primary-50);
  color: var(--brand-primary);
  border: 1px solid var(--brand-primary-100);
}

.tag-soft {
  background: var(--c-accent-soft);
  color: var(--c-accent);
  border: 1px solid var(--c-accent-line);
}

.tag-keyword {
  background: var(--brand-primary-50);
  color: var(--brand-primary);
  border: 1px solid var(--brand-primary-100);
}

/* ── 内容块 ── */
.block {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  padding: 20px 24px;
  box-shadow: var(--shadow-sm);
  margin-bottom: 16px;
}

.block-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 16px;
  margin-bottom: 16px;
}

.block-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--c-text);
  margin: 0 0 14px;
  font-family: var(--font-title);
}

.block-tips {
  background: var(--c-accent-soft);
  border-color: var(--c-accent-line);
}

.list-card {
  list-style: none;
  padding: 0;
  margin: 0;
}

.list-card li {
  position: relative;
  padding: 6px 0 6px 18px;
  font-size: 14px;
  line-height: 1.6;
  color: var(--c-text-secondary);
}

.list-card li::before {
  content: '';
  position: absolute;
  left: 0;
  top: 13px;
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: var(--c-text-tertiary);
}

.list-success li::before { background: var(--c-accent); }
.list-warning li::before { background: var(--c-warning); }
.list-danger li::before { background: var(--c-danger); }
.list-info li::before { background: var(--brand-primary); }

.skill-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

/* ── 匹配度评分 ── */
.match-score-hero {
  text-align: center;
  padding: 30px 32px 32px;
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-top: 3px solid var(--c-accent);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-sm);
  margin-bottom: 20px;
}

.match-score-num {
  font-size: 48px;
  font-weight: 700;
  color: var(--score-color, var(--brand-primary));
  line-height: 1;
  margin-bottom: 4px;
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.02em;
}

.match-score-label {
  font-size: 13px;
  color: var(--c-accent);
  font-weight: 600;
  margin-bottom: 12px;
  letter-spacing: 0.02em;
}

.match-score-label::before {
  content: '★ ';
}

.match-summary {
  font-size: 14px;
  color: var(--c-text-secondary);
  margin: 0;
  line-height: 1.6;
}

/* ── 差距诊断条目 ── */
.gap-item {
  display: flex;
  gap: 14px;
  padding: 16px;
  border-radius: var(--radius-md);
  margin-bottom: 10px;
  border: 1px solid var(--c-border-light);
}

.gap-strong {
  background: var(--c-accent-soft);
  border-color: var(--c-accent-line);
  color: var(--c-accent);
}

.gap-weak {
  background: var(--brand-primary-50);
  border-color: var(--brand-primary-100);
  color: var(--brand-primary);
}

.gap-missing {
  background: rgba(239, 68, 68, 0.04);
  border-color: rgba(239, 68, 68, 0.2);
  color: var(--c-danger);
}

.gap-status-icon {
  font-size: 18px;
  flex-shrink: 0;
  line-height: 1.5;
  display: inline-flex;
  align-items: center;
}

.gap-content {
  flex: 1;
}

.gap-requirement {
  font-size: 14px;
  font-weight: 600;
  color: var(--c-text);
  margin-bottom: 4px;
}

.gap-evidence,
.gap-suggestion {
  font-size: 13px;
  color: var(--c-text-secondary);
  line-height: 1.5;
  margin-top: 2px;
}

/* ── 求职信 ── */
.letter-type-switch {
  display: inline-flex;
  background: var(--c-bg-alt);
  border-radius: var(--radius-md);
  padding: 4px;
}

.letter-type-switch button {
  padding: 7px 16px;
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text-secondary);
  background: transparent;
  border: none;
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}

.letter-type-switch button.active {
  background: var(--c-surface);
  color: var(--brand-primary);
  font-weight: 600;
  box-shadow: var(--shadow-sm);
}

.letter-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
}

.letter-actions {
  display: flex;
  gap: 8px;
}

/* 容器只管「盒子」；markdown 元素排版统一由 styles/markdown.css 的
 * .md-body.is-document 提供（AI 求职信是「成品文档」，理由见该文件注释）。
 * ⚠️ 去掉 white-space: pre-wrap —— markdown-it 在块级元素之间会输出 \n，
 * pre-wrap 把这些段间换行保留成**强制换行**，于是每个块边界
 * （</p>\n<p>、</h1>\n<p>、</li>\n<li>）都多渲染出一个空行，
 * 段落与标题的间距被翻倍且不可控。段内硬换行若确实需要，
 * 那是 utils/markdown.ts 的 breaks 选项职责，不该由容器承担。 */
.letter-preview {
  padding: 28px 32px;
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-sm);
}

/* ── 响应式 ── */
@media (max-width: 768px) {
  .block-grid {
    grid-template-columns: 1fr;
  }
  .input-card {
    padding: 20px;
  }
  .match-score-num {
    font-size: 36px;
  }
  .letter-preview {
    padding: 20px;
  }
}
</style>
