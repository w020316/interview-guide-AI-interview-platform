<template>
  <div class="profile-page">
    <WorkspaceLead chapter="账户设置" title="个人中心" scene="growth"
      summary="查看练习统计，管理个人数据和账户安全。" />

    <!-- 加载骨架 -->
    <div v-if="loading" class="stats-grid">
      <div v-for="i in 4" :key="i" class="stat-card skeleton-card">
        <div class="skeleton skeleton-num"></div>
        <div class="skeleton skeleton-label"></div>
      </div>
    </div>

    <!-- P2-19：加载失败时给出明确错误块与重试，不渲染「0 份简历」 -->
    <LoadErrorState
      v-else-if="statsError"
      description="统计数据没能取到，这不代表你还没有简历或面试。通常是服务暂时波动，请稍后重试。"
      @retry="loadStats"
    />

    <!-- 数据卡片 -->
    <div v-else class="stats-grid">
      <div class="stat-card fade-in-up">
        <div class="stat-icon-wrap stat-icon-resume">
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none">
            <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z M14 2v6h6"
              stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
        </div>
        <div class="stat-info">
          <div class="stat-value num-display">{{ stats?.resumeCount ?? 0 }}</div>
          <div class="stat-label">简历数量</div>
        </div>
      </div>

      <div class="stat-card fade-in-up" style="animation-delay: 80ms">
        <div class="stat-icon-wrap stat-icon-interview">
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none">
            <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"
              stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
        </div>
        <div class="stat-info">
          <div class="stat-value num-display">{{ stats?.sessionCount ?? 0 }}</div>
          <div class="stat-label">面试会话</div>
        </div>
      </div>

      <div class="stat-card fade-in-up" style="animation-delay: 160ms">
        <div class="stat-icon-wrap stat-icon-finished">
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none">
            <path d="M9 11l3 3L22 4 M21 12v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h11"
              stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
        </div>
        <div class="stat-info">
          <div class="stat-value num-display">{{ stats?.finishedSessionCount ?? 0 }}</div>
          <div class="stat-label">已完成面试</div>
        </div>
      </div>

      <div class="stat-card fade-in-up" style="animation-delay: 240ms">
        <div class="stat-icon-wrap stat-icon-score">
          <svg width="20" height="20" viewBox="0 0 24 24" fill="none">
            <path d="M3 3v18h18 M7 14l4-4 4 4 5-5"
              stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
        </div>
        <div class="stat-info">
          <div class="stat-value num-display">{{ formatScore(stats?.avgResumeScore) }}</div>
          <div class="stat-label">简历平均分</div>
        </div>
      </div>
    </div>

    <!-- 平均面试评分 -->
    <div v-if="!loading && stats?.avgInterviewScore != null" class="score-banner fade-in-up">
      <div class="banner-content">
        <div class="banner-text">
          <h3>面试答题平均分</h3>
          <p>基于所有已完成面试题目的 AI 评分</p>
        </div>
        <div class="banner-score">
          <span class="banner-star" aria-hidden="true">
            <svg width="22" height="22" viewBox="0 0 24 24" fill="currentColor">
              <path d="M12 2.6l2.9 5.9 6.5.95-4.7 4.6 1.1 6.45L12 17.45 6.2 20.5l1.1-6.45-4.7-4.6 6.5-.95z"/>
            </svg>
          </span>
          <span class="banner-score-num num-display">{{ formatScore(stats?.avgInterviewScore) }}</span>
          <span class="banner-score-unit">分</span>
        </div>
      </div>
    </div>

    <!-- 数据与备份（第三批 C） -->
    <section class="data-section fade-in-up">
      <div class="section-header">
        <h2>数据与备份</h2>
        <span class="section-note">导出为单个 JSON 备份；导入前会自动先下载一份「导入前快照」</span>
      </div>

      <div class="data-actions">
        <BaseButton variant="gradient" :disabled="exporting || importing" @click="exportData">
          {{ exporting ? '导出中…' : '导出我的数据' }}
        </BaseButton>
        <BaseButton variant="ghost" :disabled="exporting || importing" @click="pickImportFile">
          {{ importing ? '导入中…' : '从备份导入' }}
        </BaseButton>
        <select v-model="importMode" class="mode-select" :disabled="importing">
          <option v-for="m in IMPORT_MODES" :key="m.value" :value="m.value">{{ m.label }}</option>
        </select>
        <span class="mode-hint">{{ modeHint }}</span>
        <input ref="importInput" type="file" accept=".json,application/json" class="hidden-file" @change="onImportFile" />
      </div>

      <div v-if="importNote" class="data-note" :class="'note-' + importNoteKind">{{ importNote }}</div>
    </section>

    <!-- 个人 AI 配额（M-03，v1.113.0）：此前只有管理端能看到用量，普通用户无法自助查询 -->
    <section class="data-section fade-in-up" data-ai-quota-section>
      <div class="section-header">
        <h2>我的 AI 配额</h2>
        <span class="section-note">当前 1 分钟窗口内的剩余调用次数；自持 Key 不受平台配额限制</span>
      </div>
      <div v-if="quotaLoading" class="quota-grid" role="status" aria-live="polite">
        <div class="quota-card skeleton"><span class="skeleton" style="width:60%;height:14px;display:block"></span></div>
        <div class="quota-card skeleton"><span class="skeleton" style="width:60%;height:14px;display:block"></span></div>
      </div>
      <div v-else-if="quotaError" class="data-note note-error" role="alert">
        配额信息加载失败。
        <button type="button" class="quota-retry" @click="loadQuota">重试</button>
      </div>
      <div v-else-if="quota && quota.enabled === false" class="data-note note-info">
        平台当前未启用按用户 AI 限流；{{ quota.selfKeyConfigured ? '你已配置自持 AI Key。' : '你也可以在下方配置自持 Key。' }}
      </div>
      <div v-else class="quota-grid">
        <div class="quota-card">
          <div class="quota-label">常规 AI 接口</div>
          <div class="quota-num"><b>{{ quota?.general?.remaining ?? '—' }}</b> / {{ quota?.general?.limit ?? '—' }} 次</div>
          <div class="quota-reset">{{ quota?.general ? quotaResetText(quota.general.resetAt) : '每分钟刷新' }}</div>
        </div>
        <div class="quota-card">
          <div class="quota-label">智能体对话</div>
          <div class="quota-num"><b>{{ quota?.agent?.remaining ?? '—' }}</b> / {{ quota?.agent?.limit ?? '—' }} 次</div>
          <div class="quota-reset">{{ quota?.agent ? quotaResetText(quota.agent.resetAt) : '每分钟刷新' }}</div>
        </div>
        <div class="quota-card">
          <div class="quota-label">自持 AI Key</div>
          <div class="quota-num"><b>{{ quota?.selfKeyConfigured ? '已配置' : '未配置' }}</b></div>
          <div class="quota-reset">{{ quota?.selfKeyConfigured ? '消耗你自己的额度' : '使用平台免费额度' }}</div>
        </div>
      </div>
      <div class="data-actions" style="margin-top:10px">
        <BaseButton variant="ghost" size="sm" :disabled="quotaLoading" @click="loadQuota">刷新配额</BaseButton>
      </div>
    </section>

    <!-- 自持 AI Key（第四批 · 竞品清单 #15） -->
    <section class="data-section fade-in-up" data-ai-key-section>
      <div class="section-header">
        <h2>AI 设置（自持 Key）</h2>
        <span class="section-note">配置你自己的 OpenAI 兼容端点后，AI 功能消耗你自己的额度，不再受平台免费额度限制</span>
      </div>

      <div v-if="!aiKeyLoading" class="data-actions ai-key-form">
        <template v-if="aiKeyConfigured">
          <div class="ai-key-state">
            <span class="ai-key-dot" aria-hidden="true"></span>
            已启用自持 Key：<code class="ai-key-masked">{{ aiKeyMasked }}</code>
            <span class="ai-key-meta">{{ aiKeyForm.model }} @ {{ aiKeyForm.baseUrl }}</span>
          </div>
        </template>
        <template v-else>
          <div class="ai-key-state">
            <span class="ai-key-dot off" aria-hidden="true"></span>
            未配置 —— AI 调用使用平台内置额度（免费档，有速率限制）
          </div>
        </template>

        <label class="ai-field"><span>端点（OpenAI 兼容，https）</span>
          <BaseInput v-model="aiKeyForm.baseUrl" block placeholder="https://open.bigmodel.cn/api/paas/v4" />
        </label>
        <label class="ai-field"><span>模型名</span>
          <BaseInput v-model="aiKeyForm.model" block placeholder="glm-4-flash" />
        </label>
        <label class="ai-field"><span>API Key{{ aiKeyConfigured ? '（留空表示不修改）' : '' }}</span>
          <BaseInput v-model="aiKeyForm.apiKey" type="password" autocomplete="off" block
            placeholder="sk-…" />
        </label>

        <div class="ai-key-actions">
          <BaseButton variant="gradient" :disabled="aiKeySaving" @click="saveAiKey">
            {{ aiKeySaving ? '保存中…' : '保存' }}
          </BaseButton>
          <BaseButton variant="ghost" :disabled="aiKeyTesting" @click="testAiKey" title="测试当前填写的 Key 与模型能否真实连通（未保存的新值也可先测）">
            {{ aiKeyTesting ? '测试中…' : (aiKeyConfigured ? '测试连接' : '测试连接') }}
          </BaseButton>
          <BaseButton v-if="aiKeyConfigured" variant="ghost" :disabled="aiKeySaving" @click="clearAiKey">
            清除（回到平台额度）
          </BaseButton>
        </div>
        <div v-if="!aiKeyForm.baseUrl || !aiKeyForm.model || (!aiKeyConfigured && !aiKeyForm.apiKey)" style="font-size: 12px; color: var(--c-text-tertiary); margin-top: 6px;">
          请填写完整 Base URL、模型名称{{ !aiKeyConfigured ? '和 API Key ' : '' }}后保存
        </div>
        <div v-if="aiKeyNote" class="data-note" :class="'note-' + aiKeyNoteKind">{{ aiKeyNote }}</div>
        <div class="ai-key-privacy">
          Key 以 AES-256-GCM 加密存储，接口只回显掩码；清除后立刻回到平台内置额度。
        </div>
      </div>
      <div v-else class="ai-key-state">AI 设置加载中…</div>
    </section>

    <!-- 邮箱验证与换绑（M-05） -->
    <section class="data-section fade-in-up" data-email-verify-section>
      <div class="section-header">
        <h2>邮箱验证</h2>
        <span class="section-note">已验证邮箱可作为找回密码的强凭据；未配置邮件服务时仅显示状态</span>
      </div>
      <div class="data-actions ai-key-form">
        <div class="ai-key-state">
          当前邮箱：{{ identity?.email || '未绑定' }}
          <span v-if="identity?.emailVerified" class="ai-key-dot" aria-hidden="true" /> {{ identity?.emailVerified ? '已验证' : '未验证' }}
        </div>
        <template v-if="identity?.mailEnabled">
          <label class="ai-field"><span>新邮箱</span>
            <BaseInput v-model="emailForm.email" type="email" autocomplete="email" block />
          </label>
          <div class="ai-key-actions">
            <BaseButton variant="ghost" size="sm" :disabled="emailBusy" @click="sendEmailCode">
              发送验证码
            </BaseButton>
          </div>
          <label class="ai-field"><span>6 位验证码</span>
            <BaseInput v-model="emailForm.code" :maxlength="6" block />
          </label>
          <div class="ai-key-actions">
            <BaseButton variant="gradient" size="sm" :disabled="emailBusy" @click="verifyEmail">
              验证并绑定邮箱
            </BaseButton>
          </div>
          <div v-if="emailNote" class="data-note" :class="'note-' + emailNoteKind">{{ emailNote }}</div>
        </template>
        <div v-else class="data-note note-info" data-mail-disabled-note>邮件服务未配置，暂无法自助验证邮箱。找回密码请使用「备用方式」；若账号未绑定邮箱请联系管理员 1181264839@qq.com。</div>
      </div>
    </section>

    <!-- 第三方账号绑定（M-04） -->
    <section class="data-section fade-in-up" data-oauth-section>
      <div class="section-header">
        <h2>第三方账号绑定</h2>
        <span class="section-note">管理 GitHub OAuth 授权关系，可随时解绑</span>
      </div>
      <div class="data-actions ai-key-form">
        <div class="ai-key-state">
          GitHub：{{ identity?.githubBound ? '已绑定' : '未绑定' }}
          <span v-if="identity?.githubOnly">· 仅通过 GitHub 登录</span>
        </div>
        <div class="ai-key-actions">
          <BaseButton v-if="!identity?.githubBound" variant="ghost" size="sm"
            :disabled="!identity?.githubEnabled || oauthBusy" @click="bindGithub">
            绑定 GitHub 账号
          </BaseButton>
          <BaseButton v-else variant="ghost" size="sm" :disabled="oauthBusy" @click="unbindGithub">
            解绑 GitHub
          </BaseButton>
        </div>
        <template v-if="identity?.githubOnly && identity?.mailEnabled">
          <p class="section-note">仅通过 GitHub 登录的账号须先设置密码并验证邮箱，之后才能解绑。</p>
          <label class="ai-field"><span>邮箱验证码</span>
            <BaseInput v-model="oauthPwdForm.code" ::maxlength="6" block />
          </label>
          <label class="ai-field"><span>新密码</span>
            <BaseInput v-model="oauthPwdForm.newPassword" type="password" autocomplete="new-password" block />
          </label>
          <div class="ai-key-actions">
            <BaseButton variant="gradient" size="sm" :disabled="oauthBusy" @click="setOAuthPassword">
              设置密码
            </BaseButton>
          </div>
        </template>
        <div v-if="oauthNote" class="data-note" :class="'note-' + oauthNoteKind">{{ oauthNote }}</div>
      </div>
    </section>

    <!-- 站内通知偏好（M-06） -->
    <section class="data-section fade-in-up" data-notification-pref-section>
      <div class="section-header">
        <h2>通知偏好</h2>
        <span class="section-note">控制通知类型、收藏岗位截止提醒提前天数与免打扰时段。{{ identity?.mailEnabled ? '「面试日程提醒」「收藏岗位截止提醒」会同时发站内消息和邮件（邮件仅发往已验证的绑定邮箱）' : '当前邮件服务未配置：仅站内通知可用，邮件提醒无法发送（面试日程、收藏截止提醒只发站内消息）' }}</span>
      </div>
      <div class="data-actions ai-key-form">
        <label class="ai-field"><span><input v-model="pref.inAppEnabled" type="checkbox" /> 开启站内通知</span></label>
        <label class="ai-field"><span><input v-model="pref.eventReminder" type="checkbox" /> 面试日程提醒</span></label>
        <label class="ai-field"><span><input v-model="pref.applicationReminder" type="checkbox" /> 投递状态回执</span></label>
        <label class="ai-field"><span><input v-model="pref.deadlineReminder" type="checkbox" /> 收藏岗位截止提醒（提前
          <select v-model.number="pref.deadlineDays" class="mode-select">
            <option v-for="d in [1,3,7,14,30]" :key="d" :value="d">{{ d }} 天</option>
          </select>）
        </span></label>
        <label class="ai-field"><span><input v-model="pref.dndEnabled" type="checkbox" /> 免打扰时段（不生成提醒）</span></label>
        <div v-if="pref.dndEnabled" class="ai-key-actions">
          <select v-model.number="pref.dndStartHour" class="mode-select" aria-label="免打扰开始小时">
            <option v-for="h in 24" :key="'s'+h" :value="h-1">{{ h-1 }}:00</option>
          </select>
          <span>至</span>
          <select v-model.number="pref.dndEndHour" class="mode-select" aria-label="免打扰结束小时">
            <option v-for="h in 24" :key="'e'+h" :value="h-1">{{ h-1 }}:00</option>
          </select>
        </div>
        <div class="ai-key-actions">
          <BaseButton variant="gradient" size="sm" :disabled="prefBusy" @click="saveNotificationPreferences">
            {{ prefBusy ? '保存中…' : '保存通知偏好' }}
          </BaseButton>
          <BaseButton variant="ghost" size="sm" :disabled="prefTestBusy" @click="sendTestNotification">
            {{ prefTestBusy ? '发送中…' : '发送一条测试通知' }}
          </BaseButton>
          <BaseButton variant="ghost" size="sm" :disabled="prefTestBusy" @click="runNotificationCheck" title="立即扫描未来 48 小时日程与收藏岗位截止日，符合提醒条件即生成通知">
            {{ prefTestBusy ? '处理中…' : '立即检查提醒' }}
          </BaseButton>
        </div>
        <p class="section-note">说明：「立即检查提醒」会按当前偏好即时扫描日程与收藏截止日（同一场面试只提醒一次）；也可点「发送一条测试通知」直接验证铃铛是否收到消息。提醒受「免打扰时段」与各自开关控制。</p>
        <div v-if="prefNote" class="data-note" :class="'note-' + prefNoteKind">{{ prefNote }}</div>
      </div>
    </section>

    <!-- 账号安全（G5，2026-10-18）：此前只有注册/登录，忘记密码 = 账号连同台账永久报废 -->
    <section class="data-section fade-in-up" data-account-security-section>
      <div class="section-header">
        <h2>账号安全</h2>
        <span class="section-note">修改成功后当前登录会立即失效，需要用新密码重新登录</span>
      </div>

      <div class="data-actions ai-key-form">
        <label class="ai-field"><span>原密码</span>
          <BaseInput v-model="pwdForm.oldPassword" type="password" autocomplete="current-password" block />
        </label>
        <label class="ai-field"><span>新密码（6-64 位，不能与原密码相同）</span>
          <BaseInput v-model="pwdForm.newPassword" type="password" autocomplete="new-password" block />
        </label>
        <label class="ai-field"><span>确认新密码</span>
          <BaseInput v-model="pwdForm.confirmPassword" type="password" autocomplete="new-password" block />
        </label>

        <div class="ai-key-actions">
          <BaseButton variant="gradient" :disabled="pwdSaving" @click="changePassword">
            {{ pwdSaving ? '提交中…' : '修改密码' }}
          </BaseButton>
        </div>
        <div v-if="pwdError" class="data-note note-error">{{ pwdError }}</div>
      </div>
    </section>

    <!-- 意见反馈（v1.103.0，缺失功能清单 #4：站内反馈闭环） -->
    <section class="data-section fade-in-up" data-feedback-section>
      <div class="section-header">
        <h2>意见反馈</h2>
        <span class="section-note">问题与建议直达管理员，处理进展在这里可查</span>
      </div>

      <div class="data-actions ai-key-form">
        <div class="fb-type-row">
          <button v-for="t in FEEDBACK_TYPES" :key="t.v" type="button"
            class="filter-chip" :class="{ active: fbForm.type === t.v }" @click="fbForm.type = t.v">
            {{ t.l }}
          </button>
        </div>
        <label class="ai-field"><span>反馈内容（10-2000 字）</span>
          <BaseTextarea v-model="fbForm.content" block :rows="4" :maxlength="2000"
            placeholder="遇到的问题 / 期望的功能 / 任何建议" />
        </label>
        <label class="ai-field"><span>联系方式（可选，方便回访）</span>
          <BaseInput v-model="fbForm.contact" block placeholder="邮箱 / 微信号" />
        </label>
        <p class="section-note" style="margin: 0;">至少填写 10 个字再提交；提交失败或字数不足会直接给出原因提示。</p>
        <div class="ai-key-actions">
          <BaseButton variant="gradient" :disabled="fbSubmitting" @click="submitFeedback">
            {{ fbSubmitting ? '提交中…' : '提交反馈' }}
          </BaseButton>
        </div>
        <div v-if="fbNote" class="data-note" :class="'note-' + (fbNoteKind === 'ok' ? 'ok' : 'error')">{{ fbNote }}</div>

        <div v-if="myFeedback.length" class="fb-list">
          <div v-for="f in myFeedback" :key="f.id" class="fb-item">
            <div class="fb-item-head">
              <BaseTag :variant="fbStatusVariant(f.status)" size="sm">{{ fbStatusLabel(f.status) }}</BaseTag>
              <span class="fb-item-time">{{ fmtTime(f.createdAt) }}</span>
            </div>
            <div class="fb-item-content">{{ f.content }}</div>
            <div v-if="f.reply" class="fb-item-reply">官方回复：{{ f.reply }}</div>
          </div>
        </div>
      </div>
    </section>

    <!-- 自动备份（v1.103.0，缺失功能清单 #11） -->
    <section class="data-section fade-in-up" data-auto-backup-section>
      <div class="section-header">
        <h2>自动备份</h2>
        <span class="section-note">系统每日凌晨自动保存一份数据快照，保留最近 7 天</span>
      </div>

      <div class="data-actions ai-key-form">
        <p v-if="!autoBackups.length" class="auto-bak-empty">
          暂无自动备份 —— 有简历 / 面试记录 / 投递等数据后，系统会在每日凌晨自动生成快照。
        </p>
        <div v-else class="fb-list">
          <div v-for="b in autoBackups" :key="b.id" class="fb-item">
            <div class="fb-item-head">
              <span class="fb-item-time">{{ fmtTime(b.createdAt) }} · {{ b.itemCount }} 条数据</span>
              <button class="btn-link" :disabled="bakDownloading" @click="downloadBackup(b.id)">下载 JSON</button>
            </div>
          </div>
        </div>
        <div class="auto-bak-hint">下载的 JSON 与「导出我的数据」结构一致，可通过上方「从备份导入」恢复。</div>
      </div>
    </section>

    <!-- 危险区（v1.100.0）：自助注销账号，满足隐私政策「数据保留与删除」承诺 -->
    <section class="data-section fade-in-up" data-danger-zone-section>
      <div class="section-header">
        <h2>危险区</h2>
        <span class="section-note">注销后你的全部数据将被永久删除，且不可恢复</span>
      </div>

      <div class="data-actions ai-key-form danger-zone">
        <p class="danger-desc">
          注销将<b>立即且不可恢复地</b>删除你的账号与全部数据：简历、面试记录、投递台账、
          日程、错题本、故事库、知识库导入、智能体会话等。建议先「导出我的数据」留存备份。
          管理员账号不支持自助注销。
        </p>
        <div class="ai-key-actions">
          <BaseButton variant="ghost" :disabled="deleting" @click="deletePanelOpen = !deletePanelOpen">
            {{ deletePanelOpen ? '取消注销' : '注销账号' }}
          </BaseButton>
        </div>
        <!-- 二次验证面板：展开后必须同时提供登录密码 + 手动输入完整用户名 -->
        <div v-if="deletePanelOpen" class="delete-confirm-box" role="group" aria-label="注销二次验证">
          <p class="field-label-danger"><b>二次验证（两步必填）：</b>请输入登录密码，并完整输入当前用户名「{{ authState.username }}」。</p>
          <label class="ai-field"><span>登录密码（必填）</span>
            <BaseInput v-model="deletePassword" type="password" autocomplete="current-password" block />
          </label>
          <label class="ai-field"><span>确认用户名：请输入 {{ authState.username }}</span>
            <BaseInput v-model="deleteConfirmName" block />
          </label>
          <p v-if="deleteError" class="data-note note-error" role="alert">{{ deleteError }}</p>
          <div class="ai-key-actions">
            <BaseButton variant="ghost" :disabled="deleting" @click="resetDeletePanel">再想想，保留账号</BaseButton>
            <BaseButton variant="gradient" :disabled="deleting" @click="confirmDeleteAccount">
              {{ deleting ? '注销中…' : '永久删除我的账号与全部数据' }}
            </BaseButton>
          </div>
        </div>
      </div>
    </section>

    <!-- 最近活动 -->
    <section class="recent-section">
      <div class="section-header">
        <h2>最近活动</h2>
        <div class="section-actions">
          <button class="btn-link" @click="router.push('/resume/history')">简历历史</button>
          <button class="btn-link" @click="router.push('/history')">面试记录</button>
        </div>
      </div>

      <!-- v2.3.0（Q06）：最近活动区分「加载中 / 加载失败 / 确实为空」三种状态，
           不再在统计接口失败或数据异常时显示「暂无活动记录」误导用户 -->
      <div v-if="loading" class="activity-list" role="status" aria-live="polite">
        <div class="activity-item"><div class="activity-content"><div class="activity-title">正在加载最近活动…</div></div></div>
      </div>

      <div v-else-if="statsError && !stats" class="empty-state" role="alert">
        <div class="empty-title">最近活动加载失败</div>
        <div class="empty-desc">统计接口暂时不可用，你的数据没有丢失，请稍后重试。</div>
        <BaseButton variant="gradient" @click="loadStats">重新加载</BaseButton>
      </div>

      <div v-else-if="stats && !stats.recentActivities?.length && hasStatsActivity" class="empty-state" role="status">
        <div class="empty-title">最近活动暂未同步</div>
        <div class="empty-desc">检测到你已有简历或面试记录，但活动列表没有返回内容，可能是本次请求不完整。</div>
        <BaseButton variant="gradient" @click="loadStats">刷新活动</BaseButton>
      </div>

      <div v-else-if="stats?.recentActivities?.length" class="activity-list">
        <div v-for="(a, idx) in stats.recentActivities" :key="idx"
             class="activity-item fade-in-up" :style="{ animationDelay: (idx * 60) + 'ms' }">
          <div class="activity-icon" :class="a.type">
            <svg v-if="a.type === 'resume'" width="14" height="14" viewBox="0 0 24 24" fill="none">
              <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z M14 2v6h6"
                stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
            <svg v-else width="14" height="14" viewBox="0 0 24 24" fill="none">
              <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"
                stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
          </div>
          <div class="activity-content">
            <div class="activity-title">{{ a.title }}</div>
            <div class="activity-desc">{{ a.description }}</div>
          </div>
          <div class="activity-time">{{ fmtRelative(a.createdAt) }}</div>
        </div>
      </div>

      <div v-else-if="!loading" class="empty-state">
        <div class="empty-icon-wrap">
          <svg width="22" height="22" viewBox="0 0 24 24" fill="none">
            <path d="M9 5H7a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2h-2 M9 5a2 2 0 0 0 2 2h2a2 2 0 0 0 2-2 M9 5a2 2 0 0 1 2-2h2a2 2 0 0 1 2 2 M9 12h6 M9 16h4"
              stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
        </div>
        <div class="empty-title">暂无活动记录</div>
        <div class="empty-desc">开始使用后，最近活动会出现在这里</div>
        <BaseButton variant="gradient" @click="router.push('/resume')">开始使用</BaseButton>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
