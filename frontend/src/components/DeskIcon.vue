<template>
  <!-- Two folded planes and a white detail keep the shortcut legible at 40px. -->
  <svg viewBox="0 0 64 64" aria-hidden="true" fill="currentColor" stroke-linejoin="round" stroke-linecap="round">
    <g v-if="name === 'resume'">
      <rect x="14" y="8" width="36" height="46" rx="7" opacity=".24" transform="rotate(-13 32 32)" />
      <g transform="rotate(8 32 32)">
        <path d="M23 9h17l12 12v28q0 7-7 7H23q-7 0-7-7V16q0-7 7-7Z"/>
        <path fill="#fff" opacity=".62" d="M40 9v8q0 4 4 4h8Z"/>
        <path d="M25 29h18M25 36h18M25 43h11" fill="none" stroke="#fff" stroke-width="3"/>
      </g>
    </g>
    <g v-else-if="name === 'job'">
      <rect x="8" y="9" width="36" height="45" rx="6" opacity=".22" transform="rotate(-7 26 32)"/>
      <path d="M16 21l17-2m-16 9 10-1m-9 9 4-.5" fill="none" stroke="currentColor" stroke-width="3"/>
      <circle cx="38" cy="34" r="14" fill="#fff" stroke="currentColor" stroke-width="5"/>
      <path d="m49 45 8 8" stroke="currentColor" stroke-width="7"/>
      <path d="m32 35 4 4 8-9" stroke="currentColor" stroke-width="3" fill="none"/>
    </g>
    <g v-else-if="name === 'jobs'" transform="rotate(-7 32 32)">
      <rect x="23" y="12" width="18" height="15" rx="4" fill="none" stroke="currentColor" stroke-width="5"/>
      <rect x="8" y="19" width="48" height="35" rx="7" opacity=".68"/>
      <path d="M7 27q0-8 7-8h36q7 0 7 8v7q-25 11-50 0Z"/>
      <rect x="28" y="33" width="8" height="10" rx="2" fill="#fff"/>
    </g>
    <g v-else>
      <path d="M28 8Q31 29 51 32Q31 35 28 56Q25 35 5 32Q25 29 28 8" stroke="currentColor" stroke-width="4"/>
      <path d="M50 4Q51 14 61 15Q51 16 50 26Q49 16 39 15Q49 14 50 4M50 42Q51 49 58 50Q51 51 50 58Q49 51 42 50Q49 49 50 42" opacity=".6"/>
    </g>
  </svg>
</template>
<script setup lang="ts">
defineProps<{ name: 'resume' | 'job' | 'jobs' | 'agent' }>()
</script>
