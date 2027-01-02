import axios, { type InternalAxiosRequestConfig } from 'axios'
import { clearAuth, isTokenValid } from '../auth'
import { apiBaseUrl } from './baseUrl'
import { ensureAwake } from '../utils/backendWake'
import { finishAiTask, startAiTask } from '../utils/aiTasks'
import { buildSessionExpiredLoginUrl } from '../utils/sessionExpiry'
import { isPublicRoute } from '../utils/publicRoutes'
import { acquireRequestSlot } from '../utils/requestQueue'
import { reportNetworkFailure, reportNetworkSuccess } from '../utils/networkStatus'

/**
 * 后端 API 统一封装
 * - 鉴权基于 Authorization: Bearer 头，无 CSRF 风险
 * - 若未来切换到 Cookie 方案，需引入 CSRF Token
 * - 冷启动韧性：见 utils/backendWake.ts（实测 Render 免费层冷启动约 98s）
 */

export { apiBaseUrl }

/** 普通请求超时 */
export const DEFAULT_TIMEOUT = 90000

/**
 * AI 相关接口超时：冷启动 + AI 推理（UI 宣称出题通常需要 2-3 分钟）
 */
export const AI_TIMEOUT = 180000

/**
 * 认证接口超时。
 *
 * 2026-09-19 修正：实测线上（Render 免费层）冷启动 /actuator/health 耗时 **98.1s**，
 * 原值 90s 必然先于后端就绪而超时，导致「首次登录必失败」。
 * 提升至 150s 覆盖最慢的合法冷启动；配合 backendWake 的主动预热，正常情况下不会等到这个上限。
 */
export const AUTH_TIMEOUT = 150000

const api = axios.create({
  // baseURL 末尾不带 /api，请求时统一以 /api/xxx 开头
  // 这样同源场景下走反向代理，跨域场景下直连后端
  baseURL: apiBaseUrl || '/',
  timeout: DEFAULT_TIMEOUT,
})

/**
 * 长耗时 AI 接口路径特征。
 *
 * 用途：命中「AI 服务响应超时」专用文案（而非通用网络错误提示）。
 * 注意：**是否允许冷启动重放不再依赖本清单**——重放仅对幂等 GET 生效，
 * 从结构上杜绝 AI 生成类 POST 被重放导致的双份推理/重复入库。
 */
const AI_PATH_FRAGMENTS: readonly string[] = [
  '/api/resume/analyze',
  '/api/resume/upload',
  // v1.90.2：多张截图合并识别（OCR 多图 + 一次分析，耗时不亚于单图）
  '/api/resume/upload-images',
  '/api/resume/optimize',
  '/api/resume/import-url',
  // v1.90.0：第三方平台分享链接 → 抓取 PDF → 解析 → AI 分析
  '/api/resume/import-pdf-url',
  // v1.78.0：从已有简历自动填充（AI 结构化抽取，耗时接近一次对话）。
  // 只匹配 '/autofill' 而不是整个 '/api/resume/documents/'，
  // 否则列表/保存这些普通 CRUD 也会被抬到 180s 超时。
  '/autofill',
  '/api/interview/questions',
  '/api/interview/evaluate',
  '/api/interview/followup',
  '/api/interview/upload-image',
  '/api/interview/ask/stream',
  '/api/session/create',
  '/api/session/answer',
  '/api/knowledge/ask',
  '/api/knowledge/import',
  '/api/job/analyze',
  '/api/job/gap',
  '/api/job/letter',
  // v1.58.0：从岗位链接导入 JD（抓取 + AI 提炼）
  '/api/job/import-url',
  '/api/jobs/refresh',
  '/api/favorite/bank/start',
  '/api/agent/',
  // v1.35.0：求职 Skill 与投递台账（定制简历为 AI 生成）
  '/api/career/',
  '/api/application/',
  // v1.36.0：面试故事库（提炼/质检/追问均为 AI 调用）
  '/api/story-bank/',
]

