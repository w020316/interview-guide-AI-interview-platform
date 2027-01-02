<template>
  <el-config-provider :locale="zhCn">
    <div class="app-wrapper" :class="{ compact: collapsed }">
      <a class="skip-main" href="#workspace-main">跳到正文</a>
      <!-- 离线横幅（第三批 D）：仅离线时出现，克制、不遮挡导航 -->
      <div v-if="!isOnline" class="offline-banner" role="status" aria-live="polite">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M3 3l18 18 M8.5 16.5a5 5 0 0 1 7 0 M5 12.5a10 10 0 0 1 4-2.4 M2 8.8A15 15 0 0 1 9 6 M14 7a15 15 0 0 1 8 5 M12 20h.01"
            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
        <span>当前处于离线状态：已加载的页面仍可浏览，AI 分析、搜索与保存暂不可提交；恢复网络后横幅会自动消失。若网络正常但仍请求失败，通常是后端首次唤醒（约 1–3 分钟），请稍后重试。</span>
      </div>

      <!-- 弱网提示横幅：Network Information API 检测到慢速网络时显示，可手动关闭 -->
      <div v-else-if="showWeakBanner" class="weak-banner" role="status" aria-live="polite">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <circle cx="12" cy="12" r="9" stroke="currentColor" stroke-width="2"/>
          <path d="M12 7v5l3 2" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
        </svg>
        <span>当前网络较慢（弱网环境）：AI 长耗时请求与岗位加载可能需要更久，建议保持页面打开、避免重复点击；请求失败时会保留你已填写或已加载的内容。</span>
        <button type="button" class="weak-banner-close" aria-label="关闭弱网提示" @click="weakDismissed = true">知道了</button>
      </div>

      <!-- 新版本横幅（v1.66.4）：更新入口此前只在页脚，用户几乎看不到 ——
           实测有用户跨 4 个版本仍卡在旧包上（PWA prompt 模式的更新必须由用户触发，
           但「藏在页脚的入口」等于没有）。提到顶部与离线横幅同域，仍需主动点击才刷新，
           不违反「绝不静默刷新、不打断作答」的既有约定。 -->
      <div v-if="needRefresh" class="update-banner" role="status" aria-live="polite">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M20.5 12a8.5 8.5 0 1 1-2.5-6 M20.5 3.5v5h-5"
            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
        <span>有新版本可用</span>
        <button class="update-banner-action" @click="applyUpdate">立即刷新</button>
        <button class="update-banner-close" aria-label="稍后再说" @click="dismissUpdate">
          <svg width="13" height="13" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path d="M6 6l12 12 M18 6L6 18" stroke="currentColor" stroke-width="2"
              stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
        </button>
      </div>

      <!-- 全局服务降级横幅（v2.3.0 · Q01/Q03/M03）：后端唤醒中 / 429 限流 / 网络连续失败
           时只出现这一条统一横幅（含倒计时、自动探测与重试入口），取代此前满屏重复 toast -->
      <ServiceDegradedBanner />

      <!-- 顶部导航栏 -->
      <header ref="navRef" class="navbar" :class="{ scrolled }" @focusout="onFocusOut">
        <div class="nav-inner">
          <aside class="rail">
          <router-link
            class="nav-brand"
            to="/"
            role="link"
            tabindex="0"
            aria-label="返回首页"
          >
            <img class="peak-logo" src="/favicon.svg" alt="" width="38" height="38" />
            <div class="brand-text-wrap">
              <span class="brand-text">OfferGo</span>
            </div>
          </router-link>

          <!-- 主菜单（桌面端）：主导航 + 分组下拉，替代此前 13 项平铺 -->
          <nav class="nav-menu" aria-label="主导航">
            <span class="nav-caption" aria-hidden="true">工作空间</span>
            <router-link
              v-for="item in primaryNav" :title="item.label"
              :key="item.to"
              :to="item.to"
              class="nav-link"
              :class="{ active: isActive(item) }"
            >
              <svg width="15" height="15" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path :d="ICONS[item.icon]" stroke="currentColor" stroke-width="2"
                  stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
              <span>{{ item.to === '/' ? '工作台' : item.label }}</span>
              <!-- M4 角标：未完成的 AI 任务数（口径见 utils/taskBadge.ts，只表达「还有事在跑」） -->
              <span
                v-if="item.to === '/interview' && taskBadgeCount > 0"
                class="nav-badge"
                :aria-label="`有 ${taskBadgeCount} 个 AI 任务正在进行`"
              >{{ taskBadgeCount }}</span>
            </router-link>

            <span class="nav-divider" aria-hidden="true" />
            <span class="nav-caption" aria-hidden="true">求职助手</span>

            <router-link v-for="item in pinnedTools" :key="item.to" :to="item.to"
              class="nav-link" :class="{ active: isActive(item) }" :title="item.label">
              <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path :d="ICONS[item.icon]" stroke="currentColor" stroke-width="1.8"
                  stroke-linecap="round" stroke-linejoin="round" />
              </svg>
              <span>{{ item.to === '/agent' ? 'AI 助手' : item.label }}</span>
            </router-link>
            <div class="nav-dropdown tools-group">
              <button
                class="nav-link nav-trigger" title="求职工具"
                :class="{ active: toolsActive }"
                type="button"
                aria-haspopup="true"
                :aria-expanded="openMenu === 'tools'"
                @click="onClickMenu('tools')"
              >
                <svg width="15" height="15" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                  <path :d="ICONS.grid" stroke="currentColor" stroke-width="2"
                    stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
                <span>求职工具</span>
                <svg class="chev" :class="{ open: openMenu === 'tools' }" width="12" height="12"
                  viewBox="0 0 24 24" fill="none" aria-hidden="true">
                  <path :d="ICONS.chevron" stroke="currentColor" stroke-width="2.5"
                    stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
              </button>
              <transition name="drop">
                <div v-if="openMenu === 'tools'" class="dropdown-panel tools-panel" role="menu">
                  <router-link
                    v-for="t in otherTools"
                    :key="t.to"
                    :to="t.to"
                    class="dd-item"
                    :class="{ active: isActive(t) }"
                    role="menuitem"
                  >
                    <span class="dd-ico">
                      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                        <path :d="ICONS[t.icon]" stroke="currentColor" stroke-width="2"
                          stroke-linecap="round" stroke-linejoin="round"/>
                      </svg>
                    </span>
                    <span class="dd-text">
                      <b>{{ t.label }}</b>
                      <em>{{ t.desc }}</em>
                    </span>
                  </router-link>
                </div>
              </transition>
            </div>
          </nav>

          <button class="nav-link help-entry" type="button" title="帮助中心" @click="openLegalDialog('faq')">
            <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0M9 9a3 3 0 1 1 4 3c-1 .5-1 1-1 2m0 3v.1" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/>
            </svg>
            <span>帮助中心</span>
          </button>
          </aside>

          <div class="nav-actions" :class="{ signed: authState.token }">
            <router-link to="/" class="pocket-logo" aria-label="返回首页">
              <img src="/favicon.svg" width="32" height="32" alt="">OfferGo
            </router-link>
            <button class="fold" type="button" :aria-label="collapsed ? '展开侧栏' : '收起侧栏'" @click="collapsed = !collapsed">
              <svg viewBox="0 0 24 24" width="20" height="20" fill="none" aria-hidden="true">
                <path d="M5 3.5h14a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-13a2 2 0 0 1 2-2M9 4v16" stroke="currentColor" stroke-width="1.8"/>
              </svg>
            </button>
            <span class="place">{{ place }}</span>
            <router-link to="/calendar" class="top-date">
              <svg viewBox="0 0 24 24" fill="none" width="17" height="17" aria-hidden="true">
                <path d="M4 5h16v16H4zM8 3v4m8-4v4M4 10h16" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round" stroke-linecap="round"/>
              </svg>{{ dateLabel }}
            </router-link>
            <button
              class="theme-toggle"
              :aria-label="theme === 'dark' ? '切换到浅色模式' : '切换到深色模式'"
              :title="theme === 'dark' ? '切换到浅色模式' : '切换到深色模式'"
              @click="toggleTheme"
            >
              <svg v-if="theme === 'dark'" width="16" height="16" viewBox="0 0 24 24" fill="none">
                <path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9z M12 3v2 M12 19v2 M3 12h2 M17 12h2 M5.6 5.6l1.4 1.4 M17 17l1.4 1.4 M5.6 18.4L7 17"
                  stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
              <svg v-else width="16" height="16" viewBox="0 0 24 24" fill="none">
                <path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z"
                  stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
            </button>

            <template v-if="authState.token">
              <!-- 我的任务常驻入口（M-07，v1.113.0）：此前只藏在头像下拉菜单里 -->
              <button class="theme-toggle tasks-btn" type="button" aria-label="我的任务" title="我的任务" @click="showMyTasks">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                  <path d="M9 11l3 3 8-8 M20 12v7a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h9"
                    stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
                <span v-if="taskBadgeCount > 0" class="notif-badge">{{ taskBadgeCount > 9 ? '9+' : taskBadgeCount }}</span>
              </button>
              <!-- 站内通知铃铛（v1.103.0，缺失功能清单 #5）：未读角标 + 最近 10 条 -->
              <div class="nav-dropdown notif-dd">
                <button class="theme-toggle bell-btn" type="button"
                  aria-label="站内通知"
                  title="站内通知：面试日程提醒、投递状态回执与收藏截止提醒（点击查看）"
                  :aria-expanded="notifOpen"
                  @click.stop="toggleNotif">
                  <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                    <path d="M18 8a6 6 0 1 0-12 0c0 7-3 9-3 9h18s-3-2-3-9 M13.7 21a2 2 0 0 1-3.4 0"
                      stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                  </svg>
                  <span v-if="notifUnread > 0" class="notif-badge">{{ notifUnread > 9 ? '9+' : notifUnread }}</span>
                </button>
                <transition name="drop">
                  <div v-if="notifOpen" class="dropdown-panel notif-panel" role="menu">
                    <div class="notif-head">
                      <b>通知</b>
                      <span class="notif-head-actions">
                        <button v-if="notifUnread > 0" class="btn-link" type="button" @click.stop="markAllNotif">全部已读</button>
                        <button v-if="notifItems.length" class="btn-link" type="button" @click.stop="clearAllNotif">清空</button>
                      </span>
                    </div>
                    <div v-if="!notifItems.length" class="notif-empty">暂无通知</div>
                    <div v-else class="notif-list">
                      <!-- v2.3.0（Q13/M04）：每条通知补齐「已读 / 删除」独立操作，不再只能点进详情或全部已读 -->
                      <div v-for="n in notifItems" :key="n.id" class="notif-row" :class="{ unread: !n.read }">
                        <button class="notif-item"
                          :class="{ unread: !n.read }" type="button" @click.stop="openNotif(n)">
                          <span class="notif-dot" aria-hidden="true"></span>
                          <span class="notif-body">
                            <b class="notif-title">{{ n.title }}</b>
                            <span v-if="n.body" class="notif-text">{{ n.body }}</span>
                            <span class="notif-time">{{ fmtNotifTime(n.createdAt) }}</span>
                          </span>
                        </button>
                        <span class="notif-acts">
                          <button v-if="!n.read" class="notif-act" type="button"
                            :aria-label="`标记「${n.title}」为已读`" @click.stop="markNotifRead(n)">已读</button>
                          <button class="notif-act danger" type="button"
                            :aria-label="`删除通知「${n.title}」`" @click.stop="removeNotif(n)">删除</button>
                        </span>
                      </div>
                    </div>
                  </div>
                </transition>
              </div>

              <div class="nav-dropdown" @mouseenter="onEnter('user')" @mouseleave="onLeave">
                <button
                  class="user-chip"
                  type="button"
                  aria-haspopup="true"
                  :title="authState.username || undefined"
                  :aria-expanded="openMenu === 'user'"
                  @click="onClickMenu('user')"
                >
                  <span class="user-avatar">{{ userInitial }}</span>
                  <span class="user-name">{{ authState.username }}</span>
                  <svg class="chev" :class="{ open: openMenu === 'user' }" width="12" height="12"
                    viewBox="0 0 24 24" fill="none" aria-hidden="true">
                    <path :d="ICONS.chevron" stroke="currentColor" stroke-width="2.5"
                      stroke-linecap="round" stroke-linejoin="round"/>
                  </svg>
                </button>
                <transition name="drop">
                  <div v-if="openMenu === 'user'" class="dropdown-panel user-panel" role="menu">
                    <div class="dd-user-head">
                      <span class="user-avatar lg">{{ userInitial }}</span>
                      <span class="dd-user-meta">
                        <b :title="authState.username">{{ authState.username }}</b>
                        <em>{{ isAdmin() ? '管理员' : '普通用户' }}</em>
                      </span>
                    </div>
                    <router-link to="/profile" class="dd-item compact" role="menuitem">
                      <span class="dd-ico">
                        <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                          <path :d="ICONS.user" stroke="currentColor" stroke-width="2"
                            stroke-linecap="round" stroke-linejoin="round"/>
                        </svg>
                      </span>
                      <span class="dd-text"><b>个人中心</b></span>
                    </router-link>
                    <button class="dd-item compact" type="button" role="menuitem" @click="showMyTasks">
                      <span class="dd-ico">
                        <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                          <path d="M9 11l3 3 8-8 M20 12v7a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h9"
                            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                        </svg>
                      </span>
                      <span class="dd-text"><b>我的任务</b></span>
                    </button>
                    <router-link v-if="isAdmin()" to="/admin" class="dd-item compact" role="menuitem">
                      <span class="dd-ico">
                        <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                          <path :d="ICONS.settings" stroke="currentColor" stroke-width="2"
                            stroke-linecap="round" stroke-linejoin="round"/>
                        </svg>
                      </span>
                      <span class="dd-text"><b>管理后台</b></span>
                    </router-link>
                    <div class="dd-sep" />
                    <!-- v2.3.0（M08）：账号快速切换 —— 退出当前账号并直达登录页切换其它账号 -->
                    <button class="dd-item compact" type="button" role="menuitem" data-switch-account @click="switchAccount">
                      <span class="dd-ico">
                        <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                          <path d="M16 3l5 5-5 5M21 8H9a5 5 0 0 0-5 5v1M8 21l-5-5 5-5M3 16h12a5 5 0 0 0 5-5V10"
                            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                        </svg>
                      </span>
                      <span class="dd-text"><b>切换账号</b></span>
                    </button>
                    <button class="dd-item compact danger" type="button" role="menuitem" @click="logout">
                      <span class="dd-ico">
                        <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                          <path :d="ICONS.logout" stroke="currentColor" stroke-width="2"
                            stroke-linecap="round" stroke-linejoin="round"/>
                        </svg>
                      </span>
                      <span class="dd-text"><b>退出登录</b></span>
                    </button>
                  </div>
                </transition>
              </div>
            </template>
            <template v-else>
              <button class="btn-login" @click="router.push('/login')">登录</button>
              <button class="btn-register" @click="router.push('/register')">免费注册</button>
            </template>

            <!-- 移动端菜单开关（≤1023px 时替代横向滚动菜单）
                 ⚠️ 图标必须走 SVG，不能再用三个空 <span> 画横杠：
                 空 span 没有内容宽度，只能靠父级 flex 的 align-items:stretch
                 隐式拉伸成 26px 长的横杠。一旦引擎/UA 把它解析成 center/start
                 （iOS 微信 WebView 真机实测：整个按钮退化成一片空白方框），
                 而它是移动端唯一的导航入口，用户根本不会去点。
                 SVG 用 currentColor，与月亮/头像等图标走同一条渲染路径，
                 不依赖任何布局特性，从根上消除这类静默失效。 -->
              <button
                class="menu-toggle"
                :class="{ open: mobileOpen }"
                type="button"
                :aria-label="mobileOpen ? '关闭菜单' : '打开菜单'"
                :title="mobileOpen ? '收起全部功能菜单' : '打开全部功能菜单（含求职工具与个人中心）'"
              :aria-expanded="mobileOpen"
              @click.stop="mobileOpen = !mobileOpen"
            >
              <svg v-if="!mobileOpen" class="mt-icon" width="20" height="20" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M3.5 6.5h17M3.5 12h17M3.5 17.5h17" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
              </svg>
              <svg v-else class="mt-icon" width="20" height="20" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M6 6l12 12M18 6L6 18" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
              </svg>
            </button>
          </div>
        </div>

        <!-- 移动端抽屉菜单：按职能分组，替代此前的「13 项横向滚动」 -->
        <transition name="drawer">
          <div v-if="mobileOpen" class="mobile-drawer">
            <template v-for="g in mobileGroups" :key="g.title">
              <p class="md-title">{{ g.title }}</p>
              <div class="md-grid" :class="{ 'is-single': g.items.length === 1 }">
                <router-link
                  v-for="it in g.items"
                  :key="it.to"
                  :to="it.to"
                  class="md-item"
                  :class="{ active: isActive(it) }"
                >
                  <svg width="17" height="17" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                    <path :d="ICONS[it.icon]" stroke="currentColor" stroke-width="2"
                      stroke-linecap="round" stroke-linejoin="round"/>
                  </svg>
                  <span>{{ it.label }}</span>
                  <span
                    v-if="it.to === '/interview' && taskBadgeCount > 0"
                    class="nav-badge"
                    :aria-label="`有 ${taskBadgeCount} 个 AI 任务正在进行`"
                  >{{ taskBadgeCount }}</span>
                </router-link>
              </div>
            </template>

            <!-- 移动端额外入口：顶部折叠/隐藏入口的明确落点指引 -->
            <template v-if="authState.token">
              <p class="md-title">任务与消息</p>
              <div class="md-grid">
                <button class="md-item md-btn" type="button" @click="openMobileNotif">
                  <svg width="17" height="17" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                    <path d="M18 8a6 6 0 1 0-12 0c0 7-3 9-3 9h18s-3-2-3-9 M13.7 21a2 2 0 0 1-3.4 0" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                  </svg>
                  <span>站内通知<template v-if="notifUnread > 0">（{{ notifUnread }}）</template></span>
                </button>
                <button class="md-item md-btn" type="button" @click="showMyTasks">
                  <svg width="17" height="17" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                    <path d="M9 11l3 3 8-8 M20 12v7a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2h9" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                  </svg>
                  <span>我的任务</span>
                </button>
              </div>
            </template>
            <p class="md-title">帮助与版本</p>
            <div class="md-grid">
              <button class="md-item md-btn" type="button" @click="openMobileHelp('faq')">
                <svg width="17" height="17" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                  <path d="M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0M9 9a3 3 0 1 1 4 3c-1 .5-1 1-1 2m0 3v.1" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/>
                </svg>
                <span>帮助中心 / FAQ</span>
              </button>
              <button class="md-item md-btn" type="button" @click="openMobileChangelog">
                <svg width="17" height="17" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                  <path d="M12 2L2 7l10 5 10-5-10-5z M2 17l10 5 10-5 M2 12l10 5 10-5" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
                <span>版本更新 v{{ CURRENT_VERSION }}</span>
              </button>
            </div>

          </div>
        </transition>

        <!-- 阅读进度条（v1.76.4）：随页面滚动铺满导航底部。
             只动 transform: scaleX（合成层，零重排），滚动关联由 VueUse useScroll 提供。 -->
        <div class="scroll-progress" :style="{ transform: `scaleX(${readProgress})` }" aria-hidden="true" />
      </header>

      <!-- 移动端底部「工具」面板（C09，v2.2.8）：把藏在汉堡抽屉里的核心入口提上来，
           AI 助手 / 知识库 / 学习中心 / 个人中心一步直达 -->
      <transition name="sheet">
        <div v-if="mobileToolsOpen" class="mobile-sheet-layer">
          <div class="scrim" @click="mobileToolsOpen = false"></div>
          <section
            id="mobile-tools-sheet"
            class="mobile-tools-sheet"
            role="dialog"
            aria-modal="true"
            aria-label="全部工具"
          >
            <header class="mts-head">
              <div>
                <p class="mts-title">全部工具</p>
                <p class="mts-sub">AI 助手、知识库、学习成长与账户入口，一步直达</p>
              </div>
              <button type="button" class="mts-close" aria-label="关闭全部工具" @click="mobileToolsOpen = false">
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                  <path d="M6 6l12 12M18 6L6 18" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
                </svg>
              </button>
            </header>
            <template v-for="g in mobileToolGroups" :key="g.title">
              <p class="md-title">{{ g.title }}</p>
              <div class="md-grid" :class="{ 'is-single': g.items.length === 1 }">
                <router-link
                  v-for="it in g.items"
                  :key="it.to"
                  :to="it.to"
                  class="md-item"
                  :class="{ active: isActive(it) }"
                  @click="mobileToolsOpen = false"
                >
                  <svg width="17" height="17" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                    <path :d="ICONS[it.icon]" stroke="currentColor" stroke-width="2"
                      stroke-linecap="round" stroke-linejoin="round"/>
                  </svg>
                  <span>{{ it.label }}</span>
                </router-link>
              </div>
            </template>
            <p class="md-title">帮助与版本</p>
            <div class="md-grid">
              <button class="md-item md-btn" type="button" @click="openMobileHelp('faq')">
                <svg width="17" height="17" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                  <path d="M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0M9 9a3 3 0 1 1 4 3c-1 .5-1 1-1 2m0 3v.1" stroke="currentColor" stroke-width="1.8" stroke-linecap="round"/>
                </svg>
                <span>帮助中心 / FAQ</span>
              </button>
              <button class="md-item md-btn" type="button" @click="openMobileChangelog">
                <svg width="17" height="17" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                  <path d="M12 2L2 7l10 5 10-5-10-5z M2 17l10 5 10-5 M2 12l10 5 10-5" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                </svg>
                <span>版本更新 v{{ CURRENT_VERSION }}</span>
              </button>
            </div>
          </section>
        </div>
      </transition>

      <!-- 移动端高频入口：独立底部导航，抽屉继续承载其余工具与账户功能 -->
      <nav class="mobile-tabbar" aria-label="常用功能">
        <router-link
          v-for="item in mobileTabs"
          :key="item.to + item.label"
          :to="item.to"
          class="mobile-tab"
          :class="{ active: isActive(item) }"
          :aria-current="isActive(item) ? 'page' : undefined"
        >
          <svg width="19" height="19" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path :d="ICONS[item.icon]" stroke="currentColor" stroke-width="1.8"
              stroke-linecap="round" stroke-linejoin="round" />
          </svg>
          <span>{{ mobileLabelOf(item) }}</span>
        </router-link>
        <button
          type="button"
          class="mobile-tab mobile-tab-btn"
          :class="{ active: mobileToolsOpen }"
          :aria-expanded="mobileToolsOpen"
          aria-controls="mobile-tools-sheet"
          :aria-label="mobileToolsOpen ? '关闭全部工具' : '打开全部工具（AI 助手、知识库、学习中心等）'"
          @click="mobileToolsOpen = !mobileToolsOpen"
        >
          <svg width="19" height="19" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path :d="ICONS.grid" stroke="currentColor" stroke-width="1.8"
              stroke-linecap="round" stroke-linejoin="round" />
          </svg>
          <span>工具</span>
        </button>
      </nav>

      <!-- 主内容区
           RouteErrorBoundary：页面级渲染异常在这里被接住并给出可操作的兜底页，
           而不是把 <main> 留成空白（v1.76.1，起因见组件内注释） -->
      <main id="workspace-main" class="main-content" tabindex="-1">
        <RouteErrorBoundary>
          <router-view v-slot="{ Component }">
            <component :is="Component" />
          </router-view>
        </RouteErrorBoundary>
      </main>

      <!-- 页脚
           渲染时机见 script 中的 chromeReady：等首个路由内容挂载后再出现，
           避免「页脚先落在视口底部、内容到达后又被推走」造成的整页位移。 -->
      <footer v-if="chromeReady" class="app-footer">
        <div class="footer-inner">
          <div class="footer-brand">
            <img class="peak-logo" src="/favicon.svg" alt="" width="38" height="38" />
            <span>OfferGo</span>
          </div>
          <p class="footer-desc">为下一场面试，认真准备。AI 生成内容仅供参考。</p>
          <!-- v1.93.0 移动端修复：版权与链接拆成两层 flex 容器。
               此前是一段行内文字后面跟 6 个 48px 高的胶囊按钮，靠 margin-left 挤在一起，
               窄屏换行后行与行之间没有 gap（还带着 -4px 负边距），实测 390 宽下
               两行按钮直接叠在一起，看起来像一堆错位的标签。 -->
          <div class="footer-copy">
            <span class="footer-copyright">© 2026 OfferGo · MIT License</span>
            <div class="footer-links">
              <button type="button" class="version-link" @click="openLegalDialog('terms')">用户协议</button>
              <button type="button" class="version-link" @click="openLegalDialog('privacy')">隐私政策</button>
              <button type="button" class="version-link" @click="openLegalDialog('faq')">帮助与 FAQ</button>
              <button type="button" class="version-link" @click="openLegalDialog('feedback')">意见反馈</button>
              <button type="button" class="version-link" @click="openLegalDialog('about')">关于我们</button>
              <button type="button" class="version-link" @click="openChangelog">
                v{{ CURRENT_VERSION }}
                <!-- v1.34.1（UX P2-3）：存在未读更新时给一个轻量红点提示，
                     替代「首访直接弹模态框遮挡首屏」的打扰式提醒 -->
                <span v-if="hasUnreadChangelog" class="version-dot" aria-label="有更新" />
              </button>
              <!-- PWA 新版本提示（第三批 D）：prompt 模式，用户主动点击才刷新，
                   绝不静默打断作答；无更新时不占位 -->
              <button
                v-if="needRefresh"
                class="update-link"
                :aria-label="'有新版本可用，点击刷新'"
                @click="applyUpdate"
              >
                <span class="update-dot" aria-hidden="true" />
                有新版本，点击刷新
              </button>
            </div>
          </div>
        </div>
      </footer>

      <!-- 版本更新弹窗 -->
      <ChangelogDialog v-model:visible="showChangelog" @unread-change="hasUnreadChangelog = $event" />
      <!-- 全局意见反馈弹窗（P2-04，v2.2.0）：支持游客免登录提交 -->
      <FeedbackDialog v-model:visible="feedbackDialogVisible" />
      <!-- 页脚法务/帮助弹窗（v2.2.3 重设计）：结构化文档排版，支持 Esc / 点遮罩关闭 -->
      <LegalDialog v-model:visible="legalDialogVisible" :type="legalDialogType" />

      <!-- 全局 AI 任务中心（N3）：进行中 / 完成通知，常驻右下角，视图零改动 -->
      <AiTaskCenter />
      <!-- 我的任务抽屉（M4）：任务历史、取消、跳回对应页面 -->
      <MyTasksDrawer />
    </div>
  </el-config-provider>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useScroll, useResizeObserver } from '@vueuse/core'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { ElMessage, ElMessageBox } from 'element-plus'
