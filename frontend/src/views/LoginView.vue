<template>
  <div class="auth-page">
    <!-- 左侧品牌展示（桌面端） -->
    <aside class="auth-aside">
      <div class="aside-content">

        <p class="aside-title">让每一次面试<br />都有备而来。</p>
        <p class="aside-desc">从梳理简历到练习表达，<br />每一步都留在你的工作台。</p>
      </div>
    </aside>

    <!-- 右侧表单 -->
    <section class="auth-main" aria-label="账号认证">
      <div class="auth-card fade-in-up">
        <div class="card-header">
          <h1>{{ pageTitle }}</h1>
          <p>{{ pageSubtitle }}</p>
        </div>

        <div v-if="!isForgotPage" class="tab-switch">
          <button :class="{ active: activeTab === 'login' }" @click="activeTab = 'login'">登录</button>
          <button :class="{ active: activeTab === 'register' }" @click="activeTab = 'register'">注册</button>
        </div>

        <!-- 会话过期提示（v1.66.18）：
             由 utils/sessionGuard 在「页面从后台恢复且 token 已过期」时带 ?expired=1 跳转过来。
             跳转前用 ElMessage 提示不可靠（消息组件随旧页面卸载而销毁），故改为在登录页
             自身渲染一条持久提示——「为什么回到登录页」永远有解释，且不会一闪而过。 -->
        <div v-if="sessionExpired" class="session-expired-tip" role="status">
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <circle cx="12" cy="12" r="9" stroke="currentColor" stroke-width="2"/>
            <path d="M12 7.5v5.5" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
            <circle cx="12" cy="16.5" r="1.1" fill="currentColor"/>
          </svg>
          <span>登录状态已过期，请重新登录后继续</span>
        </div>

        <!-- 未登录访问受保护页（带 redirect 但无 expired 参数）：与「登录已过期」明确区分 -->
        <div v-else-if="loginRequiredTip" class="session-expired-tip" role="status">
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <circle cx="12" cy="12" r="9" stroke="currentColor" stroke-width="2"/>
            <path d="M12 7.5v5.5" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
          </svg>
          <span>该页面需要登录后使用（你当前未登录），登录成功后将自动返回原页面</span>
        </div>

        <!-- v2.3.0（M08）：账号切换提示 —— 说明「为什么回到了登录页、要切到哪个账号」 -->
        <div v-else-if="switchTip" class="session-expired-tip" role="status" data-switch-tip>
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <circle cx="12" cy="12" r="9" stroke="currentColor" stroke-width="2"/>
            <path d="M12 7.5v5.5" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
            <circle cx="12" cy="16.5" r="1.1" fill="currentColor"/>
          </svg>
          <span>{{ switchTip }}</span>
        </div>

        <!-- 持久错误条（C13）：错误原因此前只通过 ElMessage 弹出，3 秒后消失，
             用户回头想再看一遍失败原因时已经找不到。这里把它常驻在表单上方，
             直到下一次提交或成功才清除。 -->
        <div v-if="lastError" class="auth-error-tip" role="alert">
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <circle cx="12" cy="12" r="9" stroke="currentColor" stroke-width="2"/>
            <path d="M12 7.5v5.5" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
            <circle cx="12" cy="16.5" r="1.1" fill="currentColor"/>
          </svg>
          <span>{{ lastError }}</span>
        </div>

        <!-- 密码修改留痕（v1.91.4 · 安全审计 S5）：
             这条**只出现在执行重置的那个浏览器里**（resetNotice 是本地 ref），
             所以它回答的是「你刚做的事成功了」，**不是**「别人改了我的密码」。
             受害者可见性由密码框下方那条无条件提示承担 —— 两者不可互相替代。 -->
        <div v-if="resetNotice" class="auth-reset-notice" role="status">
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path d="M12 3l7 3v6c0 4.5-3 7.5-7 9-4-1.5-7-4.5-7-9V6l7-3z" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/>
            <path d="M9 12l2 2 4-4" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
          <span>
            密码已于 {{ resetNotice }} 通过「忘记密码」修改。
            <b>如果不是你本人操作，请立即联系管理员</b>（1181264839@qq.com）。
          </span>
        </div>

        <form v-if="!isForgotPage && activeTab === 'login'" @submit.prevent="handleLogin" class="auth-form">
          <div class="field">
            <label for="login-field-1">用户名</label>
            <div class="input-wrap">
              <svg class="input-icon" width="16" height="16" viewBox="0 0 24 24" fill="none">
                <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2 M12 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8z"
                  stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
              <input id="login-field-1" v-model="loginForm.username" name="username" type="text" placeholder="请输入用户名" autocomplete="username"
                @keyup.enter="handleLogin" />
            </div>
          </div>
          <div class="field">
            <label for="login-field-2">密码</label>
            <div class="input-wrap">
              <svg class="input-icon" width="16" height="16" viewBox="0 0 24 24" fill="none">
                <path d="M19 11H5a2 2 0 0 0-2 2v7a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7a2 2 0 0 0-2-2z M7 11V7a5 5 0 0 1 10 0v4"
                  stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
              <input id="login-field-2" v-model="loginForm.password" name="password" :type="showLoginPwd ? 'text' : 'password'"
                placeholder="请输入密码" autocomplete="current-password" @keyup.enter="handleLogin" />
              <button type="button" class="pwd-toggle" @click="showLoginPwd = !showLoginPwd"
                :aria-label="showLoginPwd ? '隐藏密码' : '显示密码'">
                <svg v-if="showLoginPwd" width="16" height="16" viewBox="0 0 24 24" fill="none">
                  <path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24 M1 1l22 22"
                    stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
                <svg v-else width="16" height="16" viewBox="0 0 24 24" fill="none">
                  <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z"
                    stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
              </button>
            </div>
          </div>
          <!-- v2.2.7（体验审计 C06）：锁定规则前置——此前只藏在「登录遇到问题」折叠与 FAQ 里，
               连续输错触发临时锁定时用户没有任何预期。规则与后端同源（5 次 → 锁 5 分钟）。 -->
          <p class="login-lock-hint">安全提示：同一账号连续输错 5 次密码将临时锁定 5 分钟；记不清密码可用「忘记密码」自助重置。</p>
          <!-- 安全提示（v1.91.4 · 安全审计 S5 修正）：**无条件**常驻，不做任何账号相关判断。
               为什么必须无条件：无发信能力时，这是受害者在「旧密码登不进去」这个必经位置
               唯一能看到的东西。上面的 resetNotice 只出现在**执行重置的那个浏览器**里，
               对受害者是不可见的 —— 它解决的是「我刚做的事成功了」，不是「别人改了我的密码」。
               ⚠️ 不要改成「该账号密码已于 X 时间修改」这类条件文案：那是干净的用户名存在性探针。
               QA 反馈（2026-12-12）：完整文案直接放在密码框下方对新用户过于突兀——
               改为折叠式：中性摘要常驻（受害者一眼能认出入口），细节展开才显示。 -->
          <details class="auth-security-hint">
            <summary>登录遇到问题？（密码突然不对 / 疑似账号异常）</summary>
            <p>
              若你近期没有修改过密码但旧密码登不进去，账号可能已被他人重置，
              请立即联系管理员：<a href="mailto:1181264839@qq.com">1181264839@qq.com</a>。
              连续输错密码会临时锁定，稍等片刻再试。
            </p>
          </details>
          <!-- v1.39.0：此处原有一个「还没账号？立即注册」链接，
               与卡片底部 auth-foot 的入口、以及顶部导航的「免费注册」构成
               同一意图的三处入口（taste-skill 的 DUPLICATE CTA INTENT 反模式）。
               表单选项行只保留「记住用户名」，注册入口收敛为底部一处。 -->
          <div class="field-row" style="justify-content: space-between; align-items: center;">
            <label class="remember-me">
              <input type="checkbox" v-model="rememberMe" />
              <span>记住用户名</span>
            </label>
            <button type="button" class="link-btn" @click="onForgotPassword">忘记密码？</button>
          </div>
          <!-- 冷启动提示：由共享唤醒器状态驱动，展示实时进度 -->
          <div v-if="coldStartHint" class="cold-start-hint" role="status" aria-live="polite">
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none">
              <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="2"/>
              <path d="M12 6v6l4 2" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
            </svg>
            <span>{{ coldStartMessage }}</span>
          </div>
          <button type="submit" class="btn-submit" :disabled="loading">
            <span v-if="loading" class="spinner"></span>
            {{ loading ? '登录中...' : '登录' }}
          </button>
          <button v-if="showRetry" type="button" class="btn-retry" @click="handleLogin">
            {{ retryLabel }}
          </button>
          <button v-if="wakeState.status === 'probing'" type="button" class="btn-stop-wait" @click="cancelWake">
            停止等待
          </button>
          <!-- v1.105.x：GitHub OAuth 登录（后端未配置时 /github/url 返回 enabled:false，按钮隐藏） -->
          <div v-if="githubEnabled" class="oauth-divider" role="separator">或</div>
          <button v-if="githubEnabled" type="button" class="btn-github" @click="startGithubLogin">
            <svg width="16" height="16" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true">
              <path d="M8 0C3.58 0 0 3.58 0 8c0 3.54 2.29 6.53 5.47 7.59.4.07.55-.17.55-.38 0-.19-.01-.82-.01-1.49-2.01.37-2.53-.49-2.69-.94-.09-.23-.48-.94-.82-1.13-.28-.15-.68-.52-.01-.53.63-.01 1.08.58 1.23.82.72 1.21 1.87.87 2.33.66.07-.52.28-.87.51-1.07-1.78-.2-3.64-.89-3.64-3.95 0-.87.31-1.59.82-2.15-.08-.2-.36-1.02.08-2.12 0 0 .67-.21 2.2.82.64-.18 1.32-.27 2-.27s1.36.09 2 .27c1.53-1.04 2.2-.82 2.2-.82.44 1.1.16 1.92.08 2.12.51.56.82 1.27.82 2.15 0 3.07-1.87 3.75-3.65 3.95.29.25.54.73.54 1.48 0 1.07-.01 1.93-.01 2.2 0 .21.15.46.55.38A8.01 8.01 0 0 0 16 8c0-4.42-3.58-8-8-8z"/>
            </svg>
            使用 GitHub 登录
          </button>
          <!-- v2.2.6（体验审计 P2）：探测失败不再静默隐藏入口，给出可见降级提示与重试 -->
          <p v-if="githubProbeFailed" class="oauth-degraded" role="status">
            第三方登录（GitHub）状态探测失败，可能是网络波动或后端冷启动，暂无法显示该入口。
            <button type="button" class="link-btn" @click="loadGithubAvailability">重新探测</button>
          </p>
        </form>

        <form v-else-if="!isForgotPage && activeTab === 'register'" @submit.prevent="handleRegister" class="auth-form">
          <div class="field">
            <label>用户名 <span class="hint">2-32 位，支持中文 · 创建后不可修改</span></label>
            <div class="input-wrap">
              <svg class="input-icon" width="16" height="16" viewBox="0 0 24 24" fill="none">
                <path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2 M12 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8z"
                  stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
              <input v-model="regForm.username" name="username" type="text" placeholder="请输入用户名" autocomplete="username"
                @keyup.enter="handleRegister" />
            </div>
            <span v-if="(regSubmitted || regForm.username) && !isUsernameValid" class="field-error">{{ regUsernameError }}</span>
          </div>
          <div class="field">
            <label>密码 <span class="hint">6-64 位，建议字母 + 数字组合</span></label>
            <div class="input-wrap">
              <svg class="input-icon" width="16" height="16" viewBox="0 0 24 24" fill="none">
                <path d="M19 11H5a2 2 0 0 0-2 2v7a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7a2 2 0 0 0-2-2z M7 11V7a5 5 0 0 1 10 0v4"
                  stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
              <input v-model="regForm.password" name="password" :type="showRegPwd ? 'text' : 'password'"
                placeholder="请输入密码" autocomplete="new-password" @keyup.enter="handleRegister" />
              <button type="button" class="pwd-toggle" @click="showRegPwd = !showRegPwd"
                :aria-label="showRegPwd ? '隐藏密码' : '显示密码'">
                <svg v-if="showRegPwd" width="16" height="16" viewBox="0 0 24 24" fill="none">
                  <path d="M17.94 17.94A10.07 10.07 0 0 1 12 20c-7 0-11-8-11-8a18.45 18.45 0 0 1 5.06-5.94M9.9 4.24A9.12 9.12 0 0 1 12 4c7 0 11 8 11 8a18.5 18.5 0 0 1-2.16 3.19m-6.72-1.07a3 3 0 1 1-4.24-4.24 M1 1l22 22"
                    stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
                <svg v-else width="16" height="16" viewBox="0 0 24 24" fill="none">
                  <path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z"
                    stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
              </button>
            </div>
            <span v-if="regPasswordError" class="field-error">{{ regPasswordError }}</span>
          </div>
          <div class="field">
            <label>邮箱 <span class="hint">可选 · 建议填写，用于找回密码</span></label>
            <div class="input-wrap">
              <svg class="input-icon" width="16" height="16" viewBox="0 0 24 24" fill="none">
                <path d="M4 4h16c1.1 0 2 .9 2 2v12c0 1.1-.9 2-2 2H4c-1.1 0-2-.9-2-2V6c0-1.1.9-2 2-2z M22 6l-10 7L2 6"
                  stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
              <input v-model="regForm.email" name="email" type="email" placeholder="name@example.com" autocomplete="email"
                @keyup.enter="handleRegister" />
            </div>
            <span v-if="regForm.email && !isEmailValid" class="field-error">邮箱格式不正确</span>
            <!-- v2.3.0（C06/Q18）：如实说明不填邮箱的后果，避免注册后陷入「无法自助找回」 -->
            <p class="submit-hint" data-register-email-hint>邮箱用于找回密码与邮件提醒（需平台开启邮件服务）；不填则无法通过邮箱自助找回，忘记密码时需联系管理员 1181264839@qq.com 线下核验后重置。</p>
          </div>
          <!-- 冷启动提示：由共享唤醒器状态驱动，展示实时进度 -->
          <div v-if="coldStartHint" class="cold-start-hint" role="status" aria-live="polite">
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none">
              <circle cx="12" cy="12" r="10" stroke="currentColor" stroke-width="2"/>
              <path d="M12 6v6l4 2" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
            </svg>
            <span>{{ coldStartMessage }}</span>
          </div>
          <label class="agree-terms" style="display: flex; align-items: center; gap: 6px; font-size: 12px; color: var(--c-text-tertiary); margin-bottom: 12px; cursor: pointer;">
            <input v-model="agreeTerms" type="checkbox" />
            <!-- 体验测试 2027-01-01 · 问题8：协议名此前是纯文本，注册时无法查看内容，
                 只能滚到页脚找入口。现在点协议名直接打开与页脚同一份法务弹窗。 -->
            <span>我已阅读并同意<button type="button" class="agree-link" @click.stop="openLegalDialog('terms')">《用户协议》</button>和<button type="button" class="agree-link" @click.stop="openLegalDialog('privacy')">《隐私政策》</button></span>
          </label>
          <!-- 动态缺失项提示：实时告诉用户还差哪几步；按钮不再因未填完而禁用，点击会给出内联原因 -->
          <p v-if="regMissingItems.length" class="submit-hint reg-missing-hint" aria-live="polite">
            还差 {{ regMissingItems.length }} 项即可提交：{{ regMissingItems.join('；') }}
          </p>
          <p v-else class="submit-hint">信息已填写完整，点击「注册」即可创建账号</p>
          <button type="submit" class="btn-submit" :disabled="loading">
            <span v-if="loading" class="spinner"></span>
            {{ loading ? '注册中...' : '注册' }}
          </button>
          <button v-if="showRetry" type="button" class="btn-retry" @click="handleRegister">
            {{ retryLabel }}
          </button>
          <button v-if="wakeState.status === 'probing'" type="button" class="btn-stop-wait" @click="cancelWake">
            停止等待
          </button>
        </form>

        <form v-if="isForgotPage" class="auth-form" @submit.prevent="forgotMode === 'code' ? handleResetByCode() : handleForgotReset()" novalidate>
          <!-- 邮件服务前置说明：服务未配置时直接告知并默认落到可用方式，杜绝「假成功发码」 -->
          <div v-if="mailEnabled === false" class="mail-service-notice" role="note">
            <b>邮件服务暂未开启：</b>平台当前未配置邮件通道，<b>无法发送重置验证码邮件</b>。
            请直接使用下方「备用方式」（用户名 + 注册邮箱 + 新密码）重置。若账号未绑定邮箱、忘记注册邮箱或忘记用户名，已无法自助找回，请联系管理员邮箱
            <a href="mailto:1181264839@qq.com">1181264839@qq.com</a> 线下核验后由管理员代设临时密码（登录后请尽快在个人中心修改）。
          </div>
          <!-- v1.104.0：找回方式双模式 —— 邮箱验证码（推荐）优先，三要素核验降级为备用 -->
          <div class="filter-chips" style="margin-bottom: 14px;">
            <button type="button" :class="{ active: forgotMode === 'code' }" @click="switchForgotMode('code')">邮箱验证码</button>
            <button type="button" :class="{ active: forgotMode === 'legacy' }" @click="switchForgotMode('legacy')">备用方式</button>
          </div>

          <template v-if="forgotMode === 'code'">
            <div class="field">
              <label>用户名</label>
              <div class="input-wrap">
                <input v-model="codeForm.username" type="text" placeholder="请输入需要找回的用户名" autocomplete="username" />
              </div>
            </div>
            <div class="field">
              <label>验证码（发到注册邮箱，10 分钟有效）</label>
              <div class="input-wrap">
                <input v-model="codeForm.code" type="text" inputmode="numeric" maxlength="6"
                  placeholder="6 位数字验证码" autocomplete="one-time-code" style="letter-spacing: 4px;" />
                <button type="button" class="pwd-toggle" style="width: auto; padding: 0 10px; font-size: 12px;"
                  :disabled="sendingCode || codeCountdown > 0"
                  @click="handleSendCode">
                  {{ sendingCode ? '发送中…' : codeCountdown > 0 ? `${codeCountdown}s` : '发送验证码' }}
                </button>
              </div>
              <span v-if="codeSent" class="field-ok">已发送到 {{ codeSentTo }}，请查收（可能进入垃圾邮件）</span>
              <p v-else class="submit-hint">验证码仅发送至已完成验证的注册邮箱，10 分钟有效；未收到请先检查垃圾邮件箱</p>
            </div>
            <div class="field">
              <label>新密码（6–64 位）</label>
              <div class="input-wrap">
                <input v-model="codeForm.newPassword" type="password" placeholder="请输入新密码" autocomplete="new-password" />
              </div>
            </div>
            <div class="field">
              <label>确认新密码</label>
              <div class="input-wrap">
                <input v-model="codeForm.confirmPassword" type="password" placeholder="请再次输入新密码" autocomplete="new-password" />
              </div>
            </div>
            <button type="submit" class="btn-submit" :disabled="loading">
              <span v-if="loading" class="spinner"></span>
              {{ loading ? '提交中...' : '重置密码' }}
            </button>
            <p v-if="codeFormError" class="field-error" role="alert">{{ codeFormError }}</p>
            <p class="submit-hint">已验证邮箱需先获取验证码；当邮件服务未配置或邮箱未验证时，请使用「备用方式」重置</p>
          </template>

          <template v-else>
            <div class="field">
              <label>用户名</label>
              <div class="input-wrap">
                <input v-model="forgotForm.username" type="text" placeholder="请输入需要找回的用户名" autocomplete="username" />
              </div>
            </div>
            <div class="field">
              <label>注册邮箱</label>
              <div class="input-wrap">
                <input v-model="forgotForm.email" type="email" placeholder="请输入注册时绑定的邮箱" autocomplete="email" />
              </div>
            </div>
            <div class="field">
              <label>新密码（6–64 位）</label>
              <div class="input-wrap">
                <input v-model="forgotForm.newPassword" type="password" placeholder="请输入新密码" autocomplete="new-password" />
              </div>
            </div>
            <div class="field">
              <label>确认新密码</label>
              <div class="input-wrap">
                <input v-model="forgotForm.confirmPassword" type="password" placeholder="请再次输入新密码" autocomplete="new-password" />
              </div>
            </div>
            <button type="submit" class="btn-submit" :disabled="loading">
              <span v-if="loading" class="spinner"></span>
              {{ loading ? '提交中...' : '重置密码' }}
            </button>
          </template>
        </form>

        <!-- 页脚入口：找回密码是独立页面（v1.93.0），这里只留「回登录」一条出路，
             不再和注册表单混在同一张卡片里 -->
        <p v-if="isForgotPage" class="auth-foot">
          <button class="link-btn" @click="router.push('/login')">← 返回登录</button>
        </p>
        <p v-else class="auth-foot">
          {{ activeTab === 'login' ? '还没有账号？' : '已有账号？' }}
          <button class="link-btn" @click="activeTab = activeTab === 'login' ? 'register' : 'login'">
            {{ activeTab === 'login' ? '立即注册' : '去登录' }}
          </button>
          <template v-if="route.query.redirect">
            <span class="foot-sep" aria-hidden="true">·</span>
            <button type="button" class="link-btn" @click="router.push('/jobs')">先逛逛招聘广场</button>
          </template>
        </p>
      </div>
    </section>

    <!-- 法务/帮助弹窗（问题8）：注册条款《用户协议》《隐私政策》点开同一份内容，
         与页脚 App.vue 共享同一状态（utils/legalDialog.ts） -->
    <LegalDialog v-model:visible="legalDialogVisible" :type="legalDialogType" />
  </div>
