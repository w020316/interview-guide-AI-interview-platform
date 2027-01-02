/**
 * 明文 http 申请入口点击拦截（v2.2.6，体验审计 P1：岗位库存在非 HTTPS 官方申请入口）。
 *
 * ── 背景 ────────────────────────────────────────────────────────────
 * 内容体检虽能标注「申请链接不是 HTTPS」，但岗位卡片/详情的「立即申请」
 * 仍会直接跳转明文 http 链接（线上实例：http://www.cnpubg.com/）。
 * 求职场景里用户常在此提交含手机号/邮箱的报名表——明文传输有被窃听/篡改的风险。
 *
 * ── 策略 ────────────────────────────────────────────────────────────
 * 拦截而不禁止：https 链接放行默认跳转；http 链接弹出一次性确认
 * （说明风险 + 建议核实官网），用户明确选择「仍要前往」才在新标签页打开。
 * 不做「自动升级 https 探测」——招聘方老站点未必部署 TLS，探测失败反而把
 * 可用入口变成死链，那比提醒更糟。
 */
import { ElMessageBox } from 'element-plus'
import { isInsecureHttpUrl } from './safeLink'

/** 供模板 @click 使用的申请链接守卫：明文 http 时拦截确认，确认后新标签页打开 */
export async function guardApplyClick(e: MouseEvent, url: string | null | undefined): Promise<void> {
  if (!url || !isInsecureHttpUrl(url)) return // https / 无链接：放行默认行为
  e.preventDefault()
  let host = ''
  try {
    host = new URL(url).hostname
  } catch {
    return
  }
  let confirmed = false
  try {
    await ElMessageBox.confirm(
      `该申请入口不是 HTTPS 加密连接（${host}），页面内容与提交的信息可能被窃听或篡改。` +
        '建议先在招聘方官网核实岗位真伪；如需继续，将新标签页打开原链接。',
      '非加密申请链接提醒',
      { confirmButtonText: '仍要前往', cancelButtonText: '取消', type: 'warning' },
    )
    confirmed = true
  } catch {
    confirmed = false // 用户取消：不跳转
  }
  if (confirmed) window.open(url, '_blank', 'noopener,noreferrer')
}