import { authState, clearAuth, isAdmin } from './auth'
import { logoutRequestConfig } from './utils/logout'
import api from './api'
import ChangelogDialog from './components/ChangelogDialog.vue'
import FeedbackDialog from './components/FeedbackDialog.vue'
import LegalDialog from './components/LegalDialog.vue'
import type { LegalDocType } from './components/LegalDialog.vue'
import { feedbackDialogVisible, openFeedbackDialog } from './utils/feedbackDialog'
import {
  legalDialogVisible as sharedLegalDialogVisible,
  legalDialogType as sharedLegalDialogType,
  openLegalDialog as sharedOpenLegalDialog,
} from './utils/legalDialog'
import AiTaskCenter from './components/AiTaskCenter.vue'
import MyTasksDrawer from './components/MyTasksDrawer.vue'
import RouteErrorBoundary from './components/RouteErrorBoundary.vue'
import ServiceDegradedBanner from './components/ServiceDegradedBanner.vue'
import { CURRENT_VERSION } from './changelog'
import { theme, toggleTheme as toggle } from './theme'
import { ICONS, primaryNav, toolNav, buildMobileGroups, buildMobileTabbar, buildMobileToolSheet, mobileLabelOf } from './navigation'
import type { NavItem } from './navigation'
import { needRefresh, applyUpdate, dismissUpdate } from './utils/pwa'
import { isOnline } from './utils/onlineStatus'
import { isWeakNetworkInfo, type ConnectionLike } from './utils/networkQuality'
import { startTaskBadgeWatcher, taskBadgeCount } from './utils/taskBadge'
import { openTaskDrawer } from './utils/myTasks'

