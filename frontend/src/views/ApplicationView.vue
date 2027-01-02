<template>
  <div class="app-page">
    <WorkspaceLead chapter="岗位探索" title="投递看板" scene="plan"
      summary="记录投递和回复，安排下一次跟进。实际投递请前往招聘方官网。">
      <div class="page-actions">
        <BaseButton variant="primary" @click="openManual()">新增投递</BaseButton>
        <BaseButton variant="ghost" @click="openNotice">粘贴通知识别</BaseButton>
        <BaseButton variant="ghost" @click="exportCsv">导出 CSV</BaseButton>
        <BaseButton variant="ghost" @click="openImport">从表格导入</BaseButton>
      </div>
    </WorkspaceLead>

    <!-- 加载骨架 -->
    <div v-if="loading" class="card skeleton-card">
      <div class="skeleton skeleton-line w-60"></div>
      <div class="skeleton skeleton-line w-40"></div>
    </div>

    <!-- 统计 -->
    <section v-else-if="total > 0" class="stats">
      <div class="stat-card">
        <div class="stat-num">{{ total }}</div>
        <div class="stat-label">台账记录总数</div>
      </div>
      <div v-for="s in statusOrder" :key="s.key" class="stat-card">
        <div class="stat-num">{{ counts[s.key] || 0 }}</div>
        <div class="stat-label">{{ s.label }}</div>
      </div>
    </section>

    <!-- 漏斗洞察（v1.86.0）：逐段转化率 + 回音时长 + 静默投递数 -->
    <ApplicationInsightsCard
      v-if="!loading && total > 0 && insights.stages.length"
      :insights="insights"
    />

    <!-- 转化漏斗 + 待跟进 -->
    <section v-if="!loading && total > 0 && (followUpItems.length > 0 || !insights.stages.length)" class="card">
      <!-- 后端未升级（无 funnelStages）时退回旧的一行漏斗，不留空 -->
      <div v-if="!insights.stages.length" class="funnel">
        <span class="funnel-item">已投 <b>{{ funnel.submitted || 0 }}</b></span>
        <span class="funnel-arrow">→</span>
        <span class="funnel-item">有回复 <b>{{ funnel.repliedOrBeyond || 0 }}</b></span>
        <span class="funnel-arrow">→</span>
        <span class="funnel-item">面试 <b>{{ funnel.interviewOrBeyond || 0 }}</b></span>
        <span class="funnel-arrow">→</span>
        <span class="funnel-item accent">Offer <b>{{ funnel.offer || 0 }}</b></span>
      </div>
      <div v-if="followUpItems.length" class="followup">
        <div class="followup-title">
          <svg width="15" height="15" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path d="M12 9v4 M12 17h.01 M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"
              stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
          {{ followUpItems.length }} 条建议跟进
        </div>
        <div v-for="it in followUpItems" :key="it.app.id" class="followup-row">
          <div class="fu-head">
            <span class="fu-title">{{ it.app.title }}</span>
            <span class="fu-company">{{ it.app.companyName }}</span>
            <span class="fu-status">{{ statusLabel(it.app.status) }}</span>
          </div>
          <div class="fu-advice" :class="{ 'is-high': it.advice.urgency === 'high' }">
            <span class="fu-reason">{{ it.advice.reason }}</span>
            <span class="fu-arrow" aria-hidden="true">→</span>
            <span class="fu-action">{{ it.advice.action }}</span>
          </div>
          <div class="fu-actions">
            <button v-if="it.advice.message" class="fu-copy" @click="copyAdvice(it.advice.message)">复制跟进消息</button>
            <a v-if="safeExternalUrl(it.app.applyUrl)" :href="safeExternalUrl(it.app.applyUrl)!" target="_blank" rel="noopener noreferrer" class="fu-link">去投递页 →</a>
          </div>
        </div>
      </div>
    </section>

    <!-- 投递 ↔ 面试时序（v1.61.0，竞品清单 #4）：把「投了什么」和「什么时候面」串成一条线 -->
    <section v-if="!loading && timeline && timeline.nodes.length" class="card" data-timeline>
      <div class="channel-head">
        <h2 class="channel-title">投递 → 面试时序</h2>
        <span class="channel-hint">按时间先后串起每一次投递与每一场面试</span>
      </div>
      <p class="tl-summary">{{ summaryText(timeline.stats) }}</p>
      <div class="tl-legend">
        <span>已投出 {{ timeline.stats.appliedCount }} 次</span>
        <span>·</span>
        <span>{{ timeline.stats.interviewCount }} 场面试</span>
        <template v-if="timeline.stats.unlinkedInterviewCount > 0">
          <span>·</span>
          <span class="tl-unlinked">{{ timeline.stats.unlinkedInterviewCount }} 场未关联投递</span>
        </template>
      </div>
      <p class="tl-legend-note">
        口径说明：顶部「台账记录总数」含尚未投出的「待投递」记录（当前共 {{ total }} 条）；此处「已投出次数」只统计已产生投出时间的记录。
        「未关联投递」指面试日程未绑定到具体投递记录，不是投递失败。
      </p>

      <!-- 状态滞后提示（v1.65.0）：已安排面试，但投递状态还停在面试之前。
           ⚠️ 只**提示 + 给一键操作**，绝不擅自替用户改状态 —— 状态是用户的数据。
           不给提示的后果：看板漏斗里的「面试率」偏低，而用户通常不会回头手动改。 -->
      <div v-if="timeline.statusLagging?.length" class="tl-lagging">
        <p class="tl-lagging-head">
          有 <b>{{ timeline.statusLagging.length }}</b> 条投递已安排面试，状态还停在面试之前 ——
          不更新的话，上面的「面试率」会偏低
        </p>
        <ul class="tl-lagging-list">
          <li v-for="it in timeline.statusLagging" :key="it.applicationId" class="tl-lagging-item">
            <span class="tl-lagging-text">{{ laggingHintText(it) }}</span>
            <button
              type="button"
              class="mini-btn primary"
              :disabled="busyId === it.applicationId"
              @click="advanceToInterview(it)"
            >
              标记为面试中
            </button>
          </li>
        </ul>
      </div>

      <ol class="tl-list">
        <li v-for="(n, i) in timeline.nodes" :key="`${n.kind}-${n.eventId ?? n.applicationId}-${i}`" class="tl-node">
          <div class="tl-rail" :class="`tl-rail-${n.kind.toLowerCase()}`" aria-hidden="true"></div>
          <div class="tl-body">
            <div class="tl-head">
              <BaseTag :variant="n.kind === 'INTERVIEW' ? 'warning' : 'info'" size="sm">{{ kindLabel(n.kind) }}</BaseTag>
              <span class="tl-at num-display">{{ timelineAtText(n.at) }}</span>
              <span v-if="n.kind === 'APPLIED' && n.stageLabel" class="tl-stage">{{ n.stageLabel }}</span>
              <span v-if="n.kind === 'INTERVIEW'" class="tl-event-status">{{ eventStatusText(n.eventStatus) }}</span>
            </div>
            <div class="tl-title">{{ n.companyName ? `${n.companyName} · ` : '' }}{{ n.title || '—' }}</div>
            <div v-if="n.kind === 'INTERVIEW'" class="tl-meta">
              <!-- 未关联投递时如实说明，不硬塞一个公司名 -->
              <span v-if="n.applicationId == null" class="tl-nolink">未关联投递记录</span>
              <span v-else class="tl-gap">
                投出后 <b>{{ daysText(n.daysSinceApplied) }}</b>
              </span>
              <span v-if="n.location">· {{ n.location }}</span>
              <span v-if="n.interviewer">· {{ n.interviewer }}</span>
            </div>
            <div v-else-if="n.channel" class="tl-meta">
              <span>渠道：{{ n.channel }}</span>
              <a v-if="safeExternalUrl(n.applyUrl)" :href="safeExternalUrl(n.applyUrl)!" target="_blank" rel="noopener noreferrer" class="tl-link">前往投递 →</a>
            </div>
            <div v-if="n.note" class="tl-note">{{ n.note }}</div>
          </div>
        </li>
      </ol>
    </section>

    <!-- 渠道效果（竞品清单 #6）：哪个渠道回音率更高，精力该往哪放 -->
    <section v-if="!loading && channels.length" class="card" data-channel-stats>
      <div class="channel-head">
        <h2 class="channel-title">渠道效果</h2>
        <span class="channel-hint">按来源统计回复情况——回复率高的渠道，值得多投一些</span>
      </div>
      <div class="channel-scroll" tabindex="0" role="region" aria-label="渠道效果统计表（窄屏可左右滑动）">
        <table class="channel-table">
          <thead>
            <tr>
              <th>渠道</th>
              <th>投递</th>
              <th>已投出</th>
              <th>有回复</th>
              <th>面试</th>
              <th>Offer</th>
              <th>回复率</th>
              <th>面试率</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="c in channels" :key="c.channel">
              <td class="ch-name">{{ c.channel }}</td>
              <td>{{ c.total }}</td>
              <td>{{ c.submitted }}</td>
              <td>{{ c.repliedOrBeyond }}</td>
              <td>{{ c.interviewOrBeyond }}</td>
              <td>{{ c.offer }}</td>
              <!-- 后端在「已投出为 0」时返回 null（比率不可定义）→ 显示占位符而非 0% -->
              <td :class="{ 'ch-na': c.replyRate == null }">{{ formatRate(c.replyRate) }}</td>
              <td :class="{ 'ch-na': c.interviewRate == null }">{{ formatRate(c.interviewRate) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="table-foot-note">窄屏提示：表格较宽时可按住表格左右滑动查看「回复率 / 面试率」等右侧列。带「—」的比率表示计算基数为 0（如「已投出」为 0 时回复率尚无法定义），不代表真实的零转化率。</p>
    </section>

    <!-- P2-19：加载失败 ≠ 没有投递记录 -->
    <LoadErrorState
      v-if="!loading && loadError"
      description="投递台账没能取到，这不代表你的记录丢了。通常是服务暂时波动，请稍后重试。"
      @retry="load"
    />

    <!-- 空状态（仅在「确实没有数据」时出现） -->
    <div v-if="!loading && !loadError && total === 0" class="empty-state">
      <div class="empty-icon-wrap" aria-hidden="true">
        <svg width="22" height="22" viewBox="0 0 24 24" fill="none">
          <path d="M22 12h-6l-2 3h-4l-2-3H2" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          <path d="M5.45 5.11 2 12v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-6l-3.45-6.89A2 2 0 0 0 16.76 4H7.24a2 2 0 0 0-1.79 1.11z"
                stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
      </div>
      <div class="empty-title">还没有投递记录</div>
      <div class="empty-desc">在「招聘广场」或岗位收藏里点「加入投递计划」，就能在这里跟踪进度与回复</div>
      <BaseButton variant="gradient" @click="$router.push('/jobs')">前往招聘广场</BaseButton>
    </div>

    <!-- 投递列表 -->
    <section v-if="!loading && total > 0" class="list">
      <div v-for="a in items" :key="a.id" class="app-card">
        <div class="app-main">
          <div class="app-title-row">
            <span class="app-title">{{ a.title }}</span>
            <BaseTag :variant="statusVariant(a.status)" size="sm">{{ statusLabel(a.status) }}</BaseTag>
            <!-- 导入行无真实岗位（后端以负值哨兵 jobId 标记），不得渲染 /jobs/{id} 跳转，仅给文本标记 -->
            <BaseTag v-if="a.jobId < 0" variant="info" size="sm">自定义导入</BaseTag>
          </div>
          <div class="app-meta">
            <span>{{ a.companyName }}</span>
            <span v-if="a.location">{{ a.location }}</span>
            <span v-if="a.salary">{{ a.salary }}</span>
            <span v-if="a.deadline">截止 {{ a.deadline }}</span>
            <!-- v1.106.1：过期岗位此前完全没有标记，用户会对着一个 2 个月前的截止日期继续「前往投递」 -->
            <BaseTag v-if="isExpired(a)" variant="danger" size="sm">已截止</BaseTag>
          </div>
          <div v-if="isExpired(a) && a.status === 'PLANNED'" class="app-note is-expired">
            该岗位投递入口可能已关闭（截止 {{ a.deadline }}），建议先到来源页确认；必要时可把状态改为「已放弃」。
          </div>
          <!-- 地点是上游给的自由文本；多城市串（如「杭州/北京/深圳」）与远程岗会被组件自动隐藏 -->
          <MapOpenLink v-if="a.location" :keyword="a.location" />
          <div v-if="a.note" class="app-note">备注：{{ a.note }}</div>
        </div>

        <div class="app-actions">
          <a v-if="safeExternalUrl(a.applyUrl)" :href="safeExternalUrl(a.applyUrl)!" target="_blank" rel="noopener noreferrer" class="mini-btn">前往投递</a>
          <button
            v-if="a.status === 'PLANNED'"
            class="mini-btn primary"
            :disabled="busyId === a.id"
            @click="confirmApply(a)"
          >确认已投递</button>

          <select
            class="mini-select"
            :value="a.status"
            :disabled="busyId === a.id"
            @change="onStatusChange(a, $event)"
          >
            <option v-for="s in statusOrder" :key="s.key" :value="s.key">{{ s.label }}</option>
          </select>

          <button class="mini-btn" :disabled="busyId === a.id" @click="openTailor(a)">定制简历</button>
          <!-- 体验审计 #7/二轮 #3：原名「一键投递」会让用户以为平台代投，实际只整理材料；
               改名「投递助手」消除歧义，弹窗内等待期显示已用时长 -->
          <button class="mini-btn primary" :disabled="busyId === a.id" @click="openApplyKit(a)">投递助手</button>
          <button class="mini-btn danger" :disabled="busyId === a.id" @click="remove(a)">移除</button>
        </div>

        <div v-if="a.tailoredResume" class="tailored-hint">
          已生成定制简历 ·
          <button class="link-btn" @click="showTailored(a)">查看</button>
        </div>
      </div>
    </section>

    <!-- 定制简历弹窗 -->
    <div v-if="tailorTarget" class="modal-mask" tabindex="-1" @click.self="tailorTarget = null" @keydown.esc="tailorTarget = null">
      <div class="modal">
        <div class="modal-head">
          <div class="modal-title">定制简历 · {{ tailorTarget.title }}</div>
          <button class="modal-close" @click="tailorTarget = null" aria-label="关闭"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true"><path d="M18 6L6 18 M6 6l12 12" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg></button>
        </div>

        <template v-if="!tailorResult">
          <div class="modal-sub">粘贴你的简历要点，AI 会针对该岗位重写条目、对齐 JD 关键词，并列出你还缺什么。</div>
          <textarea v-model="tailorResume" class="input ta" rows="6" placeholder="例：熟悉 Java/Spring Boot，做过订单中心重构，用 Redis 做缓存，QPS 峰值 3000……"></textarea>
          <input v-model="tailorDetail" class="input" placeholder="补充岗位 JD（可选）" />
          <div class="modal-actions">
            <BaseButton variant="gradient" :disabled="tailoring || !tailorResume.trim()" @click="doTailor">
              {{ tailoring ? '正在生成…' : '生成定制简历要点' }}
            </BaseButton>
          </div>
        </template>

        <template v-else>
          <!-- v1.74.2：全被拦下时不覆盖旧结果，必须说清「这次没存」，否则用户以为历史结果被清了 -->
          <div v-if="tailorPersisted === false" class="modal-sub">
            这次生成没有可用的条目，已保留你上一次的定制简历。
          </div>
          <div v-if="tailorResult.matchedKeywords?.length" class="mini-block">
            <div class="label">已命中关键词</div>
            <div class="tags"><BaseTag v-for="k in tailorResult.matchedKeywords" :key="k" variant="success" size="sm">{{ k }}</BaseTag></div>
          </div>
          <div v-if="tailorResult.missingKeywords?.length" class="mini-block">
            <div class="label">待补关键词（不要写进简历，先补能力）</div>
            <div class="tags"><BaseTag v-for="k in tailorResult.missingKeywords" :key="k" variant="danger" size="sm">{{ k }}</BaseTag></div>
          </div>
          <div v-if="tailorResult.rewrittenBullets?.length" class="mini-block">
            <div class="label">条目重写</div>
            <div v-for="(b, i) in tailorResult.rewrittenBullets" :key="i" class="bullet">
              <div class="bullet-orig">原：{{ b.original }}</div>
              <div class="bullet-new">改：{{ b.rewritten }}</div>
              <div v-if="b.reason" class="bullet-reason">{{ b.reason }}</div>
            </div>
          </div>
          <!-- v1.74.0：事实溯源闸门拦下的条目。必须显式告知，否则用户只会看到「AI 少写了一条」 -->
          <!-- v1.74.2：只说明事实，不回显被剔除的改写原文——那句话是模型编的，渲染出来等于递给用户直接粘贴 -->
          <div v-if="tailorResult.findings?.length" class="mini-block">
            <div class="label">已剔除 {{ tailorResult.findings.length }} 条含原文未出现数字的改写</div>
            <ul class="plain-list">
              <li v-for="(f, i) in tailorResult.findings" :key="i">
                原文中没有「{{ (f.tokens || []).join('、') }}」，该条改写已整条移除
              </li>
            </ul>
          </div>
          <div v-if="tailorResult.summary" class="mini-block">
            <div class="label">定位陈述（可放简历开头）</div>
            <div class="summary-box">{{ tailorResult.summary }}</div>
          </div>
          <div v-if="tailorResult.suggestions?.length" class="mini-block">
            <div class="label">优化建议</div>
            <ul class="plain-list"><li v-for="s in tailorResult.suggestions" :key="s">{{ s }}</li></ul>
          </div>
          <div class="modal-actions">
            <BaseButton variant="ghost" @click="tailorResult = null">重新生成</BaseButton>
            <BaseButton v-if="tailorFromKit" variant="primary" @click="backToKitFromTailor">完成并返回投递助手</BaseButton>
          </div>
        </template>
      </div>
    </div>

    <!-- 投递助手弹窗（v1.67.0；v1.94.0 改名 + 等待反馈）：
         把「投这一份」需要的东西一次给全，用户自己点提交。
         合规：本弹窗不代理任何平台请求，只在新标签页打开 applyUrl。 -->
    <div v-if="kitTarget" class="modal-mask" @click.self="closeApplyKit">
      <div class="modal">
        <div class="modal-head">
          <div class="modal-title">投递助手 · {{ kitTarget.title }}</div>
          <button class="modal-close" @click="closeApplyKit" aria-label="关闭"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true"><path d="M18 6L6 18 M6 6l12 12" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg></button>
        </div>

        <div v-if="kitLoading" class="modal-sub">正在整理投递材料…（AI 生成，通常 10-30s，冷启动可达 2 分钟）</div>
        <AiWaitHint
          v-if="kitLoading"
          :elapsed-label="kitElapsedLabel"
          :cancel-visible="kitCancelVisible"
          hint="首次调用可能因后端冷启动需要 1–3 分钟"
          @cancel="cancelKitWait"
        />
        <div v-else-if="kitError" class="modal-sub is-error">{{ kitError }}</div>

        <template v-else-if="kit">
          <div class="compliance-box">{{ kit.compliance }}</div>

          <div class="mini-block">
            <div class="label">岗位</div>
            <div class="kit-job">
              <div class="kit-job-title">{{ kit.job.title }}</div>
              <div class="kit-job-meta">
                {{ [kit.job.companyName, kit.job.location, kit.job.salary].filter(Boolean).join(' · ') }}
              </div>
            </div>
          </div>

          <div class="mini-block">
            <div class="label">投递前检查</div>
            <ul class="checklist">
              <li v-for="c in kit.checklist" :key="c.key" :class="{ 'is-warn': !c.done }">
                <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                  <path v-if="c.done" d="M20 6L9 17l-5-5" />
                  <path v-else d="M12 9v4M12 17h.01M10.3 3.9L1.8 18a2 2 0 001.7 3h17a2 2 0 001.7-3L13.7 3.9a2 2 0 00-3.4 0z" />
                </svg>
                <span class="check-label">{{ c.label }}</span>
                <span v-if="c.hint" class="check-hint">{{ c.hint }}</span>
                <button
                  v-if="checkActionLabel(c.key)"
                  type="button"
                  class="check-go"
                  @click="onCheckAction(c.key)"
                >{{ checkActionLabel(c.key) }}</button>
              </li>
            </ul>
          </div>

          <div class="mini-block">
            <div class="label">打招呼话术</div>
            <div class="greeting-box">{{ kit.greeting }}</div>
            <button class="mini-btn" @click="copyGreeting">复制话术</button>
          </div>

          <div v-if="kit.missingKeywords?.length" class="mini-block">
            <div class="label">待补关键词（只作提示，不要写进简历）</div>
            <div class="tags">
              <BaseTag v-for="k in kit.missingKeywords" :key="k" variant="danger" size="sm">{{ k }}</BaseTag>
            </div>
          </div>

          <div class="modal-actions">
            <BaseButton variant="ghost" @click="closeApplyKit">关闭</BaseButton>
            <BaseButton v-if="safeExternalUrl(kit.job.applyUrl)" variant="primary" @click="openApplyUrl">
              打开投递页
            </BaseButton>
            <span v-else class="no-url-hint">该岗位没有可安全打开的投递链接，请到原平台搜索岗位名</span>
          </div>
        </template>
      </div>
    </div>

    <!-- 粘贴通知识别弹窗（E）：纯本地解析，零网络；可编辑预览后才写入 -->
    <div v-if="noticeOpen" class="modal-mask" @click.self="noticeOpen = false">
      <div class="modal">
        <div class="modal-head">
          <div class="modal-title">粘贴投递通知 · 识别状态</div>
          <button class="modal-close" @click="noticeOpen = false" aria-label="关闭"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true"><path d="M18 6L6 18 M6 6l12 12" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg></button>
        </div>
        <div class="modal-sub">
          把邮件 / 站内信原文粘贴进来，本地识别「公司 / 岗位 / 阶段 / 时间」。
          <b>识别完全在本机进行，不联网、不上传、不调用 AI</b>；识别结果需你确认后才写入。
        </div>
        <details class="notice-example">
          <summary>格式示例与识别技巧（展开查看，一键填入示例）</summary>
          <ul>
            <li><b>面试邀请</b>：「【字节跳动】您应聘的 Java 后端工程师 已进入面试环节，面试时间 2026-12-30 14:00，地点：北京/腾讯会议」</li>
            <li><b>笔试通知</b>：「美团 校招 测试开发工程师 笔试邀请，请于 2026-12-30 19:00 前完成在线测评」</li>
            <li><b>结果通知</b>：「感谢您应聘贵司产品助理岗位，很遗憾本次面试未通过 / 恭喜您已通过面试，进入 offer 审批阶段」</li>
            <li>提示：原文同时包含<b>公司名、岗位名、阶段关键词（笔试/一面/二面/HR面/offer/拒信）和时间</b>时识别最完整。</li>
          </ul>
          <button type="button" class="link-btn" @click="fillNoticeExample">一键填入示例</button>
        </details>
        <textarea v-model="noticeText" class="input ta" rows="5"
          placeholder="例：【字节跳动】感谢您的投递，应聘的「Java 后端工程师」岗位已进入面试环节，面试时间 2026-12-30 14:00，地点：北京"></textarea>
        <p v-if="noticeInputError" class="notice-err" role="alert">{{ noticeInputError }}</p>
        <div class="modal-actions">
          <BaseButton variant="gradient" :disabled="false" @click="runNoticeParse">识别</BaseButton>
        </div>

        <template v-if="noticeResult">
          <div v-if="!hasAnyField(noticeResult)" class="notice-unrecognized">
            未识别到可用信息——请手动补充下方字段，或改用「从表格导入」。系统不会替你编造任何公司 / 岗位 / 时间。
          </div>

          <div class="mini-block">
            <div class="label">识别结果（可编辑，确认后写入）</div>
            <div class="notice-grid">
              <label>公司<input v-model="noticeForm.company" class="input" placeholder="未识别" /></label>
              <label>岗位<input v-model="noticeForm.title" class="input" placeholder="未识别" /></label>
              <label>阶段
                <select v-model="noticeForm.stage" class="input">
                  <option value="">未识别</option>
                  <option v-for="s in statusOrder" :key="s.key" :value="s.key">{{ s.label }}</option>
                </select>
              </label>
              <label>面试时间<input v-model="noticeForm.interviewAt" type="datetime-local" class="input" /></label>
            </div>
            <div v-if="noticeResult.matched.length" class="notice-matched">
              <BaseTag v-for="m in noticeResult.matched" :key="m" variant="info" size="sm">{{ m }}</BaseTag>
            </div>
          </div>

          <div class="mini-block">
            <div class="label">这条通知对应哪条投递记录？</div>
            <select v-model="noticeTargetId" class="input">
              <option :value="null">请选择一条投递记录…</option>
              <option v-for="a in items" :key="a.id" :value="a.id">{{ a.companyName }} · {{ a.title }}</option>
            </select>
            <div v-if="noticeCandidateText" class="field-hint">建议匹配：{{ noticeCandidateText }}</div>
            <!-- P0-4：弹窗此前只说「请先选择或创建一条投递记录」，却没有创建入口 -->
            <div class="field-hint" style="margin-top: 8px;">
              列表里没有对应记录？
              <button type="button" class="link-btn" @click="openManualFromNotice">立即新建一条</button>
            </div>
          </div>

          <div v-if="noticeExistingEvent" class="notice-exists">
            面试日历中已存在「同标题 + 同时刻」的日程，未重复创建（不静默去重，已在此明确提示）。
          </div>

          <p v-if="noticeTargetId == null || !noticeForm.stage" style="font-size: 13px; color: var(--c-warning); margin: 8px 0 0;">
            {{ [noticeTargetId == null ? '请选择或创建一条投递记录' : '', !noticeForm.stage ? '请选择投递阶段' : ''].filter(Boolean).join('；') }}后再确认写入
          </p>
          <div class="modal-actions">
            <BaseButton variant="ghost" @click="noticeOpen = false">取消</BaseButton>
            <BaseButton variant="gradient" :disabled="noticePushing" @click="confirmNotice">
              {{ noticePushing ? '写入中…' : '确认写入' }}
            </BaseButton>
          </div>
        </template>
      </div>
    </div>

    <!-- 手动新增投递（P0-4）：线下投递 / 猎头推荐 / 非平台岗位的唯一入账入口 -->
    <div v-if="manualOpen" class="modal-mask" @click.self="manualOpen = false">
      <div class="modal">
        <div class="modal-head">
          <div class="modal-title">新增投递记录</div>
          <button class="modal-close" @click="manualOpen = false" aria-label="关闭"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true"><path d="M18 6L6 18 M6 6l12 12" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg></button>
        </div>
        <div class="modal-sub">
          只写入你的本地台账，不会替你投递。线下投递、猎头推荐、非平台岗位都可以在这里记一笔。
        </div>
        <div class="notice-grid">
          <label>公司名称 <span class="req">*</span><input v-model="manualForm.companyName" class="input" maxlength="200" placeholder="例如：某科技公司" @input="manualError = ''; manualRetryAvailable = false" /></label>
          <label>岗位名称 <span class="req">*</span><input v-model="manualForm.title" class="input" maxlength="200" placeholder="例如：Java 后端工程师" /></label>
          <label>工作地点<input v-model="manualForm.location" class="input" maxlength="100" placeholder="例如：深圳" /></label>
          <label>薪资<input v-model="manualForm.salary" class="input" maxlength="100" placeholder="例如：20-30K" /></label>
          <label>截止日期<input v-model="manualForm.deadline" type="date" class="input" /></label>
          <label>当前状态
            <select v-model="manualForm.status" class="input">
              <option v-for="s in statusOrder" :key="s.key" :value="s.key">{{ s.label }}</option>
            </select>
          </label>
          <label>投递链接<input v-model="manualForm.applyUrl" class="input" maxlength="500" placeholder="https://（可选）" /></label>
          <label>备注<input v-model="manualForm.note" class="input" maxlength="200" placeholder="内推人 / 渠道 / 面试反馈（可选）" /></label>
        </div>
        <p v-if="manualError" class="notice-err" role="alert">{{ manualError }}</p>
        <div class="modal-actions">
          <BaseButton variant="ghost" @click="manualOpen = false">取消</BaseButton>
          <BaseButton variant="gradient" :disabled="manualSaving" @click="submitManual">
            {{ manualSaving ? '保存中…' : (manualRetryAvailable ? '重试保存' : '保存记录') }}
          </BaseButton>
        </div>
      </div>
    </div>

    <!-- 从表格导入弹窗（F）：选择文件 → 列映射 → dryRun 预览 → 确认导入 -->
    <div v-if="importOpen" class="modal-mask" @click.self="importOpen = false">
      <div class="modal modal-wide">
        <div class="modal-head">
          <div class="modal-title">从表格导入投递记录</div>
          <button class="modal-close" @click="importOpen = false" aria-label="关闭"><svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true"><path d="M18 6L6 18 M6 6l12 12" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/></svg></button>
        </div>
        <div class="modal-sub">
          支持 <b>.xlsx / .xls / .csv / .tsv</b>，单次最多 {{ MAX_IMPORT_ROWS }} 行。
          <b>导入只写入本地台账，不代替你投递</b>。流程：选择文件 → 核对列映射 → 预览 → 确认导入。
        </div>
        <div class="import-guide">
          <div class="import-guide-actions">
            <BaseButton variant="ghost" size="sm" @click="downloadCsvTemplate">下载 CSV 导入模板</BaseButton>
            <button type="button" class="link-btn" @click="importSpecOpen = !importSpecOpen">
              {{ importSpecOpen ? '收起字段规范' : '查看字段规范与状态取值' }}
            </button>
          </div>
          <div v-if="importSpecOpen" class="import-spec-body">
            <p><b>必填列</b>：公司名称（别名：公司/企业/单位）、岗位名称（别名：岗位/职位/Title）；缺任一项该行为致命错误，整批阻止导入。</p>
            <p><b>可选列</b>：工作地点、薪资、截止日期（格式 YYYY-MM-DD，如 2026-12-31）、投递链接（http/https 开头）、当前状态、备注。首行表头支持上方别名自动映射，导入前可在下方手动改列。</p>
            <p><b>状态写法</b>：可直接填中文「待投递 / 计划中、已投递 / 已提交、已查看、有回复、已笔试 / 笔试、面试中 / 面试、Offer / 已录用、已淘汰 / 未通过 / 已拒绝、已放弃」，也支持英文编码（PLANNED / APPLIED / VIEWED / REPLIED / WRITTEN_TEST / INTERVIEW / OFFER / REJECTED / WITHDRAWN）；无法识别的状态会提示并按「待投递」导入。</p>
            <p><b>编码与去重</b>：CSV 请用 UTF-8（含 BOM 亦可），逗号分隔；同公司+同岗位的历史导入行按规则合并或跳过，不会替你投递。</p>
          </div>
        </div>

        <input type="file" :accept="IMPORT_ACCEPT" class="input" @change="onImportFile" />

        <div v-if="importError" class="notice-unrecognized">{{ importError }}</div>
        <div v-else-if="importParsing" class="field-hint">正在解析文件…</div>

        <template v-if="importTable">
          <div class="mini-block">
            <div class="label">
              列映射（可修改）· 共 {{ importPreviewRows.length }} 行
              <template v-if="importTruncated">（超出上限，已截断为 {{ MAX_IMPORT_ROWS }} 行）</template>
            </div>
            <div class="map-grid">
              <div v-for="f in IMPORT_FIELDS" :key="f.field" class="map-item">
                <span class="map-name">{{ f.label }}<span v-if="f.required" class="req">*</span></span>
                <select class="input" :value="importMapping[f.field] ?? ''" @change="onMappingChange(f.field, $event)">
                  <option value="">不导入</option>
                  <option v-for="(h, i) in importTable.headers" :key="i" :value="i">{{ h || ('第 ' + (i + 1) + ' 列') }}</option>
                </select>
              </div>
            </div>
          </div>

          <div class="modal-actions">
            <BaseButton variant="ghost" :disabled="importPreviewing || !importPreviewRows.length" @click="runImportDryRun">
              {{ importPreviewing ? '预览中…' : '预览（不写库）' }}
            </BaseButton>
          </div>

          <div v-if="importDry" class="mini-block">
            <div class="label">预览结果（dryRun，未写库）</div>
            <div class="preview-counts">
              <span class="pc pc-add">新增 {{ importDry.summary.added }}</span>
              <span class="pc pc-merge">合并 {{ importDry.summary.merged }}</span>
              <span class="pc pc-skip">跳过 {{ importDry.summary.skipped }}</span>
              <span class="pc pc-warn">警告 {{ importDry.summary.errors }}</span>
              <!-- v1.106.1：非致命提示必须单独计数，否则「警告 0」会掩盖状态被回落的事实 -->
              <span v-if="importDry.summary.warnings" class="pc pc-hint">提示 {{ importDry.summary.warnings }}</span>
            </div>
            <div v-if="!importDry.canApply" class="notice-unrecognized">
              存在致命错误行（缺少公司名称 / 岗位名称），已阻止导入，数据零变化。请修正单元格后重新选择文件。
            </div>
            <div class="plan-table">
              <div v-for="r in importDry.rows" :key="r.index" class="plan-row">
                <BaseTag :variant="actionVariant(r.action)" size="sm">{{ actionLabel(r.action) }}</BaseTag>
                <span class="plan-name">{{ r.normalized.companyName || '（缺公司）' }} · {{ r.normalized.title || '（缺岗位）' }}</span>
                <span class="plan-reason">{{ r.reason }}</span>
                <span v-if="r.warning" class="plan-warning">{{ r.warning }}</span>
              </div>
            </div>
          </div>

          <div class="modal-actions">
            <BaseButton variant="ghost" @click="importOpen = false">取消</BaseButton>
            <BaseButton variant="gradient" :disabled="!importDry || !importDry.canApply || importApplying" @click="applyImport">
              {{ importApplying ? '导入中…' : '确认导入' }}
            </BaseButton>
          </div>
        </template>
      </div>
    </div>

  </div>
</template>

<script setup lang="ts">
import WorkspaceLead from '../components/WorkspaceLead.vue'
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import api, { getErrMessage } from '../api'
import { BaseButton, BaseTag, LoadErrorState, MapOpenLink } from '../components'
import AiWaitHint from '../components/AiWaitHint.vue'
import { useAiWait } from '../utils/aiWait'
import { useEscClose } from '../utils/escClose'
import ApplicationInsightsCard from '../components/ApplicationInsightsCard.vue'
import { normalizeInsights, type ApplicationInsights } from '../utils/applicationInsights'
import { EMPTY } from '../utils/format'
import { parseNotice, hasAnyField, type NoticeParse } from '../utils/noticeParse'
import { isConflictError } from '../utils/httpError'
import { followUpAdvice, type FollowUpAdvice } from '../utils/followUpAdvice'
import { copyText } from '../utils/appLaunch'
import { formatRate, type ChannelStat } from '../utils/channelStats'
import {
  daysText,
  eventStatusText,
  kindLabel,
  laggingHintText,
  summaryText,
  timelineAtText,
  type StatusLaggingItem,
  type TimelineData,
} from '../utils/timeline'
import {
  IMPORT_ACCEPT,
  IMPORT_FIELDS,
  MAX_IMPORT_ROWS,
  XLS_SAVE_AS_CSV_HINT,
  autoMapColumns,
  buildImportRows,
  detectTable,
  fileKind,
  parseTextTable,
  sourceLabel,
  type ColumnMapping,
  type ImportField,
  type ImportRow,
  type ParsedTable,
  type SpreadsheetKind,
} from '../utils/tableImport'
import { XLSX_READ_ERROR_HINT, parseXlsxRows, parseXlsRows } from '../utils/xlsxLazy'
import { asArray } from '../utils/safeData'
import { createLatestGuard } from '../utils/latestRequest'
// P1-04：applyUrl 来自外部（第三方源 / Excel 导入 / AI），渲染前必须过协议白名单
import { safeExternalUrl } from '../utils/safeLink'
import { toCsv } from '../utils/csvExport'

interface Application {
  id: number
  jobId: number
  title: string
  companyName: string
  location?: string | null
  salary?: string | null
  deadline?: string | null
  applyUrl?: string | null
  status: string
  note?: string | null
  tailoredResume?: string | null
  appliedAt?: string | null
  lastReplyAt?: string | null
  updatedAt?: string | null
}

interface TailoredResult {
  matchedKeywords?: string[]
  missingKeywords?: string[]
  rewrittenBullets?: { original?: string; rewritten?: string; reason?: string }[]
  summary?: string
  suggestions?: string[]
  raw?: string
  /** v1.74.0：被事实溯源闸门剔除的条目（改写里出现原文没有的数字） */
  findings?: { type: string; tokens?: string[] }[]
}

const statusOrder = [
  { key: 'PLANNED', label: '待投递' },
  { key: 'APPLIED', label: '已投递' },
  { key: 'VIEWED', label: '已查看' },
  { key: 'REPLIED', label: '有回复' },
  { key: 'WRITTEN_TEST', label: '已笔试' },
  { key: 'INTERVIEW', label: '面试中' },
  { key: 'OFFER', label: '已拿 Offer' },
  { key: 'REJECTED', label: '已淘汰' },
  { key: 'WITHDRAWN', label: '已放弃' },
]

const loading = ref(true)
/** P2-19：加载失败必须与「确实没有记录」区分，否则用户会以为数据丢了 */
const loadError = ref(false)
const items = ref<Application[]>([])
const counts = ref<Record<string, number>>({})
const funnel = ref<Record<string, number>>({})
/** 漏斗洞察（v1.86.0）：形状兜底在 normalizeInsights 里做，模板不写防御 */
const insights = ref<ApplicationInsights>(normalizeInsights(null))
const channels = ref<ChannelStat[]>([])
const followUps = ref<Application[]>([])
const busyId = ref<number | null>(null)
/** 投递 ↔ 面试时序（v1.61.0）。为 null 表示还没加载到或不适用 —— 不渲染空壳区块 */
const timeline = ref<TimelineData | null>(null)

const tailorTarget = ref<Application | null>(null)
// Esc 关闭（问题4）：与 el-dialog 弹窗的键盘行为保持一致
useEscClose(computed(() => tailorTarget.value != null), () => { tailorTarget.value = null })
const tailorResume = ref('')
const tailorDetail = ref('')
const tailoring = ref(false)
const tailorResult = ref<TailoredResult | null>(null)
/** v1.74.2：本次生成是否已落库。false = 全部条目被拦下，上一次的定制简历仍然保留 */
const tailorPersisted = ref<boolean | null>(null)

const total = computed(() => items.value.length)

/**
 * 待跟进 → 跟进建议（N4）。
 *
 * 后端只给出「谁需要跟进」，这里按 **状态 + 时间** 补上「为什么 + 下一步 + 一条可直接发的消息」。
 * 已结束的投递（已淘汰 / 已放弃）没有建议，会被直接过滤掉。
 */
const followUpItems = computed<Array<{ app: Application; advice: FollowUpAdvice }>>(() =>
  followUps.value.flatMap((app) => {
    const advice = followUpAdvice(app)
    return advice ? [{ app, advice }] : []
  }),
)

/** 复制代拟的跟进消息：投递是用户的对外行为，系统只给素材、不代发 */
async function copyAdvice(text: string): Promise<void> {
  const ok = await copyText(text)
  if (ok) ElMessage.success('跟进消息已复制，可直接粘贴发送')
  else ElMessage.warning('复制失败，请手动选择文本复制')
}

onMounted(load)

/** C1：连续操作（确认投递/改状态）会并发触发 load，旧响应不得覆盖新台账 */
const loadGuard = createLatestGuard()

async function load(silent = false) {
  const ticket = loadGuard.begin()
  // v1.106.1：删除等「已生效的写操作」后的刷新走静默模式——不再整页切骨架屏，
  // 否则用户看到的是「卡片停一会儿 → 全页闪一下 → 列表重排」，很像「删了没反应」。
  if (!silent) loading.value = true
  loadError.value = false
  try {
    // 台账与看板互不依赖，必须并发拉取。
    // 此前是两段串行 await —— 后端单请求 1~3s（Render 免费层），用户要白等一整轮 RTT
    // 才能同时看到列表与统计；两者任一失败仍走同一个 catch（行为不变）。
    const [listData, board] = await Promise.all([
      api.get('/api/application/list') as unknown as Promise<{ items?: Application[] }>,
      api.get('/api/application/board') as unknown as Promise<{
        counts?: Record<string, number>
        funnel?: Record<string, number>
        byChannel?: ChannelStat[]
        followUps?: Application[]
      }>,
    ])
    if (!loadGuard.isLatest(ticket)) return
    items.value = asArray<Application>(listData?.items)
    counts.value = board?.counts || {}
    funnel.value = board?.funnel || {}
    insights.value = normalizeInsights(board)
    channels.value = asArray<ChannelStat>(board?.byChannel)
    followUps.value = asArray<Application>(board?.followUps)
  } catch (e: unknown) {
    if (!loadGuard.isLatest(ticket)) return
    ElMessage.error(getErrMessage(e, '加载投递台账失败'))
    // 静默刷新失败时不把已有列表打成错误态：写操作已经成功，回滚展示反而误导
    if (!silent) loadError.value = true
  } finally {
    // 无论静默与否都要收掉 loading：若静默刷新抢占了前一次非静默加载的票据，
    // 前者的 finally 会因「不是最新」而跳过清理，页面就会永远停在骨架屏上。
    if (loadGuard.isLatest(ticket)) loading.value = false
  }
  // 时序数据单独加载：它是**附加视图**，取不到就不显示该区块，
  // 不能让它的失败把已加载好的台账与看板一并清空。
  if (loadGuard.isLatest(ticket)) await loadTimeline(ticket)
}

async function loadTimeline(ticket: number) {
  try {
    const data = (await api.get('/api/application/timeline')) as unknown as TimelineData
    if (!loadGuard.isLatest(ticket)) return
    timeline.value = data && Array.isArray(data.nodes) ? data : null
  } catch {
    // 明确降级：不弹错误提示（台账本身可用），仅隐藏时序区块。
    // 若这里改成「保持上一次的数据」，用户会看到过期时间线却以为是最新的。
    if (loadGuard.isLatest(ticket)) timeline.value = null
  }
}

/** 确认已投递：PLANNED → APPLIED（语义为用户已自行完成投递） */
async function confirmApply(a: Application) {
  busyId.value = a.id
  try {
    await api.post(`/api/application/${a.id}/confirm`)
    ElMessage.success('已标记为已投递')
    await load()
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '操作失败'))
  } finally {
    busyId.value = null
  }
}

