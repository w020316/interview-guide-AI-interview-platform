<template>
  <span v-if="links.length" class="map-open" :class="{ 'is-compact': compact }">
    <span v-if="!compact" class="map-open-hint">在地图中搜索</span>
    <a
      v-for="l in shownLinks"
      :key="l.id"
      class="map-open-link"
      :class="{ 'is-compact-link': compact }"
      :href="l.url"
      target="_blank"
      rel="noopener noreferrer"
      :aria-label="`在${l.label}中搜索「${keyword}」（将打开新窗口）`"
      :title="`在${l.label}中搜索「${keyword}」（外部网站，新窗口打开）`"
    >
      <!-- v2.3.0（Q08）：紧凑态此前直接显示「地图」二字，与学历/经验/来源并排像数据字段。
           改为带定位图标与「查看地图」动作措辞的小按钮形态，一眼能看出是可点击的外部动作 -->
      <template v-if="compact">
        <svg class="map-open-pin" width="12" height="12" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M12 21s7-5.5 7-11a7 7 0 1 0-14 0c0 5.5 7 11 7 11z" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/>
          <circle cx="12" cy="10" r="2.4" stroke="currentColor" stroke-width="2"/>
        </svg>
        <span>查看地图</span>
        <svg class="map-open-ext" width="10" height="10" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M14 4h6v6M20 4l-8 8M10 4H5a1 1 0 0 0-1 1v14a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-5" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
      </template>
      <template v-else>{{ l.label }}</template>
    </a>
  </span>
</template>

<script setup lang="ts">
/**
 * 地图外链入口（v1.62.0 / compact 变体 v1.77.1）
 *
 * 把一段**文本地点**交给地图站点去搜。只做纯导航（`<a target="_blank">`）：
 * 我们不内嵌地图、不取坐标、不碰第三方账号。
 *
 * 地点不可映射时**整块不渲染**（而不是渲染一个禁用的死按钮）——
 * 与项目既有原则一致：不承诺走不通的路。
 *
 * ── 两种形态（v1.77.1）──────────────────────────────────────────────
 * - 完整态（默认）：列出白名单内三家底图，适合详情面板 / 日历事件这类宽松空间；
 * - **紧凑态（`compact`）**：只出一个默认底图（腾讯）的「地图」链接，
 *   适合岗位卡片这类元信息密集、放不下三个链接的位置。
 *
 * 紧凑态刻意只保留一家：卡片里并排三个地图链接会把 `job-meta` 撑成两行，
 * 而用户在列表阶段通常只是想快速确认地点是否可导航，不需要挑底图。
 * 需要挑的时候进详情面板，那里是完整态。
 */
import { computed } from 'vue'
import { MAP_PROVIDERS, buildMapSearchUrl, type MapProvider } from '../utils/mapLink'

const props = withDefaults(
  defineProps<{
    /** 地点文本（岗位地点或面试地点），可为空 */
    keyword?: string | null
    /** 紧凑态：只渲染默认底图的一个「地图」链接 */
    compact?: boolean
  }>(),
  { keyword: null, compact: false }
)

interface MapLink {
  id: MapProvider
  label: string
  url: string
}

/** 只保留真正构造出链接的底图；一个都没有时整块隐藏 */
const links = computed<MapLink[]>(() =>
  MAP_PROVIDERS
    .map((p) => ({ id: p.id, label: p.label, url: buildMapSearchUrl(p.id, props.keyword) }))
    .filter((l): l is MapLink => l.url !== null),
)

/** 紧凑态只取第一家（腾讯，白名单首位），完整态全列 */
const shownLinks = computed<MapLink[]>(() =>
  props.compact ? links.value.slice(0, 1) : links.value
)
</script>

<style scoped>
.map-open {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-xs);
  font-size: var(--font-size-xs);
  line-height: 1.6;
}

/* 紧凑态：嵌在元信息行里，不能再带「在地图中搜索」前缀，也不换行 */
.map-open.is-compact {
  flex-wrap: nowrap;
  gap: 0;
}

/* v2.3.0（Q08）：紧凑态做成独立小按钮（描边 + 图标 + 动作词），与学历/经验等纯文本标签区分开 */
.map-open-link.is-compact-link {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 1px 8px;
  margin-left: 2px;
  border: 1px solid var(--c-border-light);
  border-bottom-style: solid;
  border-radius: var(--radius-full);
  background: var(--c-surface);
  line-height: 1.7;
  white-space: nowrap;
}
.map-open-link.is-compact-link:hover {
  border-color: var(--c-accent-hover);
  background: var(--c-accent-soft);
}
.map-open-pin,
.map-open-ext { flex: none; }

.map-open-hint {
  color: var(--c-text-quaternary);
}

/* v1.97.0：从品牌强调色降为次级信息色。
 * 此前「地图」与地点之间用强调色 + 虚线下划线，在岗位卡片里比岗位标题更抢眼；
 * 它是辅助动作，不该和 JD 元信息争夺注意力。hover/focus 时才回到强调色。 */
.map-open-link {
  color: var(--c-text-tertiary);
  text-decoration: none;
  border-bottom: 1px dotted var(--c-border-strong);
  transition: color var(--transition-fast), border-color var(--transition-fast);
}

.map-open-link:hover {
  color: var(--c-accent-hover);
  border-bottom-style: solid;
  border-bottom-color: var(--c-accent-hover);
}

.map-open-link:focus-visible {
  outline: 2px solid var(--c-accent);
  outline-offset: 2px;
  border-radius: var(--radius-xs);
}

/* 触控目标（阶段三实测 375/414/768）：内联文本链接仅 24×20。
 * 用 padding 撑开点击区、再用负 margin 抵消视觉位移，避免把元信息行撑高。 */
@media (max-width: 1180px) {
  .map-open-link {
    display: inline-flex;
    align-items: center;
    min-height: 48px;
    /* 水平 padding 让「地图」两字也达到 48px 宽（实测 24×20 → 48×48） */
    padding: 0 12px;
    margin: -14px -12px;
  }
  /* v2.3.0（Q08）：紧凑态小按钮保留自身外观，只把触控高度抬到 48px */
  .map-open-link.is-compact-link {
    padding: 0 10px;
    margin: -14px 0 -14px 2px;
  }
}
</style>