/**
 * 判断是否为 AI 接口。
 *
 * 双通道判定，避免清单随接口演进而失效：
 * 1. 路径命中 {@link AI_PATH_FRAGMENTS}
 * 2. 调用方显式传入 AI_TIMEOUT（各视图的 AI 调用统一写法，等于自带标注）
 */
function isAiRequest(url: string | undefined, timeout?: number): boolean {
  if (timeout === AI_TIMEOUT) return true
  if (!url) return false
  return AI_PATH_FRAGMENTS.some((frag) => url.includes(frag))
}

/**
 * 判断是否为认证接口（用于区分超时错误信息）
 */
export function isAuthRequest(url: string | undefined): boolean {
  if (!url) return false
  return url.includes('/auth/login') || url.includes('/auth/register')
}

/** 从请求配置中解析「是否 AI 请求」（供错误处理复用） */
function isAiConfig(cfg: (InternalAxiosRequestConfig & { url?: string }) | undefined): boolean {
  return isAiRequest(cfg?.url, cfg?.timeout)
}

/**
 * 判定错误是否属于「后端冷启动 / 未就绪」信号。
 *
 * **只认明确的连接层信号**（Render 免费层实测）：
 * 1. 本地超时（后端仍在启动，连接被长时间挂起）→ ECONNABORTED
 * 2. 边缘节点返回 502/503/504 且响应体不是后端业务 JSON（后端进程尚未监听）
 * 3. 收到 HTML 响应（网关错误页 / SPA fallback）——拿到的不是后端业务响应
 *
 * **刻意排除「裸 Network Error」**（P2-04）：浏览器只报 net::ERR_FAILED / Network Error 时，
 * 前端**无法**区分「后端没起来」「请求被安全网关拦截（响应无 CORS 头）」「真实断网」。
 * 此前把它当作冷启动，导致 `' OR 1=1` 被 Render 边缘 WAF 以 403 拦截（HTML 页、无 CORS 头）时
 * 提示「后端服务唤醒超时（冷启动约需 1-2 分钟）」——与事实完全不符——并静默重放一次请求。
 * 现改由 isNetworkLayerFailure() 走中性文案，且**不重放**。
 *
 * 注意：后端业务 503（如「AI 服务暂时不可用」）走在 HTTP 200 + body.code 通道，
 * 在响应拦截器 fulfilled 分支就已被转成普通 Error，不会进入本判定，因此不会误判。
 */
export function isColdStartError(e: unknown): boolean {
  const err = e as {
    code?: string
    message?: string
    response?: { status?: number; data?: unknown; headers?: Record<string, string> }
  }
  if (!err) return false

  const headers = (err.response?.headers || {}) as Record<string, string>
  const renderRouting = String(headers['x-render-routing'] || '')
  const rawText = typeof err.response?.data === 'string' ? err.response.data : ''
  if (renderRouting.includes('hibernate') || rawText.includes('hibernate-wake-error')) {
    return true
  }

  const status = err.response?.status
  if (status === 502 || status === 503 || status === 504) {
    const body = err.response?.data
    const isBusinessJson =
      body != null && typeof body === 'object' && typeof (body as { code?: unknown }).code !== 'undefined'
    if (!isBusinessJson) return true
  }

  const contentType = String(err.response?.headers?.['content-type'] || '')
  const body = err.response?.data
  if (contentType.includes('text/html') || (typeof body === 'string' && body.includes('<html'))) {
    return true
  }

  if (err.code === 'ECONNABORTED') return true

  const msg = typeof err.message === 'string' ? err.message : ''
  return msg.includes('冷启动') || msg.includes('后端服务未响应')
}