/** 推进状态（回复监测） */
async function onStatusChange(a: Application, ev: Event) {
  const target = (ev.target as HTMLSelectElement).value
  if (target === a.status) return
  busyId.value = a.id
  try {
    await api.post(`/api/application/${a.id}/status`, { status: target })
    ElMessage.success(`已更新为「${statusLabel(target)}」`)
    await load()
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '更新状态失败'))
    ;(ev.target as HTMLSelectElement).value = a.status
  } finally {
    busyId.value = null
  }
}

/**
 * 一键把「状态滞后」的投递推进到「面试中」（v1.65.0）。
 *
 * <p>⚠️ 必须由用户**主动点击**触发：状态是用户的数据，系统只提示、不代改。
 * 后端也只列出滞后项、不自动推进，两边口径一致。
 */
async function advanceToInterview(it: StatusLaggingItem) {
  busyId.value = it.applicationId
  try {
    await api.post(`/api/application/${it.applicationId}/status`, { status: 'INTERVIEW' })
    ElMessage.success(`已更新为「${statusLabel('INTERVIEW')}」`)
    await load()
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '更新状态失败'))
  } finally {
    busyId.value = null
  }
}

async function remove(a: Application) {
  // P2-20：误点即永久删除（且无撤销）——必须二次确认
  try {
    await ElMessageBox.confirm(
      `确定移除「${a.companyName} · ${a.title}」这条投递记录吗？移除后不可恢复。`,
      '移除投递记录',
      { type: 'warning', confirmButtonText: '移除', cancelButtonText: '取消' },
    )
  } catch {
    return // 用户取消
  }
  busyId.value = a.id
  // v1.106.1：确认后立即从列表与「待跟进」里移除（乐观更新），再静默刷新核对。
  // 此前要等 DELETE 往返 + 全量刷新两次 RTT 才消失，中间那几秒卡片还在、
  // 按钮全灰，用户会判定「删了没反应」甚至再点一次。
  const itemsBackup = items.value
  const followUpsBackup = followUps.value
  items.value = items.value.filter((x) => x.id !== a.id)
  followUps.value = followUps.value.filter((x) => x.id !== a.id)
  try {
    await api.delete(`/api/application/${a.id}`)
    ElMessage.success('已移除')
    await load(true)
  } catch (e: unknown) {
    // 删除失败必须回滚乐观更新，否则界面显示「已删除」而服务端仍在，用户会丢数据
    items.value = itemsBackup
    followUps.value = followUpsBackup
    ElMessage.error(getErrMessage(e, '移除失败'))
  } finally {
    busyId.value = null
  }
}

