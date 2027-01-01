import { describe, it, expect, vi, beforeEach } from 'vitest'
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  validateRequired,
  validateLengthRange,
  validateEmailFormat,
  firstValidationError,
  showFormError,
  clearFormError,
} from './formFeedback'

describe('formFeedback 统一表单校验与即时反馈', () => {
  beforeEach(() => {
    vi.spyOn(ElMessage, 'warning').mockImplementation(() => undefined as never)
    vi.spyOn(ElMessage, 'error').mockImplementation(() => undefined as never)
  })

  it('validateRequired：空串、纯空白、null、undefined 均拦截并给出字段名', () => {
    for (const v of ['', '   ', null, undefined]) {
      expect(validateRequired(v, '目标岗位')).toBe('请填写目标岗位')
    }
    expect(validateRequired('Java 后端', '目标岗位')).toBeNull()
  })

  it('validateLengthRange：短于下限与超出上限都返回带当前字数的提示', () => {
    expect(validateLengthRange('123', 10, 2000, '反馈内容')).toContain('10-2000')
    expect(validateLengthRange('a'.repeat(2001), 10, 2000, '反馈内容')).toContain('当前 2001 字')
    expect(validateLengthRange('0123456789', 10, 2000, '反馈内容')).toBeNull()
  })

  it('validateEmailFormat：必填与可选模式分开', () => {
    expect(validateEmailFormat('', true)).toBe('请填写邮箱地址')
    expect(validateEmailFormat('', false)).toBeNull()
    expect(validateEmailFormat('abc', false)).toContain('邮箱格式不正确')
    expect(validateEmailFormat('a@b.com')).toBeNull()
  })

  it('firstValidationError 短路返回首个错误', () => {
    expect(firstValidationError(null, '请填写标题', '请填写时间')).toBe('请填写标题')
    expect(firstValidationError(null, null)).toBeNull()
  })

  it('showFormError 同时写入内联 ref 并弹出 toast（grouping 去重）', () => {
    const inline = ref('')
    showFormError(inline, '请填写用户名')
    expect(inline.value).toBe('请填写用户名')
    // v2.2.4：options 形式携带 grouping，重复提交相同文案合并为一条
    expect(ElMessage.warning).toHaveBeenCalledWith({ message: '请填写用户名', grouping: true })
    clearFormError(inline)
    expect(inline.value).toBe('')
  })

  it('showFormError level=error 使用错误 toast', () => {
    showFormError(null, '服务器开小差', 'error')
    expect(ElMessage.error).toHaveBeenCalledWith({ message: '服务器开小差', grouping: true })
  })
})
