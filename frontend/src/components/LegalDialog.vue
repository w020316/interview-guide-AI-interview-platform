<template>
  <el-dialog
    :model-value="visible"
    title=""
    width="660px"
    class="legal-doc-dialog"
    :show-close="true"
    :close-on-click-modal="true"
    :close-on-press-escape="true"
    align-center
    @update:model-value="(v: boolean) => emit('update:visible', v)"
  >
    <article class="ld" :aria-label="doc.title">
      <!-- 文档头：图标 + 标题 + 版本徽标 -->
      <header class="ld-hero">
        <span class="ld-icon" aria-hidden="true" v-html="ICONS[doc.icon]"></span>
        <div class="ld-hero-text">
          <h2 class="ld-title">{{ doc.title }}</h2>
          <p v-if="doc.meta" class="ld-meta">{{ doc.meta }}</p>
        </div>
      </header>

      <p v-if="doc.intro" class="ld-intro">{{ doc.intro }}</p>

      <!-- 条款正文 -->
      <div v-if="doc.sections" class="ld-body" role="document" tabindex="0">
        <section v-for="sec in doc.sections" :key="sec.heading" class="ld-section">
          <h3 class="ld-heading"><span class="ld-bar" aria-hidden="true"></span>{{ sec.heading }}</h3>
          <p v-for="(para, i) in sec.paras" :key="i" class="ld-para">
            <template v-for="(seg, j) in para" :key="j">
              <a v-if="isLink(seg)" :href="seg.href" target="_blank" rel="noopener noreferrer">{{ seg.text }}</a>
              <template v-else>{{ seg }}</template>
            </template>
          </p>
        </section>
      </div>

      <!-- FAQ 问答卡片 -->
      <div v-else-if="doc.qa" class="ld-body" role="document" tabindex="0">
        <section v-for="(item, i) in doc.qa" :key="i" class="ld-qa">
          <h3 class="ld-q">
            <span class="ld-q-badge" aria-hidden="true">{{ i + 1 }}</span>
            {{ item.q }}
          </h3>
          <p v-for="(para, k) in item.a" :key="k" class="ld-para ld-para-answer">
            <template v-for="(seg, j) in para" :key="j">
              <a v-if="isLink(seg)" :href="seg.href" target="_blank" rel="noopener noreferrer">{{ seg.text }}</a>
              <template v-else>{{ seg }}</template>
            </template>
          </p>
        </section>
      </div>

      <!-- 关于我们 -->
      <div v-else class="ld-body" role="document" tabindex="0">
        <p class="ld-para">{{ aboutText }}</p>
        <div class="ld-chips" aria-label="平台核心能力">
          <span v-for="f in FEATURES" :key="f" class="ld-chip">{{ f }}</span>
        </div>
        <div class="ld-contact">
          <span class="ld-contact-label">联系我们</span>
          <a class="ld-contact-mail" href="mailto:1181264839@qq.com">1181264839@qq.com</a>
        </div>
      </div>
    </article>

    <template #footer>
      <div class="ld-footer">
        <span class="ld-hint">按 <kbd>Esc</kbd> 或点击遮罩可随时关闭<span v-if="type === 'terms' || type === 'privacy'"> · <router-link :to="`/legal/${type}`" class="ld-page-link" @click="emit('update:visible', false)">查看独立页面</router-link></span></span>
        <button type="button" class="ld-btn" @click="emit('update:visible', false)">我知道了</button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import {
  LEGAL_DOCS as DOCS,
  LEGAL_ABOUT_TEXT as ABOUT_TEXT,
  LEGAL_FEATURES as FEATURES,
  type LegalDocType,
  type Seg,
  type LegalDoc,
} from '../utils/legalDocs'

// 类型转发：历史代码从本组件导入 LegalDocType，现单源在 utils/legalDocs.ts
export type { LegalDocType }

const props = defineProps<{ visible: boolean; type: LegalDocType }>()
const emit = defineEmits<{ 'update:visible': [boolean] }>()

function isLink(seg: Seg): seg is { href: string; text: string } {
  return typeof seg === 'object' && seg !== null && 'href' in seg
}

const aboutText = ABOUT_TEXT
const doc = computed<LegalDoc>(() => DOCS[props.type])

const ICONS: Record<LegalDoc['icon'], string> = {
  doc: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><path d="M14 2v6h6"/><path d="M9 13h6M9 17h4"/></svg>',
  shield: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/><path d="m9 12 2 2 4-4"/></svg>',
  faq: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><path d="M9.1 9a3 3 0 0 1 5.8 1c0 2-3 3-3 3"/><path d="M12 17h.01"/></svg>',
  info: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><path d="M12 16v-5"/><path d="M12 8h.01"/></svg>',
}
</script>

<style scoped>
.ld { display: flex; flex-direction: column; gap: 12px; }

/* 文档头 */
.ld-hero {
  display: flex; align-items: center; gap: 14px;
  padding: 16px 18px;
  border-radius: var(--radius-lg);
  background: var(--brand-primary-50);
  border: 1px solid var(--brand-primary-200);
}
.ld-icon {
  display: inline-flex; align-items: center; justify-content: center;
  width: 42px; height: 42px; flex-shrink: 0;
  border-radius: var(--radius-md);
  background: var(--brand-primary);
  color: var(--c-on-primary);
}
.ld-title { margin: 0; font-family: var(--font-title); font-size: 18px; font-weight: 700; color: var(--c-text); line-height: 1.3; }
.ld-meta { margin: 4px 0 0; font-size: 12px; color: var(--c-text-tertiary); }