</template>

<script setup lang="ts">

import { ref, computed, onMounted, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import LegalDialog from '../components/LegalDialog.vue'
import { legalDialogVisible, legalDialogType, openLegalDialog } from '../utils/legalDialog'

/**
 * 忘记密码（v1.93.0）：从「登录/注册卡片里的第三个 Tab」改成独立页面 `/forgot-password`。
 * 原先它和注册共用同一张卡片，注册分支又写成 v-else，于是两道表单同时渲染、
 * 上下叠成一大坨；入口也从表单内的跳转改为真正的路由跳转，浏览器返回键才有意义。
 */
function onForgotPassword() {
  lastError.value = ''
  router.push('/forgot-password')
}
import api, { getErrMessage, isColdStartError } from '../api'
import { setAuth, clearAuth } from '../auth'
import { cancelWake, ensureAwake, isBackendKnownReady, prewarmBackend, wakeState } from '../utils/backendWake'
import { SESSION_EXPIRED_FLAG } from '../utils/sessionGuard'
import { safeRedirect } from '../utils/safeRedirect'
import { validatePassword } from '../utils/passwordPolicy'

const router = useRouter()
const route = useRoute()
const activeTab = ref<'login' | 'register'>(route.path === '/register' ? 'register' : 'login')

// QA 反馈（2026-12-12）：注册复用 /login 路由导致浏览器标题恒为「登录」、注册页无法直达分享。
// tab ↔ 路由双向同步：点「注册」tab 时 URL 变为 /register（标题随之变为「注册」），
// 浏览器前进/后退也同步 tab 状态，/register 可直接分享给新用户。
watch(activeTab, (tab) => {
  const target = tab === 'register' ? '/register' : '/login'
  if (route.path !== target && route.path !== '/forgot-password') {
    router.replace(target)
  }
})
watch(() => route.path, (path) => {
  if (path === '/register') {
    activeTab.value = 'register'
  } else if (path === '/login') {
    activeTab.value = 'login'
  }
})

/** 当前是否在独立的「找回密码」页（/forgot-password） */
const isForgotPage = computed(() => route.path === '/forgot-password')
const pageTitle = computed(() =>
  isForgotPage.value ? '找回密码' : activeTab.value === 'login' ? '欢迎回来' : '创建账号'
)
const pageSubtitle = computed(() => {
  if (isForgotPage.value) return '通过注册邮箱核验身份并重置密码'
  if (route.query.redirect && activeTab.value === 'login') {
    return '登录后可保存简历分析记录、同步投递看板与面试历史'
  }
  return activeTab.value === 'login' ? '登录后继续你的面试准备' : '注册后即可开始使用'
})
const agreeTerms = ref(false)
const loading = ref(false)
const loginForm = ref({ username: '', password: '' })
const regForm = ref({ username: '', password: '', email: '' })
const forgotForm = ref({ username: '', email: '', newPassword: '', confirmPassword: '' })

/**
 * 会话过期提示（v1.66.18）：由 utils/sessionGuard 跳转时带 `?expired=1`。
 * 用 route.query 派生而非快照，保证直接访问 /login（无该参数）时不误显示。
 */
const sessionExpired = computed(() => {
  const q = route.query[SESSION_EXPIRED_FLAG]
  return (Array.isArray(q) ? q[0] : q) === '1'
})

/** 带 redirect 但未过期：说明「访问受保护页需登录」，而不是误报「登录已过期」 */
const loginRequiredTip = computed(() =>
  !isForgotPage.value && !!route.query.redirect && !sessionExpired.value,
)

/** v2.3.0（M08）：账号快速切换提示（?switch=1） */
const switchTip = computed(() => {
  const q = route.query.switch
  const on = (Array.isArray(q) ? q[0] : q) === '1'
  if (!on) return ''
  let from = ''
  try { from = sessionStorage.getItem('offergo_switch_from') || '' } catch { from = '' }
  return from ? `已退出「${from}」，请使用其他账号登录（切换后原账号需重新登录）` : '已退出当前账号，请使用其他账号登录'
})

const mailEnabled = ref<boolean | null>(null)
let mailAutoSwitched = false

function switchForgotMode(mode: 'code' | 'legacy') {
  forgotMode.value = mode
  lastError.value = ''
  codeFormError.value = ''
  codeSent.value = false
}

async function loadMailCapability() {
  try {
    const r = (await api.get('/api/auth/mail-capability')) as unknown as { enabled?: boolean }
    mailEnabled.value = r?.enabled !== false
    if (mailEnabled.value === false && !mailAutoSwitched) {
      mailAutoSwitched = true
      forgotMode.value = 'legacy'
    }
  } catch {
    mailEnabled.value = null
  }
}

// 新增交互状态
const showLoginPwd = ref(false)
const showRegPwd = ref(false)
const rememberMe = ref(false)
const lastError = ref('')
/** 自助找回成功的时间（非空即渲染留痕横幅，安全审计 S5） */
const resetNotice = ref('')
/**
 * 切换登录 / 注册 / 找回密码时清掉上一条错误（P1-9）。
 * 此前「用户名或密码错误」会一直挂在注册表单顶部，与当前操作完全无关。
 */
watch(activeTab, () => { lastError.value = '' })

/**
 * 冷启动提示：由共享唤醒器状态（backendWake）驱动，而非仅在某次请求失败后才出现。
 * - 应用启动（main.ts）与登录页挂载都会触发预热，用户输入账号密码的时间通常已覆盖冷启动
 * - 预热进行中或失败时在表单上展示实时进度，避免"点了登录没反应"的观感
 *
 * 2026-09-22 修正：实测冷启动 338s / 355s（≈6 分钟，最慢超过 8 分钟也出现过），
 * 此前的文案写"约需 1-2 分钟"会让用户在 2 分钟后以为程序坏了。现按真实区间给预期，
 * 并把「网络不通」与「后端仍在启动」分开表述——后者占绝大多数，提示"检查网络"是误导。
 */
const coldStartHint = computed(() => wakeState.status === 'probing' || wakeState.status === 'failed')
const wakeElapsedSec = computed(() => Math.round(wakeState.elapsedMs / 1000))
const coldStartMessage = computed(() => {
  const waited = wakeElapsedSec.value
  if (wakeState.status === 'failed') {
    if (wakeState.errorKind === 'ratelimited') {
      return `请求触发了站点限流/安全验证（已等待 ${waited}s）。请稍候片刻，或刷新页面完成浏览器验证后再试`
    }
    if (wakeState.errorKind === 'network') {
      return `无法连接后端服务（已等待 ${waited}s），请检查网络后点击「继续等待」`
    }
    return `后端服务仍在启动中（已等待 ${waited}s）。免费实例冷启动通常 1–3 分钟、最慢可能超过 8 分钟，点击「继续等待」即可，已填内容不会丢失`
  }
  return `后端服务正在启动（免费实例冷启动通常 1–3 分钟，最慢可能超过 8 分钟）${
    waited > 0 ? `，已等待 ${waited}s` : ''
  }，请保持页面打开…`
})

/**
 * 是否展示重试按钮：
 * - 有真实错误（lastError）
 * - 或唤醒本身失败（wakeState.status === 'failed'）
 *
 * 后者此前没有入口，用户只能刷新页面重来，等于把已等待的几分钟全部作废。
 */
const showRetry = computed(() => !!lastError.value || wakeState.status === 'failed')
/** 重试按钮文案：后端还在启动时用「继续等待」，语义上更贴近实际发生的动作 */
const retryLabel = computed(() =>
  wakeState.status === 'failed' && wakeState.errorKind !== 'network' ? '继续等待' : '重试'
)

// 表单校验
const isUsernameValid = computed(() => /^[A-Za-z0-9_\u4e00-\u9fa5]{2,32}$/.test(regForm.value.username))
/**
 * 用户名行内错误必须指向**具体**违反的规则（v1.106.1）。
 * 此前不论长度不足 2 位还是超 32 位，都提示「只能包含中文、字母、数字和下划线」，
 * 用户按提示改字符集却仍然提交不了。
 */
const regUsernameError = computed(() => {
  const u = regForm.value.username
  if (!u) return regSubmitted.value ? '请输入用户名（2-32 位）' : ''
  if (/[^A-Za-z0-9_\u4e00-\u9fa5]/.test(u)) return '用户名只能包含中文、字母、数字和下划线'
  if (u.length < 2) return '用户名至少 2 个字符'
  if (u.length > 32) return '用户名不能超过 32 个字符'
  return ''
})
/** 用户点击过一次提交后才展示「空密码」字段级错误，避免一进页面就飘红 */
const regSubmitted = ref(false)
const isEmailValid = computed(() => !regForm.value.email || /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(regForm.value.email))
/**
 * 密码即时校验：长度先拦，再走后端同款强度规则。
 * 只在用户已经输入后才展示，避免一进页面就满屏飘红。
 */
const regPasswordError = computed(() => {
  const p = regForm.value.password
  if (!p) return regSubmitted.value ? '请输入密码（至少 6 位）' : ''
  if (p.length < 6) return '密码至少 6 位'
  if (p.length > 64) return '密码长度不能超过 64 位'
  return validatePassword(p, regForm.value.username) ?? ''
})
const isFormValid = computed(() =>
  isUsernameValid.value &&
  !regPasswordError.value &&
  regForm.value.password.length >= 6 &&
  isEmailValid.value
)

/** 动态缺失项清单（中文自然语言，直接展示给用户） */
const regMissingItems = computed<string[]>(() => {
  const list: string[] = []
  const u = regForm.value.username.trim()
  if (!u) list.push('填写用户名')
  else if (!isUsernameValid.value) list.push(regUsernameError.value || '修正用户名格式')
  if (!regForm.value.password) list.push('设置密码')
  else if (regPasswordError.value) list.push(regPasswordError.value)
  if (regForm.value.email && !isEmailValid.value) list.push('修正邮箱格式（或清空选填邮箱）')
  if (!agreeTerms.value) list.push('勾选同意《用户协议》和《隐私政策》')
  return list
})

// 加载记住的用户名 + 触发冷启动预热
onMounted(() => {
  const saved = localStorage.getItem('rememberedUsername')
  if (saved) {
    loginForm.value.username = saved
    rememberMe.value = true
  }
  // 挂载即预热：让后端在用户输入账号密码期间开始启动（main.ts 已先发起，此处为幂等补充）
  if (!isBackendKnownReady()) {
    prewarmBackend()
  }
  // GitHub OAuth 入口可用性（v1.105.x）：后端未配置 client_id/secret 时返回 enabled:false
  loadGithubAvailability()
  if (isForgotPage.value) loadMailCapability()
})

watch(isForgotPage, (v) => {
  if (v) {
    loadMailCapability()
  } else {
    lastError.value = ''
  }
})

// ── GitHub OAuth 登录（v1.105.x，缺失功能清单 #3）──
const githubEnabled = ref(false)
/** v2.2.6（体验审计 P2）：区分「后端明确未启用」与「探测请求失败」——
 *  后者只说明本次请求没成功（冷启动/网络波动），应给用户可见的降级提示与重试入口，
 *  而不是静默隐藏按钮让用户以为平台没有第三方登录。 */
const githubProbeFailed = ref(false)

async function loadGithubAvailability() {
  try {
    const data = (await api.get('/api/auth/oauth/github/url')) as unknown as { enabled?: boolean }
    githubEnabled.value = !!data?.enabled
    githubProbeFailed.value = false // 请求成功（无论 enabled 真假）：后端已应答，无需降级提示
  } catch {
    githubEnabled.value = false // 探测失败按无 OAuth 处理，不影响账号密码登录
    // 仅在后端已确认就绪时提示「探测失败」；冷启动等待中由既有唤醒流程兜底，不重复打扰
    githubProbeFailed.value = isBackendKnownReady()
  }
}

/** 跳转 GitHub 授权页；redirect 参数原样带回回调页，登录成功后仍回原页面 */
function startGithubLogin() {
  api.get('/api/auth/oauth/github/url').then((data) => {
    const url = (data as unknown as { authorizeUrl?: string })?.authorizeUrl
    if (!url) {
      ElMessage.error('GitHub 登录暂不可用')
      return
    }
    const redirect = String(route.query.redirect || '')
    window.location.href = redirect ? `${url}&redirect=${encodeURIComponent(redirect)}` : url
  }).catch(() => ElMessage.error('GitHub 登录暂不可用'))
}

/** 登录/注册成功后跳转：redirect 必须收敛为站内路径，防止开放重定向 */
function redirectAfterAuth() {
  router.push(safeRedirect(route.query.redirect, window.location.origin))
}

/**
 * 认证请求：先确认后端已就绪再发送；仍失败且判定为冷启动时，唤醒后重试一次。
 *
 * 为什么登录不走 api 拦截器的通用重放：登录/注册是 POST，通用重放会带来重复提交风险，
 * 因此这里显式控制——只在「后端明显未就绪（冷启动）」这一确定未送达的场景下重试一次。
 *
 * 2026-09-22：唤醒预算已提升到 8 分钟（实测冷启动 338s / 355s，且最慢超过 8 分钟的情况
 * 也出现过），因此正常情况下这一轮等待就能等到后端就绪，用户不必再手动点一次。
 */
async function authWithRetry(url: string, payload: unknown): Promise<unknown> {
  // 预热未完成时先等就绪，避免白白耗尽 AUTH_TIMEOUT 后才提示失败
  if (!isBackendKnownReady()) {
    const awake = await ensureAwake()
    if (!awake) {
      throw new Error(wakeFailureMessage())
    }
  }
  try {
    return await api.post(url, payload)
  } catch (e: unknown) {
    if (!isColdStartError(e)) throw e
    // 冷启动导致的失败：再等一轮（对已在启动中的实例是追加预算，不会清零重来）后重试一次
    const awake = await ensureAwake()
    if (!awake) {
      throw new Error(wakeFailureMessage())
    }
    return await api.post(url, payload)
  }
}

/** 唤醒未成功时的文案：区分「网络不通」与「后端还在启动」，后者占绝大多数 */
function wakeFailureMessage(): string {
  if (wakeState.errorKind === 'ratelimited') {
    return '站点限流或安全验证尚未解除，请稍候重试；若浏览器出现验证页，完成验证后刷新即可'
  }
  if (wakeState.errorKind === 'network') {
    return '无法连接后端服务，请检查网络后点击「继续等待」'
  }
  return `后端服务启动超时（已等待 ${Math.round(wakeState.elapsedMs / 1000)}s）。后端可能仍在启动，点击「继续等待」可继续等待`
}

async function handleLogin() {
  if (loading.value) return // 防双触发：回车与表单 submit 同时触发时兜底
  // QA（2026-12-29 P2）：登录表单错误统一只走表单上方常驻内联错误条，不再叠加同文案 toast
  if (!loginForm.value.username?.trim() || !loginForm.value.password) {
    lastError.value = '请填写用户名和密码'
    return
  }
  loading.value = true
  lastError.value = ''
  try {
    const token = await authWithRetry('/api/auth/login', loginForm.value) as unknown as string
    setAuth(token, loginForm.value.username)
    // 记住用户名
    if (rememberMe.value) {
      localStorage.setItem('rememberedUsername', loginForm.value.username)
    } else {
      localStorage.removeItem('rememberedUsername')
    }
    ElMessage.success('登录成功')
    redirectAfterAuth()
  } catch (e: unknown) {
    lastError.value = getErrMessage(e, '登录失败')
  } finally { loading.value = false }
}

async function handleForgotReset() {
  lastError.value = ''
  const { username, email, newPassword, confirmPassword } = forgotForm.value
  if (!username.trim() || !email.trim() || !newPassword) {
    lastError.value = '请填写用户名、注册邮箱和新密码（确认密码也需填写）'
    return
  }
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim())) {
    lastError.value = '注册邮箱格式不正确，请检查是否包含 @ 与域名'
    return
  }
  if (newPassword !== confirmPassword) {
    lastError.value = '两次输入的新密码不一致'
    return
  }
  const weakReason = validatePassword(newPassword, username.trim())
  if (weakReason) {
    lastError.value = weakReason
    return
  }
  loading.value = true
  try {
    await api.post('/api/auth/reset-password', {
      username: username.trim(),
      email: email.trim(),
      newPassword,
    })
    afterResetSuccess(username.trim())
  } catch (e: unknown) {
    lastError.value = getErrMessage(e, '重置密码失败')
  } finally {
    loading.value = false
  }
}

