<template>
  <el-dialog
    :model-value="visible"
    title="导出 PDF 文件"
    width="min(520px, 92vw)"
    :close-on-click-modal="true"
    align-center
    class="resume-pdf-dialog"
    @update:model-value="(v: boolean) => emit('update:visible', v)"
  >
    <div class="rpdf-body">
      <p class="rpdf-intro">
        由服务端直接生成<strong>带文字层的 PDF</strong>（中文字体已内嵌），招聘系统可以正常读取。
        版式为单栏 ATS 友好排版，章节顺序沿用当前模板；需要与预览完全一致的分栏版式时，请用「打印 / 另存为 PDF」。
      </p>

      <div class="rpdf-grid">
        <label class="rpdf-field">
          <span>纸张</span>
          <select v-model="form.pageSize" class="rpdf-select" aria-label="纸张大小">
            <option v-for="v in PAGE_SIZES" :key="v" :value="v">{{ RESUME_PDF_OPTION_LABELS.pageSize[v] }}</option>
          </select>
        </label>
        <label class="rpdf-field">
          <span>页边距</span>
          <select v-model="form.margin" class="rpdf-select" aria-label="页边距">
            <option v-for="v in MARGINS" :key="v" :value="v">{{ RESUME_PDF_OPTION_LABELS.margin[v] }}</option>
          </select>
        </label>
        <label class="rpdf-field">
          <span>字号</span>
          <select v-model="form.fontScale" class="rpdf-select" aria-label="字号">
            <option v-for="v in FONT_SCALES" :key="v" :value="v">{{ RESUME_PDF_OPTION_LABELS.fontScale[v] }}</option>
          </select>
        </label>
      </div>

      <!-- v2.3.0（Q20/C07）：空简历时在弹窗内常驻说明并禁用「生成并下载」，不再只靠顶部一闪而过的 toast -->
      <div v-if="empty" class="rpdf-empty" role="alert" data-pdf-empty-hint>
        <b>简历还是空的：</b>请先填写姓名、经历等内容再导出。关闭本弹窗，在左侧表单补充内容后再回来即可；现有已填写内容不会丢失。
      </div>

      <p class="rpdf-note">
        分页规则：内容超出页面会自动续页，多页时页脚显示页码；emoji 或字库未收录的生僻字会以 ? 代替。
      </p>
    </div>

    <template #footer>
      <div class="rpdf-footer">
        <BaseButton variant="ghost" size="sm" :disabled="busy" @click="emit('update:visible', false)">取消</BaseButton>
        <BaseButton variant="primary" size="sm" :disabled="busy || empty" @click="emit('confirm', { ...form })">
          {{ busy ? '正在生成…' : '生成并下载' }}
        </BaseButton>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
/**
 * 服务端导出 PDF 选项弹窗（v2.2.8，M03）。
 *
 * 只负责收集「纸张 / 页边距 / 字号」并向上 emit confirm，网络调用与下载由父视图完成，
 * 这样弹窗可以独立单测，也便于父视图统一处理空简历提示与成功/失败消息。
 */
import { reactive, watch } from 'vue'
import BaseButton from './BaseButton.vue'
import {
  DEFAULT_RESUME_PDF_OPTIONS,
  RESUME_PDF_OPTION_LABELS,
  type PdfFontScale,
  type PdfMargin,
  type PdfPageSize,
  type ResumePdfOptions,
} from '../utils/resumePdfExport'

const props = withDefaults(defineProps<{ visible: boolean; busy?: boolean; empty?: boolean }>(), {
  busy: false,
  // v2.3.0（Q20/C07）：空简历时禁用导出并在弹窗内给出内联引导
  empty: false,
})
const emit = defineEmits<{
  'update:visible': [boolean]
  confirm: [ResumePdfOptions]
}>()

const PAGE_SIZES: PdfPageSize[] = ['A4', 'LETTER']
const MARGINS: PdfMargin[] = ['normal', 'compact', 'wide']
const FONT_SCALES: PdfFontScale[] = ['normal', 'small', 'large']

const form = reactive<ResumePdfOptions>({ ...DEFAULT_RESUME_PDF_OPTIONS })

// 每次打开都回到默认选项：避免上一次的特殊设置（如大字版）悄悄被复用
watch(
  () => props.visible,
  (visible) => {
    if (visible) Object.assign(form, DEFAULT_RESUME_PDF_OPTIONS)
  },
)
</script>

<style scoped>
.rpdf-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.rpdf-intro {
  margin: 0;
  font-size: 13px;
  line-height: 1.7;
  color: var(--c-text-secondary);
}

.rpdf-intro strong {
  color: var(--c-text);
}

.rpdf-grid {
  display: grid;
  grid-template-columns: 1fr;
  gap: 10px;
}

.rpdf-field {
  display: flex;
  flex-direction: column;
  gap: 5px;
  font-size: 13px;
  color: var(--c-text-secondary);
}

.rpdf-select {
  width: 100%;
  min-height: 38px;
  padding: 6px 10px;
  font-family: var(--font-sans);
  font-size: 13px;
  color: var(--c-text);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
}

.rpdf-select:focus-visible {
  outline: 2px solid var(--brand-primary);
  outline-offset: 1px;
}

.rpdf-note {
  margin: 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--c-text-tertiary);
}

.rpdf-footer {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}

.rpdf-empty {
  padding: 8px 10px;
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--c-warning);
  background: var(--c-warning-light);
  border: 1px solid var(--c-warning-border);
  border-radius: var(--radius-sm);
}
</style>
