<template>
  <div class="admin-page">
    <WorkspaceLead chapter="运营工具" title="管理后台" scene="plan"
      summary="查看数据源状态、岗位与用户信息，跟踪系统用量。">
      <button class="btn-refresh-all" :disabled="refreshing || overview?.refreshing" @click="doRefresh">
        <span v-if="refreshing" class="spinner" />
        {{ refreshing ? `刷新中…${refreshElapsed > 0 ? ` ${refreshElapsed}s` : ''}` : '手动刷新岗位数据' }}
      </button>
    </WorkspaceLead>

    <nav class="admin-tabs">
      <button
        v-for="t in TABS"
        :key="t.k"
        class="tab-btn"
        :class="{ active: activeTab === t.k }"
        @click="switchTab(t.k)"
      >
        {{ t.l }}
        <span v-if="t.k === 'sources' && sources.length" class="tab-badge">{{ sources.length }}</span>
      </button>
    </nav>

    <!-- ══════════ 数据总览 ══════════ -->
    <section v-show="activeTab === 'overview'" class="panel">
      <div class="cards" v-if="!overviewError && !firstLoading">
        <div v-for="c in overviewCards" :key="c.label" class="stat-card" :class="c.tone">
          <div class="stat-value">{{ c.value }}</div>
          <div class="stat-label">{{ c.label }}</div>
        </div>
      </div>

      <div class="overview-meta">
        <span>最近数据更新：<b>{{ firstLoading ? '加载中…' : fmtDate(overview?.lastRefreshedAt ?? null) }}</b></span>
        <span v-if="overview?.refreshing" class="badge-warn" role="status" aria-live="polite">
          刷新中…{{ refreshElapsed > 0 ? ` 已耗时 ${refreshElapsed}s` : '' }} · 可离开页面稍后回来查看
        </span>
        <span v-if="refreshResult" class="badge-ok">
          本次：新增 {{ refreshResult.inserted }} · 更新 {{ refreshResult.updated }} · 下架 {{ refreshResult.expired }}
        </span>
      </div>

      <!-- v1.106.1：首屏加载态。此前 onMounted 的请求还没回来时，
           「最近数据更新：—」+「暂无岗位数据」已经渲染出来（岗位库实际有 7000+ 条），
           空态与真实状态矛盾，用户只能手动切 tab 或点刷新才发现数据是有的。 -->
      <div v-if="firstLoading" class="overview-loading" role="status" aria-live="polite">
        <span class="sk-line"></span>
        <span class="sk-line short"></span>
        <p>正在加载数据总览…</p>
      </div>

      <!-- 总览加载失败：区分「服务不可用」与「暂无数据」（此前失败会退化为后者，误导运维） -->
      <div v-if="overviewError" class="overview-error" role="alert">
        <svg width="28" height="28" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M12 9v4 M12 17h.01 M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"
            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
        <p>数据总览加载失败，可能是后端正在启动或网络异常</p>
        <button class="btn-retry" type="button" @click="fetchOverview">重新加载</button>
      </div>

      <!-- 数据源告警横幅（v1.38.0）：某个源被上游停用或网络不可达时，
           此前只能靠「岗位总数慢慢变少」察觉，现在总览直接点出是哪个源、什么原因 -->
      <div v-if="sourceAlerts.length" class="alert-banner" role="alert">
        <span class="alert-icon" aria-hidden="true">!</span>
        <div class="alert-body">
          <b>{{ sourceAlerts.length }} 个数据源拉取异常</b>
          <ul class="alert-list">
            <li v-for="a in sourceAlerts" :key="a.platform">
              <span class="alert-src">{{ a.platform }}</span>
              <span class="alert-err">{{ a.lastError || '未知错误' }}</span>
              <span class="alert-times">连续失败 {{ a.consecutiveFailures }} 次 · {{ relativeTime(a.lastAttemptAt) }}</span>
            </li>
          </ul>
          <p class="alert-hint">
            上方异常已映射为运营可读原因（原始堆栈仅记录在服务端日志）。<b>影响范围</b>：该来源岗位停止更新（新岗位不会入库），库内已有的有效岗位仍可正常检索；不会影响登录、AI 分析与投递看板。
            系统会按退避策略自动重试（熔断中显示冷却倒计时）；也可切到「数据源」页点击「立即重试」立即拉取。若连续失败超过 24 小时，请按「升级路径」处理：先看错误摘要是否属上游改版/封禁 → 联系源站确认 → 仍不可用则在配置中停用该源并在运营记录中标注。
          </p>
        </div>
        <button class="alert-action" @click="switchTab('sources')">查看数据源</button>
      </div>

      <div class="chart-grid" v-if="!overviewError && !firstLoading">
        <!-- 数据源分布 -->
        <div class="chart-card">
          <h3>数据源分布 <span class="chart-hint">按有效岗位数排序</span></h3>
          <EmptyChart
            v-if="!sourceDist.length"
            text="暂无岗位数据"
            action-text="手动刷新岗位数据"
            :action-disabled="refreshing"
            @action="doRefresh"
          />
          <div v-else class="bar-list">
            <div v-for="s in sourceDist" :key="s.platform" class="bar-row">
              <span class="bar-name" :title="s.platform">{{ s.platform }}</span>
              <div class="bar-track">
                <div class="bar-fill" :style="{ width: barWidth(s.total, maxSourceTotal) }" />
                <div class="bar-fill active-part" :style="{ width: barWidth(s.active, maxSourceTotal) }" />
              </div>
              <span class="bar-value">{{ s.active }}<em v-if="s.inactive"> ({{ s.inactive }} 失效)</em></span>
            </div>
          </div>
        </div>

        <!-- 招聘类型分布 -->
        <div class="chart-card">
          <h3>招聘类型分布</h3>
          <EmptyChart
            v-if="!recruitDistList.length"
            text="暂无招聘类型分布"
            action-text="手动刷新岗位数据"
            :action-disabled="refreshing"
            @action="doRefresh"
          />
          <div v-else class="donut-wrap">
            <div class="donut" :style="donutStyle">
              <div class="donut-hole">
                <b>{{ activeJobsTotal }}</b>
                <span>有效岗位</span>
              </div>
            </div>
            <ul class="legend">
              <li v-for="(item, i) in recruitDistList" :key="item.key">
                <i :style="{ background: DONUT_COLORS[i % DONUT_COLORS.length] }" />
                <span>{{ recruitTypeLabel(item.key) }}</span>
                <b>{{ item.value }}</b>
              </li>
            </ul>
          </div>
        </div>
      </div>

      <!-- 近 7 天趋势 -->
      <div class="chart-card full" v-if="!overviewError">
        <h3>近 7 天新增趋势</h3>
        <div class="trend-legend">
          <span><i class="dot jobs" />新增岗位</span>
          <span><i class="dot users" />新增用户</span>
        </div>
        <EmptyChart
          v-if="!trend.length"
          text="暂无近 7 天趋势数据"
          action-text="手动刷新岗位数据"
          :action-disabled="refreshing"
          @action="doRefresh"
        />
        <div v-else class="trend-chart">
          <div v-for="d in trend" :key="d.date" class="trend-col">
            <div class="trend-bars">
              <div class="trend-bar jobs" :style="{ height: barHeight(d.jobs) }" :title="`新增岗位 ${d.jobs}`" />
              <div class="trend-bar users" :style="{ height: barHeight(d.users) }" :title="`新增用户 ${d.users}`" />
            </div>
            <span class="trend-label">{{ d.label }}</span>
            <span class="trend-num">{{ d.jobs }}/{{ d.users }}</span>
          </div>
        </div>
      </div>
    </section>

    <!-- ══════════ 数据源 ══════════ -->
    <section v-show="activeTab === 'sources'" class="panel">
      <div class="toolbar">
        <span class="tip">
          共 {{ sources.length }} 个来源，其中 {{ enabledCount }} 个已启用
          <template v-if="retiredSources.length">，{{ retiredSources.length }} 个已下线（存量不再更新，可清理）</template>。
          表内「有效 / 失效」为当前库中岗位数，「最近更新」反映该源最近一次成功写入的时间。
        </span>
        <label v-if="retiredSources.length" class="retired-toggle">
          <input type="checkbox" v-model="showRetired" /> 显示已下线来源
        </label>
        <button
          v-if="retiredSources.length"
          class="ghost-btn"
          :disabled="cleaningRetired"
          @click="cleanupRetired"
        >{{ cleaningRetired ? '清理中…' : '清理已下线来源' }}</button>
        <button class="ghost-btn" @click="fetchSources">刷新</button>
      </div>
      <LoadErrorState
        v-if="sourcesError"
        description="数据源列表没能取到，这不代表没有配置来源。请检查后端状态后重试。"
        @retry="fetchSources"
      />
      <div v-else class="table-wrap">
        <table class="data-table" v-loading="sourcesLoading">
          <thead>
            <tr>
              <th>数据来源</th><th>状态</th><th>最近拉取</th><th>有效</th><th>失效</th><th>总计</th><th>最近入库</th><th>说明 / 错误</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="s in visibleSources" :key="s.platform" :class="{ 'row-retired': s.retired }">
              <td class="strong">
                {{ s.platform }}
                <span v-if="s.overseas || isOverseas(s.platform)" class="pill accent">海外</span>
                <span v-if="s.retired" class="pill">已下线</span>
              </td>
              <td>
                <span :class="statusOf(s).cls">{{ statusOf(s).label }}</span>
                <!-- v1.107.0：被自动停用/隔离的源可人工立即重试，不必等冷却结束 -->
                <!-- v2.3.0（Q10）：普通拉取失败（如电鸭社区）同样给出「立即重试」，不再无路可走 -->
                <button
                  v-if="s.autoDisabled || s.circuitOpen || s.quarantined || (s.health && !s.health.healthy)"
                  class="link-btn"
                  :disabled="resettingPlatform === s.platform"
                  :title="s.health && !s.health.healthy ? '立即重新拉取该数据源（失败后按退避策略继续自动重试）' : '重置熔断/隔离并立即重新拉取'"
                  @click="resetSource(s)"
                >{{ resettingPlatform === s.platform ? '重置中…' : '立即重试' }}</button>
              </td>
              <td class="mono" :class="{ 'cell-error': s.health && !s.health.healthy }">{{ healthText(s) }}</td>
              <td>{{ s.active }}</td>
              <td>{{ Math.max(0, s.total - s.active) }}</td>
              <td>{{ s.total }}</td>
              <td class="mono">{{ relativeTime(s.lastUpdatedAt) }}</td>
              <td class="note">{{ noteText(s) }}</td>
            </tr>
            <tr v-if="!visibleSources.length"><td colspan="8" class="empty-cell">暂无数据源</td></tr>
          </tbody>
        </table>
      </div>
    </section>

    <!-- ══════════ 岗位数据 ══════════ -->
    <section v-show="activeTab === 'jobs'" class="panel">
      <div class="toolbar">
        <input v-model="jobKeyword" class="search-input" placeholder="搜索标题 / 公司 / 标签" @keyup.enter="searchJobs" />
        <select v-model="jobScope" class="select-input" @change="searchJobs">
          <option value="domestic">国内岗位</option>
          <option value="overseas">海外远程</option>
          <option value="all">全部范围</option>
        </select>
        <select v-model="jobSource" class="select-input" @change="searchJobs">
          <option value="">全部来源</option>
          <option v-for="s in sourceDist" :key="s.platform" :value="s.platform">{{ s.platform }}</option>
        </select>
        <select v-model="jobRecruitType" class="select-input" @change="searchJobs">
          <option value="">全部类型</option>
          <option v-for="t in RECRUIT_TYPES" :key="t.v" :value="t.v">{{ t.l }}</option>
        </select>
        <select v-model="jobActive" class="select-input" @change="searchJobs">
          <option value="">全部状态</option>
          <option value="true">仅有效</option>
          <option value="false">仅失效</option>
        </select>
        <button class="ghost-btn" @click="searchJobs">搜索</button>
        <button class="ghost-btn" @click="resetJobFilters">重置</button>
      </div>
      <div class="table-wrap">
        <table class="data-table" v-loading="jobsLoading">
          <thead>
            <tr><th>ID</th><th>标题</th><th>公司</th><th>地点</th><th>类型</th><th>来源</th><th>状态</th><th>截止</th><th>操作</th></tr>
          </thead>
          <tbody>
            <tr v-for="j in jobs" :key="j.id">
              <td class="mono">{{ j.id }}</td>
              <td class="ellipsis" :title="j.title">{{ j.title }}</td>
              <td class="ellipsis" :title="j.companyName">{{ j.companyName }}</td>
              <td>{{ j.location || '—' }}</td>
              <td>{{ recruitTypeLabel(j.recruitType) }}</td>
              <td>{{ j.platform }}</td>
              <td><span :class="j.active ? 'badge-ok' : 'badge-off'">{{ j.active ? '有效' : '失效' }}</span></td>
              <td>{{ j.deadline || '—' }}</td>
              <td class="ops">
                <button class="mini-btn" @click="toggleJob(j)">{{ j.active ? '下架' : '恢复' }}</button>
                <button class="mini-btn danger" @click="deleteJob(j)">删除</button>
              </td>
            </tr>
            <tr v-if="!jobs.length"><td colspan="9" class="empty-cell">暂无岗位</td></tr>
          </tbody>
        </table>
      </div>
      <div class="pager">
        <button class="ghost-btn" :disabled="jobPage <= 0" @click="jobPage--; fetchJobs()">上一页</button>
        <span>第 {{ jobPage + 1 }} 页 / 共 {{ Math.max(1, Math.ceil(jobsTotal / jobSize)) }} 页（{{ jobsTotal }} 条）</span>
        <button class="ghost-btn" :disabled="(jobPage + 1) * jobSize >= jobsTotal" @click="jobPage++; fetchJobs()">下一页</button>
      </div>
    </section>

    <!-- ══════════ 用户管理 ══════════ -->
    <section v-show="activeTab === 'users'" class="panel">
      <div class="toolbar">
        <input v-model="userKeyword" class="search-input" placeholder="搜索用户名 / 邮箱" @keyup.enter="searchUsers" />
        <button class="ghost-btn" @click="searchUsers">搜索</button>
        <span class="tip">禁用会持久保存（重启后仍生效），用于长期封禁</span>
        <span class="tip" title="管理员账号不支持在「个人中心 → 危险区」自助注销，避免误删管理入口；如需注销管理员账号，请先用其它管理员移除本账号管理员身份，或邮件联系 1181264839@qq.com 处理">管理员账号不支持自助注销，如需注销请邮件联系 1181264839@qq.com</span>
        <router-link to="/profile" class="ghost-btn self-pwd-link" title="在「个人中心 → 修改密码」凭原密码修改管理员自己的登录密码">修改我的管理员密码 →</router-link>
        <label class="tip test-filter-check">
          <input type="checkbox" v-model="excludeTestUsers" data-exclude-test-users @change="userPage = 0; fetchUsers()" />
          隐藏疑似测试账号<template v-if="excludeTestUsers && excludedTestCount > 0">（已隐藏 {{ excludedTestCount }} 个）</template>
        </label>
        <!-- v2.3.0（Q12/M10）：批量清理疑似测试账号（先预览数量与样例，二次确认后逐个删除并写审计） -->
        <button class="ghost-btn" :disabled="purgingTestUsers" data-purge-test-users @click="purgeTestUsers">
          {{ purgingTestUsers ? '清理中…' : '清理疑似测试账号' }}
        </button>
      </div>
      <div class="table-wrap">
        <table class="data-table" v-loading="usersLoading">
          <thead>
            <tr><th>ID</th><th>用户名</th><th>邮箱</th><th>注册时间</th><th>状态</th><th>操作</th></tr>
          </thead>
          <tbody>
            <tr v-for="u in users" :key="u.id">
              <td class="mono">{{ u.id }}</td>
              <td class="strong">{{ u.username }} <span v-if="isTestUsername(u.username)" class="test-tag" title="命名符合自动化测试账号特征">测试</span></td>
              <td>{{ u.email || '—' }}</td>
              <td class="mono">{{ fmtDate(u.createdAt) }}</td>
              <td><span :class="u.banned ? 'badge-off' : 'badge-ok'">{{ u.banned ? '已禁用' : '正常' }}</span></td>
              <td class="ops">
                <button class="mini-btn" :disabled="credentialLoadingId === u.id" data-credential-query title="查看该账号登录凭据状态（密码为 BCrypt 单向加密，任何角色都无法查看明文；遗忘密码请走「重置密码」）" @click="queryCredential(u)">凭据状态</button>
                <button v-if="!isSelf(u)" class="mini-btn" data-reset-password title="重置该用户密码并使其全部旧登录失效" @click="openResetPassword(u)">重置密码</button>
                <!-- v2.2.6（体验审计 P1）：代设邮箱——修复「未绑定邮箱→无法自助找回密码」闭环缺口 -->
                <button v-if="!isSelf(u)" class="mini-btn" data-set-email title="线下核实用户身份后，为其绑定邮箱（绑定后可用「用户名+注册邮箱」自助找回密码）" @click="openSetEmail(u)">{{ u.email ? '更换邮箱' : '设置邮箱' }}</button>
                <!-- P2-07：当前登录账号不给「禁用」入口——误点会立刻把自己锁在外面 -->
                <span v-if="isSelf(u)" class="tip" title="不能禁用当前登录的管理员账号">当前账号</span>
                <button v-else class="mini-btn" :class="{ danger: !u.banned }" @click="toggleBan(u)">{{ u.banned ? '解禁' : '禁用' }}</button>
                <button v-if="!isSelf(u)" class="mini-btn danger" :disabled="deletingUserId === u.id" @click="deleteTestUser(u)">
                  {{ deletingUserId === u.id ? '删除中…' : '删除' }}
                </button>
              </td>
            </tr>
            <tr v-if="!users.length"><td colspan="6" class="empty-cell">暂无用户</td></tr>
          </tbody>
        </table>
      </div>
      <div class="pager">
        <button class="ghost-btn" :disabled="userPage <= 0" @click="userPage--; fetchUsers()">上一页</button>
        <span>第 {{ userPage + 1 }} 页 / 共 {{ Math.max(1, Math.ceil(usersTotal / userSize)) }} 页（{{ usersTotal }} 条）</span>
        <button class="ghost-btn" :disabled="(userPage + 1) * userSize >= usersTotal" @click="userPage++; fetchUsers()">下一页</button>
      </div>
    </section>

    <!-- ══════════ 系统指标 ══════════ -->
    <section v-show="activeTab === 'metrics'" class="panel">
      <div class="metrics-scope-banner" role="note" data-metrics-scope-banner>
        <div>
          <strong>统计口径说明：</strong>本页「AI 调用次数 / 缓存命中」为<strong>自本实例启动以来的进程内实时计数</strong>（实例重启即清零，<template v-if="metrics?.startedAt">启动于 {{ fmtDate(metrics.startedAt) }}，已运行 {{ uptimeText }}；</template>不含重启前的历史累计）。
          下方「AI 用量」页签为数据库持久化的近 7/30/90 天审计记录，两者统计窗口不同因此数值可不一致。
        </div>
        <button type="button" class="ghost-btn" data-goto-ai-usage @click="switchTab('aiUsage')">查看持久化 AI 用量 →</button>
      </div>
      <div class="metrics-grid" v-if="metrics">
        <div class="metric-block">
          <h3>AI 调用次数</h3>
          <div class="metric-row" v-for="(v, k) in aiCalls" :key="k">
            <span>{{ aiLabel(String(k)) }}</span><b>{{ fmtMetric(v) }}</b>
          </div>
        </div>
        <div class="metric-block">
          <h3>缓存</h3>
          <div class="metric-row"><span>命中</span><b>{{ metrics.cache.hits }}</b></div>
          <div class="metric-row"><span>未命中</span><b>{{ metrics.cache.misses }}</b></div>
          <div class="metric-row"><span>命中率</span><b>{{ cacheHitRate }}</b></div>
          <div class="metric-row metric-sub"><span>RAG 检索缓存命中</span><b>{{ metrics.cache.searchCache?.hits ?? 0 }}</b></div>
          <div class="metric-row metric-sub"><span>RAG 检索缓存未命中</span><b>{{ metrics.cache.searchCache?.misses ?? 0 }}</b></div>
          <div class="metric-row metric-sub"><span>RAG 检索命中率</span><b>{{ searchCacheHitRate }}</b></div>
        </div>
        <div class="metric-block">
          <h3>SSE 流式连接</h3>
          <div class="metric-row"><span>并发上限</span><b>{{ metrics.sse.maxConcurrent }}</b></div>
          <div class="metric-row"><span>当前活跃</span><b>{{ metrics.sse.activeCount }}</b></div>
          <div class="metric-row"><span>水位</span><b>{{ sseUsage }}%</b></div>
        </div>
        <div class="metric-block">
          <h3>JVM 内存 (MB)</h3>
          <div class="metric-row"><span>已用</span><b>{{ metrics.jvm.usedMb }}</b></div>
          <div class="metric-row"><span>空闲</span><b>{{ metrics.jvm.freeMb }}</b></div>
          <div class="metric-row"><span>已分配</span><b>{{ metrics.jvm.totalMb }}</b></div>
          <div class="metric-row"><span>上限</span><b>{{ metrics.jvm.maxMb }}</b></div>
        </div>
      </div>
      <p v-else class="chart-empty">指标加载中…</p>
      <button class="ghost-btn" @click="fetchMetrics">刷新指标</button>
    </section>

    <!-- ══════════ AI 用量（v1.101.0，缺失功能清单 #12：per-user 用量统计） ══════════ -->
    <section v-show="activeTab === 'aiUsage'" class="panel">
      <div class="usage-toolbar">
        <label class="usage-days">
          统计窗口
          <select v-model.number="aiUsageDays" class="usage-days-select" @change="fetchAiUsage">
            <option :value="7">近 7 天</option>
            <option :value="30">近 30 天</option>
            <option :value="90">近 90 天</option>
          </select>
        </label>
        <button class="ghost-btn" :disabled="aiUsageLoading" @click="fetchAiUsage">刷新</button>
        <label class="usage-days test-filter-check">
          <input type="checkbox" v-model="excludeTestUsage" data-ai-usage-exclude-test @change="fetchAiUsage" />
          排除测试账号（默认）
        </label>
        <!-- v2.2.6（体验审计 P3）：口径徽标化——「数据库累计」与系统指标的「进程内实时」天然不一致，
             此前只是弱化的 tip 文案，运营人员易误读成"数据丢失" -->
        <span class="scope-badge" data-ai-usage-scope-badge>数据库累计 · 不受重启清零影响</span>
        <span class="tip">持久化审计记录<template v-if="excludeTestUsage && aiUsage?.excludedTestAccounts">；本次已排除 {{ aiUsage.excludedTestAccounts }} 个测试账号</template></span>
      </div>

      <LoadErrorState
        v-if="aiUsageError"
        :description="aiUsageErrorText || 'AI 用量统计没能取到，通常是服务暂时波动，稍后重试即可。'"
        @retry="fetchAiUsage"
      />

      <template v-else-if="aiUsage">
        <div class="metrics-grid">
          <div class="metric-block">
            <h3>总请求数</h3>
            <div class="usage-num num-display">{{ aiUsage.summary.totalRequests }}</div>
            <div class="metric-row metric-sub"><span>成功</span><b>{{ aiUsage.summary.successRequests }}</b></div>
            <div class="metric-row metric-sub"><span>失败</span><b>{{ aiUsage.summary.failedRequests }}</b></div>
            <div class="metric-row metric-sub"><span>成功率</span><b>{{ fmtMetric(aiUsage.summary.successRate) }}%</b></div>
          </div>
          <div class="metric-block">
            <h3>Token 总量</h3>
            <div class="usage-num num-display">{{ fmtTokens(aiUsage.summary.totalTokens) }}</div>
            <div class="metric-row metric-sub"><span>平均耗时</span><b>{{ fmtMetric(aiUsage.summary.avgMs) }} ms</b></div>
            <div class="metric-row metric-sub"><span>活跃用户</span><b>{{ aiUsage.summary.activeUsers }}</b></div>
          </div>
        </div>

        <h3 class="usage-h">用户用量排行榜（Top 20 · 按请求数）
          <span class="tip">「已注销用户 #ID」表示该账号已删除，历史用量记录仍会保留展示</span>
        </h3>
        <div v-if="aiUsage.leaderboard.length" class="usage-table-wrap">
          <table class="usage-table">
            <thead>
              <tr><th>#</th><th>用户</th><th>请求数</th><th>成功率</th><th>Token</th><th>平均耗时</th></tr>
            </thead>
            <tbody>
              <tr v-for="(r, i) in aiUsage.leaderboard" :key="r.userId">
                <td>{{ i + 1 }}</td>
                <td :class="{ 'cell-missing-user': isMissingUserLabel(r.username) }">{{ displayUserName(r) }}</td>
                <td>{{ r.requests }}</td>
                <td>{{ r.successRate == null ? '—' : r.successRate + '%' }}</td>
                <td>{{ fmtTokens(r.tokens) }}</td>
                <td>{{ r.avgMs == null ? '—' : Math.round(r.avgMs) + ' ms' }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <p v-else class="chart-empty">统计窗口内暂无 AI 调用</p>

        <h3 class="usage-h">近 {{ aiUsage.days }} 天调用趋势</h3>
        <div v-if="maxUsageTrend > 0" class="usage-trend" role="img" aria-label="AI 调用趋势柱状图">
          <div v-for="d in aiUsage.trend" :key="d.date" class="usage-trend-col"
            :title="`${d.date}：${d.requests} 次 · ${fmtTokens(d.tokens)}`">
            <div class="usage-trend-bar" :style="{ height: usageBarPct(d.requests) }"></div>
          </div>
        </div>
        <p v-else class="chart-empty">窗口内暂无调用</p>
      </template>
      <!-- P3-05（v1.113.0）：首次加载可能 >6s，补骨架屏、耗时与重试入口 -->
      <div v-else class="usage-loading" role="status" aria-live="polite">
        <span class="sk-line"></span>
        <span class="sk-line short"></span>
        <p class="chart-empty">
          用量加载中…{{ aiUsageElapsed > 0 ? `（已等待 ${aiUsageElapsed}s）` : '' }}
          <span v-if="aiUsageRetrying" class="usage-slow-hint">响应较慢，正在自动重试…</span>
          <span v-else-if="aiUsageSlow" class="usage-slow-hint">首次统计较慢，通常 6–12 秒；超过 15 秒会自动重试一次，也可手动重试</span>
        </p>
        <button class="ghost-btn" type="button" @click="fetchAiUsage">重试</button>
      </div>
    </section>

    <!-- ══════════ 意见反馈（v1.103.0，缺失功能清单 #4） ══════════ -->
    <section v-show="activeTab === 'feedback'" class="panel">
      <div class="usage-toolbar">
        <div class="filter-chips">
          <button :class="{ active: feedbackStatus === '' }" @click="feedbackStatus = ''; fetchFeedback()">全部</button>
          <button v-for="(l, s) in FEEDBACK_STATUS_LABELS" :key="s"
            :class="{ active: feedbackStatus === s }" @click="feedbackStatus = s; fetchFeedback()">
            {{ l }}<template v-if="feedback?.counts?.[s]">（{{ feedback.counts[s] }}）</template>
          </button>
        </div>
        <button class="ghost-btn" :disabled="feedbackLoading" @click="fetchFeedback">刷新</button>
        <!-- v2.3.0（Q12/M10）：清理线上残留的自动化测试反馈（先预览条数，二次确认后删除，写入操作审计） -->
        <button class="ghost-btn" :disabled="purgingTestFeedback" data-purge-test-feedback @click="purgeTestFeedback">
          {{ purgingTestFeedback ? '清理中…' : '清理测试反馈' }}
        </button>
      </div>

      <div v-if="feedback?.items?.length" class="fb-admin-list">
        <div v-for="row in feedback.items" :key="row.id" class="fb-admin-card">
          <div class="fb-admin-head">
            <span class="badge-mute">#{{ row.id }}</span>
            <span class="fb-admin-type">{{ FEEDBACK_TYPE_LABELS[row.type] || row.type }}</span>
            <span class="fb-admin-status" :class="'fb-st-' + row.status.toLowerCase()">
              {{ FEEDBACK_STATUS_LABELS[row.status] || row.status }}
            </span>
            <span class="fb-admin-time">{{ relativeTime(row.createdAt) }}</span>
            <span v-if="row.contact" class="fb-admin-contact">联系：{{ row.contact }}</span>
          </div>
          <div class="fb-admin-content">{{ row.content }}</div>
          <div v-if="row.reply" class="fb-admin-reply">已回复：{{ row.reply }}</div>
          <div class="fb-admin-actions">
            <BaseTextarea v-if="row.status !== 'RESOLVED'" v-model="replyDrafts[row.id]"
              block :rows="2" :maxlength="1000" placeholder="回复内容（可选）" />
            <div class="fb-admin-btns">
              <!-- v2.3.0（Q11）：仅「待处理」才展示「标记处理中」；处理中/已解决的记录不再出现同语义按钮 -->
              <button v-if="row.status === 'OPEN'" class="ghost-btn"
                :disabled="processingId === row.id" @click="processFeedback(row, 'PROCESSING')">
                标记处理中
              </button>
              <button class="ghost-btn fb-resolve"
                :disabled="processingId === row.id" @click="processFeedback(row, 'RESOLVED')">
                {{ row.status === 'RESOLVED' ? '更新回复' : '标记已解决' }}
              </button>
            </div>
          </div>
        </div>
      </div>
      <p v-else-if="feedbackLoading" class="chart-empty">
        反馈加载中…{{ feedbackElapsed > 0 ? `（已等待 ${feedbackElapsed}s）` : '' }}
        <span v-if="feedbackRetrying" class="usage-slow-hint">响应较慢，正在自动重试…</span>
      </p>
      <div v-else-if="feedbackError" class="chart-empty" role="alert">
        <p>{{ feedbackErrorText }}</p>
        <button class="ghost-btn" type="button" @click="fetchFeedback">重试</button>
      </div>
      <!-- 空态引导（缺失内容 #8）：区分「该筛选下没有」与「没有任何反馈」，给出下一步 -->
      <div v-else class="chart-empty">
        <p v-if="feedbackStatus">当前筛选「{{ FEEDBACK_STATUS_LABELS[feedbackStatus] }}」下暂无反馈，可切回「全部」查看其它状态。</p>
        <p v-else>暂无用户反馈。用户可通过页脚「意见反馈」提交问题与建议，提交后会出现在这里。</p>
      </div>
    </section>
    <!-- ══════════ 操作审计（v2.3.0 · M10） ══════════ -->
    <section v-show="activeTab === 'audit'" class="panel">
      <div class="toolbar">
        <span class="tip">最近 {{ auditLogs.length }} 条管理端写操作（内存保留最近 200 条；更早记录请查服务端日志 audit adminId=…）。高影响操作：刷新岗位、清理已下线来源、重置熔断、清理测试数据、删除/禁用账号等。</span>
        <button class="ghost-btn" :disabled="auditLoading" @click="fetchAuditLogs">刷新</button>
      </div>
      <div v-if="auditLoading" class="chart-empty" role="status">审计日志加载中…</div>
      <div v-else-if="auditError" class="chart-empty" role="alert">
        <p>审计日志加载失败，请稍后重试。</p>
        <button class="ghost-btn" type="button" @click="fetchAuditLogs">重试</button>
      </div>
      <div v-else-if="auditLogs.length" class="table-wrap">
        <table class="data-table">
          <thead><tr><th>时间</th><th>操作</th><th>动作标识</th><th>对象</th><th>管理员 ID</th></tr></thead>
          <tbody>
            <tr v-for="a in auditLogs" :key="a.id">
              <td class="mono">{{ fmtDate(a.at) }}</td>
              <td class="strong">{{ a.label || a.action }}</td>
              <td class="mono">{{ a.action }}</td>
              <td class="mono">{{ a.target || '—' }}</td>
              <td class="mono">{{ a.adminId ?? '—' }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-else class="chart-empty">暂无操作审计记录。执行一次高影响后台操作后即可在这里看到。</p>
    </section>

    <!-- 管理员重置用户密码弹窗（v2.2.2）：支持生成一次性临时密码或自定义密码 -->
    <el-dialog v-model="resetPwdVisible" title="重置用户密码" width="480px" align-center data-reset-pwd-dialog>
      <div v-if="resetPwdTarget" class="rp-body">
        <p class="rp-target">目标账号：<strong>{{ resetPwdTarget.username }}</strong>（ID: {{ resetPwdTarget.id }}）</p>
        <p class="rp-note">密码以 BCrypt 不可逆加密存储，无法找回原密码。重置后该账号<strong>所有已登录设备会立即失效</strong>。</p>

        <div v-if="resetPwdGenerated" class="rp-result" data-reset-pwd-result>
          <p class="rp-result-label">新临时密码（仅此一次展示，关闭弹窗后不再显示）：</p>
          <div class="rp-pwd-box">
            <code class="rp-pwd-code" data-temp-password>{{ resetPwdGenerated }}</code>
            <button type="button" class="mini-btn" data-copy-temp-pwd @click="copyTempPassword">复制</button>
          </div>
          <p class="rp-note">请通过可信渠道将临时密码转交用户，并提醒其登录后尽快在「个人中心 → 修改密码」更换为自己的密码。</p>
        </div>

        <form v-else class="rp-form" @submit.prevent="submitResetPassword">
          <div class="rp-radio-group" role="radiogroup" aria-label="重置方式">
            <label class="rp-radio">
              <input type="radio" v-model="resetPwdMode" value="GENERATE" />
              生成随机临时密码（推荐）
            </label>
            <label class="rp-radio">
              <input type="radio" v-model="resetPwdMode" value="CUSTOM" />
              自定义新密码
            </label>
          </div>
          <div v-if="resetPwdMode === 'CUSTOM'" class="rp-field">
            <label for="admin-custom-pwd">新密码（6–64 位，不能过于简单或含用户名）</label>
            <input id="admin-custom-pwd" v-model="resetPwdCustom" type="password" autocomplete="new-password" minlength="6" maxlength="64" placeholder="输入 6-64 位新密码" />
          </div>
          <div class="rp-field">
            <label for="admin-confirm-username">二次确认：请输入完整用户名「{{ resetPwdTarget.username }}」</label>
            <input id="admin-confirm-username" v-model="resetPwdConfirmUsername" type="text" autocomplete="off" :placeholder="`请输入：${resetPwdTarget.username}`" data-confirm-username-input />
          </div>
          <p v-if="resetPwdError" class="rp-error" role="alert">{{ resetPwdError }}</p>
        </form>
      </div>
      <template #footer>
        <button v-if="resetPwdGenerated" type="button" class="ghost-btn" @click="resetPwdVisible = false">我已复制并保存，关闭</button>
        <template v-else>
          <button type="button" class="ghost-btn" @click="resetPwdVisible = false">取消</button>
          <button type="button" class="mini-btn danger rp-submit-btn" :disabled="resetPwdSubmitting" data-submit-reset-pwd @click="submitResetPassword">
            {{ resetPwdSubmitting ? '重置中…' : '确认重置密码' }}
          </button>
        </template>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import WorkspaceLead from '../components/WorkspaceLead.vue'
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import api, { getErrMessage } from '../api'
import { authState } from '../auth'
import { recruitTypeLabel, RECRUIT_TYPE_CODES, RECRUIT_TYPE_LABELS } from '../utils/recruitType'
import { BaseTextarea, EmptyChart, LoadErrorState } from '../components'
import { asArray, asObject, asFiniteNumber } from '../utils/safeData'
import { withAutoRetry, describeRetryFailure } from '../utils/autoRetry'

/**
 * 管理后台（v1.37.0 视觉与信息架构重构）
 *
 * 本次优化解决的三个问题：
 * 1. 视觉与全站割裂 —— 原实现硬编码 #888/#777/#555 等色值，深色模式下文字不可读；
 *    现全部改用设计 token（--c-text-* / --brand-* / --radius-*），自动适配明暗主题。
 * 2. 信息不足 —— 原「数据总览」只有 5 个数字，看不出「岗位都来自哪些源、谁是主力、
 *    近几天有没有在涨」。现补充数据源分布、招聘类型分布、近 7 天新增趋势。
 * 3. 缺少数据源视角 —— 某个数据源静默失效（被平台停用 / 网络不可达）时此前无感知，
 *    只能看到岗位总数慢慢变少。现新增「数据源」标签页，对照展示适配器启用状态与实际入库量。
 */

interface SourceDist { platform: string; total: number; active: number; inactive: number }
interface TrendPoint { date: string; label: string; jobs: number; users: number }
interface Overview {
  totalJobs: number
  activeJobs: number
  inactiveJobs: number
  totalUsers: number
  bannedUsers: number
  lastRefreshedAt: string | null
  refreshing: boolean
  sourceDist?: SourceDist[]
  recruitDist?: Record<string, number>
  trend?: TrendPoint[]
  /** 拉取异常的数据源（v1.38.0，总览告警横幅据此渲染） */
  sourceAlerts?: SourceHealth[]
}

/** 数据源最近一次拉取的健康快照（对应后端 JobSourceHealthRegistry.Health） */
interface SourceHealth {
  platform: string
  lastAttemptAt: string | null
  lastSuccessAt: string | null
  healthy: boolean
  lastCount: number
  lastElapsedMs: number
  lastError: string | null
  consecutiveFailures: number
}
interface RefreshResult { upserted: number; inserted: number; updated: number; expired: number; removed: number }
interface JobRow {
  id: number
  title: string
  companyName: string
  location: string
  recruitType: string
  platform: string
  active: boolean
  deadline: string | null
  updatedAt: string | null
}
interface UserRow { id: number; username: string; email: string | null; createdAt: string | null; banned: boolean }
interface SourceRow {
  platform: string
  enabled: boolean
  aggregate: boolean
  builtin: boolean
  overseas?: boolean
  total: number
  active: number
  lastUpdatedAt: string | null
  note: string | null
  /** 最近一次拉取的健康快照；从未拉取过为 null */
  health?: SourceHealth | null
  /** v1.107.0：数据治理状态 */
  autoDisabled?: boolean
  circuitOpen?: boolean
  cooldownRemainingMs?: number
  quarantined?: boolean
  /** 无适配器声明的历史来源（已下线） */
  retired?: boolean
}
interface Metrics {
  /** 注意：p95Ms 在「窗口内无样本」时为 null（后端主动返回 null，前端渲染「—」） */
  aiCalls: Record<string, number | null>
  cache: { hits: number; misses: number; searchCache?: { hits: number; misses: number } }
  sse: { maxConcurrent: number; activeCount: number }
  jvm: { usedMb: number; freeMb: number; totalMb: number; maxMb: number }
  startedAt?: string
  uptimeSeconds?: number
  scopeNote?: string
}

type TabKey = 'overview' | 'sources' | 'jobs' | 'users' | 'metrics' | 'aiUsage' | 'feedback' | 'audit'

const TABS: { k: TabKey; l: string }[] = [
  { k: 'overview', l: '数据总览' },
  { k: 'sources', l: '数据源' },
  { k: 'jobs', l: '岗位数据' },
  { k: 'users', l: '用户管理' },
  { k: 'metrics', l: '系统指标' },
  { k: 'aiUsage', l: 'AI 用量' },
  { k: 'feedback', l: '反馈' },
  { k: 'audit', l: '操作审计' },
]

// P3-03（v1.44.0）：此前此处内联了一份 5 项的清单，漏了 PART_TIME，导致管理后台
// 无法按「兼职」筛选。改为从 utils/recruitType 派生，让前端只有一份取值来源。
// 结构保持 { v, l } 不变，模板无需改动。
const RECRUIT_TYPES = RECRUIT_TYPE_CODES.map((v) => ({ v, l: RECRUIT_TYPE_LABELS[v] }))

/**
 * 环形图配色（按招聘类型顺序取用）。
 * v1.48.0：原为 ['#0f766e','#c2410c','#1d4ed8','#b45309','#7c3aed']，含蓝(#1d4ed8)与紫(#7c3aed)，
 * 违反「不要蓝/绿/琥珀/紫四色并置（紫色尤其 AI 味）」。改为单色系墨绿明度梯度令牌，
 * 亮/暗各一组（随 [data-theme='dark'] 切换）。
 */
const DONUT_COLORS = ['var(--chart-1)', 'var(--chart-2)', 'var(--chart-3)', 'var(--chart-4)', 'var(--chart-5)']

/**
 * 海外数据源标识（用 brand 词做 `includes` 匹配，与招聘广场的来源 chips 保持一致）。
 *
 * v1.89.0 同步为现役 5 源（下线 Arbeitnow / Jobicy / Himalayas，补上此前漏掉的
 * WeWorkRemotely / HN Who is hiring / 科技公司官方板）。
 *
 * ⚠️ 已知局限：这里吃的是**数据库里的平台名**，而数据源分布表还会显示已退休源的
 * 历史行（v1.89.0 下线的 3 个源已 active=false，但统计行仍在）。品牌词覆盖不到的行
 * 一律按「国内」展示——对已退休的 3 个源来说这只影响那一个标签的外观，不影响任何计数；
 * 真正的权威判定优先用后端给的 {@code s.overseas}。改成「从后端动态取平台归属」
 * 需要接口改造，超出本次范围。
 */
const OVERSEAS_MARKERS = [
  'RemoteOK',
  'Remotive',
  'WeWorkRemotely',
  'HN Who is hiring',
  '科技公司官方板',
]

const activeTab = ref<TabKey>('overview')
const overview = ref<Overview | null>(null)
const overviewError = ref(false)
/** 首屏/无数据时的一次性加载态（v1.106.1）：避免「最近数据更新：—」+「暂无岗位数据」先闪出来 */
const overviewLoading = ref(false)
const refreshElapsed = ref(0)
let refreshTick: ReturnType<typeof setInterval> | undefined
function startRefreshTick() {
  if (refreshTick) return
  refreshElapsed.value = 0
  refreshTick = setInterval(() => { refreshElapsed.value += 1 }, 1000)
}
function stopRefreshTick() {
  if (refreshTick) { clearInterval(refreshTick); refreshTick = undefined }
  refreshElapsed.value = 0
}
const firstLoading = computed(() => overviewLoading.value && !overview.value)
const refreshing = ref(false)
watch(
  () => !!(overview.value?.refreshing || refreshing.value),
  (running) => { if (running) startRefreshTick(); else stopRefreshTick() },
)
const refreshResult = ref<RefreshResult | null>(null)

const sources = ref<SourceRow[]>([])
const sourcesLoading = ref(false)
/** P2-19：获取失败时不能显示「共 0 个来源」——那是把未知当成事实 */
const sourcesError = ref(false)

const jobs = ref<JobRow[]>([])
const jobsTotal = ref(0)
const jobPage = ref(0)
const jobSize = 10
const jobKeyword = ref('')
const jobSource = ref('')
const jobRecruitType = ref('')
const jobActive = ref('')
// P3-D：范围默认「国内」——海外源批量导入且按 id 倒序时首屏整屏是海外岗，
// 运营会误以为国内数据缺失。默认收窄到国内，海外可一键切换，全部也保留。
const jobScope = ref<'domestic' | 'overseas' | 'all'>('domestic')
const jobsLoading = ref(false)

const users = ref<UserRow[]>([])
const usersTotal = ref(0)
const userPage = ref(0)
const userSize = 10
const userKeyword = ref('')
const usersLoading = ref(false)
const excludeTestUsers = ref(true)
const excludedTestCount = ref(0)
const deletingUserId = ref<number | null>(null)

/** 指标空态：结构必须**完整** —— 模板里直接读 metrics.cache.hits / metrics.jvm.usedMb，
 *  任何一个嵌套对象缺失都会抛 "Cannot read properties of undefined"，整页落到错误边界。
 *  v1.76.3：此前接口返回 {} 就会这样；因为这块只在 ≥768px 渲染，手机端一直没暴露。 */
const EMPTY_METRICS: Metrics = {
  aiCalls: {},
  cache: { hits: 0, misses: 0, searchCache: { hits: 0, misses: 0 } },
  sse: { maxConcurrent: 0, activeCount: 0 },
  jvm: { usedMb: 0, freeMb: 0, totalMb: 0, maxMb: 0 },
}

/** 逐层归一：缺哪层补哪层；数组/字符串等错误类型一律回落到空态 */
function normalizeMetrics(raw: unknown): Metrics {
  const o = asObject<Partial<Metrics>>(raw, EMPTY_METRICS)
  const cache = asObject(o.cache, EMPTY_METRICS.cache)
  return {
    startedAt: typeof o.startedAt === 'string' ? o.startedAt : undefined,
    uptimeSeconds: asFiniteNumber(o.uptimeSeconds, 0),
    scopeNote: typeof o.scopeNote === 'string' ? o.scopeNote : undefined,
    aiCalls: asObject(o.aiCalls, {}),
    cache: {
      ...EMPTY_METRICS.cache,
      ...cache,
      searchCache: asObject(cache.searchCache, EMPTY_METRICS.cache.searchCache as { hits: number; misses: number }),
    },
    sse: asObject(o.sse, EMPTY_METRICS.sse),
    jvm: asObject(o.jvm, EMPTY_METRICS.jvm),
  }
}

const metrics = ref<Metrics | null>(null)

// recruitTypeLabel 已抽到 utils/recruitType.ts（原先内联在这里，漏配了 PART_TIME，
// 导致「招聘类型分布」图例里出现原始英文枚举）。抽出去之后有单测守着完整性。

const AI_LABELS: Record<string, string> = {
  resume: '简历分析',
  question: '面试出题',
  evaluate: '回答评估',
  jobAnalysis: '岗位分析',
  rag: '知识库问答',
  totalCalls: '调用总次数',
  avgMs: '平均耗时(ms)',
  p95Ms: 'P95 耗时(ms)',
}
const aiLabel = (k: string) => AI_LABELS[k] || k

/**
 * 指标数值格式化。
 *
 * 为什么需要：P95 在「窗口内无样本」时后端返回 null，此前会渲染成空白，
 * 而 Micrometer 的客户端百分位返回 0 时会渲染成「0」——同一页里
 * 「命中率」无数据却显示「—」，三处口径不一致。现统一：无数据一律「—」。
 */
const fmtMetric = (v: number | null | undefined) => {
  if (v === null || v === undefined) return '—'
  return typeof v === 'number' ? Math.round(v * 10) / 10 : v
}

const fmtDate = (d: string | null) => (d ? new Date(d).toLocaleString('zh-CN', { hour12: false }) : '—')

const isOverseas = (p: string) => OVERSEAS_MARKERS.some((m) => p.includes(m))

/** 空态兜底：后端老版本可能不返回新字段，统一给空数组避免模板报错 */
const sourceDist = computed<SourceDist[]>(() => overview.value?.sourceDist || [])
const trend = computed<TrendPoint[]>(() => overview.value?.trend || [])
const recruitDist = computed(() => overview.value?.recruitDist || {})
const aiCalls = computed(() => metrics.value?.aiCalls || {})
const uptimeText = computed(() => {
  const sec = metrics.value?.uptimeSeconds ?? 0
  const h = Math.floor(sec / 3600)
  const m = Math.floor((sec % 3600) / 60)
  return h > 0 ? `${h} 小时 ${m} 分钟` : `${m} 分钟`
})

const activeJobsTotal = computed(() => overview.value?.activeJobs ?? 0)
const enabledCount = computed(() => sources.value.filter((s) => s.enabled).length)
const maxSourceTotal = computed(() => Math.max(1, ...sourceDist.value.map((s) => s.total)))
const maxTrend = computed(() => Math.max(1, ...trend.value.map((d) => Math.max(d.jobs, d.users))))

const cacheHitRate = computed(() => {
  const c = metrics.value?.cache
  if (!c) return '—'
  const total = c.hits + c.misses
  return total === 0 ? '—' : `${Math.round((c.hits / total) * 100)}%`
})

const searchCacheHitRate = computed(() => {
  const c = metrics.value?.cache?.searchCache
  if (!c) return '—'
  const total = c.hits + c.misses
  return total === 0 ? '—' : `${Math.round((c.hits / total) * 100)}%`
})

const sseUsage = computed(() => {
  const s = metrics.value?.sse
  if (!s || !s.maxConcurrent) return '0'
  return String(Math.round((s.activeCount / s.maxConcurrent) * 100))
})

// ── AI 用量看板（v1.101.0，per-user 维度） ─────────────────────────────
// 与「系统指标」的分工：系统指标是全局 Micrometer 计数（含类型维度），实时但无用户归属；
// 本页读 ai_usage_log 审计表，给出 per-user 请求数 / 成功率 / token / 排行榜 / 趋势。

interface AiUsageRow {
  userId: string
  username?: string
  requests: number
  successRate: number | null
  tokens: number
  avgMs: number | null
}
interface AiUsageSummary {
  totalRequests: number
  successRequests: number
  failedRequests: number
  successRate: number | null
  totalTokens: number
  avgMs: number | null
  activeUsers: number
}
interface AiUsageData {
  days: number
  summary: AiUsageSummary
  leaderboard: AiUsageRow[]
  trend: { date: string; label: string; requests: number; tokens: number }[]
  excludedTestAccounts?: number
}

const EMPTY_AI_USAGE_SUMMARY: AiUsageSummary = {
  totalRequests: 0, successRequests: 0, failedRequests: 0,
  successRate: null, totalTokens: 0, avgMs: null, activeUsers: 0,
}

const aiUsage = ref<AiUsageData | null>(null)
const aiUsageDays = ref(30)
const excludeTestUsage = ref(true)
const aiUsageLoading = ref(false)
const aiUsageError = ref(false)
const aiUsageSlow = ref(false)
const aiUsageElapsed = ref(0)
/** v2.3.0（Q14）：自动重试状态与失败归因文案 */
const aiUsageRetrying = ref(false)
const aiUsageErrorText = ref('')
const ADMIN_QUERY_TIMEOUT_MS = 15000
let usageTick: ReturnType<typeof setInterval> | undefined
let usageSlowTimer: ReturnType<typeof setTimeout> | undefined
function stopUsageTimers() {
  if (usageTick) { clearInterval(usageTick); usageTick = undefined }
  if (usageSlowTimer) { clearTimeout(usageSlowTimer); usageSlowTimer = undefined }
}

async function fetchAiUsage() {
  aiUsageLoading.value = true
  aiUsageError.value = false
  aiUsageErrorText.value = ''
  aiUsageSlow.value = false
  aiUsageRetrying.value = false
  aiUsageElapsed.value = 0
  stopUsageTimers()
  usageTick = setInterval(() => { aiUsageElapsed.value += 1 }, 1000)
  usageSlowTimer = setTimeout(() => { aiUsageSlow.value = true }, 6000)
  try {
    // v2.3.0（Q14）：15 秒超时 + 自动重试一次，慢响应不必用户手动重点「重试」
    const res = await withAutoRetry(
      () => api.get(`/api/admin/ai-usage?days=${aiUsageDays.value}&excludeTest=${excludeTestUsage.value}`,
        { timeout: ADMIN_QUERY_TIMEOUT_MS }) as unknown as Promise<AiUsageData>,
      { retries: 1, delayMs: 1200, onRetry: () => { aiUsageRetrying.value = true } },
    )
    aiUsage.value = {
      days: asFiniteNumber(res?.days, aiUsageDays.value),
      summary: asObject(res?.summary, EMPTY_AI_USAGE_SUMMARY),
      leaderboard: asArray<AiUsageRow>(res?.leaderboard),
      trend: asArray<AiUsageData['trend'][number]>(res?.trend),
      excludedTestAccounts: asFiniteNumber(res?.excludedTestAccounts, 0),
    }
  } catch (e) {
    aiUsageError.value = true
    aiUsageErrorText.value = describeRetryFailure(e, Math.round(ADMIN_QUERY_TIMEOUT_MS / 1000), 'AI 用量统计')
    ElMessage.error(getErrMessage(e, '获取 AI 用量失败'))
  } finally {
    aiUsageLoading.value = false
    aiUsageRetrying.value = false
    stopUsageTimers()
  }
}

/** v2.3.0（Q11）：排行榜用户名兜底，不把裸数字 ID 当用户名展示 */
function isMissingUserLabel(name: unknown): boolean {
  const s = String(name || '')
  return s.startsWith('已注销用户') || s.startsWith('匿名用户')
}
function displayUserName(r: AiUsageRow): string {
  const name = String(r.username || '').trim()
  if (!name) return `已注销用户 #${r.userId}`
  return name
}

/** token 量格式化：万级缩写，避免排行榜出现 10 位长数字 */
function fmtTokens(n: number | null | undefined): string {
  if (n === null || n === undefined) return '—'
  if (n >= 10000) return `${(n / 10000).toFixed(1)}w`
  return String(n)
}

const maxUsageTrend = computed(() => Math.max(0, ...(aiUsage.value?.trend || []).map((d) => d.requests)))

function usageBarPct(v: number): string {
  if (maxUsageTrend.value <= 0) return '0%'
  return `${Math.max(4, Math.round((v / maxUsageTrend.value) * 100))}%`
}

// ── 意见反馈处理（v1.103.0，缺失功能清单 #4） ─────────────────────────
interface FeedbackRow {
  id: number
  userId?: string | null
  type: string
  content: string
  contact?: string | null
  status: string
  reply?: string | null
  createdAt: string
}
interface FeedbackPage {
  items?: FeedbackRow[]
  total?: number
  counts?: Record<string, number>
}

const feedback = ref<FeedbackPage | null>(null)
const feedbackStatus = ref('')
const feedbackLoading = ref(false)
/** v2.3.0（Q14）：自动重试 / 耗时 / 失败归因 / 清理状态 */
const feedbackRetrying = ref(false)
const feedbackElapsed = ref(0)
const feedbackError = ref(false)
const feedbackErrorText = ref('')
const purgingTestFeedback = ref(false)
let feedbackTick: ReturnType<typeof setInterval> | undefined
const processingId = ref<number | null>(null)
const replyDrafts = reactive<Record<number, string>>({})
/** 请求序号（体验测试 2027-01-01 · 问题10）：快速切换筛选时，慢的旧响应回来
 *  会覆盖新筛选的结果 —— 只有「最后一次发起」的响应才允许写入。 */
let feedbackReqSeq = 0

const FEEDBACK_TYPE_LABELS: Record<string, string> = {
  BUG: '问题反馈', IMPROVEMENT: '功能建议', OTHER: '其他',
}
const FEEDBACK_STATUS_LABELS: Record<string, string> = {
  OPEN: '待处理', PROCESSING: '处理中', RESOLVED: '已解决',
}

async function fetchFeedback() {
  const seq = ++feedbackReqSeq
  feedbackLoading.value = true
  feedbackError.value = false
  feedbackErrorText.value = ''
  feedbackRetrying.value = false
  feedbackElapsed.value = 0
  if (feedbackTick) { clearInterval(feedbackTick); feedbackTick = undefined }
  feedbackTick = setInterval(() => { feedbackElapsed.value += 1 }, 1000)
  try {
    // _ts 缓存穿透（问题10）：同参数重复请求在部分网络环境下可能命中浏览器缓存，
    // 导致「切回已访问过的筛选状态不发请求、仍显示上一轮结果」。
    // v2.3.0（Q14）：15 秒超时 + 自动重试一次。
    const res = await withAutoRetry(
      () => api.get('/api/admin/feedback', {
        params: {
          ...(feedbackStatus.value ? { status: feedbackStatus.value } : {}),
          _ts: Date.now(),
        },
        timeout: ADMIN_QUERY_TIMEOUT_MS,
      }) as unknown as Promise<FeedbackPage>,
      { retries: 1, delayMs: 1200, onRetry: () => { if (seq === feedbackReqSeq) feedbackRetrying.value = true } },
    )
    if (seq !== feedbackReqSeq) return // 已有更新的筛选请求，丢弃本响应
    feedback.value = res
  } catch (e) {
    if (seq !== feedbackReqSeq) return
    feedbackError.value = true
    feedbackErrorText.value = describeRetryFailure(e, Math.round(ADMIN_QUERY_TIMEOUT_MS / 1000), '反馈列表')
    ElMessage.error(getErrMessage(e, '获取反馈列表失败'))
  } finally {
    if (seq === feedbackReqSeq) {
      feedbackLoading.value = false
      feedbackRetrying.value = false
      if (feedbackTick) { clearInterval(feedbackTick); feedbackTick = undefined }
    }
  }
}

/** v2.3.0（Q12/M10）：清理测试反馈 —— 先预览命中条数，确认后永久删除（写入审计） */
async function purgeTestFeedback() {
  if (purgingTestFeedback.value) return
  try {
    const preview = (await api.post('/api/admin/feedback/purge-test', { apply: false })) as unknown as {
      count?: number
      sampleContents?: string[]
    }
    const count = Number(preview?.count) || 0
    if (!count) {
      ElMessage.info('未发现疑似测试反馈，无需清理')
      return
    }
    const sample = preview?.sampleContents?.[0] ? `\n样例：「${preview.sampleContents[0]}…」` : ''
    await ElMessageBox.confirm(
      `将永久删除 ${count} 条疑似自动化测试反馈（内容含「测试反馈 / 自动化测试 / 请忽略」等特征）。${sample}\n真实用户反馈不含上述特征，不受影响。该操作不可恢复，并会写入操作审计。`,
      '清理测试反馈',
      { type: 'warning', confirmButtonText: `删除 ${count} 条`, cancelButtonText: '取消' },
    )
    purgingTestFeedback.value = true
    const res = (await api.post('/api/admin/feedback/purge-test', { apply: true })) as unknown as { removed?: number }
    ElMessage.success(`已清理 ${res?.removed ?? count} 条测试反馈`)
    await fetchFeedback()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') {
      ElMessage.error(getErrMessage(e, '清理测试反馈失败'))
    }
  } finally {
    purgingTestFeedback.value = false
  }
}

async function processFeedback(row: FeedbackRow, status: string) {
  processingId.value = row.id
  try {
    await api.post(`/api/admin/feedback/${row.id}`, {
      status,
      reply: replyDrafts[row.id]?.trim() || undefined,
    })
    ElMessage.success(`反馈 #${row.id} 已标记为「${FEEDBACK_STATUS_LABELS[status]}」`)
    delete replyDrafts[row.id]
    await fetchFeedback()
  } catch (e) {
    ElMessage.error(getErrMessage(e, '处理失败'))
  } finally {
    processingId.value = null
  }
}

/** v2.3.0（M10）：操作审计日志 */
interface AuditLogRow {
  id: number
  at: string
  adminId: number | null
  action: string
  target: string
  label?: string
}
const auditLogs = ref<AuditLogRow[]>([])
const auditLoading = ref(false)
const auditError = ref(false)
async function fetchAuditLogs() {
  auditLoading.value = true
  auditError.value = false
  try {
    const res = (await api.get('/api/admin/audit-logs', { params: { limit: 50 }, timeout: ADMIN_QUERY_TIMEOUT_MS })) as unknown as {
      items?: AuditLogRow[]
    }
    auditLogs.value = asArray<AuditLogRow>(res?.items)
  } catch (e) {
    auditError.value = true
    ElMessage.error(getErrMessage(e, '获取操作审计失败'))
  } finally {
    auditLoading.value = false
  }
}

const overviewCards = computed(() => {
  const o = overview.value
  if (!o) return []
  return [
    { label: '岗位总量', value: o.totalJobs, tone: '' },
    { label: '有效岗位', value: o.activeJobs, tone: 'ok' },
    { label: '已失效', value: o.inactiveJobs, tone: 'off' },
    { label: '注册用户', value: o.totalUsers, tone: '' },
    { label: '已禁用', value: o.bannedUsers, tone: 'off' },
  ]
})

/** 招聘类型分布列表（带占比，供环形图与图例共用） */
const recruitDistList = computed(() => {
  const entries = Object.entries(recruitDist.value).map(([key, value]) => ({ key, value: Number(value) || 0 }))
  entries.sort((a, b) => b.value - a.value)
  return entries
})

/** 用 conic-gradient 拼环形图，避免引入图表库 */
const donutStyle = computed(() => {
  const list = recruitDistList.value
  const total = list.reduce((sum, i) => sum + i.value, 0)
  if (total === 0) return { background: 'var(--c-bg-alt)' }
  let acc = 0
  const stops: string[] = []
  list.forEach((item, i) => {
    const start = (acc / total) * 100
    acc += item.value
    const end = (acc / total) * 100
    const color = DONUT_COLORS[i % DONUT_COLORS.length]
    stops.push(`${color} ${start}% ${end}%`)
  })
  return { background: `conic-gradient(${stops.join(',')})` }
})

const barWidth = (v: number, max: number) => `${Math.max(2, Math.round((v / max) * 100))}%`
const barHeight = (v: number) => `${Math.max(4, Math.round((v / maxTrend.value) * 100))}%`

/** 拉取异常的数据源清单（总览告警横幅） */
const sourceAlerts = computed<SourceHealth[]>(() => overview.value?.sourceAlerts || [])

/**
 * 数据源状态判定。
 *
 * 优先看**最近一次拉取是否成功**：一个源「库里有历史数据」≠「现在还能拉通」，
 * 后者才是需要运维介入的信号。此前只看 enabled + total，导致源挂掉后仍显示「正常」。
 */
function statusOf(s: SourceRow): { label: string; cls: string } {
  if (s.retired) return { label: '已下线', cls: 'badge-mute' }
  if (s.quarantined) return { label: '已隔离·岗位已下架', cls: 'badge-off' }
  if (s.circuitOpen) return { label: '已自动停用（熔断中）', cls: 'badge-off' }
  if (s.health && !s.health.healthy) return { label: '拉取失败', cls: 'badge-off' }
  if (s.enabled && s.total > 0) return { label: '正常', cls: 'badge-ok' }
  if (s.enabled && s.total === 0) return { label: '已启用·待产出', cls: 'badge-warn' }
  if (!s.enabled && s.total > 0) return { label: '已关闭·有存量', cls: 'badge-warn' }
  return { label: '未启用', cls: 'badge-mute' }
}

/** 相对时间：后台看板关注「多久以前」，绝对时间戳反而需要心算 */
function relativeTime(iso: string | null | undefined): string {
  if (!iso) return '—'
  const diff = Date.now() - new Date(iso).getTime()
  if (Number.isNaN(diff)) return '—'
  const minutes = Math.floor(diff / 60000)
  if (minutes < 1) return '刚刚'
  if (minutes < 60) return `${minutes} 分钟前`
  const hours = Math.floor(minutes / 60)
  if (hours < 24) return `${hours} 小时前`
  return `${Math.floor(hours / 24)} 天前`
}

/** 最近拉取结果摘要：成功给条数与耗时，失败给连续次数（错误正文单独一列） */
function healthText(s: SourceRow): string {
  const h = s.health
  if (!h) return '—'
  const when = relativeTime(h.lastAttemptAt)
  const cooldown = s.cooldownRemainingMs && s.cooldownRemainingMs > 0
    ? ` · ${Math.max(1, Math.round(s.cooldownRemainingMs / 60000))} 分钟后自动重试`
    : ''
  return h.healthy
    ? `成功 ${h.lastCount} 条 · ${h.lastElapsedMs}ms · ${when}`
    : `失败 ${h.consecutiveFailures} 次 · ${when}${cooldown}`
}

/** 说明列：失败时优先展示错误摘要（这是排查的第一手线索） */
function noteText(s: SourceRow): string {
  if (s.quarantined) {
    return '连续失败且 72 小时无成功拉取，存量岗位已下架（该源重新拉取成功会自动恢复）'
  }
  if (s.health && !s.health.healthy && s.health.lastError) return s.health.lastError
  return s.note || '—'
}

/** 已下线来源（无适配器声明）：默认隐藏，避免与活源平铺制造「数据源都很好」的错觉 */
const retiredSources = computed(() => sources.value.filter((s) => s.retired))
const showRetired = ref(false)
const visibleSources = computed(() =>
  showRetired.value ? sources.value : sources.value.filter((s) => !s.retired),
)
const cleaningRetired = ref(false)
const resettingPlatform = ref<string | null>(null)

/** 人工解除某个源的熔断/隔离：只清运行态，下一轮刷新会重新拉取 */
async function resetSource(s: SourceRow) {
  resettingPlatform.value = s.platform
  try {
    await api.post(`/api/admin/sources/${encodeURIComponent(s.platform)}/reset`)
    ElMessage.success(`已重置「${s.platform}」，下一轮刷新会重新拉取`)
    await fetchSources()
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '重置失败'))
  } finally {
    resettingPlatform.value = null
  }
}