/** 重置成功的公共收尾（S5：清本机凭据 + 登录页留痕） */
function afterResetSuccess(username: string) {
  ElMessage.success('密码重置成功，请使用新密码登录')
  clearAuth()
  resetNotice.value = new Date().toLocaleString('zh-CN', {
    year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit',
  })
  loginForm.value.username = username
  loginForm.value.password = ''
  forgotForm.value = { username: '', email: '', newPassword: '', confirmPassword: '' }
  codeForm.value = { username: '', code: '', newPassword: '', confirmPassword: '' }
  router.push('/login')
}

// ── 邮箱验证码链路（v1.104.0，缺失功能清单 #2） ─────────────────────────
const forgotMode = ref<'code' | 'legacy'>('code')
const codeForm = ref({ username: '', code: '', newPassword: '', confirmPassword: '' })
const codeSent = ref(false)
const codeSentTo = ref('')
const codeCountdown = ref(0)
const sendingCode = ref(false)
const codeFormError = ref('')
let codeTimer: ReturnType<typeof setInterval> | undefined

function startCodeCountdown() {
  codeCountdown.value = 60
  if (codeTimer) clearInterval(codeTimer)
  codeTimer = setInterval(() => {
    codeCountdown.value--
    if (codeCountdown.value <= 0 && codeTimer) {
      clearInterval(codeTimer)
      codeTimer = undefined
    }
  }, 1000)
}