import WorkspaceLead from '../components/WorkspaceLead.vue'
import { computed, nextTick, reactive, ref, onMounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { validateEmailFormat, validateLengthRange } from '../utils/formFeedback'
import { draftKey, saveDraft, loadDraft, clearDraft } from '../utils/draftStash'
import api, { getErrMessage } from '../api'
import { clearAuth, authState } from '../auth'
import { EMPTY } from '../utils/format'
import {
  EXPORT_PATH,
  IMPORT_MODES,
  IMPORT_PATH,
  exportFileName,
  fingerprintSource,
  describeImportSummary,
  isFingerprintConflict,
  isFingerprintMismatch,
  parseBackupFile,
  type BackupPayload,
  type ImportApplyResult,
  type ImportDryRunResult,
  type ImportMode,
} from '../utils/backup'
import { BaseButton, BaseInput, BaseTextarea, LoadErrorState } from '../components'

const router = useRouter()
const route = useRoute()
const stats = ref<any>(null)
const loading = ref(true)
/** P2-19：加载失败不能把卡片渲染成 0（「0 份简历」是假事实） */
const statsError = ref(false)

interface RecentActivity {
  type: string
  title: string
  description: string
  createdAt: string
}


// ── 身份绑定（M-04/M-05）与通知偏好（M-06）────────────────────────────
interface IdentityView {
  email: string | null
  emailVerified: boolean
  mailEnabled: boolean
  githubEnabled: boolean
  githubBound: boolean
  githubOnly: boolean
}
interface NotificationPrefs {
  inAppEnabled: boolean
  deadlineReminder: boolean
  deadlineDays: number
  eventReminder: boolean
  applicationReminder: boolean
  dndEnabled: boolean
  dndStartHour: number
  dndEndHour: number
}
const identity = ref<IdentityView | null>(null)
const emailForm = reactive({ email: '', code: '' })
const emailBusy = ref(false)
const emailNote = ref('')
const emailNoteKind = ref<'ok' | 'error'>('ok')
const oauthBusy = ref(false)
const oauthNote = ref('')
const oauthNoteKind = ref<'ok' | 'error'>('ok')
const oauthPwdForm = reactive({ code: '', newPassword: '' })
const pref = reactive<NotificationPrefs>({
  inAppEnabled: true, deadlineReminder: true, deadlineDays: 7,
  eventReminder: true, applicationReminder: true,
  dndEnabled: false, dndStartHour: 23, dndEndHour: 7,
})
const prefBusy = ref(false)
const prefNote = ref('')
const prefNoteKind = ref<'ok' | 'error'>('ok')

async function loadIdentity() {
  try {
    identity.value = (await api.get('/api/me/identity')) as unknown as IdentityView
  } catch {
    identity.value = null
  }
}
function showEmailWarn(msg: string) {
  emailNoteKind.value = 'error'
  emailNote.value = msg
  ElMessage.warning(msg)
}

async function sendEmailCode() {
  if (emailBusy.value) return
  const emailErr = validateEmailFormat(emailForm.email, true)
  if (emailErr) {
    showEmailWarn(emailErr)
    return
  }
  emailBusy.value = true
  emailNote.value = ''
  try {
    const r = (await api.post('/api/me/email/code', { email: emailForm.email.trim() })) as unknown as { sent?: boolean; cooldown?: boolean; emailMasked?: string }
    emailNoteKind.value = 'ok'
    emailNote.value = r?.cooldown
      ? '距离上次发送不足 60 秒，请直接查收邮箱中的最近一封验证码'
      : `验证码已发送至 ${r?.emailMasked || emailForm.email.trim()}，10 分钟内有效`
    ElMessage.success(r?.cooldown ? '请在 60 秒冷却后再重发（已发邮件仍有效）' : '验证码已发送，请查收邮件')
  } catch (e: unknown) {
    emailNoteKind.value = 'error'
    emailNote.value = getErrMessage(e, '验证码发送失败')
  } finally {
    emailBusy.value = false
  }
}
async function verifyEmail() {
  if (emailBusy.value) return
  const emailErr = validateEmailFormat(emailForm.email, true)
  if (emailErr) return showEmailWarn(emailErr)
  if (!/^\d{6}$/.test(emailForm.code.trim())) return showEmailWarn('请输入 6 位数字验证码')
  emailBusy.value = true
  emailNote.value = ''
  try {
    await api.post('/api/me/email/verify', { email: emailForm.email.trim(), code: emailForm.code.trim() })
    emailNoteKind.value = 'ok'
    emailNote.value = '邮箱验证成功'
    emailForm.code = ''
    await loadIdentity()
  } catch (e: unknown) {
    emailNoteKind.value = 'error'
    emailNote.value = getErrMessage(e, '邮箱验证失败')
  } finally {
    emailBusy.value = false
  }
}
async function bindGithub() {
  oauthBusy.value = true
  oauthNote.value = ''
  try {
    const r = (await api.get('/api/me/oauth/github/bind-url')) as unknown as { authorizeUrl?: string }
    if (r?.authorizeUrl) {
      // 记录本次跳转属于「绑定流程」及其 state：回调页据此调用 /github/bind 而非 /github 登录接口，
      // 修复此前绑定授权回跳被当成登录消费 state 导致「state 无效或已使用」的问题。
      try {
        const st = new URL(r.authorizeUrl).searchParams.get('state')
        if (st) sessionStorage.setItem('offergo_oauth_bind_state', st)
      } catch { /* URL 解析失败时仍允许跳转 */ }
      window.location.href = r.authorizeUrl
    } else throw new Error('未获取到授权地址')
  } catch (e: unknown) {
    oauthNoteKind.value = 'error'
    oauthNote.value = getErrMessage(e, '发起 GitHub 绑定失败')
    oauthBusy.value = false
  }
}
async function unbindGithub() {
  try {
    await ElMessageBox.confirm('确认解绑当前 GitHub 账号？解绑后将无法再用 GitHub 登录该账号。', '解绑确认', { type: 'warning' })
  } catch { return }
  oauthBusy.value = true
  oauthNote.value = ''
  try {
    await api.delete('/api/me/oauth/github')
    oauthNoteKind.value = 'ok'
    oauthNote.value = '已解绑 GitHub'
    await loadIdentity()
  } catch (e: unknown) {
    oauthNoteKind.value = 'error'
    oauthNote.value = getErrMessage(e, '解绑失败')
  } finally {
    oauthBusy.value = false
  }
}
async function setOAuthPassword() {
  oauthBusy.value = true
  oauthNote.value = ''
  try {
    await api.post('/api/me/password/set', { code: oauthPwdForm.code.trim(), newPassword: oauthPwdForm.newPassword })
    oauthNoteKind.value = 'ok'
    oauthNote.value = '密码设置成功，现在可以解绑 GitHub 或使用密码登录'
    oauthPwdForm.code = ''
    oauthPwdForm.newPassword = ''
    await loadIdentity()
  } catch (e: unknown) {
    oauthNoteKind.value = 'error'
    oauthNote.value = getErrMessage(e, '设置密码失败')
  } finally {
    oauthBusy.value = false
  }
}
async function loadNotificationPreferences() {
  try {
    const r = (await api.get('/api/me/notification-preferences')) as unknown as Partial<NotificationPrefs>
    if (r && typeof r === 'object') Object.assign(pref, r)
  } catch { /* 保留默认偏好 */ }
}
async function saveNotificationPreferences() {
  prefBusy.value = true
  prefNote.value = ''
  try {
    Object.assign(pref, (await api.put('/api/me/notification-preferences', { ...pref })) as unknown as NotificationPrefs)
    prefNoteKind.value = 'ok'
    prefNote.value = '通知偏好已保存'
    ElMessage.success('通知偏好已保存')
  } catch (e: unknown) {
    prefNoteKind.value = 'error'
    prefNote.value = getErrMessage(e, '保存通知偏好失败')
    ElMessage.error(prefNote.value)
  } finally {
    prefBusy.value = false
  }
}

const prefTestBusy = ref(false)
async function sendTestNotification() {
  if (prefTestBusy.value) return
  prefTestBusy.value = true
  try {
    const r = (await api.post('/api/notifications/test')) as unknown as { sent?: boolean; message?: string }
    prefNoteKind.value = r?.sent === false ? 'error' : 'ok'
    prefNote.value = r?.sent
      ? '测试通知已生成，请点右上角导航栏铃铛图标查看'
      : (r?.message || '未发送：当前开启了「免打扰」或关闭了「开启站内通知」，请先调整偏好')
    ElMessage[prefNoteKind.value === 'ok' ? 'success' : 'warning'](prefNote.value)
    if (r?.sent) window.dispatchEvent(new Event('offergo:notifications-changed'))
  } catch (e: unknown) {
    prefNoteKind.value = 'error'
    prefNote.value = getErrMessage(e, '测试通知发送失败')
    ElMessage.error(prefNote.value)
  } finally {
    prefTestBusy.value = false
  }
}
async function runNotificationCheck() {
  if (prefTestBusy.value) return
  prefTestBusy.value = true
  try {
    const r = (await api.post('/api/notifications/run-check')) as unknown as { created?: number; message?: string }
    prefNoteKind.value = 'ok'
    const n = Number(r?.created || 0)
    prefNote.value = r?.message || (n > 0 ? `本次检查新增 ${n} 条提醒通知` : '本次扫描没有符合提醒条件的未提醒事项（48 小时内日程或临近截止收藏）')
    ElMessage.info(prefNote.value)
    if (Number(r?.created || 0) > 0) window.dispatchEvent(new Event('offergo:notifications-changed'))
  } catch (e: unknown) {
    prefNoteKind.value = 'error'
    prefNote.value = getErrMessage(e, '提醒检查失败，请稍后重试')
    ElMessage.error(prefNote.value)
  } finally {
    prefTestBusy.value = false
  }
}

onMounted(() => {
  loadStats()
  loadQuota()
  loadIdentity()
  loadNotificationPreferences()
  loadAiKey()
  loadMyFeedback()
  loadAutoBackups()
  // C-07：页脚反馈弹窗跳转 ?section=feedback 时定位到站内反馈表单
  if (route.query.section === 'feedback') {
    nextTick(() => {
      document.querySelector('[data-feedback-section]')?.scrollIntoView({ behavior: 'smooth', block: 'start' })
    })
  }
})

// ── 个人 AI 配额（M-03，v1.113.0）────────────────────────────────────────
interface QuotaBucket { limit: number; remaining: number; resetAt: number }
interface QuotaView {
  enabled?: boolean
  windowSeconds?: number
  general?: QuotaBucket
  agent?: QuotaBucket
  selfKeyConfigured?: boolean
}
const quotaLoading = ref(true)
const quotaError = ref(false)
const quota = ref<QuotaView | null>(null)
async function loadQuota() {
  quotaLoading.value = true
  quotaError.value = false
  try {
    quota.value = (await api.get('/api/me/ai-quota')) as unknown as QuotaView
  } catch {
    quotaError.value = true
  } finally {
    quotaLoading.value = false
  }
}
function quotaResetText(resetAt: number): string {
  const sec = Math.max(0, Math.ceil((resetAt - Date.now()) / 1000))
  return sec > 0 ? `约 ${sec} 秒后重置` : '即将重置'
}

// ── 自持 AI Key（第四批 · 竞品清单 #15）────────────────────────────────
const aiKeyLoading = ref(true)
const aiKeySaving = ref(false)
const aiKeyTesting = ref(false)
const aiKeyConfigured = ref(false)
const aiKeyMasked = ref('')
const aiKeyNote = ref('')
const aiKeyNoteKind = ref<'success' | 'error' | 'info'>('info')
const aiKeyForm = reactive({ apiKey: '', baseUrl: '', model: '' })

async function loadAiKey() {
  aiKeyLoading.value = true
  try {
    const v = (await api.get('/api/me/ai-key')) as unknown as {
      configured?: boolean; keyMasked?: string; baseUrl?: string; model?: string
    }
    aiKeyConfigured.value = !!v?.configured
    aiKeyMasked.value = v?.keyMasked || ''
    aiKeyForm.baseUrl = v?.baseUrl || ''
    aiKeyForm.model = v?.model || ''
    aiKeyForm.apiKey = ''
  } catch { /* 设置加载失败不阻断页面 */ } finally {
    aiKeyLoading.value = false
  }
}

const pwdForm = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })
const pwdSaving = ref(false)
const pwdError = ref('')
// v2.3.0（Q04）：改密内联错误随输入即清、随其它表单提交即清，不再残留到「意见反馈」区域
watch(pwdForm, () => { if (pwdError.value) pwdError.value = '' })
/** 已有简历/面试数据但活动列表为空：视为「未同步」而不是「没有活动」（Q06） */
const hasStatsActivity = computed(() => {
  const s = stats.value
  return !!s && (Number(s.resumeCount) > 0 || Number(s.sessionCount) > 0)
})

