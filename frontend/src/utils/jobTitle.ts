/**
 * 目标岗位名称校验（v2.3.0 · 体验问题 Q05 / 缺失内容 C04）。
 *
 * <h2>背景</h2>
 * 实测输入「测试」可直接发起 AI 出题；历史记录里还留着岗位名为「正常字符串」的会话。
 * 此前只在模拟面试页内联了 4 个占位词的硬编码判断（正常字符串 / 字符串 / 测试字符串 / placeholder），
 * 既不完整（漏掉「测试」「aaa」「xxx」），也没有在任何其它入口复用。
 *
 * <h2>规则（按拦截优先级）</h2>
 * <ol>
 *   <li>空 → 请填写目标岗位；</li>
 *   <li>长度不在 2–120 → 对应提示；</li>
 *   <li>占位/测试词（整串匹配，大小写与空白无关）→ 拦截；注意「测试工程师」是真实岗位，不拦；</li>
 *   <li>纯数字 / 纯符号 / 单个字符重复（aaa、哈哈哈）→ 拦截；</li>
 *   <li>看起来像一整段 JD（> 30 字且含句号/换行）→ 提示填写岗位名称而非描述。</li>
 * </ol>
 *
 * <p>拦截文案统一给出正例（如「Java 后端开发工程师」），避免只说「不合法」。
 */

export const JOB_TITLE_MIN = 2
export const JOB_TITLE_MAX = 120

/** 输入框下方展示的正例 */
export const JOB_TITLE_EXAMPLES = ['Java 后端开发工程师', '产品经理', '前端开发工程师']

/** 输入框下方展示的反例（占位词清单的外显） */
export const JOB_TITLE_BAD_EXAMPLES = ['测试', 'aaa', '正常字符串', '123']

/** 占位 / 测试词（整串匹配；比较前会转小写并去掉空白） */
export const JOB_TITLE_PLACEHOLDERS: readonly string[] = [
  '测试', '测试岗位', '测试职位', '测试一下', '测试用', '测试账号', '测试数据', '测试标题', '测试名称',
  '正常字符串', '字符串', '测试字符串', '随机字符串', '占位', '占位符', '占位字符串', '示例', '示例岗位',
  '举例', '样例', 'demo', 'test', 'testing', 'placeholder', 'sample', 'example',
  '无', '没有', '未知', '随便', '随便填', '随便写', '不想填', '不想写', '略', '空',
  'aaa', 'aaaa', 'xxx', 'xxxx', 'abc', 'abcd', 'asd', 'asdf', 'qwe', 'qwer', 'qwerty', '123', '123456',
  '111', '1111', 'null', 'undefined', 'none', 'na', 'n/a', 'tbd', 'todo', 'ok',
  '岗位', '职位', '工作', '岗位名称', '职位名称', '工作名称',
]

const HINT = `请填写真实的岗位名称（如「${JOB_TITLE_EXAMPLES[0]}」「${JOB_TITLE_EXAMPLES[1]}」），不要填写「测试」「aaa」等占位或测试文字`

function normalize(s: string): string {
  return s.trim().toLowerCase().replace(/\s+/g, '')
}

/**
 * 校验目标岗位名称。
 * @returns 合法返回 null；不合法返回给用户看的中文原因
 */
export function validateJobTitle(raw: string | null | undefined): string | null {
  const value = (raw ?? '').trim()
  if (!value) return '请填写目标岗位'
  if (value.length < JOB_TITLE_MIN) return `目标岗位名称至少 ${JOB_TITLE_MIN} 个字（如「${JOB_TITLE_EXAMPLES[0]}」）`
  if (value.length > JOB_TITLE_MAX) return `目标岗位名称最长 ${JOB_TITLE_MAX} 字，请填写岗位名称而非大段描述`

  const normalized = normalize(value)
  if (JOB_TITLE_PLACEHOLDERS.includes(normalized)) return HINT
  // 纯数字 / 纯标点符号 / 纯表情符号
  if (/^[\d\p{P}\p{S}]+$/u.test(value)) return HINT
  // 单字符重复（aaa / 哈哈哈 / 点点点）
  if (/^(.{1})\1+$/u.test(normalized)) return HINT
  // 整段 JD 当作岗位名粘贴（含句号/换行且较长）
  if (value.length > 30 && /[。\n;；]/.test(value)) {
    return `目标岗位只需填岗位名称（${JOB_TITLE_MIN}–${JOB_TITLE_MAX} 字），岗位描述请放到「简历 / JD」输入框`
  }
  return null
}