async function handleSendCode() {
  const { username } = codeForm.value
  codeFormError.value = ''
  lastError.value = ''
  codeSent.value = false
  if (!username.trim()) {
    codeFormError.value = '请先填写需要找回的用户名，再点击发送验证码'
    return
  }
  if (mailEnabled.value === false) {
    codeFormError.value = '当前邮件服务未开启，无法发送验证码邮件。请点击上方「备用方式」直接重置。'
    return
  }
  sendingCode.value = true
  try {
    const data = (await api.post('/api/auth/forgot-password-code', {
      username: username.trim(),
    })) as unknown as { sent?: boolean; cooldown?: boolean; emailMasked?: string; reason?: string }
    const mask = (data?.emailMasked || '').trim()
    // 严防假成功：只有后端明确真实发出（sent=true 且非占位掩码）才展示「已发送」
    const isRealSent = data?.sent === true && !!mask && !mask.includes('@***')
    if (!isRealSent) {
      codeFormError.value = '验证码邮件未发出（账号不存在、邮箱未验证或邮件通道异常），请改用「备用方式」重置'
      return
    }
    if (data.cooldown) {
      codeSentTo.value = mask
      codeFormError.value = `距离上次发送不足 60 秒，请直接查收最近一封发往 ${mask} 的邮件（未重新发送新邮件）`
      startCodeCountdown()
      ElMessage.info(codeFormError.value)
      return
    }
    codeSent.value = true
    codeSentTo.value = mask
    startCodeCountdown()
    ElMessage.success(`验证码已发送到 ${mask}，10 分钟内有效（如未收到请查垃圾邮件）`)
  } catch (e: unknown) {
    const msg = getErrMessage(e, '发送验证码失败，请稍后重试或改用「备用方式」')
    codeFormError.value = msg
  } finally {
    sendingCode.value = false
  }
}