.ld-intro { margin: 0; font-size: 13px; line-height: 1.7; color: var(--c-text-secondary); }

/* 正文滚动区 */
.ld-body {
  max-height: 52vh;
  overflow-y: auto;
  padding-right: 6px;
  scrollbar-width: thin;
}

/* 条款分节 */
.ld-section { margin-bottom: 4px; }
.ld-section:last-child { margin-bottom: 0; }
.ld-heading {
  display: flex; align-items: center; gap: 8px;
  margin: 14px 0 6px;
  font-size: 14px; font-weight: 600; color: var(--c-text);
}
.ld-heading:first-child { margin-top: 0; }
.ld-bar { width: 4px; height: 14px; flex-shrink: 0; border-radius: var(--radius-sm); background: var(--brand-primary); }
.ld-para { margin: 0 0 6px; font-size: 13px; line-height: 1.8; color: var(--c-text-secondary); }
.ld-para a { color: var(--brand-primary); text-decoration: none; border-bottom: 1px dashed var(--brand-primary); word-break: break-all; }
.ld-para a:hover { border-bottom-style: solid; }

/* FAQ 问答卡片 */
.ld-qa {
  padding: 12px 14px;
  margin-bottom: 10px;
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-md);
  background: var(--c-surface);
}
.ld-qa:last-child { margin-bottom: 0; }
.ld-q {
  display: flex; align-items: center; gap: 10px;
  margin: 0 0 8px;
  font-size: 14px; font-weight: 600; color: var(--c-text); line-height: 1.4;
}
.ld-q-badge {
  display: inline-flex; align-items: center; justify-content: center;
  min-width: 22px; height: 22px; flex-shrink: 0;
  border-radius: var(--radius-sm);
  background: var(--brand-primary-50);
  color: var(--brand-primary);
  font-family: var(--font-mono); font-size: 12px; font-weight: 700;
}
.ld-para-answer { margin: 0; font-size: 13px; color: var(--c-text-secondary); }

/* 关于我们 */
.ld-chips { display: flex; flex-wrap: wrap; gap: 8px; margin: 4px 0 0; }
.ld-chip {
  padding: 4px 12px;
  border-radius: var(--radius-full);
  border: 1px solid var(--c-border);
  background: var(--c-surface);
  font-size: 12px; color: var(--c-text-secondary);
}
.ld-contact {
  display: flex; align-items: center; gap: 10px;
  margin-top: 14px; padding: 12px 14px;
  border-radius: var(--radius-md);
  background: var(--c-bg-alt);
}
.ld-contact-label { font-size: 13px; color: var(--c-text-tertiary); }
.ld-contact-mail { font-size: 13px; font-weight: 600; color: var(--brand-primary); text-decoration: none; }
.ld-contact-mail:hover { text-decoration: underline; }

/* 底部操作区 */
.ld-footer { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.ld-hint { font-size: 12px; color: var(--c-text-tertiary); }
.ld-page-link { color: var(--brand-primary); text-decoration: underline; text-underline-offset: 2px; }
.ld-hint kbd {
  padding: 1px 6px;
  border: 1px solid var(--c-border);
  border-bottom-width: 2px;
  border-radius: var(--radius-sm);
  background: var(--c-bg-alt);
  font-family: var(--font-mono); font-size: 11px;
  color: var(--c-text-secondary);
}
.ld-btn {
  min-height: 40px; padding: 8px 26px; flex-shrink: 0;
  font-family: var(--font-sans); font-size: 14px; font-weight: 600;
  color: var(--c-on-primary); background: var(--brand-primary);
  border: none; border-radius: var(--radius-md); cursor: pointer;
  transition: background-color var(--transition-fast), transform var(--transition-fast);
}
.ld-btn:hover { background: var(--brand-primary-hover); }
.ld-btn:active { transform: scale(0.98); }
.ld-btn:focus-visible { outline: 2px solid var(--brand-primary); outline-offset: 2px; }

@media (max-width: 640px) {
  .ld-hero { padding: 14px; gap: 12px; }
  .ld-icon { width: 38px; height: 38px; }
  .ld-title { font-size: 16px; }
  .ld-body { max-height: 50vh; }
  .ld-footer { flex-direction: column-reverse; align-items: stretch; }
  .ld-btn { width: 100%; }
  .ld-hint { text-align: center; }
}
</style>

<style>
/* el-dialog 挂载层样式（scoped 够不到）：与 ChangelogDialog 同一套壳 */
.legal-doc-dialog { max-width: calc(100vw - 32px); }
.legal-doc-dialog .el-dialog__header { padding: 10px 14px 0; margin: 0; }
.legal-doc-dialog .el-dialog__body { padding: 10px 24px 6px; }
.legal-doc-dialog .el-dialog__footer { padding: 8px 24px 18px; border-top: 1px solid var(--c-border-light); }
@media (max-width: 640px) {
  .legal-doc-dialog .el-dialog__body { padding: 8px 16px 4px; }
  .legal-doc-dialog .el-dialog__footer { padding: 8px 16px 14px; }
}
</style>