/**
 * 判定是否属于「网络层失败」：请求已发出，但浏览器拿不到任何 HTTP 响应
 * （无 status、无 body，只有 axios 的裸 Network Error）。
 *
 * 浏览器侧**无法区分**以下三种来源，因此本判定只用于「换一句不臆测的文案」：
 * - 真实断网 / DNS / TLS 失败
 * - 跨域请求被安全网关拦截（如 Render 边缘 WAF 返回 403 但**不带 CORS 头**，
 *   浏览器只能上报 net::ERR_FAILED，见 UX 报告 P2-04）
 * - 请求被浏览器扩展 / 代理拦截
 *
 * 与冷启动的区别：后端未就绪时至少会给出 502/503/504 或本地超时这类明确信号，
 * 因此网络层失败**不触发冷启动文案**，也**不触发自动重放**。
 */
export function isNetworkLayerFailure(e: unknown): boolean {
  const err = e as { response?: { status?: number }; message?: string; code?: string }
  if (!err) return false
  // 拿到过 HTTP 响应就不是网络层失败（交给 status 分支判定）
  if (err.response?.status !== undefined) return false
  if (err.code === 'ECONNABORTED') return false
  const msg = typeof err.message === 'string' ? err.message : ''
  return msg.includes('Network Error')
}

/**
 * 是否由用户主动取消（AbortController）。
 *
 * <p>axios 1.x 在 `signal.abort()` 后抛出 `CanceledError`：无 `response`、`code === 'ERR_CANCELED'`、
 * `message === 'canceled'`（英文）。它既不是网络层失败也不是超时，必须单独识别，
 * 否则会落到响应拦截器的兜底分支，把英文 `canceled` 当成失败原因写进 AI 任务中心
 * —— 违背「永远不要把英文抛给用户」的约定。
 */
export function isRequestCanceled(e: unknown): boolean {
  const err = e as { code?: string; name?: string; message?: string; __CANCEL__?: boolean } | null
  if (!err) return false
  if (err.code === 'ERR_CANCELED') return true
  if (err.__CANCEL__ === true) return true
  if (err.name === 'CanceledError' || err.name === 'AbortError') return true
  return typeof err.message === 'string' && err.message === 'canceled'
}

/**
 * 统一错误信息提取，避免在各视图中重复 try/catch 模板
 * 用法：catch (e) { ElMessage.error(getErrMessage(e, '操作失败')) }
 *
 * 优先级：
 * 1. HTTP 错误响应中的后端友好 message（response.data.message）
 * 2. axios 拦截器已 reject 的 Error.message（业务错误、超时、网络错误）
 * 3. fallback 兜底
 */
export function getErrMessage(e: unknown, fallback: string): string {
  const err = e as { response?: { data?: { message?: string } }; message?: string }
  // 优先返回后端友好 message（HTTP 5xx 场景）
  const backendMsg = err?.response?.data?.message
  if (backendMsg) return backendMsg
  // 其次返回拦截器已处理过的 message（超时、网络错误、业务错误）
  if (e instanceof Error && e.message) return e.message
  // 最后兜底
  return err?.message || fallback
}

// 请求拦截器：自动注入 JWT token + Content-Type + 超时
api.interceptors.request.use(async (config) => {
  const token = localStorage.getItem('token')
  // 仅在 token 格式合法且未过期时注入，避免污染请求头
  if (token && isTokenValid(token)) {
    config.headers.Authorization = `Bearer ${token}`
  } else if (token && !isTokenValid(token)) {
    // token 非法或已过期：公开页只静默清掉并继续匿名请求，绝不把访客踢到登录页。
    clearAuth()
    if (window.location.pathname !== '/login' && !isPublicRoute(window.location.pathname)) {
      window.location.href = buildSessionExpiredLoginUrl(currentRelativeUrl())
    }
  }
  // FormData 时让浏览器自动设置 Content-Type（multipart/form-data + boundary）
  if (config.data instanceof FormData) {
    delete config.headers['Content-Type']
  } else {
    config.headers['Content-Type'] = 'application/json'
  }
  // AI 调用方未显式指定超时时，按 AI 接口兜底（避免用 90s 卡死长推理）。
  // P2-15：这里必须同时判断「等于实例默认值」——axios 在合并配置时就把实例默认的
  // 90000 填进了 config.timeout，`=== undefined` 永远不成立，AI 兜底实际上从未生效。
  if (isAiRequest(config.url) && (config.timeout === undefined || config.timeout === DEFAULT_TIMEOUT)) {
    config.timeout = AI_TIMEOUT
  }
  // 认证接口使用更长超时（Render 冷启动兜底）
  if (isAuthRequest(config.url)) {
    config.timeout = AUTH_TIMEOUT
  }
  // N3：托管长耗时 AI 任务（全局任务中心据此展示「进行中 / 已完成」，视图零改动）
  const aiTaskId = startAiTask(config.url)
  if (aiTaskId) (config as { __aiTaskId?: string }).__aiTaskId = aiTaskId
  // 并发闸门（v2.3.0 · Q03）：同时在途最多 requestQueue.maxConcurrent 个，
  // 避免页面首屏 6–9 个并发请求在同一瞬间放行、叠加后端限流触发 429。
  const release = await acquireRequestSlot()
  ;(config as { __releaseSlot?: () => void }).__releaseSlot = release
  return config
})

