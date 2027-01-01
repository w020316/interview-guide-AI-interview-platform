<template>
  <el-dialog
    :model-value="visible"
    title=""
    width="660px"
    class="legal-doc-dialog"
    :show-close="true"
    :close-on-click-modal="true"
    :close-on-press-escape="true"
    align-center
    @update:model-value="(v: boolean) => emit('update:visible', v)"
  >
    <article class="ld" :aria-label="doc.title">
      <!-- 文档头：图标 + 标题 + 版本徽标 -->
      <header class="ld-hero">
        <span class="ld-icon" aria-hidden="true" v-html="ICONS[doc.icon]"></span>
        <div class="ld-hero-text">
          <h2 class="ld-title">{{ doc.title }}</h2>
          <p v-if="doc.meta" class="ld-meta">{{ doc.meta }}</p>
        </div>
      </header>

      <p v-if="doc.intro" class="ld-intro">{{ doc.intro }}</p>

      <!-- 条款正文 -->
      <div v-if="doc.sections" class="ld-body" role="document" tabindex="0">
        <section v-for="sec in doc.sections" :key="sec.heading" class="ld-section">
          <h3 class="ld-heading"><span class="ld-bar" aria-hidden="true"></span>{{ sec.heading }}</h3>
          <p v-for="(para, i) in sec.paras" :key="i" class="ld-para">
            <template v-for="(seg, j) in para" :key="j">
              <a v-if="isLink(seg)" :href="seg.href" target="_blank" rel="noopener noreferrer">{{ seg.text }}</a>
              <template v-else>{{ seg }}</template>
            </template>
          </p>
        </section>
      </div>

      <!-- FAQ 问答卡片 -->
      <div v-else-if="doc.qa" class="ld-body" role="document" tabindex="0">
        <section v-for="(item, i) in doc.qa" :key="i" class="ld-qa">
          <h3 class="ld-q">
            <span class="ld-q-badge" aria-hidden="true">{{ i + 1 }}</span>
            {{ item.q }}
          </h3>
          <p v-for="(para, k) in item.a" :key="k" class="ld-para ld-para-answer">
            <template v-for="(seg, j) in para" :key="j">
              <a v-if="isLink(seg)" :href="seg.href" target="_blank" rel="noopener noreferrer">{{ seg.text }}</a>
              <template v-else>{{ seg }}</template>
            </template>
          </p>
        </section>
      </div>

      <!-- 关于我们 -->
      <div v-else class="ld-body" role="document" tabindex="0">
        <p class="ld-para">{{ aboutText }}</p>
        <div class="ld-chips" aria-label="平台核心能力">
          <span v-for="f in FEATURES" :key="f" class="ld-chip">{{ f }}</span>
        </div>
        <div class="ld-contact">
          <span class="ld-contact-label">联系我们</span>
          <a class="ld-contact-mail" href="mailto:1181264839@qq.com">1181264839@qq.com</a>
        </div>
      </div>
    </article>

    <template #footer>
      <div class="ld-footer">
        <span class="ld-hint">按 <kbd>Esc</kbd> 或点击遮罩可随时关闭</span>
        <button type="button" class="ld-btn" @click="emit('update:visible', false)">我知道了</button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { computed } from 'vue'

export type LegalDocType = 'terms' | 'privacy' | 'faq' | 'about'

/** 正文段落：字符串为纯文本，链接对象渲染为安全外链 */
type Seg = string | { href: string; text: string }
interface LegalSection {
  heading: string
  paras: Seg[][]
}
interface LegalQA {
  q: string
  a: Seg[][]
}
interface LegalDoc {
  title: string
  icon: 'doc' | 'shield' | 'faq' | 'info'
  meta?: string
  intro?: string
  sections?: LegalSection[]
  qa?: LegalQA[]
}

const props = defineProps<{ visible: boolean; type: LegalDocType }>()
const emit = defineEmits<{ 'update:visible': [boolean] }>()

function isLink(seg: Seg): seg is { href: string; text: string } {
  return typeof seg === 'object' && seg !== null && 'href' in seg
}

const BACKEND = 'https://interview-guide-backend.onrender.com'