/** 清理已下线来源的无效存量（仅 active=false 且 30 天未更新的行） */
async function cleanupRetired() {
  const list = retiredSources.value.map((s) => s.platform).join('、')
  try {
    await ElMessageBox.confirm(
      `将永久删除以下已下线来源中「已失效且 30 天未更新」的岗位：${list}。有效岗位不受影响，删除后不可恢复；本次操作会记录到「操作审计」。`,
      '清理已下线来源',
      { type: 'warning', confirmButtonText: '清理', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  cleaningRetired.value = true
  try {
    const res = (await api.post('/api/admin/sources/cleanup')) as unknown as { removed?: number }
    ElMessage.success(`已清理 ${res?.removed ?? 0} 条失效岗位`)
    await Promise.all([fetchSources(), fetchOverview()])
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '清理失败'))
  } finally {
    cleaningRetired.value = false
  }
}

function switchTab(k: TabKey) {
  activeTab.value = k
  if (k === 'sources' && !sources.value.length) fetchSources()
  if (k === 'metrics' && !metrics.value) fetchMetrics()
  if (k === 'aiUsage' && !aiUsage.value) fetchAiUsage()
  if (k === 'feedback' && !feedback.value) fetchFeedback()
  if (k === 'audit') fetchAuditLogs()
}

async function fetchOverview() {
  overviewLoading.value = true
  try {
    overview.value = (await api.get('/api/admin/overview')) as unknown as Overview
    overviewError.value = false
  } catch (e) {
    // 记录失败态：否则图表会退化为「暂无岗位数据」空态，把「服务不可用」呈现为「没有数据」
    overviewError.value = true
    ElMessage.error(getErrMessage(e, '获取总览失败'))
  } finally {
    overviewLoading.value = false
  }
}

async function fetchSources() {
  sourcesLoading.value = true
  sourcesError.value = false
  try {
    const res = (await api.get('/api/admin/sources')) as unknown as { items?: SourceRow[] }
    sources.value = asArray<SourceRow>(res?.items)
  } catch (e) {
    ElMessage.error(getErrMessage(e, '获取数据源失败'))
    sourcesError.value = true
  } finally {
    sourcesLoading.value = false
  }
}

async function doRefresh() {
  if (refreshing.value) return
  // v2.3.0（M10）：高影响操作执行前先说明影响范围（数据源数量、是否改动用户数据、是否记入审计）
  const enabledSources = sources.value.filter((s) => s.enabled && !s.retired).length
  try {
    await ElMessageBox.confirm(
      `将立即向${enabledSources ? ` ${enabledSources} 个` : '全部'}已启用数据源发起拉取并更新岗位库（新增 / 更新 / 下架岗位），耗时约 10–60 秒，期间可能触发上游限流。\n不会修改用户数据与已下线来源存量；操作会记录到「操作审计」。`,
      '手动刷新岗位数据',
      { type: 'info', confirmButtonText: enabledSources ? `刷新 ${enabledSources} 个数据源` : '开始刷新', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  refreshing.value = true
  refreshResult.value = null
  try {
    const r = (await api.post('/api/admin/jobs/refresh')) as unknown as RefreshResult
    refreshResult.value = r
    ElMessage.success(`刷新完成：新增 ${r.inserted} / 更新 ${r.updated} / 下架 ${r.expired}`)
    await Promise.all([fetchOverview(), fetchSources()])
  } catch (e) {
    ElMessage.error(getErrMessage(e, '刷新失败'))
  } finally {
    refreshing.value = false
  }
}

async function fetchJobs() {
  jobsLoading.value = true
  try {
    const params = new URLSearchParams({ page: String(jobPage.value), size: String(jobSize) })
    if (jobKeyword.value.trim()) params.set('keyword', jobKeyword.value.trim())
    if (jobSource.value) params.set('source', jobSource.value)
    if (jobRecruitType.value) params.set('recruitType', jobRecruitType.value)
    if (jobActive.value) params.set('active', jobActive.value)
    if (jobScope.value === 'domestic') params.set('overseas', 'false')
    else if (jobScope.value === 'overseas') params.set('overseas', 'true')
    const data = (await api.get(`/api/admin/jobs?${params.toString()}`)) as unknown as { total: number; items: JobRow[] }
    jobsTotal.value = asFiniteNumber(data?.total)
    jobs.value = asArray<JobRow>(data?.items)
  } catch (e) {
    ElMessage.error(getErrMessage(e, '加载岗位失败'))
  } finally {
    jobsLoading.value = false
  }
}

function searchJobs() {
  jobPage.value = 0
  fetchJobs()
}

function resetJobFilters() {
  jobKeyword.value = ''
  jobSource.value = ''
  jobRecruitType.value = ''
  jobActive.value = ''
  jobScope.value = 'domestic'
  searchJobs()
}

async function toggleJob(job: JobRow) {
  const action = job.active ? 'deactivate' : 'activate'
  try {
    await api.post(`/api/admin/jobs/${job.id}/${action}`)
    ElMessage.success(job.active ? '已下架' : '已恢复')
    fetchJobs()
    fetchOverview()
  } catch (e) {
    ElMessage.error(getErrMessage(e, '操作失败'))
  }
}

async function deleteJob(job: JobRow) {
  try {
    await ElMessageBox.confirm(`确认删除岗位「${job.title}」（${job.companyName}）？`, '删除确认', { type: 'warning' })
  } catch {
    return
  }
  try {
    await api.delete(`/api/admin/jobs/${job.id}`)
    ElMessage.success('已删除')
    fetchJobs()
    fetchOverview()
  } catch (e) {
    ElMessage.error(getErrMessage(e, '删除失败'))
  }
}

async function fetchUsers() {
  usersLoading.value = true
  try {
    const params = new URLSearchParams({ page: String(userPage.value), size: String(userSize) })
    if (userKeyword.value.trim()) params.set('keyword', userKeyword.value.trim())
    params.set('excludeTest', String(excludeTestUsers.value))
    const data = (await api.get(`/api/admin/users?${params.toString()}`)) as unknown as { total: number; items: UserRow[]; excludedTestCount?: number }
    excludedTestCount.value = asFiniteNumber(data?.excludedTestCount, 0)
    usersTotal.value = asFiniteNumber(data?.total)
    users.value = asArray<UserRow>(data?.items)
  } catch (e) {
    ElMessage.error(getErrMessage(e, '加载用户失败'))
  } finally {
    usersLoading.value = false
  }
}

function searchUsers() {
  userPage.value = 0
  fetchUsers()
}

/** 是否为当前登录账号（用于隐藏「禁用」入口，P2-07） */
function isSelf(u: UserRow): boolean {
  return !!authState.username && authState.username === u.username
}

const TEST_NAME_PREFIXES = ['uxaudit_', 'qa_', 'e2e_', 'audit_', 'testuser_', 'diagtest', 'ux_full_', 'probe_', 'test_', 'qa_offergo_']
// 体验测试 2027-01-01 · 问题12：线上列表仍有 测试账号abc、smoke_boot4b 未被识别。
// 补充三类特征：中文名「测试」开头/含「测试」、smoke_ 冒烟批次、以 abc/123 等占位串结尾。
const TEST_NAME_PATTERN = /(^测试|测试账号|smoke[_-]?\d|boot\d|abc\d?$)/
function isTestUsername(username: string | null | undefined): boolean {
  const u = (username || '').toLowerCase()
  return TEST_NAME_PREFIXES.some((p) => u.startsWith(p)) || TEST_NAME_PATTERN.test(username || '')
}

/** v2.3.0（Q12/M10）：批量清理疑似测试账号 —— 先预览，再输入确认词执行 */
const purgingTestUsers = ref(false)
async function purgeTestUsers() {
  if (purgingTestUsers.value) return
  try {
    const preview = (await api.post('/api/admin/users/purge-test', { apply: false })) as unknown as {
      count?: number
      sampleUsernames?: string[]
    }
    const count = Number(preview?.count) || 0
    if (!count) {
      ElMessage.info('未发现疑似测试账号，无需清理')
      return
    }
    const samples = (preview?.sampleUsernames || []).slice(0, 5).join('、')
    await ElMessageBox.confirm(
      `将永久删除 ${count} 个疑似测试账号及其全部关联数据（简历、面试、投递、知识库、AI 用量记录）。\n样例：${samples}${count > 5 ? ' 等' : ''}\n管理员账号与当前登录账号不会被删除。该操作不可恢复，并会写入操作审计。`,
      '清理疑似测试账号',
      { type: 'warning', confirmButtonText: `删除 ${count} 个账号`, cancelButtonText: '取消' },
    )
    purgingTestUsers.value = true
    const res = (await api.post('/api/admin/users/purge-test', { apply: true })) as unknown as {
      removed?: number
      failed?: number
    }
    ElMessage.success(`已清理 ${res?.removed ?? 0} 个疑似测试账号${res?.failed ? `（${res.failed} 个失败，详见服务端日志）` : ''}`)
    await fetchUsers()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') {
      ElMessage.error(getErrMessage(e, '清理测试账号失败'))
    }
  } finally {
    purgingTestUsers.value = false
  }
}

async function deleteTestUser(u: UserRow) {
  try {
    const { value } = await ElMessageBox.prompt(
      `删除将永久清除账号「${u.username}」及其简历、面试记录、投递、知识库与 AI 用量记录，不可恢复。请输入完整用户名确认删除：`,
      '删除账号（二次确认）',
      {
        confirmButtonText: '永久删除',
        cancelButtonText: '取消',
        inputPlaceholder: `请输入：${u.username}`,
        inputValidator: (v: string) => (v || '').trim() === u.username || '输入的用户名与目标账号不一致',
      },
    )
    deletingUserId.value = u.id
    await api.delete(`/api/admin/users/${u.id}`, { params: { confirmUsername: String(value).trim() } })
    ElMessage.success(`已删除账号「${u.username}」及其全部关联数据`)
    await fetchUsers()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') {
      ElMessage.error(getErrMessage(e, '删除失败'))
    }
  } finally {
    deletingUserId.value = null
  }
}

interface CredentialStatus {
  id: number
  username: string
  hasPassword: boolean
  credentialMode: string
  githubBound: boolean
  emailBound: boolean
  emailVerified: boolean
  banned: boolean
  tokenVersion: number
  storageScheme: string
  notice: string
}

const credentialLoadingId = ref<number | null>(null)
const resetPwdVisible = ref(false)
const resetPwdTarget = ref<UserRow | null>(null)
const resetPwdMode = ref<'GENERATE' | 'CUSTOM'>('GENERATE')
const resetPwdCustom = ref('')
const resetPwdConfirmUsername = ref('')
const resetPwdSubmitting = ref(false)
const resetPwdError = ref('')
const resetPwdGenerated = ref('')

function escapeHtml(str: string): string {
  return str.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c] || c))
}

