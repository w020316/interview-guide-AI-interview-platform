<template>
  <!-- 同一条轨迹贯穿求职过程。五个图形只传达章节，不替代操作文字。 -->
  <svg class="journey-art" viewBox="0 0 260 152" aria-hidden="true" fill="none"
    stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
    <g stroke-width="1" opacity=".27">
      <circle cx="151" cy="76" r="67" />
      <circle cx="151" cy="76" r="83" />
      <circle cx="151" cy="76" r="100" />
    </g>
    <circle cx="151" cy="76" r="57" fill="var(--wb-lime)" stroke="none"/>
    <path d="M8 116C44 37 78 151 143 84S212 90 255 34" stroke-dasharray="3 6"/>
    <g class="subject">
      <g v-if="scene === 'voice'" transform="rotate(12 151 76)">
        <rect x="131" y="24" width="40" height="66" rx="20" fill="var(--wb-sheet)"/>
        <path d="M119 69a32 32 0 0 0 64 0M151 102v17m-16 0h32M131 48h11m-11 9h11m-11 9h11m18-18h11m-11 9h11m-11 9h11"/>
        <path d="M108 51v15m-7-10v5m93-10v15m7-10v5"/>
      </g>
      <g v-else-if="scene === 'compass'" transform="rotate(34 151 76)">
        <circle cx="151" cy="76" r="43" fill="var(--wb-sheet)"/>
        <path d="M151 39v5m0 64v5m-37-37h5m64 0h5M151 47l-12 29h24z" fill="currentColor"/>
        <path d="M151 105l-12-29h24z"/>
        <circle cx="151" cy="76" r="4" fill="var(--wb-peach)"/>
      </g>
      <g v-else-if="scene === 'plan'" transform="rotate(8 151 76)">
        <rect x="109" y="43" width="84" height="72" rx="10" fill="var(--wb-sheet)"/>
        <path d="M109 62h84m-64-26v14m44-14v14M123 76h8m12 0h8m14 0h8m-50 17h8m12 0h8"/>
        <circle cx="181" cy="101" r="20" fill="var(--wb-peach)"/>
        <path d="m172 101 6 6 12-13"/>
      </g>
      <g v-else-if="scene === 'growth'">
        <path d="M108 111V92h23V74h23V56h23V38h21v73z" fill="var(--wb-sheet)"/>
        <path d="M94 81q32-8 65-48m-19 1 19-1-2 18"/>
        <path d="M131 92v19m23-37v37m23-55v55" opacity=".35"/>
      </g>
      <g v-else>
        <rect x="118" y="38" width="66" height="82" rx="7" transform="rotate(-12 151 79)" fill="var(--wb-peach)"/>
        <g transform="rotate(9 155 76)">
          <rect x="122" y="29" width="66" height="85" rx="7" fill="var(--wb-sheet)"/>
          <circle cx="140" cy="48" r="7" fill="var(--wb-lime)"/>
          <path d="M155 46h20m-20 6h12m-33 16h40m-40 9h30m-30 9h40m-40 9h24"/>
        </g>
      </g>
    </g>
    <path d="M68 26q0 12 12 12-12 0-12 12 0-12-12-12 12 0 12-12ZM223 100q0 8 8 8-8 0-8 8 0-8-8-8 8 0 8-8Z" fill="currentColor"/>
    <circle cx="84" cy="111" r="5" fill="var(--wb-peach)"/>
  </svg>
</template>

<script setup lang="ts">
defineProps<{ scene: 'paper' | 'voice' | 'plan' | 'growth' | 'compass' }>()
</script>

<style scoped>
.journey-art { color: var(--wb-ink); pointer-events: none; }
.subject { transform-origin: 151px 76px; }
@media (prefers-reduced-motion: no-preference) {
  .subject { animation: settle .38s cubic-bezier(.22, 1, .36, 1) both; }
  @keyframes settle { from { transform: translateY(6px) rotate(-6deg); } }
}
</style>
