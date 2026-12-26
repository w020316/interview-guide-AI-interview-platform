<template>
  <div class="oauth-page">
    <div class="oauth-card">
        <JourneyArt scene="plan" />
      <div class="oauth-icon" :class="state" aria-hidden="true">
        <!-- GitHub octicon mark -->
        <svg v-if="state !== 'error'" width="30" height="30" viewBox="0 0 16 16" fill="currentColor">
          <path d="M8 0C3.58 0 0 3.58 0 8c0 3.54 2.29 6.53 5.47 7.59.4.07.55-.17.55-.38 0-.19-.01-.82-.01-1.49-2.01.37-2.53-.49-2.69-.94-.09-.23-.48-.94-.82-1.13-.28-.15-.68-.52-.01-.53.63-.01 1.08.58 1.23.82.72 1.21 1.87.87 2.33.66.07-.52.28-.87.51-1.07-1.78-.2-3.64-.89-3.64-3.95 0-.87.31-1.59.82-2.15-.08-.2-.36-1.02.08-2.12 0 0 .67-.21 2.2.82.64-.18 1.32-.27 2-.27s1.36.09 2 .27c1.53-1.04 2.2-.82 2.2-.82.44 1.1.16 1.92.08 2.12.51.56.82 1.27.82 2.15 0 3.07-1.87 3.75-3.65 3.95.29.25.54.73.54 1.48 0 1.07-.01 1.93-.01 2.2 0 .21.15.46.55.38A8.01 8.01 0 0 0 16 8c0-4.42-3.58-8-8-8z"/>
        </svg>
        <svg v-else width="30" height="30" viewBox="0 0 24 24" fill="none">
          <path d="M12 9v4 M12 17h.01 M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"
            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
      </div>

      <h1>{{ title }}</h1>
      <p class="oauth-desc">{{ desc }}</p>

      <div v-if="state === 'error'" class="oauth-actions">
        <BaseButton variant="gradient" @click="router.push('/login')">返回登录</BaseButton>
        <BaseButton variant="ghost" @click="router.push('/')">回首页</BaseButton>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import JourneyArt from '../components/JourneyArt.vue'
import { ref, onMounted } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import api, { getErrMessage } from '../api'
import { setAuth } from '../auth'
import { safeRedirect } from '../utils/safeRedirect'
import { BaseButton } from '../components'

/**
 * GitHub OAuth 回调页（v1.105.x，缺失功能清单 #3）。
 *
 * <p>GitHub 授权完成后回跳 {@code /oauth/github?code=...&state=...}；
 * 本页把 code+state 交给后端换平台 JWT（后端校验 state 一次性 + 10 分钟 TTL），
 * 成功后 setAuth 并按 redirect 参数回原页面。
 */
const router = useRouter()
const route = useRoute()

type State = 'working' | 'success' | 'error'
const state = ref<State>('working')
const title = ref('GitHub 登录中…')
const desc = ref('正在用授权码换取登录凭证，请稍候')

onMounted(async () => {
  const code = String(route.query.code || '')
  const oauthState = String(route.query.state || '')
  if (!code || !oauthState) {
    fail('链接缺少授权参数，请从登录页重新发起 GitHub 登录')
    return
  }
  try {
    const data = (await api.post('/api/auth/oauth/github', { code, state: oauthState })) as unknown as {
      token?: string
      username?: string
    }
    if (!data?.token) {
      fail('登录响应缺少凭证，请重试')
      return
    }
    setAuth(data.token, data.username || '')
    state.value = 'success'
    title.value = '登录成功'
    desc.value = `欢迎，${data.username || 'GitHub 用户'}！正在进入平台…`
    setTimeout(() => {
      router.push(safeRedirect(String(route.query.redirect || ''), window.location.origin))
    }, 600)
  } catch (e: unknown) {
    fail(getErrMessage(e, 'GitHub 登录失败，请重试'))
  }
})

function fail(message: string) {
  state.value = 'error'
  title.value = 'GitHub 登录失败'
  desc.value = message
  ElMessage.error(message)
}
</script>

<style scoped>
.oauth-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  background: var(--c-bg);
}

.oauth-card {
  width: 100%;
  max-width: 400px;
  text-align: center;
  padding: 40px 32px;
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-md);
}

.oauth-icon {
  width: 56px;
  height: 56px;
  margin: 0 auto 16px;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  color: var(--c-text);
  background: var(--c-bg-alt);
}

.oauth-icon.error {
  color: var(--c-danger);
  background: var(--c-danger-light);
}

.oauth-icon.success {
  color: var(--c-success);
  background: rgba(16, 185, 129, 0.1);
}

h1 {
  font-size: 20px;
  font-weight: 700;
  color: var(--c-text);
  margin: 0 0 8px;
}

.oauth-desc {
  font-size: 14px;
  color: var(--c-text-secondary);
  margin: 0 0 24px;
  line-height: 1.6;
  word-break: break-all;
}

.oauth-actions {
  display: flex;
  gap: 10px;
  justify-content: center;
}
</style>
