<template>
  <div ref="rootRef" class="tjp" @keydown.esc="open = false" @focusout="onFocusOut">
    <label class="tjp-label" :for="inputId">
      目标岗位
      <span class="tjp-label-hint">可自由输入，也可以从常见岗位里挑</span>
    </label>

    <div class="tjp-control" :class="{ 'is-open': open }">
      <svg class="tjp-icon" width="15" height="15" viewBox="0 0 24 24" fill="none" aria-hidden="true">
        <rect x="3" y="7" width="18" height="13" rx="2" stroke="currentColor" stroke-width="2"/>
        <path d="M9 7V5.5A1.5 1.5 0 0 1 10.5 4h3A1.5 1.5 0 0 1 15 5.5V7"
          stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
      </svg>

      <input
        :id="inputId"
        ref="inputRef"
        v-model="text"
        class="tjp-input"
        type="text"
        role="combobox"
        autocomplete="off"
        aria-autocomplete="list"
        :aria-expanded="open"
        :aria-controls="listId"
        :aria-activedescendant="activeOptionId"
        :placeholder="placeholder"
        @input="onType"
        @focus="onFocus"
        @keydown="onKeydown"
      />

      <button
        v-if="text"
        class="tjp-icon-btn tjp-clear"
        type="button"
        aria-label="清空目标岗位"
        @click="clear"
      >
        <svg width="13" height="13" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M6 6l12 12M18 6L6 18" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"/>
        </svg>
      </button>

      <button
        class="tjp-icon-btn tjp-toggle"
        type="button"
        :aria-label="open ? '收起常见岗位' : '展开常见岗位'"
        @click="toggle"
      >
        <svg class="tjp-chevron" :class="{ 'is-open': open }" width="13" height="13"
          viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M6 9l6 6 6-6" stroke="currentColor" stroke-width="2.2"
            stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
      </button>
    </div>

    <!-- 列表：只有「展开且用户正在挑」时才挂载，避免给页面留一堆隐藏的可聚焦节点 -->
    <transition name="tjp-drop">
      <div v-if="open" :id="listId" class="tjp-panel" :style="panelStyle" role="listbox" :aria-label="'常见岗位'">
        <div class="tjp-panel-head">
          <span class="tjp-panel-mark" aria-hidden="true">
            <svg width="16" height="16" viewBox="0 0 24 24" fill="none">
              <path d="M4 19.5A2.5 2.5 0 0 1 6.5 17H20M6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5v-15z" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </span>
          <span class="tjp-panel-title"><b>{{ text.trim() ? '匹配的岗位' : '从常见岗位开始' }}</b><small>{{ text.trim() ? '继续输入也可以自定义岗位' : '按方向浏览，或直接输入你的目标' }}</small></span>
          <span class="tjp-count">{{ flat.length }} 项</span>
        </div>
        <template v-if="groups.length">
          <div v-for="g in groups" :key="g.label" class="tjp-group">
            <p class="tjp-group-title">{{ g.label }}</p>
            <button
              v-for="item in g.items"
              :id="optionId(item)"
              :key="item"
              class="tjp-option"
              :class="{ 'is-selected': text === item, 'is-active': flat[activeIndex] === item }"
              type="button"
              role="option"
              :aria-selected="text === item"
              @mousedown.prevent="pick(item)"
              @mouseenter="activeIndex = flat.indexOf(item)"
            >
              <span class="tjp-option-text">{{ item }}</span>
              <svg v-if="text === item" width="14" height="14" viewBox="0 0 24 24"
                fill="none" aria-hidden="true" class="tjp-check">
                <path d="M4 12.5l5 5 11-11" stroke="currentColor" stroke-width="2.4"
                  stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
            </button>
          </div>
        </template>

        <p v-else class="tjp-empty">
          没有匹配的常见岗位，直接用你输入的「{{ text.trim() }}」即可
        </p>

        <!-- 明确出口：这里的列表只是「少打字」，不是必选项 -->
        <p class="tjp-foot">
          <span>↑↓ 选择 · Enter 确认 · Esc 收起</span>
          <span v-if="text.trim() && !isExactMatch">直接用「{{ text.trim() }}」</span>
        </p>
      </div>
    </transition>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { nextUid } from '../utils/uid'
