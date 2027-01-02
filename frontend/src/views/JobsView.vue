<template>
  <div class="jobs-page">
    <WorkspaceLead chapter="岗位探索" title="招聘广场" scene="compass"
      summary="按企业、岗位或技能搜索，收藏感兴趣的机会。" />

    <!-- 招聘类型筛选行（v1.64.1 由 .tab-switch 改名为 .filter-chips）
         ⚠️ 它与 ResumeView 的 `.tab-switch` 是**两种不同语义的组件**，不该长得一样：
         这里是「带计数的筛选行」（推荐/收藏…每个都显示条数），
         那里是「模式切换」（上传/导入/粘贴，互斥且无计数）。
         此前两者共用同一个类名却各写一套样式，看代码像是「同一个组件被写歪了」——
         实际是命名掩盖了语义差异。 -->
    <div class="filter-chips">
      <button
        v-for="t in recruitTabs"
        :key="t.value"
        :aria-pressed="recruitType === t.value"
        :class="{ active: recruitType === t.value }"
        @click="switchTab(t.value)"
      >
        {{ t.label }}
        <span v-if="tabCount(t.value) && !(recruitType === 'OVERSEAS' && t.value !== 'OVERSEAS' && t.value !== 'FAVORITE')" class="tab-count">{{ tabCount(t.value) }}</span>
      </button>
      <!-- P3-03 / C-09（v2.2.0）：海外视图下国内招聘类型计数口径不适用，明确说明而非只剩「社招 2228」误导 -->
      <p v-if="recruitType === 'OVERSEAS'" class="overseas-type-note" role="note">
        口径说明：海外岗位来自海外数据源（含远程全职、实习、兼职等），未按国内「秋招/社招/实习」维度拆分计数，故此处不显示国内类型角标；可点击上方国内标签切回对应分类。
      </p>
    </div>

    <!-- 收藏岗位截止提醒横幅（v1.23.3：收藏岗位 7 天内截止时站内提醒） -->
    <div v-if="remindJobs.length && !favoriteMode" class="ddl-banner" role="status">
      <span class="ddl-banner-icon" aria-hidden="true">
        <svg width="16" height="16" viewBox="0 0 24 24" fill="none">
          <path d="M12 8v4l3 3 M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0z"
            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
      </span>
      <span class="ddl-banner-text">
        {{ remindJobs.length }} 个收藏岗位将于 {{ remindJobs[0].daysLeft === 0 ? '今天' : `${remindJobs[0].daysLeft} 天内` }}截止
        <template v-if="remindJobs.length > 1">（最近：{{ remindJobs[0].title }} · {{ remindJobs[0].companyName }}）</template>
        <template v-else>（{{ remindJobs[0].title }} · {{ remindJobs[0].companyName }}）</template>
      </span>
      <button class="ddl-banner-action" @click="switchTab('FAVORITE')">查看收藏</button>
    </div>

    <!-- 筛选栏（收藏模式无筛选与分页） -->
    <div v-if="!favoriteMode" class="filter-card">
      <div class="filter-row primary-filter-row">
        <input
          v-model="keyword"
          name="keyword"
          aria-label="搜索岗位、企业或标签"
          class="filter-input search"
          placeholder="搜索岗位 / 企业 / 标签..."
          @keyup.enter="applyFilters"
        />
        <!-- P1-12：此前清空搜索只能手动删字再点搜索 -->
        <button v-if="keyword" type="button" class="search-clear" @click="clearKeyword">清除</button>
        <BaseButton variant="gradient" :loading="loading" :disabled="loading || !isOnline" :title="!isOnline ? '当前处于离线状态，恢复网络后可搜索' : ''" @click="applyFilters">
          {{ !isOnline ? '离线不可搜索' : '搜索' }}
        </BaseButton>
        <button
          type="button"
          class="adv-filter-toggle"
          :class="{ open: advFilterOpen, active: activeAdvFilterCount > 0 }"
          :aria-expanded="advFilterOpen"
          @click="advFilterOpen = !advFilterOpen"
        >
          <span>{{ advFilterOpen ? '收起筛选' : '高级筛选' }}</span>
          <span v-if="activeAdvFilterCount > 0" class="adv-count">{{ activeAdvFilterCount }}</span>
        </button>
        <BaseButton variant="ghost" :disabled="!isOnline" title="匹配推荐需要联网调用 AI" @click="toggleMatchPanel">
          {{ matchOpen ? '收起匹配' : '简历匹配推荐' }}
        </BaseButton>
        <span class="update-hint" v-if="meta.lastUpdatedAt">
          更新于 {{ formatTime(meta.lastUpdatedAt) }}
        </span>
        <button class="refresh-btn" :disabled="refreshing || !isOnline" :title="!isOnline ? '当前离线，恢复网络后可刷新' : ''" @click="refreshData">
          {{ refreshing ? `刷新中 ${refreshElapsedLabel}` : '刷新数据' }}
        </button>
      </div>

      <div v-if="advFilterOpen" class="adv-filter-panel">
        <p class="adv-filter-tip">下方条件为待应用的草稿：调整下拉或城市后需点击「应用筛选」或上方「搜索」才会生效；「隐藏已截止」为勾选即生效。</p>
        <div class="filter-row">
          <select v-model="draftIndustry" class="filter-input" aria-label="行业筛选">
            <option value="">全部行业</option>
            <option v-for="i in meta.industries" :key="i" :value="i">{{ i }}</option>
          </select>
          <select v-model="draftJobType" class="filter-input" aria-label="职位类型筛选">
            <option value="">全部职位类型</option>
            <option v-for="t in meta.jobTypes" :key="t" :value="t">{{ t }}</option>
          </select>
          <!-- v1.39.0：这里也必须用 visibleSources。 -->
          <select v-model="draftSource" class="filter-input" aria-label="数据来源筛选">
            <option value="">全部来源</option>
            <option v-for="s in visibleSources" :key="s" :value="s">{{ s }}</option>
          </select>
          <select v-model="draftDegree" class="filter-input" aria-label="学历筛选">
            <option value="">学历不限</option>
            <option v-for="d in meta.degrees" :key="d" :value="d">{{ d }}</option>
          </select>
          <select v-model="draftExperience" class="filter-input" aria-label="经验筛选">
            <option value="">经验不限</option>
            <option v-for="e in meta.experiences" :key="e" :value="e">{{ e }}</option>
          </select>
          <input
            v-model="draftLocation"
            name="location"
            class="filter-input"
            placeholder="工作地点（如：深圳 / 杭州 / 北京）"
            @keyup.enter="applyFilters"
          />
          <label class="hide-expired-toggle" :title="hideExpired ? '已隐藏已截止岗位，取消勾选可查看' : '当前显示全部岗位（含已截止）'">
            <input type="checkbox" v-model="hideExpired" @change="toggleHideExpired" />
            <span>隐藏已截止</span>
          </label>
        </div>

        <!-- 数据来源快捷筛选（v1.37.0） -->
        <div v-if="meta.sources.length" class="filter-row source-row">
          <span class="source-label">数据来源</span>
          <button
            class="source-chip"
            :class="{ active: !source }"
            @click="pickSource('')"
          >全部</button>
          <button
            v-for="s in visibleSources"
            :key="s"
            class="source-chip"
            :class="{ active: source === s, overseas: isOverseasSource(s) }"
            :title="isOverseasSource(s) ? '海外 / 远程岗位数据源' : '国内岗位数据源'"
            @click="pickSource(s)"
          >{{ shortSource(s) }}</button>
        </div>
      </div>

      <div v-if="advFilterOpen" class="adv-apply-bar">
        <BaseButton variant="gradient" size="sm" :disabled="loading || !isOnline" @click="applyAdvFilters">应用筛选</BaseButton>
        <BaseButton variant="ghost" size="sm" :disabled="loading" @click="resetAdvFilters">重置筛选</BaseButton>
        <span class="adv-apply-status" :class="{ 'is-pending': hasUnappliedAdv }" role="status">
          {{ hasUnappliedAdv ? '筛选条件已修改、尚未生效：请点击「应用筛选」或上方「搜索」' : '当前筛选条件已生效' }}
        </span>
      </div>

      <div v-if="activeAdvFilterCount > 0" class="active-filter-bar" aria-label="已生效的筛选条件">
        <span class="active-filter-label">已生效条件：</span>
        <button v-for="c in activeAdvChips" :key="c.key" type="button" class="active-filter-chip" :title="`点击移除筛选：${c.label}`" @click="removeAdvChip(c.key)">
          {{ c.label }} <span aria-hidden="true">×</span>
        </button>
        <button type="button" class="link-btn" @click="resetAdvFilters">清空高级筛选</button>
      </div>

      <!-- 分栏口径说明（v1.106.1）：此前「海外远程」大量条目的来源不可知，
           用户看到英文岗位与国内岗位混排时无法判断是不是分类错了 -->
      <p v-if="recruitType === 'OVERSEAS' && meta.overseasSources?.length" class="overseas-note">
        「海外远程」只收录海外 / 远程数据源（{{ meta.overseasSources?.join('、') }}），国内岗位不会出现在这里；
        来源清单由后端数据源适配器声明，失效源会在刷新时被下架清理。
      </p>

      <!-- 简历匹配推荐（v1.29.0） -->
      <div v-if="matchOpen" class="filter-row match-panel">
        <textarea v-model="matchResume" rows="3" class="filter-input ta"
          placeholder="粘贴简历核心内容（技能/项目/技术栈），自动为你推荐最吻合的岗位"></textarea>
        <p v-if="matchPrefillNote" class="field-hint" role="status" aria-live="polite">{{ matchPrefillNote }}</p>
        <p v-if="!isLoggedIn()" class="field-hint">
          <button type="button" class="link-btn" @click="goLogin">登录后自动带入最近简历，登录回来将恢复当前搜索与筛选条件 →</button>
        </p>
        <!-- P1-8：没有简历内容时必须告诉用户下一步，而不是静默无反应 -->
        <p v-if="!matchResume.trim() && !matchPrefilling" class="field-hint">
          在上方粘贴简历核心内容即可开始匹配；也可以先到
          <button type="button" class="link-btn" @click="router.push('/resume')">「简历分析」</button>
          完成一次分析（上传文件或粘贴文本均可），回到这里会自动带入最近一份简历。
        </p>
        <!-- v2.3.0（M09）：未登录 / 无简历时的引导闭环（明确 CTA 按钮，而不是只靠一行弱提示） -->
        <div v-if="matchGuide === 'login'" class="match-guide" role="status" data-match-guide="login">
          <p>匹配推荐需要先登录，才能读取你的简历并按岗位匹配。</p>
          <div class="match-guide-actions">
            <BaseButton variant="gradient" size="sm" @click="goLogin">去登录</BaseButton>
            <BaseButton variant="ghost" size="sm" @click="matchGuide = ''">先手动粘贴简历</BaseButton>
          </div>
        </div>
        <div v-else-if="matchGuide === 'no-resume'" class="match-guide" role="status" data-match-guide="no-resume">
          <p>你还没有可用的简历：先到「简历分析」上传或粘贴一份简历，完成后回到这里会自动带入并匹配；也可以直接在上方文本框粘贴简历核心内容立即匹配。</p>
          <div class="match-guide-actions">
            <BaseButton variant="gradient" size="sm" @click="router.push('/resume')">去上传 / 粘贴简历</BaseButton>
            <BaseButton variant="ghost" size="sm" @click="matchGuide = ''">我直接在上方粘贴</BaseButton>
          </div>
        </div>
        <div class="match-actions">
          <BaseButton variant="gradient" :loading="matching" :disabled="matching || matchPrefilling" @click="runMatch">
            {{ matchPrefilling ? '正在载入简历…' : (matching ? '匹配中...' : '开始匹配') }}
          </BaseButton>
          <BaseButton v-if="matchActive" variant="ghost" @click="exitMatch">返回列表</BaseButton>
        </div>
        <p v-if="matchError" class="match-error" role="alert">{{ matchError }}</p>
      </div>
    </div>

    <!-- 加载态：骨架屏（DESIGN.md §5 要求骨架而非转圈）——
         形状与真实岗位卡片同构，加载完成时不发生位置跳动 -->
    <div v-if="loading" class="jobs-skeleton" aria-busy="true" aria-label="正在加载岗位信息">
      <div v-for="i in 6" :key="`sk-${i}`" class="sk-card">
        <SkeletonBlock width="46%" height="17px" rounded="sm" />
        <SkeletonBlock width="26%" height="13px" rounded="sm" />
        <div class="sk-meta">
          <SkeletonBlock width="72px" height="12px" rounded="xs" />
          <SkeletonBlock width="52px" height="12px" rounded="xs" />
          <SkeletonBlock width="64px" height="12px" rounded="xs" />
        </div>
      </div>
    </div>

    <!-- 错误态（与空态区分：仅首次无历史结果时用整页错误；已有结果时保留列表 + 顶部重试条） -->
    <div v-else-if="loadError && !jobs.length" class="empty-state">
      <div class="empty-icon-wrap is-warn" aria-hidden="true">
        <svg width="22" height="22" viewBox="0 0 24 24" fill="none">
          <path d="M12 9v4 M12 17h.01 M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"
            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
      </div>
      <p>{{ !isOnline ? '当前处于离线状态，无法加载岗位数据；恢复网络后页面会自动重新加载' : '岗位数据加载失败，可能是后端正在冷启动，请稍后重试' }}</p>
      <BaseButton variant="gradient" @click="fetchJobs">重新加载</BaseButton>
    </div>

    <!-- 匹配推荐等待态（体验审计 #1）：匹配是同步 AI 接口，实测 10-30s、冷启动可达 2 分钟。
         此前等待期间列表被清空、只显示「暂无匹配」空态，用户以为功能挂了。
         现在与列表加载骨架同构展示 + AiWaitHint（已等待时长 + 停止等待），与简历分析页一致。 -->
    <div v-else-if="matching" class="jobs-skeleton" aria-busy="true" aria-label="正在匹配推荐岗位">
      <div v-for="i in 4" :key="`mk-${i}`" class="sk-card">
        <SkeletonBlock width="46%" height="17px" rounded="sm" />
        <SkeletonBlock width="26%" height="13px" rounded="sm" />
        <div class="sk-meta">
          <SkeletonBlock width="72px" height="12px" rounded="xs" />
          <SkeletonBlock width="52px" height="12px" rounded="xs" />
        </div>
      </div>
      <AiWaitHint
        :elapsed-label="matchElapsedLabel"
        :cancel-visible="matchCancelVisible"
        hint="典型 10-30s，冷启动可达 2 分钟"
        @cancel="cancelMatch"
      />
    </div>

    <!-- 空态 -->
    <div v-else-if="displayJobs.length === 0" class="empty-state">
      <div class="empty-icon-wrap" aria-hidden="true">
        <svg v-if="favoriteMode" width="22" height="22" viewBox="0 0 24 24" fill="none">
          <path d="M12 20.5s-7.5-4.6-9.3-9.2C1.3 7.6 3.6 4.5 6.9 4.5c2 0 3.6 1 5.1 2.8 1.5-1.8 3.1-2.8 5.1-2.8 3.3 0 5.6 3.1 4.2 6.8-1.8 4.6-9.3 9.2-9.3 9.2z"
            stroke="currentColor" stroke-width="2" stroke-linejoin="round"/>
        </svg>
        <svg v-else width="22" height="22" viewBox="0 0 24 24" fill="none">
          <path d="M21 21l-5.2-5.2 M11 19a8 8 0 1 1 0-16 8 8 0 0 1 0 16z"
            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
      </div>
      <template v-if="favoriteMode">
        <template v-if="!isLoggedIn()">
          <p class="empty-title">登录后查看我的收藏岗位</p>
          <p class="empty-desc">收藏岗位后，这里会集中展示岗位清单、截止日期倒计时，并在截止前通过站内通知提醒你。</p>
          <BaseButton variant="gradient" size="sm" @click="goLogin">登录后查看收藏</BaseButton>
        </template>
        <template v-else>
          <p class="empty-title">还没有收藏任何岗位</p>
          <p class="empty-desc">在岗位卡片右侧点击「心形」收藏按钮，即可把感兴趣的岗位收进这里，截止前会提醒你。</p>
        </template>
      </template>
      <p v-else>暂无匹配的岗位，试试调整筛选条件或刷新数据</p>
      <BaseButton v-if="!favoriteMode" variant="ghost" size="sm" style="margin-top: 12px;" @click="resetFilters">清空筛选条件</BaseButton>
    </div>

    <!-- 结果计数（P1-12）：搜索后分页条会因结果不足一页而隐藏，
         此前「共 N 条」也随之消失，用户无法判断搜索命中多少。
         CLS 修复：这一行改为「常驻占位」——加载中就占住高度，数据到达只换文字，
         否则计数条插入会把下方列表整体下推（线上实测 CLS 0.12）。 -->
    <div v-if="!favoriteMode && !matchActive" class="list-summary" :class="{ 'is-loading': loading }" role="status" aria-live="polite">
      <template v-if="loading">
        {{ keyword.trim() ? `正在搜索「${keyword.trim()}」…` : '正在加载岗位…' }}
      </template>
      <template v-else-if="displayJobs.length">
        共 <b>{{ total }}</b> 条
        <template v-if="appliedKeyword"> · 搜索「{{ appliedKeyword }}」</template>
        <template v-if="hideExpired"> · 已隐藏截止岗位</template>
        <template v-if="loadError"> · 上次成功结果</template>
      </template>
      <span v-else class="summary-placeholder" aria-hidden="true">&nbsp;</span>
    </div>

    <!-- 失败但保留了上次结果时：明确告知并提供一键重试（QA 缺失项：普通业务请求保留上次结果+重试） -->
    <div v-if="!loading && loadError && jobs.length && !matchActive" class="jobs-stale-bar" role="alert">
      <span>本次搜索/筛选未成功，已保留上次加载的岗位列表。</span>
      <BaseButton variant="ghost" size="sm" @click="fetchJobs">重试本次查询</BaseButton>
    </div>

    <!-- 岗位列表（P0 修复）：此处必须是独立条件，不能接在「结果计数」后面做 v-else。
         计数条只在「非收藏、非匹配」时出现，若列表是它的 v-else，
         有结果时就会「显示共 N 条、同时把列表整个隐藏」——线上曾因此一条岗位都点不到。
         v1.106.1：加载中必须同时隐藏旧列表。此前骨架屏与上一批结果同时渲染，
         切换「海外远程」等分栏时旧分类的国内岗位会继续留在页面上，
         被误读为「海外远程里混进了国内岗」（线上体验测试 P2）。 -->
    <div v-if="!loading && !matching && displayJobs.length > 0" class="job-list fade-in-up" v-auto-animate>
      <!-- 岗位卡（v1.91.4 重构）：**卡片本身不再是可点控件**。
           原实现是 div[role=button] + tabindex，卡内又嵌了收藏按钮 / 地图链接 / 立即申请，
           属「交互控件嵌套交互控件」——ARIA 明确禁止 button 角色含可聚焦后代，
           读屏会把整卡读成一个按钮，内部控件语义被吞。
           现改为「标题是真按钮 + ::after 覆盖层铺满卡片」：
             · 覆盖层是标题按钮的伪元素，按钮在 DOM 里**不是**其它控件的祖先，
               嵌套从结构上消失，而不是靠 @click.stop 逐个打补丁；
             · 整卡仍只有一个 tab stop（标题），Tab 序列 = 标题 → 地图 → 收藏 → 申请；
             · 卡内控件用 z-index 抬到覆盖层之上，各自独立可点。 -->
      <article v-for="job in displayJobs" :key="job.id" class="job-card">
        <div class="job-card-main">
          <div class="job-card-header">
            <h3 class="job-title">
              <button
                type="button"
                class="job-title-btn"
                :aria-label="`查看「${job.title}」详情`"
                @click="showDetail(job)"
              >{{ job.title }}</button>
            </h3>
            <!-- v1.97.0：「面议」不是薪资数据，用次级色与实发薪资区分，
                 避免满屏绿色数字让人误以为每条岗位都有明确薪水 -->
            <span class="job-salary" :class="{ 'is-negotiable': !job.salary }">{{ job.salary || '面议' }}</span>
          </div>
          <div class="job-company">{{ job.companyName }}</div>
          <div class="job-meta">
            <!-- v1.63.2：元信息图标由 emoji 改为内联 SVG —— emoji 的配色与字重不受主题控制，
                 与全站 SVG 图标体系割裂（DESIGN.md §1「禁止 emoji 当功能图标」）。 -->
            <span v-if="job.location" class="meta-item">
              <svg class="meta-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M21 10c0 7-9 13-9 13s-9-6-9-13a9 9 0 0 1 18 0z" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                <circle cx="12" cy="10" r="3" stroke="currentColor" stroke-width="2"/>
              </svg>
              {{ job.location }}
              <!-- v1.77.1：列表阶段给一个紧凑地图入口。只出一家底图，
                   避免三个链接把 job-meta 撑成两行；要挑底图进详情面板 -->
              <MapOpenLink :keyword="job.location" compact />
            </span>
            <span v-if="job.degree" class="meta-item">
              <svg class="meta-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M22 10 12 5 2 10l10 5 10-5z" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
                <path d="M6 12v5c0 1 2.7 2 6 2s6-1 6-2v-5" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
              </svg>
              {{ job.degree }}
            </span>
            <span v-if="job.experience" class="meta-item">
              <svg class="meta-icon" width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <rect x="2" y="7" width="20" height="14" rx="2" stroke="currentColor" stroke-width="2"/>
                <path d="M16 7V5a2 2 0 0 0-2-2h-4a2 2 0 0 0-2 2v2" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
              </svg>
              {{ job.experience }}
            </span>
          </div>
          <div class="job-tags">
            <span v-if="matchInfo(job)" class="tag tag-match">匹配 {{ matchInfo(job)?.matchScore ?? 0 }} 分</span>
            <span v-for="(s, si) in matchInfo(job)?.matchedSkills || []" :key="'ms' + si" class="tag tag-skill">+{{ s }}</span>
            <!-- 短板：JD 明确要求但简历没有的技能（后端规则推导，零 AI）。最多展示 4 个，其余以数量收口 -->
            <span v-for="(s, si) in missingOf(job).slice(0, 4)" :key="'mi' + si" class="tag tag-miss">−{{ s }}</span>
            <span v-if="missingOf(job).length > 4" class="tag tag-miss">还有 {{ missingOf(job).length - 4 }} 项</span>
            <span class="tag tag-source">{{ job.platform }}</span>
            <!-- 数据可信度标注（竞品清单 #22）：只陈述来源事实，不打「信任分」。
                 kinds 角标说明这条岗位从哪来；无直达申请链接时如实标出，不让用户白点。 -->
            <span class="tag tag-trust" :title="trustOf(job).kindHint">{{ trustOf(job).kindLabel }}</span>
            <span
              v-if="!trustOf(job).hasApplyUrl"
              class="tag tag-trust-warn"
              :title="trustOf(job).applyHint"
            >无直达入口</span>
            <span v-if="job.industry" class="tag">{{ job.industry }}</span>
            <span v-if="job.jobType" class="tag">{{ job.jobType }}</span>
            <span v-for="(t, i) in tagList(job.tags)" :key="'t' + i" class="tag">{{ t }}</span>
          </div>
        </div>
        <div class="job-card-side">
          <button
            class="fav-btn"
            :class="{ active: favIds.has(job.id) }"
            :aria-label="favIds.has(job.id) ? '取消收藏' : '收藏该岗位'"
            :title="favIds.has(job.id) ? '取消收藏' : '收藏该岗位，截止前站内提醒'"
            @click="toggleFavorite(job)"
          >
            <svg width="15" height="15" viewBox="0 0 24 24" fill="none">
              <path d="M20.84 4.61a5.5 5.5 0 0 0-7.78 0L12 5.67l-1.06-1.06a5.5 5.5 0 0 0-7.78 7.78l1.06 1.06L12 21.23l7.78-7.78 1.06-1.06a5.5 5.5 0 0 0 0-7.78z"
                :fill="favIds.has(job.id) ? 'currentColor' : 'none'"
                stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
          </button>
          <span class="deadline" :class="deadlineClassOf(job)">
            {{ freshnessOf(job).label }}
          </span>
          <a
            v-if="safeExternalUrl(job.applyUrl)"
            :href="safeExternalUrl(job.applyUrl)!"
            target="_blank"
            rel="noopener noreferrer"
            class="apply-btn"
            :title="trustOf(job).kind === 'community' ? '该岗位来自社区发帖，链接指向原帖' : ''"
            @click="onApplyClick($event, job)"
          >
            {{ trustOf(job).actionLabel }}
          </a>
        </div>
      </article>
    </div>

    <!-- 分页：首页/末页直达 + 页码跳转（移动端允许换行并隐藏首页/末页避免溢出） -->
    <nav v-if="!favoriteMode && !matchActive && total > pageSize" class="pagination" aria-label="岗位分页">
      <div class="page-buttons">
        <button class="pg-edge" :disabled="page === 0 || loading" @click="goPage(0)">首页</button>
        <button :disabled="page === 0 || loading" @click="goPage(page - 1)">上一页</button>
        <span class="page-info">第 {{ page + 1 }} / {{ totalPages }} 页 · 共 {{ total }} 条</span>
        <button :disabled="page >= totalPages - 1 || loading" @click="goPage(page + 1)">下一页</button>
        <button class="pg-edge" :disabled="page >= totalPages - 1 || loading" @click="goPage(totalPages - 1)">末页</button>
      </div>
      <span class="page-jump">
        跳至
        <input
          v-model.number="jumpPage"
          type="number"
          min="1"
          :max="totalPages"
          aria-label="跳转页码"
          :disabled="loading"
          @keyup.enter="onJumpPage"
        >
        页
        <button :disabled="loading" @click="onJumpPage">跳转</button>
      </span>
      <p v-if="jumpError" class="jump-error" role="alert">{{ jumpError }}</p>
    </nav>

    <!-- 岗位详情弹窗（键盘可达）：role=dialog + aria-modal 让读屏识别为对话框，
         Esc 关闭、打开时焦点落在关闭按钮上；此前三者都没有（阶段四实测：Esc 无效，
         读屏只当成普通容器）。 -->
    <div
      v-if="detail"
      class="modal-mask"
      role="dialog"
      aria-modal="true"
      aria-labelledby="job-detail-title"
      @click.self="detail = null"
    >
      <div class="modal-card">
        <button ref="detailCloseBtn" class="modal-close" aria-label="关闭" title="关闭岗位详情弹窗（快捷键 Esc）" @click="detail = null">
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path d="M18 6L6 18 M6 6l12 12" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
        </button>
        <h2 id="job-detail-title" class="detail-title">{{ detail.title }}</h2>
        <div class="detail-sub">{{ detail.companyName }} · {{ detail.salary || '面议' }}</div>
        <div class="detail-meta">
          <!-- 元信息图标统一内联 SVG（DESIGN.md §5.5）：emoji 配色不随主题，暗色下突兀 -->
          <span v-if="detail.location">
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M21 10c0 7-9 13-9 13s-9-6-9-13a9 9 0 0 1 18 0z M12 13a3 3 0 1 0 0-6 3 3 0 0 0 0 6z"
                stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
            {{ detail.location }}
          </span>
          <span v-if="detail.degree">
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M22 9L12 4 2 9l10 5 10-5z M6 11.6V16c0 1.5 2.7 3 6 3s6-1.5 6-3v-4.4"
                stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
            {{ detail.degree }}
          </span>
          <span v-if="detail.experience">
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M9 7V5a2 2 0 0 1 2-2h2a2 2 0 0 1 2 2v2 M4 7h16a1 1 0 0 1 1 1v11a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V8a1 1 0 0 1 1-1z M3 13h18"
                stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
            {{ detail.experience }}
          </span>
          <span v-if="detail.industry">
            <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M4 21V5a2 2 0 0 1 2-2h8a2 2 0 0 1 2 2v16 M16 9h2a2 2 0 0 1 2 2v10 M3 21h18 M8 7h4 M8 11h4 M8 15h4"
                stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
            {{ detail.industry }}
          </span>
          <!-- 截止日期统一由下方「数据来源说明」的有效期一行呈现，此处不再重复 -->
        </div>
        <!-- v1.77.1：详情面板空间宽松，给完整三家底图供选择 -->
        <MapOpenLink v-if="detail.location" :keyword="detail.location" class="detail-map" />
        <!-- 内容体检（v1.86.0）：它是「描述 / 要求」这两段第三方文本的体检报告，
             因此紧贴在它们上方 —— 用户带着「哪几句要核实」的提示去读原文，比读完了再看更有用 -->
        <JobPostingScanBlock v-if="detailScan" :report="detailScan" :company-name="detail.companyName" :job-title="detail.title" />
        <div v-if="detail.description" class="detail-block">
          <h4>岗位描述</h4>
          <p class="pre-wrap">{{ detail.description }}</p>
        </div>
        <div v-if="detail.requirements" class="detail-block">
          <h4>岗位要求</h4>
          <p class="pre-wrap">{{ detail.requirements }}</p>
        </div>
        <!-- 数据可信度标注（竞品清单 #22）：把「这条信息从哪来、能不能直接投」讲清楚。
             措辞只描述来源与事实，不给出任何「可信 / 不可信」的判断。 -->
        <div class="detail-block trust-block">
          <h4>数据来源说明</h4>
          <div class="trust-rows">
            <div class="trust-row">
              <span class="trust-key">来源渠道</span>
              <span class="trust-val">{{ detail.platform }}</span>
            </div>
            <div class="trust-row">
              <span class="trust-key">来源类型</span>
              <span class="trust-val">
                <span class="tag tag-trust">{{ trustOf(detail).kindLabel }}</span>
                <span class="trust-note">{{ trustOf(detail).kindHint }}</span>
              </span>
            </div>
            <div class="trust-row">
              <span class="trust-key">申请入口</span>
              <span class="trust-val">
                <span class="tag tag-trust">{{ trustOf(detail).applyLabel }}</span>
                <span class="trust-note">{{ trustOf(detail).applyHint }}</span>
              </span>
            </div>
            <div class="trust-row">
              <span class="trust-key">有效期</span>
              <span class="trust-val">
                <span class="tag" :class="{ 'tag-trust-warn': freshnessOf(detail).urgent }">
                  {{ freshnessOf(detail).label }}
                </span>
              </span>
            </div>
          </div>
          <p v-if="trustOf(detail).needsVerify" class="trust-warn">
            该岗位来自社区发帖且没有直达申请入口，岗位详情由发帖人提供，建议点开原始链接核实后再投递。
          </p>
        </div>
        <div v-if="detail.tags" class="detail-block">
          <div class="job-tags">
            <span v-for="(t, i) in tagList(detail.tags)" :key="i" class="tag">{{ t }}</span>
          </div>
        </div>
        <div class="detail-footer">
          <a
            v-if="safeExternalUrl(detail.applyUrl)"
            :href="safeExternalUrl(detail.applyUrl)!"
            target="_blank"
            rel="noopener noreferrer"
            class="apply-btn primary"
            @click="onApplyClick($event, detail)"
          >
            {{ trustOf(detail).actionLabel === '查看原帖' ? '前往原帖查看投递方式 →' : '前往官方申请入口 →' }}
          </a>
          <button
            class="apply-btn"
            :class="{ done: addedPlanIds.has(detail.id) }"
            :disabled="planning || addedPlanIds.has(detail.id)"
            :title="'加入投递台账，跟踪投递状态与回复（不代替你投递）'"
            @click="addToPlan(detail)"
          >
            {{ planning ? '加入中…' : (addedPlanIds.has(detail.id) ? '已加入投递计划' : '加入投递计划') }}
          </button>
          <button
            v-if="addedPlanIds.has(detail.id)"
            class="apply-btn ghost"
            type="button"
            @click="goBoard"
          >
            查看投递看板 →
          </button>
          <button
            class="apply-btn"
            type="button"
            :class="{ 'is-fav-on': favIds.has(detail.id) }"
            :title="favIds.has(detail.id) ? '取消收藏该岗位' : '收藏该岗位，截止前站内提醒'"
            @click="toggleFavorite(detail)"
          >{{ favIds.has(detail.id) ? '已收藏（点击取消）' : '收藏岗位' }}</button>
          <!-- G-02：抽屉只放摘要，完整 JD 与可分享 URL 在独立详情页 -->
          <RouterLink class="apply-btn ghost" :to="`/jobs/${detail.id}`">
            查看完整详情页 →
          </RouterLink>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import WorkspaceLead from '../components/WorkspaceLead.vue'
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { RouterLink, useRouter, useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import api, { getErrMessage } from '../api'
import { BaseButton, MapOpenLink, SkeletonBlock } from '../components'
import AiWaitHint from '../components/AiWaitHint.vue'
import { useAiWait } from '../utils/aiWait'
import JobPostingScanBlock from '../components/JobPostingScanBlock.vue'
import { validateJobKeyword } from '../utils/jobKeyword'
import { toQueryRecruitType } from '../utils/recruitType'
import { jobTrust, jobFreshness, classifySource, type JobTrust, type Freshness } from '../utils/jobTrust'
import { scanJobPosting, type ScanReport } from '../utils/jobPostingScan'
import { asArray, asObject, asFiniteNumber } from '../utils/safeData'
import { createLatestGuard } from '../utils/latestRequest'
// P1-04：applyUrl 来自第三方岗位源，渲染前必须过协议白名单
import { safeExternalUrl } from '../utils/safeLink'
// v2.2.6（体验审计 P1）：明文 http 申请入口点击拦截确认
import { guardApplyClick } from '../utils/insecureLink'
import { trackExternalApply } from '../utils/applyTracking'
import { isLoggedIn } from '../auth'
import { isOnline } from '../utils/onlineStatus'

/**
 * 招聘信息广场
 * - 聚合内置秋招精选与第三方平台岗位（智联招聘/前程无忧/BOSS直聘，需后端配置数据服务）
 * - 支持关键词搜索与行业/职位类型/地点/来源多条件筛选
 * - 秋招 Tab 默认展示，含申请截止日期倒计时与官方申请入口
 */

interface JobPosting {
  id: number
  platform: string
  externalId: string
  title: string
  companyName: string
  industry: string | null
  jobType: string | null
  location: string | null
  salary: string | null
  degree: string | null
  experience: string | null
  recruitType: string | null
  deadline: string | null
  applyUrl: string | null
  description: string | null
  requirements: string | null
  tags: string | null
}

interface JobsMeta {
  industries: string[]
  jobTypes: string[]
  sources: string[]
  degrees?: string[]
  experiences?: string[]
  recruitCounts: Record<string, number>
  lastUpdatedAt: string | null
  /** 海外 / 远程数据源清单（v1.38.0，由后端适配器声明，新增海外源无需改前端） */
  overseasSources?: string[]
  /** 海外 / 远程有效岗位数（「海外远程」分栏角标） */
  overseasCount?: number
}

/**
 * 招聘广场分栏（v1.39.0：调整为「国内为主」的信息架构）
 *
 * - 前六项按 recruitType 精确筛选；其中 `OVERSEAS` 是**虚拟值**，
 *   前端会转成 `overseas=true` 查询参数，库里并不存在这个 recruit_type。
 * - **所有国内分栏（含「全部」）都带 overseas=false**：海外岗位只在「海外远程」
 *   分栏出现。此前「全部」不加地域限制，而海外公开 API 单轮可入库数百条英文岗位，
 *   把国内岗位彻底淹没，与「国内校招/社招」的产品定位相反。
 * - 「海外远程」排在末尾，作为独立入口存在但不占据默认视线。
 */
const recruitTabs = [
  { value: 'AUTUMN', label: '秋招精选' },
  { value: 'SPRING', label: '春招' },
  { value: 'SOCIAL', label: '社招' },
  { value: 'INTERN', label: '实习' },
  { value: 'PART_TIME', label: '兼职' },
  { value: 'TARGETED', label: '定向专项' },
  { value: 'FAVORITE', label: '我的收藏' },
  { value: '', label: '全部国内' },
  { value: 'OVERSEAS', label: '海外远程' },
]

/** 收藏岗位快照（后端 /api/jobs/favorite 返回） */
interface JobFavorite {
  id: number
  jobId: number
  title: string
  companyName: string
  platform: string | null
  location: string | null
  salary: string | null
  deadline: string | null
  applyUrl: string | null
  daysLeft?: number
  expired?: boolean
  remind?: boolean
}

const loading = ref(false)
const loadError = ref(false)
const refreshing = ref(false)
/** 刷新等待反馈（体验审计二轮 #1）：已等待秒数 + 用户停止等待标记 */
const refreshElapsedSec = ref(0)
const refreshCancelled = ref(false)
let refreshTimer: ReturnType<typeof setInterval> | null = null
const refreshElapsedLabel = computed(() => {
  const s = refreshElapsedSec.value
  return s >= 60 ? `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}` : `${s}s`
})
const jobs = ref<JobPosting[]>([])
const total = ref(0)
const page = ref(0)
/** 20 条/页：主流岗位列表密度；10 条时 162 条秋招岗位要翻 17 页 */
const pageSize = 20
/** 页码跳转输入框（1 基）：null 表示未输入 */
const jumpPage = ref<number | null>(null)
const detail = ref<JobPosting | null>(null)
/** 本会话内已加入投递计划的岗位 id：用于成功后给出「查看投递看板」入口 */
const addedPlanIds = ref<Set<number>>(new Set())
const router = useRouter()
const route = useRoute()

const recruitType = ref('AUTUMN')
/** 支持 404 页/外部链接直接带 ?q= 发起搜索 */
const keyword = ref(typeof route.query.q === 'string' ? route.query.q : '')
/** 上一次成功返回结果的查询词：避免用户改输入框或搜索中途用新 keyword 配旧 total 混显 */
const appliedKeyword = ref(keyword.value)
const industry = ref('')
const jobType = ref('')
const location = ref('')
const source = ref('')
const degree = ref('')
const experience = ref('')
/** N2：默认隐藏已截止（true）—— 关闭后显示已截止岗位（后端仍将其排在最后） */
const hideExpired = ref(true)

/** meta 的空默认值：同时作为形状兜底模板，避免「默认值」与「兜底值」两处各写一份 */
const EMPTY_META: JobsMeta = {
  industries: [], jobTypes: [], sources: [], recruitCounts: {}, lastUpdatedAt: null,
  overseasSources: [], overseasCount: 0,
}

/**
 * 把接口返回值归一成 JobsMeta（v1.76.1）。
 *
 * 线上事故：该接口曾经返回过数组，而赋值处写的是 `res || EMPTY_META` ——
 * 空数组是 truthy，兜底分支根本不会执行；随后模板读 `meta.sources.length` 抛
 * TypeError，整棵路由子树渲染失败，页面变成一整屏空白（且异常被全局处理器吞掉）。
 * 所以这里按字段逐个校验类型：数组字段不是数组就置空，计数字段不是有限数就归零。
 * 只要接口还能返回 HTTP 200，页面就一定能渲染出「空筛选 + 空列表」，而不是白屏。
 */
function normalizeMeta(raw: unknown): JobsMeta {
  const o = asObject<Partial<JobsMeta>>(raw, EMPTY_META)
  return {
    industries: asArray<string>(o.industries),
    jobTypes: asArray<string>(o.jobTypes),
    sources: asArray<string>(o.sources),
    degrees: asArray<string>(o.degrees),
    experiences: asArray<string>(o.experiences),
    recruitCounts: asObject<Record<string, number>>(o.recruitCounts, {}),
    lastUpdatedAt: typeof o.lastUpdatedAt === 'string' ? o.lastUpdatedAt : null,
    overseasSources: asArray<string>(o.overseasSources),
    overseasCount: asFiniteNumber(o.overseasCount),
  }
}

const meta = ref<JobsMeta>({ ...EMPTY_META })
const recruitCounts = computed(() => meta.value.recruitCounts || {})
const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize)))

