// OfferGo v2.2.0 本地真机 E2E（headless Chrome + CDP + 真实同源构建产物 + 确定性 API 桩）
// 产物位于仓库外 D:/xm/e2e/dist-220-e2e（以 VITE_API_BASE_URL="" 构建）
import http from 'node:http'
import fs from 'node:fs'
import path from 'node:path'
import { spawn, execSync } from 'node:child_process'

const DIST = 'D:/xm/e2e/dist-220-e2e'
const HTTP_PORT = 4198
const CDP_PORT = 9648
const ORIGIN = `http://127.0.0.1:${HTTP_PORT}`
const SHOT_DIR = 'D:/xm/e2e/shots-220'
const PROFILE = `D:/xm/chrome-e2e-220-${Date.now()}`
fs.mkdirSync(SHOT_DIR, { recursive: true })

const b64u = (obj) => Buffer.from(JSON.stringify(obj)).toString('base64url')
const FAKE_TOKEN = `${b64u({ alg: 'HS256', typ: 'JWT' })}.${b64u({ sub: '42', exp: Math.floor(Date.now() / 1000) + 3600 })}.sigpart1234567890`

const calls = []
const evalCalls = []
const questionBodies = []
let feedbackPublicCalls = 0

const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.mjs': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.woff2': 'font/woff2',
  '.webmanifest': 'application/manifest+json',
  '.xml': 'application/xml',
  '.txt': 'text/plain; charset=utf-8',
}

const SECURITY_HEADERS = {
  'Permissions-Policy': 'geolocation=(), microphone=(self), camera=()',
  'Content-Security-Policy': `default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data: blob: https:; connect-src 'self' ${ORIGIN}; worker-src 'self' blob:; object-src 'none'; base-uri 'none'; frame-ancestors 'none'`,
}

const JOB_1 = {
  id: 11314,
  title: 'Java 后端开发工程师',
  companyName: '腾讯',
  platform: '腾讯招聘',
  location: '深圳',
  salary: '20-35K',
  recruitType: 'SOCIAL',
  applyUrl: 'http://careers.tencent.com/jobdesc.html?postId=123',
  description: '负责后端系统研发。',
  requirements: '熟悉 Java。',
  active: true,
}