async function queryCredential(u: UserRow) {
  credentialLoadingId.value = u.id
  try {
    const info = (await api.get(`/api/admin/users/${u.id}/credential`)) as unknown as CredentialStatus
    const yesNo = (v: boolean) => (v ? '是' : '否')
    const html = `
      <div style="line-height:1.8;font-size:13px;text-align:left;">
        <p style="margin:0 0 8px;"><strong>账号：</strong>${escapeHtml(info.username)}（ID: ${info.id}）</p>
        <p style="margin:0;"><strong>密码存储方式：</strong>${escapeHtml(info.storageScheme)}</p>
        <p style="margin:0;"><strong>登录凭据模式：</strong>${escapeHtml(info.credentialMode)}</p>
        <p style="margin:0;"><strong>已设置可用密码：</strong>${yesNo(info.hasPassword)} ｜ <strong>已绑定 GitHub：</strong>${yesNo(info.githubBound)}</p>
        <p style="margin:0;"><strong>绑定邮箱：</strong>${yesNo(info.emailBound)}（已验证：${yesNo(info.emailVerified)}） ｜ <strong>令牌版本：</strong>${info.tokenVersion}</p>
        <p style="margin:10px 0 0;padding:8px 10px;border-radius:var(--radius-md);background:var(--c-bg-alt);color:var(--c-text-secondary);">${escapeHtml(info.notice)}</p>
      </div>`
    await ElMessageBox.confirm(html, `登录凭据状态 - ${info.username}（不含明文密码）`, {
      confirmButtonText: '前往重置密码',
      cancelButtonText: '关闭',
      dangerouslyUseHTMLString: true,
    }).then(() => {
      openResetPassword(u)
    }).catch(() => {})
  } catch (e) {
    ElMessage.error(getErrMessage(e, '查询密码凭据失败'))
  } finally {
    credentialLoadingId.value = null
  }
}

