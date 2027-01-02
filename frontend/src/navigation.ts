/**
 * 导航配置（v1.48.0 从 App.vue 抽出，便于单测与复用）
 *
 * 第六轮 UX 报告（产品 P1）：
 * - 「岗位分析」(`/job`) 与「招聘广场」(`/jobs`) 命名撞车 → `/job` 显示名改为「JD 拆解」
 * - 「投递看板」(`/applications`) 高频却埋在二级下拉 → 提到主导航，与「招聘广场」相邻，
 *   形成「找岗位 → 管投递」的动线
 * ⚠️ 仅调整显示标签与归属，路由 path 不变（避免破坏书签/外链）。
 */

export interface NavItem {
  to: string
  label: string
  icon: string
  /** 需要精确匹配的路径 */
  exact?: boolean
  /** 命中即视为激活的多个路径（一个入口对应多子页面时使用） */
  match?: string[]
  desc?: string
  /** 移动端底部 tabbar 的短标签（宽度有限，未提供时回退到 label） */
  mobileLabel?: string
}

/** 内联图标路径表：避免重复书写多份 <svg> 结构 */
export const ICONS: Record<string, string> = {
  home: 'M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z',
  resume: 'M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z M14 2v6h6 M16 13H8 M16 17H8 M10 9H8',
  briefcase: 'M14 20H4V3h11l4 4v4M8 8h5M8 12h2 M19 16a4 4 0 1 1-8 0 4 4 0 1 1 8 0m-1 3 3 3',
  users: 'M3 6h18v15H3z M8 6V3h8v3M3 11q9 5 18 0M12 12v3',
  chat: 'M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z',
  grid: 'M3 4h7v7H3z M14 4h7v7h-7z M3 15h7v6H3z M17.5 14v7M14 17.5h7',
  bot: 'M10 3Q9 11 2 12q7 1 8 9 1-8 8-9-7-1-8-9ZM19 2v6m-3-3h6M19 16v5m-2.5-2.5h5',
  compass: 'M12 2v4 M12 18v4 M4.9 4.9l2.8 2.8 M16.3 16.3l2.8 2.8 M2 12h4 M18 12h4 M4.9 19.1l2.8-2.8 M16.3 7.7l2.8-2.8 M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8z',
  send: 'M22 2L11 13 M22 2l-7 20-4-9-9-4 20-7z',
  cap: 'M22 10L12 5 2 10l10 5 10-5z M6 12v5c0 1.7 2.7 3 6 3s6-1.3 6-3v-5 M22 10v6',
  clock: 'M12 8v4l3 3 M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z',
  book: 'M4 19.5A2.5 2.5 0 0 1 6.5 17H20 M6.5 2H20v20H6.5A2.5 2.5 0 0 1 4 19.5v-15A2.5 2.5 0 0 1 6.5 2z',
  user: 'M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2 M12 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8z',
  settings: 'M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6z M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 1 1-4 0v-.09A1.65 1.65 0 0 0 9 19.4a1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 1 1 0-4h.09A1.65 1.65 0 0 0 4.6 9a1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33H9a1.65 1.65 0 0 0 1-1.51V3a2 2 0 1 1 4 0v.09a1.65 1.65 0 0 0 1 1.51 1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82V9a1.65 1.65 0 0 0 1.51 1H21a2 2 0 1 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z',
  logout: 'M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4 M16 17l5-5-5-5 M21 12H9',
  wallet: 'M21 4H3a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h18a2 2 0 0 0 2-2V6a2 2 0 0 0-2-2z M1 10h22',
  chevron: 'M6 9l6 6 6-6',
}

/**
 * 主导航：高频入口，常驻显示（未登录可点，由路由守卫引导登录）。
 * 「招聘广场 → 投递看板」相邻，形成「找岗位 → 管投递」动线；
 * `/job` 显示名用「JD 拆解」以区别于「招聘广场」。
 */
export const primaryNav: NavItem[] = [
  { to: '/', label: '首页', icon: 'home', exact: true, mobileLabel: '总览' },
  { to: '/resume', label: '简历分析', icon: 'resume', match: ['/resume', '/resume/studio'], mobileLabel: '简历' },
  { to: '/jobs', label: '招聘广场', icon: 'users', mobileLabel: '机会' },
  { to: '/applications', label: '投递看板', icon: 'send', mobileLabel: '投递' },
  { to: '/job', label: 'JD 拆解', icon: 'briefcase', mobileLabel: 'JD' },
  { to: '/interview', label: '模拟面试', icon: 'chat', mobileLabel: '练习' },
]