const DOCS: Record<LegalDocType, LegalDoc> = {
  terms: {
    title: '用户协议',
    icon: 'doc',
    meta: '版本 v1.1 · 生效日期 2026-12-29',
    intro: '使用 OfferGo 前请阅读以下条款。点击「我知道了」即视为您已理解并同意本协议。',
    sections: [
      {
        heading: '一、服务性质',
        paras: [[
          'OfferGo（AI 智能面试辅助平台，下称"本平台"）提供简历分析、JD 拆解、模拟面试、投递跟踪等辅助工具。所有 AI 生成内容仅供参考，不构成录用承诺、职业建议或法律意见。',
        ]],
      },
      {
        heading: '二、账号与安全',
        paras: [[
          '请妥善保管账号与密码。平台已支持在个人中心绑定并验证邮箱；完成邮箱验证后，可通过「忘记密码 → 邮箱验证码」自助重置密码，也可使用「备用方式」凭用户名与绑定邮箱重置。连续输错密码会触发临时锁定保护。平台可在账号违规时限制或终止服务。',
        ]],
      },
      {
        heading: '三、用户行为规范',
        paras: [[
          '请勿上传涉密、虚假或违法违规信息；不得利用平台进行自动化刷量、恶意请求或其他破坏服务的行为。',
        ]],
      },
      {
        heading: '四、知识产权',
        paras: [[
          '您上传的简历内容归您所有。平台基于您的内容生成的结果，仅供您个人求职使用，不得用于商业转售。',
        ]],
      },
      {
        heading: '五、免责声明',
        paras: [[
          'AI 输出可能存在错误或遗漏，重要决策（如薪酬谈判、是否接受 offer）请自行核实判断。对于因使用 AI 建议造成的直接或间接损失，平台不承担责任。',
        ]],
      },
      {
        heading: '六、服务变更与终止',
        paras: [[
          '平台有权调整、暂停或终止部分功能（免费实例的可用性受部署平台影响）；重大变更会在站内公告。',
        ]],
      },
      {
        heading: '七、联系我们',
        paras: [['如有疑问，请发送邮件至 ', { href: 'mailto:1181264839@qq.com', text: '1181264839@qq.com' }, '。']],
      },
    ],
  },
  privacy: {
    title: '隐私政策',
    icon: 'shield',
    meta: '版本 v1.1 · 生效日期 2026-12-29',
    intro: '我们以最小必要原则收集和处理您的数据，本政策说明数据的收集范围、用途与您的权利。',
    sections: [
      { heading: '一、我们收集的信息', paras: [['账号信息（用户名、可选邮箱）、简历文本、面试作答与评分记录、投递记录、必要的使用日志。']] },
      {
        heading: '二、数据用途',
        paras: [[
          '仅用于提供与改进本站功能（简历分析、出题、评分、统计），不用于广告投放，不出售给任何第三方。',
        ]],
      },
      {
        heading: '三、第三方 AI 服务商',
        paras: [[
          '分析、生成类功能会把相关文本传输给平台接入的大模型服务商处理。请勿在简历中填写身份证号、银行卡号、住址等敏感个人信息。',
        ]],
      },
      {
        heading: '四、数据存储',
        paras: [[
          '数据存储于平台数据库。上传的简历文件仅用于解析，解析完成后不保留原文件；「导出体检」只在本站服务端解析，不调用 AI、不保存文件。',
        ]],
      },
      {
        heading: '五、数据保留与删除',
        paras: [[
          '简历、面试记录、投递记录可随时在站内对应页面删除；导出备份请在「个人中心 → 数据与备份」操作。如需注销账号，可在「个人中心 → 危险区」自助注销（需密码与完整用户名二次确认），注销后账号与关联数据将被删除并清除登录状态。',
        ]],
      },
      { heading: '六、Cookie 与本地存储', paras: [['仅保存登录令牌与偏好设置（主题、记住用户名等），不用于跨站跟踪。']] },
      { heading: '七、未成年人', paras: [['本服务面向求职者，不面向 14 岁以下儿童。']] },
      {
        heading: '八、联系我们',
        paras: [['如对本政策有疑问，请发送邮件至 ', { href: 'mailto:1181264839@qq.com', text: '1181264839@qq.com' }, '。']],
      },
    ],
  },
  faq: {
    title: '帮助中心 / FAQ',
    icon: 'faq',
    intro: '常见问题速查。若未覆盖您的问题，可通过页脚「意见反馈」告诉我们。',
    qa: [
      {
        q: '首次使用 AI 功能很慢？',
        a: [[
          '免费实例冷启动通常 1–3 分钟，最慢可能超过 8 分钟。等待时页面会显示已用时长，可随时点「停止等待」稍后再试，已填内容不会丢失。服务状态可随时通过公开自检接口 ',
          { href: `${BACKEND}/api/health`, text: '/api/health' },
          ' 或 ',
          { href: `${BACKEND}/health`, text: '/health' },
          ' 自助查询（返回 status:UP 即后端正在运行）。',
        ]],
      },
      {
        q: '免费额度有多少？',
        a: [[
          '免费档有速率限制：常规 AI 接口每分钟 60 次、智能体对话每分钟 20 次，超限会提示稍后再试并给出建议等待秒数；个人中心可查看当前窗口剩余次数与重置时间。也可以在「个人中心 → AI 设置」配置自持 Key 提高稳定性。',
        ]],
      },
      {
        q: '我的简历和数据存在哪里？',
        a: [[
          '保存在平台数据库。简历文件解析后不保留原文件；可随时在站内删除，或在「个人中心」导出 JSON 备份。',
        ]],
      },
      {
        q: '忘记密码怎么办？',
        a: [[
          '登录页 →「忘记密码？」默认使用邮箱验证码重置：输入用户名与已验证邮箱获取验证码后设置新密码；也可切换「备用方式」凭用户名 + 绑定邮箱重置。建议先在个人中心完成邮箱验证；连续输错密码会临时锁定保护。',
        ]],
      },
      {
        q: '常见报错怎么处理？',
        a: [[
          '提示"操作过于频繁"= 触发限流（全站 API 共用网关速率限制，不只是 AI 接口），页面会显示建议等待秒数，倒计时结束后再试；若出现「请完成安全验证」类页面，刷新浏览器完成验证即可。"AI 服务暂时不可用"或请求超时 = 后端冷启动或上游节点波动，通常 1–3 分钟内恢复；AI 长耗时操作超时后表单内会保留失败说明与「重试」按钮，也可到个人中心配置自持 Key。',
        ]],
      },
      { q: '平台会替我投递简历吗？', a: [['不会。「投递助手」只整理定制要点、话术与检查清单，实际投递请点击官方申请入口自行完成。']] },
      {
        q: '历史记录在哪里看？',
        a: [[
          '模拟面试记录与复盘在「历史记录」（/history）页查看、导出与删除；简历分析结果与多版本对比请在「历史记录」页顶部的「简历分析记录」入口（/resume/history）查看。学习相关数据在「学习中心」。',
        ]],
      },
    ],
  },
  about: {
    title: '关于我们',
    icon: 'info',
    intro: 'OfferGo · AI 智能面试辅助平台',
  },
}