/* ── 一键投递助手（v1.67.0）──────────────────────────────────────────
 * 纯展示层：数据由后端 ApplyKitService 组装（零 AI、零网络、毫秒级）。
 * 合规：本功能不代理任何招聘平台请求，只在新标签页打开 applyUrl，
 * 实际投递动作必须由用户本人完成。 */
interface ApplyKitChecklistItem {
  key: string
  label: string
  done: boolean
  hint?: string | null
}

interface ApplyKit {
  applicationId: number
  job: {
    title: string
    companyName: string
    platform?: string | null
    location?: string | null
    salary?: string | null
    applyUrl?: string | null
    deadline?: string | null
    status: string
  }
  hasTailored: boolean
  matchedKeywords: string[]
  missingKeywords: string[]
  greeting: string
  checklist: ApplyKitChecklistItem[]
  compliance: string
}

const kitTarget = ref<Application | null>(null)
// Esc 关闭（问题4）：投递助手弹窗与其它手写弹窗键盘行为统一
useEscClose(computed(() => kitTarget.value != null), () => { if (!kitLoading.value) closeApplyKit() })
const kit = ref<ApplyKit | null>(null)
const kitLoading = ref(false)
const kitError = ref('')
// 体验审计二轮 #3：整理投递材料是 AI 调用，弹窗内必须有已等待时长与停止出口
const kitWait = useAiWait()
const kitElapsedLabel = kitWait.elapsedLabel
const kitCancelVisible = kitWait.cancelVisible