const server = http.createServer(async (req, res) => {
  const u = new URL(req.url || '/', ORIGIN)
  const p = u.pathname
  let bodyText = ''
  if (req.method !== 'GET' && req.method !== 'HEAD') {
    bodyText = await new Promise((r) => { let s = ''; req.on('data', (c) => s += c); req.on('end', () => r(s)) })
  }

  const json = (data, status = 200) => {
    res.writeHead(status, { 'Content-Type': 'application/json; charset=utf-8', 'Cache-Control': 'no-store', ...SECURITY_HEADERS })
    res.end(JSON.stringify({ code: status === 200 ? 200 : status, message: status === 200 ? 'success' : (data?.message || 'error'), data, timestamp: Date.now() }))
  }

  if (p.startsWith('/api/')) {
    let body = null
    try { body = bodyText ? JSON.parse(bodyText) : null } catch { body = bodyText }
    calls.push({ method: req.method, path: p })

    if (p === '/api/auth/me') return json({ id: 42, username: 'ux_e2e_220', email: 'a@b.com', emailVerified: true })
    if (p === '/api/info') return json({ name: 'AI 智能面试辅助平台', version: '2.2.0' })
    if (p === '/api/notifications') return json({ unread: 0, items: [] })
    if (p === '/api/tasks/summary') return json({ total: 0, running: 0, queued: 0, failed: 0 })
    if (p === '/api/feedback/public' && req.method === 'POST') {
      feedbackPublicCalls++
      return json({ id: 901, userId: null, type: body.type, content: body.content, status: 'OPEN' })
    }
    if (p === '/api/jobs/meta') {
      return json({
        industries: ['互联网'], jobTypes: ['技术'], sources: ['内置精选'],
        recruitCounts: { AUTUMN: 173, SPRING: 11, SOCIAL: 5370, INTERN: 647, PART_TIME: 36, TARGETED: 14 },
        overseasCount: 2228, overseasSources: ['RemoteOK 全球远程'], lastUpdatedAt: new Date().toISOString(),
      })
    }
    if (p === '/api/jobs' && req.method === 'GET') {
      return json({ total: 1, page: 0, size: 10, items: [JOB_1] })
    }
    if (p === '/api/jobs/11314') return json(JOB_1)
    if (p === '/api/jobs/favorite') return json({ items: [], total: 0 })
    if (p === '/api/jobs/favorite/ids') return json([])
    if (p === '/api/favorite/ids') return json([])
    if (p === '/api/session/list') return json([])
    if (p === '/api/stats/trend') return json([])
    if (p === '/api/stats/dashboard') return json({ avgInterviewScore: 0, completedInterviews: 0 })
    if (p === '/api/knowledge/question-summary') return json({ byCategory: [] })
    if (p === '/api/application/list') return json({ items: [], total: 0 })
    if (p === '/api/story-bank') return json({ items: [], stories: [] })
    if (p === '/api/knowledge/search') {
      const arr = [
        { id: 'p-redis', content: 'Redis 持久化：RDB 是定时快照，AOF 记录写命令', category: '中间件', similarity: 0.78, distance: 0.22, owned: true, source: '个人知识' },
        { id: 's-redis', content: 'Redis 持久化机制与配置对比', category: '中间件', similarity: 0.68, distance: 0.32, owned: false, source: '共享知识' },
      ]
      return json(JSON.stringify(arr))
    }
    if (p === '/api/interview/upload-image' && req.method === 'POST') {
      return json({ url: 'https://example.supabase.co/storage/v1/object/public/resumes/pic.png' })
    }
    if (p === '/api/interview/questions' && req.method === 'POST') {
      questionBodies.push(body)
      return json(JSON.stringify([
        { id: 11, question: '请介绍 Java 线程池的核心参数与执行流程', category: 'Java 并发', difficulty: 'MEDIUM', keyPoints: ['核心参数'], referenceAnswer: '核心参数包括核心线程数、最大线程数、队列' },
        { id: 12, question: 'Redis 持久化 RDB 与 AOF 的区别是什么', category: 'Redis', difficulty: 'EASY', keyPoints: ['快照与日志'], referenceAnswer: 'RDB 定时快照，AOF 追加命令' },
      ]))
    }
    if (p === '/api/tasks/interview/questions' && req.method === 'POST') {
      questionBodies.push(body)
      // 任务中心关闭或未启用时回退同步（这里返回 503 模拟未启用，让 runServerTask 走 fallback 同步）
      return json({ message: '任务中心未启用' }, 503)
    }
    if (p === '/api/session/create' && req.method === 'POST') {
      return json({ sessionId: 'sess-e2e-220' })
    }
    if (p === '/api/session/sess-e2e-220/questions' && req.method === 'POST') {
      const arr = Array.isArray(body) ? body.map((q, i) => ({ ...q, id: 11 + i })) : []
      return json(arr)
    }
    if (p === '/api/session/answer' && req.method === 'POST') return json({ ok: true })
    if (p === '/api/interview/evaluate' && req.method === 'POST') {
      evalCalls.push({ hasImage: !!body?.imageUrl, userAnswer: body?.userAnswer })
      if (body?.imageUrl) {
        return json({ message: 'AI 评估服务暂时繁忙' }, 503)
      }
      return json(JSON.stringify({ overallScore: 76, completeness: 70, accuracy: 80, expression: 75, strengths: ['思路清晰'], weaknesses: ['缺少举例'], improvements: ['建议补充一个并发场景实例'] }))
    }
    // 其余查询统一给空对象/数组安全兜底
    return json({ items: [], list: [], byCategory: [], total: 0 })
  }

  // 静态文件与 SPA fallback
  let filePath = path.join(DIST, p === '/' ? 'index.html' : p)
  if (!fs.existsSync(filePath) || fs.statSync(filePath).isDirectory()) {
    const ext = path.extname(p)
    if (ext && ext !== '.html') {
      res.writeHead(404, SECURITY_HEADERS)
      res.end('not found')
      return
    }
    filePath = path.join(DIST, 'index.html')
  }
  const ext = path.extname(filePath)
  res.writeHead(200, {
    'Content-Type': MIME[ext] || 'application/octet-stream',
    'Cache-Control': 'no-cache',
    ...SECURITY_HEADERS,
  })
  fs.createReadStream(filePath).pipe(res)
})