const ABOUT_TEXT =
  'OfferGo 致力于为求职者提供从岗位匹配、简历优化到模拟面试的全流程备战工具。所有分析、出题与评分能力均由 AI 驱动，结果仅供参考，重要决策请自行核实。'

const FEATURES = ['简历分析', 'JD 拆解', '模拟面试', '投递跟踪', '知识库问答', '学习中心']

const aboutText = ABOUT_TEXT
const doc = computed<LegalDoc>(() => DOCS[props.type])

const ICONS: Record<LegalDoc['icon'], string> = {
  doc: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><path d="M14 2v6h6"/><path d="M9 13h6M9 17h4"/></svg>',
  shield: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/><path d="m9 12 2 2 4-4"/></svg>',
  faq: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><path d="M9.1 9a3 3 0 0 1 5.8 1c0 2-3 3-3 3"/><path d="M12 17h.01"/></svg>',
  info: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="10"/><path d="M12 16v-5"/><path d="M12 8h.01"/></svg>',
}
</script>

<style scoped>
.ld { display: flex; flex-direction: column; gap: 12px; }

/* 文档头 */
.ld-hero {
  display: flex; align-items: center; gap: 14px;
  padding: 16px 18px;
  border-radius: var(--radius-lg);
  background: var(--brand-primary-50);
  border: 1px solid var(--brand-primary-200);
}
.ld-icon {
  display: inline-flex; align-items: center; justify-content: center;
  width: 42px; height: 42px; flex-shrink: 0;
  border-radius: var(--radius-md);
  background: var(--brand-primary);
  color: var(--c-on-primary);
}
.ld-title { margin: 0; font-family: var(--font-title); font-size: 18px; font-weight: 700; color: var(--c-text); line-height: 1.3; }
.ld-meta { margin: 4px 0 0; font-size: 12px; color: var(--c-text-tertiary); }

.ld-intro { margin: 0; font-size: 13px; line-height: 1.7; color: var(--c-text-secondary); }

/* 正文滚动区 */
.ld-body {
  max-height: 52vh;
  overflow-y: auto;
  padding-right: 6px;
  scrollbar-width: thin;
}