async function handleResetByCode() {
  lastError.value = ''
  const { username, code, newPassword, confirmPassword } = codeForm.value
  codeFormError.value = ''
  if (!username.trim() || !code.trim() || !newPassword || !confirmPassword) {
    codeFormError.value = '请完整填写用户名、6 位验证码、新密码与确认密码'
    return
  }
  if (!/^\d{6}$/.test(code.trim())) {
    codeFormError.value = '验证码格式不正确：应为 6 位数字'
    return
  }
  if (newPassword !== confirmPassword) {
    codeFormError.value = '两次输入的新密码不一致，请重新核对'
    return
  }
  const weakReason = validatePassword(newPassword, username.trim())
  if (weakReason) {
    codeFormError.value = weakReason
    return
  }
  loading.value = true
  try {
    await api.post('/api/auth/reset-password-code', {
      username: username.trim(),
      code: code.trim(),
      newPassword,
    })
    afterResetSuccess(username.trim())
  } catch (e: unknown) {
    lastError.value = getErrMessage(e, '重置密码失败')
  } finally {
    loading.value = false
  }
}

async function handleRegister() {
  if (loading.value) return // 防双触发：回车与表单 submit 同时触发时兜底
  regSubmitted.value = true
  // 未填完 / 未勾协议也可点击提交：一次性列清缺失项（内联提示，不叠 toast）
  if (regMissingItems.value.length) {
    lastError.value = '完成以下步骤后即可注册：' + regMissingItems.value.join('；')
    return
  }
  loading.value = true
  lastError.value = ''
  try {
    const token = await authWithRetry('/api/auth/register', regForm.value) as unknown as string
    setAuth(token, regForm.value.username)
    ElMessage.success('注册成功')
    redirectAfterAuth()
  } catch (e: unknown) {
    lastError.value = getErrMessage(e, '注册失败')
  } finally { loading.value = false }
}
</script>