function openResetPassword(u: UserRow) {
  resetPwdTarget.value = u
  resetPwdMode.value = 'GENERATE'
  resetPwdCustom.value = ''
  resetPwdConfirmUsername.value = ''
  resetPwdError.value = ''
  resetPwdGenerated.value = ''
  resetPwdVisible.value = true
}

async function submitResetPassword() {
  const u = resetPwdTarget.value
  if (!u) return
  resetPwdError.value = ''
  if (resetPwdConfirmUsername.value.trim() !== u.username) {
    resetPwdError.value = '确认用户名与目标账号不一致，请重新输入'
    return
  }
  if (resetPwdMode.value === 'CUSTOM' && (resetPwdCustom.value.length < 6 || resetPwdCustom.value.length > 64)) {
    resetPwdError.value = '新密码长度需 6-64 字符'
    return
  }
  resetPwdSubmitting.value = true
  try {
    const res = (await api.post(`/api/admin/users/${u.id}/reset-password`, {
      mode: resetPwdMode.value,
      newPassword: resetPwdMode.value === 'CUSTOM' ? resetPwdCustom.value : undefined,
      confirmUsername: resetPwdConfirmUsername.value.trim(),
    })) as unknown as { reset: boolean; temporaryPassword?: string; notice?: string }
    resetPwdCustom.value = ''
    if (res?.temporaryPassword) {
      resetPwdGenerated.value = res.temporaryPassword
    } else {
      ElMessage.success(`已重置「${u.username}」的密码，原登录状态已全部失效`)
      resetPwdVisible.value = false
    }
  } catch (e) {
    resetPwdError.value = getErrMessage(e, '重置密码失败')
  } finally {
    resetPwdSubmitting.value = false
  }
}

