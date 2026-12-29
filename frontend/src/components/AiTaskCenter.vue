<template>
  <div v-if="running.length || visibleDone.length" class="ai-task-center" role="status" aria-live="polite">
    <!-- 进行中：可离开本页，完成后会在这里通知；服务端任务可主动取消 -->
    <div v-for="t in running" :key="t.id" class="ai-task ai-task-running">
      <span class="ai-task-spinner" aria-hidden="true"></span>
      <div class="ai-task-body">
        <div class="ai-task-label">{{ t.label }}中…</div>
        <div class="ai-task-sub">
          <span class="ai-task-elapsed">{{ elapsed(t) }}s</span>
          <span class="ai-task-hint">{{ stageHint(t) }}</span>
          <button v-if="t.serverTaskId" class="ai-task-link" type="button" @click="openDrawer">打开我的任务</button>
        </div>
        <div
          v-if="t.serverTaskId"
          class="ai-task-progress"
          :role="'progressbar'"
          :aria-valuenow="t.serverProgress ?? undefined"
          aria-valuemin="0"
          aria-valuemax="100"
        >
          <div class="ai-task-progress-fill" :class="{ indeterminate: !(t.serverProgress && t.serverProgress > 0) }" :style="progressStyle(t)"></div>
        </div>
      </div>
      <button
        v-if="t.serverTaskId"
        class="ai-task-cancel"
        aria-label="取消该任务"
        @click="cancel(t)"
      >
        取消
      </button>
    </div>

    <!-- 完成通知：用户已停留在目标结果页时不再弹出「去看看」浮窗，避免遮挡结果卡片 -->
    <div
      v-for="t in visibleDone"
      :key="t.id"
      class="ai-task ai-task-done"
      :class="t.cancelled ? 'is-cancelled' : t.ok ? 'is-ok' : 'is-fail'"
    >
      <div class="ai-task-body">
        <div class="ai-task-label">{{ t.label }}{{ t.cancelled ? '已中断' : t.ok ? '完成' : '失败' }}</div>
        <div class="ai-task-sub">
          <button v-if="t.ok && !t.cancelled && t.route" class="ai-task-link" @click="open(t.route)">去看看</button>
          <span v-else-if="t.cancelled" class="ai-task-hint">你主动停止了等待，本次结果未保留</span>
          <span v-else class="ai-task-err">{{ t.error || '' }}</span>
        </div>
      </div>
      <button class="ai-task-close" aria-label="关闭通知" @click="dismiss(t.id)">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M18 6L6 18 M6 6l12 12" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
      </button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { AiTask } from '../utils/aiTasks'
import { dismissAiTask, doneTasks, elapsedSeconds, pruneDoneTasks, runningTasks } from '../utils/aiTasks'
import { cancelServerTask } from '../utils/serverTask'
import { openTaskDrawer } from '../utils/myTasks'
import { startElapsedTicker } from '../utils/elapsedTicker'

/**
 * 全局 AI 任务中心（N3）
 *
 * 常驻右下角：进行中的 AI 任务显示「标签 + 已用秒数」，完成后转成一条可关闭的通知
 * （成功可一键「去看看」跳回结果页）。任务来源由 api 拦截器统一登记（见 utils/aiTasks.ts），
 * 各视图零改动。无任务时整块不渲染。
 */
const route = useRoute()
const router = useRouter()
const running = runningTasks
const done = doneTasks
const visibleDone = computed(() =>
  done.value.filter((t) => !(t.ok && t.route && route.path === t.route))
)

/**
 * 每秒推进一次：刷新秒数 + 清理超期通知。
 * 走 Worker 心跳（防后台标签 setInterval 被浏览器节流冻结），页面聚焦/点击时也会立即补刷。
 */
const tick = ref(Date.now())
let stopTicker: (() => void) | null = null

onMounted(() => {
  stopTicker = startElapsedTicker((now) => {
    tick.value = now
    pruneDoneTasks(now)
  }, 1000)
})

onBeforeUnmount(() => {
  stopTicker?.()
  stopTicker = null
})

function elapsed(t: AiTask): number {
  return elapsedSeconds(t.startedAt, tick.value)
}

function stageHint(t: AiTask): string {
  if (!t.serverTaskId) return '完成后请回到本页查看'
  const st = t.serverStatus
  const base = st === 'QUEUED' ? '排队等待算力' : st === 'RUNNING' ? '服务端生成中' : '后台任务处理中'
  const sync = t.lastSyncAt ? ' · 已同步状态' : ''
  return `${base}${sync}`
}