<style scoped>
.auth-page {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(400px, 1fr);
  margin: 0;
  align-items: center;
  background: var(--wb-hero);
  border-radius: var(--radius-2xl);
  padding: clamp(16px, 3vw, 40px);
}
.aside-content { text-align: center; padding: 24px; }
.auth-aside {
  align-self: stretch;
  background: linear-gradient(var(--wb-hero) 36%, transparent 72%),
              url(../assets/summit.webp) 85% bottom / auto 57% no-repeat;
  border-radius: var(--radius-xl);
}
.aside-content { padding-top: 10%; }
.aside-title { margin: 16px 0; font: 750 clamp(32px, 3vw, 44px)/1.25 var(--font-title); letter-spacing: -.04em; }
.aside-desc { color: var(--c-text-secondary); line-height: 1.8; }
.auth-main { min-width: 0; width: 100%; }
@media (max-width: 1180px) {
  .auth-page { display: block; padding: 0; background: transparent; }
  .auth-page .auth-aside { display: none; }
}
.auth-card {
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-xl);
  padding: 40px;
  width: 100%;
  margin: auto;
  max-width: 460px;
  box-shadow: var(--shadow-sm);
}

.card-header {
  margin-bottom: 24px;
}

.card-header h1 {
  font-family: var(--font-title);
  font-size: 24px;
  font-weight: 700;
  color: var(--c-text);
  margin: 0 0 6px;
  letter-spacing: -0.3px;
}

