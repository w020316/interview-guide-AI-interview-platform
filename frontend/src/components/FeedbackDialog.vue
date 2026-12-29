<template>
  <el-dialog
    :model-value="visible"
    title="意见反馈"
    width="560px"
    class="feedback-dialog"
    :close-on-click-modal="false"
    align-center
    data-feedback-dialog
    @update:model-value="(v: boolean) => emit('update:visible', v)"
  >
    <div class="fb-wrap">
      <p class="fb-lead">
        模板：{{ isLoggedIn ? '已登录，提交后可在「个人中心 → 意见反馈」查看处理状态与官方回复。' : '游客可直接免登录提交，无需注册账号；也可附上联系方式方便我们回访。' }}
      </p>

      <div v-if="submitted" class="fb-success" role="status">
        <b>反馈已提交，感谢帮助我们改进！</b>
        <p>{{ isLoggedIn ? '管理员处理后会更新状态并回复，你可以前往个人中心查看进度。' : '本次以游客身份提交（每 IP 每小时最多 3 次），请保留邮件联系方式以便回访。' }}</p>
        <div class="fb-actions">
          <BaseButton v-if="isLoggedIn" variant="gradient" size="sm" @click="goProfileFeedback">查看我的反馈进度</BaseButton>
          <BaseButton variant="ghost" size="sm" @click="resetAndClose">完成</BaseButton>
        </div>
      </div>

      <form v-else class="fb-form" @submit.prevent="submit">
        <div class="fb-type-row" role="group" aria-label="反馈类型">
          <button v-for="t in FEEDBACK_TYPES" :key="t.v" type="button"
            class="filter-chip" :class="{ active: form.type === t.v }" @click="form.type = t.v">
            {{ t.l }}
          </button>
        </div>
        <label class="fb-field">
          <span>反馈内容（10–2000 字）</span>
          <BaseTextarea v-model="form.content" block :rows="5" :maxlength="2000"
            placeholder="遇到的问题 / 期望的功能 / 任何建议（请勿填写密码等敏感信息）" />
        </label>
        <label class="fb-field">
          <span>联系方式（可选）</span>
          <BaseInput v-model="form.contact" block :maxlength="128" placeholder="邮箱 / 微信号，方便回访" />
        </label>
        <p class="fb-page">来源页面：<code>{{ currentPage }}</code>（自动随反馈附上）</p>
        <p v-if="errorMsg" class="fb-error" role="alert">{{ errorMsg }}</p>
        <div class="fb-actions">
          <BaseButton variant="gradient" type="submit" :loading="submitting" :disabled="submitting">
            {{ submitting ? '提交中…' : '提交反馈' }}
          </BaseButton>
          <BaseButton variant="ghost" type="button" :disabled="submitting" @click="emit('update:visible', false)">取消</BaseButton>
        </div>
      </form>
    </div>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import BaseButton from './BaseButton.vue'
import BaseInput from './BaseInput.vue'
import BaseTextarea from './BaseTextarea.vue'
import api from '../api'
import { authState } from '../auth'

defineProps<{ visible: boolean }>()
const emit = defineEmits<{ 'update:visible': [boolean] }>()

const route = useRoute()
const router = useRouter()
const isLoggedIn = computed(() => !!authState.token)
const currentPage = computed(() => route?.fullPath || window.location.pathname)

const FEEDBACK_TYPES = [
  { v: 'BUG', l: '问题反馈' },
  { v: 'IMPROVEMENT', l: '功能建议' },
  { v: 'OTHER', l: '其它' },
]

const form = reactive({ type: 'BUG', content: '', contact: '' })
const submitting = ref(false)
const submitted = ref(false)
const errorMsg = ref('')

function resetAndClose() {
  form.content = ''
  form.contact = ''
  errorMsg.value = ''
  submitted.value = false
  emit('update:visible', false)
}

async function submit() {
  const content = form.content.trim()
  if (content.length < 10) {
    errorMsg.value = '请至少填写 10 个字的问题描述，方便我们定位'
    return
  }
  errorMsg.value = ''
  submitting.value = true
  try {
    const contact = form.contact.trim()
    if (isLoggedIn.value) {
      await api.post('/api/feedback', { type: form.type, content, contact })
    } else {
      await api.post('/api/feedback/public', {
        type: form.type, content, contact, page: currentPage.value,
      })
    }
    submitted.value = true
  } catch (e: unknown) {
    const err = e as { response?: { data?: { message?: string } }; message?: string }
    errorMsg.value = err?.response?.data?.message || err?.message || '提交失败，请稍后重试或直接邮件联系 1181264839@qq.com'
  } finally {
    submitting.value = false
  }
}

function goProfileFeedback() {
  emit('update:visible', false)
  router.push({ path: '/profile', query: { section: 'feedback' } })
  ElMessage.info('可在下方「意见反馈」区域查看处理状态')
}
</script>

<style scoped>
.fb-wrap { display: flex; flex-direction: column; gap: 14px; }
.fb-lead { margin: 0; font-size: 13px; line-height: 1.6; color: var(--c-text-secondary); }
.fb-form { display: flex; flex-direction: column; gap: 12px; }
.fb-type-row { display: flex; gap: 8px; flex-wrap: wrap; }
.filter-chip { padding: 6px 14px; border-radius: var(--radius-full); border: 1px solid var(--c-border); background: var(--c-surface); color: var(--c-text-secondary); cursor: pointer; font-size: 13px; }
.filter-chip.active { background: var(--brand-primary-50); color: var(--brand-primary); border-color: var(--brand-primary); font-weight: 600; }
.fb-field { display: flex; flex-direction: column; gap: 6px; font-size: 13px; color: var(--c-text-secondary); }
.fb-page { margin: 0; font-size: 12px; color: var(--c-text-tertiary); }
.fb-page code { word-break: break-all; }
.fb-error { margin: 0; padding: 8px 10px; border-radius: var(--radius-md); background: var(--c-bg-alt); color: var(--c-danger); font-size: 13px; }
.fb-success { padding: 14px; border-radius: var(--radius-md); background: var(--c-bg-alt); color: var(--c-text); line-height: 1.6; }
.fb-success p { margin: 6px 0 0; font-size: 13px; color: var(--c-text-secondary); }
.fb-actions { display: flex; gap: 10px; align-items: center; margin-top: 4px; }
</style>