import { CLOSE_TARGET_JOB_PICKER_EVENT } from '../utils/uiEvents'

/**
 * 目标岗位选择器（v1.93.0 重设计）
 *
 * ── 为什么重做 ──────────────────────────────────────────────────────
 * 旧实现是 ResumeView 里内联的「输入框 + 分组按钮墙」：输入框下面直接铺出
 * 5 组共 23 个岗位，且**没有任何样式规则**（`.job-dropdown` 等类名全项目无 CSS），
 * 于是它以默认文档流渲染 —— 一整片文字与浏览器默认按钮把页脚顶走，
 * 看起来像页面坏了，而不是一个可选可跳过的辅助入口。
 *
 * ── 现在的形态 ──────────────────────────────────────────────────────
 * 标准可输入 combobox：默认收起，右侧箭头/输入/↓ 才展开；展开后是
 * 自动选择上下方向、限高可滚的浮层，分组是行内小标题而不是整面按钮墙；
 * 支持 ↑↓ / Enter / Esc 与 `aria-*`，移动端选项行高抬到 44px。
 * 岗位名始终允许自由输入 —— 列表只是少打字的辅助，永不阻断分析。
 */

interface Props {
  modelValue?: string
  placeholder?: string
}
const props = withDefaults(defineProps<Props>(), {
  modelValue: '',
  placeholder: '如：Java 后端、产品经理、教师、医生、销售经理…',
})
const emit = defineEmits<{ (e: 'update:modelValue', value: string): void }>()

/** 常见岗位：分组只用于「找得到」，不做硬性分类，用户仍可输入任意岗位名 */
const JOB_GROUPS: Array<{ label: string; items: string[] }> = [
  { label: '技术研发', items: ['Java 后端开发工程师', '前端开发工程师', 'Python 开发工程师', '算法工程师', '测试工程师', '运维 / DevOps'] },
  { label: '产品与设计', items: ['产品经理', 'UI/UX 设计师', '项目经理', '运营专员', '新媒体运营'] },
  { label: '金融与财会', items: ['会计 / 财务', '审计专员', '金融分析师', '银行管培生'] },
  { label: '教育与医疗', items: ['中小学教师', '高校辅导员', '临床医生', '护士', '药师'] },
  { label: '市场与职能', items: ['市场营销', '销售经理', '人力资源（HR）', '行政专员', '法务专员'] },
]
const ALL_ITEMS = JOB_GROUPS.flatMap((g) => g.items)

/** 组件实例级唯一 id（Vue 3.4 无 useId，见 utils/uid） */
const inputId = nextUid('target-job-input')
const listId = nextUid('target-job-list')
const optionId = (item: string) => `${listId}-${ALL_ITEMS.indexOf(item)}`

const text = ref(props.modelValue)
const open = ref(false)
const activeIndex = ref(-1)
const rootRef = ref<HTMLElement | null>(null)
const inputRef = ref<HTMLInputElement | null>(null)
const panelPlacement = ref({ top: 0, left: 0, width: 0, maxHeight: 296 })
const panelStyle = computed((): import('vue').CSSProperties => ({
  position: 'fixed',
  top: `${panelPlacement.value.top}px`,
  left: `${panelPlacement.value.left}px`,
  width: `${panelPlacement.value.width}px`,
  maxHeight: `${panelPlacement.value.maxHeight}px`,
}))

watch(() => props.modelValue, (v) => {
  if (v !== text.value) text.value = v
})

/** 计算浮层的位置：视口下方空间不足时向上展开，同时夹住两侧边界。 */
async function updatePanelPlacement() {
  await nextTick()
  if (!open.value || !inputRef.value) return
  const rect = inputRef.value.getBoundingClientRect()
  const margin = 12
  const gap = 7
  const desiredHeight = 296
  const below = window.innerHeight - rect.bottom - margin - gap
  const above = rect.top - margin - gap
  const openAbove = below < Math.min(220, desiredHeight) && above > below
  const maxHeight = Math.max(148, Math.min(desiredHeight, openAbove ? above : below))
  const width = Math.min(Math.max(rect.width, 320), 520, window.innerWidth - margin * 2)
  const left = Math.max(margin, Math.min(rect.left, window.innerWidth - width - margin))
  panelPlacement.value = {
    top: openAbove ? Math.max(margin, rect.top - gap - maxHeight) : rect.bottom + gap,
    left,
    width,
    maxHeight,
  }
}
watch(open, (value) => { if (value) void updatePanelPlacement() })