/**
 * 修改密码（G5）。
 *
 * <p>本地先做四项校验（空值 / 长度 / 两次不一致 / 与原密码相同），是为了**少一次往返**；
 * 真正的判定仍以后端为准——后端会再过一遍 PasswordPolicy 并吊销旧 token。
 * 因此这里的错误提示不追求与后端文案逐字一致，只求不给用户「点下去没反应」的体感。
 */
async function changePassword() {
  pwdError.value = ''
  // 进入改密流程时清掉反馈区的报错提示（跨模块残留治理 · Q04）
  if (fbNoteKind.value === 'error') fbNote.value = ''
  if (!pwdForm.oldPassword || !pwdForm.newPassword) {
    pwdError.value = '请填写原密码与新密码'
    return
  }
  if (pwdForm.newPassword.length < 6 || pwdForm.newPassword.length > 64) {
    pwdError.value = '新密码长度需 6-64 字符'
    return
  }
  if (pwdForm.newPassword !== pwdForm.confirmPassword) {
    pwdError.value = '两次输入的新密码不一致'
    return
  }
  if (pwdForm.newPassword === pwdForm.oldPassword) {
    pwdError.value = '新密码不能与原密码相同'
    return
  }

  pwdSaving.value = true
  try {
    await api.post('/api/auth/change-password', {
      oldPassword: pwdForm.oldPassword,
      newPassword: pwdForm.newPassword,
    })
    // 后端已吊销当前 token：这里必须清本地凭证并回登录页，
    // 否则页面看着还「登录着」，但下一个请求必然 401。
    ElMessage.success('密码已修改，请用新密码重新登录')
    clearAuth()
    router.push('/login')
  } catch (e: unknown) {
    pwdError.value = getErrMessage(e, '修改失败，请稍后再试')
  } finally {
    pwdSaving.value = false
  }
}