async function openApplyKit(a: Application) {
  kitTarget.value = a
  kit.value = null
  kitError.value = ''
  kitLoading.value = true
  const result = await kitWait.run(async (signal) =>
    api.get(`/api/application/${a.id}/apply-kit`, { signal }) as unknown as Promise<ApplyKit>,
  )
  kitLoading.value = false
  if (!result.ok) {
    if (result.cancelled) {
      closeApplyKit()
      ElMessage.info('已停止等待，可稍后重试「投递助手」')
    } else {
      kitError.value = getErrMessage(result.error, '整理投递材料失败，请重试')
    }
    return
  }
  kit.value = result.value
}

function cancelKitWait() {
  kitWait.cancel()
}

function closeApplyKit() {
  kitTarget.value = null
  kit.value = null
  kitError.value = ''
}

async function copyGreeting() {
  if (!kit.value) return
  try {
    await navigator.clipboard.writeText(kit.value.greeting)
    ElMessage.success('话术已复制')
  } catch {
    ElMessage.warning('复制失败：浏览器未授予剪贴板权限，请手动选中复制')
  }
}

function openApplyUrl() {
  const url = safeExternalUrl(kit.value?.job.applyUrl)
  if (!url) {
    // 协议不合规时不打开：静默失败会让用户以为按钮坏了
    ElMessage.warning('该岗位链接不可信，已阻止打开。请回到原平台搜索岗位名。')
    return
  }
  // noopener/noreferrer：不给目标页任何反向控制本页的能力
  window.open(url, '_blank', 'noopener,noreferrer')
}