const router = useRouter()
const route = useRoute()
const showChangelog = ref(false)
/** 存在未读更新（首访或版本变化）：仅显示小红点，不自动弹窗打断首屏 */
const hasUnreadChangelog = ref(false)

/* ─────────────────────────────────────────────────────────────
   导航结构（v1.37.0 导航栏重构 / v1.48.0 抽出配置）
   问题：此前 13 个入口全部平铺，1440px 下已贴边、1280px 下换行挤压，
   且「智能体/求职诊断/投递看板/学习中心/历史记录/知识库」属于同一职能层级，
   平铺后没有任何信息层级，用户扫视成本高。
   解决：主导航只保留高频入口，其余「求职过程工具」收进分组下拉
   （带图标 + 一句话说明），账户相关操作收进头像下拉。
   v1.48.0：配置抽到 src/navigation.ts（便于单测），并调整
   「招聘广场 → 投递看板」相邻、`/job` 显示名改为「JD 拆解」。
   ───────────────────────────────────────────────────────────── */

/** 下拉面板开合状态：'' | 'tools' | 'user' */
const openMenu = ref<'' | 'tools' | 'user'>('')
const mobileOpen = ref(false)
/** 移动端底部「工具」面板开合（C09）：与汉堡抽屉互斥，避免两层浮层叠加 */
const mobileToolsOpen = ref(false)
const scrolled = ref(false)
const navRef = ref<HTMLElement | null>(null)

