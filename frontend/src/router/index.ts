import { createRouter, createWebHistory } from 'vue-router'
import { ElMessage } from 'element-plus'
import { isLoggedIn, isAdmin, consumeBootExpired } from '../auth'

const routes = [
  { path: '/',          component: () => import('../views/HomeView.vue'),      meta: { requiresAuth: false } },
  { path: '/login',     component: () => import('../views/LoginView.vue'),     meta: { requiresAuth: false } },
  { path: '/register',  component: () => import('../views/LoginView.vue'),     meta: { requiresAuth: false } },
  // v1.93.0：找回密码独立成页。此前它和「注册」共用同一张卡片，
  // 且 register 分支用的是 v-else，导致两道表单同时渲染、上下叠在一起。
  { path: '/forgot-password', component: () => import('../views/LoginView.vue'), meta: { requiresAuth: false } },
  // v1.105.x：GitHub OAuth 回调页。必须公开可达（带 code 回来时用户尚未登录）
  { path: '/oauth/github', component: () => import('../views/OAuthCallbackView.vue'), meta: { requiresAuth: false } },
  // v2.2.4：协议独立页面（体验测试缺失功能 #5）——可直链、可留档，内容与页脚弹窗同源
  { path: '/legal/:type(terms|privacy)', component: () => import('../views/LegalPageView.vue'), meta: { requiresAuth: false } },
  { path: '/terms', redirect: '/legal/terms' },
  { path: '/privacy', redirect: '/legal/privacy' },
  { path: '/resume',    component: () => import('../views/ResumeView.vue'),    meta: { requiresAuth: true  } },
  { path: '/resume/history', component: () => import('../views/ResumeHistoryView.vue'), meta: { requiresAuth: true } },
  // v1.67.0：简历工作台（模板库 + 结构化编辑器 + 打印导出）
  { path: '/resume/studio', component: () => import('../views/ResumeStudioView.vue'), meta: { requiresAuth: true } },
  { path: '/job',       component: () => import('../views/JobAnalysisView.vue'), meta: { requiresAuth: true  } },
  { path: '/jobs',      component: () => import('../views/JobsView.vue'),        meta: { requiresAuth: false } },
  // G-02：岗位详情页（可分享 URL、完整 JD）。后端 GET /api/jobs/{id} 需登录，
  // 因此这里也要求登录；若未来开放匿名访问，需同步调整 SecurityConfig 白名单。
  { path: '/jobs/:id',  component: () => import('../views/JobDetailView.vue'),   meta: { requiresAuth: false } },
  { path: '/agent',     component: () => import('../views/AgentView.vue'),       meta: { requiresAuth: true  } },
  // v1.35.0：求职 Skill（职业资产挖掘 + 30 天节奏计划）与投递看板
  { path: '/career',       component: () => import('../views/CareerView.vue'),      meta: { requiresAuth: true  } },
  // v1.85.0：谈薪助手（期望报价 / offer 评估 / 还价话术）
  { path: '/salary',       component: () => import('../views/SalaryView.vue'),      meta: { requiresAuth: true  } },
  { path: '/applications', component: () => import('../views/ApplicationView.vue'), meta: { requiresAuth: true  } },
  { path: '/interview', component: () => import('../views/InterviewView.vue'),meta: { requiresAuth: true  } },
  { path: '/history',   component: () => import('../views/HistoryView.vue'),   meta: { requiresAuth: true  } },
  { path: '/learning',  component: () => import('../views/LearningView.vue'),   meta: { requiresAuth: true  } },
  { path: '/calendar',  component: () => import('../views/CalendarView.vue'),   meta: { requiresAuth: true  } },
  { path: '/wrong-book',component: () => import('../views/WrongBookView.vue'),  meta: { requiresAuth: true  }, alias: '/wrongbook' },
  { path: '/favorites', component: () => import('../views/FavoritesView.vue'),  meta: { requiresAuth: true  } },
  { path: '/progress',  component: () => import('../views/ProgressView.vue'),   meta: { requiresAuth: true  }, alias: '/trend' },
  { path: '/profile',   component: () => import('../views/ProfileView.vue'),   meta: { requiresAuth: true  } },
  // v2.3.0（Q19）：/tasks 历史遗留路径不再静默跳到「面试历史」（落点与命名不符）。
  // 改为回到工作台并自动打开「我的任务」抽屉，随后清掉一次性参数。
  { path: '/tasks',     redirect: { path: '/', query: { openTasks: '1' } } },
  { path: '/knowledge', component: () => import('../views/KnowledgeView.vue'), meta: { requiresAuth: true  } },
  { path: '/admin',     component: () => import('../views/AdminView.vue'),    meta: { requiresAuth: true, requiresAdmin: true  } },
  // 404 兜底：未匹配路径显示 404 页
  { path: '/:pathMatch(.*)*', name: 'NotFound', component: () => import('../views/NotFoundView.vue') },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior(to, from, savedPosition) {
    if (savedPosition) return savedPosition
    if (to.hash) return { el: to.hash, behavior: 'smooth' }
    return { top: 0 }
  }
})

