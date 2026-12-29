<template>
  <el-dialog
    :model-value="visible"
    title=""
    width="640px"
    class="changelog-dialog"
    :show-close="true"
    :close-on-click-modal="false"
    :close-on-press-escape="true"
    align-center
    @update:model-value="(v: boolean) => onModelValueChange(v)"
    @close="onDialogClosed"
  >
    <div class="cl">
      <!-- 里程碑头部 -->
      <div class="cl-hero">
        <div class="cl-hero-top">
          <span class="cl-tag">{{ latest.tag || '版本更新' }}</span>
          <span class="cl-version" title="语义化版本号：主版本.次版本.修订号">v{{ latest.version }}</span>
        </div>
        <h2 class="cl-title">{{ latest.title }}</h2>
        <div class="cl-meta">
          <time :datetime="isoOf(latest)">{{ formatEntryDate(latest) }}</time>
          <span class="cl-dot">·</span>
          <span>当前最新版本</span>
        </div>
        <p v-if="latest.summary" class="cl-summary">{{ latest.summary }}</p>

        <!-- 分类统计胶囊 -->
        <div v-if="groups.length" class="cl-stats">
          <span v-for="g in groups" :key="g.key" class="cl-stat-pill" :data-kind="g.key">
            {{ g.label }} <b>{{ g.items.length }}</b>
          </span>
        </div>
      </div>

      <!-- 显式双 Tab：本次更新 / 历史版本 -->
      <div class="cl-tabs" role="tablist" aria-label="版本更新内容切换">
        <button
          type="button"
          role="tab"
          :aria-selected="activeTab === 'latest'"
          class="cl-tab"
          :class="{ active: activeTab === 'latest' }"
          @click="activeTab = 'latest'"
        >
          本次更新（{{ latestUserItems.length }}）
        </button>
        <button
          v-if="historyWithUserItems.length"
          type="button"
          role="tab"
          :aria-selected="activeTab === 'history'"
          class="cl-tab"
          :class="{ active: activeTab === 'history' }"
          @click="activeTab = 'history'"
        >
          历史版本（{{ historyWithUserItems.length }}）
        </button>
      </div>

      <!-- 本次更新：按 新增功能 / 体验优化 / 问题修复 分组 -->
      <div v-if="activeTab === 'latest'" class="cl-body" role="tabpanel" aria-label="本次更新内容">
        <div v-for="g in groups" :key="g.key" class="cl-group">
          <h3 class="cl-group-title">
            <span class="group-bar" aria-hidden="true"></span>{{ g.label }}
            <span class="group-count">{{ g.items.length }}</span>
          </h3>
          <ul class="cl-items">
            <li v-for="(item, idx) in g.items" :key="idx">{{ item }}</li>
          </ul>
        </div>
        <p v-if="!groups.length" class="cl-empty">本次版本为内部稳定性优化，无界面变化。</p>
      </div>

      <!-- 历史版本：显式展开入口切换，逐版列出 -->
      <div v-else class="cl-body cl-history-body" role="tabpanel" aria-label="历史版本列表">
        <p class="version-rule-note">{{ VERSION_SCHEME_TEXT }}</p>
        <div v-for="entry in historyWithUserItems" :key="entry.version" class="hist-item">
          <div class="hist-head">
            <span class="hist-ver">v{{ entry.version }}</span>
            <time class="hist-date" :datetime="isoOf(entry)">{{ formatEntryDate(entry) }}</time>
          </div>
          <p v-if="entry.titleText" class="hist-title">{{ entry.titleText }}</p>
          <ul class="hist-items">
            <li v-for="(it, i) in entry.items" :key="i">{{ it }}</li>
          </ul>
        </div>
      </div>
    </div>

    <template #footer>
      <div class="cl-footer">
        <div class="dont-col">
          <label class="dont-show" :class="{ 'is-checked': dontShowAgain }">
            <input v-model="dontShowAgain" type="checkbox" @change="onSkipToggle" />
            <span class="dont-label">不再提醒此版本</span>
            <span class="dont-state">{{ dontShowAgain ? '已勾选' : '未勾选' }}</span>
          </label>
          <p class="dont-feedback" role="status" aria-live="polite">{{ skipFeedback }}</p>
        </div>
        <button type="button" class="btn-confirm" @click="confirmClose">我知道了</button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, computed, onMounted, watch } from 'vue'