/** 投递助手检查清单跳转（QA：纯文本提示未做成可点击跳转） */
const tailorFromKit = ref(false)

function checkActionLabel(key: string): string {
  if (key === 'tailored') return '去定制简历生成要点 →'
  if (key === 'applyUrl' && safeExternalUrl(kit.value?.job.applyUrl)) return '打开投递页 →'
  return ''
}

function onCheckAction(key: string) {
  if (key === 'tailored') {
    const target = kitTarget.value
    if (!target) return
    closeApplyKit()
    openTailor(target)
    tailorFromKit.value = true
    ElMessage.info('已打开该记录的「定制简历」，生成要点后可一键返回投递助手')
    return
  }
  if (key === 'applyUrl') openApplyUrl()
}

function backToKitFromTailor() {
  const target = tailorTarget.value
  tailorTarget.value = null
  tailorFromKit.value = false
  if (target) void openApplyKit(target)
}

function openTailor(a: Application) {
  tailorFromKit.value = false
  tailorTarget.value = a
  tailorResult.value = null
  tailorPersisted.value = null
  tailorDetail.value = ''
  let prefill = ''
  try {
    const raw = sessionStorage.getItem('offergo_last_resume_analysis')
    if (raw) prefill = (JSON.parse(raw) as { resumeText?: string }).resumeText || ''
    if (!prefill) prefill = sessionStorage.getItem('interview_prefill_resume') || ''
  } catch { /* ignore */ }
  tailorResume.value = prefill
}

function showTailored(a: Application) {
  tailorTarget.value = a
  tailorPersisted.value = null
  tailorResume.value = ''
  tailorDetail.value = ''
  try {
    tailorResult.value = a.tailoredResume ? (JSON.parse(a.tailoredResume) as TailoredResult) : null
  } catch {
    tailorResult.value = { raw: a.tailoredResume || '' }
  }
}

async function doTailor() {
  const target = tailorTarget.value
  if (!target) return
  const r = tailorResume.value.trim()
  if (!r) return ElMessage.warning('请先粘贴简历要点')
  tailoring.value = true
  try {
    const res = (await api.post(`/api/application/${target.id}/tailor`, {
      resumeText: r,
      jobDetail: tailorDetail.value.trim(),
    })) as unknown as { tailoredResume?: TailoredResult; persisted?: boolean }
    tailorResult.value = res?.tailoredResume || null
    tailorPersisted.value = res?.persisted ?? null
    ElMessage.success(res?.persisted === false ? '本次没有可用条目，已保留上次结果' : '定制简历已生成')
    await load()
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '生成失败，请稍后重试'))
  } finally {
    tailoring.value = false
  }
}

function statusLabel(key?: string) {
  return statusOrder.find((s) => s.key === key)?.label || key || EMPTY
}

function statusVariant(key?: string) {
  switch (key) {
    case 'OFFER': return 'success'
    case 'INTERVIEW': return 'warning'
    case 'REPLIED': return 'info'
    case 'REJECTED': return 'danger'
    case 'WITHDRAWN': return 'info'
    default: return 'info'
  }
}