// ── 岗位收藏（v1.23.3）──
const favIds = ref<Set<number>>(new Set())
const favList = ref<JobFavorite[]>([])
const favCount = ref(0)

/** v1.35.0：加入投递计划的提交态（防重复点击） */
const planning = ref(false)
const favoriteMode = computed(() => recruitType.value === 'FAVORITE')

// ── 简历匹配推荐（v1.29.0）──
const matchOpen = ref(false)
const advFilterOpen = ref(false)
const activeAdvFilterCount = computed(() =>
  [industry.value, jobType.value, source.value, degree.value, experience.value, location.value].filter(Boolean).length
)
// 高级筛选草稿：下拉/输入改动先落在 draft，点「应用筛选」或「搜索」才写入生效值并查询。
// 这避免「改了筛选以为已生效、实际列表没刷新」以及角标虚报生效数。
const draftIndustry = ref('')
const draftJobType = ref('')
const draftSource = ref('')
const draftDegree = ref('')
const draftExperience = ref('')
const draftLocation = ref('')

const hasUnappliedAdv = computed(() =>
  draftIndustry.value !== industry.value ||
  draftJobType.value !== jobType.value ||
  draftSource.value !== source.value ||
  draftDegree.value !== degree.value ||
  draftExperience.value !== experience.value ||
  draftLocation.value.trim() !== location.value
)