// 路由守卫：未登录或 token 格式非法时跳转到 /login，并记录 redirect 参数
const AUTH_PATHS = ['/login', '/register', '/forgot-password', '/oauth/github']

router.beforeEach((to) => {
  // I6：已登录用户访问 /login 直接回首页，避免"已登录仍显示登录表单"的双状态
  if (AUTH_PATHS.includes(to.path) && isLoggedIn()) {
    // v2.3.0（Q19/M08）：此前静默回首页，用户以为链接坏了；现在说明原因并指向「切换账号」入口
    ElMessage.info('你已登录，已返回工作台；如需切换账号，请在右上角头像菜单选择「切换账号」')
    return { path: '/' }
  }
  if (AUTH_PATHS.includes(to.path)) {
    return true
  }
  if (to.meta.requiresAuth && !isLoggedIn()) {
    const hadToken = !!localStorage.getItem('token') || consumeBootExpired()
    if (hadToken) {
      localStorage.removeItem('token')
      return { path: '/login', query: { expired: '1', redirect: to.fullPath } }
    }
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  // v1.31.4：管理后台仅 ROLE_ADMIN 可访问
  //
  // v1.34.1 修复（UX P2-2）：此前静默 `return { path: '/' }`，非管理员（或角色过期的用户）
  // 点进 /admin 只会被无声弹回首页 —— 无法判断是「没有权限」「链接失效」还是「系统故障」，
  // 实测评审即将其误判为产品缺陷。现给出明确提示再返回首页。
  if (to.meta.requiresAdmin && !isAdmin()) {
    ElMessage.warning('该页面仅管理员可访问，已返回首页')
    return { path: '/' }
  }
})

/**
 * 页面标题（P2-17）：此前全站 document.title 恒为「AI 智能面试辅助平台」，
 * 多标签页无法区分，搜索结果的标题也完全一致。按路径给出可读标题。
 */
const ROUTE_TITLES: Record<string, string> = {
  '/': '首页',
  '/login': '登录',
  '/register': '注册',
  '/forgot-password': '找回密码',
  '/oauth/github': 'GitHub 登录',
  '/resume': '简历分析',
  '/resume/history': '简历历史',
  '/resume/studio': '简历模板',
  '/job': 'JD 拆解',
  '/jobs': '招聘广场',
  '/agent': 'AI 助手',
  '/career': '职业规划',
  '/salary': '谈薪助手',
  '/applications': '投递看板',
  '/interview': '模拟面试',
  '/history': '面试历史',
  '/learning': '学习中心',
  '/calendar': '面试日历',
  '/wrong-book': '错题本',
  '/wrongbook': '错题本',
  '/favorites': '收藏夹',
  '/progress': '成长趋势',
  '/trend': '成长趋势',
  '/profile': '个人中心',
  '/knowledge': '知识库',
  '/admin': '管理后台',
}

router.afterEach((to) => {
  // P3-01（v1.113.0）：404 通配路由的 name 是 NotFound，此前标题回落为默认品牌名，
  // 多标签页/历史记录里看不出是 404 页。这里显式加「404」前缀。
  const legalTitle = to.path.startsWith('/legal/') || to.path === '/terms' || to.path === '/privacy'
    ? (to.params.type === 'privacy' ? '隐私政策' : '用户协议')
    : ''
  const title = to.name === 'NotFound'
    ? '404 页面未找到'
    : legalTitle
      || (to.meta?.title as string)
      || ROUTE_TITLES[to.path]
      || (to.path.startsWith('/jobs/') ? '岗位详情' : '')
  // 品牌统一（v1.94.0）：站名统一为 OfferGo，副标语保留在 title 中
  document.title = title ? `${title} - OfferGo · AI 智能面试辅助平台` : 'OfferGo · AI 智能面试辅助平台'

  // P3-09（v2.2.0）：OAuth 回调页与 404 页不允许被搜索引擎收录（sitemap 同步剔除回调页）
  const robotsContent = (to.path === '/oauth/github' || to.name === 'NotFound') ? 'noindex,nofollow' : 'index,follow'
  let meta = document.head.querySelector('meta[name="robots"]') as HTMLMetaElement | null
  if (!meta) {
    meta = document.createElement('meta')
    meta.name = 'robots'
    document.head.appendChild(meta)
  }
  meta.content = robotsContent
})

export default router