import {
  CHANGELOG,
  CHANGELOG_AUTO_OPEN_DELAY_MS,
  CURRENT_VERSION,
  VERSION_SCHEME_TEXT,
  categorizeUserItems,
  decideChangelogAction,
  formatEntryDate,
  isTechItem,
  itemText,
} from '../changelog'

const props = defineProps<{ visible: boolean }>()
const emit = defineEmits<{ 'update:visible': [boolean]; 'unread-change': [boolean] }>()

const STORAGE_KEY = 'interview_guide_seen_version'
const SESSION_KEY = 'interview_guide_changelog_session_shown'
/** 「不再提醒此版本」持久化键：记录被跳过的具体版本号 */
const SKIP_KEY = 'interview_guide_skipped_version'

const dontShowAgain = ref(false)
const skipTouched = ref(false)
const activeTab = ref<'latest' | 'history'>('latest')
let autoOpenTimer: number | null = null

const latest = computed(() => CHANGELOG[0])

function userItemsOf(entry: { items: Array<string | { text: string; level?: 'user' | 'tech' }> }): string[] {
  return entry.items.filter((it) => !isTechItem(it)).map(itemText)
}

const latestUserItems = computed(() => userItemsOf(latest.value))
const groups = computed(() => categorizeUserItems(latestUserItems.value))

function isoOf(entry: { date: string; time?: string }): string {
  return entry.time ? `${entry.date}T${entry.time}` : entry.date
}

const historyWithUserItems = computed(() =>
  CHANGELOG.slice(1)
    .map((e) => ({ version: e.version, date: e.date, time: e.time, titleText: e.title || '', items: userItemsOf(e) }))
    .filter((e) => e.items.length > 0),
)

/** 勾选状态的即时文字反馈：让用户一眼确认当前是「已跳过」还是「正常提醒」 */
const skipFeedback = computed(() => {
  if (dontShowAgain.value) {
    return skipTouched.value
      ? `已设置为不再自动提醒 v${CURRENT_VERSION}，关闭窗口后生效（页脚仍可随时手动查看）`
      : `当前已跳过 v${CURRENT_VERSION} 的自动提醒（取消勾选可恢复默认规则）`
  }
  return skipTouched.value
    ? '已取消跳过：关闭本窗口后按默认规则提醒'
    : '勾选后关闭窗口，本版本不再自动弹出提醒，也不再亮未读红点'
})

function readSkipState(): boolean {
  try {
    return localStorage.getItem(SKIP_KEY) === CURRENT_VERSION
  } catch {
    return false
  }
}

function onSkipToggle() {
  skipTouched.value = true
}

function markSessionShown() {
  try {
    sessionStorage.setItem(SESSION_KEY, CURRENT_VERSION)
  } catch {
    // 忽略写入失败
  }
}

function clearAutoTimer() {
  if (autoOpenTimer !== null) {
    window.clearTimeout(autoOpenTimer)
    autoOpenTimer = null
  }
}

/** 关闭前持久化「不再提醒此版本」选择与已读状态 */
function confirmClose() {
  clearAutoTimer()
  markSessionShown()
  try {
    localStorage.setItem(STORAGE_KEY, CURRENT_VERSION)
    if (dontShowAgain.value) {
      localStorage.setItem(SKIP_KEY, CURRENT_VERSION)
    } else if (localStorage.getItem(SKIP_KEY) === CURRENT_VERSION) {
      localStorage.removeItem(SKIP_KEY)
    }
  } catch {
    // 存储不可用时静默降级为本次会话不弹
  }
  emit('unread-change', false)
  emit('update:visible', false)
}