await new Promise((r) => server.listen(HTTP_PORT, '127.0.0.1', r))
console.log('server listening on', ORIGIN)

const chrome = spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', [
  '--headless=new', `--remote-debugging-port=${CDP_PORT}`, `--user-data-dir=${PROFILE}`,
  '--no-first-run', '--no-default-browser-check', '--disable-gpu', '--disable-dev-shm-usage',
  '--window-size=1366,860', 'about:blank',
], { stdio: 'ignore' })

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))
let ws = null
let seq = 1
const pending = new Map()
const cspErrors = []
const results = []

async function connectCdp() {
  for (let i = 0; i < 50; i++) {
    try {
      const list = await (await fetch(`http://127.0.0.1:${CDP_PORT}/json/list`)).json()
      const page = list.find((t) => t.type === 'page')
      if (page) {
        ws = new WebSocket(page.webSocketDebuggerUrl)
        await new Promise((res, rej) => { ws.onopen = res; ws.onerror = rej })
        ws.onmessage = (ev) => {
          const m = JSON.parse(ev.data)
          if (m.method === 'Log.entryAdded') {
            const e = m.params.entry
            const txt = (e.text || '') + ' ' + (e.url || '')
            if (/Content Security Policy|Refused to create a worker|violates the following/i.test(txt)) cspErrors.push(txt.slice(0, 300))
          }
          if (m.method === 'Runtime.consoleAPICalled' && m.params.type === 'error') {
            const txt = m.params.args.map((a) => a.value || a.description || '').join(' ')
            if (/Content Security Policy|Refused to create a worker|heartbeat-worker/i.test(txt)) cspErrors.push(txt.slice(0, 300))
          }
          if (m.id && pending.has(m.id)) {
            const p = pending.get(m.id)
            pending.delete(m.id)
            m.error ? p.reject(new Error(JSON.stringify(m.error))) : p.resolve(m.result)
          }
        }
        await send('Page.enable')
        await send('Runtime.enable')
        await send('Log.enable')
        await send('Network.enable')
        return
      }
    } catch { /* retry */ }
    await sleep(200)
  }
  throw new Error('CDP 连接失败')
}

function send(method, params = {}) {
  return new Promise((resolve, reject) => {
    const id = seq++
    pending.set(id, { resolve, reject })
    ws.send(JSON.stringify({ id, method, params }))
  })
}

async function evalJs(expression) {
  const r = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true })
  if (r.exceptionDetails) throw new Error('evalJs exception: ' + JSON.stringify(r.exceptionDetails).slice(0, 400))
  return r.result.value
}

async function waitFor(exprStr, timeoutMs = 12000, label = exprStr) {
  const t0 = Date.now()
  while (Date.now() - t0 < timeoutMs) {
    try { if (await evalJs(exprStr)) return } catch { /* navigating */ }
    await sleep(150)
  }
  throw new Error(`waitFor 超时: ${label}`)
}

async function goto(route) {
  await send('Page.navigate', { url: ORIGIN + route })
  await sleep(500)
  await waitFor('document.readyState === "complete"', 8000)
  await sleep(400)
}

async function seedAuth() {
  await goto('/login')
  await evalJs(`localStorage.setItem('token', ${JSON.stringify(FAKE_TOKEN)}); localStorage.setItem('username', 'ux_e2e_220'); true`)
}

async function shot(name) {
  const r = await send('Page.captureScreenshot', { format: 'png' })
  fs.writeFileSync(path.join(SHOT_DIR, name), Buffer.from(r.data, 'base64'))
}