const activeAdvChips = computed(() => {
  const out: Array<{ key: string; label: string }> = []
  if (industry.value) out.push({ key: 'industry', label: `行业：${industry.value}` })
  if (jobType.value) out.push({ key: 'jobType', label: `类型：${jobType.value}` })
  if (source.value) out.push({ key: 'source', label: `来源：${shortSource(source.value)}` })
  if (degree.value) out.push({ key: 'degree', label: `学历：${degree.value}` })
  if (experience.value) out.push({ key: 'experience', label: `经验：${experience.value}` })
  if (location.value) out.push({ key: 'location', label: `地点：${location.value}` })
  return out
})

function copyDraftToApplied() {
  industry.value = draftIndustry.value
  jobType.value = draftJobType.value
  source.value = draftSource.value
  degree.value = draftDegree.value
  experience.value = draftExperience.value
  location.value = draftLocation.value.trim()
}

function syncDraftFromApplied() {
  draftIndustry.value = industry.value
  draftJobType.value = jobType.value
  draftSource.value = source.value
  draftDegree.value = degree.value
  draftExperience.value = experience.value
  draftLocation.value = location.value
}

function applyAdvFilters() {
  if (loading.value) return
  copyDraftToApplied()
  applyFilters()
}

function resetAdvFilters() {
  if (loading.value) return
  // v2.2.6（体验审计 P2）：「重置筛选」语义统一为"清空全部筛选并立即生效"——
  // 此前只重置高级筛选下拉，搜索关键词仍保留，空结果页看起来像"重置没反应"。
  keyword.value = ''
  draftIndustry.value = ''
  draftJobType.value = ''
  draftSource.value = ''
  draftDegree.value = ''
  draftExperience.value = ''
  draftLocation.value = ''
  industry.value = ''
  jobType.value = ''
  source.value = ''
  degree.value = ''
  experience.value = ''
  location.value = ''
  page.value = 0
  void fetchJobs()
}