/** 用户点右上角 × / 按 ESC 关闭：同样保存勾选项，避免「勾选后点 × 不生效」 */
function onDialogClosed() {
  confirmClose()
}

function onModelValueChange(v: boolean) {
  if (!v) {
    clearAutoTimer()
  }
  emit('update:visible', v)
}

function checkVersion() {
  let seen: string | null = null
  let skipped: string | null = null
  let sessionShown = false
  try {
    seen = localStorage.getItem(STORAGE_KEY)
    skipped = localStorage.getItem(SKIP_KEY)
    sessionShown = sessionStorage.getItem(SESSION_KEY) === CURRENT_VERSION
  } catch {
    return
  }
  dontShowAgain.value = skipped === CURRENT_VERSION
  const { open, unread } = decideChangelogAction(seen, sessionShown, skipped)
  if (unread) emit('unread-change', true)
  if (open) {
    autoOpenTimer = window.setTimeout(() => {
      autoOpenTimer = null
      markSessionShown()
      activeTab.value = 'latest'
      emit('update:visible', true)
    }, CHANGELOG_AUTO_OPEN_DELAY_MS)
  }
}

watch(
  () => props.visible,
  (v) => {
    if (v) {
      activeTab.value = 'latest'
      dontShowAgain.value = readSkipState()
      skipTouched.value = false
    }
  },
)

onMounted(checkVersion)
</script>

<style scoped>
.cl { padding: 0 2px; }

.cl-hero {
  padding: 20px 22px 18px;
  border-radius: var(--radius-lg);
  background: var(--brand-primary-50);
  border: 1px solid var(--brand-primary-200);
  margin-bottom: 16px;
}
.cl-hero-top { display: flex; align-items: center; justify-content: space-between; gap: 10px; margin-bottom: 10px; }
.cl-tag {
  display: inline-flex; align-items: center; padding: 3px 10px;
  border-radius: var(--radius-full); background: var(--brand-primary);
  color: var(--c-on-primary); font-size: 12px; font-weight: 600; letter-spacing: 0.5px;
}
.cl-version { font-family: var(--font-mono); font-size: 20px; font-weight: 700; color: var(--brand-primary); }
.cl-title { margin: 0 0 6px; font-family: var(--font-title); font-size: 20px; font-weight: 600; color: var(--c-text); line-height: 1.35; }
.cl-meta { display: flex; align-items: center; gap: 6px; font-size: 12px; color: var(--c-text-tertiary); }
.cl-dot { color: var(--c-border); }
.cl-summary { margin: 10px 0 0; font-size: 13px; color: var(--c-text-secondary); line-height: 1.65; }

.cl-stats { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 12px; }
.cl-stat-pill {
  display: inline-flex; align-items: center; gap: 5px;
  padding: 4px 10px; border-radius: var(--radius-full);
  background: var(--c-surface); border: 1px solid var(--c-border);
  font-size: 12px; color: var(--c-text-secondary);
}
.cl-stat-pill b { color: var(--brand-primary); font-family: var(--font-mono); }

.cl-tabs { display: flex; gap: 6px; border-bottom: 1px solid var(--c-border); margin-bottom: 12px; }
.cl-tab {
  padding: 8px 14px; background: transparent; border: none;
  border-bottom: 2px solid transparent; margin-bottom: -1px;
  font-family: var(--font-sans); font-size: 13px; font-weight: 500;
  color: var(--c-text-secondary); cursor: pointer;
  transition: color var(--transition-fast), border-color var(--transition-fast);
}
.cl-tab:hover { color: var(--brand-primary); }
.cl-tab.active { color: var(--brand-primary); border-bottom-color: var(--brand-primary); font-weight: 700; }