function progressStyle(t: AiTask): { width: string } | undefined {
  if (t.serverProgress != null && t.serverProgress > 0) {
    return { width: `${Math.max(4, Math.min(100, t.serverProgress))}%` }
  }
  return undefined
}

function dismiss(id: string): void {
  dismissAiTask(id)
}

/** 取消服务端任务：只发请求，进度条与通知由轮询侧收口，避免这里与轮询各改一份状态 */
function cancel(t: AiTask): void {
  if (!t.serverTaskId) return
  void cancelServerTask(t.serverTaskId)
}

/** C-04（v1.113.0）：文案旁直接提供「打开我的任务」按钮，不再要求用户自己找入口 */
function openDrawer() {
  openTaskDrawer()
}

function open(route?: string): void {
  if (route) router.push(route)
}
</script>

<style scoped>
.ai-task-center {
  position: fixed;
  right: 20px;
  bottom: 20px;
  z-index: 2000;
  display: flex;
  flex-direction: column;
  gap: 8px;
  width: min(320px, calc(100vw - 32px));
}

.ai-task {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 12px 14px;
  background: var(--c-surface-elevated);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-md);
}

.ai-task.is-ok {
  border-color: var(--c-success);
}

.ai-task.is-fail {
  border-color: var(--c-danger);
}

/* 中断用中性色：它是用户的选择，不是错误，不能用告警色去「责怪」用户 */
.ai-task.is-cancelled {
  border-color: var(--c-border);
}

.ai-task-body {
  flex: 1;
  min-width: 0;
}

.ai-task-label {
  font-family: var(--font-title);
  font-size: 13px;
  font-weight: 600;
  color: var(--c-text);
}

.ai-task-sub {
  margin-top: 3px;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--c-text-tertiary);
}

.ai-task-elapsed {
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
  color: var(--c-text-secondary);
}

.ai-task-hint {
  font-size: 12px;
}

.ai-task-progress {
  margin-top: 6px;
  height: 4px;
  border-radius: var(--radius-full);
  background: var(--brand-primary-50);
  overflow: hidden;
}
.ai-task-progress-fill {
  height: 100%;
  background: var(--brand-primary);
  border-radius: var(--radius-full);
  transition: width var(--transition-base);
}
/* 服务端未给具体百分比时，用合成层滑动条持续表达「仍在跑」（不占主线程布局） */
.ai-task-progress-fill.indeterminate {
  width: 38%;
  animation: ai-task-slide 1.4s ease-in-out infinite;
}
@keyframes ai-task-slide {
  0% { transform: translateX(-110%); }
  100% { transform: translateX(290%); }
}

.ai-task-err {
  color: var(--c-danger);
}

.ai-task-spinner {
  flex: none;
  width: 14px;
  height: 14px;
  margin-top: 1px;
  border: 2px solid color-mix(in srgb, var(--brand-primary) 25%, transparent);
  border-top-color: var(--brand-primary);
  border-radius: 50%;
  animation: ai-task-spin 0.7s linear infinite;
}

@keyframes ai-task-spin {
  to {
    transform: rotate(360deg);
  }
}

.ai-task-link {
  padding: 0;
  border: none;
  background: transparent;
  font-family: var(--font-sans);
  font-size: 12px;
  font-weight: 600;
  color: var(--brand-primary);
  cursor: pointer;
}

.ai-task-link:hover {
  text-decoration: underline;
}

.ai-task-close {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  padding: 0;
  border: none;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--c-text-tertiary);
  cursor: pointer;
}

.ai-task-close:hover {
  color: var(--c-text);
}

.ai-task-cancel {
  flex: none;
  align-self: center;
  min-height: 26px;
  padding: 2px 10px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-sm);
  background: transparent;
  font-family: var(--font-sans);
  font-size: 12px;
  color: var(--c-text-secondary);
  cursor: pointer;
}

.ai-task-cancel:hover {
  color: var(--c-danger);
  border-color: var(--c-danger);
}

/* 移动端：可点目标不小于 48px（阶段五 R1 的触控约定） */
@media (max-width: 768px) {
  .ai-task-cancel {
    min-height: 48px;
    padding: 2px 14px;
  }

  .ai-task-close {
    width: 48px;
    height: 48px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .ai-task-spinner {
    animation: none;
  }
}
</style>