/** 输入内容恰好就是一个候选项时按「未搜索」处理，方便继续浏览其他分组 */
const isExactMatch = computed(() => ALL_ITEMS.includes(text.value.trim()))

/**
 * QA 反馈（2026-12-12）：输入时面板自动展开并浮在「开始分析」上方，
 * 打字停顿后仍保持展开，遮挡下方按钮。输入停顿 2s 后自动收起——
 * 面板只是「少打字」的辅助，用户明显停止输入时就该让出视野；
 * 键盘上下浏览会不断重置计时器，不影响主动挑选。
 */
let typeIdleTimer: number | null = null
function scheduleIdleClose() {
  if (typeIdleTimer !== null) window.clearTimeout(typeIdleTimer)
  typeIdleTimer = window.setTimeout(() => {
    typeIdleTimer = null
    if (open.value) open.value = false
  }, 2000)
}
function cancelIdleClose() {
  if (typeIdleTimer !== null) {
    window.clearTimeout(typeIdleTimer)
    typeIdleTimer = null
  }
}
onBeforeUnmount(cancelIdleClose)

const groups = computed(() => {
  const q = isExactMatch.value ? '' : text.value.trim().toLowerCase()
  if (!q) return JOB_GROUPS
  return JOB_GROUPS
    .map((g) => ({ label: g.label, items: g.items.filter((i) => i.toLowerCase().includes(q)) }))
    .filter((g) => g.items.length > 0)
})

/** 扁平化的可见选项：键盘上下移动与 aria-activedescendant 都基于它 */
const flat = computed(() => groups.value.flatMap((g) => g.items))
const activeOptionId = computed(() =>
  open.value && activeIndex.value >= 0 ? optionId(flat.value[activeIndex.value]) : undefined
)

function emitValue(v: string) {
  text.value = v
  emit('update:modelValue', v)
}

function onType() {
  emit('update:modelValue', text.value)
  open.value = true
  activeIndex.value = -1
  scheduleIdleClose()
}

/**
 * 选中后把焦点还给输入框（用户常常选完立刻按「开始分析」），
 * 但 focus 事件本身会把面板重新打开 —— 用一个一次性标记把它挡掉。
 */
let focusFromPick = false
function focusInput() {
  focusFromPick = true
  inputRef.value?.focus()
  focusFromPick = false
}

function onFocus() {
  if (!focusFromPick) open.value = true
}

function pick(item: string) {
  emitValue(item)
  open.value = false
  activeIndex.value = -1
  cancelIdleClose()
  focusInput()
}

function clear() {
  emitValue('')
  activeIndex.value = -1
  cancelIdleClose()
  focusInput()
  open.value = true
}

function toggle() {
  open.value = !open.value
  if (open.value) {
    activeIndex.value = -1
  } else {
    cancelIdleClose()
    inputRef.value?.blur()
  }
}

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    e.preventDefault()
    if (!open.value) {
      open.value = true
      return
    }
    if (!flat.value.length) return
    const step = e.key === 'ArrowDown' ? 1 : -1
    const len = flat.value.length
    activeIndex.value = (activeIndex.value + step + len) % len
    scrollActiveIntoView()
    scheduleIdleClose()
    return
  }
  if (e.key === 'Enter') {
    if (open.value && activeIndex.value >= 0 && flat.value[activeIndex.value]) {
      e.preventDefault()
      pick(flat.value[activeIndex.value])
    } else if (open.value) {
      open.value = false
    }
    cancelIdleClose()
    return
  }
  if (e.key === 'Escape' && open.value) {
    e.preventDefault()
    open.value = false
    cancelIdleClose()
  }
}

