<template>
  <div class="not-found">
    <div class="nf-content">
        <JourneyArt scene="compass" />
      <h1 class="nf-title">
        <span class="text-gradient-static">404</span>
      </h1>
      <h2 class="nf-subtitle">页面未找到</h2>
      <p class="nf-desc">你访问的页面不存在或已被移除</p>
      <!-- P2-24：404 不只给出口，还提供「你要找的是不是…」的直接搜索入口 -->
      <form class="nf-search" @submit.prevent="goSearch">
        <input v-model="keyword" type="search" placeholder="搜索岗位，例如：Java 后端" aria-label="搜索岗位" />
        <BaseButton variant="ghost" @click="goSearch">搜索岗位</BaseButton>
      </form>
      <div class="nf-actions">
        <BaseButton variant="gradient" @click="router.push('/')">
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none">
            <path d="M3 9l9-7 9 7v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z M9 22V12h6v10"
              stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
          返回首页
        </BaseButton>
        <BaseButton variant="ghost" @click="goBack">返回上一页</BaseButton>
      </div>
      <div class="nf-quick-links">
        <router-link to="/resume">简历分析</router-link>
        <router-link to="/interview">模拟面试</router-link>
        <router-link to="/jobs">招聘广场</router-link>
        <router-link to="/applications">投递看板</router-link>
      </div>
      <p class="nf-help">链接可能已失效或输入有误。如果认为这是故障，欢迎直达反馈：
        <a :href="feedbackMailHref">邮件反馈问题 →</a>
        <span class="nf-sep">·</span>
        <button type="button" class="nf-link-btn" @click="openFeedbackDialog">站内意见反馈（免登录可提交）</button>
      </p>
    </div>
  </div>
</template>

<script setup lang="ts">
import JourneyArt from '../components/JourneyArt.vue'
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { BaseButton } from '../components'
import { openFeedbackDialog } from '../utils/feedbackDialog'

// v2.3.0（C09）：客户端路由进入 404 时同样标记 noindex（服务端 404.html 已内联该 meta）
let injectedNoindex: HTMLMetaElement | null = null
let prevRobots: string | null = null
onMounted(() => {
  try {
    const existing = document.querySelector<HTMLMetaElement>('meta[name="robots"]')
    if (existing) {
      prevRobots = existing.content
      existing.content = 'noindex, follow'
    } else {
      injectedNoindex = document.createElement('meta')
      injectedNoindex.name = 'robots'
      injectedNoindex.content = 'noindex, follow'
      document.head.appendChild(injectedNoindex)
    }
  } catch { /* ignore */ }
})
onUnmounted(() => {
  try {
    if (injectedNoindex) { injectedNoindex.remove(); injectedNoindex = null }
    else if (prevRobots != null) {
      const existing = document.querySelector<HTMLMetaElement>('meta[name="robots"]')
      if (existing) existing.content = prevRobots
    }
  } catch { /* ignore */ }
})

const router = useRouter()
const route = useRoute()
const keyword = ref('')
const feedbackMailHref = computed(() =>
  `mailto:1181264839@qq.com?subject=${encodeURIComponent('404 页面失效反馈')}&body=${encodeURIComponent(`访问路径：${route.fullPath}\n`)}`,
)

/** 带上搜索词跳到招聘广场（JobsView 会读取 ?q= 并直接查询） */
function goSearch() {
  const q = keyword.value.trim()
  router.push(q ? { path: '/jobs', query: { q } } : '/jobs')
}

function goBack() {
  if (window.history.length > 1) {
    router.back()
  } else {
    router.push('/')
  }
}
</script>

<style scoped>
.nf-link-btn { background:none; border:none; padding:0; font:inherit; color:var(--brand-primary); text-decoration:underline; cursor:pointer; }

.not-found {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 60vh;
  padding: 48px 24px;
}

.nf-content {
  text-align: center;
  max-width: 480px;
}

.nf-emoji {
  font-size: 72px;
  margin-bottom: 24px;
  animation: float 4s ease-in-out infinite;
}

@keyframes float {
  0%, 100% { transform: translateY(0); }
  50% { transform: translateY(-12px); }
}

.nf-title {
  font-size: 96px;
  font-weight: 900;
  line-height: 1;
  margin: 0 0 8px;
  letter-spacing: -3px;
}

/* v4：404 作为大号数值展示，用等宽 + 琥珀金突出 */
.nf-title .text-gradient-static {
  font-family: var(--font-mono);
  color: var(--c-accent);
}

.nf-subtitle {
  font-size: 24px;
  font-weight: 700;
  color: var(--c-text);
  margin: 0 0 12px;
}

.nf-desc {
  font-size: 15px;
  color: var(--c-text-secondary);
  margin: 0 0 32px;
  line-height: 1.6;
}

.nf-actions {
  display: flex;
  gap: 12px;
  justify-content: center;
  flex-wrap: wrap;
}

.nf-search {
  display: flex;
  gap: 8px;
  margin: 0 0 16px;
}

/* 快捷入口使用可换行胶囊，所有设备的命中区统一为 48px。 */
.nf-quick-links {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 12px;
  justify-content: center;
  margin: 8px 0 0;
}
.nf-quick-links a {
  display: inline-flex;
  align-items: center;
  min-height: 48px;
  padding: 0 14px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  color: var(--c-text-secondary);
  font-size: 14px;
  text-decoration: none;
  transition: border-color var(--transition-fast), color var(--transition-fast);
}
.nf-quick-links a:hover {
  border-color: var(--brand-primary-200);
  color: var(--brand-primary);
}
.nf-search input {
  flex: 1;
  min-width: 0;
  padding: 9px 12px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: var(--c-bg-alt);
  color: var(--c-text);
  font-size: 14px;
}
.nf-help {
  margin: 22px 0 0;
  font-size: 13px;
  color: var(--c-text-tertiary);
  line-height: 1.8;
}
.nf-help a { color: var(--brand-primary); text-decoration: none; }
.nf-sep { margin: 0 6px; }
.nf-search input:focus {
  outline: none;
  border-color: var(--brand-primary);
}

@media (max-width: 480px) {
  .nf-title {
    font-size: 72px;
  }
}
</style>