async function copyTempPassword() {
  if (!resetPwdGenerated.value) return
  try {
    await navigator.clipboard.writeText(resetPwdGenerated.value)
    ElMessage.success('临时密码已复制到剪贴板')
  } catch {
    ElMessage.warning('浏览器限制自动复制，请手动选中密码复制')
  }
}

/**
 * v2.2.6（体验审计 P1「邮件闭环缺口」）：管理员代设邮箱。
 * 未绑定邮箱的账号无法自助验证邮箱（需邮件通道）、也无法走「用户名+注册邮箱」
 * 自助找回密码——死循环。管理员线下核实身份后代设邮箱即可恢复三要素重置链路。
 */
async function openSetEmail(u: UserRow) {
  let email = ''
  try {
    const r = await ElMessageBox.prompt(
      u.email
        ? `为「${u.username}」更换绑定邮箱（当前：${u.email}）。请先在线下核实用户身份；绑定后该用户可用「用户名 + 注册邮箱 + 新密码」自助找回密码。`
        : `为「${u.username}」绑定邮箱。请先在线下核实用户身份；绑定后该用户可用「用户名 + 注册邮箱 + 新密码」自助找回密码（无需邮件通道）。`,
      u.email ? '更换绑定邮箱' : '设置绑定邮箱',
      {
        confirmButtonText: '下一步',
        cancelButtonText: '取消',
        inputPlaceholder: 'user@example.com（留空表示解绑）',
        inputValidator: (v: string) => {
          const t = (v || '').trim()
          if (!t) return true // 留空=解绑
          return (/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(t) && t.length <= 128) || '邮箱格式不正确'
        },
      },
    )
    email = String(r.value || '').trim()
  } catch {
    return
  }
  // 二次确认用户名（与重置密码同一防误操作级别）
  let confirmUsername = ''
  try {
    const r2 = await ElMessageBox.prompt(
      email
        ? `即将把「${u.username}」的绑定邮箱设为 ${email}，并标记为已验证（等同管理员已线下核实归属）。输入完整用户名确认：`
        : `即将解绑「${u.username}」的绑定邮箱。输入完整用户名确认：`,
      '二次确认',
      { confirmButtonText: '确认设置', cancelButtonText: '取消' },
    )
    confirmUsername = String(r2.value || '').trim()
  } catch {
    return
  }
  if (confirmUsername !== u.username) {
    ElMessage.error('确认用户名与目标账号不一致，已取消')
    return
  }
  try {
    const res = (await api.post(`/api/admin/users/${u.id}/set-email`, { email, confirmUsername })) as unknown as { notice?: string }
    ElMessage.success(res?.notice || '邮箱已更新')
    fetchUsers()
  } catch (e) {
    ElMessage.error(getErrMessage(e, '设置邮箱失败'))
  }
}