/** 今天（本地时区）的 ISO 日期串，用于与 deadline（yyyy-MM-dd）做同日比较 */
function todayIso(): string {
  const d = new Date()
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

/**
 * 岗位是否已过截止日期（v1.106.1）。
 *
 * <p>此前看板完全不看 deadline：腾讯 2027 届秋招截止 2026-09-30，过期两个月后
 * 仍以「待投递」呈现并且「前往投递」按钮照常可用。这里只做**标注**、不替用户改状态，
 * 也不隐藏记录——台账是用户的账本，过滤交给用户自己判断。
 */
function isExpired(a: Pick<Application, 'deadline'>): boolean {
  const d = (a.deadline || '').trim()
  if (!/^\d{4}-\d{2}-\d{2}$/.test(d)) return false
  return d < todayIso()
}

// ───────────────────────── 投递通知识别（E） ─────────────────────────
// 解析全部在本地完成（noticeParse.ts 零网络），写入复用既有 /status 与 /calendar/event 接口。

const noticeOpen = ref(false)
// Esc 关闭（问题4）：投递通知识别弹窗此前仅能点 × 关闭
useEscClose(noticeOpen, () => { noticeOpen.value = false })
const noticeText = ref('')
const noticeResult = ref<NoticeParse | null>(null)
const noticeTargetId = ref<number | null>(null)
const noticePushing = ref(false)
const noticeInputError = ref('')
const noticeExistingEvent = ref(false)
const noticeForm = reactive({ company: '', title: '', stage: '', interviewAt: '' })

/** 可能匹配的投递记录（按公司/岗位模糊提示，绝不自动选定） */
const noticeCandidates = computed(() => {
  const c = noticeForm.company.trim().toLowerCase()
  const t = noticeForm.title.trim().toLowerCase()
  if (!c && !t) return []
  return items.value.filter((a) => {
    const at = (a.title || '').toLowerCase()
    const ac = (a.companyName || '').toLowerCase()
    return (t !== '' && at.includes(t)) || (c !== '' && ac.includes(c))
  })
})
const noticeCandidateText = computed(() =>
  noticeCandidates.value.map((a) => `${a.companyName} · ${a.title}`).join('；'),
)

function exportCsv() {
  if (!items.value.length) {
    ElMessage.warning('暂无投递记录可导出')
    return
  }
  // v1.96.0：统一走 utils/csvExport —— 公司/岗位/备注来自第三方岗位源，
  // 必须做公式注入防护（`=cmd|...` 这类标题在 Excel 打开时会被当公式执行）。
  const header = ['公司', '岗位', '阶段', '投递日期', '地点', '薪资', '备注']
  const rows = items.value.map(a =>
    [a.companyName, a.title, statusLabel(a.status), a.appliedAt, a.location, a.salary, a.note]
  )
  const csv = toCsv([header, ...rows])
  const blob = new Blob([csv], { type: 'text/csv;charset=utf-8;' })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = `投递记录-${new Date().toISOString().slice(0, 10)}.csv`
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  URL.revokeObjectURL(url)
  ElMessage.success('已导出 CSV')
}

function openNotice() {
  noticeOpen.value = true
  noticeText.value = ''
  noticeInputError.value = ''
  noticeResult.value = null
  noticeTargetId.value = null
  noticeExistingEvent.value = false
  noticeForm.company = ''
  noticeForm.title = ''
  noticeForm.stage = ''
  noticeForm.interviewAt = ''
}

// ───────────────────────── 手动新增投递（P0-4） ─────────────────────────
const manualOpen = ref(false)
// Esc 关闭（问题4）
useEscClose(manualOpen, () => { manualOpen.value = false })
const manualSaving = ref(false)
const manualError = ref('')
const manualRetryAvailable = ref(false)
/** 是否从「粘贴通知识别」弹窗跳转而来：保存后自动回填为目标记录 */
const manualFromNotice = ref(false)
const manualForm = ref({
  companyName: '',
  title: '',
  location: '',
  salary: '',
  deadline: '',
  applyUrl: '',
  status: 'PLANNED',
  note: '',
})

function openManual(prefill?: { companyName?: string; title?: string; location?: string; status?: string }) {
  manualError.value = ''
  manualFromNotice.value = false
  manualForm.value = {
    companyName: prefill?.companyName || '',
    title: prefill?.title || '',
    location: prefill?.location || '',
    salary: '',
    deadline: '',
    applyUrl: '',
    status: prefill?.status || 'PLANNED',
    note: '',
  }
  manualOpen.value = true
}

/** 从通知识别弹窗新建：带上已识别的公司 / 岗位 / 阶段，保存后自动选中该记录 */
function openManualFromNotice() {
  manualError.value = ''
  manualFromNotice.value = true
  manualForm.value = {
    companyName: noticeForm.company || '',
    title: noticeForm.title || '',
    location: '',
    salary: '',
    deadline: '',
    applyUrl: '',
    status: noticeForm.stage || 'PLANNED',
    note: '由投递通知创建',
  }
  manualOpen.value = true
}

async function submitManual() {
  if (manualSaving.value) return
  manualError.value = ''
  manualRetryAvailable.value = false
  const company = manualForm.value.companyName.trim()
  const title = manualForm.value.title.trim()
  const url = manualForm.value.applyUrl.trim()
  if (!company && !title) {
    manualError.value = '请填写公司名称与岗位名称（均为必填）'
  } else if (!company) {
    manualError.value = '请填写公司名称（必填）'
  } else if (!title) {
    manualError.value = '请填写岗位名称（必填）'
  } else if (company.length > 200 || title.length > 200) {
    manualError.value = '公司名称或岗位名称超长（最多 200 字）'
  } else if (url && !/^https?:\/\//i.test(url)) {
    manualError.value = '投递链接格式不正确：需以 http:// 或 https:// 开头，也可留空'
  }
  if (manualError.value) {
    return
  }
  manualSaving.value = true
  let created: Application | null = null
  try {
    created = (await api.post('/api/application/manual', {
      companyName: company,
      title,
      location: manualForm.value.location.trim() || undefined,
      salary: manualForm.value.salary.trim() || undefined,
      deadline: manualForm.value.deadline || undefined,
      applyUrl: url || undefined,
      status: manualForm.value.status,
      note: manualForm.value.note.trim() || undefined,
    })) as unknown as Application
  } catch (e: unknown) {
    manualRetryAvailable.value = true
    manualError.value = `${getErrMessage(e, '新增投递记录失败')}（已保留你填写的内容，点击「重试保存」可直接再次提交）`
    manualSaving.value = false
    return
  }
  manualSaving.value = false
  manualRetryAvailable.value = false
  manualOpen.value = false
  // 先把服务端返回的实体插到列表最前：立刻可见，随后用静默模式刷新统计/漏斗/列表
  if (created && created.id != null) {
    items.value = [created, ...items.value.filter((x) => x.id !== created!.id)]
  }
  await load(true)
  if (manualFromNotice.value && created?.id) {
    noticeTargetId.value = created.id
    noticeForm.company = created.companyName
    noticeForm.title = created.title
    ElMessage.success('已创建投递记录，请确认写入')
  } else {
    ElMessage.success('已新增投递记录')
  }
}

/** 纯本地识别：调用期间 Network 面板不应出现任何 XHR */
function fillNoticeExample() {
  noticeText.value = '【字节跳动】感谢您的投递，您应聘的「Java 后端工程师」岗位已进入面试环节，面试时间 2026-12-30 14:00，地点：北京海淀（线上腾讯会议同步进行）'
  noticeInputError.value = ''
  runNoticeParse()
}

function runNoticeParse() {
  if (!noticeText.value.trim()) {
    noticeResult.value = null
    noticeInputError.value = '请先粘贴邮件或站内信原文，或点击「一键填入示例」'
    ElMessage.warning(noticeInputError.value)
    return
  }
  noticeInputError.value = ''
  const r = parseNotice(noticeText.value)
  noticeResult.value = r
  noticeExistingEvent.value = false
  noticeForm.company = r.company ?? ''
  noticeForm.title = r.title ?? ''
  noticeForm.stage = r.stage ?? ''
  noticeForm.interviewAt = r.interviewAt ?? ''
  if (!hasAnyField(r)) {
    ElMessage.info('未识别到可用信息，请手动补充或改用「从表格导入」')
  }
}

/** ISO 秒级（后端 LocalDateTime.parse 需要 `YYYY-MM-DDTHH:mm:ss`） */
function toIsoSeconds(dtLocal: string): string {
  return dtLocal.length === 16 ? `${dtLocal}:00` : dtLocal
}

/**
 * 写入面试日历。
 *
 * <p>去重由**后端**负责（`InterviewEventService.create`：同标题 + 同时刻 → 409）。
 * 唯一能避免竞态的地方就是写库前的那一次判定，因此前端不再自己「先 GET 列表再本地比对」——
 * 那种写法有竞态窗口，且两处创建入口（本文件与日历页）要各维护一份判定（同一口径散落多处）。
 * 这里只消费结果：**409 = 已存在**，明确提示而非静默去重、也不当失败报错。
 */
async function pushCalendarEvent(targetId: number) {
  const app = items.value.find((a) => a.id === targetId)
  const company = app?.companyName || noticeForm.company || '面试'
  const role = app?.title || noticeForm.title || '面试'
  const title = `${company} · ${role} · 面试`
  const at = toIsoSeconds(noticeForm.interviewAt)
  try {
    // v1.61.0：带上 applicationId 建立「投递 ↔ 面试」关联。
    // 用户此刻正是在「把这条通知挂到某条投递记录上」，关联是已知事实而非猜测
    // → 时序视图因此能算出「投出后几天面的」，无需任何启发式匹配。
    await api.post('/api/calendar/event', {
      title, interviewAt: at, note: '来自投递通知识别', applicationId: targetId,
    })
    ElMessage.success('已加入面试日历')
  } catch (e: unknown) {
    if (isConflictError(e)) {
      noticeExistingEvent.value = true
      ElMessage.warning('日历中已存在「同标题 + 同时刻」的日程，未重复创建')
      return
    }
    throw e
  }
}

async function confirmNotice() {
  const targetId = noticeTargetId.value
  if (targetId == null) return ElMessage.warning('请选择这条通知对应的投递记录')
  if (!noticeForm.stage) return ElMessage.warning('未识别到投递阶段，无法更新状态')
  noticePushing.value = true
  try {
    // C2：两步写入必须分开报错。此前两步共用一个 catch，状态已改成功、
    // 只是日历写失败时也提示「写入失败」，用户会重试——而状态其实早就落库了。
    try {
      await api.post(`/api/application/${targetId}/status`, { status: noticeForm.stage })
    } catch (e: unknown) {
      ElMessage.error(getErrMessage(e, '更新投递状态失败'))
      return
    }
    ElMessage.success(`已更新为「${statusLabel(noticeForm.stage)}」`)
    if (noticeForm.interviewAt) {
      try {
        await pushCalendarEvent(targetId)
      } catch (e: unknown) {
        ElMessage.error(`投递状态已更新，但面试日历未写入：${getErrMessage(e, '日历写入失败')}`)
      }
    }
    noticeOpen.value = false
    await load()
  } finally {
    noticePushing.value = false
  }
}

// ───────────────────────── 表格导入（F） ─────────────────────────

interface ImportPlanRow {
  index: number
  action: 'ADD' | 'MERGE' | 'SKIP' | 'ERROR'
  reason: string
  /** 非致命提示（如状态值无法识别已按「待投递」导入） */
  warning?: string
  normalized: ImportRow
}
interface ImportResult {
  source: string
  dryRun: boolean
  canApply: boolean
  /** warnings：非致命提示条数（v1.106.1），与 errors（致命、阻止导入）分开 */
  summary: { added: number; merged: number; skipped: number; errors: number; warnings?: number }
  rows: ImportPlanRow[]
  fatalErrors: Array<{ index: number; message: string }>
  applied?: boolean
  message?: string
}

const importOpen = ref(false)
// Esc 关闭（问题4）：表格导入流程较长，直接关闭由 @click.self 的既有行为兜底，Esc 同步生效
useEscClose(importOpen, () => { importOpen.value = false })
const importFileName = ref('')
const importKind = ref<SpreadsheetKind>('unknown')
const importTable = ref<ParsedTable | null>(null)
const importMapping = reactive<ColumnMapping>({})
const importPreviewRows = ref<ImportRow[]>([])
const importTruncated = ref(false)
const importParsing = ref(false)
const importPreviewing = ref(false)
const importApplying = ref(false)
const importDry = ref<ImportResult | null>(null)
const importError = ref('')

function resetImportMapping() {
  for (const k of Object.keys(importMapping)) delete (importMapping as Record<string, unknown>)[k]
}

const importSpecOpen = ref(false)

// v2.2.6（体验审计 P2）：弹窗互斥——此前依次打开「粘贴通知识别」「新增投递」「从表格导入」
// 会层层堆叠（实测快照中 4 个可见弹窗层），ESC/遮罩只关一层，用户被卡在多层遮罩里。
// 现在单实例互斥：打开任何一个，自动关闭其余三个（投递助手以 kitTarget 是否置空为准）。
watch([noticeOpen, manualOpen, importOpen, kitTarget], () => {
  if (noticeOpen.value) {
    manualOpen.value = false
    importOpen.value = false
    kitTarget.value = null
  }
  if (manualOpen.value) {
    noticeOpen.value = false
    importOpen.value = false
    kitTarget.value = null
  }
  if (importOpen.value) {
    noticeOpen.value = false
    manualOpen.value = false
    kitTarget.value = null
  }
  if (kitTarget.value) {
    noticeOpen.value = false
    manualOpen.value = false
    importOpen.value = false
  }
})

function downloadCsvTemplate() {
  const header = ['公司名称', '岗位名称', '工作地点', '薪资', '截止日期', '投递链接', '当前状态', '备注']
  const sample = [
    ['示例科技', 'Java 后端工程师', '深圳', '20-30K·14薪', '2026-12-31', 'https://example.com/careers/123', '已投递', '内推 / 官网投递'],
    ['示例银行', '数据分析师', '上海', '面议', '2027-01-15', '', '待投递', '校招提前批'],
  ]
  const csv = toCsv([header, ...sample])
  const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv;charset=utf-8;' }))
  const link = document.createElement('a')
  link.href = url
  link.download = '投递记录导入模板.csv'
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  URL.revokeObjectURL(url)
  ElMessage.success('模板已下载：替换示例数据后选择该文件导入即可')
}

function openImport() {
  importOpen.value = true
  importFileName.value = ''
  importKind.value = 'unknown'
  importTable.value = null
  importPreviewRows.value = []
  importTruncated.value = false
  importDry.value = null
  importError.value = ''
  resetImportMapping()
}

function applyMapping(mapping: ColumnMapping) {
  resetImportMapping()
  Object.assign(importMapping, mapping)
  rebuildImportPreview()
}

function rebuildImportPreview() {
  const table = importTable.value
  if (!table) {
    importPreviewRows.value = []
    return
  }
  const { rows, truncated } = buildImportRows(table, importMapping)
  importPreviewRows.value = rows
  importTruncated.value = truncated
  importDry.value = null
}

function onMappingChange(field: ImportField, ev: Event) {
  const raw = (ev.target as HTMLSelectElement).value
  if (raw === '') delete (importMapping as Record<string, unknown>)[field]
  else importMapping[field] = Number(raw)
  rebuildImportPreview()
}

async function onImportFile(ev: Event) {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  importFileName.value = file.name
  importKind.value = fileKind(file.name)
  importError.value = ''
  importDry.value = null
  importTable.value = null
  importPreviewRows.value = []
  importParsing.value = true
  try {
    let table: ParsedTable
    if (importKind.value === 'xls') {
      // v2.2.7（体验审计 M02）：旧版 .xls 用 SheetJS 原生解析（BIFF 全系），不再要求另存为 CSV；
      // 仍失败（文件损坏/加密）时才给出转存引导
      try {
        table = detectTable(await parseXlsRows(file))
      } catch {
        importError.value = XLS_SAVE_AS_CSV_HINT
        return
      }
    } else if (importKind.value === 'xlsx') {
      try {
        table = detectTable(await parseXlsxRows(file))
      } catch {
        importError.value = XLSX_READ_ERROR_HINT
        return
      }
    } else if (importKind.value === 'csv' || importKind.value === 'tsv') {
      table = parseTextTable(await file.text(), file.name)
    } else {
      importError.value = '仅支持 .xlsx / .xls / .csv / .tsv 文件'
      return
    }
    if (!table.rows.length) {
      importError.value = '文件没有可导入的内容'
      return
    }
    importTable.value = table
    applyMapping(autoMapColumns(table.headers))
  } catch (e: unknown) {
    importError.value = getErrMessage(e, '文件解析失败')
  } finally {
    importParsing.value = false
    input.value = ''
  }
}

async function runImportDryRun() {
  if (!importPreviewRows.value.length) return ElMessage.warning('没有可导入的行')
  if (importMapping.companyName === undefined || importMapping.title === undefined) {
    return ElMessage.warning('请先映射「公司名称」与「岗位名称」两列')
  }
  importPreviewing.value = true
  importError.value = ''
  try {
    const res = (await api.post('/api/application/import', {
      source: sourceLabel(importKind.value),
      rows: importPreviewRows.value,
      dryRun: true,
    })) as unknown as ImportResult
    importDry.value = res
    if (!res?.canApply) ElMessage.warning('存在致命错误行，无法导入，请修正后重试')
  } catch (e: unknown) {
    importError.value = getErrMessage(e, '预览失败')
  } finally {
    importPreviewing.value = false
  }
}

async function applyImport() {
  const dry = importDry.value
  if (!dry || !dry.canApply) return
  importApplying.value = true
  try {
    const res = (await api.post('/api/application/import', {
      source: sourceLabel(importKind.value),
      rows: importPreviewRows.value,
      dryRun: false,
    })) as unknown as ImportResult
    if (res?.applied) {
      const s = res.summary || { added: 0, merged: 0, skipped: 0, errors: 0 }
      ElMessage.success(`导入完成：新增 ${s.added}，合并 ${s.merged}，跳过 ${s.skipped}`)
      importOpen.value = false
      await load()
    } else {
      ElMessage.error(res?.message || '导入未完成')
    }
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '导入失败'))
  } finally {
    importApplying.value = false
  }
}

