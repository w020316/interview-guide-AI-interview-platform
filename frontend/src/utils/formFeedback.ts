/**
 * 全站统一表单校验与即时反馈（缺失功能 #1）。
 *
 * ── 为什么需要它 ────────────────────────────────────────────────────
 * 全站「空提交静默无响应」反复出现，根因有两个：
 * 1. 按钮用 `:disabled="!表单值"` 提前禁用，点击事件根本进不了处理函数，
 *    写在处理函数里的 `ElMessage.warning` 与内联错误赋值永远不会执行；
 * 2. 有的页面只弹 toast（3 秒后消失），有的只写内联错误，用户扫不到反馈。
 *
 * 统一契约：
 * - 按钮只在校验中 / 提交中禁用，**不因输入为空而禁用**；
 * - 点击后调用本模块校验函数，失败时调用 {@link showFormError}：
 *   **同时**写入页面内联错误 ref（常驻可见）并弹 toast（即时感知）；
 * - 文案统一用「请填写 / 请选择 + 字段名」「xxx 格式不正确，应为 …」句式。
 */
import { ElMessage } from 'element-plus'
import type { Ref } from 'vue'

/** 必填文本校验：空串/纯空白 → 「请填写{label}」；合法返回 null */
export function validateRequired(value: string | null | undefined, label: string): string | null {
  return value && value.trim() ? null : `请填写${label}`
}

/** 长度区间校验（按 trim 后字符数）：超出返回「{label}需为 {min}-{max} 字（当前 {n} 字）」 */
export function validateLengthRange(
  value: string | null | undefined,
  min: number,
  max: number,
  label: string,
): string | null {
  const n = (value || '').trim().length
  if (n < min || n > max) return `${label}需为 ${min}-${max} 字（当前 ${n} 字）`
  return null
}

/** 邮箱格式校验（required=false 时允许留空） */
export function validateEmailFormat(value: string | null | undefined, required = true): string | null {
  const v = (value || '').trim()
  if (!v) return required ? '请填写邮箱地址' : null
  return /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(v) ? null : '邮箱格式不正确，应为 name@example.com'
}

/** 取第一个非空校验错误（把多个校验器串成一条链，短路返回首个原因） */
export function firstValidationError(...checks: Array<string | null | undefined>): string | null {
  return checks.find((c): c is string => typeof c === 'string' && c.length > 0) ?? null
}

/**
 * 表单错误双通道送达：写内联错误（若传入 ref）+ 弹 ElMessage。
 * 用户无论从按钮就近位置还是屏幕角落都能看到明确原因。
 *
 * <p>`grouping: true`（体验测试 2027-01-01 · 问题6）：连续点击提交时，相同文案的
 * toast 会被 Element Plus 合并为一条并计数，不再出现 2–4 条重复提示刷屏。
 */
export function showFormError(
  inlineRef: Ref<string> | null,
  message: string,
  level: 'warning' | 'error' = 'warning',
): void {
  if (inlineRef) inlineRef.value = message
  // options 形式（而非 ElMessage(message)）才能携带 grouping：重复提交相同文案合并为一条
  ElMessage[level]({ message, grouping: true })
}

/** 清除内联错误（重新提交前调用） */
export function clearFormError(inlineRef: Ref<string> | null): void {
  if (inlineRef) inlineRef.value = ''
}
