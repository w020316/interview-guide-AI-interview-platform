#!/usr/bin/env node
/**
 * 页面质量测量脚本（阶段三/四通用）
 *
 * 用法：
 *   node scripts/design-audit.mjs --base=<站点根> --routes=/,/jobs --sizes=1440x900,375x667 --theme=light --tag=xxx
 *
 * 输出：
 *   docs/qa-round3/<tag>.json          每个 路由×尺寸 的测量结果
 *   docs/qa-round3/shots/<tag>-*.png   对应截图
 *
 * 口径说明：
 *   - LCP/CLS/FCP/TTFB 取自 Navigation Timing 与 PerformanceObserver(buffered)，
 *     每页等待 settleMs 后再取，避免拿到进行中的值。
 *   - 横向溢出按 document.scrollingElement.scrollWidth > innerWidth 判定。
 *   - 触控目标只量可见、可点击元素的外接矩形，阈值为 48px（WCAG 2.5.5 AAA / 移动端约定）。
 *   - 对比度只统计「有直接文本节点」的元素，颜色解析失败或处于渐变/图片背景的跳过，
 *     避免把渐变按钮误判（上一轮踩坑）。
 */

import { createRequire } from 'node:module';
import { mkdirSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';

const require = createRequire(import.meta.url);

function loadPlaywright() {
  const candidates = [
    'playwright-core',
    'playwright',
    'D:/dev-tools/npm-global/node_modules/@playwright/cli/node_modules/playwright-core',
  ];
  for (const c of candidates) {
    try {
      return require(c);
    } catch {
      /* 继续尝试下一个 */
    }
  }
  throw new Error('未找到 playwright-core，请先安装 playwright 或调整候选路径');
}

const argv = Object.fromEntries(
  process.argv.slice(2).map((a) => {
    const [k, ...v] = a.replace(/^--/, '').split('=');
    return [k, v.join('=')];
  }),
);

const base = argv.base || 'https://offergo.pages.dev';
const routes = (argv.routes || '/').split(',').filter(Boolean);
const sizes = (argv.sizes || '1440x900').split(',').filter(Boolean);
const theme = argv.theme || 'light';
const tag = argv.tag || 'audit';
const settleMs = Number(argv.settle || 2500);
const outDir = resolve(process.cwd(), 'docs/qa-round3');
const shotDir = resolve(outDir, 'shots');
mkdirSync(shotDir, { recursive: true });

const measureInPage = async () => {
  const wait = (ms) => new Promise((r) => setTimeout(r, ms));
  const observe = (type, ms) =>
    new Promise((res) => {
      const arr = [];
      const po = new PerformanceObserver((l) => {
        for (const e of l.getEntries()) arr.push(e);
      });
      try {
        po.observe({ type, buffered: true });
      } catch {
        /* 浏览器不支持该 entry 类型 */
      }
      setTimeout(() => {
        po.disconnect();
        res(arr);
      }, ms);
    });

  const nav = performance.getEntriesByType('navigation')[0] || {};
  const paints = performance.getEntriesByType('paint');
  const [lcpArr, clsArr] = await Promise.all([
    observe('largest-contentful-paint', 1200),
    observe('layout-shift', 1200),
  ]);

  const fcp = paints.find((p) => p.name === 'first-contentful-paint');
  const lcp = lcpArr.length ? lcpArr[lcpArr.length - 1] : null;
  const cls = clsArr.filter((e) => !e.hadRecentInput).reduce((s, e) => s + e.value, 0);

  // ---- 布局与可读性 ----
  const vw = innerWidth;
  const docW = document.scrollingElement.scrollWidth;
  const overflowX = docW - vw;

  const visible = (el) => {
    const r = el.getBoundingClientRect();
    const cs = getComputedStyle(el);
    return r.width > 0 && r.height > 0 && cs.visibility !== 'hidden' && cs.display !== 'none' && cs.opacity !== '0';
  };

  const all = Array.from(document.querySelectorAll('body *')).filter(visible);

  // 小于 12px 的文字
  const tinyText = all.filter((el) => {
    if (!Array.from(el.childNodes).some((n) => n.nodeType === 3 && n.textContent.trim())) return false;
    return parseFloat(getComputedStyle(el).fontSize) < 12;
  }).length;

  // 越界元素（右边界超出视口）
  const beyond = all
    .map((el) => {
      const r = el.getBoundingClientRect();
      return { tag: el.tagName.toLowerCase(), cls: String(el.className || '').slice(0, 40), right: Math.round(r.right), w: Math.round(r.width) };
    })
    .filter((b) => b.right > vw + 1);
  const beyondViewport = beyond.length;

  // 可点击但命中区过小的元素
  const clickableSel = 'a[href],button,[role="button"],input,select,textarea,[tabindex]:not([tabindex="-1"])';
  const smallTargets = Array.from(document.querySelectorAll(clickableSel))
    .filter(visible)
    .map((el) => {
      const r = el.getBoundingClientRect();
      return { tag: el.tagName.toLowerCase(), w: Math.round(r.width), h: Math.round(r.height), text: (el.textContent || '').trim().slice(0, 24) };
    })
    .filter((t) => t.h < 48 || t.w < 48);

  // 标题大纲
  const headings = Array.from(document.querySelectorAll('h1,h2,h3,h4,h5,h6')).map((h) => ({
    level: Number(h.tagName[1]),
    text: (h.textContent || '').trim().slice(0, 30),
    srOnly: h.className.includes('sr-only'),
  }));
  const h1Count = headings.filter((h) => h.level === 1).length;

  // ---- 对比度（只测有直接文本的元素）----
  const parseColor = (str) => {
    const m = str.match(/rgba?\(([^)]+)\)/);
    if (!m) return null;
    const p = m[1].split(',').map((v) => parseFloat(v.trim()));
    return { r: p[0], g: p[1], b: p[2], a: p.length > 3 ? p[3] : 1 };
  };
  const lum = ({ r, g, b }) => {
    const f = (c) => {
      const s = c / 255;
      return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    };
    return 0.2126 * f(r) + 0.7152 * f(g) + 0.0722 * f(b);
  };
  /**
   * 收集元素的实际背景候选色：
   * - 实底背景直接返回；
   * - 渐变背景返回其所有色标（对比度取其中最差的一档，避免「白字压深绿渐变」被误判成白底白字）；
   * - 图片背景无法测量，返回 null 表示跳过。
   */
  const bgOf = (el) => {
    let node = el;
    while (node && node !== document.documentElement) {
      const cs = getComputedStyle(node);
      const img = cs.backgroundImage;
      if (img && img !== 'none') {
        if (img.includes('url(')) return null;
        const stops = (img.match(/rgba?\([^)]+\)/g) || []).map(parseColor).filter((c) => c && c.a > 0.5);
        if (stops.length) return stops;
      }
      const c = parseColor(cs.backgroundColor);
      if (c && c.a > 0.5) return [c];
      node = node.parentElement;
    }
    const bodyBg = parseColor(getComputedStyle(document.body).backgroundColor);
    return bodyBg && bodyBg.a > 0.5 ? [bodyBg] : [{ r: 255, g: 255, b: 255, a: 1 }];
  };

  const contrastFailures = [];
  for (const el of all) {
    const hasText = Array.from(el.childNodes).some((n) => n.nodeType === 3 && n.textContent.trim());
    if (!hasText) continue;
    const cs = getComputedStyle(el);
    if (cs.backgroundImage !== 'none') continue; // 渐变/图片背景无法可靠测量
    const fg = parseColor(cs.color);
    if (!fg || fg.a < 0.5) continue;
    const bg = bgOf(el);
    const l1 = lum(fg);
    const l2 = lum(bg);
    const ratio = (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
    const size = parseFloat(cs.fontSize);
    const bold = Number(cs.fontWeight) >= 600;
    const large = size >= 24 || (bold && size >= 18.66);
    const need = large ? 3 : 4.5;
    if (ratio < need) {
      contrastFailures.push({
        text: (el.textContent || '').trim().slice(0, 24),
        tag: el.tagName.toLowerCase(),
        cls: String(el.className || '').slice(0, 40),
        ratio: Math.round(ratio * 100) / 100,
        need,
        size,
      });
    }
  }

  // 非 4px 栅格的垂直区块间隙
  const sections = Array.from(document.querySelectorAll('main > *, main section, .page > section'))    .filter(visible)
    .map((el) => el.getBoundingClientRect());
  let gaps = 0;
  let offGrid = 0;
  for (let i = 1; i < sections.length; i++) {
    const gap = Math.round(sections[i].top - sections[i - 1].bottom);
    if (gap <= 0) continue;
    gaps++;
    if (gap % 4 !== 0) offGrid++;
  }

  // ── 动效维度 ──
  // 1) 对布局属性做过渡会触发布局重排（60fps 杀手）；2) 超过 500ms 的动画会让人感到迟钝。
  const LAYOUT_PROPS = ['width', 'height', 'padding', 'margin', 'top', 'left', 'right', 'bottom', 'font-size'];
  const layoutTransitions = [];
  const longAnimations = [];
  for (const el of all) {
    const cs = getComputedStyle(el);
    const tp = (cs.transitionProperty || '') + ' ' + (cs.transition || '');
    const hit = LAYOUT_PROPS.find((p) => tp.includes(p));
    if (hit && parseFloat(cs.transitionDuration) > 0) {
      layoutTransitions.push({ cls: String(el.className || '').slice(0, 40), prop: hit });
    }
    const dur = parseFloat(cs.animationDuration);
    // 骨架屏的微光是 infinite 循环的占位动画（不是「过渡」），单独统计，不计入长动画缺陷
    const infinite = cs.animationIterationCount === 'infinite';
    if (dur > 0.5 && cs.animationName !== 'none' && !infinite) {
      longAnimations.push({ cls: String(el.className || '').slice(0, 40), name: cs.animationName, dur });
    }
  }

  return {
    url: location.pathname + location.search,
    theme: document.documentElement.dataset.theme || document.documentElement.className || '',
    ttfb: Math.round(nav.responseStart || 0),
    fcp: fcp ? Math.round(fcp.startTime) : null,
    lcp: lcp ? Math.round(lcp.startTime) : null,
    cls: Math.round(cls * 10000) / 10000,
    dcl: Math.round(nav.domContentLoadedEventEnd || 0),
    load: Math.round(nav.loadEventEnd || 0),
    docKB: Math.round((nav.transferSize || 0) / 1024),
    viewport: { w: vw, h: innerHeight },
    overflowX,
    beyondViewport,
    beyondSample: beyond.slice(0, 6),
    tinyText,
    smallTargets: { count: smallTargets.length, sample: smallTargets.slice(0, 8) },
    headings: { h1Count, list: headings.slice(0, 20) },
    contrastFailures: { count: contrastFailures.length, sample: contrastFailures.slice(0, 10) },
    grid: { gaps, offGrid },
    motion: {
      layoutTransitions: { count: layoutTransitions.length, sample: layoutTransitions.slice(0, 8) },
      longAnimations: { count: longAnimations.length, sample: longAnimations.slice(0, 8) },
    },
    domNodes: document.querySelectorAll('*').length,
  };
};