/* 条款分节 */
.ld-section { margin-bottom: 4px; }
.ld-section:last-child { margin-bottom: 0; }
.ld-heading {
  display: flex; align-items: center; gap: 8px;
  margin: 14px 0 6px;
  font-size: 14px; font-weight: 600; color: var(--c-text);
}
.ld-heading:first-child { margin-top: 0; }
.ld-bar { width: 4px; height: 14px; flex-shrink: 0; border-radius: var(--radius-sm); background: var(--brand-primary); }
.ld-para { margin: 0 0 6px; font-size: 13px; line-height: 1.8; color: var(--c-text-secondary); }
.ld-para a { color: var(--brand-primary); text-decoration: none; border-bottom: 1px dashed var(--brand-primary); word-break: break-all; }
.ld-para a:hover { border-bottom-style: solid; }

/* FAQ 问答卡片 */
.ld-qa {
  padding: 12px 14px;
  margin-bottom: 10px;
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-md);
  background: var(--c-surface);
}
.ld-qa:last-child { margin-bottom: 0; }
.ld-q {
  display: flex; align-items: center; gap: 10px;
  margin: 0 0 8px;
  font-size: 14px; font-weight: 600; color: var(--c-text); line-height: 1.4;
}
.ld-q-badge {
  display: inline-flex; align-items: center; justify-content: center;
  min-width: 22px; height: 22px; flex-shrink: 0;
  border-radius: var(--radius-sm);
  background: var(--brand-primary-50);
  color: var(--brand-primary);
  font-family: var(--font-mono); font-size: 12px; font-weight: 700;
}
.ld-para-answer { margin: 0; font-size: 13px; color: var(--c-text-secondary); }

/* 关于我们 */
.ld-chips { display: flex; flex-wrap: wrap; gap: 8px; margin: 4px 0 0; }
.ld-chip {
  padding: 4px 12px;
  border-radius: var(--radius-full);
  border: 1px solid var(--c-border);
  background: var(--c-surface);
  font-size: 12px; color: var(--c-text-secondary);
}
.ld-contact {
  display: flex; align-items: center; gap: 10px;
  margin-top: 14px; padding: 12px 14px;
  border-radius: var(--radius-md);
  background: var(--c-bg-alt);
}
.ld-contact-label { font-size: 13px; color: var(--c-text-tertiary); }
.ld-contact-mail { font-size: 13px; font-weight: 600; color: var(--brand-primary); text-decoration: none; }
.ld-contact-mail:hover { text-decoration: underline; }

/* 底部操作区 */
.ld-footer { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.ld-hint { font-size: 12px; color: var(--c-text-tertiary); }
.ld-hint kbd {
  padding: 1px 6px;
  border: 1px solid var(--c-border);
  border-bottom-width: 2px;
  border-radius: var(--radius-sm);
  background: var(--c-bg-alt);
  font-family: var(--font-mono); font-size: 11px;
  color: var(--c-text-secondary);
}
.ld-btn {
  min-height: 40px; padding: 8px 26px; flex-shrink: 0;
  font-family: var(--font-sans); font-size: 14px; font-weight: 600;
  color: var(--c-on-primary); background: var(--brand-primary);
  border: none; border-radius: var(--radius-md); cursor: pointer;
  transition: background-color var(--transition-fast), transform var(--transition-fast);
}
.ld-btn:hover { background: var(--brand-primary-hover); }
.ld-btn:active { transform: scale(0.98); }
.ld-btn:focus-visible { outline: 2px solid var(--brand-primary); outline-offset: 2px; }

@media (max-width: 640px) {
  .ld-hero { padding: 14px; gap: 12px; }
  .ld-icon { width: 38px; height: 38px; }
  .ld-title { font-size: 16px; }
  .ld-body { max-height: 50vh; }
  .ld-footer { flex-direction: column-reverse; align-items: stretch; }
  .ld-btn { width: 100%; }
  .ld-hint { text-align: center; }
}
</style>

<style>
/* el-dialog 挂载层样式（scoped 够不到）：与 ChangelogDialog 同一套壳 */
.legal-doc-dialog { max-width: calc(100vw - 32px); }
.legal-doc-dialog .el-dialog__header { padding: 10px 14px 0; margin: 0; }
.legal-doc-dialog .el-dialog__body { padding: 10px 24px 6px; }
.legal-doc-dialog .el-dialog__footer { padding: 8px 24px 18px; border-top: 1px solid var(--c-border-light); }
@media (max-width: 640px) {
  .legal-doc-dialog .el-dialog__body { padding: 8px 16px 4px; }
  .legal-doc-dialog .el-dialog__footer { padding: 8px 16px 14px; }
}
</style>