const userInitial = computed(() => (authState.username || '?').charAt(0).toUpperCase())

/** 下拉触发器激活态：其下任一子项命中当前路由 */
const collapsed = ref(false)
const pinnedTools = toolNav.filter(item => ['/agent', '/learning', '/history', '/knowledge'].includes(item.to))
const otherTools = toolNav.filter(item => !pinnedTools.includes(item))
const place = computed(() => route.path === '/' ? '工作台' :
  [...primaryNav, ...toolNav].find(isActive)?.label || ({ '/profile': '个人中心', '/admin': '管理后台' } as Record<string, string>)[route.path] || 'OfferGo')
const dateLabel = new Intl.DateTimeFormat('zh-CN', {year:'numeric', month:'long', day:'numeric', weekday:'long'}).format(new Date()).replace('星期','  星期')
const toolsActive = computed(() => otherTools.some((t) => isActive(t)))
// 当前路由属于折叠分组内的工具时默认展开分组，让用户一进页面就看到所在位置
if (toolsActive.value) openMenu.value = 'tools'

function isActive(item: NavItem): boolean {
  const p = route.path
  if (item.to === '/resume') return p === '/resume' || p === '/resume/history'
  if (item.match) return item.match.includes(p)
  if (item.exact) return p === item.to
  return p === item.to || p.startsWith(item.to + '/')
}

/* ── 下拉交互：桌面 hover 打开、触屏点击切换、外部点击/ESC 关闭 ── */
let hoverTimer: ReturnType<typeof setTimeout> | undefined
/** 是否支持 hover（区分桌面与触屏，避免触屏上「tap 开后无法关闭」） */
function hoverable(): boolean {
  return typeof window !== 'undefined'
    && typeof window.matchMedia === 'function'
    && window.matchMedia('(hover: hover)').matches
}

function onEnter(name: 'tools' | 'user') {
  if (!hoverable()) return
  if (hoverTimer) clearTimeout(hoverTimer)
  notifOpen.value = false
  openMenu.value = name
}

function onLeave() {
  if (!hoverable()) return
  if (hoverTimer) clearTimeout(hoverTimer)
  hoverTimer = setTimeout(() => { openMenu.value = '' }, 160)
}

function onClickMenu(name: 'tools' | 'user') {
  // 求职工具在桌面侧栏中是内联可折叠分组：点击必须能展开也能收起（原先 hoverable 下只开不关）
  if (name === 'tools' || !hoverable()) {
    openMenu.value = openMenu.value === name ? '' : name
    return
  }
  if (openMenu.value !== name) openMenu.value = name
}

function closeMenu() {
  openMenu.value = ''
}

function onDocClick(e: MouseEvent) {
  if (notifOpen.value) {
    const target = e.target as Node | null
    if (navRef.value && target && !navRef.value.contains(target)) notifOpen.value = false
  }
  if (!openMenu.value) return
  const target = e.target as Node | null
  if (navRef.value && target && !navRef.value.contains(target)) closeMenu()
}

function onFocusOut(e: FocusEvent) {
  const next = e.relatedTarget as Node | null
  if (navRef.value && next && !navRef.value.contains(next)) {
    closeMenu()
    notifOpen.value = false
  }
}
function onKeydown(e: KeyboardEvent) {
  if (e.key !== 'Escape') return
  notifOpen.value = false
  if (openMenu.value) closeMenu()
  if (mobileOpen.value) mobileOpen.value = false
  if (mobileToolsOpen.value) mobileToolsOpen.value = false
}

function onScroll() {
  scrolled.value = window.scrollY > 4
}

/** 移动端抽屉分组：按职能而非平铺（逻辑见 navigation.ts，便于双身份单测） */
const mobileGroups = computed(() => buildMobileGroups({
  loggedIn: !!authState.token,
  admin: isAdmin(),
}))
const mobileTabs = computed(() => buildMobileTabbar())
const mobileToolGroups = computed(() => buildMobileToolSheet({
  loggedIn: !!authState.token,
  admin: isAdmin(),
}))

// 路由切换后收起所有浮层，避免「跳转后下拉仍悬在页面上」
watch(() => route.path, () => {
  closeMenu()
  notifOpen.value = false
  mobileOpen.value = false
  mobileToolsOpen.value = false
})

/* ── 站内通知（v1.103.0，缺失功能清单 #5）──
 * 登录后立即拉一次 + 60s 轮询未读数；面板打开时刷新最近 10 条。
 * 轮询失败静默——通知是增强能力，不打扰用户也不产生错误弹窗噪音。 */
interface NotifItem {
  id: number
  type: string
  title: string
  body?: string | null
  link?: string | null
  read: boolean
  createdAt: string
}
const notifOpen = ref(false)
const notifItems = ref<NotifItem[]>([])
const notifUnread = ref(0)
let notifTimer: ReturnType<typeof setInterval> | undefined

async function refreshNotifications() {
  if (!authState.token) return
  try {
    const data = (await api.get('/api/notifications', { params: { limit: 10 } })) as unknown as {
      unread?: number
      items?: NotifItem[]
    }
    notifItems.value = Array.isArray(data?.items) ? data.items : []
    notifUnread.value = Number(data?.unread) || 0
  } catch { /* 轮询失败静默 */ }
}

function toggleNotif() {
  notifOpen.value = !notifOpen.value
  if (notifOpen.value) refreshNotifications()
}

async function openNotif(n: NotifItem) {
  if (!n.read) {
    try {
      await api.put(`/api/notifications/${n.id}/read`)
      n.read = true
      notifUnread.value = Math.max(0, notifUnread.value - 1)
    } catch { /* 标记失败不阻断跳转 */ }
  }
  notifOpen.value = false
  if (n.link) router.push(n.link)
}

async function markAllNotif() {
  try {
    await api.put('/api/notifications/read-all')
    notifItems.value.forEach((n) => { n.read = true })
    notifUnread.value = 0
  } catch { /* 失败静默，下次轮询会同步 */ }
}

/** v2.3.0（M04）：单条标记已读（不跳转详情） */
async function markNotifRead(n: NotifItem) {
  if (n.read) return
  try {
    await api.put(`/api/notifications/${n.id}/read`)
    n.read = true
    notifUnread.value = Math.max(0, notifUnread.value - 1)
  } catch {
    ElMessage.error('标记已读失败，请稍后重试')
  }
}

/** v2.3.0（M04）：删除单条通知 */
async function removeNotif(n: NotifItem) {
  try {
    await api.delete(`/api/notifications/${n.id}`)
    notifItems.value = notifItems.value.filter((x) => x.id !== n.id)
    if (!n.read) notifUnread.value = Math.max(0, notifUnread.value - 1)
  } catch {
    ElMessage.error('删除通知失败，请稍后重试')
  }
}