const { chromium } = loadPlaywright();
const browser = await chromium.launch({ channel: 'msedge', headless: true });
const results = [];

for (const size of sizes) {
  const [w, h] = size.split('x').map(Number);
  for (const route of routes) {
    const context = await browser.newContext({ viewport: { width: w, height: h }, colorScheme: theme });
    // 注入登录态：前端只校验 JWT 格式与 exp（不验签），因此用无签名的假 token
    // 就能进入「已登录」布局，用于检查需登录页面的排版（接口仍会 401，页面走空态）。
    if (argv.token) {
      await context.addInitScript((t) => {
        localStorage.setItem('token', t);
        localStorage.setItem('username', 'qa-probe');
      }, argv.token);
    }
    const page = await context.newPage();
    const url = `${base}${route}`;
    const errors = [];
    page.on('console', (m) => {
      if (m.type() === 'error') errors.push(m.text().slice(0, 160));
    });
    page.on('pageerror', (e) => errors.push(String(e).slice(0, 160)));

    const start = Date.now();
    await page.goto(url, { waitUntil: 'load', timeout: 60000 }).catch((e) => errors.push(`goto: ${e.message}`));
    await page.waitForTimeout(settleMs);
    const metrics = await page.evaluate(measureInPage);
    metrics.route = route;
    metrics.wallMs = Date.now() - start;
    metrics.consoleErrors = errors;

    const name = `${tag}-${route === '/' ? 'home' : route.replace(/\W+/g, '_').replace(/^_|_$/g, '')}-${w}x${h}-${theme}`;
    const shot = resolve(shotDir, `${name}.png`);
    await page.screenshot({ path: shot, fullPage: false }).catch(() => {});
    metrics.screenshot = shot.replace(process.cwd(), '').replace(/\\/g, '/');
    results.push(metrics);
    console.log(JSON.stringify(metrics));
    await context.close();
  }
}

await browser.close();
const outFile = resolve(outDir, `${tag}.json`);
mkdirSync(dirname(outFile), { recursive: true });
writeFileSync(outFile, JSON.stringify(results, null, 2), 'utf8');
console.log(`\n结果已写入 ${outFile}`);
