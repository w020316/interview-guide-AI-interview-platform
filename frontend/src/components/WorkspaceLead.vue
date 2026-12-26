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
  padding: 16px 28px 24px;
  margin-bottom: 24px;
  border-radius: var(--radius-2xl);
  background: var(--wb-hero);
  color: var(--c-text);
}
.chapter-copy { max-width: 72%; }
.chapter-path {
  display: flex;
  gap: 12px;
  align-items: center;
  color: var(--wb-hero-ink);
  font-size: 13px;
  font-weight: 600;
}
.chapter-path a { display: inline-flex; align-items: center; min-height: 40px; color: inherit; }
.chapter-path a:hover { text-decoration: underline; text-underline-offset: 4px; }
.workspace-lead h1 { font-family: var(--font-title); font-size: clamp(28px, 2.4vw, 36px); font-weight: 750; line-height: 1.25; letter-spacing: -.035em; margin: 4px 0 8px; }
p { font-size: 15px; line-height: 1.65; color: var(--c-text-secondary); margin: 0; }
.journey-art { position: absolute; right: 2%; width: min(27%, 292px); z-index: -1; }
.chapter-actions { display: flex; flex-wrap: wrap; gap: 8px; margin: -8px 0 20px; }
@media (max-width: 768px) {
  .workspace-lead { padding: 8px 20px 20px; min-height: 144px; margin-bottom: 16px; }
  .chapter-copy { max-width: 100%; }
  .workspace-lead h1 { font-size: 26px; padding-right: 88px; }
  p { font-size: 14px; }
  .journey-art { top: 4px; right: 0; width: 116px; }
  .chapter-actions { margin: 0 0 16px; }
}
</style>