// ───────────────────────── 自助注销账号（v1.100.0） ─────────────────────────
// 三重确认：① 警示弹窗 ② 输入密码（服务端核验） ③ 输入用户名。
// 全部走 ElMessageBox，任一步取消即中止，不发起请求。
const deleting = ref(false)

// ───────────────────────── 意见反馈（v1.103.0） ─────────────────────────
const FEEDBACK_TYPES = [
  { v: 'BUG', l: '问题反馈' },
  { v: 'IMPROVEMENT', l: '功能建议' },
  { v: 'OTHER', l: '其他' },
] as const

interface FeedbackItem {
  id: number
  type: string
  content: string
  contact?: string | null
  status: string
  reply?: string | null
  createdAt: string
  resolvedAt?: string | null
}

const fbForm = reactive({ type: 'BUG', content: '', contact: '' })
const fbSubmitting = ref(false)
const fbNote = ref('')
const fbNoteKind = ref<'ok' | 'error'>('ok')
const myFeedback = ref<FeedbackItem[]>([])
// v2.3.0（Q04）：反馈内容一旦修改，上一次的校验/提交失败提示即失效，立即清除
watch(fbForm, () => {
  if (fbNoteKind.value === 'error' && fbNote.value) fbNote.value = ''
})
// v2.3.0（M03）：反馈草稿自动暂存（降级/限流/误关页面不丢已写内容），提交成功后清除
const feedbackDraftKey = draftKey('feedback', authState.username || '')
try {
  if (!fbForm.content) {
    const draft = loadDraft(feedbackDraftKey)
    if (draft) fbForm.content = draft
  }
} catch { /* ignore */ }
watch(() => fbForm.content, (v) => saveDraft(feedbackDraftKey, v || ''))