const assert = (cond, msg) => { if (!cond) throw new Error(msg || 'assert failed') }
const NATIVE_SET = `(function(sel, val) {
  var el = typeof sel === 'string' ? document.querySelector(sel) : sel;
  var proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : (el.tagName === 'SELECT' ? HTMLSelectElement.prototype : HTMLInputElement.prototype);
  Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, val);
  el.dispatchEvent(new Event(el.tagName === 'SELECT' ? 'change' : 'input', { bubbles: true }));
})`

try {
  await connectCdp()

  await test('01 P1-01/P2-01 麦克风权限不被禁用，同源心跳 Worker 在 CSP 下正常运行', async () => {
    await goto('/')
    const r = await evalJs(`(async () => {
      const allowed = document.featurePolicy.allowsFeature('microphone');
      const ts = await new Promise((resolve, reject) => {
        const w = new Worker('/heartbeat-worker.js');
        const timer = setTimeout(() => reject(new Error('worker timeout')), 2500);
        w.onmessage = (e) => { clearTimeout(timer); w.postMessage({ cmd: 'stop' }); w.terminate(); resolve(e.data); };
        w.postMessage({ cmd: 'start', ms: 200 });
      });
      return { allowed, ts, okNum: typeof ts === 'number' && ts > 1000000 };
    })()`)
    assert(r.allowed === true, 'allowsFeature(microphone) 必须为 true: ' + JSON.stringify(r))
    assert(r.okNum, '同源 Worker 必须回传心跳时间戳')
    await sleep(600)
    assert(cspErrors.length === 0, '不得出现 CSP 错误: ' + JSON.stringify(cspErrors))
  })

  await test('02 P2-04 游客从页脚直接打开意见反馈并免登录提交成功', async () => {
    await goto('/')
    await waitFor('document.querySelector(".app-footer")', 8000)
    await evalJs(`[...document.querySelectorAll('.app-footer button')].find(b => b.textContent.trim() === '意见反馈').click()`)
    await waitFor('document.querySelector("[data-feedback-dialog] form textarea")', 5000)
    await sleep(500) // 等对话框过渡动画完成
    const fbHitCheck = await evalJs(`(() => {
      const dlg = document.querySelector('.el-dialog');
      const r = dlg.getBoundingClientRect();
      const hit = document.elementFromPoint(r.left + r.width / 2, r.top + 20);
      return { inViewport: r.width > 300 && r.top >= 0, hitInside: !!(hit && (dlg.contains(hit) || hit === dlg)) };
    })()`)
    assert(fbHitCheck.inViewport && fbHitCheck.hitInside, '弹窗必须在视口内且顶层命中不被遮挡: ' + JSON.stringify(fbHitCheck))
    const pageInput = await evalJs(`document.querySelector('[data-feedback-dialog]').textContent.includes('游客可直接免登录提交')`)
    assert(pageInput, '游客弹窗应说明免登录可提交')
    await evalJs(`${NATIVE_SET}(document.querySelector('[data-feedback-dialog] textarea'), '游客端到端测试反馈：页脚弹窗无需登录即可直接提交问题描述。')`)
    await shot('02-guest-feedback.png')
    await evalJs(`document.querySelector('[data-feedback-dialog] button[type="submit"]').click()`)
    await waitFor(`document.querySelector('[data-feedback-dialog]')?.textContent.includes('反馈已提交')`, 5000)
    assert(feedbackPublicCalls === 1, '应恰好调用一次 /api/feedback/public，实际=' + feedbackPublicCalls)
  })

  await test('03 P2-02/P2-03 历史页直达简历历史入口，FAQ 与协议条款不再过时', async () => {
    await seedAuth()
    await goto('/history')
    await waitFor('document.body.textContent.includes("简历分析记录")', 8000)
    const linkHref = await evalJs(`document.querySelector('a.hc-tab.link')?.getAttribute('href')`)
    assert(linkHref === '/resume/history', '简历历史直达链接 href 不正确: ' + linkHref)
    await goto('/')
    await evalJs(`[...document.querySelectorAll('.app-footer button')].find(b => b.textContent.trim() === '帮助与 FAQ').click()`)
    await waitFor(`document.body.textContent.includes('默认使用邮箱验证码重置')`, 4000)
    const faqBad = await evalJs(`document.body.textContent.includes('注册邮箱未经验证')`)
    assert(!faqBad, 'FAQ 不得再含「注册邮箱未经验证」')
    await evalJs(`[...document.querySelectorAll('button')].find(b => b.textContent.trim() === '我知道了' && b.offsetParent !== null)?.click()`)
    await sleep(400)
    await evalJs(`[...document.querySelectorAll('.app-footer button')].find(b => b.textContent.trim() === '用户协议').click()`)
    await waitFor(`document.body.textContent.includes('版本 v1.1')`, 4000)
    const termsBad = await evalJs(`document.body.textContent.includes('当前注册邮箱未经验证流程')`)
    assert(!termsBad, '用户协议不得再含过时邮箱条款')
  })

  await test('04 P3-16 知识库快速检索展示个人/共享来源标注', async () => {
    await seedAuth()
    await goto('/knowledge')
    await evalJs(`[...document.querySelectorAll('button')].find(b => b.textContent.trim() === '快速检索').click()`)
    await sleep(300)
    const inputs = await evalJs(`[...document.querySelectorAll('input')].filter(i => i.placeholder && i.placeholder.includes('HashMap')).length`)
    assert(inputs > 0, '快速检索输入框应渲染')
    await evalJs(`${NATIVE_SET}('[placeholder*="HashMap"]', 'Redis 持久化')`)
    await evalJs(`[...document.querySelectorAll('button')].find(b => b.textContent.trim() === '检索').click()`)
    await waitFor(`document.querySelectorAll('.search-item').length >= 2`, 5000)
    const labels = await evalJs(`[...document.querySelectorAll('.search-item .source-badge')].map(e => e.textContent.trim())`)
    assert(labels[0] === '个人知识' && labels[1] === '共享知识', '来源标注顺序不对: ' + JSON.stringify(labels))
  })

  await test('05 P3-14 成长趋势无已评分场次时统计卡显示「—」而非 0', async () => {
    await seedAuth()
    await goto('/progress')
    await waitFor(`document.querySelectorAll('.stat-card').length >= 4`, 8000)
    await sleep(800)
    const vals = await evalJs(`[...document.querySelectorAll('.stat-card')].slice(0, 4).map(c => c.querySelector('.stat-value').textContent.trim())`)
    assert(vals[0] === '0' && vals[1] === '—' && vals[2] === '—' && vals[3] === '—', '空态统计卡数值不符: ' + JSON.stringify(vals))
  })

  await test('06 P3-03/P3-08 海外视图口径说明、离线禁用搜索刷新并在恢复在线后启用', async () => {
    await goto('/jobs')
    await waitFor('document.querySelector(".filter-chips")', 8000)
    await evalJs(`[...document.querySelectorAll('.filter-chips button')].find(b => b.textContent.includes('海外远程')).click()`)
    await waitFor('!!document.querySelector(".overseas-type-note")', 4000)
    const socialBadgeShown = await evalJs(`(() => {
      const b = [...document.querySelectorAll('.filter-chips button')].find(x => x.textContent.trim().startsWith('社招'));
      return !!(b && b.querySelector('.tab-count'));
    })()`)
    assert(!socialBadgeShown, '海外视图不应显示社招 2228 计数角标')

    await evalJs(`window.dispatchEvent(new Event('offline'))`)
    await sleep(300)
    const offState = await evalJs(`({
      searchDisabled: [...document.querySelectorAll('button')].find(b => b.textContent.trim() === '离线不可搜索')?.disabled,
      refreshDisabled: document.querySelector('.refresh-btn')?.disabled,
    })`)
    assert(offState.searchDisabled === true && offState.refreshDisabled === true, '离线时搜索与刷新必须禁用: ' + JSON.stringify(offState))
    await evalJs(`window.dispatchEvent(new Event('online'))`)
    await sleep(400)
    const onEnabled = await evalJs(`!document.querySelector('.refresh-btn').disabled`)
    assert(onEnabled, '恢复在线后刷新按钮应恢复可用')
  })

  await test('07 P2-05/P3-15 中文默认约束透传 + 带图评估失败提示诱因并一键纯文字降级出分', async () => {
    await seedAuth()
    await goto('/interview')
    await waitFor('document.querySelector(".tjp-input")', 8000)
    const langVal = await evalJs(`document.querySelector('[data-interview-lang]')?.value`)
    assert(langVal === 'zh-CN', '语言选择默认应为 zh-CN，实际=' + langVal)
    await evalJs(`${NATIVE_SET}('.tjp-input', 'Java 后端开发工程师')`)
    await evalJs(`document.querySelector('[data-target-job-hint]') !== null`)
    await evalJs(`[...document.querySelectorAll('button')].find(b => b.textContent.trim() === '开始面试').click()`)
    await waitFor(`document.querySelector('textarea[placeholder*="请输入你的回答"]')`, 20000)
    assert(questionBodies.length >= 1 && questionBodies[0].language === 'zh-CN', '出题请求应携带 language=zh-CN: ' + JSON.stringify(questionBodies))

    // 通过 DataTransfer 向隐藏 file input 塞入 PNG 文件触发真实上传
    await evalJs(`(() => {
      const input = document.querySelector('input[type="file"][accept*="image"]');
      const dt = new DataTransfer();
      dt.items.add(new File([new Uint8Array([137,80,78,71,13,10,26,10])], 'code.png', { type: 'image/png' }));
      input.files = dt.files;
      input.dispatchEvent(new Event('change', { bubbles: true }));
    })()`)
    await waitFor(`document.querySelector('.attach-hint')?.textContent.includes('已附加 1 张图片')`, 6000)

    await evalJs(`${NATIVE_SET}('textarea[placeholder*="请输入你的回答"]', '我会使用 synchronized 锁来保证并发安全，并且通过双重检查锁定单例模式。')`)
    await evalJs(`[...document.querySelectorAll('button')].find(b => b.textContent.trim() === '提交回答').click()`)
    // 带图走同步接口两次（首次 + 内部 1.5s 后自动重试一次）均 503
    await waitFor('document.querySelector("[data-retry-text-only]") !== null', 18000, '带图失败展示降级按钮')
    const failText = await evalJs(`document.querySelector('.eval-failed')?.textContent || ''`)
    assert(failText.includes('带附图评估未成功') && failText.includes('移除图片仅按文字评估'), '失败提示必须点明附图诱因与降级入口: ' + failText)
    assert(evalCalls.filter((c) => c.hasImage).length === 2, '带图首次+自动重试应各调用一次，实际=' + evalCalls.length)
    await evalJs(`document.querySelector('.eval-failed')?.scrollIntoView({ block: 'center' })`)
    await sleep(350)
    await evalJs(`document.querySelector('.eval-failed')?.scrollIntoView({ block: 'center' })`)
    await sleep(350)
    await shot('07-image-fail-with-fallback.png')

    await evalJs(`document.querySelector('[data-retry-text-only]').click()`)
    await waitFor(`document.querySelector('.eval-card')?.textContent.includes('76')`, 10000, '移除图片后文字评估成功显示 76 分')
    const lastEval = evalCalls[evalCalls.length - 1]
    assert(!lastEval.hasImage && lastEval.userAnswer.includes('synchronized'), '降级评估不应携带图片且保留原作答: ' + JSON.stringify(lastEval))
  })

  console.log(`\nSUMMARY: ${results.filter((r) => r.ok).length}/${results.length} 通过`)
} catch (e) {
  console.error('SCRIPT ERROR:', e)
} finally {
  fs.writeFileSync('D:/xm/e2e/e2e_220_result.json', JSON.stringify({ results, cspErrors, evalCalls }, null, 2), 'utf8')
  try { if (ws) ws.close() } catch {}
  try { execSync(`taskkill /PID ${chrome.pid} /T /F`, { stdio: 'ignore' }) } catch {}
  server.close()
}

async function test(name, fn) {
  try {
    await fn()
    results.push({ name, ok: true })
    console.log('PASS  ' + name)
  } catch (e) {
    results.push({ name, ok: false, err: String(e?.message || e) })
    console.error(`FAIL  ${name}: ${e?.message || e}`)
  }
}

process.exit(results.filter((r) => !r.ok).length ? 1 : 0)
