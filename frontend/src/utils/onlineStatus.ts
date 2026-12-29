import { ref } from 'vue'

/**
 * 当前网络是否在线（navigator.onLine 的响应式镜像）。
 *
 * 独立于 utils/pwa.ts，避免纯视图组件与单测仅为读取 isOnline 就引入
 * `virtual:pwa-register` 虚拟模块（P3-08 离线门禁联动）。
 */
export const isOnline = ref(typeof navigator !== 'undefined' ? navigator.onLine : true)

if (typeof window !== 'undefined') {
  isOnline.value = navigator.onLine
  window.addEventListener('online', () => {
    isOnline.value = true
  })
  window.addEventListener('offline', () => {
    isOnline.value = false
  })
}
