import { describe, expect, it } from 'vitest'
import { isProtectedRoute, isPublicRoute } from './publicRoutes'

describe('publicRoutes（P1-02 路由公开性判定）', () => {
  it('首页 / 登录页 / 招聘广场与岗位详情 / 404 未匹配路径都属于公开侧', () => {
    expect(isPublicRoute('/')).toBe(true)
    expect(isPublicRoute('/login')).toBe(true)
    expect(isPublicRoute('/jobs')).toBe(true)
    expect(isPublicRoute('/jobs/123')).toBe(true)
    expect(isPublicRoute('/jobs/999999')).toBe(true)
    // 404：router 的 :pathMatch(.*)* 兜底，路径本身不在业务清单里
    expect(isPublicRoute('/no-such-page')).toBe(true)
    expect(isPublicRoute('/foo/bar/baz')).toBe(true)
  })

  it('业务页面需要登录（含子路径与末尾斜杠）', () => {
    for (const p of ['/resume', '/resume/history', '/resume/studio', '/job',
      '/agent', '/career', '/salary', '/applications', '/interview', '/history',
      '/learning', '/calendar', '/wrong-book', '/favorites', '/progress', '/profile',
      '/knowledge', '/admin']) {
      expect(isProtectedRoute(p)).toBe(true)
    }
    expect(isProtectedRoute('/resume/')).toBe(true)
  })

  it('岗位详情 /jobs/:id 公开可读（与 SecurityConfig GET /api/jobs/** permitAll 一致）', () => {
    expect(isProtectedRoute('/jobs/123')).toBe(false)
    expect(isProtectedRoute('/jobs')).toBe(false)
  })

  it('空路径按公开处理（浏览器尚未就绪时不应误跳登录）', () => {
    expect(isPublicRoute('')).toBe(true)
  })

  it('前缀不会误判（/job 不应命中 /jobs，反之亦然）', () => {
    expect(isProtectedRoute('/jobs')).toBe(false)
    expect(isProtectedRoute('/job')).toBe(true)
    expect(isPublicRoute('/jobless')).toBe(true)
  })
})