/** 键盘移动时保证高亮项在滚动容器内可见（jsdom 等环境没有 scrollIntoView，故用可选调用） */
async function scrollActiveIntoView() {
  await nextTick()
  document.getElementById(activeOptionId.value ?? '')?.scrollIntoView?.({ block: 'nearest' })
}

/** 焦点整体离开组件（Tab 到别处）时收起，避免面板挂在页面上没人管 */
function onFocusOut(e: FocusEvent) {
  const next = e.relatedTarget as Node | null
  if (next && rootRef.value?.contains(next)) return
  open.value = false
}

/** 统一收起出口：取消闲置计时器并收起面板 */
function closePanel() {
  cancelIdleClose()
  open.value = false
}
defineExpose({ close: closePanel })

/** 点击面板与输入框之外收起（触屏与桌面同一套逻辑） */
function onDocPointerDown(e: PointerEvent) {
  if (!open.value) return
  if (rootRef.value && !rootRef.value.contains(e.target as Node)) closePanel()
}
/**
 * QA（2026-12-29 P1-1）：部分提交按钮不抢焦点、或自动化脚本用 `el.click()` 触发提交时，
 * 不会触发 `pointerdown` / `focusout`，浮层会一直挂在表单上方长达一分钟以上。
 * 这里同时监听 document 级 `click` 与捕获阶段 `submit`，双保险收起。
 */
function onDocClick(e: MouseEvent) {
  if (!open.value) return
  if (rootRef.value && !rootRef.value.contains(e.target as Node)) closePanel()
}
function onDocSubmit() {
  if (open.value) closePanel()
}
function onViewportChange() { void updatePanelPlacement() }
onMounted(() => {
  document.addEventListener('pointerdown', onDocPointerDown)
  document.addEventListener('click', onDocClick)
  document.addEventListener('submit', onDocSubmit, true)
  window.addEventListener(CLOSE_TARGET_JOB_PICKER_EVENT, closePanel)
  window.addEventListener('resize', onViewportChange)
  window.addEventListener('scroll', onViewportChange, true)
})
onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', onDocPointerDown)
  document.removeEventListener('click', onDocClick)
  document.removeEventListener('submit', onDocSubmit, true)
  window.removeEventListener(CLOSE_TARGET_JOB_PICKER_EVENT, closePanel)
  window.removeEventListener('resize', onViewportChange)
  window.removeEventListener('scroll', onViewportChange, true)
})
</script>

<style scoped>
.tjp {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.tjp-label {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text);
}

.tjp-label-hint {
  font-size: 12px;
  font-weight: 400;
  color: var(--c-text-tertiary);
}

/* ── 输入框：与 BaseInput 同一套视觉语言（边框 / 圆角 / 聚焦品牌色） ── */
.tjp-control {
  position: relative;
  display: flex;
  align-items: center;
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  transition: border-color var(--transition-fast), box-shadow var(--transition-fast), background-color var(--transition-fast);
}

.tjp-control:focus-within,
.tjp-control.is-open {
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 3px rgba(15, 118, 110, 0.12);
}

.tjp-icon {
  position: absolute;
  left: 13px;
  color: var(--c-text-tertiary);
  pointer-events: none;
}

.tjp-input {
  width: 100%;
  min-height: 44px;
  padding: 11px 74px 11px 36px;
  font-family: var(--font-sans);
  font-size: 14px;
  color: var(--c-text);
  background: transparent;
  border: none;
  border-radius: var(--radius-md);
  outline: none;
}

.tjp-input::placeholder {
  color: var(--c-text-tertiary);
}

.tjp-icon-btn {
  position: absolute;
  top: 50%;
  transform: translateY(-50%);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  color: var(--c-text-tertiary);
  background: transparent;
  border: none;
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast);
}

.tjp-icon-btn:hover {
  color: var(--c-text);
  background: var(--c-bg-alt);
}

.tjp-clear {
  right: 34px;
}

.tjp-toggle {
  right: 6px;
}

.tjp-chevron {
  transition: transform var(--transition-fast);
}

.tjp-chevron.is-open {
  transform: rotate(180deg);
}