.cl-body { max-height: 340px; overflow-y: auto; padding-right: 4px; }
.cl-group { margin-bottom: 14px; }
.cl-group-title { display: flex; align-items: center; gap: 8px; margin: 0 0 8px; font-size: 14px; font-weight: 600; color: var(--c-text); }
.group-bar { width: 4px; height: 14px; border-radius: var(--radius-sm); background: var(--brand-primary); }
.group-count { font-size: 12px; color: var(--c-text-tertiary); font-weight: 500; }
.cl-items { list-style: none; margin: 0; padding: 0; }
.cl-items li {
  position: relative; padding: 6px 0 6px 18px;
  font-size: 13px; color: var(--c-text); line-height: 1.65;
}
.cl-items li::before {
  content: ''; position: absolute; left: 3px; top: 14px;
  width: 6px; height: 6px; border-radius: 50%; background: var(--brand-primary);
}
.cl-empty { padding: 16px 0; font-size: 13px; color: var(--c-text-tertiary); }

.version-rule-note {
  margin: 0 0 12px; padding: 10px 12px; border-radius: var(--radius-md);
  background: var(--c-bg-alt); font-size: 12px; color: var(--c-text-secondary); line-height: 1.7;
}
.hist-item { padding: 12px 0; border-top: 1px solid var(--c-border-light); }
.hist-item:first-of-type { border-top: none; }
.hist-head { display: flex; align-items: center; gap: 10px; }
.hist-ver { font-family: var(--font-mono); font-size: 13px; font-weight: 600; color: var(--brand-primary); }
.hist-date { font-size: 12px; color: var(--c-text-tertiary); }
.hist-title { margin: 4px 0 6px; font-size: 13px; font-weight: 600; color: var(--c-text); }
.hist-items { margin: 4px 0 0; padding-left: 18px; font-size: 12px; color: var(--c-text-secondary); line-height: 1.7; }

.cl-footer { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; }
.dont-col { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 4px; }
.dont-show {
  display: inline-flex; align-items: center; align-self: flex-start;
  gap: 8px; padding: 6px 10px; border-radius: var(--radius-md);
  border: 1px solid var(--c-border); background: var(--c-surface);
  font-size: 13px; color: var(--c-text-secondary); cursor: pointer; user-select: none;
  transition: background-color var(--transition-fast), border-color var(--transition-fast), color var(--transition-fast);
}
.dont-show.is-checked {
  background: var(--brand-primary-50);
  border-color: var(--brand-primary);
  color: var(--brand-primary);
}
.dont-show input { width: 16px; height: 16px; margin: 0; accent-color: var(--brand-primary); cursor: pointer; }
.dont-state {
  font-size: 12px; padding: 1px 6px; border-radius: var(--radius-sm);
  background: var(--c-bg-alt); color: var(--c-text-tertiary);
}
.dont-show.is-checked .dont-state { background: var(--brand-primary); color: var(--c-on-primary); }
.dont-feedback { margin: 0; font-size: 12px; color: var(--c-text-tertiary); line-height: 1.5; }

.btn-confirm {
  flex-shrink: 0; min-height: 44px; padding: 9px 24px;
  font-family: var(--font-sans); font-size: 14px; font-weight: 600;
  color: var(--c-on-primary); background: var(--brand-primary);
  border: none; border-radius: var(--radius-md); cursor: pointer;
  transition: background-color var(--transition-fast);
}
.btn-confirm:hover { background: var(--brand-primary-hover); }

@media (max-width: 640px) {
  .cl-hero { padding: 16px; }
  .cl-title { font-size: 17px; }
  .cl-body { max-height: 46vh; }
  .cl-footer { flex-direction: column; align-items: stretch; }
  .btn-confirm { width: 100%; }
}
</style>

<style>
.changelog-dialog { max-width: calc(100vw - 32px); }
.changelog-dialog .el-dialog__header { padding: 8px 12px 0; margin: 0; }
.changelog-dialog .el-dialog__body { padding: 12px 24px 8px; }
.changelog-dialog .el-dialog__footer { padding: 12px 24px 20px; border-top: 1px solid var(--c-border-light); }
@media (max-width: 640px) {
  .changelog-dialog .el-dialog__body { padding: 10px 16px 6px; }
  .changelog-dialog .el-dialog__footer { padding: 10px 16px 16px; }
}
</style>