async function toggleBan(u: UserRow) {
  // 解禁是恢复性操作，直接执行
  if (u.banned) {
    try {
      await api.post(`/api/admin/users/${u.id}/unban`)
      ElMessage.success('已解禁')
      fetchUsers()
    } catch (e) {
      ElMessage.error(getErrMessage(e, '操作失败'))
    }
    return
  }

  // 禁用是不可逆操作：被禁账号立即无法登录与调用接口，且界面没有解封入口（P2-07）
  try {
    await ElMessageBox.confirm(
      `确认禁用「${u.username}」？禁用会持久保存（重启后仍生效），该账号将立即无法登录和使用。`,
      '确认禁用',
      { type: 'warning', confirmButtonText: '确认禁用', cancelButtonText: '取消' },
    )
  } catch {
    return // 用户取消
  }

  try {
    await api.post(`/api/admin/users/${u.id}/ban`)
    ElMessage.success('已禁用（已持久保存，重启后仍生效）')
    fetchUsers()
  } catch (e) {
    ElMessage.error(getErrMessage(e, '操作失败'))
  }
}

async function fetchMetrics() {
  try {
    metrics.value = normalizeMetrics(await api.get('/api/admin/metrics'))
  } catch (e) {
    ElMessage.error(getErrMessage(e, '获取指标失败'))
  }
}