/** v2.3.0（M04）：清空全部通知（带确认，说明不可恢复） */
async function clearAllNotif() {
  try {
    await ElMessageBox.confirm(
      `将删除全部 ${notifItems.value.length} 条以上通知（含已读），删除后不可恢复。`,
      '清空通知',
      { type: 'warning', confirmButtonText: '清空', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  try {
    const res = (await api.delete('/api/notifications')) as unknown as { removed?: number }
    notifItems.value = []
    notifUnread.value = 0
    ElMessage.success(`已清空 ${res?.removed ?? 0} 条通知`)
  } catch {
    ElMessage.error('清空通知失败，请稍后重试')
  }
}

function fmtNotifTime(iso: string): string {
  const d = new Date(iso)
  return Number.isNaN(d.getTime())
    ? iso
    : d.toLocaleString('zh-CN', { hour12: false, month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })
}

function startNotifWatcher(): () => void {
  refreshNotifications()
  notifTimer = setInterval(refreshNotifications, 60_000)
  return () => {
    if (notifTimer) clearInterval(notifTimer)
    notifTimer = undefined
  }
}
let stopNotif: (() => void) | null = null

/* ── 阅读进度（v1.76.4）──
 * 进度 = 已滚动 / 可滚动总高。
 * 分母用 ResizeObserver 在**内容高度变化时**重算，而不是每个滚动帧读一次
 * scrollHeight —— 后者会强制同步布局，正好破坏「滚动 60fps」这条底线。
 * 视觉上只动 transform: scaleX，合成层内完成，不参与重排。 */
const { y: scrolledY } = useScroll(window)
const scrollableH = ref(0)
const readProgress = computed(() => {
  if (scrollableH.value <= 0) return 0
  return Math.min(1, Math.max(0, scrolledY.value / scrollableH.value))
})

function measureScrollable() {
  scrollableH.value = Math.max(0, document.documentElement.scrollHeight - window.innerHeight)
}

useResizeObserver(document.body, measureScrollable)
watch(() => route.path, () => nextTick(measureScrollable))

/**
 * 页脚渲染时机（2026-10-30 阶段五遗留项）。
 *
 * <p>实测证据：移动端 CLS 0.316，唯一来源是 `.app-footer` —— 首屏路由组件是动态 import，
 * 挂载前 `<main>` 为空、页脚被 flex 布局顶到视口底部；组件挂载后内容变高，页脚被整体推开，
 * 这一次位移就吃掉了整页的 CLS 预算（桌面同样存在，只是相对视口更小）。
 *
 * <p>处理：等路由器就绪 + 内容挂载一帧后再渲染页脚。页脚是**非关键内容**，
 * 延后一帧对用户不可感，却能让它从一开始就落在真实内容之后（视口外），位移不再被计入。
 * 这不是「隐藏元素以美化指标」：页脚始终存在，只是不再参与首次布局抖动。
 */
const chromeReady = ref(false)

// ── 弱网检测（Network Information API，不支持时不显示、不误报） ──
const isWeakNetwork = ref(false)
const weakDismissed = ref(false)
const showWeakBanner = computed(() => isOnline.value && isWeakNetwork.value && !weakDismissed.value)
type ConnectionWithEvents = ConnectionLike & {
  addEventListener?: (type: string, fn: () => void) => void
  removeEventListener?: (type: string, fn: () => void) => void
}
let netConn: ConnectionWithEvents | null = null
function syncNetworkQuality() {
  isWeakNetwork.value = isWeakNetworkInfo(netConn)
  if (!isWeakNetwork.value) weakDismissed.value = false
}

onMounted(() => {
  measureScrollable()
  try {
    netConn = (navigator as Navigator & { connection?: ConnectionWithEvents }).connection ?? null
    syncNetworkQuality()
    netConn?.addEventListener?.('change', syncNetworkQuality)
  } catch { /* 不支持 Network Information API 时静默跳过 */ }
  void router
    .isReady()
    // 路由就绪失败（导航被取消、守卫抛错）时也必须渲染页脚 ——
    // 否则 v-if 永远为假，页脚会从页面上永久消失，这比一次布局位移严重得多。
    .catch(() => undefined)
    .then(() => nextTick(() => requestAnimationFrame(() => { chromeReady.value = true })))

  document.addEventListener('click', onDocClick)
  document.addEventListener('keydown', onKeydown)
  window.addEventListener('scroll', onScroll, { passive: true })
  window.addEventListener('offergo:notifications-changed', onNotifEvent)
  onScroll()
})

function onNotifEvent() {
  void refreshNotifications()
}

onUnmounted(() => {
  document.removeEventListener('click', onDocClick)
  document.removeEventListener('keydown', onKeydown)
  window.removeEventListener('scroll', onScroll)
  window.removeEventListener('offergo:notifications-changed', onNotifEvent)
  try { netConn?.removeEventListener?.('change', syncNetworkQuality) } catch { /* ignore */ }
  if (hoverTimer) clearTimeout(hoverTimer)
  stopTaskBadge?.()
  stopNotif?.()
})

/**
 * M4 导航角标：只在登录后轮询 `/api/tasks/summary`。
 * 未登录不发起请求（省流量、也避免 401 噪音）；登出时同步停表。
 */
let stopTaskBadge: (() => void) | null = null
watch(
  () => authState.token,
  (token) => {
    if (token) {
      stopTaskBadge = startTaskBadgeWatcher()
      stopNotif = startNotifWatcher()
    } else {
      stopTaskBadge?.()
      stopTaskBadge = null
      stopNotif?.()
      stopNotif = null
      notifOpen.value = false
      notifUnread.value = 0
      notifItems.value = []
    }
  },
  { immediate: true },
)

/** 手动打开版本更新：用户主动查看，视为已读 */
/**
 * 页脚法务/帮助弹窗（v2.2.3 重设计 → v2.2.4 提取为共享单例）。
 *
 * 旧实现用 ElMessageBox.alert + dangerouslyUseHTMLString 凑合，弹窗不支持 Esc / 点遮罩
 * 关闭、无法做结构化排版（体验测试报告 高优 #4 / 缺失内容 #1、#5）。现改为独立组件
 * LegalDialog：结构化条款排版 + FAQ 问答卡片 + Esc/遮罩关闭 + 焦点管理（el-dialog 内建）。
 *
 * v2.2.4：状态与 openLegalDialog 移入 utils/legalDialog.ts 共享单例，
 * 登录页注册表单的《用户协议》《隐私政策》也能打开同一弹窗（体验测试 问题8）。
 */
const legalDialogVisible = sharedLegalDialogVisible
const legalDialogType = sharedLegalDialogType

function openLegalDialog(type: LegalDocType | 'feedback') {
  // P2-04（v2.2.0）：意见反馈直接打开可提交的表单弹窗；游客免登录可提交，不再强制导向登录页
  if (type === 'feedback') {
    openFeedbackDialog()
    return
  }
  sharedOpenLegalDialog(type)
}

function openChangelog() {
  hasUnreadChangelog.value = false
  showChangelog.value = true
}

function openMobileNotif(): void {
  mobileOpen.value = false
  mobileToolsOpen.value = false
  notifOpen.value = true
  void refreshNotifications()
}
function openMobileHelp(type: 'faq'): void {
  mobileOpen.value = false
  mobileToolsOpen.value = false
  openLegalDialog(type)
}
function openMobileChangelog(): void {
  mobileOpen.value = false
  mobileToolsOpen.value = false
  openChangelog()
}

/** 打开「我的任务」抽屉：先收掉导航菜单，避免两层浮层叠在一起 */
function showMyTasks(): void {
  closeMenu()
  mobileOpen.value = false
  mobileToolsOpen.value = false
  openTaskDrawer()
}

/**
 * v2.3.0（Q19）：/tasks 遗留入口 → 回到工作台后自动打开「我的任务」抽屉并清掉一次性参数。
 * 未登录时按其实际能力（需要账号）引导登录，登录后回跳 /tasks 再触发本逻辑。
 */
watch(
  () => route.query.openTasks,
  (flag) => {
    if (flag !== '1') return
    if (!authState.token) {
      router.replace({ path: '/login', query: { redirect: '/tasks' } })
      return
    }
    showMyTasks()
    const rest = { ...route.query }
    delete rest.openTasks
    router.replace({ path: route.path === '/tasks' ? '/' : route.path, query: rest })
  },
  { immediate: true },
)

function toggleTheme() {
  toggle()
}

function logout() {
  closeMenu()
  // P1-03：必须在 clearAuth() 之前拿到旧 token，并**显式**放进请求头。
  // 原实现先删 token、再异步发请求 —— 拦截器读到空 token，请求等于是匿名的，
  // 后端取不到 userId 就无法吊销，JWT 仍可用满 24h。
  // 这里同步构造请求（配置已带上旧 token），随后立即清本地状态保证退出无延迟。
  const token = authState.token
  api.post('/api/auth/logout', null, logoutRequestConfig(token)).catch(() => {})
  clearAuth()
  router.push('/login')
}

/**
 * v2.3.0（M08）：账号快速切换。
 * 语义与退出登录一致（吊销旧 token + 清本地会话），额外把当前用户名带到登录页
 * 显示「已退出 小吴同学，请使用其他账号登录」，避免用户以为「点击没反应」。
 */
function switchAccount() {
  closeMenu()
  const prev = authState.username || ''
  try { if (prev) sessionStorage.setItem('offergo_switch_from', prev) } catch { /* ignore */ }
  const token = authState.token
  if (token) api.post('/api/auth/logout', null, logoutRequestConfig(token)).catch(() => {})
  clearAuth()
  router.push({ path: '/login', query: { switch: '1' } })
}
</script>

<style scoped>
.app-wrapper {
  display: flex;
  flex-direction: column;
  min-height: 100vh;
  min-height: 100dvh;
  /* ⚠️ 这里决定了导航栏到底能不能吸顶（v1.76.4 实测发现的既有缺陷）：
   * overflow-x: hidden 会让计算后的 overflow-y 变成 auto —— 本元素因此成为
   * **滚动容器**，而 position:sticky 只在最近的滚动容器里吸顶。
   * 结果是：内核支持 sticky、computed 也显示 sticky，但整个页面滚下去时
   * 导航栏照样被卷走（实测滚动 833px 后 header 的 top = -763）。
   * overflow-x: clip 不创建滚动容器，所以保留横向裁剪的同时能让 sticky 生效。
   * 先写 hidden 再写 clip 是渐进增强：老 WebView 不认 clip 时退回原行为，不会产生横向滚动条。 */
  overflow-x: hidden;
  overflow-x: clip;
}

/* ── 导航栏：实色 + 细边框，无 blur ── */
.navbar {
  position: sticky;
  top: 0;
  z-index: var(--z-sticky);
  background: var(--c-navbar);
  border-bottom: 1px solid var(--c-border);
  transition: box-shadow var(--transition-base);
}

/* 滚动后浮起：与页面内容分层（参考主流站点滚动抬升） */
.navbar.scrolled {
  box-shadow: var(--shadow-sm);
}

.mobile-tabbar { display: none; }

/* ── 移动端底部「工具」面板（C09，v2.2.8）：桌面端不渲染 ── */
.mobile-sheet-layer { display: none; }

@media (max-width: 1023px) {
  .mobile-tabbar {
    position: fixed;
    z-index: calc(var(--z-sticky) + 1);
    right: 0;
    bottom: 0;
    left: 0;
    display: grid;
    grid-template-columns: repeat(6, minmax(0, 1fr));
    min-height: calc(64px + env(safe-area-inset-bottom));
    padding: 5px 4px env(safe-area-inset-bottom);
    border-top: 1px solid var(--c-border);
    background: var(--wb-tabbar);
    box-shadow: 0 -6px 22px var(--wb-tabbar-shadow);
    backdrop-filter: blur(14px);
  }

  .mobile-tab {
    display: flex;
    min-width: 0;
    min-height: 48px;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    gap: 3px;
    border-radius: var(--radius-lg);
    color: var(--c-text-tertiary);
    font-size: 11px;
    font-weight: 500;
    text-decoration: none;
  }

  .mobile-tab-btn {
    border: none;
    background: transparent;
    font-family: var(--font-sans);
    cursor: pointer;
    padding: 0;
  }

  .mobile-tab.active {
    color: var(--wb-sidebar);
    font-weight: 700;
  }

  .mobile-sheet-layer {
    position: fixed;
    inset: 0;
    z-index: calc(var(--z-sticky) + 2);
    display: block;
  }

  /* 遮罩层半透明黑：与主题无关的物理隐喻（designGuards 遮罩白名单选择器 .scrim） */
  .scrim {
    position: absolute;
    inset: 0;
    background: rgba(0, 0, 0, 0.42);
  }

  .mobile-tools-sheet {
    position: absolute;
    right: 0;
    bottom: calc(64px + env(safe-area-inset-bottom));
    left: 0;
    max-height: 68vh;
    overflow-y: auto;
    overscroll-behavior: contain;
    padding: 14px 16px 16px;
    border-top: 1px solid var(--c-border-light);
    border-radius: var(--radius-xl) var(--radius-xl) 0 0;
    background: var(--c-surface);
    box-shadow: var(--shadow-lg);
  }

  .mts-head {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 12px;
    margin-bottom: 6px;
  }

  .mts-title {
    margin: 0;
    font-family: var(--font-title);
    font-size: 16px;
    font-weight: 700;
    color: var(--c-text);
  }

  .mts-sub {
    margin: 2px 0 0;
    font-size: 12px;
    color: var(--c-text-tertiary);
  }

  .mts-close {
    flex-shrink: 0;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 32px;
    height: 32px;
    border: 1px solid var(--c-border-light);
    border-radius: var(--radius-full);
    background: var(--c-bg-alt);
    color: var(--c-text-secondary);
    cursor: pointer;
  }

  .sheet-enter-active,
  .sheet-leave-active {
    transition: opacity var(--transition-base);
  }

  .sheet-enter-from,
  .sheet-leave-to {
    opacity: 0;
  }

  .sheet-enter-active .mobile-tools-sheet,
  .sheet-leave-active .mobile-tools-sheet {
    transition: transform var(--transition-base);
  }

  .sheet-enter-from .mobile-tools-sheet,
  .sheet-leave-to .mobile-tools-sheet {
    transform: translateY(18px);
  }

  .main-content { padding-bottom: calc(76px + env(safe-area-inset-bottom)); }
  .app-footer { padding-bottom: calc(34px + env(safe-area-inset-bottom)); }
}

/* 阅读进度条：贴在导航下沿，1px 边框之上。
 * 不加 transition —— 它跟随滚动实时变化，加过渡会「追不上」手势。 */
.scroll-progress {
  position: absolute;
  left: 0;
  right: 0;
  bottom: -1px;
  height: 2px;
  background: var(--brand-primary);
  transform-origin: 0 50%;
  transform: scaleX(0);
  pointer-events: none;
  will-change: transform;
}

.nav-inner {
  max-width: 1280px;
  margin: 0 auto;
  display: flex;
  align-items: center;
  height: 64px;
  padding: 0 32px;
  gap: 16px;
}

.nav-brand {
  display: flex;
  align-items: center;
  gap: 12px;
  cursor: pointer;
  user-select: none;
  flex-shrink: 0;
  border-radius: var(--radius-md);
}

.nav-brand:focus-visible {
  outline: 2px solid var(--brand-primary);
  outline-offset: 4px;
}

/* 品牌图标：纯色，无渐变光晕 */
.brand-mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border-radius: var(--radius-md);
  background: var(--brand-primary);
  color: var(--c-on-primary);
  transition: background var(--transition-fast);
}

.nav-brand:hover .brand-mark {
  background: var(--brand-primary-hover);
}

.brand-text-wrap {
  display: flex;
  flex-direction: column;
  line-height: 1.1;
}

/* 品牌标题：衬线字体，编辑风 */
.brand-text {
  font-family: var(--font-title);
  font-size: 16px;
  font-weight: 600;
  color: var(--c-text);
  letter-spacing: -0.3px;
}

.brand-sub {
  font-family: var(--font-sans);
  /* 12px 是本站的正文最小字号下限：11px 在 Windows 的 Microsoft YaHei 下
     笔画糊成一团（真机审计项），且低于可读性基线。 */
  font-size: 12px;
  color: var(--c-text-tertiary);
  margin-top: 2px;
  letter-spacing: 0.2px;
}

.nav-menu {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}

/* 主导航与工具组之间的细分割（层级暗示） */
.nav-divider {
  width: 1px;
  height: 20px;
  margin: 0 6px;
  background: var(--c-border);
  flex-shrink: 0;
}

.nav-link {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 11px;
  font-family: var(--font-sans);
  font-size: 14px;
  font-weight: 500;
  color: var(--c-text-secondary);
  text-decoration: none;
  border-radius: var(--radius-md);
  transition: color var(--transition-fast), background-color var(--transition-fast);
  white-space: nowrap;
  background: transparent;
  border: none;
  cursor: pointer;
}

.nav-link svg {
  opacity: 0.7;
  transition: opacity var(--transition-fast);
}

/* M4 角标：未完成 AI 任务数。用品牌实底 + --c-on-primary，暗色下随主题翻转 */
.nav-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  border-radius: var(--radius-full);
  background: var(--brand-primary);
  color: var(--c-on-primary);
  font-family: var(--font-mono);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  line-height: 1;
}

/* hover：浅灰背景 */
.nav-link:hover {
  color: var(--c-text);
  background: var(--c-bg-alt);
}

.nav-link:hover svg {
  opacity: 1;
}

/* active：品牌色浅绿背景 + 深墨绿文字 */
.nav-link.active {
  color: var(--brand-primary);
  background: var(--brand-primary-50);
  font-weight: 600;
}

.nav-link.active svg {
  opacity: 1;
}

/* 下拉触发器右侧箭头：展开时翻转 */
.chev {
  margin-left: 1px;
  opacity: 0.6;
  transition: transform var(--transition-fast), opacity var(--transition-fast);
}

.chev.open {
  transform: rotate(180deg);
  opacity: 1;
}

/* ── 下拉容器 ── */
.nav-dropdown {
  position: relative;
}

.dropdown-panel {
  position: absolute;
  top: calc(100% + 8px);
  left: 0;
  z-index: 10;
  min-width: 200px;
  padding: 6px;
  background: var(--c-surface-elevated);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-xl);
}

