<template>
  <div class="legal-page">
    <article class="legal-card" :aria-label="doc?.title">
      <!-- 文档头：标题 + 版本徽标（版本号与生效日期在此留痕，回应「协议无版本留痕」） -->
      <header class="legal-hero">
        <span class="legal-icon" aria-hidden="true" v-html="ICONS[doc?.icon || 'doc']"></span>
        <div class="legal-hero-text">
          <h1 class="legal-title">{{ doc?.title || '文档未找到' }}</h1>
          <p v-if="doc?.meta" class="legal-meta">{{ doc.meta }}</p>
        </div>
      </header>

      <p v-if="doc?.intro" class="legal-intro">{{ doc.intro }}</p>

      <div v-if="doc?.sections" class="legal-body" role="document" tabindex="0">
        <section v-for="sec in doc.sections" :key="sec.heading" class="legal-section">
          <h2 class="legal-heading"><span class="legal-bar" aria-hidden="true"></span>{{ sec.heading }}</h2>
          <p v-for="(para, i) in sec.paras" :key="i" class="legal-para">
            <template v-for="(seg, j) in para" :key="j">
              <a v-if="isLink(seg)" :href="seg.href" target="_blank" rel="noopener noreferrer">{{ seg.text }}</a>
              <template v-else>{{ seg }}</template>
            </template>
          </p>
        </section>
      </div>

      <footer class="legal-foot">
        <p>本页面为协议的独立留档版本，内容与页脚弹窗完全一致（同一数据源）。历史变更以版本号为准。</p>
        <div class="legal-links">
          <button type="button" class="legal-link-btn" @click="openLegalDialog('terms')">用户协议（弹窗）</button>
          <button type="button" class="legal-link-btn" @click="openLegalDialog('privacy')">隐私政策（弹窗）</button>
          <button type="button" class="legal-link-btn" @click="router.push('/login')">返回登录</button>
        </div>
      </footer>
    </article>
  </div>
</template>

<script setup lang="ts">
/**
 * 协议独立页面（v2.2.4，体验测试 2027-01-01 · 缺失功能 #5）。
 *
 * <p><b>要解决的问题</b>：《用户协议》《隐私政策》此前只能以页脚弹窗出现——
 * 没有独立路由、无法直链分享、弹窗关掉就找不到留档。现在 /terms 与 /privacy
 * 两个公开路由渲染与弹窗同一份内容（utils/legalDocs.ts 单源），版本号与生效日期
 * 在页头明示，支持外部直接引用（如注册引导、客服回复）。
 */
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { LEGAL_DOCS, type LegalDocType, type Seg } from '../utils/legalDocs'
import { openLegalDialog } from '../utils/legalDialog'

const route = useRoute()
const router = useRouter()

const doc = computed(() => LEGAL_DOCS[(route.params.type as LegalDocType) || 'terms'])

function isLink(seg: Seg): seg is { href: string; text: string } {
  return typeof seg === 'object' && seg !== null && 'href' in seg
}

const ICONS: Record<string, string> = {
  doc: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><path d="M14 2v6h6"/><path d="M9 13h6M9 17h4"/></svg>',
  shield: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/><path d="m9 12 2 2 4-4"/></svg>',
  faq: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><path d="M9.1 9a3 3 0 0 1 5.8 1c0 2-3 3-3 3"/><path d="M12 17h.01"/></svg>',
  info: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><path d="M12 16v-5"/><path d="M12 8h.01"/></svg>',
}
</script>

<style scoped>
.legal-page {
  max-width: 900px;
  margin: 0 auto;
  padding: 32px 20px 64px;
}

.legal-card {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-sm);
  padding: 28px;
}

.legal-hero {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 16px 18px;
  border-radius: var(--radius-lg);
  background: var(--brand-primary-50);
  border: 1px solid var(--brand-primary-200);
}

.legal-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 42px;
  height: 42px;
  flex-shrink: 0;
  border-radius: var(--radius-md);
  background: var(--brand-primary);
  color: var(--c-on-primary);
}

.legal-title {
  margin: 0;
  font-family: var(--font-title);
  font-size: 20px;
  font-weight: 700;
  color: var(--c-text);
}

.legal-meta {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--c-text-tertiary);
}

.legal-intro {
  margin: 16px 0 0;
  font-size: 13px;
  line-height: 1.7;
  color: var(--c-text-secondary);
}

.legal-body { margin-top: 8px; }

.legal-heading {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 18px 0 8px;
  font-size: 15px;
  font-weight: 600;
  color: var(--c-text);
}

.legal-bar {
  width: 4px;
  height: 14px;
  flex-shrink: 0;
  border-radius: var(--radius-sm);
  background: var(--brand-primary);
}

.legal-para {
  margin: 0 0 8px;
  font-size: 13px;
  line-height: 1.8;
  color: var(--c-text-secondary);
}

.legal-para a {
  color: var(--brand-primary);
  text-decoration: none;
  border-bottom: 1px dashed var(--brand-primary);
  word-break: break-all;
}

.legal-para a:hover { border-bottom-style: solid; }

.legal-foot {
  margin-top: 24px;
  padding-top: 16px;
  border-top: 1px solid var(--c-border-light);
  font-size: 12px;
  color: var(--c-text-tertiary);
  line-height: 1.7;
}

.legal-links {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 10px;
}

.legal-link-btn {
  min-height: 36px;
  padding: 6px 14px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: var(--c-surface);
  font-size: 13px;
  color: var(--brand-primary);
  cursor: pointer;
}

.legal-link-btn:hover { border-color: var(--brand-primary); }

@media (max-width: 640px) {
  .legal-card { padding: 18px; }
  .legal-hero { padding: 12px; }
}
</style>
