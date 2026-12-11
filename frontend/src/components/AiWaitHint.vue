<template>
  <div class="ai-wait">
    <span class="ai-wait-elapsed">已等待 <b>{{ elapsedLabel }}</b></span>
    <span v-if="hint" class="ai-wait-hint">{{ hint }}</span>
    <button
      v-if="cancelVisible"
      type="button"
      class="ai-wait-cancel"
      @click="emit('cancel')"
    >停止等待</button>
  </div>
</template>

<script setup lang="ts">
/**
 * AI 等待态的「已用时长 + 停止等待」条（v1.91.4 · 体验审计 P2-18）。
 *
 * 只负责展示与抛事件，状态由 `utils/aiWait.ts` 的 useAiWait 维护。
 * 抽成组件是为了让简历分析 / JD 拆解 / 差距诊断 / 求职信四处**文案与行为完全一致**
 * —— 这类「等待态」最容易各写一套，然后某一处的按钮叫「取消」另一处叫「停止」。
 */
defineProps<{
  /** 已用时长文案，如 `12s` / `1:24` */
  elapsedLabel: string
  /** 是否显示「停止等待」（由 useAiWait 按等待时长判定） */
  cancelVisible: boolean
  /** 参考耗时说明，如「典型 10-20s，冷启动可达 2 分钟」 */
  hint?: string
}>()

const emit = defineEmits<{ (e: 'cancel'): void }>()
</script>

<style scoped>
.ai-wait {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-wrap: wrap;
  gap: 8px 12px;
  margin-top: 14px;
  font-size: 13px;
  color: var(--c-text-tertiary);
}

.ai-wait-elapsed {
  font-variant-numeric: tabular-nums;
  color: var(--c-text-secondary);
}

.ai-wait-elapsed b {
  /* 已用时长用等宽：数字跳动时宽度不抖 */
  font-family: var(--font-mono);
  font-weight: 600;
}

.ai-wait-hint {
  font-size: 12px;
}

.ai-wait-cancel {
  min-height: 44px;
  padding: 0 16px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: transparent;
  font-family: var(--font-sans);
  font-size: 13px;
  color: var(--c-text-secondary);
  cursor: pointer;
  transition: color var(--transition-base), border-color var(--transition-base);
}

.ai-wait-cancel:hover {
  color: var(--c-text);
  border-color: var(--c-text-tertiary);
}

.ai-wait-cancel:focus-visible {
  outline: 2px solid var(--brand-primary);
  outline-offset: 2px;
}

@media (max-width: 768px) {
  .ai-wait-cancel {
    min-height: 48px;
  }
}
</style>
