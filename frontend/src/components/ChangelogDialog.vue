<template>
  <el-dialog
    :model-value="visible"
    :title="''"
    width="560px"
    :show-close="true"
    :close-on-click-modal="false"
    :close-on-press-escape="true"
    align-center
    class="changelog-dialog"
    @update:model-value="(v: boolean) => emit('update:visible', v)"
    @close="handleClose"
  >
    <div class="changelog-content">
      <!-- 头部 -->
      <div class="changelog-head">
        <div class="head-icon">
          <svg width="28" height="28" viewBox="0 0 24 24" fill="none">
            <path d="M12 2L2 7l10 5 10-5-10-5z M2 17l10 5 10-5 M2 12l10 5 10-5"
              stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
        </div>
        <div class="head-text">
          <div class="head-title">{{ latest.title }}</div>
          <div class="head-meta">
            <span class="version-badge">v{{ latest.version }}</span>
            <!-- v1.97.0：日期旁补具体发布时间。同一天连发多版时，只写日期无法分辨先后；
                 时间只在有值时渲染（历史条目当时未记录，不编造）。 -->
            <time class="version-date" :datetime="isoOf(latest)">
              {{ latest.date }}<template v-if="latest.time"> {{ latest.time }}</template>
            </time>
          </div>
        </div>
      </div>

      <!-- 更新内容列表（仅展示用户可感知的内容，技术细节对普通用户隐藏） -->
      <div class="update-list" v-if="latestUserItems.length">
        <div class="list-title">本次更新内容</div>
        <ul>
          <li v-for="(item, idx) in latestUserItems" :key="idx">
            <span class="item-bullet">·</span>
            <span class="item-text">{{ item }}</span>
          </li>
        </ul>
      </div>

      <!-- 历史版本（同样只保留用户可见条目；全部为技术条目的版本整体不展示） -->
      <details class="history-section" v-if="historyWithUserItems.length">
        <summary>历史版本更新（{{ historyWithUserItems.length }} 个）</summary>
        <div class="history-list">
          <div v-for="entry in historyWithUserItems" :key="entry.version" class="history-item">
            <div class="history-head">
              <span class="version-badge sm">v{{ entry.version }}</span>
              <time class="version-date" :datetime="isoOf(entry)">
                {{ entry.date }}<template v-if="entry.time"> {{ entry.time }}</template>
              </time>
            </div>
            <ul class="history-items">
              <li v-for="(item, idx) in entry.items" :key="idx">{{ item }}</li>
            </ul>
          </div>
        </div>
      </details>
    </div>

    <template #footer>
      <div class="dialog-footer">
        <label class="dont-show">
          <input type="checkbox" v-model="dontShowAgain" />
          <span>不再提醒此版本</span>
        </label>
        <button class="btn-confirm" @click="handleClose">我知道了</button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import {
  CHANGELOG,
  CHANGELOG_AUTO_OPEN_DELAY_MS,
  CURRENT_VERSION,
  decideChangelogAction,
  isTechItem,
  itemText,
} from '../changelog'

const props = defineProps<{ visible: boolean }>()
const emit = defineEmits<{ 'update:visible': [boolean]; 'unread-change': [boolean] }>()

const STORAGE_KEY = 'interview_guide_seen_version'
/** 会话级标记：本会话已自动弹过/确认过则不再自动弹（QA 反馈：同会话重复弹窗打断操作） */
const SESSION_KEY = 'interview_guide_changelog_session_shown'

// 自动弹窗延迟与决策逻辑均在 changelog.ts 中定义（便于单测锁定交互决策）

const dontShowAgain = ref(false)
/** 待触发的自动弹窗定时器：关闭弹窗时清除，防止「点了我知道了又被定时器重新打开」的竞态 */
let autoOpenTimer: number | null = null

const latest = computed(() => CHANGELOG[0])

/** 过滤出普通用户可见的条目（架构/依赖/测试/内部实现等技术细节一律隐藏） */
function userItemsOf(entry: { items: Array<string | { text: string; level?: 'user' | 'tech' }> }): string[] {
  return entry.items.filter((it) => !isTechItem(it)).map(itemText)
}