/* 工具面板：两列，条目带说明文字 */
.tools-panel {
  display: grid;
  grid-template-columns: repeat(2, minmax(210px, 1fr));
  gap: 2px;
  min-width: 452px;
  padding: 8px;
}

.user-panel {
  left: auto;
  right: 0;
  min-width: 224px;
}

.dd-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 10px;
  border-radius: var(--radius-md);
  text-decoration: none;
  color: var(--c-text);
  background: transparent;
  border: none;
  cursor: pointer;
  text-align: left;
  width: 100%;
  font-family: var(--font-sans);
  transition: background-color var(--transition-fast);
}

.dd-item:hover {
  background: var(--c-bg-alt);
}

.dd-item.active {
  background: var(--brand-primary-50);
}

.dd-ico {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  flex-shrink: 0;
  border-radius: var(--radius-md);
  background: var(--c-bg-alt);
  color: var(--c-text-secondary);
  transition: background-color var(--transition-fast), color var(--transition-fast);
}

.dd-item:hover .dd-ico,
.dd-item.active .dd-ico {
  background: var(--brand-primary);
  color: var(--c-on-primary);
}

.dd-text {
  display: flex;
  flex-direction: column;
  gap: 1px;
  min-width: 0;
}

.dd-text b {
  font-size: 14px;
  font-weight: 600;
  color: var(--c-text);
  line-height: 1.3;
}