// P2-21：定时器句柄——组件卸载时清理，此前离开页面仍每 30s 请求，
// 登出后触发 401 → 全页跳转
let overviewTimer: ReturnType<typeof setInterval> | undefined
onUnmounted(() => {
  if (overviewTimer) clearInterval(overviewTimer)
  stopUsageTimers()
  stopRefreshTick()
})

onMounted(() => {
  fetchOverview()
  fetchJobs()
  fetchUsers()
  fetchMetrics()
  // v1.99.0：数据源列表与其它标签一并在首屏并行加载。
  // 此前 sources 只在切到该标签时才拉取，首屏「共 0 个来源…暂无数据源」与
  // 总览页的「数据源拉取异常」告警同时出现，观感自相矛盾（线上实测）。
  fetchSources()
  overviewTimer = setInterval(() => {
    if (activeTab.value === 'overview') fetchOverview()
  }, 30000)
})
</script>

<style scoped>
.self-pwd-link { text-decoration: none; display: inline-flex; align-items: center; }
.rp-body { color: var(--c-text); font-size: 14px; }
.rp-target { margin: 0 0 8px; }
.rp-note { margin: 8px 0; font-size: 12px; color: var(--c-text-secondary); line-height: 1.6; }
.rp-radio-group { display: flex; flex-direction: column; gap: 8px; margin-bottom: 14px; }
.rp-radio { display: flex; align-items: center; gap: 8px; cursor: pointer; }
.rp-field { display: flex; flex-direction: column; gap: 6px; margin-bottom: 12px; }
.rp-field label { font-size: 13px; color: var(--c-text-secondary); }
.rp-field input { min-height: 40px; padding: 0 12px; border: 1px solid var(--c-border); border-radius: var(--radius-md); background: var(--c-surface); color: var(--c-text); font: inherit; }
.rp-error { margin: 8px 0 0; padding: 8px 10px; border-radius: var(--radius-md); background: var(--c-bg-alt); color: var(--c-danger); font-size: 13px; }
.rp-result { padding: 12px; border: 1px solid var(--brand-primary); border-radius: var(--radius-md); background: var(--brand-primary-50); }
.rp-result-label { margin: 0 0 8px; font-size: 13px; font-weight: 600; }
.rp-pwd-box { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 10px 12px; border-radius: var(--radius-md); background: var(--c-surface); border: 1px solid var(--c-border); }
.rp-pwd-code { font-size: 18px; font-weight: 700; letter-spacing: 1px; color: var(--c-text); user-select: all; word-break: break-all; }
.rp-submit-btn { padding: 8px 16px; font-size: 14px; }
.metrics-scope-banner { display:flex; justify-content:space-between; align-items:center; gap:16px; flex-wrap:wrap; padding:12px 16px; margin-bottom:16px; border:1px solid var(--c-border); border-radius:var(--radius-md); background:var(--c-bg-alt); color:var(--c-text-secondary); font-size:13px; line-height:1.6; }
.test-filter-check { display:inline-flex; align-items:center; gap:6px; cursor:pointer; font-size:13px; color:var(--c-text-secondary); }
.test-tag { display:inline-block; padding:1px 6px; margin-left:4px; font-size:11px; border-radius:var(--radius-sm); background:var(--brand-primary-50); color:var(--brand-primary); }
.ops { display:flex; gap:6px; flex-wrap:wrap; align-items:center; }

.admin-page {
  max-width: 1080px;
  margin: 0 auto;
  padding: 4px 0 32px;
}

/* ── 头部 ── */
.btn-refresh-all {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 10px 20px;
  font-family: var(--font-sans);
  font-size: 14px;
  font-weight: 600;
  color: var(--c-on-primary);
  background: var(--brand-primary);
  border: none;
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: background-color var(--transition-fast);
  white-space: nowrap;
}

.btn-refresh-all:hover:not(:disabled) {
  background: var(--brand-primary-hover);
}

.btn-refresh-all:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.spinner {
  width: 12px;
  height: 12px;
  /* R10-F09：随主题翻转。写死白在暗色下（品牌色提亮为 #14b8a6）仅 2.49:1，
     低于 WCAG 1.4.11 非文本对比 3:1；改用继承的 currentColor（= --c-on-primary）。 */
  border: 2px solid color-mix(in srgb, currentColor 40%, transparent);
  border-top-color: currentColor;
  border-radius: 50%;
  animation: spin 0.7s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

/* ── 标签页 ── */
.admin-tabs {
  display: flex;
  gap: 4px;
  margin-bottom: 16px;
  padding: 4px;
  background: var(--c-bg-alt);
  border-radius: var(--radius-lg);
  overflow-x: auto;
  scrollbar-width: none;
}

.admin-tabs::-webkit-scrollbar {
  display: none;
}

.tab-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 9px 18px;
  font-family: var(--font-sans);
  font-size: 14px;
  font-weight: 500;
  color: var(--c-text-secondary);
  background: transparent;
  border: none;
  border-radius: var(--radius-md);
  cursor: pointer;
  white-space: nowrap;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}

.tab-btn:hover {
  color: var(--c-text);
}

.tab-btn.active {
  color: var(--c-text);
  background: var(--c-surface);
  font-weight: 600;
  box-shadow: var(--shadow-sm);
}

.tab-badge {
  min-width: 18px;
  padding: 1px 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--c-on-primary);
  background: var(--brand-primary);
  border-radius: var(--radius-full);
  text-align: center;
}

/* ── 面板 ── */
.panel {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

/* ── 统计卡片 ── */
.cards {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 12px;
}

.overview-error {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  padding: 48px 24px;
  margin-top: 16px;
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
  color: var(--c-warning);
  text-align: center;
}

/* 首屏加载占位（v1.106.1）：与总览里的卡片/图表同构，避免空态先闪一下 */
.overview-loading {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 24px;
  margin-top: 16px;
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
}

.overview-loading .sk-line {
  height: 14px;
  width: 62%;
  border-radius: var(--radius-sm);
  background: var(--c-bg-alt);
}

.overview-loading .sk-line.short {
  width: 34%;
}

.overview-loading p {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--c-text-tertiary);
}

.overview-error p {
  color: var(--c-text-secondary);
  margin: 0;
}

.overview-error .btn-retry {
  padding: 8px 20px;
  border-radius: var(--radius-md);
  border: 1px solid var(--brand-primary);
  background: var(--brand-primary);
  color: var(--c-on-primary);
  cursor: pointer;
  font-size: 14px;
}

.stat-card {
  padding: 18px 16px;
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
  text-align: center;
}

.stat-value {
  font-family: var(--font-mono);
  font-size: 28px;
  font-weight: 700;
  line-height: 1.1;
  color: var(--brand-primary);
  font-variant-numeric: tabular-nums;
}

.stat-label {
  margin-top: 6px;
  font-size: 13px;
  color: var(--c-text-tertiary);
}

.stat-card.ok .stat-value { color: var(--c-success); }
.stat-card.off .stat-value { color: var(--c-text-quaternary); }

.overview-meta {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
  font-size: 13px;
  color: var(--c-text-secondary);
  padding: 12px 16px;
  background: var(--c-bg-alt);
  border-radius: var(--radius-md);
}

.overview-meta b { color: var(--c-text); font-weight: 600; }

/* ── 数据源告警横幅（v1.38.0）── */
.alert-banner {
  display: flex;
  align-items: flex-start;
  gap: 14px;
  padding: 16px 18px;
  background: var(--c-danger-light);
  border: 1px solid var(--c-danger);
  border-radius: var(--radius-lg);
}

.alert-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  flex-shrink: 0;
  margin-top: 1px;
  font-size: 14px;
  font-weight: 700;
  /* 实色危险底的文字必须随主题翻转（暗色下 --c-danger 提亮成 #f87171，白字仅 2.77:1） */
  color: var(--c-on-danger);
  background: var(--c-danger);
  border-radius: 50%;
}

.alert-body {
  flex: 1;
  min-width: 0;
}

.alert-body b {
  display: block;
  margin-bottom: 8px;
  font-size: 14px;
  color: var(--c-danger);
}

.alert-list {
  list-style: none;
  margin: 0 0 8px;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.alert-list li {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
  font-size: 13px;
  line-height: 1.6;
}

.alert-src {
  font-weight: 600;
  color: var(--c-text);
}

.alert-err {
  color: var(--c-text-secondary);
  word-break: break-all;
}

.alert-times {
  font-size: 12px;
  /* 阶段三实测：tertiary 压在 danger-light 底上只有 4.39:1（< 4.5），降一档到 secondary */
  color: var(--c-text-secondary);
}

.alert-hint {
  margin: 0;
  font-size: 12px;
  line-height: 1.7;
  color: var(--c-text-tertiary);
}

.alert-hint code {
  padding: 1px 5px;
  font-family: var(--font-mono);
  font-size: 12px;
  color: var(--c-text-secondary);
  background: var(--c-surface);
  border-radius: var(--radius-xs);
}

.alert-action {
  flex-shrink: 0;
  align-self: center;
  padding: 8px 16px;
  font-family: var(--font-sans);
  font-size: 13px;
  font-weight: 600;
  color: var(--c-danger);
  background: var(--c-surface);
  border: 1px solid var(--c-danger);
  border-radius: var(--radius-md);
  cursor: pointer;
  white-space: nowrap;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}

.alert-action:hover {
  color: #fff;
  background: var(--c-danger);
}

/* 拉取失败的单元格：让异常行在表格里能一眼扫出来 */
/* v2.3.0（Q11）：已注销账号的排行榜标识（弱化显示，避免误认为用户名异常） */
.cell-missing-user { color: var(--c-text-tertiary); font-style: italic; }
.cell-error {
  color: var(--c-danger);
  font-weight: 600;
}

/* ── 图表区 ── */
.chart-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(0, 1fr);
  gap: 16px;
}