const latestUserItems = computed(() => userItemsOf(latest.value))

/** `<time datetime>` 需要合法值：有具体时间时用 ISO 形式，否则只到日 */
function isoOf(entry: { date: string; time?: string }): string {
  return entry.time ? `${entry.date}T${entry.time}` : entry.date
}

/** 历史版本：仅保留仍有用户可见条目的版本 */
const historyWithUserItems = computed(() =>
  CHANGELOG.slice(1)
    .map((e) => ({ version: e.version, date: e.date, time: e.time, items: userItemsOf(e) }))
    .filter((e) => e.items.length > 0)
)

/**
 * 检查版本并按访问类型决定是否自动弹窗。
 *
 * v1.34.1 修复（UX P2-3）：此前只要 localStorage 版本与当前版本不同就**立即**自动弹窗，
 * 于是**首次访问**的用户一进站就被模态框盖住 hero 与主 CTA（实测评审截图确认遮挡），
 * 且模态遮罩会强制用户先处理弹窗才能看到产品在做什么。
 *
 * 现按两种情况区分：
 * - **首次访问**（localStorage 无记录）：不自动弹窗，只在版本入口标一个「有更新」小红点，
 *   把「要不要看更新」的决定权交回用户——第一次来的人更需要先看懂产品。
 * - **老用户遇到新版本**（有记录且与当前不同）：延迟 {@link AUTO_OPEN_DELAY_MS} 后再弹，
 *   既保留「更新提醒」的产品意图，又让首屏先完成渲染、用户先看到页面再看到弹窗。
 */
function checkVersion() {
  let seen: string | null = null
  let sessionShown = false
  try {
    seen = localStorage.getItem(STORAGE_KEY)
    // 会话级去重：sessionStorage 每次新开标签页/重启浏览器都会重置，
    // 因此「每次会话最多自动弹一次」，同一会话内无论刷新多少次都不再打扰
    sessionShown = sessionStorage.getItem(SESSION_KEY) === CURRENT_VERSION
  } catch {
    // 存储不可用（隐私模式）：不做任何自动行为，仅保留手动入口
    return
  }

  // 决策逻辑抽在 changelog.ts 的纯函数中（见 decideChangelogAction 的注释）
  const { open, unread } = decideChangelogAction(seen, sessionShown)
  if (unread) {
    emit('unread-change', true)
  }
  if (open) {
    // 老用户 + 新版本：延迟弹出，避免与首屏渲染抢注意力
    autoOpenTimer = window.setTimeout(() => {
      autoOpenTimer = null
      markSessionShown()
      emit('update:visible', true)
    }, CHANGELOG_AUTO_OPEN_DELAY_MS)
  }
}

/** 把「本会话已处理过弹窗」写入 sessionStorage（写入失败静默忽略） */
function markSessionShown() {
  try {
    sessionStorage.setItem(SESSION_KEY, CURRENT_VERSION)
  } catch {
    // 忽略写入失败
  }
}

function handleClose() {
  // 清除待触发的自动弹窗定时器：用户已经看过/关掉弹窗，不能被定时器重新打开
  if (autoOpenTimer !== null) {
    window.clearTimeout(autoOpenTimer)
    autoOpenTimer = null
  }
  // v1.23.1 修复（P1）：任何主动关闭（我知道了/×/ESC）均记录当前版本。
  // 此前仅勾选「不再提醒」才写入，导致直接关闭的用户每次路由切换/刷新都重复弹窗
  // QA 反馈（2026-12-12）：同时写会话级标记——本会话内不再自动弹第二次
  markSessionShown()
  try {
    localStorage.setItem(STORAGE_KEY, CURRENT_VERSION)
  } catch {
    // 忽略写入失败
  }
  emit('unread-change', false)
  emit('update:visible', false)
}

// 组件挂载时检查版本（仅一次）
let checked = false
onMounted(() => {
  if (!checked) {
    checked = true
    checkVersion()
  }
})
</script>

<style scoped>
.changelog-content {
  padding: 0 4px;
}