.dd-text em {
  font-style: normal;
  font-size: 12px;
  color: var(--c-text-tertiary);
  line-height: 1.3;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.dd-item.active .dd-text b {
  color: var(--brand-primary);
}

/* 紧凑条目（用户菜单） */
.dd-item.compact {
  padding: 8px 10px;
}

.dd-item.compact .dd-ico {
  width: 28px;
  height: 28px;
  background: transparent;
}

.dd-item.compact:hover .dd-ico {
  background: transparent;
  color: var(--brand-primary);
}

.dd-item.danger:hover,
.dd-item.danger:hover .dd-ico {
  color: var(--c-danger);
}

.dd-item.danger:hover {
  background: var(--c-danger-light);
}

.dd-sep {
  height: 1px;
  margin: 4px 6px;
  background: var(--c-border-light);
}

.dd-user-head {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px 10px;
  border-bottom: 1px solid var(--c-border-light);
  margin-bottom: 4px;
}

.dd-user-meta {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.dd-user-meta b {
  display: block;
  max-width: 160px;
  font-size: 14px;
  font-weight: 600;
  color: var(--c-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dd-user-meta em {
  font-style: normal;
  font-size: 12px;
  color: var(--brand-primary);
  font-weight: 600;
}

/* 下拉动画 */
.drop-enter-active,
.drop-leave-active {
  transition: opacity var(--transition-fast), transform var(--transition-fast);
}

.drop-enter-from,
.drop-leave-to {
  opacity: 0;
  transform: translateY(-6px);
}

.nav-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
  margin-left: auto;
}

/* 主题切换按钮 */
.theme-toggle {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  padding: 0;
  color: var(--c-text-secondary);
  background: transparent;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), border-color var(--transition-fast), background-color var(--transition-fast);
}
.theme-toggle:hover {
  color: var(--brand-primary);
  border-color: var(--brand-primary);
  background: var(--brand-primary-50);
}

/* ── 站内通知铃铛（v1.103.0） ── */
.bell-btn { position: relative; }
.notif-badge {
  position: absolute;
  top: -6px;
  right: -6px;
  min-width: 16px;
  height: 16px;
  padding: 0 4px;
  font-size: 10px;
  font-weight: 700;
  line-height: 16px;
  text-align: center;
  color: var(--c-on-primary);
  background: var(--c-danger);
  border-radius: var(--radius-full);
}
.notif-panel {
  width: 320px;
  max-width: 90vw;
  right: 0;
  padding: 8px;
}
.notif-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 6px 10px;
  font-size: 14px;
}
.notif-empty {
  padding: 24px 0;
  text-align: center;
  font-size: 13px;
  color: var(--c-text-tertiary);
}
.notif-list {
  max-height: 320px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
}
.notif-item {
  display: flex;
  gap: 8px;
  width: 100%;
  padding: 9px 10px;
  border: none;
  background: transparent;
  border-radius: var(--radius-sm);
  text-align: left;
  cursor: pointer;
}
.notif-item:hover { background: var(--c-bg-alt); }
.notif-dot {
  flex-shrink: 0;
  width: 7px;
  height: 7px;
  margin-top: 6px;
  border-radius: 50%;
  background: transparent;
}
.notif-item.unread .notif-dot { background: var(--c-danger); }
.notif-body { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.notif-title { font-size: 13px; color: var(--c-text); }
.notif-item.unread .notif-title { font-weight: 700; }
.notif-text {
  font-size: 12px;
  color: var(--c-text-secondary);
  line-height: 1.5;
  overflow: hidden;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}
.notif-time { font-size: 11px; color: var(--c-text-quaternary); }
/* v2.3.0（Q13/M04）：通知逐条操作 + 清空 */
.notif-head-actions { display: inline-flex; align-items: center; gap: 10px; }
.notif-row { display: flex; align-items: stretch; gap: 2px; }
.notif-row .notif-item { flex: 1; min-width: 0; }
.notif-acts { display: inline-flex; align-items: center; gap: 2px; flex: none; }
.notif-act {
  padding: 2px 6px;
  font-size: 11px;
  line-height: 1.5;
  color: var(--c-text-tertiary);
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  cursor: pointer;
  min-height: 28px;
}
.notif-act:hover { color: var(--brand-primary); border-color: var(--c-border-light); background: var(--c-surface); }
.notif-act.danger:hover { color: var(--c-danger); }
.notif-act:focus-visible { outline: 2px solid var(--brand-primary); outline-offset: 1px; }
.theme-toggle:focus-visible {
  outline: 2px solid var(--brand-primary);
  outline-offset: 1px;
}

.user-chip {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 10px 4px 4px;
  background: var(--c-bg-alt);
  border: 1px solid transparent;
  border-radius: var(--radius-full);
  cursor: pointer;
  font-family: var(--font-sans);
  transition: background var(--transition-fast), border-color var(--transition-fast);
}

.user-chip:hover {
  background: var(--c-border-light);
  border-color: var(--c-border);
}

.user-chip .chev {
  color: var(--c-text-tertiary);
}

/* 用户头像：纯色背景，无渐变 */
.user-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: var(--brand-primary);
  color: var(--c-on-primary);
  font-family: var(--font-sans);
  font-size: 12px;
  font-weight: 600;
  flex-shrink: 0;
}

.user-avatar.lg {
  width: 36px;
  height: 36px;
  font-size: 15px;
}

.user-name {
  font-family: var(--font-sans);
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text);
  max-width: 96px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* 登录按钮：描边样式 */
.btn-login {
  padding: 7px 16px;
  font-family: var(--font-sans);
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text);
  background: transparent;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), border-color var(--transition-fast), background-color var(--transition-fast);
}

.btn-login:hover {
  border-color: var(--brand-primary);
  color: var(--brand-primary);
  background: var(--brand-primary-50);
}

/* 注册按钮：实色背景，hover 颜色加深而非上浮 */
.btn-register {
  padding: 7px 16px;
  font-family: var(--font-sans);
  font-size: 13px;
  font-weight: 600;
  color: var(--c-on-primary);
  background: var(--brand-primary);
  border: 1px solid var(--brand-primary);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: background-color var(--transition-fast), border-color var(--transition-fast);
}

.btn-register:hover {
  background: var(--brand-primary-hover);
  border-color: var(--brand-primary-hover);
}

/* ── 移动端汉堡按钮（桌面隐藏） ── */
.menu-toggle {
  display: none;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  padding: 0;
  color: var(--c-text-secondary);
  background: transparent;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), border-color var(--transition-fast), background-color var(--transition-fast);
}

.menu-toggle:hover {
  color: var(--brand-primary);
  border-color: var(--brand-primary);
  background: var(--brand-primary-50);
}

/* 图标本体：SVG + currentColor，不依赖任何布局拉伸（见模板注释） */
.mt-icon {
  display: block;
  transition: transform var(--transition-base);
}

.menu-toggle:active .mt-icon {
  transform: scale(0.92);
}

/* ── 移动端抽屉 ──
 * 采用「浮层」而非「把内容顶下去」：定位到导航栏正下方，
 * 只动 transform / opacity（不触发布局），展开收起全程 60fps。
 * 此前动的是 max-height —— 每帧都要重新布局，长列表展开可感知掉帧。 */
.mobile-drawer {
  position: absolute;
  top: 100%;
  left: 0;
  right: 0;
  z-index: var(--z-dropdown);
  padding: 12px 16px 18px;
  border-top: 1px solid var(--c-border-light);
  background: var(--c-surface);
  box-shadow: var(--shadow-lg);
  max-height: 70vh;
  overflow-y: auto;
  overscroll-behavior: contain;
}

.md-title {
  margin: 6px 0 8px;
  font-family: var(--font-sans);
  font-size: 12px;
  font-weight: 700;
  letter-spacing: 0.6px;
  color: var(--c-text-quaternary);
  text-transform: uppercase;
}

.md-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(112px, 1fr));
  gap: 8px;
  margin-bottom: 12px;
}

/* 只有一项时占满整行：未登录的「账户」组只有「登录 / 注册」一个入口，
   留在半个格子里像被挤掉的残项，也浪费了一半的命中宽度。 */
.md-grid.is-single {
  grid-template-columns: 1fr;
}

.md-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  font-family: var(--font-sans);
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text-secondary);
  text-decoration: none;
  background: var(--c-bg-alt);
  border: 1px solid transparent;
  border-radius: var(--radius-md);
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast);
}

.md-item svg {
  flex-shrink: 0;
  opacity: 0.75;
}

/* 「我的任务」是按钮而不是链接（不是路由页）：补齐按钮缺省样式 */
.md-btn {
  width: 100%;
  text-align: left;
  cursor: pointer;
}

.md-item.active {
  color: var(--brand-primary);
  background: var(--brand-primary-50);
  border-color: var(--brand-primary-200);
  font-weight: 600;
}

.drawer-enter-active,
.drawer-leave-active {
  transition: opacity var(--transition-base), transform var(--transition-base);
}

.drawer-enter-from,
.drawer-leave-to {
  opacity: 0;
  transform: translateY(-8px);
}

/* ── 主内容 ── */
.main-content {
  flex: 1;
  padding: 32px 24px;
  max-width: 1280px;
  width: 100%;
  margin: 0 auto;
}

/* ── 页脚：简洁实色 ── */
.app-footer {
  border-top: 1px solid var(--c-border);
  background: var(--c-surface);
  padding: 40px 24px;
}

.footer-inner {
  max-width: 1280px;
  margin: 0 auto;
  text-align: center;
}