function removeAdvChip(key: string) {
  if (key === 'industry') draftIndustry.value = ''
  if (key === 'jobType') draftJobType.value = ''
  if (key === 'source') draftSource.value = ''
  if (key === 'degree') draftDegree.value = ''
  if (key === 'experience') draftExperience.value = ''
  if (key === 'location') draftLocation.value = ''
  copyDraftToApplied()
  applyFilters()
}
const matchActive = ref(false)
const matching = ref(false)
const matchResume = ref('')
const matchPrefilling = ref(false)
const matchPrefillNote = ref('')
const matchError = ref('')
/** v2.3.0（M09）：未登录 / 无简历时的引导状态（'' | 'login' | 'no-resume'） */
const matchGuide = ref<'' | 'login' | 'no-resume'>('')
watch(matchResume, () => { if (matchGuide.value === 'no-resume' && matchResume.value.trim()) matchGuide.value = '' })
// 体验审计 #1：匹配是同步 AI 接口，等待期间必须有已用时长与停止出口（与简历分析页一致）
const matchWait = useAiWait()
const matchElapsedLabel = matchWait.elapsedLabel
const matchCancelVisible = matchWait.cancelVisible
interface MatchedResult { job: JobPosting; matchScore: number; matchedSkills: string[]; missingSkills?: string[] }
const matched = ref<MatchedResult[]>([])
try {
  const pre = sessionStorage.getItem('interview_prefill_resume')
  if (pre) matchResume.value = pre
} catch { /* ignore */ }

function matchInfo(job: JobPosting) {
  return matched.value.find((m) => m.job.id === job.id) ?? null
}
/** 短板（竞品 #20）：JD 明确要求但简历没有的技能（后端规则推导，零 AI） */
function missingOf(job: JobPosting) {
  return matchInfo(job)?.missingSkills || []
}
/** 打开/收起匹配面板；打开且内容为空时，自动尝试带入最近一次已保存的简历 */
async function toggleMatchPanel() {
  if (matchOpen.value) {
    matchOpen.value = false
    return
  }
  matchOpen.value = true
  matchError.value = ''
  matchGuide.value = ''
  if (matchResume.value.trim()) {
    matchPrefillNote.value = ''
    return
  }
  // 未登录访客直接给出明确提示，不发必然 401 的简历历史请求
  if (!isLoggedIn()) {
    matchPrefillNote.value = '未登录状态无法自动读取简历，请登录后自动带入，或在上方手动粘贴简历内容。'
    matchGuide.value = 'login'
    return
  }
  matchPrefilling.value = true
  matchPrefillNote.value = '正在自动载入你最近一份简历，请稍候（载入完成后文本框会出现内容）…'
  try {
    const list = (await api.get('/api/resume/history')) as unknown as Array<{ id?: number }>
    const latest = Array.isArray(list) ? list.find((r) => r?.id != null) : null
    if (latest?.id != null) {
      const detail = (await api.get(`/api/resume/${latest.id}`)) as unknown as { content?: string }
      const text = (detail?.content || '').trim()
      if (text) {
        matchResume.value = text.slice(0, 4000)
        // 先写值并等 DOM 更新完成，再提示「已载入」——杜绝 toast 先到而文本框仍为空
        await nextTick()
        matchPrefillNote.value = '已载入最近一次简历内容（已填入上方文本框），可直接点击「开始匹配」。'
        ElMessage.success('简历内容已填入文本框，可直接开始匹配')
        return
      }
      matchPrefillNote.value = ''
      matchGuide.value = 'no-resume'
      ElMessage.warning('最近一份简历内容为空，请手动粘贴或重新上传')
      return
    }
    matchPrefillNote.value = ''
    matchGuide.value = 'no-resume'
    ElMessage.warning('还没有可用的简历，请先在「简历分析」上传或粘贴一份')
  } catch {
    matchPrefillNote.value = '简历自动带入失败（服务暂时波动），你可以直接在上方文本框手动粘贴简历内容。'
    ElMessage.warning('简历内容自动带入失败（可能是服务暂时不可用），请手动粘贴或稍后再试')
  } finally {
    matchPrefilling.value = false
  }
}

async function runMatch() {
  if (matching.value || matchPrefilling.value) return
  matchError.value = ''
  // v2.3.0（M09）：未登录先引导登录，不发必然 401 的匹配请求
  if (!isLoggedIn()) {
    matchGuide.value = 'login'
    return
  }
  if (!matchResume.value.trim()) {
    matchError.value = '请先粘贴简历核心内容再开始匹配（上方文本框当前为空）'
    return
  }
  matching.value = true
  const result = await matchWait.run(async (signal) =>
    api.post('/api/jobs/match', { resumeText: matchResume.value }, { signal }) as unknown as Promise<{ items?: MatchedResult[] }>,
  )
  matching.value = false
  if (!result.ok) {
    if (result.cancelled) {
      // 取消只是前端停止等待（同步链路服务端仍在算），不进入匹配态，回原列表
      ElMessage.info('已停止等待，推荐结果出来后可在历史岗位中查看')
    } else {
      const msg = getErrMessage(result.error, '匹配失败，请稍后重试')
      matchError.value = msg
      ElMessage.error(msg)
    }
    return
  }
  const res = result.value
  // 体验审计 #3：历史数据中同一公司+岗位+地点可能有多行（不同 externalId），推荐列表同样去重
  const seen = new Set<string>()
  matched.value = asArray<MatchedResult>(res?.items)
    .filter((i) => i.job && i.job.id != null)
    .filter((i) => {
      const key = jobDedupeKey(i.job)
      if (seen.has(key)) return false
      seen.add(key)
      return true
    })
  if (matched.value.length) {
    matchActive.value = true
    ElMessage.success(`为你推荐 ${matched.value.length} 个岗位`)
  } else {
    ElMessage.info('暂未找到与你简历匹配的岗位，可试试调整')
  }
}
function cancelMatch() {
  matchWait.cancel()
}
function exitMatch() {
  matchActive.value = false
  matched.value = []
}
/** 收藏岗位截止 7 天内的提醒列表（横幅数据源） */
const remindJobs = computed(() => favList.value.filter((f) => f.remind))