/* ── 头部 ── */
.changelog-head {
  display: flex;
  align-items: flex-start;
  gap: 16px;
  padding-bottom: 20px;
  border-bottom: 1px solid var(--c-border-light);
  margin-bottom: 20px;
}

.head-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 48px;
  height: 48px;
  border-radius: var(--radius-md);
  background: var(--brand-primary);
  color: var(--c-on-primary);
  flex-shrink: 0;
}

.head-text {
  flex: 1;
  min-width: 0;
}

.head-title {
  font-family: var(--font-title);
  font-size: 17px;
  font-weight: 600;
  color: var(--c-text);
  margin-bottom: 8px;
  letter-spacing: -0.2px;
  line-height: 1.4;
}

.head-meta {
  display: flex;
  align-items: center;
  gap: 10px;
}

.version-badge {
  display: inline-flex;
  align-items: center;
  padding: 3px 10px;
  font-size: 12px;
  font-weight: 600;
  color: var(--brand-primary);
  background: var(--brand-primary-light);
  border-radius: var(--radius-full);
  letter-spacing: 0.3px;
}

.version-badge.sm {
  font-size: 12px;
  padding: 2px 8px;
}

.version-date {
  font-size: 12px;
  color: var(--c-text-tertiary);
}

/* ── 更新列表 ── */
.update-list {
  margin-bottom: 20px;
}

.list-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--c-text-secondary);
  margin-bottom: 12px;
  text-transform: uppercase;
  letter-spacing: 0.5px;
}

.update-list ul {
  list-style: none;
  padding: 0;
  margin: 0;
}

.update-list li {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  font-size: 14px;
  color: var(--c-text);
  line-height: 1.6;
  padding: 6px 0;
}

.item-bullet {
  color: var(--brand-primary);
  font-weight: 700;
  flex-shrink: 0;
  line-height: 1.6;
}

.item-text {
  flex: 1;
}

/* ── 历史版本 ── */
.history-section {
  background: var(--c-bg-alt);
  border-radius: var(--radius-md);
  padding: 12px 16px;
}

.history-section summary {
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text-secondary);
  cursor: pointer;
  user-select: none;
  padding: 4px 0;
}

.history-section summary:hover {
  color: var(--brand-primary);
}

.history-list {
  margin-top: 12px;
  max-height: 280px;
  overflow-y: auto;
}

.history-item {
  padding: 12px 0;
  border-top: 1px solid var(--c-border-light);
}

.history-item:first-child {
  border-top: none;
}

.history-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.history-items {
  list-style: none;
  padding: 0;
  margin: 0;
}

.history-items li {
  font-size: 12px;
  color: var(--c-text-secondary);
  line-height: 1.6;
  padding: 3px 0;
  padding-left: 12px;
  position: relative;
}

.history-items li::before {
  content: '·';
  position: absolute;
  left: 2px;
  color: var(--c-text-tertiary);
}

/* ── 底部 ── */
.dialog-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.dont-show {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--c-text-secondary);
  cursor: pointer;
  user-select: none;
}

.dont-show input {
  cursor: pointer;
  accent-color: var(--brand-primary);
}

.btn-confirm {
  padding: 9px 24px;
  font-size: 14px;
  font-weight: 600;
  color: var(--c-on-primary);
  background: var(--brand-primary);
  border: none;
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: background var(--transition-fast);
  font-family: inherit;
}

.btn-confirm:hover {
  background: var(--brand-primary-hover);
}

/* ── 响应式 ── */
@media (max-width: 640px) {
  .changelog-dialog :deep(.el-dialog) {
    width: 92% !important;
  }
  .head-title {
    font-size: 15px;
  }
  .update-list li {
    font-size: 13px;
  }
}
</style>

<style>
/* 全局样式：弹窗遮罩 */
.changelog-dialog .el-dialog__header {
  padding: 0;
  margin: 0;
}
.changelog-dialog .el-dialog__body {
  padding: 24px 28px 8px;
}
.changelog-dialog .el-dialog__footer {
  padding: 12px 28px 24px;
}
</style>
