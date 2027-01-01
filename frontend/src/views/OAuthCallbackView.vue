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
        <BaseButton v-if="bindMode" variant="gradient" @click="router.push('/profile')">返回个人中心重新绑定</BaseButton>
        <BaseButton v-else-if="reason !== 'CANCELLED' && reason !== 'DISABLED'" variant="gradient" :loading="retrying" @click="retryGithub">
          重新尝试 GitHub 登录
        </BaseButton>
        <BaseButton :variant="reason === 'CANCELLED' || reason === 'DISABLED' ? 'gradient' : 'ghost'" @click="router.push('/login')">
          账号密码登录
        </BaseButton>
        <BaseButton variant="ghost" @click="router.push('/')">回首页</BaseButton>
      </div>
      <div v-if="state === 'error'" class="oauth-support">
        <p>仍未解决？可直接邮件联系管理员（附上报错文字）：</p>
        <a :href="supportMailHref">1181264839@qq.com · 发送反馈邮件 →</a>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import JourneyArt from '../components/JourneyArt.vue'
import { ref, computed, onMounted } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import api, { getErrMessage } from '../api'
import { setAuth } from '../auth'
import { safeRedirect } from '../utils/safeRedirect'
import { BaseButton } from '../components'

type State = 'working' | 'success' | 'error'
type ReasonKey = 'CANCELLED' | 'STATE_EXPIRED' | 'STATE_INVALID' | 'ACCOUNT_CONFLICT' | 'CODE_INVALID' | 'DISABLED' | 'UPSTREAM_ERROR' | ''

const router = useRouter()
const route = useRoute()

const state = ref<State>('working')
const title = ref('GitHub 登录中…')
const desc = ref('正在用授权码换取登录凭证，请稍候')
const reason = ref<ReasonKey>('')
const bindMode = ref(false)
const retrying = ref(false)
const oauthErrorText = ref('')

const supportMailHref = computed(() =>
  `mailto:1181264839@qq.com?subject=${encodeURIComponent('GitHub 登录异常反馈')}&body=${encodeURIComponent(`场景：${reason.value || 'unknown'}\n提示：${oauthErrorText.value}\n操作时间：${new Date().toLocaleString('zh-CN')}\n`)}`,
)

onMounted(async () => {
  const oauthState = String(route.query.state || '')
  let expectedBindState = ''
  try { expectedBindState = sessionStorage.getItem('offergo_oauth_bind_state') || '' } catch { /* ignore */ }
  bindMode.value = !!expectedBindState && !!oauthState && expectedBindState === oauthState

  // 1. 用户主动取消授权时 GitHub 回跳 error=access_denied（根本不会有 code）
  const oauthErr = String(route.query.error || '')
  if (oauthErr) {
    const isCancel = oauthErr === 'access_denied'
    reason.value = isCancel ? 'CANCELLED' : 'UPSTREAM_ERROR'
    fail(
      isCancel
        ? (bindMode.value ? '你在 GitHub 授权页取消了本次绑定，未授予任何权限，原有账号设置不变。' : '你在 GitHub 授权页取消了本次登录，未授予任何权限。')
        : `GitHub 返回授权异常（${oauthErr}）。`,
      isCancel ? (bindMode.value ? '你取消了 GitHub 账号绑定' : '你取消了 GitHub 登录') : 'GitHub 授权未完成',
    )
    return
  }

  const code = String(route.query.code || '')
  if (!code || !oauthState) {
    reason.value = 'STATE_INVALID'
    // 缺失功能 #2：直接打开回调地址是「无参数访问」，不是服务故障；
    // 提示里说明 GitHub 登录的正常入口与暂未开放时的替代方式。
    fail('这不是有效的 GitHub 登录回跳链接（正常流程应从登录页的「使用 GitHub 登录」按钮发起）。若登录页未显示该入口，说明 GitHub 登录服务暂未开放，请先使用账号密码登录。')
    return
  }
  if (bindMode.value) {
    await bindGithubCallback(code, oauthState)
  } else {
    await exchangeCode(code, oauthState)
  }
})