.chart-card {
  padding: 18px;
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
  min-width: 0;
}

.chart-card h3 {
  margin: 0 0 14px;
  font-family: var(--font-sans);
  font-size: 14px;
  font-weight: 600;
  color: var(--c-text);
  display: flex;
  align-items: baseline;
  gap: 8px;
}

.chart-hint {
  font-size: 12px;
  font-weight: 400;
  color: var(--c-text-quaternary);
}

.chart-empty {
  margin: 0;
  padding: 20px 0;
  font-size: 13px;
  color: var(--c-text-tertiary);
  text-align: center;
}

/* 水平条形图 */
.bar-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.bar-row {
  display: grid;
  grid-template-columns: 120px minmax(0, 1fr) 92px;
  align-items: center;
  gap: 10px;
}

.bar-name {
  font-size: 13px;
  color: var(--c-text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.bar-track {
  position: relative;
  height: 14px;
  background: var(--c-bg-alt);
  border-radius: var(--radius-full);
  overflow: hidden;
}

/* total 条（底）与 active 条（覆盖）叠放：一眼看出「有效 vs 失效」比例 */
.bar-fill {
  position: absolute;
  inset: 0 auto 0 0;
  background: var(--c-border-strong);
  border-radius: var(--radius-full);
}

.bar-fill.active-part {
  background: var(--brand-primary);
}

.bar-value {
  font-size: 13px;
  font-weight: 600;
  color: var(--c-text);
  text-align: right;
  font-variant-numeric: tabular-nums;
}

.bar-value em {
  font-style: normal;
  font-weight: 400;
  color: var(--c-text-quaternary);
  font-size: 12px;
}

/* 环形图 */
.donut-wrap {
  display: flex;
  align-items: center;
  gap: 20px;
  flex-wrap: wrap;
}

.donut {
  position: relative;
  width: 116px;
  height: 116px;
  border-radius: 50%;
  flex-shrink: 0;
}

.donut-hole {
  position: absolute;
  inset: 22px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  background: var(--c-surface);
  border-radius: 50%;
}

.donut-hole b {
  font-size: 20px;
  font-weight: 700;
  color: var(--c-text);
  font-variant-numeric: tabular-nums;
}

.donut-hole span {
  font-size: 12px;
  color: var(--c-text-tertiary);
}

.legend {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 7px;
  flex: 1;
  min-width: 140px;
}

.legend li {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--c-text-secondary);
}

.legend i {
  width: 9px;
  height: 9px;
  border-radius: var(--radius-xs);
  flex-shrink: 0;
}

.legend b {
  margin-left: auto;
  color: var(--c-text);
  font-variant-numeric: tabular-nums;
}

/* 趋势图 */
.chart-card.full { grid-column: 1 / -1; }

.trend-legend {
  display: flex;
  gap: 16px;
  margin-bottom: 12px;
  font-size: 12px;
  color: var(--c-text-tertiary);
}

.trend-legend .dot {
  display: inline-block;
  width: 9px;
  height: 9px;
  border-radius: var(--radius-xs);
  margin-right: 6px;
}

.trend-legend .dot.jobs { background: var(--brand-primary); }
.trend-legend .dot.users { background: var(--brand-accent); }

.trend-chart {
  display: flex;
  align-items: flex-end;
  gap: 8px;
  height: 140px;
}

.trend-col {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  height: 100%;
}

.trend-bars {
  display: flex;
  align-items: flex-end;
  justify-content: center;
  gap: 3px;
  width: 100%;
  flex: 1;
  min-height: 0;
}

.trend-bar {
  width: 12px;
  border-radius: var(--radius-xs) var(--radius-xs) 0 0;
  transition: height var(--transition-base);
}

.trend-bar.jobs { background: var(--brand-primary); }
.trend-bar.users { background: var(--brand-accent); }

.trend-label {
  font-size: 12px;
  color: var(--c-text-tertiary);
  white-space: nowrap;
}

.trend-num {
  font-size: 10px;
  color: var(--c-text-quaternary);
  font-variant-numeric: tabular-nums;
}

/* ── 工具栏 ── */
.toolbar {
  display: flex;
  gap: 10px;
  align-items: center;
  flex-wrap: wrap;
  padding: 14px 16px;
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
}

.search-input,
.select-input {
  padding: 9px 12px;
  font-family: var(--font-sans);
  font-size: 14px;
  color: var(--c-text);
  background: var(--c-bg-alt);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  outline: none;
  transition: border-color var(--transition-fast), box-shadow var(--transition-fast);
}

.search-input {
  flex: 1;
  min-width: 180px;
  background: var(--c-surface);
}

.search-input:focus,
.select-input:focus {
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 3px rgba(15, 118, 110, 0.12);
}

.ghost-btn {
  padding: 9px 16px;
  font-family: var(--font-sans);
  font-size: 14px;
  color: var(--c-text);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  cursor: pointer;
  white-space: nowrap;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}

.ghost-btn:hover:not(:disabled) {
  color: var(--brand-primary);
  border-color: var(--brand-primary);
}

.ghost-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

/* 已下线来源开关（v1.107.0）：默认隐藏，避免与活源平铺 */
.retired-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--c-text-secondary);
  white-space: nowrap;
  cursor: pointer;
}

.row-retired td {
  opacity: 0.65;
}

/* 行内次要操作（立即重试） */
.link-btn {
  margin-left: 6px;
  padding: 0;
  font-family: var(--font-sans);
  font-size: 12px;
  color: var(--brand-primary);
  background: none;
  border: none;
  cursor: pointer;
  text-decoration: underline;
}

.link-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.tip {
  font-size: 13px;
  color: var(--c-text-tertiary);
  line-height: 1.6;
}

/* v2.2.6：AI 用量统计口径徽标（与系统指标「进程内实时」明确区分） */
.scope-badge {
  display: inline-block;
  padding: 2px 10px;
  border-radius: var(--radius-full);
  font-size: 12px;
  font-weight: 600;
  background: rgba(59, 130, 246, 0.12);
  color: var(--c-info);
}

/* ── 表格 ── */
.table-wrap {
  overflow-x: auto;
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
}

.data-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}

.data-table th,
.data-table td {
  padding: 11px 14px;
  text-align: left;
  border-bottom: 1px solid var(--c-border-light);
  white-space: nowrap;
}

.data-table th {
  font-weight: 600;
  font-size: 13px;
  color: var(--c-text-tertiary);
  background: var(--c-bg-alt);
  position: sticky;
  top: 0;
  z-index: 1;
}

.data-table tbody tr:last-child td {
  border-bottom: none;
}

.data-table tbody tr:hover {
  background: var(--c-bg-alt);
}

.data-table td.note {
  white-space: normal;
  max-width: 300px;
  font-size: 12px;
  color: var(--c-text-tertiary);
  line-height: 1.6;
}

.strong { font-weight: 600; color: var(--c-text); }

.mono {
  font-family: var(--font-mono);
  font-size: 12px;
  color: var(--c-text-secondary);
}

.ellipsis {
  max-width: 220px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pill {
  display: inline-block;
  margin-left: 6px;
  padding: 1px 7px;
  font-size: 12px;
  font-weight: 600;
  border-radius: var(--radius-full);
  vertical-align: middle;
}

.pill.accent {
  color: var(--brand-accent);
  background: var(--brand-accent-light);
}

.badge-ok { color: var(--c-success); font-weight: 600; }
.badge-off { color: var(--c-danger); font-weight: 600; }
.badge-warn { color: var(--c-warning); font-weight: 600; }
.badge-mute { color: var(--c-text-quaternary); font-weight: 600; }

.ops {
  display: flex;
  gap: 6px;
}

.mini-btn {
  padding: 5px 11px;
  font-family: var(--font-sans);
  font-size: 12px;
  color: var(--c-text);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
}

.mini-btn:hover {
  border-color: var(--brand-primary);
  color: var(--brand-primary);
}

.mini-btn.danger {
  color: var(--c-danger);
  border-color: var(--c-danger);
}

.mini-btn.danger:hover {
  background: var(--c-danger-light);
}

.empty-cell {
  text-align: center;
  color: var(--c-text-tertiary);
  padding: 32px !important;
}

.pager {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 14px;
  font-size: 13px;
  color: var(--c-text-secondary);
}

/* ── 指标 ── */
.metrics-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(230px, 1fr));
  gap: 14px;
}

.metric-block {
  padding: 16px 18px;
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
}

.metric-block h3 {
  margin: 0 0 12px;
  font-family: var(--font-sans);
  font-size: 14px;
  font-weight: 600;
  color: var(--c-text);
}

.metric-row {
  display: flex;
  justify-content: space-between;
  gap: 12px;
  padding: 5px 0;
  font-size: 13px;
  color: var(--c-text-secondary);
}

/* P2-D：检索缓存子行——与主缓存行视觉区隔（缩进 + 弱化） */
.metric-row.metric-sub {
  padding-left: 12px;
  color: var(--c-text-tertiary);
  font-size: 13px;
}

.metric-row b {
  color: var(--brand-primary);
  font-variant-numeric: tabular-nums;
}

/* ── 响应式 ── */
/* R10-D10：900 → 960（最近标准档；与导航折叠档 960 对齐） */
@media (max-width: 960px) {
  .chart-grid {
    grid-template-columns: 1fr;
  }
  .bar-row {
    grid-template-columns: 96px minmax(0, 1fr) 78px;
  }
  .btn-refresh-all {
    justify-content: center;
  }
}

/* R10-D10：600 → 640（最近标准档「紧凑」档） */
@media (max-width: 640px) {
  .stat-value { font-size: 24px; }
  .trend-chart { height: 110px; }
  .trend-bar { width: 8px; }
  .trend-num { display: none; }
  /* 窄屏下 5 个页签横滑时末项不可见且无提示 → 改为换行，全部可见可点 */
  .admin-tabs {
    flex-wrap: wrap;
    overflow-x: visible;
  }
  .admin-tabs .tab-btn {
    flex: 1 1 auto;
  }
}

/* ── AI 用量看板（v1.101.0） ── */
.usage-toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}
.usage-days {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--c-text-secondary);
}
.usage-days-select {
  padding: 6px 10px;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-sm);
  background: var(--c-bg);
  color: var(--c-text);
}
.usage-num {
  font-size: 28px;
  font-weight: 700;
  color: var(--c-text);
  padding: 4px 0 8px;
}
.usage-h {
  margin: 24px 0 12px;
  font-size: 15px;
  color: var(--c-text);
}
.usage-table-wrap {
  overflow-x: auto;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
}
.usage-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
.usage-table th,
.usage-table td {
  padding: 10px 14px;
  text-align: left;
  border-bottom: 1px solid var(--c-border-light);
  white-space: nowrap;
}
.usage-table th {
  font-weight: 600;
  color: var(--c-text-tertiary);
  background: var(--c-bg-alt);
}
.usage-table tbody tr:last-child td {
  border-bottom: none;
}
.usage-trend {
  display: flex;
  align-items: flex-end;
  gap: 3px;
  height: 110px;
  padding: 8px 4px 0;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
}
.usage-trend-col {
  flex: 1;
  display: flex;
  align-items: flex-end;
  height: 100%;
}
.usage-trend-bar {
  width: 100%;
  background: var(--chart-1);
  border-radius: var(--radius-xs) var(--radius-xs) 0 0;
  min-height: 2px;
}

/* ── 意见反馈处理（v1.103.0） ── */
.fb-admin-list { display: flex; flex-direction: column; gap: 12px; }
.fb-admin-card { border: 1px solid var(--c-border-light); border-radius: var(--radius-lg); padding: 14px 16px; background: var(--c-surface); }
.fb-admin-head { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; margin-bottom: 8px; font-size: 12px; }
.fb-admin-type { font-weight: 600; color: var(--c-text-secondary); }
.fb-admin-status { padding: 2px 10px; border-radius: var(--radius-full); }
.fb-st-open { background: var(--c-danger-light); color: var(--c-danger); }
.fb-st-processing { background: var(--c-warning-light); color: var(--c-warning); }
.fb-st-resolved { background: var(--c-success-light); color: var(--c-success); }
.fb-admin-time { color: var(--c-text-tertiary); }
.fb-admin-contact { color: var(--c-text-tertiary); }
.fb-admin-content { font-size: 13px; color: var(--c-text); line-height: 1.7; white-space: pre-wrap; }
.fb-admin-reply { margin-top: 8px; font-size: 13px; color: var(--c-info); background: var(--c-bg-alt); border-radius: var(--radius-sm); padding: 8px 10px; }
.fb-admin-actions { margin-top: 10px; display: flex; flex-direction: column; gap: 8px; }
.fb-admin-btns { display: flex; gap: 8px; }
.fb-resolve { color: var(--brand-primary); border-color: var(--brand-primary); }

.usage-loading {
  padding: 12px 0;
}
.usage-slow-hint {
  display: block;
  margin-top: 6px;
  font-size: 12px;
  color: var(--c-text-tertiary);
}
</style>
