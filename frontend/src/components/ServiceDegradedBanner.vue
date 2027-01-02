<template>
  <div v-if="visible" class="svc-banner" :class="{ recovered: netState.recovered }" role="status" aria-live="polite" data-service-banner>
    <span class="svc-dot" aria-hidden="true" />
    <div class="svc-text">
      <b>{{ title }}</b>
      <span>{{ detail }}</span>
    </div>
    <div class="svc-actions">
      <template v-if="!netState.recovered">
        <button
          class="svc-btn primary"
          type="button"
          :disabled="probing || (netState.kind === 'limit' && countdown > 0)"
          @click="manualRetry"
        >{{ probing ? '探测中…' : (netState.kind === 'limit' && countdown > 0 ? `约 ${countdown}s 后可重试` : '立即重试') }}</button>
        <button class="svc-btn" type="button" @click="reload">重新加载页面</button>
      </template>
      <template v-else>
        <button class="svc-btn primary" type="button" @click="reload">重新加载页面获取最新数据</button>
        <button class="svc-btn" type="button" @click="dismissRecovery">知道了</button>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 全局服务降级横幅（v2.3.0 · 缺失功能 M03 / 体验问题 Q01、Q03）。
 *
 * <p>后端休眠唤醒失败（503 hibernate-wake-error）、网关限流（429）或网络层连续失败时，
 * 页面顶部只出现<b>一条</b>统一横幅说明现状、进度与可执行动作，替代此前 6+ 条重复 toast：
 * <ul>
 *   <li>wake：显示已等待秒数，后台复用 backendWake 单飞探测，恢复后提示「服务已恢复」；</li>
 *   <li>limit：显示限流倒计时，倒计时结束自动探测一次，期间「立即重试」置灰防再次触发限流；</li>
 *   <li>network / error：每 3 秒探测一次，恢复后提示重新加载。</li>
 * </ul>
 * 本组件只读 {@link netState}，状态变更全部由 api 拦截器与 networkStatus 完成。
 */
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { netState, dismissRecovery, probeRecovery } from '../utils/networkStatus'

const now = ref(Date.now())
const probing = ref(false)
let ticker: ReturnType<typeof setInterval> | null = null
let autoTimer: ReturnType<typeof setTimeout> | null = null
let autoProbe: ReturnType<typeof setInterval> | null = null

const visible = computed(() => netState.degraded || netState.recovered)
const elapsedSec = computed(() => (netState.since ? Math.max(0, Math.floor((now.value - netState.since) / 1000)) : 0))
const countdown = computed(() => (netState.retryAt ? Math.max(0, Math.ceil((netState.retryAt - now.value) / 1000)) : 0))

const title = computed(() => {
  if (netState.recovered) return '服务已恢复'
  switch (netState.kind) {
    case 'wake': return '后端服务正在唤醒，请稍候'
    case 'limit': return '请求过于频繁，已触发限流'
    case 'network': return '网络请求连续失败'
    default: return '服务暂时不可用'
  }
})

const detail = computed(() => {
  if (netState.recovered) {
    return netState.recoveredFrom === 'limit'
      ? '限流已解除，可重新加载页面获取最新数据。'
      : '后端已恢复响应，重新加载页面即可看到最新数据（已填写的内容请先确认是否保存）。'
  }
  switch (netState.kind) {
    case 'wake':
      return `已等待 ${elapsedSec.value}s：免费实例休眠唤醒通常 1–3 分钟，最慢可能超过 8 分钟。系统正在自动探测，恢复后这里会提示，期间无需重复刷新。`
    case 'limit':
      return countdown.value > 0
        ? `约 ${countdown.value} 秒后可重试（倒计时结束会自动探测）。请勿连续点击，连续请求会延长限流时间。`
        : '可以重试了：系统正在自动探测服务状态。'
    case 'network':
      return `已持续 ${elapsedSec.value}s：可能是网络波动或后端实例重启，系统每 3 秒自动探测一次。请检查网络连接。`
    default:
      return `已持续 ${elapsedSec.value}s：服务连续返回异常，系统正在自动探测恢复。`
  }
})

function reload(): void {
  window.location.reload()
}

async function manualRetry(): Promise<void> {
  if (probing.value) return
  probing.value = true
  try {
    await probeRecovery()
  } finally {
    probing.value = false
  }
}

function clearTimers(): void {
  if (autoTimer) { clearTimeout(autoTimer); autoTimer = null }
  if (autoProbe) { clearInterval(autoProbe); autoProbe = null }
}

function scheduleAuto(): void {
  clearTimers()
  if (!netState.degraded) return
  if (netState.kind === 'limit') {
    const wait = Math.max(0, netState.retryAt - Date.now())
    autoTimer = setTimeout(() => { void manualRetry() }, wait + 250)
    return
  }
  // wake / network / error：持续探测（backendWake 内部单飞且有退避，不会打爆后端）
  void manualRetry()
  autoProbe = setInterval(() => { void manualRetry() }, 4000)
}

watch(
  () => [netState.degraded, netState.kind, netState.retryAt] as const,
  () => { if (netState.degraded) scheduleAuto(); else clearTimers() },
  { immediate: true },
)

ticker = setInterval(() => { now.value = Date.now() }, 1000)

onBeforeUnmount(() => {
  if (ticker) clearInterval(ticker)
  clearTimers()
})
</script>

<style scoped>
.svc-banner {
  position: sticky;
  top: 0;
  z-index: 60;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 10px 16px;
  background: var(--c-warning-light);
  border-bottom: 1px solid var(--c-warning-border);
  color: var(--c-text);
  font-size: 13px;
  line-height: 1.5;
}
.svc-banner.recovered {
  background: var(--c-success-light);
  border-bottom-color: var(--c-success-border);
}
.svc-dot {
  flex: none;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--c-warning);
  animation: svc-pulse 1.4s ease-in-out infinite;
}
.svc-banner.recovered .svc-dot {
  background: var(--c-success);
  animation: none;
}
@keyframes svc-pulse {
  0%, 100% { opacity: 1; }
  50% { opacity: .35; }
}
.svc-text {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.svc-text b { font-weight: 650; }
.svc-actions {
  flex: none;
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.svc-btn {
  padding: 5px 12px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--c-border-strong);
  background: var(--c-surface);
  color: var(--c-text);
  font: inherit;
  font-size: 12.5px;
  cursor: pointer;
  min-height: 32px;
}
.svc-btn.primary {
  border-color: var(--brand-primary);
  color: var(--brand-primary);
  font-weight: 600;
}
.svc-btn:disabled { opacity: .55; cursor: not-allowed; }
.svc-btn:focus-visible { outline: 2px solid var(--brand-primary); outline-offset: 2px; }
@media (max-width: 768px) {
  .svc-banner { flex-wrap: wrap; padding: 10px 12px; }
  .svc-actions { width: 100%; }
  .svc-btn { flex: 1; min-height: 40px; }
}
</style>