function actionLabel(action: string): string {
  switch (action) {
    case 'ADD': return '新增'
    case 'MERGE': return '合并'
    case 'SKIP': return '跳过'
    case 'ERROR': return '警告'
    default: return action || EMPTY
  }
}

function actionVariant(action: string) {
  switch (action) {
    case 'ADD': return 'success'
    case 'MERGE': return 'info'
    case 'SKIP': return 'info'
    case 'ERROR': return 'danger'
    default: return 'info'
  }
}
</script>

<style scoped>
.app-page { max-width: 1080px; margin: 0 auto; min-width: 0; }
.app-page .card { min-width: 0; }
.table-foot-note { margin: 8px 0 0; font-size: 12px; color: var(--c-text-tertiary); line-height: 1.6; }
.notice-err { margin: 8px 0 0; font-size: 13px; color: var(--c-danger); line-height: 1.5; }
.notice-example { margin: 8px 0; font-size: 12px; color: var(--c-text-secondary); line-height: 1.7; }
.notice-example summary { cursor: pointer; color: var(--brand-primary); font-weight: 600; }
.notice-example ul { margin: 6px 0; padding-left: 18px; }
.import-guide { margin: 10px 0; padding: 10px 12px; border: 1px solid var(--c-border); border-radius: var(--radius-md); background: var(--c-bg-alt); }
.import-guide-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.import-spec-body { margin-top: 8px; font-size: 12px; color: var(--c-text-secondary); line-height: 1.7; }
.import-spec-body p { margin: 4px 0; }
.card { background: var(--c-surface); border: 1px solid var(--c-border-light); border-radius: var(--radius-lg); box-shadow: var(--shadow-sm); padding: 18px 20px; margin-bottom: 16px; }

.stats { display: grid; grid-template-columns: repeat(auto-fit, minmax(104px, 1fr)); gap: 10px; margin-bottom: 16px; }
.stat-card { background: var(--c-surface); border: 1px solid var(--c-border-light); border-radius: var(--radius-md); box-shadow: var(--shadow-sm); padding: 14px 12px; text-align: center; }
.stat-num { font-family: var(--font-mono); font-size: 24px; font-weight: 700; color: var(--brand-primary); line-height: 1.2; }
.stat-label { font-size: 12px; color: var(--c-text-tertiary); margin-top: 4px; }

.funnel { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; font-size: 13px; color: var(--c-text-secondary); }
.funnel-item b { color: var(--c-text); font-size: 15px; }
.funnel-item.accent b { color: var(--c-accent); }
.funnel-arrow { color: var(--c-text-quaternary); }