// 反馈按钮不再因内容不足而禁用：保持可点击，点击后给出内联 + toast 双通道原因。

async function loadMyFeedback() {
  try {
    myFeedback.value = (await api.get('/api/feedback/mine')) as unknown as FeedbackItem[]
  } catch { /* 反馈列表加载失败不阻断页面 */ }
}

async function submitFeedback() {
  fbNote.value = ''
  // v2.3.0（Q04）：跨模块提交时清掉上一个表单的内联错误，避免「改了密码的报错挂在反馈区」
  pwdError.value = ''
  const lenErr = validateLengthRange(fbForm.content, 10, 2000, '反馈内容')
  if (lenErr) {
    fbNote.value = lenErr
    fbNoteKind.value = 'error'
    ElMessage.warning(lenErr)
    return
  }
  fbSubmitting.value = true
  try {
    await api.post('/api/feedback', {
      type: fbForm.type,
      content: fbForm.content.trim(),
      contact: fbForm.contact.trim() || undefined,
    })
    fbNote.value = '已提交，感谢反馈！处理进展会更新在下方列表'
    fbNoteKind.value = 'ok'
    fbForm.content = ''
    fbForm.contact = ''
    clearDraft(feedbackDraftKey)
    await loadMyFeedback()
  } catch (e: unknown) {
    fbNote.value = getErrMessage(e, '提交失败，请稍后再试')
    fbNoteKind.value = 'error'
  } finally {
    fbSubmitting.value = false
  }
}