/* ── 下拉面板：限高 + 内滚，绝不再把页脚顶走 ── */
.tjp-panel {
  position: fixed;
  z-index: var(--z-dropdown);
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 8px;
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-xl);
  box-shadow: 0 18px 48px color-mix(in srgb, var(--wb-ink) 17%, transparent), 0 2px 8px color-mix(in srgb, var(--wb-ink) 8%, transparent);
  scrollbar-width: thin;
  scrollbar-color: var(--c-border-strong) transparent;
}

.tjp-panel-head {
  position: sticky;
  z-index: 2;
  top: -8px;
  display: flex;
  align-items: center;
  gap: 10px;
  margin: -8px -8px 7px;
  padding: 12px;
  border-bottom: 1px solid var(--c-border-light);
  border-radius: var(--radius-xl) var(--radius-xl) 0 0;
  background: var(--c-surface);
}
.tjp-panel-mark { display: grid; width: 36px; height: 36px; flex: none; place-items: center; border-radius: var(--radius-md); color: var(--brand-primary); background: var(--brand-primary-50); }
.tjp-panel-title { display: grid; min-width: 0; gap: 2px; }
.tjp-panel-title b { color: var(--c-text); font-size: 13px; font-weight: 700; }
.tjp-panel-title small { color: var(--c-text-tertiary); font-size: 11px; }
.tjp-count { flex: none; margin-left: auto; padding: 5px 8px; border-radius: var(--radius-full); color: var(--wb-hero-ink); background: var(--wb-hero); font-size: 10px; font-weight: 700;
}

.tjp-group + .tjp-group {
  margin-top: 2px;
  padding-top: 2px;
  border-top: 1px solid var(--c-border-light);
}

.tjp-group-title {
  position: sticky;
  top: -6px;
  z-index: 1;
  margin: 0;
  padding: 7px 8px 5px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.4px;
  color: var(--c-text-tertiary);
  background: var(--c-surface);
}

.tjp-option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
  min-height: 42px;
  padding: 8px 10px;
  font-family: var(--font-sans);
  font-size: 13.5px;
  text-align: left;
  color: var(--c-text);
  background: transparent;
  border: none;
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: background-color var(--transition-fast), color var(--transition-fast);
}

/* hover 与键盘高亮共用一套视觉，避免两套「当前项」同时出现 */
.tjp-option.is-active,
.tjp-option:hover {
  background: var(--c-bg-alt);
}

.tjp-option.is-selected {
  color: var(--brand-primary);
  font-weight: 600;
  background: var(--brand-primary-light);
}

.tjp-option-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tjp-check {
  flex: none;
  color: var(--brand-primary);
}

.tjp-empty {
  margin: 0;
  padding: 14px 10px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--c-text-secondary);
}

.tjp-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin: 6px 0 0;
  padding: 8px 8px 4px;
  font-size: 11.5px;
  color: var(--c-text-tertiary);
  border-top: 1px solid var(--c-border-light);
}

@media (hover: none) {
  /* 触屏没有 hover，「当前项」靠键盘/点击建立，行高抬到 48px 便于点按 */
  .tjp-option {
    min-height: 48px;
  }
}

@media (max-width: 480px) {
  .tjp-label-hint {
    display: none;
  }
  .tjp-panel {
    max-height: min(52vh, 420px);
  }
  .tjp-option {
    min-height: 48px;
  }
  .tjp-foot {
    display: none;
  }
}

/* 展开动效：只动透明度与位移，避免触发布局 */
.tjp-drop-enter-active,
.tjp-drop-leave-active {
  transition: opacity 0.14s ease, transform 0.14s ease;
}

/* QA 反馈（2026-12-12）：收起动画的 0.14s 内面板仍会拦截下方的点击
   （点「开始分析」被面板吃掉），leave 期间禁用指针事件让点击穿透 */
.tjp-drop-leave-active {
  pointer-events: none;
}

.tjp-drop-enter-from,
.tjp-drop-leave-to {
  opacity: 0;
  transform: translateY(-4px);
}

@media (prefers-reduced-motion: reduce) {
  .tjp-drop-enter-active,
  .tjp-drop-leave-active,
  .tjp-chevron {
    transition: none;
  }
}
</style>
