import { describe, it, expect } from 'vitest'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

/**
 * Element Plus 按需引入样式守卫（v1.92.2）
 *
 * ── 为什么需要它 ────────────────────────────────────────────────────
 * 按需引入（434bbab）把 `element-plus/dist/index.css` 换成逐组件 style 入口后，
 * **服务式调用**（ElMessageBox / ElMessage / ElNotification / ElLoading）没有模板标签，
 * unplugin 的 resolver 不会替它们补 CSS，必须由 `main.ts` 手工 import。
 * 漏掉 message-box 的那次就是这样漏过去的：编译通过、单测全绿，
 * 线上却是「用户协议 / 隐私政策」弹窗变成裸文本块贴在页面左上角，
 * 全站二次确认也一起失去浮层层级 —— 只有真机看截图才能发现。
 *
 * 守卫口径：源码里显式 import 了哪个服务式 API，`main.ts` 就必须引入对应 style 入口。
 * 新增服务式 API 时在这里补一条映射即可；不要为了过测试去删真实用法。
 */

const SRC = path.resolve(path.dirname(fileURLToPath(import.meta.url)))
const MAIN_TS = path.join(SRC, 'main.ts')

/** 服务式 API → 必须存在的样式入口 */
const API_STYLE_ENTRY: Record<string, string> = {
  ElMessage: 'element-plus/es/components/message/style/css',
  ElMessageBox: 'element-plus/es/components/message-box/style/css',
  ElNotification: 'element-plus/es/components/notification/style/css',
  ElLoading: 'element-plus/es/components/loading/style/css',
}

const SCAN_EXT = new Set(['.ts', '.vue'])

function walk(dir: string, out: string[] = []): string[] {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) {
      if (entry.name === 'node_modules' || entry.name === 'dist') continue
      walk(full, out)
    } else if (SCAN_EXT.has(path.extname(entry.name))) {
      out.push(full)
    }
  }
  return out
}

/** 源码中被显式使用的服务式 API 集合 */
function usedServiceApis(): Set<string> {
  const used = new Set<string>()
  for (const file of walk(SRC)) {
    if (file.endsWith('.test.ts')) continue
    const text = fs.readFileSync(file, 'utf8')
    for (const api of Object.keys(API_STYLE_ENTRY)) {
      // 只认「显式 import 后使用」，模板标签 / 自动导入由 resolver 负责
      if (new RegExp(`import\\s*{[^}]*\\b${api}\\b[^}]*}\\s*from\\s*'element-plus'`).test(text)) {
        used.add(api)
      }
    }
  }
  return used
}

describe('Element Plus 按需引入样式守卫', () => {
  it('main.ts 存在（改名/移动会让守卫立即变红）', () => {
    expect(fs.existsSync(MAIN_TS)).toBe(true)
  })

  it('源码用到的服务式 API，样式入口都在 main.ts 里引了', () => {
    const main = fs.readFileSync(MAIN_TS, 'utf8')
    const used = usedServiceApis()
    const missing = [...used]
      .filter((api) => !main.includes(API_STYLE_ENTRY[api]))
      .map((api) => `${api} → ${API_STYLE_ENTRY[api]}`)
    expect(missing, `main.ts 缺少这些服务的样式入口（会导致无样式裸弹窗）：${missing.join('；')}`).toEqual([])
  })

  it('守卫自身有效：ElMessageBox 确实在用，且样式入口真实存在', () => {
    expect(usedServiceApis().has('ElMessageBox')).toBe(true)
    for (const entry of Object.values(API_STYLE_ENTRY)) {
      const mjs = path.join(SRC, '..', 'node_modules', `${entry}.mjs`)
      expect(fs.existsSync(mjs), `样式入口不存在：${entry}`).toBe(true)
    }
  })
})