/** N2：岗位是否已截止（deadline 非空且已过今天）。「长期有效」(deadline 为空) 不算已截止。 */
function isExpiredJob(job: Pick<JobPosting, 'deadline'>): boolean {
  const f = jobFreshness(job.deadline)
  return f.daysLeft !== null && f.daysLeft < 0
}

/** 收藏模式渲染快照卡片；普通模式渲染搜索结果 */
const displayJobs = computed<JobPosting[]>(() => {
  if (matchActive.value && matched.value.length) {
    // 普通列表的「已截止」过滤在后端查询层做（否则分页「共 N 条」会对不上）；
    // 匹配结果不分页，故在此即时过滤，让开关在匹配态下同样生效。
    const list = matched.value.map((m) => m.job)
    return hideExpired.value ? list.filter((j) => !isExpiredJob(j)) : list
  }
  if (!favoriteMode.value) return jobs.value
  return favList.value.map((f) => ({
    id: f.jobId,
    platform: f.platform || '',
    externalId: '',
    title: f.title,
    companyName: f.companyName,
    industry: null,
    jobType: null,
    location: f.location,
    salary: f.salary,
    degree: null,
    experience: null,
    recruitType: null,
    deadline: f.deadline,
    applyUrl: f.applyUrl,
    description: null,
    requirements: null,
    tags: null,
  }))
})

/** 拉取我的收藏（快照列表，同时得到 favIds / count / 提醒数据） */
async function loadFavorites() {
  // 未登录不请求：该接口要求鉴权，匿名访问只会拿回 401 并在控制台刷红，
  // 既干扰排查也让人误以为页面报错（收藏本就是登录后才有的能力）。
  if (!isLoggedIn()) return
  try {
    const res = await api.get('/api/jobs/favorite') as unknown as { items?: JobFavorite[] }
    favList.value = asArray<JobFavorite>(res?.items)
    favCount.value = favList.value.length
    favIds.value = new Set(favList.value.map((f) => f.jobId))
  } catch {
    // 收藏数据加载失败不阻断岗位列表
  }
}

const JOBS_SNAPSHOT_KEY = 'offergo_jobs_filter_snapshot_v1'

/** P3-04（v2.2.0）：跳登录前持久化当前筛选快照，并在 redirect 里携带完整 query，登录回来完整恢复 */
function goLogin() {
  try {
    sessionStorage.setItem(JOBS_SNAPSHOT_KEY, JSON.stringify({
      keyword: keyword.value,
      recruitType: recruitType.value,
      industry: industry.value,
      jobType: jobType.value,
      location: location.value,
      source: source.value,
      degree: degree.value,
      experience: experience.value,
      hideExpired: hideExpired.value,
      page: page.value,
      matchOpen: matchOpen.value,
    }))
  } catch { /* 隐私模式下 sessionStorage 不可用则仅靠 redirect query */ }
  const params = new URLSearchParams()
  if (keyword.value) params.set('q', keyword.value)
  if (recruitType.value !== 'AUTUMN') params.set('tab', recruitType.value)
  if (industry.value) params.set('industry', industry.value)
  if (jobType.value) params.set('jobType', jobType.value)
  if (location.value) params.set('location', location.value)
  if (source.value) params.set('source', source.value)
  if (degree.value) params.set('degree', degree.value)
  if (experience.value) params.set('experience', experience.value)
  const qs = params.toString()
  const redirectTo = '/jobs' + (qs ? `?${qs}` : '')
  router.push({ path: '/login', query: { redirect: redirectTo } })
}

function restoreSnapshotIfAny(): boolean {
  try {
    const raw = sessionStorage.getItem(JOBS_SNAPSHOT_KEY)
    if (!raw) return false
    sessionStorage.removeItem(JOBS_SNAPSHOT_KEY)
    const s = JSON.parse(raw)
    if (typeof s.keyword === 'string') keyword.value = s.keyword
    if (typeof s.recruitType === 'string') recruitType.value = s.recruitType
    if (typeof s.industry === 'string') industry.value = s.industry
    if (typeof s.jobType === 'string') jobType.value = s.jobType
    if (typeof s.location === 'string') location.value = s.location
    if (typeof s.source === 'string') source.value = s.source
    if (typeof s.degree === 'string') degree.value = s.degree
    if (typeof s.experience === 'string') experience.value = s.experience
    if (typeof s.hideExpired === 'boolean') hideExpired.value = s.hideExpired
    if (typeof s.page === 'number' && Number.isFinite(s.page)) page.value = Math.max(0, s.page)
    if (s.matchOpen === true) matchOpen.value = true
    appliedKeyword.value = keyword.value
    draftSource.value = source.value
    draftIndustry.value = industry.value
    draftJobType.value = jobType.value
    draftLocation.value = location.value
    draftDegree.value = degree.value
    draftExperience.value = experience.value
    return true
  } catch { return false }
}

// P3-08（M-06）：网络从离线恢复时，若上次加载因失败/离线未成功，自动重试一次岗位请求
watch(isOnline, (now, prev) => {
  if (now && !prev && loadError.value) {
    void fetchJobs()
  }
})

/** 未登录点击收藏/加入投递计划时给出清晰指引并一键去登录（不发匿名 401 请求） */
function promptLoginFor(action: string): Promise<boolean> {
  return ElMessageBox.confirm(
    `${action}需要先登录账号。登录成功后会自动回到当前页面。`,
    '请先登录',
    { confirmButtonText: '前往登录', cancelButtonText: '暂不，继续浏览', type: 'info' },
  ).then(() => {
    goLogin()
    return true
  }).catch(() => false)
}

/** 收藏/取消收藏（快照式：取消后该岗位的提醒同步消失） */
async function toggleFavorite(job: JobPosting) {
  if (!isLoggedIn()) {
    await promptLoginFor('收藏岗位并接收截止提醒')
    return
  }
  try {
    const res = await api.post('/api/jobs/favorite/toggle', { jobId: job.id }) as unknown as { favorited: boolean; count: number }
    const ids = new Set(favIds.value)
    if (res.favorited) {
      ids.add(job.id)
      ElMessage.success('已收藏，截止前会提醒你')
    } else {
      ids.delete(job.id)
      ElMessage.success('已取消收藏')
    }
    favIds.value = ids
    favCount.value = res.count ?? favIds.value.size
    // 刷新快照列表（提醒横幅与收藏 Tab 数据同步）
    loadFavorites()
  } catch (e) {
    ElMessage.error(getErrMessage(e, '收藏操作失败'))
  }
}

/**
 * 加入投递计划（v1.35.0）：把岗位加入本地投递台账，后续在「投递看板」跟踪状态与回复。
 * 平台不代替用户投递，实际投递仍需点击「前往官方申请入口」自行完成。
 */
/**
 * v2.3.0（M06）：点击「立即申请 / 前往官方申请」→ 照常打开官方页，同时在后台把该岗位
 * 自动记入投递看板并标记为「已投递」（已存在则跳过，不重复建档）。
 * 明文 http 链接先走 guardApplyClick 的安全确认，确认流程由用户决定，不自动记账。
 */
async function onApplyClick(e: MouseEvent, job: Pick<JobPosting, 'id' | 'applyUrl'>) {
  await guardApplyClick(e, job.applyUrl)
  if (e.defaultPrevented) return
  if (!isLoggedIn()) return
  const res = await trackExternalApply(job.id)
  if (res.tracked) {
    addedPlanIds.value.add(job.id)
    if (res.message) ElMessage.success(res.message + '，可在「投递看板」查看')
  }
}

async function addToPlan(job: JobPosting) {
  // P2-21：按钮位于可点击卡片内，快速双击会发出两次请求并弹两次 toast
  if (planning.value || addedPlanIds.value.has(job.id)) return
  if (!isLoggedIn()) {
    await promptLoginFor('加入投递计划并跟踪投递进度')
    return
  }
  planning.value = true
  try {
    await api.post('/api/application/draft', { jobId: job.id })
    addedPlanIds.value.add(job.id)
    ElMessage.success('已加入投递计划，可在「投递看板」跟踪进度')
  } catch (e) {
    ElMessage.error(getErrMessage(e, '加入投递计划失败'))
  } finally {
    planning.value = false
  }
}

/** 从岗位详情跳到投递看板 */
function goBoard() {
  router.push('/applications')
}

function tagList(tags: string | null): string[] {  if (!tags) return []
  return tags.split(/[,，]/).map((s) => s.trim()).filter(Boolean).slice(0, 4)
}

function showDetail(job: JobPosting) {
  detail.value = job
}

/** 详情弹窗的关闭按钮引用：打开后把焦点移进来，键盘用户不必 Tab 穿越整页 */
const detailCloseBtn = ref<HTMLButtonElement | null>(null)

watch(detail, async (opened) => {
  if (!opened) return
  await nextTick()
  detailCloseBtn.value?.focus()
})

/** Esc 关闭详情弹窗：全局监听，避免焦点不在弹层内时按 Esc 无效（阶段四实测缺陷） */
function onGlobalKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape' && detail.value) {
    detail.value = null
  }
}

onMounted(() => {
  window.addEventListener('keydown', onGlobalKeydown)
})

onUnmounted(() => {
  window.removeEventListener('keydown', onGlobalKeydown)
  // 离页即停：刷新等待的秒表不能继续跑（内存泄漏 + 对已卸载组件的写入）
  if (refreshTimer) {
    clearInterval(refreshTimer)
    refreshTimer = null
  }
})

/** C1：列表与 meta 各自的「最后一次请求为准」守卫（快速切筛选时旧响应会覆盖新结果） */
const jobsGuard = createLatestGuard()
const metaGuard = createLatestGuard()

function resetFilters() {
  keyword.value = ''
  draftIndustry.value = ''
  draftJobType.value = ''
  draftSource.value = ''
  draftDegree.value = ''
  draftExperience.value = ''
  draftLocation.value = ''
  industry.value = ''
  jobType.value = ''
  location.value = ''
  source.value = ''
  degree.value = ''
  experience.value = ''
  hideExpired.value = true
  page.value = 0
  fetchJobs()
}

/** 一键清除搜索词并重新查询（与手动点「搜索」等价） */
function clearKeyword() {
  keyword.value = ''
  page.value = 0
  fetchJobs()
}

/**
 * 岗位展示去重（体验审计 #3）：不同数据源 / 历史脏数据可能存在
 * 同公司 + 同岗位 + 同地点的多行（externalId 不同，数据库唯一键拦不住）。
 * 后端在刷新时会对历史重复行做下架清理（JobAgentService#refreshJobs），
 * 这里再在展示层兜底同一页内的重复卡片 —— 两者口径一致（company|title|location|platform）。
 */
function jobDedupeKey(j: Pick<JobPosting, 'companyName' | 'title' | 'location' | 'platform'>): string {
  return `${(j.companyName || '').trim()}|${(j.title || '').trim()}|${(j.location || '').trim()}|${(j.platform || '').trim()}`
}

function dedupeJobs(list: JobPosting[]): JobPosting[] {
  const seen = new Set<string>()
  const out: JobPosting[] = []
  for (const j of list) {
    const key = jobDedupeKey(j)
    if (seen.has(key)) continue
    seen.add(key)
    out.push(j)
  }
  return out
}