/** 求职工具下拉：求职过程中的其余工具页，需登录 */
export const toolNav: NavItem[] = [
  { to: '/agent', label: '智能体', icon: 'bot', desc: '对话式求职助手' },
  // v1.67.0：简历模板库与结构化编辑器
  { to: '/resume/studio', label: '简历模板', icon: 'resume', desc: '选模板 · 填内容 · 导出 PDF' },
  { to: '/career', label: '求职诊断', icon: 'compass', desc: '四层能力挖掘 + 30 天计划' },
  // v1.85.0：谈薪助手（求职链路最后一公里）
  { to: '/salary', label: '谈薪助手', icon: 'wallet', desc: '期望报价 · offer 评估 · 还价话术' },
  {
    to: '/learning',
    label: '学习中心',
    icon: 'cap',
    desc: '学习日历 · 错题 · 收藏 · 进度',
    match: ['/learning', '/calendar', '/wrong-book', '/favorites', '/progress'],
  },
  { to: '/history', label: '历史记录', icon: 'clock', desc: '面试复盘与导出' },
  { to: '/knowledge', label: '知识库', icon: 'book', desc: 'RAG 八股文问答' },
]

/** 移动端抽屉分组 */
export interface MobileGroup {
  title: string
  items: NavItem[]
}

/**
 * 构建移动端抽屉分组（纯函数，便于对「普通用户 / 管理员」双身份做单测）。
 * - 未登录：求职准备 + 账户（登录/注册）
 * - 已登录：求职准备 + 求职工具 + 我的
 * - 管理员：我的分组额外包含「管理后台」
 * 保证每个分组都非空，避免出现空下拉。
 */
export function buildMobileGroups(opts: { loggedIn: boolean; admin: boolean }): MobileGroup[] {
  const groups: MobileGroup[] = [{ title: '求职准备', items: primaryNav }]
  if (opts.loggedIn) {
    groups.push({ title: '求职工具', items: toolNav })
    const mine: NavItem[] = []
    if (opts.admin) mine.push({ to: '/admin', label: '管理后台', icon: 'settings' })
    mine.push({ to: '/profile', label: '个人中心', icon: 'user' })
    groups.push({ title: '我的', items: mine })
  } else {
    groups.push({ title: '账户', items: [{ to: '/login', label: '登录 / 注册', icon: 'user' }] })
  }
  return groups
}

/* ────────────────────────── 移动端底部导航（C09，v2.2.8）──────────────────────────
 * 375px 下底部 tabbar 此前只有 5 项，AI 助手 / 知识库 / 学习中心 / 求职工具
 * 全部藏在汉堡抽屉里（入口层级偏深）。现在：
 * - tabbar 固定 5 个高频页 + 1 个「工具」按钮，点开底部工具面板；
 * - 工具面板把核心 AI 工具、学习成长与账户入口分组平铺，一步直达；
 * - 标签文案（总览/简历/机会/投递/练习）集中在本文件，避免 App.vue 里三元表达式散落。
 */

/** 底部 tabbar 的 5 个高频页面（顺序即展示顺序；「工具」按钮由 App.vue 追加） */
export const MOBILE_TAB_PATHS = ['/', '/resume', '/jobs', '/applications', '/interview'] as const

export function mobileLabelOf(item: NavItem): string {
  return item.mobileLabel || item.label
}

/** 底部 tabbar 固定项（不含末位「工具」触发按钮） */
export function buildMobileTabbar(): NavItem[] {
  return MOBILE_TAB_PATHS
    .map((to) => primaryNav.find((i) => i.to === to))
    .filter((i): i is NavItem => Boolean(i))
}

/**
 * 底部「工具」面板分组：把 tabbar 之外的核心入口一次平铺。
 * 覆盖全部 toolNav 以及未进 tabbar 的 `/job`（JD 拆解）；
 * 登录用户带个人中心（管理员额外带管理后台），未登录带登录/注册。
 */
export function buildMobileToolSheet(opts: { loggedIn: boolean; admin: boolean }): MobileGroup[] {
  const jobItem = primaryNav.find((i) => i.to === '/job')
  const aiTools: NavItem[] = [
    ...toolNav.filter((i) => ['/agent', '/knowledge'].includes(i.to)),
    ...(jobItem ? [jobItem] : []),
    ...toolNav.filter((i) => i.to === '/resume/studio'),
  ]
  const growth = toolNav.filter((i) => ['/learning', '/career', '/salary', '/history'].includes(i.to))
  const mine: NavItem[] = []
  if (opts.loggedIn) {
    if (opts.admin) mine.push({ to: '/admin', label: '管理后台', icon: 'settings' })
    mine.push({ to: '/profile', label: '个人中心', icon: 'user' })
  } else {
    mine.push({ to: '/login', label: '登录 / 注册', icon: 'user' })
  }
  const groups: MobileGroup[] = []
  if (aiTools.length) groups.push({ title: 'AI 与工具', items: aiTools })
  if (growth.length) groups.push({ title: '学习与成长', items: growth })
  if (mine.length) groups.push({ title: '我的', items: mine })
  return groups
}
