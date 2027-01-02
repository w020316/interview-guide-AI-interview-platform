/// <reference types="vitest" />
import { defineConfig, loadEnv } from 'vite'
import vue from '@vitejs/plugin-vue'
import AutoImport from 'unplugin-auto-import/vite'
import Components from 'unplugin-vue-components/vite'
import { ElementPlusResolver } from 'unplugin-vue-components/resolvers'
import { VitePWA } from 'vite-plugin-pwa'
import { readFileSync, writeFileSync } from 'node:fs'
import { resolve } from 'node:path'

/**
 * v2.3.0（C09）：构建时生成 dist/404.html（带 noindex）。
 * Cloudflare Pages 在 _redirects 的 `/* /404.html 404` 命中时返回真实 404 状态码 + 本文件，
 * 取代此前 SPA 回退「任意未知路径都返回 200」的软 404。
 */
function emitNoindex404() {
  return {
    name: 'offergo-emit-404',
    apply: 'build' as const,
    closeBundle() {
      const dist = resolve(process.cwd(), 'dist')
      let html = readFileSync(resolve(dist, 'index.html'), 'utf-8')
      html = html.replace('</head>', '  <meta name="robots" content="noindex, follow" />\n</head>')
      writeFileSync(resolve(dist, '404.html'), html, 'utf-8')
    },
  }
}

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  return {
    plugins: [
      vue(),
      emitNoindex404(),
      AutoImport({
        resolvers: [ElementPlusResolver()],
      }),
      Components({
        resolvers: [ElementPlusResolver()],
      }),
      // PWA（第三批 D）：三条硬条件——
      //   ① /api/** 必须 NetworkOnly（绝不缓存 API，离线请求直接失败走各页既有「加载失败 + 重试」）；
      //   ② registerType:'prompt'，新版本只提示不静默刷新（绝不打断作答）；
      //   ③ SPA navigateFallback 不得吞掉 /api（navigateFallbackDenylist 双保险）。
      VitePWA({
        registerType: 'prompt',
        injectRegister: 'auto',
        strategies: 'generateSW',
        includeAssets: [
          'favicon.svg',
          'icon-192.png',
          'icon-512.png',
          'icon-maskable-512.png',
        ],
        manifest: {
          name: 'OfferGo · AI 智能面试辅助平台',
          short_name: 'OfferGo',
          description: '简历分析、岗位匹配、模拟面试、智能体问答，助力求职者高效备战面试',
          start_url: '/',
          scope: '/',
          display: 'standalone',
          lang: 'zh-CN',
          // 平台 Web App Manifest 规范不支持 CSS 变量，只能用实色 hex；
          // 本文件不在 designGuards 的 src/ 扫描域内，故无需白名单条目（见设计 §9）。
          background_color: '#ffffff',
          theme_color: '#c84313', // --brand-primary 的浅色主题实值
          icons: [
            // 真实 PNG 图标（192/512 各一条 any，外加 maskable），SVG 保留作矢量回退
            { src: '/icon-192.png', sizes: '192x192', type: 'image/png', purpose: 'any' },
            { src: '/icon-512.png', sizes: '512x512', type: 'image/png', purpose: 'any' },
            { src: '/icon-maskable-512.png', sizes: '512x512', type: 'image/png', purpose: 'maskable' },
            { src: '/favicon.svg', sizes: 'any', type: 'image/svg+xml', purpose: 'any' },
          ],
        },
        workbox: {
          cleanupOutdatedCaches: true,
          skipWaiting: true,
          clientsClaim: true,
          navigateFallback: '/index.html',
          navigateFallbackDenylist: [/^\/api\//],
          globPatterns: ['**/*.{js,css,html,svg,woff2}'],
          // ⭐ /api/** 显式 NetworkOnly：绝不缓存 API 响应
          // ⭐ HTML 导航 NetworkFirst（QA 反馈 2026-12-12）：index.html 被 precache 后，
          //    新部署的首次访问仍由旧 SW 返回缓存里的旧 index（用户看到旧版本，
          //    与 CDN 新资源混用）。generateSW 的 runtimeCaching 路由注册在
          //    NavigationRoute 之前、Router 顺序匹配——导航请求先命中本规则，
          //    网络优先（3s 超时回退缓存），新版本部署后立即生效。
          runtimeCaching: [
            {
              urlPattern: ({ url }) => url.pathname.startsWith('/api/'),
              handler: 'NetworkOnly',
            },
            {
              urlPattern: ({ request, url }) =>
                request.mode === 'navigate' || url.pathname === '/' || url.pathname.endsWith('.html'),
              handler: 'NetworkFirst',
              options: {
                cacheName: 'html-pages',
                networkTimeoutSeconds: 3,
              },
            },
          ],
        },
      }),
    ],
    resolve: {
      alias: {
        '@': '/src',
      },
    },
    server: {
      port: 5173,
      // 开发环境代理，避免跨域
      proxy: {
        '/api': {
          target: env.VITE_API_BASE_URL || 'http://localhost:8080',
          changeOrigin: true,
        }
      }
    },
    build: {
      outDir: 'dist',
      sourcemap: false,
      chunkSizeWarningLimit: 1000,
      rollupOptions: {
        output: {
          // v1.32.0：vite 8 / rolldown 仅支持函数式 manualChunks（对象形式已废弃）
          manualChunks(id: string) {
            if (id.includes('node_modules')) {
              if (id.includes('element-plus') || id.includes('@element-plus')) return 'element-plus'
              if (id.includes('markdown-it') || id.includes('linkify-it') || id.includes('uc.micro')) return 'markdown'
              if (id.includes('vue') || id.includes('@vue') || id.includes('vue-router') || id.includes('pinia')) return 'vue-vendor'
            }
          }
        }
      }
    },
    test: {
      environment: 'jsdom',
      globals: true,
      include: ['src/**/*.{test,spec}.ts'],
      // Element Plus 组件（el-dialog / el-drawer 等）由 unplugin-vue-components 自动导入，
      // 其 resolver 会一并注入 theme-chalk CSS。Vitest 若把 element-plus 当外部依赖交给
      // Node ESM 加载，会因 `Unknown file extension ".css"` 直接让整份用例失败。
      // 内联后 CSS 由 Vite 处理（测试环境等价于空样式），组件仍能正常挂载。
      server: {
        deps: {
          inline: ['element-plus'],
        },
      },
      coverage: {
        provider: 'v8',
        reporter: ['text', 'html'],
        include: ['src/utils/**', 'src/api/**', 'src/auth.ts'],
        exclude: ['src/**/*.test.ts', 'src/**/*.spec.ts', 'src/main.ts'],
        thresholds: {
          statements: 80,
          branches: 80,
          functions: 80,
          lines: 80,
        }
      }
    }
  }
})