.footer-brand {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.footer-brand .brand-mark {
  width: 28px;
  height: 28px;
}

.footer-brand span:last-child {
  font-family: var(--font-title);
  font-size: 14px;
  font-weight: 600;
  color: var(--c-text);
}

.footer-desc {
  font-family: var(--font-sans);
  font-size: 13px;
  color: var(--c-text-secondary);
  margin: 0 0 8px;
  max-width: 560px;
  margin-left: auto;
  margin-right: auto;
  line-height: 1.6;
  /* 这句话常落在两行：balance 让两行长度接近，
     避免出现「AI 生成内 / 容仅供参考」这种尾部只剩几个字的断行 */
  text-wrap: balance;
}

.footer-copy {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 8px 12px;
  font-family: var(--font-sans);
  font-size: 12px;
  color: var(--c-text-tertiary);
  margin: 0;
}

.footer-copyright {
  white-space: nowrap;
}

.footer-links {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 6px;
}

.version-link {
  display: inline-flex;
  align-items: center;
  position: relative;
  /* 命中区由 min-height 保证（触控档 44/48px）。
     间距交给父级 .footer-links 的 gap —— 旧版用 margin-left 压缩行内排布，
     窄屏换行时行与行之间没有间距，两行胶囊会叠在一起。 */
  min-height: 24px;
  margin: 0;
  padding: 2px 10px;
  font-family: var(--font-sans);
  font-size: 12px;
  font-weight: 600;
  color: var(--brand-primary);
  background: var(--brand-primary-light);
  border: none;
  border-radius: var(--radius-full);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  letter-spacing: 0.2px;
}

.version-link:hover {
  background: var(--brand-primary);
  color: var(--c-on-primary);
}

/* 未读更新小红点（v1.34.1 UX P2-3）：以轻量提示替代首访自动弹窗 */
.version-dot {
  position: absolute;
  top: -2px;
  right: -2px;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--c-danger);
  box-shadow: 0 0 0 1.5px var(--c-bg);
}

/* ── PWA：新版本提示（第三批 D）── */
.update-link {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 24px;
  margin: 0;
  padding: 2px 10px;
  font-family: var(--font-sans);
  font-size: 12px;
  font-weight: 600;
  color: var(--c-warning);
  background: var(--c-bg-alt);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-full);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  letter-spacing: 0.2px;
}

.update-link:hover {
  border-color: var(--brand-primary);
  color: var(--brand-primary);
  background: var(--brand-primary-50);
}

.update-link:focus-visible {
  outline: 2px solid var(--brand-primary);
  outline-offset: 1px;
}

/* 轻量蓝点：以 CSS 绘制，避免在模板里写 emoji */
.update-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--brand-primary);
  animation: update-pulse 1.6s ease-in-out infinite;
}

@keyframes update-pulse {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.35; }
}

/* ── PWA：离线横幅（第三批 D）── */
.offline-banner,
.weak-banner {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
  padding: 8px 16px;
  font-family: var(--font-sans);
  font-size: 13px;
  font-weight: 500;
  line-height: 1.5;
  color: var(--c-warning);
  background: var(--c-bg-alt);
  border-bottom: 1px solid var(--c-border-light);
}
.offline-banner svg,
.weak-banner svg { flex: none; }
.offline-banner span,
.weak-banner span { flex: 1; min-width: 0; }
.weak-banner-close {
  flex: none;
  padding: 4px 12px;
  font-size: 12px;
  font-family: var(--font-sans);
  color: var(--c-text);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  cursor: pointer;
}

/* ── PWA：新版本横幅（v1.66.4）──
 * 为什么要有它：`.update-link` 只在页脚，实测有用户跨 4 个版本仍卡在旧包上
 * （服务端已是最新，但 PWA prompt 模式的更新必须由用户触发，而入口看不见）。
 * 因此把「有新版本」提到顶部与离线横幅同域 —— 仍只提示、不静默刷新。
 * 配色走品牌色底 + --c-on-primary（两主题对比度均由既有门禁锁定 ≥4.5:1）。 */
.update-banner {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 7px 16px;
  font-family: var(--font-sans);
  font-size: 13px;
  font-weight: 500;
  color: var(--c-on-primary);
  background: var(--brand-primary);
}

.update-banner-action {
  padding: 3px 12px;
  font-family: var(--font-sans);
  font-size: 13px;
  font-weight: 600;
  color: var(--brand-primary);
  background: var(--c-on-primary);
  border: none;
  border-radius: var(--radius-full);
  cursor: pointer;
  transition: opacity var(--transition-fast);
}

.update-banner-action:hover {
  opacity: 0.88;
}

.update-banner-close {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  padding: 0;
  color: var(--c-on-primary);
  background: transparent;
  border: none;
  border-radius: 50%;
  cursor: pointer;
  opacity: 0.8;
  transition: opacity var(--transition-fast);
}

.update-banner-close:hover {
  opacity: 1;
}

/* ── 页面切换动画 ── */
.page-enter-active,
.page-leave-active {
  transition: opacity var(--transition-base), transform var(--transition-base);
}

.page-enter-from {
  opacity: 0;
  transform: translateY(8px);
}

.page-leave-to {
  opacity: 0;
  transform: translateY(-8px);
}

/* ── 响应式 ── */

/* 中等屏幕：收紧间距，隐藏品牌副标题与用户名，保证 5 项主导航不挤压 */
@media (max-width: 1180px) {
  .nav-inner {
    padding: 0 20px;
    gap: 10px;
  }
  .brand-sub {
    display: none;
  }
  .nav-link {
    padding: 7px 9px;
    font-size: 13px;
  }
  .user-name {
    display: none;
  }
  .user-chip {
    padding: 4px;
  }
}

/* ≤1023px：主导航收进汉堡抽屉（v1.37.0：替代此前的横向滚动菜单） */
@media (max-width: 1023px) {
  .nav-inner {
    height: 56px;
    padding: 0 16px;
    gap: 10px;
  }
  .nav-menu {
    display: none;
  }
  .menu-toggle {
    display: flex;
  }
  /* 未登录：登录/注册收进抽屉（见抽屉里的「账户」组）。
     留在头部会把整行撑到 391.7px —— 375/414 宽的机器上菜单按钮直接被裁。 */
  .btn-login,
  .btn-register {
    display: none;
  }
  .user-chip .chev {
    display: none;
  }
}

@media (max-width: 480px) {
  .btn-login,
  .btn-register {
    padding: 6px 12px;
    font-size: 12px;
  }
  .nav-actions {
    gap: 8px;
  }
  .main-content {
    padding: 20px 16px;
  }
  .md-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

/* ── 触控目标 ≥ 44px（设计系统 §4 的硬要求）v1.66.1 ──
 * 真机实测（Edge 1440 / 390）修复前：.theme-toggle 与 .menu-toggle 均 34×34、
 * .user-chip 38×38、.nav-link 高 37px —— 全部低于设计系统自定的 44px。
 * 处理方式分两档：
 *   · 图标按钮与导航项：任何输入方式下都按 44px 给。触屏笔记本常以鼠标为主
 *     指针（pointer: fine），只在 @media (pointer: coarse) 里补会漏掉它们。
 *   · 纯文本内联链接（页脚版本号）：只在粗指针下抬到 44px，避免桌面页脚被撑高。
 * 统一用 min-height 而非固定 height，文案换行时不截断内容。 */
.theme-toggle,
.menu-toggle {
  width: 44px;
  height: 44px;
}

.nav-link,
.user-chip,
.nav-more,
.btn-login {
  min-height: 44px;
}

/* 页脚版本号是纯文本内联链接，桌面加高只会无谓撑高页脚；窄屏/粗指针下抬到 44px。
 * 条件里带上 (max-width: 767px) 是为了让它**可被视口仿真验证** ——
 * 只写 (pointer: coarse) 时 headless / 鼠标主指针环境测不到，等于没验证。 */
@media (pointer: coarse), (max-width: 1023px) {
  .version-link {
    min-height: 48px;
  }
}

/* ── 平板及以下（≤1180）：导航与图标控件统一 48px ──
 * 阶段三实测 1024×768：导航项 44px、主题/菜单按钮 44px，而平板是典型触控场景。
 * 只用一个登记过的断点（1180）表达，避免引入 961 这类未登记档位（designGuards 会拦）。
 * 桌面 ≥1181 保留 44px：64px 导航栏里塞 48px 会挤压品牌区，且鼠标精度更高。 */
@media (max-width: 1180px) {
  .nav-link,
  .user-chip,
  .nav-more,
  .btn-login {
    min-height: 48px;
  }
  .theme-toggle,
  .menu-toggle {
    width: 48px;
    height: 48px;
  }
}

/* ── 移动/平板：头部控件统一 48px（v1.76.0）──
 * 放在文件末尾，故意压过上面的 44px 基础档（同优先级、后写者胜）。
 * 桌面保留 44px：64px 高的导航栏里塞 48px 图标按钮会挤压品牌区，
 * 而鼠标的指向精度远高于手指，44px 已满足桌面可达性。 */
@media (max-width: 1023px) {
  .theme-toggle,
  .menu-toggle,
  .user-chip {
    width: 48px;
    height: 48px;
    min-width: 48px;
    justify-content: center;
  }

  .md-item {
    min-height: 48px;
  }
}

/* ── 移动端页脚（v1.93.0）──
 * 版权与链接改为上下两层：宽 390 时 6 个胶囊一行放不下，混排会让
 * 第一行只剩半截、第二行居中，像错位的标签墙。分层后每层各自居中换行。 */
@media (max-width: 768px) {
  .app-footer {
    padding: 28px 16px;
  }

  .footer-copy {
    flex-direction: column;
    gap: 6px;
  }

  .footer-links {
    /* 3 列网格：6 个胶囊在 390 宽下按 5+1 换行会剩一个孤零零的版本号，
       改成固定三列后是整齐的 3×2 两行 */
    display: grid;
    grid-template-columns: repeat(3, auto);
    justify-content: center;
    gap: 4px 8px;
  }

  .version-link {
    /* 触控命中区仍按设计系统 ≥44px，压缩的只是胶囊内边距与之间的间距 */
    min-height: 44px;
    padding: 2px 8px;
  }
}

/* Keep workspace colors after the shared header rules above. */
</style>

<style scoped src="./styles/shell.css"></style>
<style>
.el-message {
  transition: opacity 0.25s ease, transform 0.25s ease;
}

</style>