async function bindGithubCallback(code: string, oauthState: string) {
  try {
    await api.post('/api/auth/oauth/github/bind', { code, state: oauthState })
    try { sessionStorage.removeItem('offergo_oauth_bind_state') } catch { /* ignore */ }
    state.value = 'success'
    title.value = 'GitHub 账号绑定成功'
    desc.value = 'GitHub 已与当前账号关联，后续可直接使用 GitHub 登录，正在返回个人中心…'
    setTimeout(() => { router.push('/profile') }, 800)
  } catch (e: unknown) {
    try { sessionStorage.removeItem('offergo_oauth_bind_state') } catch { /* ignore */ }
    const respData = (e as { response?: { data?: { message?: string; data?: { reason?: string; hint?: string } } } })?.response?.data
    const r = (respData?.data?.reason || 'ACCOUNT_CONFLICT') as ReasonKey
    reason.value = r
    const detail = [getErrMessage(e, 'GitHub 绑定失败'), respData?.data?.hint].filter(Boolean).join(' ')
    fail(detail, r === 'ACCOUNT_CONFLICT' ? 'GitHub 账号已被其他平台账号绑定' : 'GitHub 绑定未完成')
  }
}

async function exchangeCode(code: string, oauthState: string) {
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
    const respData = (e as { response?: { data?: { message?: string; data?: { reason?: string; hint?: string } } } })
      ?.response?.data
    const r = (respData?.data?.reason || '') as ReasonKey
    reason.value = r
    const titles: Record<string, string> = {
      CANCELLED: '你取消了 GitHub 授权',
      STATE_EXPIRED: 'GitHub 授权已过期',
      STATE_INVALID: '授权链接无效或已使用',
      ACCOUNT_CONFLICT: 'GitHub 账号存在绑定冲突',
      CODE_INVALID: 'GitHub 授权码已失效',
      DISABLED: 'GitHub 登录暂不可用',
      UPSTREAM_ERROR: 'GitHub 服务暂时不可用',
    }
    const detail = [getErrMessage(e, 'GitHub 登录失败'), respData?.data?.hint].filter(Boolean).join(' ')
    fail(detail, r ? titles[r] || 'GitHub 登录未完成' : 'GitHub 登录未完成')
  }
}

async function retryGithub() {
  if (retrying.value) return
  retrying.value = true
  try {
    const data = (await api.get('/api/auth/oauth/github/url')) as unknown as { authorizeUrl?: string }
    if (data?.authorizeUrl) {
      const redirect = String(route.query.redirect || '')
      window.location.href = redirect ? `${data.authorizeUrl}&redirect=${encodeURIComponent(redirect)}` : data.authorizeUrl
      return
    }
    router.push('/login')
  } catch {
    ElMessage.error('暂时无法获取 GitHub 授权地址，请稍后重试或改用账号密码登录')
    retrying.value = false
  }
}

function fail(message: string, customTitle?: string) {
  oauthErrorText.value = message
  state.value = 'error'
  title.value = customTitle || (reason.value === 'CANCELLED'
    ? (bindMode.value ? '你取消了 GitHub 账号绑定' : '你取消了 GitHub 登录')
    : (bindMode.value ? 'GitHub 绑定未完成' : 'GitHub 登录未完成'))
  desc.value = message
  if (reason.value !== 'CANCELLED') ElMessage.error(message)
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
  flex-wrap: wrap;
}

.oauth-support {
  margin-top: 22px;
  padding-top: 16px;
  border-top: 1px solid var(--c-border-light);
  font-size: 12px;
  color: var(--c-text-tertiary);
  line-height: 1.7;
}
.oauth-support p { margin: 0 0 4px; }
.oauth-support a { color: var(--brand-primary); text-decoration: none; }
</style>