function fbStatusLabel(s: string): string {
  if (s === 'RESOLVED') return '已解决'
  if (s === 'PROCESSING') return '处理中'
  return '待处理'
}
function fbStatusVariant(s: string): 'success' | 'warning' | 'info' {
  if (s === 'RESOLVED') return 'success'
  if (s === 'PROCESSING') return 'warning'
  return 'info'
}

// ───────────────────────── 自动备份（v1.103.0） ─────────────────────────
interface AutoBackupItem { id: number; createdAt: string; itemCount: number; sizeBytes: number }
const autoBackups = ref<AutoBackupItem[]>([])
const bakDownloading = ref(false)

async function loadAutoBackups() {
  try {
    autoBackups.value = (await api.get('/api/me/auto-backup')) as unknown as AutoBackupItem[]
  } catch { /* 备份列表加载失败不阻断页面 */ }
}

async function downloadBackup(id: number) {
  bakDownloading.value = true
  try {
    const payload = (await api.get(`/api/me/auto-backup/${id}`)) as unknown as unknown
    const url = URL.createObjectURL(new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' }))
    const a = document.createElement('a')
    a.href = url
    a.download = `offergo-auto-backup-${id}.json`
    a.click()
    URL.revokeObjectURL(url)
    ElMessage.success('备份已下载，可通过「从备份导入」恢复')
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '下载备份失败'))
  } finally {
    bakDownloading.value = false
  }
}

function fmtTime(iso: string): string {
  const d = new Date(iso)
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleString('zh-CN', { hour12: false })
}

const deletePanelOpen = ref(false)
const deletePassword = ref('')
const deleteConfirmName = ref('')
const deleteError = ref('')

function resetDeletePanel() {
  deletePanelOpen.value = false
  deletePassword.value = ''
  deleteConfirmName.value = ''
  deleteError.value = ''
}

async function confirmDeleteAccount() {
  if (deleting.value) return
  deleteError.value = ''
  const password = deletePassword.value
  const username = authState.username
  if (!password) {
    deleteError.value = '请填写登录密码后再确认注销'
    ElMessage.warning(deleteError.value)
    return
  }
  if ((deleteConfirmName.value || '').trim() !== username) {
    deleteError.value = `输入的用户名不一致，请完整输入「${username}」（区分大小写）`
    ElMessage.warning(deleteError.value)
    return
  }

  deleting.value = true
  try {
    await api.delete('/api/me/account', { data: { password, confirmUsername: deleteConfirmName.value.trim() } })
    ElMessage.success('账号已注销，所有数据已删除')
    resetDeletePanel()
    clearAuth()
    router.push('/login')
  } catch (e: unknown) {
    deleteError.value = getErrMessage(e, '注销失败，请核对密码后重试')
    ElMessage.error(deleteError.value)
  } finally {
    deleting.value = false
  }
}

function aiKeyValidationError(): string | null {
  if (!aiKeyForm.baseUrl.trim()) return '请填写 Base URL（例如 https://open.bigmodel.cn/api/paas/v4）'
  if (!/^https:\/\//i.test(aiKeyForm.baseUrl.trim())) return 'Base URL 必须以 https:// 开头'
  if (!aiKeyForm.model.trim()) return '请填写模型名称（如 glm-4-flash）'
  if (!aiKeyForm.apiKey.trim() && !aiKeyConfigured.value) return '首次保存请填写完整的 API Key'
  return null
}

async function saveAiKey() {
  if (aiKeySaving.value) return
  const err = aiKeyValidationError()
  if (err) {
    aiKeyNote.value = err
    aiKeyNoteKind.value = 'error'
    ElMessage.warning(err)
    return
  }
  aiKeySaving.value = true
  aiKeyNote.value = ''
  try {
    const res = (await api.put('/api/me/ai-key', {
      apiKey: aiKeyForm.apiKey.trim() || undefined,
      baseUrl: aiKeyForm.baseUrl.trim(),
      model: aiKeyForm.model.trim(),
    })) as unknown as { keyMasked?: string }
    aiKeyConfigured.value = true
    aiKeyMasked.value = res?.keyMasked || ''
    aiKeyNote.value = '已保存。AI 调用将使用你的自持 Key（消耗你自己的额度）'
    aiKeyNoteKind.value = 'success'
    ElMessage.success('自持 AI Key 已保存')
    await loadAiKey()
  } catch (e: unknown) {
    aiKeyNote.value = getErrMessage(e, '保存失败')
    aiKeyNoteKind.value = 'error'
    ElMessage.error(aiKeyNote.value)
  } finally {
    aiKeySaving.value = false
  }
}

async function testAiKey() {
  if (aiKeyTesting.value) return
  const err = aiKeyValidationError()
  if (err) {
    aiKeyNote.value = err
    aiKeyNoteKind.value = 'error'
    ElMessage.warning(err)
    return
  }
  aiKeyTesting.value = true
  aiKeyNote.value = '正在向该模型发起真实测试请求（最多等待数十秒）…'
  aiKeyNoteKind.value = 'info'
  try {
    const res = (await api.post('/api/me/ai-key/test', {
      apiKey: aiKeyForm.apiKey.trim() || undefined,
      baseUrl: aiKeyForm.baseUrl.trim(),
      model: aiKeyForm.model.trim(),
    }, { timeout: 90000 })) as unknown as {
      ok?: boolean; reply?: string; message?: string; latencyMs?: number
    }
    if (res?.ok) {
      aiKeyNote.value = `连接成功（耗时 ${res.latencyMs}ms，模型回复：${res.reply || 'OK'}）`
      aiKeyNoteKind.value = 'success'
      ElMessage.success(aiKeyNote.value)
    } else {
      aiKeyNote.value = `连接失败：${res?.message || '上游模型未返回可用结果'}`
      aiKeyNoteKind.value = 'error'
      ElMessage.error(aiKeyNote.value)
    }
  } catch (e: unknown) {
    aiKeyNote.value = `测试连接失败：${getErrMessage(e, '请求超时或服务暂不可用，请稍后重试')}`
    aiKeyNoteKind.value = 'error'
    ElMessage.error(aiKeyNote.value)
  } finally {
    aiKeyTesting.value = false
  }
}

async function clearAiKey() {
  try {
    await ElMessageBox.confirm(
      '清除后 AI 调用回到平台内置额度（免费档，有速率限制）。确认清除？',
      '清除自持 Key', { type: 'warning' })
  } catch { return }
  aiKeySaving.value = true
  try {
    await api.delete('/api/me/ai-key')
    aiKeyNote.value = '已清除，回到平台内置额度'
    aiKeyNoteKind.value = 'info'
    await loadAiKey()
  } catch (e: unknown) {
    aiKeyNote.value = getErrMessage(e, '清除失败')
    aiKeyNoteKind.value = 'error'
  } finally {
    aiKeySaving.value = false
  }
}

const PROFILE_STATS_CACHE_KEY = 'offergo_profile_stats_cache'

async function loadStats() {
  // v2.2.6（体验审计 P2-6）：stale-while-revalidate——先用上次成功结果立即渲染统计卡，
  // 后台静默刷新。此前每次进页都先渲染 4 张骨架卡 1-2 秒（后端冷启动时更久），
  // 首屏信任感差；缓存命中时完全跳过骨架。缓存键已登记进 businessCache（换账号自动清除）。
  if (!stats.value) {
    try {
      const cached = sessionStorage.getItem(PROFILE_STATS_CACHE_KEY)
      if (cached) {
        const parsed = JSON.parse(cached)
        if (parsed && typeof parsed === 'object') {
          stats.value = parsed
          statsError.value = false
        }
      }
    } catch {
      // 缓存损坏/存储不可用：按无缓存处理
    }
  }
  if (stats.value) {
    // 有缓存可先渲染：静默刷新，不显示骨架、失败不打错误弹窗（下一轮再试）
    try {
      const data = await api.get('/api/stats/dashboard') as unknown as any
      stats.value = data
      try { sessionStorage.setItem(PROFILE_STATS_CACHE_KEY, JSON.stringify(data)) } catch { /* ignore */ }
    } catch {
      // 保留缓存展示；刷新失败静默
    }
    return
  }
  loading.value = true
  statsError.value = false
  try {
    const data = await api.get('/api/stats/dashboard') as unknown as any
    stats.value = data
    try { sessionStorage.setItem(PROFILE_STATS_CACHE_KEY, JSON.stringify(data)) } catch { /* ignore */ }
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '加载统计数据失败'))
    statsError.value = true
  } finally {
    loading.value = false
  }
}

