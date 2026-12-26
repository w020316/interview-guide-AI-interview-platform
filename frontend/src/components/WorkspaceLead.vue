<template>
  <header class="workspace-lead">
    <div class="chapter-copy">
      <div class="chapter-kicker"><span class="kicker-mark" aria-hidden="true"></span> OFFERGO <span aria-hidden="true">/</span> {{ chapter }}</div>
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
  min-height: 186px;
  padding: 22px 34px 28px;
  margin-bottom: 24px;
  border: 1px solid color-mix(in srgb, var(--wb-hero-border) 74%, transparent);
  border-radius: var(--radius-2xl);
  background:
    radial-gradient(ellipse at 82% 44%, color-mix(in srgb, var(--wb-lime) 34%, transparent), transparent 36%),
    linear-gradient(112deg, var(--wb-hero) 0%, var(--wb-hero) 60%, color-mix(in srgb, var(--wb-hero) 62%, var(--wb-sheet)) 100%);
  color: var(--c-text);
}
.workspace-lead::before,
.workspace-lead::after {
  position: absolute;
  z-index: -1;
  content: '';
  pointer-events: none;
}
.workspace-lead::before {
  inset: 13px;
  border: 1px solid color-mix(in srgb, var(--wb-hero-ink) 10%, transparent);
  border-radius: var(--radius-xl);
}
.workspace-lead::after {
  top: -106px;
  right: 6%;
  width: 290px;
  height: 290px;
  border: 1px solid color-mix(in srgb, var(--wb-hero-ink) 11%, transparent);
  border-radius: 50%;
  box-shadow: 0 0 0 22px color-mix(in srgb, var(--wb-hero-ink) 3%, transparent), 0 0 0 44px color-mix(in srgb, var(--wb-hero-ink) 2%, transparent);
}
.chapter-copy { max-width: 72%; }
.chapter-kicker {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 13px;
  color: var(--wb-hero-ink);
  font-size: 10px;
  font-weight: 800;
  letter-spacing: .13em;
}
.kicker-mark { width: 7px; height: 7px; border-radius: var(--radius-xs); background: var(--wb-lime); box-shadow: 0 0 0 3px color-mix(in srgb, var(--wb-lime) 28%, transparent); }
.chapter-path {
  display: flex;
  gap: 9px;
  align-items: center;
  color: var(--c-text-tertiary);
  font-size: 11px;
  font-weight: 550;
}
.chapter-path a { display: inline-flex; align-items: center; min-height: 32px; color: inherit; }
.chapter-path a:hover { text-decoration: underline; text-underline-offset: 4px; }
.workspace-lead h1 { font-family: var(--font-display); font-size: clamp(28px, 2.4vw, 36px); font-weight: 750; line-height: 1.2; letter-spacing: -.045em; margin: 3px 0 9px; }
.workspace-lead p { max-width: 560px; font-size: 14px; line-height: 1.7; color: var(--c-text-secondary); margin: 0; }
.journey-art { position: absolute; right: 2.5%; width: min(29%, 310px); z-index: -1; filter: drop-shadow(0 12px 12px color-mix(in srgb, var(--wb-hero-ink) 10%, transparent)); }
.chapter-actions { display: flex; flex-wrap: wrap; gap: 8px; margin: -8px 0 20px; }
@media (max-width: 768px) {
  .workspace-lead { padding: 12px 20px 20px; min-height: 156px; margin-bottom: 16px; }
  .workspace-lead::before { inset: 8px; }
  .workspace-lead::after { top: -126px; right: -108px; width: 230px; height: 230px; }
  .chapter-copy { max-width: 100%; }
  .chapter-kicker { margin-bottom: 7px; font-size: 9px; }
  .workspace-lead h1 { font-size: 26px; padding-right: 88px; }
  .workspace-lead p { max-width: 74%; font-size: 13px; }
  .journey-art { top: 17px; right: -1px; width: 118px; }
  .chapter-actions { margin: 0 0 16px; }
}
</style>