async function fetchJobs() {
  if (!isOnline.value) {
    loadError.value = true
    return
  }
  // P2-04：关键词校验必须发生在**发请求之前**——含注入特征的查询串会在到达应用之前
  // 就被 Render 边缘 WAF 拦掉（返回不带 CORS 头的 403），后端入口校验根本没机会执行。
  // 放在这里（而非只放在回车事件上）是为了覆盖「改了输入框后直接点分页/切分栏」的路径。
  const keywordError = validateJobKeyword(keyword.value)
  if (keywordError) {
    ElMessage.warning(keywordError)
    return
  }
  const ticket = jobsGuard.begin()
  loading.value = true
  loadError.value = false
  try {
    // v1.39.0：海外岗位只在「海外远程」分栏出现。
    // 「海外远程」→ overseas=true；其余分栏（含「全部国内」）→ overseas=false。
    // 默认视图（秋招精选）与「全部国内」都只出国内岗位，海外英文岗位不再稀释列表。
    // v1.44.0（P3-03）：recruitType 的归一化抽到 toQueryRecruitType（虚拟值 FAVORITE/OVERSEAS/空串
    // 一律不外泄），避免「刷新/分页按钮移到 filter-card 之外」时发出 recruitType=FAVORITE 被后端判 400。
    const isOverseasTab = recruitType.value === 'OVERSEAS'
    const res = await api.get('/api/jobs', {
      params: {
        keyword: keyword.value || undefined,
        industry: industry.value || undefined,
        jobType: jobType.value || undefined,
        location: location.value || undefined,
        recruitType: toQueryRecruitType(recruitType.value),
        overseas: isOverseasTab,
        // N2：默认隐藏已截止（后端在查询层排除，保证「共 N 条」与实际一致）
        hideExpired: hideExpired.value,
        source: source.value || undefined,
        degree: degree.value || undefined,
        experience: experience.value || undefined,
        page: page.value,
        size: pageSize,
      },
    })
    // axios 拦截器已解包 Result.data，此处直接取分页结构 {total,page,size,items}
    const data = res as unknown as { total: number; items: JobPosting[] }
    if (!jobsGuard.isLatest(ticket)) return
    const fetchedTotal = asFiniteNumber(data?.total)
    // 展示层去重（体验审计 #3）：同一页内同公司+同岗位+同地点只保留一张卡片
    jobs.value = dedupeJobs(asArray<JobPosting>(data?.items))
    total.value = fetchedTotal
    appliedKeyword.value = keyword.value.trim()
    // C5：切换筛选后总数变小会让当前页越界（列表空白但页码显示「第 4 / 3 页」），
    // 收敛到最后一页重取；修正后的页码必然在界内，不会二次触发
    if (fetchedTotal > 0 && page.value > 0 && page.value * pageSize >= fetchedTotal) {
      page.value = Math.ceil(fetchedTotal / pageSize) - 1
      void fetchJobs()
    }
  } catch (e) {
    if (!jobsGuard.isLatest(ticket)) return
    loadError.value = true
    ElMessage.error(getErrMessage(e, '岗位加载失败'))
  } finally {
    // 只有最新一次请求才有权结束 loading：旧请求先返回时若清掉 loading，
    // 用户会在仍在加载的列表上看到「空态/旧数据」一闪而过
    if (jobsGuard.isLatest(ticket)) loading.value = false
  }
}

async function fetchMeta() {
  const ticket = metaGuard.begin()
  try {
    // P2-08：元数据里的「招聘类型」计数必须与当前分栏口径一致 ——
    // 否则「全部国内」分栏会显示全局数字（分栏内实有 71 条社招，chips 却显示 1883，
    // 用户点进去会怀疑数据丢了或分页失效）。
    const res = await api.get('/api/jobs/meta', {
      params: { overseas: recruitType.value === 'OVERSEAS' },
    })
    if (!metaGuard.isLatest(ticket)) return
    meta.value = normalizeMeta(res)
  } catch {
    // 元数据加载失败不阻断主列表
  }
}

function applyFilters() {
  // 顶部「搜索」同时应用关键词与高级筛选面板里尚未生效的草稿改动
  copyDraftToApplied()
  page.value = 0
  fetchJobs()
}

/** N2：切换「隐藏已截止」——匹配模式下由 displayJobs 即时过滤，无需重新请求 */
function toggleHideExpired() {
  if (!matchActive.value) applyFilters()
}

/* ── 数据来源快捷筛选（v1.37.0）──
   多源聚合后来源数量上升（内置精选 + 公开 API + 可配置第三方渠道），
   用 chips 直选比下拉更直观，也让「岗位来自多个数据源」对用户可见。 */

/**
 * 海外 / 远程数据源品牌关键词。
 *
 * 仅作为**兜底**：优先使用后端声明的清单（适配器自己知道是不是海外源，新增海外源时
 * 前端零改动）；只有接口未返回该字段（老版本后端）时才回退到品牌名匹配。
 *
 * ⚠️ 兜底只覆盖品牌名，权威清单始终以后端 `meta.overseasSources` 为准。
 * v1.89.0 同步为现役 5 源：下线了 Arbeitnow / Jobicy / Himalayas，
 * 同时补上此前漏掉的 WeWorkRemotely / HN Who is hiring / 科技公司官方板
 * ——旧清单既指向已下线的品牌，也漏了 3 个现役源，兜底路径会把它们错判成国内源。
 */
const OVERSEAS_SOURCE_MARKERS = [
  'RemoteOK',
  'Remotive',
  'WeWorkRemotely',
  'HN Who is hiring',
  '科技公司官方板',
]

const overseasSet = computed(() => new Set(meta.value.overseasSources || []))

function isOverseasSource(s: string): boolean {
  if (overseasSet.value.size) return overseasSet.value.has(s)
  return OVERSEAS_SOURCE_MARKERS.some((m) => s.includes(m))
}

/**
 * 当前分栏下应当展示的来源 chips（v1.39.0）。
 *
 * 国内分栏隐藏海外源、海外分栏隐藏国内源。否则会出现死路：国内分栏已经带
 * `overseas=false`，此时点一个海外来源 chip 必然一条都筛不出来，
 * 用户只会认为「这个数据源没数据」。
 */
const visibleSources = computed(() => {
  const all = meta.value.sources || []
  const wantOverseas = recruitType.value === 'OVERSEAS'
  return all.filter((s) => isOverseasSource(s) === wantOverseas)
})

/**
 * 分栏角标数量。
 *
 * 收藏看收藏数、「海外远程」看后端给的海外岗位数（虚拟分栏在 recruitCounts 里没有对应项），
 * 其余按 recruitType 查计数表——新增「兼职」「海外远程」时无需再写分支逻辑。
 */
function tabCount(value: string): number {
  if (value === 'FAVORITE') return favCount.value
  if (value === 'OVERSEAS') return meta.value.overseasCount || 0
  return recruitCounts.value[value] || 0
}

/** 来源名缩短：chips 只保留核心品牌词（「RemoteOK 全球远程」→「RemoteOK」） */
function shortSource(s: string): string {
  return s.split(/\s+/)[0] || s
}

/** 点击来源 chip：再点一次取消该来源筛选（「全部」chip 传空串） */
function pickSource(s: string) {
  source.value = s !== '' && s === source.value ? '' : s
  draftSource.value = source.value
  page.value = 0
  fetchJobs()
}

function switchTab(value: string) {
  recruitType.value = value
  // 跨「国内 ↔ 海外」分栏时清掉来源筛选：原来的来源在新分栏里已被隐藏，
  // 留着会让请求带上一个查不到数据的 source 参数（表现为「空列表但没有任何提示」）
  if (source.value && isOverseasSource(source.value) !== (value === 'OVERSEAS')) {
    source.value = ''
  }
  if (value === 'FAVORITE') {
    loadFavorites()
  } else {
    applyFilters()
  }
  // P2-08：分栏变了，招聘类型计数要按新口径重新取（国内 ↔ 海外口径不同）
  fetchMeta()
}

function goPage(p: number) {
  // C5：页码必须收敛到 [0, totalPages-1]——筛选后总数变少时，
  // 旧的页码会让用户停在「第 4 / 3 页」且列表空白
  const target = Math.min(Math.max(0, Math.trunc(p)), totalPages.value - 1)
  if (target === page.value) return
  page.value = target
  fetchJobs()
}

const jumpError = ref('')

function onJumpPage() {
  const t = jumpPage.value
  jumpError.value = ''
  if (typeof t !== 'number' || !Number.isFinite(t) || !Number.isInteger(t) || t < 1 || t > totalPages.value) {
    jumpError.value = `页码超出范围：当前共 1-${totalPages.value} 页，请输入该区间内的整数页码`
    ElMessage.warning(jumpError.value)
    return
  }
  if (t - 1 === page.value) {
    jumpError.value = `你已经在第 ${page.value + 1} 页了，无需重复跳转`
    ElMessage.info(jumpError.value)
    return
  }
  goPage(t - 1)
  jumpPage.value = null
}

/**
 * 手动刷新（P2-03，2026-10-30 质量循环；v1.94.0 体验审计二轮 #1 补等待反馈）。
 *
 * <p>后端已改为异步：POST 立刻返回 202 + 状态，真正的抓取/入库在后台跑。
 * 这里轮询 `/api/jobs/refresh/status` 直到 DONE / FAILED / BUSY，再重新拉列表。
 *
 * <p>为什么不再等单个 120s 请求：多源抓取 + AI 分类可能远超 120s，
 * 同步接口超时后后端仍在跑，用户重试又撞上「刷新中」——看起来永远失败。
 *
 * <p>v1.94.0：等待期间显示已用时长（此前只有一个静止的「刷新中...」，用户以为卡死）；
 * 超过 8s 出现「停止等待」——停止的只是前端轮询，后端任务继续执行，文案如实告知。
 */
async function refreshData() {
  refreshing.value = true
  refreshCancelled.value = false
  refreshElapsedSec.value = 0
  const refreshStartedAt = Date.now()
  if (refreshTimer) clearInterval(refreshTimer)
  refreshTimer = setInterval(() => {
    refreshElapsedSec.value = Math.floor((Date.now() - refreshStartedAt) / 1000)
  }, 1000)
  try {
    const started = await api.post('/api/jobs/refresh', null, { timeout: 30000 }) as unknown as RefreshStatus
    let state = started?.state || 'RUNNING'
    // 最多轮询 100 次 × 3s = 5 分钟；超时后如实提示「仍在进行」，不谎报成功
    for (let i = 0; i < 100 && (state === 'RUNNING' || state === 'IDLE'); i++) {
      await new Promise((resolve) => setTimeout(resolve, 3000))
      if (refreshCancelled.value) break
      const s = await api.get('/api/jobs/refresh/status') as unknown as RefreshStatus
      state = s?.state || 'RUNNING'
    }
    if (refreshCancelled.value) {
      ElMessage.info('已停止等待：刷新仍在后台进行，完成后数据会自动更新')
    } else if (state === 'DONE') {
      ElMessage.success('岗位数据已刷新')
    } else if (state === 'FAILED') {
      ElMessage.warning('刷新失败，请稍后重试')
    } else {
      ElMessage.info('刷新仍在进行中，列表会稍后自动更新')
    }
    await Promise.all([fetchJobs(), fetchMeta()])
  } catch (e) {
    ElMessage.error(getErrMessage(e, '刷新失败，请稍后重试'))
  } finally {
    if (refreshTimer) {
      clearInterval(refreshTimer)
      refreshTimer = null
    }
    refreshing.value = false
  }
}

/** 用户主动停止等待：只终止前端轮询，后端任务继续（与 useAiWait 的「停止等待」同一语义） */
function stopRefreshWait() {
  refreshCancelled.value = true
}

/** 刷新任务状态（与后端 JobAgentService.RefreshStatus 对应） */
interface RefreshStatus {
  state?: 'IDLE' | 'RUNNING' | 'DONE' | 'FAILED' | 'BUSY'
  error?: string
}

/**
 * 岗位数据可信度标注（竞品清单 #22）。
 *
 * 只把**来源事实**摆出来（它是官方接口还是社区发帖、有没有直达申请链接），
 * 不生成任何「信任分」——本平台没有能力核实岗位真伪，打分即臆造。
 * 判定逻辑全部在 utils/jobTrust.ts 的纯函数里，这里只管取值给模板用。
 */
function trustOf(job: Pick<JobPosting, 'platform' | 'applyUrl'>): JobTrust {
  return jobTrust(job.platform, job.applyUrl)
}

/**
 * 岗位内容体检（v1.86.0）。
 *
 * 与 `trustOf` 的分工：`trustOf` 回答「这条岗位从哪来」，
 * 这里回答「描述 / 要求这两段第三方文本里有没有肉眼看不见、或明显不合常理的表述」。
 * 同样不产出可信度分 —— 规则全在 utils/jobPostingScan.ts，这里只负责在打开详情时跑一遍。
 */
const detailScan = computed<ScanReport | null>(() =>
  detail.value ? scanJobPosting(detail.value) : null,
)

/**
 * 岗位有效期。文案唯一来源是 `jobFreshness`——列表卡片与详情抽屉必须走同一条规则，
 * 否则会出现「卡片说长期有效、抽屉说以企业官网为准」的自相矛盾。
 */
function freshnessOf(job: Pick<JobPosting, 'deadline' | 'platform'>): Freshness {
  return jobFreshness(job.deadline, new Date(), classifySource(job.platform))
}

