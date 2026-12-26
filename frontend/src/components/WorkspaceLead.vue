<template>
  <header class="workspace-lead">
    <div class="chapter-copy">
      <div class="chapter-path">
        <RouterLink to="/">工作台</RouterLink>
        <span aria-hidden="true">/</span>
        <span>{{ chapter }}</span>
      </div>
      <h1>{{ title }}</h1>
      <p>{{ summary }}</p>
    </div>
    <JourneyArt :scene="scene" />
  </header>
  <!-- 工具栏独立于插画，确保窄屏或译文较长时不压缩标题。 -->
  <div v-if="$slots.default" class="chapter-actions"><slot /></div>
</template>

<script setup lang="ts">
import JourneyArt from './JourneyArt.vue'
defineProps<{
  chapter: string
  title: string
  summary: string
  scene: InstanceType<typeof JourneyArt>['$props']['scene']
}>()
</script>

<style scoped>
.workspace-lead {
  position: relative;
  isolation: isolate;
  display: flex;
  align-items: center;
  overflow: hidden;
  min-height: 164px;
  padding: 12px 32px 24px;
  margin-bottom: 24px;
  border: 1px solid var(--wb-hero-border);
  border-radius: var(--radius-xl);
  background: var(--wb-hero);
  color: var(--c-text);
}
.chapter-copy { max-width: 72%; }
.chapter-path {
  display: flex;
  gap: 9px;
  align-items: center;
  color: var(--c-text-tertiary);
  font-size: 14px;
  font-weight: 550;
}
.chapter-path a { display: inline-flex; align-items: center; min-height: 32px; color: inherit; }
.chapter-path a:hover { text-decoration: underline; text-underline-offset: 4px; }
.workspace-lead h1 { font-family: var(--font-title); font-size: clamp(28px, 2.4vw, 36px); font-weight: 750; line-height: 1.2; letter-spacing: -.045em; margin: 0 0 8px; }
.workspace-lead p { max-width: 560px; font-size: 15px; line-height: 1.7; color: var(--c-text-secondary); margin: 0; }
.journey-art { position: absolute; right: 2.5%; width: min(29%, 310px); z-index: -1; filter: drop-shadow(0 12px 12px color-mix(in srgb, var(--wb-hero-ink) 10%, transparent)); }
.chapter-actions { display: flex; flex-wrap: wrap; gap: 8px; margin: -8px 0 20px; }
@media (max-width: 768px) {
  .workspace-lead { padding: 12px 20px 20px; min-height: 156px; margin-bottom: 16px; }
  .chapter-copy { max-width: 100%; }
  .workspace-lead h1 { font-size: 26px; padding-right: 88px; }
  .workspace-lead p { max-width: 74%; font-size: 13px; }
  .journey-art { top: 17px; right: -1px; width: 118px; }
  .chapter-actions { margin: 0 0 16px; }
}
</style>