// ───────────────────────── 数据导出 / 导入（第三批 C） ─────────────────────────
// 导入严格按序：① 先 await 完成「导入前快照下载」→ ② dryRun 预览 → ③ 确认后 apply。
// dryRun 永不 409；仅 apply + replace + 指纹不符 + 未 force 才 409（此时给出 force 入口）。

const exporting = ref(false)
const importing = ref(false)
const importMode = ref<ImportMode>('merge')
const importNote = ref('')
const importNoteKind = ref<'info' | 'warn' | 'ok'>('info')
const importInput = ref<HTMLInputElement | null>(null)
let currentImportId = ''

const modeHint = computed(() => IMPORT_MODES.find((m) => m.value === importMode.value)?.hint ?? '')

/** 稳定 importId：同一备份 + 同一模式 → 同一 id → 后端可幂等重放（不二次写入） */
function importIdFor(payload: BackupPayload): string {
  const fp = payload.dataFingerprint || fingerprintSource(payload.data)
  const short = fp.replace(/[^a-z0-9]/gi, '').slice(0, 24)
  return `imp-${importMode.value}-${short || 'empty'}`
}

function setNote(kind: 'info' | 'warn' | 'ok', text: string) {
  importNoteKind.value = kind
  importNote.value = text
}

/** 触发浏览器下载（前端生成 Blob，不经后端） */
function downloadJson(obj: unknown, filename: string) {
  const blob = new Blob([JSON.stringify(obj, null, 2)], { type: 'application/json' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  document.body.removeChild(a)
  URL.revokeObjectURL(url)
}

async function fetchExport(): Promise<Record<string, unknown>> {
  // P2-11：后端已移除 includeConversations（此前是只回显、不实现的假开关）
  return (await api.get(EXPORT_PATH)) as unknown as Record<string, unknown>
}

async function exportData() {
  exporting.value = true
  try {
    const payload = await fetchExport()
    // P2-10：如实告知备份不是全量（超出单次导出上限的集合会被截断）
    const truncatedNames = Array.isArray(payload.truncated) ? payload.truncated as string[] : []
    if (truncatedNames.length) {
      ElMessage.warning(`部分数据超出单次导出上限（${truncatedNames.join('、')}），本次备份不是全量`)
    }
    downloadJson(payload, exportFileName())
    ElMessage.success('数据已导出')
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '导出失败'))
  } finally {
    exporting.value = false
  }
}

function pickImportFile() {
  importInput.value?.click()
}

async function onImportFile(ev: Event) {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  importing.value = true
  importNote.value = ''
  try {
    const payload = parseBackupFile(await file.text())
    currentImportId = importIdFor(payload)

    // ① 导入前快照：必须先 await 完成下载，再进入预览/写入
    setNote('info', '正在下载「导入前快照」…')
    downloadJson(await fetchExport(), exportFileName().replace(/\.json$/, '-before-import.json'))

    // ② dryRun 预览（不写库、永不 409）
    setNote('info', '正在生成预览（dryRun，不写库）…')
    const dry = (await api.post(IMPORT_PATH, {
      mode: importMode.value,
      dryRun: true,
      payload,
    })) as unknown as ImportDryRunResult

    const mismatch = isFingerprintMismatch(payload.dataFingerprint, dry.currentFingerprint)

    if (!dry.canApply) {
      setNote('warn',
        `预览未通过（未写库）：${describeImportSummary(dry.summary).join('，')}。` +
        (dry.fatalErrors?.length ? `存在 ${dry.fatalErrors.length} 条致命错误。` : '') +
        (mismatch ? '当前数据与备份不一致——「覆盖」模式需二次确认。' : '') +
        ' 可改用「合并」模式后重试。')
      return
    }

    setNote('info',
      `预览：${describeImportSummary(dry.summary).join('，')}。` +
      (dry.warnings?.length ? `另有 ${dry.warnings.length} 条提示。` : '') +
      (mismatch ? '（当前数据与备份不同）' : '') + ' 正在导入…')

    // ③ apply（幂等 importId + 指纹预校验）
    await applyImport(payload, dry, false)
  } catch (e: unknown) {
    setNote('warn', getErrMessage(e, '导入失败'))
    ElMessage.error(getErrMessage(e, '导入失败'))
  } finally {
    importing.value = false
  }
}

async function applyImport(payload: BackupPayload, dry: ImportDryRunResult, force: boolean) {
  try {
    const res = (await api.post(IMPORT_PATH, {
      mode: importMode.value,
      dryRun: false,
      force,
      expectedFingerprint: dry.currentFingerprint,
      importId: currentImportId,
      payload,
    })) as unknown as ImportApplyResult

    setNote('ok', res.idempotent
      ? '该备份此前已导入过（幂等，未重复写入）。'
      : `导入完成：${describeImportSummary(res.appliedCounts || res.summary).join('，')}`)
    ElMessage.success('导入完成')
    await loadStats()
  } catch (e: unknown) {
    if (isFingerprintConflict(e)) {
      // 只有 apply + replace + 指纹不符 + 未 force 才会到这里
      let ok = false
      try {
        await ElMessageBox.confirm(
          '当前数据与这份备份不一致，继续将用备份「覆盖」现有数据（已自动下载导入前快照，可回退）。确定继续？',
          '覆盖确认',
          { type: 'warning', confirmButtonText: '覆盖', cancelButtonText: '取消' },
        )
        ok = true
      } catch {
        ok = false
      }
      if (!ok) {
        setNote('info', '已取消导入，数据未发生变化。')
        return
      }
      return applyImport(payload, dry, true)
    }
    throw e
  }
}

function formatScore(s?: number | null): string {
  if (s == null || isNaN(s)) return EMPTY
  // 体验审计 #6：与成长趋势页（Math.round 整数）口径统一，不再出现「69.0」这类小数
  return String(Math.round(s))
}

function fmtRelative(iso: string): string {
  if (!iso) return EMPTY
  const d = new Date(iso)
  if (isNaN(d.getTime())) return EMPTY
  const now = Date.now()
  const diff = now - d.getTime()
  const minute = 60 * 1000
  const hour = 60 * minute
  const day = 24 * hour
  if (diff < hour) return Math.max(1, Math.floor(diff / minute)) + ' 分钟前'
  if (diff < day) return Math.floor(diff / hour) + ' 小时前'
  if (diff < 30 * day) return Math.floor(diff / day) + ' 天前'
  return d.toLocaleDateString('zh-CN')
}
</script>

<style scoped>
.profile-page {
  max-width: 1080px;
  margin: 0 auto;
}

/* ── 数据卡片 ── */
.stats-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 20px;
  margin-bottom: 32px;
}

.stat-card {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  padding: 20px;
  display: flex;
  align-items: center;
  gap: 14px;
  transition: color var(--transition-base), background-color var(--transition-base), border-color var(--transition-base), box-shadow var(--transition-base), transform var(--transition-base), opacity var(--transition-base);
  box-shadow: var(--shadow-xs);
}

.stat-card:hover {
  transform: translateY(-2px);
  box-shadow: var(--shadow-md);
  border-color: var(--c-border);
}

.stat-icon-wrap {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  border-radius: var(--radius-md);
  flex-shrink: 0;
}

.stat-icon-resume {
  background: var(--brand-primary-50);
  color: var(--brand-primary);
}

.stat-icon-interview {
  background: var(--c-info-light);
  color: var(--c-info);
}

.stat-icon-finished {
  background: var(--c-accent-soft);
  color: var(--c-accent);
}

.stat-icon-score {
  background: var(--c-accent-soft);
  color: var(--c-accent);
}

.stat-info {
  flex: 1;
  min-width: 0;
}

/* 数值：等宽 + 琥珀金（num-display 语义，强调斩获感） */
.stat-value {
  font-size: 24px;
  font-weight: 700;
  color: var(--c-accent);
  line-height: 1.1;
  margin-bottom: 4px;
}

.stat-label {
  font-size: 12px;
  color: var(--c-text-secondary);
}

.skeleton-card {
  height: 84px;
}

.skeleton-num {
  width: 60px;
  height: 24px;
  margin-bottom: 6px;
}

.skeleton-label {
  width: 80px;
  height: 14px;
}