.followup { margin-top: 14px; padding-top: 14px; border-top: 1px dashed var(--c-border); }
.followup-title { display: inline-flex; align-items: center; gap: 6px; font-size: 13px; font-weight: 600; color: var(--c-warning); margin-bottom: 8px; }
.followup-row { display: flex; flex-direction: column; gap: 4px; padding: 8px 0; font-size: 13px; border-top: 1px solid var(--c-border-light); }
.followup-row:first-of-type { border-top: none; padding-top: 2px; }
.fu-head { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.fu-title { font-weight: 500; color: var(--c-text); }
.fu-company { color: var(--c-text-tertiary); }
.fu-advice { display: flex; align-items: baseline; gap: 6px; flex-wrap: wrap; font-size: 13px; color: var(--c-text-secondary); }
.fu-advice.is-high { color: var(--c-warning); }
.fu-reason { flex: none; }
.fu-arrow { color: var(--c-text-quaternary); }
.fu-action { font-weight: 500; }
.fu-actions { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.fu-copy { padding: 3px 10px; font-family: var(--font-sans); font-size: 12px; color: var(--brand-primary); background: transparent; border: 1px solid var(--brand-primary); border-radius: var(--radius-full); cursor: pointer; transition: background-color var(--transition-fast), color var(--transition-fast); }
.fu-copy:hover { background: var(--brand-primary); color: var(--c-on-primary); }

/* 渠道效果表：窄屏用容器内横向滚动，避免整页横向溢出 */
.channel-head { display: flex; align-items: baseline; gap: 10px; flex-wrap: wrap; margin-bottom: 12px; }
.channel-title { font-size: 15px; font-weight: 600; color: var(--c-text); margin: 0; }
.channel-hint { font-size: 12px; color: var(--c-text-tertiary); }
.channel-scroll { overflow-x: auto; max-width: 100%; min-width: 0; -webkit-overflow-scrolling: touch; }
.channel-table { width: 100%; min-width: 460px; border-collapse: collapse; font-size: 13px; }
.channel-table th, .channel-table td { white-space: nowrap; }
.channel-table th {
  text-align: right; font-weight: 500; font-size: 12px; color: var(--c-text-tertiary);
  padding: 6px 10px; border-bottom: 1px solid var(--c-border-light); white-space: nowrap;
}
.channel-table th:first-child, .channel-table td:first-child { text-align: left; }
.channel-table td {
  text-align: right; padding: 8px 10px; color: var(--c-text-secondary);
  border-bottom: 1px solid var(--c-border-light); font-family: var(--font-mono);
}
.channel-table tr:last-child td { border-bottom: none; }
.channel-table .ch-name { font-family: inherit; color: var(--c-text); font-weight: 500; }
.channel-table .ch-na { color: var(--c-text-quaternary); }

/* ── 投递 → 面试时序（v1.61.0） ── */
.tl-summary { font-size: 13px; color: var(--c-text-secondary); line-height: 1.7; margin: 0 0 8px; }
.tl-legend { display: flex; gap: 6px; flex-wrap: wrap; font-size: 12px; color: var(--c-text-tertiary); margin-bottom: 14px; }
.tl-unlinked { color: var(--c-warning); }

/* 状态滞后提示（v1.65.0）：用琥珀色 —— 语义是「需要注意」而非「出错了」，
 * 用危险色会让人以为数据坏了。整块走语义令牌，暗色下自动跟随。 */
.tl-lagging {
  margin-bottom: 16px;
  padding: 12px 14px;
  border-radius: var(--radius-md);
  background: var(--c-warning-light);
  border: 1px solid var(--c-warning-border);
}
.tl-lagging-head { margin: 0 0 10px; font-size: 13px; line-height: 1.6; color: var(--c-text-secondary); }
.tl-lagging-list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 8px; }
.tl-lagging-item { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.tl-lagging-text { font-size: 13px; line-height: 1.6; color: var(--c-text); }

.tl-list { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 0; }
.tl-node { display: flex; gap: 12px; position: relative; padding-bottom: 14px; }
.tl-node:last-child { padding-bottom: 0; }
.tl-node:last-child .tl-rail::after { display: none; }
.tl-rail { position: relative; flex-shrink: 0; width: 10px; display: flex; justify-content: center; }
.tl-rail::before {
  content: ''; width: 10px; height: 10px; border-radius: 50%;
  margin-top: 5px; z-index: 1; flex-shrink: 0;
}
.tl-rail::after {
  content: ''; position: absolute; top: 15px; bottom: -14px; width: 2px;
  background: var(--c-border-light);
}
/* 用形状 + 颜色双重区分：投递=实心方绿，面试=实心圆琥珀。
   只靠颜色区分对色觉障碍用户不可用。 */
.tl-rail-applied::before { background: var(--c-success); border-radius: var(--radius-xs); }
.tl-rail-interview::before { background: var(--c-warning); }
.tl-rail-status::before { background: var(--c-info); }

.tl-body { flex: 1; min-width: 0; }
.tl-head { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.tl-at { font-size: 13px; color: var(--c-text); font-weight: 600; }
.tl-stage, .tl-event-status { font-size: 12px; color: var(--c-text-tertiary); }
.tl-title { font-family: var(--font-title); font-size: 14px; font-weight: 600; color: var(--c-text); margin-top: 4px; }
.tl-meta { display: flex; gap: 8px; flex-wrap: wrap; font-size: 12px; color: var(--c-text-tertiary); margin-top: 4px; }
.tl-gap b { color: var(--brand-primary); font-family: var(--font-mono); }
.tl-nolink { color: var(--c-text-quaternary); }
.tl-link { color: var(--brand-primary); text-decoration: none; font-size: 12px; }
.tl-link:hover { text-decoration: underline; }
.tl-note { font-size: 12px; color: var(--c-text-secondary); margin-top: 4px; white-space: pre-wrap; }
.fu-status { font-size: 12px; color: var(--c-warning); background: var(--c-warning-light); border-radius: var(--radius-sm); padding: 1px 6px; }
.fu-link { color: var(--brand-primary); text-decoration: none; font-size: 12px; }
.fu-link:hover { text-decoration: underline; }

.list { display: flex; flex-direction: column; gap: 12px; }
.app-card { background: var(--c-surface); border: 1px solid var(--c-border-light); border-radius: var(--radius-lg); box-shadow: var(--shadow-sm); padding: 16px 18px; }
.app-title-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 6px; }
.app-title { font-family: var(--font-title); font-size: 16px; font-weight: 600; color: var(--c-text); }
.app-meta { display: flex; gap: 14px; flex-wrap: wrap; font-size: 13px; color: var(--c-text-tertiary); }
.app-note { margin-top: 8px; font-size: 13px; color: var(--c-text-secondary); line-height: 1.6; }
.app-note.is-expired { color: var(--c-warning); }
.app-actions { display: flex; gap: 8px; flex-wrap: wrap; align-items: center; margin-top: 12px; padding-top: 12px; border-top: 1px solid var(--c-border-light); }

.mini-btn { padding: 6px 12px; font-size: 13px; border: 1px solid var(--c-border-strong); background: var(--c-surface); color: var(--c-text-secondary); border-radius: var(--radius-md); cursor: pointer; text-decoration: none; transition: color var(--transition-fast), border-color var(--transition-fast), background-color var(--transition-fast); }
.mini-btn:hover:not(:disabled) { border-color: var(--brand-primary); color: var(--brand-primary); }
.mini-btn:disabled { opacity: 0.5; cursor: not-allowed; }
.mini-btn.primary { background: var(--brand-primary); border-color: var(--brand-primary); color: var(--c-on-primary); }
.mini-btn.primary:hover:not(:disabled) { background: var(--brand-primary-hover); color: var(--c-on-primary); }
.mini-btn.danger:hover:not(:disabled) { border-color: var(--c-danger); color: var(--c-danger); }
.mini-select { padding: 6px 8px; font-size: 13px; border: 1px solid var(--c-border-strong); border-radius: var(--radius-md); background: var(--c-surface); color: var(--c-text-secondary); cursor: pointer; }

/* ── 触控目标 ≥48px（v1.63.2 立规 / v1.76.0 抬档）──
 * 移动端 `.mini-btn` / `.mini-select` 只有 ~29px 高，手指容易点错。
 * 与 CalendarView 同理：放大实际尺寸而非伪元素扩热区（这些控件在卡片操作行里是相邻的）。 */
@media (max-width: 768px) {
  .mini-btn,
  .mini-select { min-height: 48px; padding: 12px 16px; }
  /* N4：「复制跟进消息」同为窄屏下的关键操作，一并抬到 48px */
  .fu-copy { min-height: 48px; padding: 12px 16px; }
}

.tailored-hint { margin-top: 10px; font-size: 12px; color: var(--c-text-tertiary); }
.link-btn { background: transparent; border: none; color: var(--brand-primary); font-size: 12px; cursor: pointer; padding: 0; }
.link-btn:hover { text-decoration: underline; }

.empty-state { text-align: center; padding: 64px 24px; background: var(--c-surface); border: 1px solid var(--c-border-light); border-radius: var(--radius-lg); box-shadow: var(--shadow-sm); }
.empty-title { font-size: 18px; font-weight: 600; color: var(--c-text); margin-bottom: 6px; }
.empty-desc { font-size: 14px; color: var(--c-text-tertiary); margin-bottom: 24px; }

.skeleton { background: linear-gradient(90deg, var(--c-bg-alt) 25%, var(--c-border-light) 37%, var(--c-bg-alt) 63%); background-size: 400% 100%; animation: skeleton-loading 1.4s ease infinite; border-radius: var(--radius-sm); }
.skeleton-line { height: 14px; margin-bottom: 8px; }
.skeleton-line.w-60 { width: 60%; }
.skeleton-line.w-40 { width: 40%; }
@keyframes skeleton-loading { 0% { background-position: 100% 50%; } 100% { background-position: 0 50%; } }

.modal-mask { position: fixed; inset: 0; background: rgba(28, 25, 23, 0.45); display: flex; align-items: center; justify-content: center; padding: 24px; z-index: 2000; }
.modal { background: var(--c-surface); border-radius: var(--radius-lg); box-shadow: var(--shadow-lg); width: 100%; max-width: 680px; max-height: 86vh; overflow-y: auto; padding: 20px 22px; }
.modal-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 6px; }
.modal-title { font-family: var(--font-title); font-size: 17px; font-weight: 700; color: var(--c-text); }
.modal-close { display: inline-flex; align-items: center; justify-content: center; background: transparent; border: none; color: var(--c-text-tertiary); cursor: pointer; }
.modal-sub { font-size: 13px; color: var(--c-text-tertiary); line-height: 1.6; margin-bottom: 12px; }
.modal-actions { display: flex; justify-content: flex-end; gap: 10px; margin-top: 14px; }

.input { width: 100%; padding: 9px 12px; font-size: 14px; color: var(--c-text); background: var(--c-bg); border: 1px solid var(--c-border-light); border-radius: var(--radius-md); box-sizing: border-box; margin-bottom: 10px; }
.input:focus { outline: none; border-color: var(--brand-primary); }
.input.ta { resize: vertical; min-height: 72px; font-family: inherit; line-height: 1.7; }

.label { font-size: 12px; font-weight: 600; color: var(--c-text-tertiary); margin-bottom: 8px; }
.mini-block { margin-bottom: 16px; }
.tags { display: flex; flex-wrap: wrap; gap: 6px; }
.plain-list { margin: 0; padding-left: 20px; font-size: 13px; line-height: 1.8; color: var(--c-text-secondary); }
.bullet { border-left: 3px solid var(--brand-primary-200); padding: 6px 0 6px 10px; margin-bottom: 10px; font-size: 13px; line-height: 1.7; }
.bullet-orig { color: var(--c-text-tertiary); text-decoration: line-through; }
.bullet-new { color: var(--c-text); font-weight: 500; }
.bullet-reason { color: var(--c-accent); font-size: 12px; margin-top: 4px; }
.summary-box { background: var(--brand-primary-light); border-radius: var(--radius-md); padding: 12px 14px; font-size: 13px; line-height: 1.8; color: var(--c-text-secondary); }

/* ── 一键投递助手（v1.67.0） ── */
/* 合规提示常驻在弹窗顶部，不提供关闭：这句话必须被看到 */
.compliance-box {
  margin-bottom: 14px;
  padding: 10px 12px;
  border: 1px solid var(--c-info-border);
  border-radius: var(--radius-md);
  background: var(--c-info-light);
  font-size: 12px;
  line-height: 1.7;
  color: var(--c-text-secondary);
}

.kit-job { display: flex; flex-direction: column; gap: 4px; }
.kit-job-title { font-size: 15px; font-weight: 700; color: var(--c-text); }
.kit-job-meta { font-size: 12px; color: var(--c-text-tertiary); }

.checklist { margin: 0; padding: 0; list-style: none; display: flex; flex-direction: column; gap: 8px; }
.checklist li {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  gap: 6px 8px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--c-text-secondary);
}
.checklist li svg { flex-shrink: 0; margin-top: 3px; color: var(--c-success); }
.checklist li.is-warn svg { color: var(--c-warning); }
.check-label { flex-shrink: 0; }
.check-hint { flex-basis: 100%; padding-left: 22px; font-size: 12px; color: var(--c-text-tertiary); }
.check-go {
  margin-left: auto;
  padding: 2px 8px;
  font-size: 12px;
  font-weight: 600;
  font-family: var(--font-sans);
  color: var(--brand-primary);
  background: transparent;
  border: 1px solid var(--brand-primary);
  border-radius: var(--radius-sm);
  cursor: pointer;
  white-space: nowrap;
}
.check-go:hover { background: var(--brand-primary-50); }
.tl-legend-note { margin: 6px 0 0; font-size: 12px; color: var(--c-text-tertiary); line-height: 1.7; }

.greeting-box {
  margin-bottom: 10px;
  padding: 12px 14px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: var(--c-bg-alt);
  font-size: 13px;
  line-height: 1.8;
  color: var(--c-text);
  white-space: pre-wrap;
}

.no-url-hint { font-size: 12px; color: var(--c-text-tertiary); }
.modal-sub.is-error { color: var(--c-danger); }

/* ── 页面操作区（E/F 入口） ── */
.page-actions { display: flex; gap: 10px; flex-wrap: wrap; margin-top: 14px; }

/* ── 粘贴识别弹窗（E） ── */
.notice-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(200px, 1fr)); gap: 10px; }
.notice-grid label { display: flex; flex-direction: column; gap: 4px; font-size: 12px; color: var(--c-text-secondary); }
.notice-grid .input { margin-bottom: 0; }
/* 必填标记：不让用户提交后才发现缺字段 */
.notice-grid .req { color: var(--c-danger); }
.notice-matched { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 10px; }
.notice-unrecognized {
  background: var(--c-warning-light);
  border: 1px solid var(--c-warning);
  color: var(--c-warning);
  border-radius: var(--radius-md);
  padding: 10px 12px;
  font-size: 13px;
  line-height: 1.6;
  margin-bottom: 12px;
}
.notice-exists {
  background: var(--c-info-light);
  border: 1px solid var(--c-info);
  color: var(--c-info);
  border-radius: var(--radius-md);
  padding: 10px 12px;
  font-size: 13px;
  line-height: 1.6;
  margin-bottom: 12px;
}
.field-hint { font-size: 12px; color: var(--c-text-tertiary); margin-top: 6px; line-height: 1.6; }

/* ── 表格导入弹窗（F） ── */
.modal-wide { max-width: 860px; }
.map-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 10px; }
.map-item { display: flex; flex-direction: column; gap: 4px; }
.map-name { font-size: 12px; color: var(--c-text-secondary); }
.map-item .input { margin-bottom: 0; }
.req { color: var(--c-danger); margin-left: 2px; }
.preview-counts { display: flex; flex-wrap: wrap; gap: 14px; font-size: 13px; font-weight: 600; margin-bottom: 10px; }
.pc-add { color: var(--c-success); }
.pc-merge { color: var(--c-info); }
.pc-skip { color: var(--c-text-tertiary); }
.pc-warn { color: var(--c-danger); }
.pc-hint { color: var(--c-warning); }
.plan-table { border: 1px solid var(--c-border-light); border-radius: var(--radius-md); max-height: 280px; overflow-y: auto; }
.plan-row { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; padding: 7px 12px; border-bottom: 1px solid var(--c-border-light); font-size: 13px; }
.plan-row:last-child { border-bottom: none; }
.plan-name { color: var(--c-text); font-weight: 500; }
.plan-reason { color: var(--c-text-tertiary); font-size: 12px; margin-left: auto; text-align: right; }
/* 非致命提示单独占一行，避免被右侧的 reason 挤成半截文本 */
.plan-warning { flex-basis: 100%; font-size: 12px; color: var(--c-warning); line-height: 1.6; }
</style>