/** 释放请求占用的并发名额（幂等；由响应拦截器两个分支调用） */
function releaseSlot(config: unknown): void {
  const cfg = config as { __releaseSlot?: () => void } | undefined
  if (cfg && typeof cfg.__releaseSlot === 'function') {
    const fn = cfg.__releaseSlot
    cfg.__releaseSlot = undefined
    fn()
  }
}

/** 当前页面相对地址（含查询串），用于登录后回跳 */
function currentRelativeUrl(): string {
  return window.location.pathname + window.location.search
}

// 响应拦截器：统一处理返回结构和 401 跳登录
api.interceptors.response.use(
  (response) => {
    releaseSlot(response?.config)
    const aiTaskId = (response.config as { __aiTaskId?: string } | undefined)?.__aiTaskId
    const data = response.data
    // 防御：返回 HTML（SPA fallback / 代理错误页）时按来源区分说明，不一概甩锅「反向代理配置」
    // 注意：data 可能为 null/undefined，需用安全转换
    if (typeof data === 'string' && (data.trim().startsWith('<!DOCTYPE') || data.includes('<html'))) {
      finishAiTask(aiTaskId, false, '收到 HTML 响应')
      return Promise.reject(new Error('服务返回了非 JSON 页面：可能是反向代理回退或网关错误页，请稍后重试；若持续出现请联系管理员'))
    }
    // 后端 Result<T> 结构：{code, message, data}
    if (data && typeof data.code !== 'undefined') {
      if (data.code === 200 || data.code === 0) {
        finishAiTask(aiTaskId, true)
        reportNetworkSuccess()
        return data.data
      }
      finishAiTask(aiTaskId, false, data.message || '请求失败')
      // 能拿到业务 JSON 说明后端进程在线：解除降级态（业务失败 ≠ 服务不可用）
      reportNetworkSuccess()
      // 附带 response/code，便于调用方对 HTTP 200 + code=503/400 的旧式响应也能识别真实状态码
      return Promise.reject(Object.assign(new Error(data.message || '请求失败'), { response, code: data.code }))
    }
    finishAiTask(aiTaskId, true)
    reportNetworkSuccess()
    return data
  },
  async (error) => {
    const cfg = error.config as (InternalAxiosRequestConfig & { url?: string; __retried?: boolean }) | undefined
    // 并发闸门：无论成功失败，先释放本次占用的名额（幂等）
    releaseSlot(error.config)
    // N3：失败也要收口 AI 任务（否则任务中心会一直显示「进行中」）
    const aiTaskId = (cfg as { __aiTaskId?: string } | undefined)?.__aiTaskId
    const url = cfg?.url || ''
    const method = String(cfg?.method || 'get').toLowerCase()

    // 用户主动取消（AbortController）必须最先分流：取消是用户预期行为，不是故障。
    // 若放到后面，CanceledError 会被判成网络层失败/超时，任务中心显示英文 "canceled"。
    if (isRequestCanceled(error)) {
      // 第 4 参 cancelled=true 必须传：否则任务中心会把「用户自己停下」渲染成
      // 红框「失败」，用户回头看到会以为服务坏了，再重发一次 —— 白烧一份额度。
      finishAiTask(aiTaskId, false, '已取消', true)
      error.message = '已取消本次请求'
      return Promise.reject(error)
    }

    // 401 与 403 语义不同，必须分开处理（P2-05）：
    // - 401 未认证 / 令牌失效 → 清 token 跳登录。
    //   后端 SecurityConfig 已配置 AuthenticationEntryPoint，未认证时返回
    //   401 + JSON（{"code":401,"message":"登录已过期或未登录，请重新登录"}），
    //   不再依赖「未配置时 Spring 默认返回 403」的旧假设。
    // - 403 已登录但无权访问 → **保留会话**，仅提示，绝不静默清 token 把人弹走。
    //   此前两者同等处理：一旦出现带 CORS 头的 403（网关策略调整、同源反向代理、
    //   或后端权限 403 直连同源路径），用户会被静默登出并丢失当前操作上下文。
    if (error.response?.status === 401) {
      const hadToken = !!localStorage.getItem('token')
      const pathname = window.location.pathname
      // 公开页收到 401 不整页跳登录：公开内容仍可正常浏览，交由触发点引导登录。
      if (hadToken) {
        clearAuth()
        if (pathname !== '/login' && !isPublicRoute(pathname)) {
          window.location.href = buildSessionExpiredLoginUrl(currentRelativeUrl())
        }
      }
      // 区分「未登录」与「登录已过期」，不把后端笼统的「登录已过期或未登录」直接抛给用户
      error.message = hadToken ? '登录已过期，请重新登录' : '请先登录后再使用该功能'
      finishAiTask(aiTaskId, false, hadToken ? '登录已过期' : '请先登录')
      // 能返回 401 说明后端在线：解除可能的降级态
      reportNetworkSuccess()
      return Promise.reject(error)
    }

    if (error.response?.status === 403) {
      reportNetworkSuccess()
      const body = error.response.data as { code?: number; message?: string } | undefined
      const isBusinessJson =
        body != null && typeof body === 'object' && typeof body.code !== 'undefined'
      if (isBusinessJson) {
        // 后端业务 403（如 /api/admin/** 返回「无权访问该资源」）：保留会话，透传后端文案
        error.message = body.message || '无权访问该资源'
      } else {
        // 无业务体的 403：通常是应用之外的安全网关拦截页（HTML），给出可操作说明
        error.message = '请求被安全策略拦截，请修改输入内容后重试'
      }
      finishAiTask(aiTaskId, false, error.message)
      return Promise.reject(error)
    }

    // P3-06 / C-12（v2.2.0）：非 2xx 返回 HTML 时区分「安全网关/WAF 拦截」与「服务不可用」
    // 此前 400/406 等 HTML 页会落到通用英文或冷启动文案，误导用户去改输入或怀疑反向代理。
    const rawErrData = error.response?.data
    if (error.response?.status !== 429 && typeof rawErrData === 'string' && (rawErrData.trim().startsWith('<!DOCTYPE') || rawErrData.toLowerCase().includes('<html'))) {
      const st = Number(error.response.status)
      if (st === 400 || st === 403 || st === 406 || st === 414 || st === 431) {
        error.message = `请求被安全网关拦截（HTTP ${st}）：请移除输入中的脚本标签、特殊符号或超长参数后重试`
      } else if (st >= 500) {
        // 502/503/504 HTML 网关页沿用下方 coldStart 文案
      } else {
        error.message = `服务返回异常页面（HTTP ${st}），请稍后重试或换个页面路径访问`
      }
      if (!(st >= 500)) {
        finishAiTask(aiTaskId, false, error.message)
        return Promise.reject(error)
      }
    }

    // 429 限流（契约 docs/api-error-contract.md §4/§5：429 = 额度/配额耗尽，
    // 「展示限流提示 + 禁止自动重试 + 倒计时」，且必须与 503「服务不可用」区分开）。
    //
    // 为什么必须有这个分支：后端从两处返回真 429 ——
    //   1) 拦截器级 IP 限流（RateLimitInterceptor，60 次/分钟）
    //   2) AI 端点按用户配额（AiRateLimitFilter：普通 60 次/分钟、/api/agent 20 次/分钟）
    // 此前没有本分支，两者都落到最下面的通用文案，用户只看到英文
    // "Request failed with status code 429"，既不知道是限流、也不知道等多久。
    //
    // ⚠️ 位置约束：本分支必须在 `const coldStart = isColdStartError(error)` **之前** 就
    // `return Promise.reject`。若挪到冷启动重放逻辑之后，429 会先被当作「后端未就绪」重放一次
    // —— 重放只会再吃一次限流、并把配额打得更干（契约明确要求「禁止自动重试」）。
    if (error.response?.status === 429) {
      const body = error.response.data as { code?: number; message?: string } | undefined
      const isBusinessJson =
        body != null && typeof body === 'object' && typeof body.code !== 'undefined'
      // 优先用后端中文文案（AI 配额文案带「上限 N 次/分钟」，注册限流带「请稍后再试」），
      // 其次兜底，最后才是 axios 的英文 message —— 永远不要把英文抛给用户。
      const baseMsg = (isBusinessJson && body?.message) || '操作过于频繁，请稍后再试'
      // Retry-After（秒）供页面做倒计时；解析失败就不带该字段，页面回退到默认文案。
      const retryAfterRaw = (error.response.headers as Record<string, string> | undefined)?.[
        'retry-after'
      ]
      const retryAfter = Number(retryAfterRaw)
      const hasRetryAfter = Number.isFinite(retryAfter) && retryAfter > 0
      if (hasRetryAfter) {
        Object.assign(error, { retryAfter })
      }
      // v2.3.0（Q03）：把「等多久」直接写进提示里，让用户能区分限流与宕机；
      // 没有 Retry-After 头时给默认等待建议，而不是让用户对着「操作过于频繁」盲等。
      error.message = baseMsg + (hasRetryAfter
        ? `（已限流：约 ${Math.ceil(retryAfter)} 秒后可重试，请勿连续点击）`
        : '（已限流：请暂停操作 15 秒左右再试，连续点击会延长限流时间）')
      // 上报全局降级态：横幅展示倒计时与重试入口，不再靠多条重复 toast 刷屏
      reportNetworkFailure('limit', error.message, hasRetryAfter ? retryAfter : undefined)
      // 与 401/403 分支一致地收口 AI 任务中心，否则被限流的 AI 任务会一直显示「进行中」
      finishAiTask(aiTaskId, false, error.message)
      return Promise.reject(error)
    }

    // 透传后端业务 JSON 的中文 message 到 error.message（例如 Result.error(503, ...) 走 HTTP 503）：
    // 否则 e.message 是英文 "Request failed with status code 503"，AI 任务中心也会记下英文报错。
    // 注意放在冷启动判定之前不影响 isColdStartError（它只看 response.data，不看 message）。
    const bizBody = error.response?.data as { message?: unknown } | undefined
    if (bizBody && typeof bizBody === 'object' && typeof bizBody.message === 'string' && bizBody.message.trim()) {
      error.message = bizBody.message
    }

    const coldStart = isColdStartError(error)
    // 一旦识别为冷启动/休眠唤醒信号，立刻进入全局降级态（横幅展示唤醒进度 + 自动探测），
    // 不等到长轮询结束才告知用户 —— 这正是 Q01 场景（503 持续 3–4 分钟）。
    if (coldStart) {
      reportNetworkFailure('wake', '后端服务正在唤醒，恢复后会自动提示')
    }

    // 冷启动自动重放：**仅对「非 AI 的幂等 GET」生效**。
    // 设计取舍（2026-09-19 收紧）：
    // - 原实现按「非 AI 路径」放行重放，但 AI 路径清单无法穷举（/api/job/analyze、
    //   /api/resume/optimize、POST /api/session/{id}/questions、/api/interview/followup 等
    //   长期游离在清单之外），一旦命中会静默重放 → **双份 AI 推理 + 重复入库**；
    //   同理非 AI 的 POST（如收藏切换）重放也会造成重复写入。
    // - 改为「方法 + AI 标记」双重判定后：非幂等请求永不重放，AI 请求永不重放，
    //   风险从"清单维护是否跟得上"变为结构性保证。
    // - 登录/注册是 POST，由 LoginView 的显式唤醒 + 单次重试流程负责（见 authWithRetry）。
    if (
      coldStart &&
      cfg &&
      !cfg.__retried &&
      method === 'get' &&
      !isAiConfig(cfg) &&
      !url.includes('/api/info')
    ) {
      cfg.__retried = true
      try {
        const awake = await ensureAwake()
        if (awake) {
          return await api.request(cfg)
        }
      } catch {
        // 唤醒或重放失败，落到下方统一文案
      }
      const friendly = '后端服务唤醒超时，请稍后重试（免费实例冷启动通常 1–3 分钟，最慢可能超过 8 分钟）'
      reportNetworkFailure('wake', friendly)
      const wrapped = Object.assign(new Error(friendly), { config: cfg, response: error.response })
      return Promise.reject(wrapped)
    }

    // 超时单独提示，根据接口类型区分错误信息
    if (error.code === 'ECONNABORTED') {
      if (isAiConfig(cfg)) {
        error.message = 'AI 服务响应超时，可能正在冷启动或推理中，请稍后重试'
      } else if (isAuthRequest(url)) {
        error.message = '后端服务正在冷启动（首次访问通常需 1–3 分钟唤醒，最慢可能超过 8 分钟），请稍等后重试'
        reportNetworkFailure('wake', error.message)
      } else {
        error.message = '请求超时，后端服务可能正在冷启动，请稍后重试'
        reportNetworkFailure('wake', error.message)
      }
    } else if (coldStart) {
      // 502/503/504 与 HTML 响应此前会原样抛出 "Request failed with status code 502"
      // 这类无法理解的英文错误（且不触发任何重试），现统一转为可读、可操作的文案
      if (isAiConfig(cfg)) {
        error.message = 'AI 服务暂时不可用（后端可能正在冷启动或上游节点波动），请稍后重试'
      } else {
        error.message = '后端服务未响应，可能正在冷启动，请稍后重试（免费实例冷启动通常 1–3 分钟）'
      }
    } else if (isNetworkLayerFailure(error)) {
      // 网络层失败（拿不到任何 HTTP 响应）：可能是断网、后端实例重启/冷启动（如 Render
      // 代理层 hibernate-wake-error 503 不带 CORS 头），也可能是网关拦截。前端无法区分，
      // 因此只给网络/服务可用性的中性说明，绝不臆测成「用户输入了特殊符号」。
      error.message =
        '请求未收到响应：可能是网络波动、后端实例正在唤醒/重启或网关临时不可达，请稍后重试（通常 1–3 分钟内恢复）；若持续失败请检查网络连接'
      // 单次抖动不降级（阈值：10s 内 ≥2 次），避免偶尔一次断网就弹全站横幅
      reportNetworkFailure('network', error.message)
    } else if (error.response?.status && Number(error.response.status) >= 500) {
      // 后端在线但 5xx：可能是数据库/上游依赖异常，连续多次才进入降级态
      reportNetworkFailure('error', error.message)
    } else if (error.response?.status) {
      // 其余 4xx 业务错误：服务在线，解除降级态
      reportNetworkSuccess()
    }

    finishAiTask(aiTaskId, false, error.message)
    return Promise.reject(error)
  }
)

export default api