/* ── 平均分横幅（v4：琥珀浅底编辑风） ── */
.score-banner {
  background: var(--c-accent-soft);
  border: 1px solid var(--c-accent-line);
  border-radius: var(--radius-xl);
  padding: 24px 32px;
  margin-bottom: 32px;
  box-shadow: var(--shadow-sm);
}

.banner-content {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
}

.banner-text h3 {
  font-size: 18px;
  font-weight: 600;
  color: var(--c-text);
  margin: 0 0 4px;
}

.banner-text p {
  font-size: 13px;
  color: var(--c-text-secondary);
  margin: 0;
}

.banner-score {
  display: flex;
  align-items: baseline;
  gap: 6px;
}

.banner-star {
  display: inline-flex;
  color: var(--c-accent);
  line-height: 1;
}

.banner-score-num {
  font-size: 36px;
  font-weight: 800;
  color: var(--c-accent);
  line-height: 1;
}

.banner-score-unit {
  font-size: 14px;
  color: var(--c-accent-hover);
}

/* ── 最近活动 ── */
.recent-section {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  padding: 24px;
  box-shadow: var(--shadow-xs);
}

.section-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 20px;
}

.section-header h2 {
  font-size: 17px;
  font-weight: 600;
  color: var(--c-text);
  margin: 0;
}

.section-actions {
  display: flex;
  gap: 16px;
}

.btn-link {
  font-size: 13px;
  color: var(--brand-primary);
  background: transparent;
  border: none;
  cursor: pointer;
  /* v1.76.0：padding:0 时命中区只有文字本身（实测 52×17），
     抬到 24px 高（WCAG 2.5.8 AA 指针目标下限）。 */
  padding: 4px 2px;
  min-height: 24px;
  font-family: inherit;
  transition: color var(--transition-fast);
}

.btn-link:hover {
  color: var(--brand-primary-hover);
  text-decoration: underline;
}

/* 移动端：scoped 类的 min-height:24 会压过全局 button 的 48，这里显式抬档 */
@media (max-width: 768px) {
  .btn-link {
    min-height: 48px;
    display: inline-flex;
    align-items: center;
  }
}

.btn-link:focus-visible {
  outline: 2px solid var(--brand-primary);
  outline-offset: 2px;
}

.activity-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.activity-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px;
  border-radius: var(--radius-md);
  transition: background var(--transition-fast);
}

.activity-item:hover {
  background: var(--c-bg-alt);
}

.activity-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: var(--radius-sm);
  flex-shrink: 0;
}

.activity-icon.resume {
  background: var(--brand-primary-50);
  color: var(--brand-primary);
}

.activity-icon.interview {
  background: var(--c-info-light);
  color: var(--c-info);
}

.activity-content {
  flex: 1;
  min-width: 0;
}

.activity-title {
  font-size: 14px;
  font-weight: 500;
  color: var(--c-text);
  margin-bottom: 2px;
}

.activity-desc {
  font-size: 12px;
  color: var(--c-text-secondary);
}

.activity-time {
  font-size: 12px;
  color: var(--c-text-tertiary);
  white-space: nowrap;
  flex-shrink: 0;
}

/* ── 空状态 ── */
.empty-state {
  text-align: center;
  padding: 48px 24px;
}

.empty-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--c-text);
  margin-bottom: 6px;
}

.empty-desc {
  font-size: 13px;
  color: var(--c-text-secondary);
  margin-bottom: 20px;
}

/* ── 数据与备份（第三批 C） ── */
.data-section {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  padding: 24px;
  box-shadow: var(--shadow-xs);
  margin-bottom: 24px;
}

.section-note {
  font-size: 12px;
  color: var(--c-text-tertiary);
}

.data-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.mode-select {
  padding: 8px 12px;
  font-size: 13px;
  color: var(--c-text);
  background: var(--c-bg);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-md);
  cursor: pointer;
}

.mode-hint {
  font-size: 12px;
  color: var(--c-text-tertiary);
}

.hidden-file {
  display: none;
}

.data-note {
  margin-top: 14px;
  padding: 10px 12px;
  border-radius: var(--radius-md);
  font-size: 13px;
  line-height: 1.6;
}

.note-info { background: var(--c-info-light); color: var(--c-info); }
.note-warn { background: var(--c-warning-light); color: var(--c-warning); }
.note-ok, .note-success { background: var(--c-success-light); color: var(--c-success); }
.note-error { background: var(--c-danger-light); color: var(--c-danger); }

/* ── 响应式 ── */
@media (max-width: 768px) {
  .stats-grid {
    grid-template-columns: repeat(2, 1fr);
    gap: 12px;
  }
  .banner-content {
    flex-direction: column;
    align-items: flex-start;
    text-align: left;
  }
  .section-header {
    flex-direction: column;
    align-items: flex-start;
    gap: 12px;
  }
}

/* 自持 AI Key 设置（第四批 · 竞品清单 #15） */
.ai-key-form { display: flex; flex-direction: column; gap: 12px; }
.ai-key-state { display: flex; align-items: center; gap: 8px; font-size: 13px; color: var(--c-text-secondary); flex-wrap: wrap; }
.ai-key-dot { width: 8px; height: 8px; border-radius: 50%; background: var(--c-success); flex-shrink: 0; }
.ai-key-dot.off { background: var(--c-text-quaternary); }
.ai-key-masked { font-family: var(--font-mono); color: var(--c-text); }
.ai-key-meta { color: var(--c-text-tertiary); font-size: 12px; }
.ai-field { display: flex; flex-direction: column; gap: 4px; }
.ai-field span { font-size: 12px; color: var(--c-text-tertiary); }
.ai-key-actions { display: flex; gap: 10px; flex-wrap: wrap; }
.ai-key-privacy { font-size: 12px; color: var(--c-text-quaternary); line-height: 1.6; }

/* 危险区（v1.100.0 自助注销） */
.danger-zone { border: 1px solid var(--c-danger-border); border-radius: var(--radius-md); padding: 14px 16px; }
.danger-desc { margin: 0 0 12px; font-size: 13px; color: var(--c-text-secondary); line-height: 1.7; }
.danger-desc b { color: var(--c-danger); }
.delete-confirm-box { display: flex; flex-direction: column; gap: 10px; margin-top: 12px; padding: 14px; border: 1px solid var(--c-danger-border); border-radius: var(--radius-md); background: var(--c-surface); }
.field-label-danger { margin: 0; font-size: 13px; color: var(--c-danger); line-height: 1.6; }

/* 意见反馈 / 自动备份（v1.103.0） */
.fb-type-row { display: flex; gap: 8px; flex-wrap: wrap; }
.filter-chip { padding: 7px 16px; font-size: 13px; color: var(--c-text); background: transparent; border: 1px solid var(--c-border); border-radius: var(--radius-full); cursor: pointer; transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast); }
.filter-chip:hover { border-color: var(--brand-primary); color: var(--brand-primary); }
.filter-chip.active { background: var(--brand-primary); border-color: var(--brand-primary); color: var(--c-on-primary); }
.fb-list { display: flex; flex-direction: column; gap: 10px; margin-top: 6px; }
.fb-item { border: 1px solid var(--c-border-light); border-radius: var(--radius-md); padding: 12px 14px; }
.fb-item-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; margin-bottom: 6px; }
.fb-item-time { font-size: 12px; color: var(--c-text-tertiary); }
.fb-item-content { font-size: 13px; color: var(--c-text-secondary); line-height: 1.6; white-space: pre-wrap; }
.fb-item-reply { margin-top: 8px; font-size: 13px; color: var(--c-info); line-height: 1.6; background: var(--c-bg-alt); border-radius: var(--radius-sm); padding: 8px 10px; white-space: pre-wrap; }
.auto-bak-empty { margin: 0; font-size: 13px; color: var(--c-text-tertiary); line-height: 1.6; }
.auto-bak-hint { font-size: 12px; color: var(--c-text-quaternary); line-height: 1.6; margin-top: 4px; }

@media (max-width: 480px) {
  .stats-grid {
    grid-template-columns: 1fr;
  }
}

.quota-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 1fr));
  gap: 12px;
}
.quota-card {
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
  padding: 14px 16px;
  background: var(--c-surface);
}
.quota-label {
  font-size: 13px;
  color: var(--c-text-secondary);
  margin-bottom: 6px;
}
.quota-num {
  font-size: 18px;
  color: var(--c-text);
}
.quota-num b {
  font-size: 24px;
  font-weight: 700;
}
.quota-reset {
  margin-top: 6px;
  font-size: 12px;
  color: var(--c-text-tertiary);
}
.quota-retry {
  margin-left: 8px;
  border: 1px solid currentColor;
  background: transparent;
  color: inherit;
  border-radius: var(--radius-sm);
  padding: 2px 10px;
  cursor: pointer;
}
</style>