/** 截止状态的强调样式（纯视觉，不产出任何文案断言） */
function deadlineClassOf(job: Pick<JobPosting, 'deadline' | 'platform'>): string {
  const f = freshnessOf(job)
  if (f.daysLeft === null) return ''
  if (f.daysLeft < 0) return 'closed'
  return f.urgent ? 'urgent' : ''
}

function formatTime(iso: string): string {
  return new Date(iso).toLocaleString('zh-CN', { hour12: false })
}

onMounted(() => {
  // P3-04：登录后回到 /jobs 时优先恢复登录前的筛选与页码
  const restored = restoreSnapshotIfAny()
  if (!restored && typeof route.query.tab === 'string') recruitType.value = route.query.tab
  fetchJobs()
  fetchMeta()
  // 收藏数据用于提醒横幅与 Tab 计数（失败静默，不阻断岗位列表）
  loadFavorites()
})
</script>

<style scoped>
.jobs-page {
  max-width: 1080px;
  margin: 0 auto;
  padding: 32px 20px 60px;
}

.overseas-type-note { flex-basis: 100%; width: 100%; margin: 8px 0 0; font-size: 12px; line-height: 1.6; color: var(--c-text-secondary); }
.filter-chips {
  display: flex;
  gap: 8px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}

.filter-chips button {
  padding: 8px 18px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-full);
  background: transparent;
  cursor: pointer;
  font-size: 14px;
  color: var(--c-text);
  transition: color 0.2s, background-color 0.2s, border-color 0.2s, box-shadow 0.2s, transform 0.2s, opacity 0.2s;
}

.filter-chips button.active {
  background: var(--brand-primary);
  border-color: var(--brand-primary);
  color: var(--c-on-primary);
}

.tab-count {
  display: inline-block;
  margin-left: 4px;
  font-size: 12px;
  opacity: 0.8;
}

/* ── 收藏截止提醒横幅（v1.23.3）──
 * v1.39.0：配色改用语义令牌。此前写死 #fef2f2 / #991b1b / #dc2626，
 * 在暗色主题下会变成「浅粉底 + 深红字」贴在深色页面上，与整页主题冲突
 * （违反设计系统「Page Theme Lock」：同一页面不允许出现反色区块）。 */
.ddl-banner {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 16px;
  margin-bottom: 16px;
  background: var(--c-danger-light);
  border: 1px solid var(--c-danger);
  border-radius: var(--radius-lg);
  flex-wrap: wrap;
}
.ddl-banner-icon {
  font-size: 16px;
  flex-shrink: 0;
}
.ddl-banner-text {
  flex: 1;
  min-width: 200px;
  font-size: 13px;
  color: var(--c-danger);
  line-height: 1.5;
}
.ddl-banner-action {
  padding: 6px 14px;
  border: none;
  border-radius: var(--radius-md);
  background: var(--c-danger);
  color: #fff;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;
  transition: filter var(--transition-fast);
}
.ddl-banner-action:hover {
  filter: brightness(0.92);
}

/* ── 岗位收藏按钮（v1.23.3）── */
.fav-btn {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-full);
  background: transparent;
  color: var(--c-text-secondary);
  cursor: pointer;
  transition: color 0.2s, background-color 0.2s, border-color 0.2s, box-shadow 0.2s, transform 0.2s, opacity 0.2s;
}

/* 触控目标 ≥44px（DESIGN.md §3），但不放大视觉尺寸 ——
   30px 图标外扩 7px 热区，卡片布局不变，手指命中率达标。 */
.fav-btn::before {
  content: '';
  position: absolute;
  inset: -7px;
  border-radius: var(--radius-full);
}
.fav-btn:hover {
  color: var(--c-danger);
  border-color: var(--c-danger);
  background: var(--c-danger-light);
}
.fav-btn.active {
  color: var(--c-danger);
  border-color: var(--c-danger);
  background: var(--c-danger-light);
}

.filter-card {
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
  padding: 16px;
  margin-bottom: 20px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.filter-row {
  display: flex;
  gap: 10px;
  flex-wrap: wrap;
  align-items: center;
}

.adv-filter-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 8px 12px;
  border-radius: var(--radius-md);
  border: 1px solid var(--c-border);
  background: transparent;
  color: var(--c-text);
  font-size: 13px;
  cursor: pointer;
  transition: border-color var(--transition-fast), color var(--transition-fast);
}
.adv-filter-toggle:hover,
.adv-filter-toggle.open,
.adv-filter-toggle.active {
  border-color: var(--brand-primary);
  color: var(--brand-primary);
}
.adv-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: var(--radius-full);
  background: var(--brand-primary);
  color: var(--c-on-primary);
  font-size: 11px;
  font-weight: 600;
}
.adv-filter-panel {
  margin-top: 4px;
  padding-top: 10px;
  border-top: 1px dashed var(--c-border);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.filter-input {
  flex: 1;
  min-width: 130px;
  padding: 9px 12px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: var(--c-bg-alt);
  color: var(--c-text);
  font-size: 14px;
  outline: none;
}

.filter-input:focus {
  border-color: var(--brand-primary);
}

.filter-input.search {
  flex: 2;
}

/* P2-16：598px 这类窄断点下，搜索框与「数据更新于…」挤在一行会把 placeholder 裁掉。
   搜索框独占一行、地点行纵向排列，保证文案完整可读。 */
@media (max-width: 640px) {
  .filter-input.search {
    flex: 1 1 100%;
    min-width: 100%;
  }
  .location-row {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }
  .location-row .update-hint {
    order: 3;
  }
}

/* N2：「隐藏已截止」开关（默认勾选） */
.hide-expired-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 0 4px;
  font-size: 13px;
  color: var(--c-text-secondary);
  white-space: nowrap;
  cursor: pointer;
  user-select: none;
}
.hide-expired-toggle input {
  width: 15px;
  height: 15px;
  accent-color: var(--brand-primary);
  cursor: pointer;
}

/* 触控目标（阶段三实测 375/414/768）：开关 21px、申请按钮 37px，均低于 48px 口径。
 * 只在窄屏/触控场景补偿，桌面保持紧凑密度。 */
@media (max-width: 1180px) {
  .hide-expired-toggle {
    min-height: 48px;
  }
  .apply-btn {
    display: inline-flex;
    align-items: center;
    min-height: 48px;
  }
  .refresh-btn,
  .source-chip {
    display: inline-flex;
    align-items: center;
    min-height: 48px;
  }
  /* 平板档筛选 chips 实测 37px、筛选项 36–38px，一并抬到 48px */
  .filter-chips button {
    display: inline-flex;
    align-items: center;
    min-height: 48px;
  }
  .filter-input {
    min-height: 48px;
  }
  /* 卡片收藏按钮实测 30×30（仅 1024 平板档暴露，移动端布局不渲染该按钮） */
  .fav-btn {
    width: 48px;
    height: 48px;
  }
}

.location-row {
  justify-content: space-between;
}

.update-hint {
  font-size: 12px;
  color: var(--c-text-secondary);
}

.refresh-btn {
  padding: 8px 14px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--c-text);
  cursor: pointer;
  font-size: 13px;
  white-space: nowrap;
}

.refresh-btn:hover:not(:disabled) {
  border-color: var(--brand-primary);
  color: var(--brand-primary);
}

/* 刷新等待反馈条（体验审计二轮 #1）：与 .ddl-banner 同族的轻量提示条 */
.refresh-wait {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 12px;
  border: 1px dashed var(--c-border);
  border-radius: var(--radius-md);
  background: var(--c-bg-alt);
  font-size: 13px;
  color: var(--c-text-secondary);
  flex-wrap: wrap;
}

.refresh-wait b {
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
  color: var(--c-text);
}

.refresh-cancel {
  padding: 4px 12px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--c-text-secondary);
  font-size: 13px;
  cursor: pointer;
  white-space: nowrap;
  transition: color var(--transition-fast), border-color var(--transition-fast);
}

.refresh-cancel:hover {
  color: var(--c-text);
  border-color: var(--c-text-tertiary);
}

/* ── 数据来源快捷筛选 chips（v1.37.0）── */
.source-row {
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding-top: 4px;
  border-top: 1px dashed var(--c-border);
  margin-top: 4px;
}

.source-label {
  font-size: 13px;
  font-weight: 600;
  color: var(--c-text-tertiary);
  white-space: nowrap;
}

/* 分栏口径说明（v1.106.1） */
.overseas-note {
  margin: 2px 0 10px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--c-text-tertiary);
}

.source-chip {
  padding: 5px 12px;
  font-family: var(--font-sans);
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text-secondary);
  background: var(--c-bg-alt);
  border: 1px solid transparent;
  border-radius: var(--radius-full);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  white-space: nowrap;
}

.source-chip:hover {
  color: var(--brand-primary);
  border-color: var(--brand-primary-200);
}

.source-chip.active {
  color: var(--c-on-primary);
  background: var(--brand-primary);
  border-color: var(--brand-primary);
  font-weight: 600;
}

/* 海外 / 远程来源：选中时用赭石橙区分，避免与国内来源混淆 */
.source-chip.overseas.active {
  background: var(--brand-accent);
  border-color: var(--brand-accent);
}

.source-chip.overseas:not(.active) {
  color: var(--brand-accent);
  background: var(--brand-accent-light);
}

.job-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

/* 搜索清除按钮：与输入框同一行，不占额外高度 */
.search-clear {
  flex: 0 0 auto;
  padding: 8px 12px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: var(--c-surface);
  color: var(--c-text-secondary);
  font-size: 13px;
  cursor: pointer;
}
.search-clear:hover { color: var(--c-text); border-color: var(--brand-primary-200); }

/* 结果计数：搜索结果不足一页时也保留「共 N 条」。
   min-height 与 13px 字号的行高对齐，保证「占位 → 有数字」不发生高度变化。 */
.list-summary {
  margin: 0 0 10px;
  font-size: 13px;
  line-height: 20px;
  min-height: 20px;
  color: var(--c-text-secondary);
}
.summary-placeholder { display: inline-block; }
.list-summary b { color: var(--c-text); }

/* 岗位卡：容器本身不可点（无 role/tabindex），可点性由标题按钮的 ::after 覆盖层承担。
   position: relative 是覆盖层的定位上下文 —— 桌面端铺满整卡，移动端由 .job-card-main 接管。 */
.job-card {
  position: relative;
  display: flex;
  justify-content: space-between;
  gap: var(--space-md);
  /* 与骨架卡同高：加载完成时卡片高度不变化（CLS 修复的配对约束） */
  min-height: 120px;
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
  padding: 18px 20px;
  cursor: pointer;
  transition: box-shadow var(--transition-base), transform var(--transition-base),
    border-color var(--transition-base), background-color var(--transition-base);
}

/* 键盘焦点环画在整卡外沿：焦点在标题按钮上，但视觉反馈应作用于用户感知的「整卡」。
   :has() 不支持时由下面的 .job-title-btn:focus-visible 兜底（退化到按钮自身描边）。 */
.job-card:has(.job-title-btn:focus-visible) {
  outline: 2px solid var(--brand-primary);
  outline-offset: 2px;
}

.job-card:hover {
  box-shadow: var(--shadow-lg);
  transform: translateY(-2px);
}

/* 按下反馈：撤销上浮 + 描边加深 + 底色。
   不用 scale(0.98) —— 整宽大卡缩放会让文字重排发虚，按下要的是「被按住」而非「变小」。 */
.job-card:has(.job-title-btn:active) {
  transform: none;
  border-color: var(--brand-primary);
  background: var(--c-bg-alt);
}

.job-card-main {
  flex: 1;
  min-width: 0;
}

.job-card-header {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  align-items: baseline;
}

/* 标题作为整卡触发器：真 <button>（语义正确、天然键盘可达、无需 role/tabindex 补丁）。
   外层 h3 只提供标题导航语义，视觉由按钮承担。 */
.job-title {
  margin: 0;
  min-width: 0;
  font: inherit;
}

.job-title-btn {
  all: unset;
  cursor: pointer;
  font: 600 var(--font-size-md)/1.4 var(--font-title);
  color: var(--c-text);
  /* 长标题在 375px 窄屏必须能断行，不能把 job-salary 挤出卡片 */
  overflow-wrap: anywhere;
}

.job-title-btn:focus-visible {
  outline: 2px solid var(--brand-primary);
  outline-offset: 2px;
  border-radius: var(--radius-sm);
}