.card-header p {
  font-size: 14px;
  color: var(--c-text-secondary);
  margin: 0;
}

/* tab-switch：底部下划线式切换 */
.tab-switch {
  display: flex;
  border-bottom: 1px solid var(--c-border);
  margin-bottom: 24px;
  gap: 0;
}

.tab-switch button {
  position: relative;
  padding: 10px 20px;
  font-size: 14px;
  font-weight: 500;
  color: var(--c-text-secondary);
  background: transparent;
  border: none;
  cursor: pointer;
  transition: color var(--transition-fast);
  font-family: inherit;
  margin-bottom: -1px;
}

.tab-switch button:hover {
  color: var(--c-text);
}

/* active：深绿下划线 + 深绿文字 */
.tab-switch button.active {
  color: var(--brand-primary);
  font-weight: 600;
}

.tab-switch button.active::after {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 2px;
  background: var(--brand-primary);
}

/* 会话过期提示（v1.66.18）：与 tab-switch 之间的过渡留白由 tab-switch 的 margin-bottom 提供。
   颜色一律走既有告警令牌（--c-warning / --c-warning-light / --c-warning-border 在明暗两套主题下均有定义）。
   ⚠️ 切勿写成 `var(--令牌, 写死颜色)`：令牌若未定义，兜底会**静默生效**，暗色下直接破版
   （v1.66.5 的设计门禁 designGuards.test.ts 会拦下这种写法）。 */
.session-expired-tip {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 14px;
  margin-bottom: 20px;
  font-size: 13px;
  line-height: 1.5;
  color: var(--c-warning);
  background: var(--c-warning-light);
  border: 1px solid var(--c-warning-border);
  border-radius: var(--radius-md);
}
.session-expired-tip svg {
  flex: 0 0 auto;
}

.mail-service-notice {
  padding: 10px 14px;
  margin-bottom: 14px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--c-text);
  background: var(--c-warning-light);
  border: 1px solid var(--c-warning-border);
  border-radius: var(--radius-md);
}
.mail-service-notice a {
  color: var(--brand-primary);
}

.auth-error-tip {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 14px;
  margin-bottom: 20px;
  font-size: 13px;
  line-height: 1.5;
  color: var(--c-danger);
  background: var(--c-danger-light);
  border: 1px solid var(--c-danger-border);
  border-radius: var(--radius-md);
}
.auth-error-tip svg {
  flex: 0 0 auto;
}

/* 密码修改留痕（S5）：用中性/信息色而不是成功色 ——
   它同时是一条「若并非本人操作请立即处置」的告警，绿色会让用户当成喜报划过。 */
.auth-reset-notice {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  padding: 10px 14px;
  margin-bottom: 20px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--c-text-secondary);
  background: var(--c-bg-alt);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
}
.auth-reset-notice svg {
  flex: 0 0 auto;
  margin-top: 2px;
  color: var(--c-text-tertiary);
}
.auth-reset-notice b {
  color: var(--c-text);
}

/* 无条件安全提示（S5）：放在密码框下方做 helper 文本。
   刻意不做成第三个顶部横幅 —— 登录页已有 lastError 与 resetNotice 两个区块，
   再加一个常驻横幅会立刻变成「壁纸」，谁都不会再读。 */
.auth-security-hint {
  margin: -8px 0 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--c-text-tertiary);
}

/* 折叠式安全提示：summary 中性常驻，细节展开才显示（QA 反馈：完整文案对新用户突兀） */
.auth-security-hint summary {
  cursor: pointer;
  user-select: none;
  color: var(--c-text-tertiary);
  transition: color var(--transition-fast);
}

.auth-security-hint summary:hover {
  color: var(--c-text-secondary);
}

.auth-security-hint p {
  margin: 6px 0 0;
  padding: 8px 10px;
  border-radius: var(--radius-sm);
  background: var(--c-bg-alt);
}

.auth-security-hint a {
  color: var(--brand-primary);
}

.auth-form {
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.field label {
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text);
}

.hint {
  color: var(--c-text-tertiary);
  font-weight: 400;
  font-size: 12px;
}

.input-wrap {
  position: relative;
  display: flex;
  align-items: center;
}

.input-icon {
  position: absolute;
  left: 12px;
  color: var(--c-text-tertiary);
  pointer-events: none;
  z-index: 1;
}

/* 表单输入框：边框 + 聚焦时变深绿 + 暖灰背景 */
.input-wrap input {
  width: 100%;
  padding: 11px 14px 11px 40px;
  font-size: 14px;
  font-family: var(--font-sans);
  color: var(--c-text);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  outline: none;
  transition: border-color var(--transition-fast), background var(--transition-fast);
}

/* 带密码切换按钮的输入框：右侧留空间 */
.input-wrap:has(.pwd-toggle) input {
  padding-right: 40px;
}

.input-wrap input::placeholder {
  color: var(--c-text-tertiary);
}

.input-wrap input:focus {
  border-color: var(--brand-primary);
  background: var(--c-bg-alt);
}

.input-wrap:focus-within .input-icon {
  color: var(--brand-primary);
}

/* ── 密码显示切换按钮 ── */
.pwd-toggle {
  position: absolute;
  right: 10px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  background: transparent;
  border: none;
  border-radius: var(--radius-sm);
  color: var(--c-text-tertiary);
  cursor: pointer;
  transition: color var(--transition-fast), background var(--transition-fast);
  z-index: 1;
}

.pwd-toggle:hover {
  color: var(--brand-primary);
  background: var(--brand-primary-light);
}

/* ── 字段行（记住用户名 + 链接） ── */
.field-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: -4px;
}

.remember-me {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  /* 阶段三实测：整行点击区仅 21px 高；标签本身可点，抬到 48px 触控标准 */
  min-height: 48px;
  cursor: pointer;
  font-size: 13px;
  color: var(--c-text-secondary);
  font-weight: 400;
}

/* v1.97.0：复选框改为主题化自绘。
 * 此前用原生 checkbox + accent-color：深色主题下未勾选时是纯白方块，
 * 在 #14100d 的卡片上亮得刺眼，且与全站圆角/发丝边框体系割裂。 */
