import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { ElMessage } from 'element-plus'
import {
  installToastGovernor,
  __resetToastGovernorForTest,
  activeToastCount,
  toastGovernorConfig,
} from './toastGovernor'

/**
 * v2.3.0 · Q02：全局网络错误 toast 去重与同屏上限。
 * 通过替换 ElMessage.error/warning 为 spy 后安装包装，验证「同一文案只弹一次、同屏最多 3 条」。
 */
describe('utils/toastGovernor', () => {
  let fakeError: ReturnType<typeof vi.fn>
  let fakeWarning: ReturnType<typeof vi.fn>
  let uninstall: (() => void) | null = null

  beforeEach(() => {
    vi.useFakeTimers()
    vi.setSystemTime(new Date('2027-01-02T23:00:00+08:00'))
    fakeError = vi.fn(() => ({ close: vi.fn() }))
    fakeWarning = vi.fn(() => ({ close: vi.fn() }))
    ;(ElMessage as any).error = fakeError
    ;(ElMessage as any).warning = fakeWarning
    uninstall = installToastGovernor()
    __resetToastGovernorForTest()
  })

  afterEach(() => {
    uninstall?.()
    uninstall = null
    vi.useRealTimers()
  })

  it('同一文案在去重窗口内只弹一次（6 条并发 503 只出现 1 条）', () => {
    const msg = '请求未收到响应：可能是网络波动'
    for (let i = 0; i < 6; i++) ElMessage.error(msg)
    expect(fakeError).toHaveBeenCalledTimes(1)
    expect(activeToastCount()).toBe(1)
  })

  it('字符串入参被归一化为带 grouping 的 options 对象', () => {
    ElMessage.error('操作失败')
    expect(fakeError).toHaveBeenCalledTimes(1)
    const arg = fakeError.mock.calls[0][0] as { message: string; grouping: boolean }
    expect(arg.message).toBe('操作失败')
    expect(arg.grouping).toBe(true)
  })

  it('对象入参保留原有字段并补齐 grouping 与 onClose', () => {
    const origOnClose = vi.fn()
    ElMessage.warning({ message: '请先填写岗位', onClose: origOnClose, duration: 2000 })
    const arg = fakeWarning.mock.calls[0][0] as any
    expect(arg.message).toBe('请先填写岗位')
    expect(arg.duration).toBe(2000)
    expect(arg.grouping).toBe(true)
    expect(typeof arg.onClose).toBe('function')
    arg.onClose()
    expect(origOnClose).toHaveBeenCalledTimes(1)
    // onClose 触发后该条从活跃计数中释放
    expect(activeToastCount()).toBe(0)
  })

  it('同屏最多 3 条：第 4 条出现时关闭最早的一条', () => {
    ElMessage.error('错误 A')
    ElMessage.error('错误 B')
    ElMessage.error('错误 C')
    expect(activeToastCount()).toBe(3)
    const firstHandle = (fakeError.mock.results[0].value as { close: ReturnType<typeof vi.fn> })
    ElMessage.error('错误 D')
    expect(fakeError).toHaveBeenCalledTimes(4)
    expect(firstHandle.close).toHaveBeenCalledTimes(1)
    expect(activeToastCount()).toBe(3)
  })

  it('去重窗口过后相同文案可以再次提示', () => {
    ElMessage.error('同一句')
    ElMessage.error('同一句')
    expect(fakeError).toHaveBeenCalledTimes(1)
    vi.advanceTimersByTime(toastGovernorConfig.dedupeWindowMs + 100)
    // 第一条在窗口后已不在活跃列表（模拟自动关闭由 onClose 标记）
    const firstArg = fakeError.mock.calls[0][0] as any
    firstArg.onClose()
    ElMessage.error('同一句')
    expect(fakeError).toHaveBeenCalledTimes(2)
  })

  it('error 与 warning 共用同一去重窗口（同一文案不会一个弹两次）', () => {
    ElMessage.error('同样的文案')
    ElMessage.warning('同样的文案')
    expect(fakeError).toHaveBeenCalledTimes(1)
    expect(fakeWarning).toHaveBeenCalledTimes(0)
  })

  it('卸载后恢复安装前的 ElMessage 方法', () => {
    const before = (ElMessage as any).error
    installToastGovernor() // 幂等：已安装时直接返回
    uninstall?.()
    uninstall = null
    // 卸载后 error 应还原为安装时捕获的 fakeError
    expect((ElMessage as any).error).toBe(fakeError)
    expect(before).not.toBe(fakeError)
  })
})