/* 点击热区：伪元素铺满整卡。它是**标题按钮**的伪元素，按钮并不是其它控件的祖先，
   所以「交互控件嵌套」从结构上不存在，不依赖 @click.stop 打补丁。 */
.job-title-btn::after {
  content: '';
  position: absolute;
  inset: 0;
  z-index: 0;
  /* 覆盖层不可见，只承担点击热区；不设圆角 —— 命中四角差几像素无所谓，
     而「继承父级圆角」的写法会被设计门禁判成非令牌圆角。 */
}

/* 卡内**独立控件**抬到覆盖层之上，否则点收藏/地图/申请会落到覆盖层、变成打开详情。
   注意只抬控件本身，不要抬整个侧栏：侧栏整块加 z-index 会把它内部的空白区域
   也变成「点不动」的死区，反而缩小了卡片的热区。 */
.job-card-side .fav-btn,
.job-card-side .apply-btn,
.meta-item .map-open {
  position: relative;
  z-index: 1;
}

.job-salary {
  color: var(--c-success);
  font-weight: 600;
  font-size: 15px;
  white-space: nowrap;
}

/* 「面议 / 薪资保密」等非数字薪资降级展示：同尺寸但次级色，不与真实薪资抢层级 */
.job-salary.is-negotiable {
  color: var(--c-text-tertiary);
  font-weight: 500;
  font-size: 14px;
}

.job-company {
  margin-top: 4px;
  font-size: 14px;
  color: var(--c-text-secondary);
}

.job-meta {
  margin-top: 8px;
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
  font-size: 13px;
  color: var(--c-text-tertiary);
}

/* 元信息条目：图标与文字横向对齐（图标改 SVG 后需要显式对齐） */
.meta-item {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.meta-icon {
  width: 13px;
  height: 13px;
  flex: none;
}

.job-tags {
  margin-top: 10px;
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}

.tag {
  padding: 2px 10px;
  border-radius: var(--radius-full);
  font-size: 12px;
  background: var(--brand-primary-50);
  color: var(--brand-primary); /* I3：标签回归品牌色 */
}

.tag-source {
  background: var(--c-success-light);
  color: var(--c-success);
}

.job-card-side {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  justify-content: space-between;
  gap: 10px;
}

.deadline {
  font-size: 12px;
  color: var(--c-text-secondary);
  white-space: nowrap;
}

.deadline.urgent {
  color: var(--c-danger);
  font-weight: 600;
}

.deadline.closed {
  color: var(--c-text-quaternary);
  text-decoration: line-through;
}

.apply-btn {
  padding: 7px 16px;
  border-radius: var(--radius-md);
  border: 1px solid var(--brand-primary);
  color: var(--brand-primary);
  font-size: 13px;
  text-decoration: none;
  white-space: nowrap;
  transition: color 0.2s, background-color 0.2s, border-color 0.2s, box-shadow 0.2s, transform 0.2s, opacity 0.2s;
}

.apply-btn:hover {
  background: var(--brand-primary);
  color: var(--c-on-primary);
}

.apply-btn.primary {
  background: var(--brand-primary);
  color: var(--c-on-primary);
}

/* 已加入投递计划：收敛为完成态，不再可点 */
.apply-btn.done {
  border-color: var(--c-border-strong);
  color: var(--c-text-tertiary);
  background: var(--c-bg-alt);
  cursor: default;
}

/* 加入成功后的次要引导入口 */
.apply-btn.ghost {
  border-color: var(--c-border-strong);
  color: var(--c-text-secondary);
}

/* ── 加载骨架（v1.80.0）──
   形状与岗位卡片同构：标题行 / 公司行 / 元信息行，
   加载完成时内容落位不跳动（比转圈更快的主观感知）。 */
.jobs-skeleton {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 4px 0;
}

.list-summary.is-loading {
  color: var(--brand-primary);
  font-weight: 500;
}
.jobs-stale-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 12px;
  padding: 10px 14px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: var(--c-bg-alt);
  font-size: 13px;
  color: var(--c-text-secondary);
}

.sk-card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  /* 与真实岗位卡同高同内边距：骨架被真实卡片替换时高度不变，避免整页下推 */
  min-height: 120px;
  padding: 18px 20px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
  background: var(--c-surface);
}

.sk-meta {
  display: flex;
  gap: 14px;
  margin-top: 2px;
}

@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}

.empty-state {
  text-align: center;
  padding: 60px 0;
  color: var(--c-text-secondary);
}

.pagination {
  margin-top: 24px;
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  align-items: center;
  gap: 10px 14px;
}
.page-buttons {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  align-items: center;
  gap: 8px;
}
.jump-error { flex-basis: 100%; margin: 0; text-align: center; font-size: 12px; color: var(--c-danger); }

.pagination button {
  padding: 8px 14px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--c-text);
  cursor: pointer;
}

.pagination button:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.page-info {
  font-size: 13px;
  color: var(--c-text-secondary);
}

.page-jump {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--c-text-secondary);
}

.page-jump input {
  width: 56px;
  padding: 6px 8px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--c-text);
  text-align: center;
}

.modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(0, 0, 0, 0.45);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 1000;
  padding: 20px;
}

.modal-card {
  position: relative;
  background: var(--c-surface);
  border-radius: var(--radius-xl);
  max-width: 640px;
  width: 100%;
  max-height: 82vh;
  overflow-y: auto;
  padding: 28px;
}

.modal-close {
  position: absolute;
  top: 14px;
  right: 16px;
  /* R10-F13：emoji「×」换成内联 SVG 后需显式居中（原先靠 font-size 排版） */
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: 24px;
  border: none;
  background: none;
  cursor: pointer;
  color: var(--c-text-secondary);
}

.detail-title {
  font-size: 20px;
  font-weight: 700;
  padding-right: 30px;
}

.detail-sub {
  margin-top: 6px;
  color: var(--c-success);
  font-weight: 600;
}

.detail-meta {
  margin-top: 12px;
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
  font-size: 13px;
  color: var(--c-text-tertiary);
}

/* 图标与文字垂直居中、留 4px 间距（与 ResumeHistoryView 的 .meta-time 同一形态） */
.detail-meta span {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

/* v1.77.1：详情面板的地图入口单独占一行 —— 它带「在地图中搜索」前缀与三个底图链接，
   塞进 .detail-meta 会被 14px gap 的 flex 行挤成两行 */
.detail-map {
  display: flex;
  margin-top: 8px;
}

.detail-block {
  margin-top: 18px;
}

.detail-block h4 {
  font-size: 15px;
  margin-bottom: 8px;
  color: var(--c-text);
}

.pre-wrap {
  white-space: pre-wrap;
  line-height: 1.7;
  font-size: 14px;
  color: var(--c-text-secondary);
}

.detail-footer {
  margin-top: 22px;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.fade-in-up {
  animation: fadeInUp 0.3s ease;
}

@keyframes fadeInUp {
  from {
    opacity: 0;
    transform: translateY(8px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@media (max-width: 640px) {
  .job-card {
    flex-direction: column;
  }

  /* 移动端卡片变高：覆盖层若仍铺满整卡，底部留白会变成大面积误触区，
     且会把「收藏/申请」压在同一热区里。故把定位上下文换成内容区，
     覆盖层只覆盖标题+元信息，侧栏控件完全在热区之外。 */
  .job-card-main {
    position: relative;
  }

  .job-card-side {
    flex-direction: row;
    align-items: center;
    width: 100%;
    justify-content: space-between;
    gap: 12px;
  }

  /* v1.97.0：移动端把「长期有效 / 截止日期」贴着收藏按钮左对齐、占据剩余宽度。
     此前它被 space-between 放在正中间，两侧留白不等、看起来像悬空的孤立文案；
     左对齐后卡片底部形成「[收藏] 状态 …… [立即申请]」的清晰分组。 */
  .job-card-side .deadline {
    flex: 1;
    text-align: left;
  }

  /* 移动端触控目标提到 48px（DESIGN.md：阶段五起移动端 48px） */
  .fav-btn {
    width: 34px;
    height: 34px;
  }

  .fav-btn::before {
    inset: -7px;
  }

  .apply-btn {
    min-height: 48px;
    display: inline-flex;
    align-items: center;
  }
}
.match-panel { flex-direction: column; align-items: stretch; gap: 8px; }
.match-panel .filter-input.ta { resize: vertical; min-height: 68px; line-height: 1.6; font-family: inherit; }
.match-actions { display: flex; gap: 8px; align-items: center; }
.tag-match { color: var(--brand-primary); border-color: var(--brand-primary); font-weight: 600; }
.tag-skill { color: var(--c-info); border-color: var(--c-info); }
/* 短板：信息性弱化展示（不用警示色——「缺」是待补项，不是错误） */
.tag-miss { color: var(--c-text-tertiary); border-color: var(--c-border); background: transparent; }

/* 数据可信度标注（#22）：来源类型用中性色如实陈述，不用「可信/不可信」的暗示色。
   「无直达入口」用 warning 色——它确实需要用户多走一步，属于有用的提醒而非指控。 */
.tag-trust { color: var(--c-text-secondary); border-color: var(--c-border); background: transparent; }
.tag-trust-warn { color: var(--c-warning); border-color: var(--c-warning-border); }

/* 详情弹窗里的「数据来源说明」区块 */
.trust-block .trust-rows { display: flex; flex-direction: column; gap: 10px; }
.trust-row { display: flex; gap: 12px; align-items: flex-start; font-size: 13px; }
.trust-key { flex: 0 0 68px; color: var(--c-text-tertiary); }
.trust-val { flex: 1; color: var(--c-text); display: flex; flex-wrap: wrap; gap: 8px; align-items: baseline; }
.trust-note { color: var(--c-text-tertiary); font-size: 12px; line-height: 1.6; }
.trust-warn {
  margin: 12px 0 0;
  padding: 10px 12px;
  border-radius: var(--radius-md);
  background: var(--c-warning-light);
  color: var(--c-text-secondary);
  font-size: 13px;
  line-height: 1.7;
}

.inline-heart {
  vertical-align: -2px;
  margin: 0 2px;
  color: var(--c-danger);
}

.adv-filter-tip { margin: 0 0 10px; font-size: 12px; color: var(--c-text-tertiary); line-height: 1.6; }
.adv-apply-bar { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; margin-top: 12px; }
.adv-apply-status { font-size: 12px; color: var(--c-text-tertiary); line-height: 1.5; }
.adv-apply-status.is-pending { color: var(--c-warning); font-weight: 600; }
.active-filter-bar { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; margin-top: 12px; font-size: 12px; }
.active-filter-label { color: var(--c-text-secondary); }
.active-filter-chip {
  display: inline-flex; align-items: center; gap: 4px;
  padding: 4px 10px; border-radius: var(--radius-full);
  border: 1px solid var(--brand-primary-200); background: var(--brand-primary-50);
  color: var(--brand-primary); font-size: 12px; cursor: pointer;
}
.tag { white-space: nowrap; }
/* 覆盖 workspace.css 的 `.filter-chips button { flex:1 1 92px; white-space:normal }`：
   该全局规则会把「定向专项 / 我的收藏」挤成两行断字。胶囊按钮应整粒换行、文字不断行。 */
.jobs-page .filter-chips { flex-wrap: wrap; }
.jobs-page .filter-chips button { white-space: nowrap; flex: 0 0 auto; }
.match-error { margin: 8px 0 0; font-size: 13px; color: var(--c-danger); line-height: 1.5; }
.apply-btn.is-fav-on { border-color: var(--brand-primary); color: var(--brand-primary); }

@media (max-width: 640px) {
  .jobs-page { padding: 16px 12px 36px; }
  .pagination { gap: 8px; margin-top: 16px; }
  .page-buttons { gap: 6px; }
  .pagination button { padding: 8px 10px; font-size: 12px; min-height: 40px; }
  .pagination .pg-edge { display: none; }
  .page-info { font-size: 12px; }
  .page-jump { font-size: 12px; gap: 4px; }
  .page-jump input { width: 48px; padding: 5px 4px; }
}

/* v2.3.0（M09）：匹配推荐引导闭环 */
.match-guide {
  margin-top: 8px;
  padding: 10px 12px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--c-text-secondary);
  background: var(--c-bg-alt);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-md);
}
.match-guide p { margin: 0 0 8px; }
.match-guide-actions { display: flex; flex-wrap: wrap; gap: 8px; }
</style>