/* 注册条款链接（问题8）：协议名可点击打开法务弹窗，样式融入行内文本 */
.agree-link {
  padding: 0;
  border: none;
  background: none;
  font: inherit;
  color: var(--brand-primary);
  cursor: pointer;
  text-decoration: underline;
  text-underline-offset: 2px;
}
.agree-link:hover { color: var(--brand-primary-hover); }
.agree-link:focus-visible { outline: 2px solid var(--brand-primary); outline-offset: 2px; }
.remember-me input[type="checkbox"],
.agree-terms input[type="checkbox"] {
  appearance: none;
  -webkit-appearance: none;
  width: 16px;
  height: 16px;
  flex: 0 0 16px;
  margin: 0;
  border: 1px solid var(--c-border-strong);
  border-radius: var(--radius-sm);
  background: var(--c-surface-elevated);
  cursor: pointer;
  display: inline-grid;
  place-content: center;
  transition: background-color var(--transition-fast), border-color var(--transition-fast);
}

.remember-me input[type="checkbox"]::after,
.agree-terms input[type="checkbox"]::after {
  content: '';
  width: 8px;
  height: 4px;
  border-left: 2px solid var(--c-on-primary);
  border-bottom: 2px solid var(--c-on-primary);
  transform: rotate(-45deg) translateY(-1px) scale(0);
  transition: transform var(--transition-fast);
}

.remember-me input[type="checkbox"]:checked,
.agree-terms input[type="checkbox"]:checked {
  background: var(--brand-primary);
  border-color: var(--brand-primary);
}

.remember-me input[type="checkbox"]:checked::after,
.agree-terms input[type="checkbox"]:checked::after {
  transform: rotate(-45deg) translateY(-1px) scale(1);
}

.remember-me input[type="checkbox"]:focus-visible,
.agree-terms input[type="checkbox"]:focus-visible {
  outline: 2px solid var(--brand-primary);
  outline-offset: 2px;
}

/* ── 字段错误提示 ── */
.field-error {
  display: block;
  font-size: 12px;
  color: var(--c-danger);
  margin-top: 2px;
}

/* ── 找回方式切换 chips（v1.104.0） ── */
.filter-chips { display: flex; gap: 8px; }
.filter-chips button { padding: 7px 16px; font-size: 13px; color: var(--c-text); background: transparent; border: 1px solid var(--c-border); border-radius: var(--radius-full); cursor: pointer; transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast); }
.filter-chips button:hover { border-color: var(--brand-primary); color: var(--brand-primary); }
.filter-chips button.active { background: var(--brand-primary); border-color: var(--brand-primary); color: var(--c-on-primary); }

/* ── 发送成功提示 ── */
.field-ok {
  display: block;
  font-size: 12px;
  color: var(--c-success);
  margin-top: 2px;
}

/* ── 提交按钮禁用原因 ── */
.submit-hint {
  margin: 0 0 8px;
  font-size: 12px;
  /* v1.99.0：从弱化的三级灰提到强调色——线上实测用户把「按钮不可点」误判成
     用户名规则问题（真实原因是没勾协议），提示必须足够醒目 */
  color: var(--c-warning);
  text-align: center;
}

/* ── 冷启动提示（v4：琥珀浅底编辑风） ── */
.cold-start-hint {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  background: var(--c-accent-soft);
  border: 1px solid var(--c-accent-line);
  border-radius: var(--radius-md);
  color: var(--c-accent-hover);
  font-size: 12px;
  line-height: 1.5;
  animation: pulse-hint 2s ease-in-out infinite;
}

.cold-start-hint svg {
  flex-shrink: 0;
  color: var(--c-accent);
}

@keyframes pulse-hint {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.75; }
}

/* ── 重试按钮 ── */
.btn-retry, .btn-stop-wait {
  padding: 10px;
  font-size: 14px;
  font-weight: 500;
  color: var(--brand-primary);
  background: transparent;
  border: 1px solid var(--brand-primary);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  font-family: inherit;
}

.btn-retry:hover {
  background: var(--brand-primary-light);
}

/* 提交按钮：深墨绿实色背景，hover 加深 */
/* v1.105.x：GitHub OAuth 登录入口 */
.oauth-divider {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 14px 0 4px;
  font-size: 12px;
  color: var(--c-text-tertiary);
}

.oauth-divider::before,
.oauth-divider::after {
  content: '';
  flex: 1;
  height: 1px;
  background: var(--c-border-light);
}

.btn-github {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 12px;
  font-size: 14px;
  font-weight: 600;
  color: var(--c-text);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: background var(--transition-fast), border-color var(--transition-fast);
}

.btn-github:hover {
  background: var(--c-bg-alt);
  border-color: var(--c-border);
}

.btn-github:focus-visible {
  outline: 2px solid var(--brand-primary);
  outline-offset: 2px;
}

.btn-submit {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  margin-top: 8px;
  padding: 12px;
  font-size: 15px;
  font-weight: 600;
  color: var(--c-on-primary);
  background: var(--brand-primary);  border: none;
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: background var(--transition-fast);
  font-family: inherit;
}

.btn-submit:hover:not(:disabled) {
  background: var(--brand-primary-hover);
}

.btn-submit:active:not(:disabled) {
  background: var(--brand-primary-active);
}

.btn-submit:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.spinner {
  display: inline-block;
  width: 14px;
  height: 14px;
  /* R10-F09：随主题翻转（同 AdminView 的 .spinner） */
  border: 2px solid color-mix(in srgb, currentColor 40%, transparent);
  border-top-color: currentColor;
  border-radius: 50%;
  animation: spin 0.6s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

.auth-foot {
  margin-top: 24px;
  text-align: center;
  font-size: 13px;
  color: var(--c-text-secondary);
}

.link-btn {
  background: transparent;
  border: none;
  color: var(--brand-primary);
  font-weight: 600;
  cursor: pointer;
  padding: 0;
  font-size: 13px;
  font-family: inherit;
  transition: color var(--transition-fast);
}

.link-btn:hover {
  color: var(--brand-primary-hover);
  text-decoration: underline;
}

/* v2.2.6：GitHub 探测失败降级提示 */
.oauth-degraded {
  margin-top: 10px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--c-text-tertiary);
}
.oauth-degraded .link-btn {
  margin-left: 4px;
}

/* v2.2.7：登录锁定规则前置提示 */
.login-lock-hint {
  margin: -4px 0 10px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--c-text-tertiary);
}

/* ── 响应式 ── */
@media (max-width: 1023px) {
  .auth-aside {
    flex: 0 0 38%;
  }
  .aside-content {
    padding: 32px;
  }
  .aside-title {
    font-size: 32px;
  }
}

@media (max-width: 768px) {
  .auth-aside {
    display: none;
  }
  /* v1.93.0：卡片内的 .mobile-brand 不再出现 —— 它在设计之初是给「没有顶部导航」的
     场景准备的回退品牌位，而现在所有认证页都带导航栏，同一个 logo 会在首屏出现两次，
     还额外吃掉 60px 高度。 */
  .auth-main {
    padding: 24px 20px 32px;
    background: var(--c-bg);
  }
  .auth-card {
    padding: 28px 24px;
    box-shadow: var(--shadow-sm);
    border: 1px solid var(--c-border);
  }
}

@media (max-width: 480px) {
  .auth-card {
    padding: 24px 20px;
    border-radius: var(--radius-lg);
  }
}
</style>
