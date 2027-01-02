<template>
  <div class="knowledge-page">
    <WorkspaceLead chapter="面试训练" title="面试知识库" scene="paper"
      summary="搜索笔记或直接提问，也可以把面试资料导入自己的知识库。" />

    <!-- 知识库状态提示（v1.34.1 UX P3-5）：
         知识库依赖外部 Embedding 服务，故障时此前完全静默——用户只会觉得"怎么搜都搜不到"。
         现明确告知「当前不可用 + AI 仍会用通用知识作答」，避免被误判为产品坏了。 -->
    <div v-if="ragStatus && !ragStatus.available" class="rag-notice fade-in">
      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" aria-hidden="true">
        <path d="M12 9v4 M12 17h.01 M10.3 3.9 1.8 18a2 2 0 0 0 1.7 3h17a2 2 0 0 0 1.7-3L13.7 3.9a2 2 0 0 0-3.4 0z"
          stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
      </svg>
      <span>{{ ragStatus.notice || '知识库暂时不可用，AI 将基于通用知识作答。' }}</span>
      <button type="button" class="link-btn rag-retry-btn" :disabled="ragChecking" @click="retryRagStatus">
        {{ ragChecking ? '检测中…' : '重试连接' }}
      </button>
    </div>

    <!-- Tab 切换 -->
    <div class="tab-switch">
      <button :class="{ active: tab === 'ask' }" @click="tab = 'ask'">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z"
            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
        RAG 问答
      </button>
      <button :class="{ active: tab === 'search' }" @click="tab = 'search'">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M11 19a8 8 0 1 0 0-16 8 8 0 0 0 0 16zM21 21l-4.35-4.35"
            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
        快速检索
      </button>
      <button :class="{ active: tab === 'import' }" @click="tab = 'import'">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M12 5v14M5 12h14" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
        </svg>
        导入知识
      </button>
      <button :class="{ active: tab === 'manage' }" @click="switchTab('manage')">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M4 6h16M4 12h16M4 18h10" stroke="currentColor" stroke-width="2" stroke-linecap="round"/>
        </svg>
        我的条目
      </button>
      <button :class="{ active: tab === 'wrong' }" @click="switchTab('wrong')">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M12 9v4 M12 17h.01 M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"
            stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
        错题总结
      </button>
      <button :class="{ active: tab === 'summary' }" @click="switchTab('summary')">
        <svg width="14" height="14" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M3 3v18h18 M7 14l4-4 4 4 5-5" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
        </svg>
        题目汇总
      </button>
    </div>

    <!-- 快速检索（G7）：此前 /api/knowledge/search 有实现、无界面。
         它只做向量检索、不调大模型 —— 给用户一条零 AI 成本的查库路径 -->
    <div v-if="tab === 'search'" class="ask-section fade-in">
      <div class="field-row">
        <label>检索关键词</label>
        <BaseInput v-model="searchQuery" block placeholder="例如：HashMap 扩容、线程池拒绝策略" />
      </div>
      <div class="search-actions">
        <BaseButton variant="gradient" :loading="searchLoading"
          :disabled="searchLoading" @click="searchKnowledge">
          {{ searchLoading ? '检索中…' : '检索' }}
        </BaseButton>
        <span class="search-hint">只在知识库里找相似片段，不生成回答 —— 不消耗 AI 额度。个人导入条目优先排序，低于相关度门槛的噪声片段已自动过滤。</span>
      </div>
      <p v-if="searchEmptyInput" class="search-input-err" role="alert">{{ searchEmptyInput }}</p>

      <div v-if="searchError" class="search-error" role="alert">
        <div>{{ searchError }}</div>
        <div class="search-error-actions">
          <BaseButton variant="ghost" size="sm" :loading="searchLoading" @click="searchKnowledge">重试检索</BaseButton>
          <span class="search-fallback-note">
            {{ searchHits.length > 0
              ? '下方暂时保留了上次检索成功的结果供参考（非本次实时结果）。'
              : '也可切到「我的条目」直接浏览已导入的原文，或等检索层恢复后再试。' }}
          </span>
        </div>
      </div>

      <div v-if="searched && !searchLoading && !searchError && !searchHits.length" class="search-empty">
        知识库里没有匹配的内容。换个说法试试（如「Spring 事务失效」「项目难点」「缓存穿透」），或到「导入知识」补一条。
      </div>

      <div v-if="ownedSearchHits.length" class="batch-bar">
        <label class="batch-check"><input type="checkbox" :checked="allOwnedSearchSelected" @change="toggleSelectAllSearch" /> 全选本次我的条目（{{ ownedSearchHits.length }}）</label>
        <span>已选 {{ selectedSearchIds.length }} 条</span>
        <BaseButton variant="ghost" size="sm" :disabled="batchBusy || selectedSearchIds.length === 0" @click="batchRemove(selectedSearchIds, 'search')">
          {{ batchBusy ? '删除中…' : '批量删除已选' }}
        </BaseButton>
      </div>

      <div v-if="searchHits.length" class="search-list">
        <div v-for="(h, i) in searchHits" :key="h.id || i" class="search-item">
          <div class="search-item-head">
            <label v-if="h.owned && h.id" class="head-check" title="选中后可批量删除">
              <input type="checkbox" :checked="selectedSearchIds.includes(h.id)" @change="toggleOneSearchId(h.id)" />
            </label>
            <span class="search-rank">#{{ i + 1 }}</span>
            <span class="cat-badge">{{ h.category || '通用' }}</span>
            <span class="source-badge" :class="{ mine: h.owned }">{{ h.sourceLabel }}</span>
            <span class="search-sim">相似度 {{ formatSimilarity(h.similarity) }}</span>
            <!-- G-01：只有本人导入的条目才可编辑/删除（共享知识不可改） -->
            <button v-if="h.owned && h.id" class="link-btn" type="button" @click="openEditItem(h)">编辑</button>
            <button
              v-if="h.owned && h.id"
              class="link-btn"
              type="button"
              @click="removeDoc(h.id)"
            >删除</button>
          </div>
          <div class="search-content">{{ h.content }}</div>
        </div>
      </div>
    </div>

    <!-- RAG 问答 -->
    <div v-if="tab === 'ask'" class="ask-section fade-in">
      <div class="field-row">
        <label>你的问题</label>
        <BaseTextarea v-model="question" :rows="3" placeholder="例如：HashMap 的底层原理是什么？" />
      </div>
      <BaseButton variant="gradient" :loading="loading" :disabled="loading" @click="ask">
        {{ loading ? '查询中…' : 'AI 知识问答' }}
      </BaseButton>

      <!-- 等待进度（v1.34.1 UX P2-4）：RAG 问答实测约 12s，给出实时秒数与预期区间 -->
      <div v-if="loading" class="loading-hint">
        正在检索知识库并生成回答… 已等待 {{ askElapsedSec }}s（通常 5–15 秒；知识库空闲后首次检索需唤醒，约 20–30 秒）
      </div>

      <div v-if="answer" class="answer-card fade-in-up">
        <div class="answer-head">
          <svg width="16" height="16" viewBox="0 0 24 24" fill="none">
            <path d="M12 2a10 10 0 1 0 10 10A10 10 0 0 0 12 2z M12 16v-4 M12 8h.01"
              stroke="var(--brand-primary)" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
          <h4>AI 回答</h4>
        </div>
        <div class="md-body" v-html="renderedAnswer"></div>
      </div>
    </div>

    <!-- 导入知识 -->
    <div v-else-if="tab === 'import'" class="import-section fade-in">
      <!-- v1.99.0：检索层不可用时如实说明真实后果（向量化失败不会假成功保存） -->
      <div v-if="ragStatus && !ragStatus.available" class="rag-import-notice" role="status">
        <span>注意：知识库向量服务当前处于降级状态（可能在冷启动）。导入依赖向量化，失败时会明确报错且不会写入半截数据；
          建议先点右上角「重试连接」确认恢复后再导入。</span>
      </div>
      <div class="field-row">
        <label>分类 <span class="hint">可选</span></label>
        <BaseInput v-model="category" block placeholder="例如：Spring、Java 基础" />
      </div>
      <div class="field-row">
        <label>知识点内容 <span class="hint">每行一条，建议 200 字以内</span></label>
        <BaseTextarea v-model="importText" :rows="10"
          placeholder="例如：&#10;HashMap 基于哈希表实现，JDK 8 后采用数组+链表+红黑树结构。&#10;ConcurrentHashMap 在 JDK 8 中使用 CAS + synchronized 实现。" />
      </div>
      <BaseButton variant="gradient" :loading="importing" :disabled="importing" @click="importKnowledge">
        {{ importing ? '导入中…' : '批量导入' }}
      </BaseButton>

      <div v-if="importResult" class="result-card fade-in-up" :class="importResult.success ? 'success' : 'error'">
        <span>{{ importResult.message }}</span>
      </div>
    </div>

    <!-- 错题总结 -->
    <div v-else-if="tab === 'wrong'" class="wrong-section fade-in">
      <div class="wrong-controls">
        <div class="field-row inline">
          <label>错题阈值</label>
          <select v-model.number="threshold" aria-label="错题阈值" @change="loadWrong">
            <option :value="60">低于 60 分</option>
            <option :value="70">低于 70 分</option>
            <option :value="80">低于 80 分</option>
            <option :value="90">低于 90 分</option>
          </select>
        </div>
        <BaseButton variant="ghost" size="sm" :loading="wrongLoading" :disabled="wrongLoading" @click="loadWrong">
          {{ wrongLoading ? '加载中…' : '刷新' }}
        </BaseButton>
      </div>

      <div v-if="wrongLoading" class="loading-hint">正在查询错题…</div>

      <!-- P2-19：拉取失败 ≠ 没有错题 -->
      <LoadErrorState
        v-else-if="wrongError"
        description="错题数据没能取到，这不代表你没有错题。通常是服务暂时波动，请稍后重试。"
        @retry="loadWrong"
      />

      <template v-else-if="wrongList.length">
        <div class="result-summary">
          共 <strong>{{ wrongList.length }}</strong> 道错题（评分低于 {{ threshold }} 分）
        </div>
        <div v-for="(q, idx) in wrongList" :key="q.id" class="wrong-card fade-in-up" :style="{ animationDelay: idx * 0.05 + 's' }">
          <div class="wrong-head">
            <span v-if="q.category" class="tag tag-category">{{ q.category }}</span>
            <span v-if="q.difficulty" class="tag" :class="diffClass(q.difficulty)">{{ q.difficulty }}</span>
            <span class="wrong-score" :style="{ color: getScoreColor(q.evaluationScore) }">{{ q.evaluationScore }} 分</span>
            <span class="wrong-job">{{ q.jobDescription }}</span>
          </div>
          <h4 class="wrong-question">{{ q.question }}</h4>
          <div class="wrong-body">
            <div v-if="q.userAnswer" class="wrong-field">
              <span class="field-label">你的回答</span>
              <div class="field-content">{{ q.userAnswer }}</div>
            </div>
            <div v-if="q.referenceAnswer" class="wrong-field">
              <span class="field-label">参考答案</span>
              <div class="field-content ref-answer">{{ q.referenceAnswer }}</div>
            </div>
            <div class="wrong-meta">
              <span>会话：{{ q.sessionId?.slice(0, 8) }}…</span>
              <span v-if="q.createdAt">{{ formatTime(q.createdAt) }}</span>
            </div>
          </div>
        </div>
      </template>

      <div v-else class="empty-state">
        <div class="empty-icon-wrap">
          <svg width="22" height="22" viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path d="M20 6L9 17l-5-5"
              stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
        </div>
        <div class="empty-text">暂无错题，继续加油！</div>
        <div class="empty-hint">完成模拟面试后，评分低于阈值的题目会自动汇总到这里</div>
      </div>
    </div>

    <!-- 题目汇总 -->
    <div v-else-if="tab === 'summary'" class="summary-section fade-in">
      <div v-if="summaryLoading" class="loading-hint">正在统计…</div>

      <template v-else-if="summary">
        <!-- 概览卡片 -->
        <div class="stat-grid">
          <div class="stat-card">
            <div class="stat-num">{{ summary.totalQuestions }}</div>
            <div class="stat-name">总题数</div>
          </div>
          <div class="stat-card">
            <div class="stat-num" style="color: var(--brand-primary)">{{ summary.answeredQuestions }}</div>
            <div class="stat-name">已答题</div>
          </div>
          <div class="stat-card">
            <div class="stat-num" :style="{ color: summary.wrongQuestions > 0 ? 'var(--c-danger)' : 'var(--c-success)' }">{{ summary.wrongQuestions }}</div>
            <div class="stat-name">错题数</div>
          </div>
          <div class="stat-card">
            <div class="stat-num" :style="{ color: scoreColor(summarySample) }">{{ scoreText(summarySample) }}</div>
            <div class="stat-name">平均分</div>
          </div>
        </div>

        <!-- 答题率进度条 -->
        <div v-if="summary.totalQuestions > 0" class="rate-bar-wrap">
          <div class="rate-bar-head">
            <span>答题率</span>
            <span>{{ ratePercent }}%</span>
          </div>
          <div class="rate-bar" role="progressbar" :aria-valuenow="ratePercent" aria-valuemin="0" aria-valuemax="100">
            <div class="rate-fill" :style="{ width: ratePercent + '%' }"></div>
          </div>
        </div>

        <!-- 按分类统计 -->
        <div v-if="summary.byCategory?.length" class="group-section">
          <h4 class="block-title">按分类统计</h4>
          <div v-for="(c, idx) in summary.byCategory" :key="idx" class="group-row">
            <div class="group-head">
              <span class="group-name">{{ c.category }}</span>
              <span class="group-score" :style="{ color: scoreColor(c) }">{{ scoreTextWithUnit(c) }}</span>
            </div>
            <div class="group-bar">
              <div class="group-bar-fill" :style="{ width: (c.total ? (c.answered / c.total) * 100 : 0) + '%', background: scoreFill(c) }"></div>
            </div>
            <div class="group-meta">
              共 {{ c.total }} 题 · 已答 {{ c.answered }} · 错题 {{ c.wrong }}
            </div>
          </div>
        </div>

        <!-- 按难度统计 -->
        <div v-if="summary.byDifficulty?.length" class="group-section">
          <h4 class="block-title">按难度统计</h4>
          <div v-for="(d, idx) in summary.byDifficulty" :key="idx" class="group-row">
            <div class="group-head">
              <span class="group-name">{{ diffLabel(d.difficulty) }}</span>
              <span class="group-score" :style="{ color: scoreColor(d) }">{{ scoreTextWithUnit(d) }}</span>
            </div>
            <div class="group-bar">
              <div class="group-bar-fill" :style="{ width: (d.total ? (d.answered / d.total) * 100 : 0) + '%', background: scoreFill(d) }"></div>
            </div>
            <div class="group-meta">
              共 {{ d.total }} 题 · 已答 {{ d.answered }} · 错题 {{ d.wrong }}
            </div>
          </div>
        </div>

        <div v-if="summary.totalQuestions === 0" class="empty-state">
          <div class="empty-icon-wrap">
            <svg width="22" height="22" viewBox="0 0 24 24" fill="none">
              <path d="M9 5H7a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2h-2 M9 5a2 2 0 0 0 2 2h2a2 2 0 0 0 2-2 M9 5a2 2 0 0 1 2-2h2a2 2 0 0 1 2 2 M9 12h6 M9 16h4"
                stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>
            </svg>
          </div>
          <div class="empty-text">暂无题目记录</div>
          <div class="empty-hint">完成模拟面试后，题目会自动汇总到这里</div>
        </div>
      </template>

      <div v-else class="empty-state">
        <div class="empty-icon-wrap">
          <svg width="22" height="22" viewBox="0 0 24 24" fill="none">
            <path d="M9 5H7a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2h-2 M9 5a2 2 0 0 0 2 2h2a2 2 0 0 0 2-2 M9 5a2 2 0 0 1 2-2h2a2 2 0 0 1 2 2 M9 12h6 M9 16h4"
              stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"/>
          </svg>
        </div>
        <div class="empty-text">暂无数据</div>
      </div>
    </div>
    <!-- 我的条目管理：分类筛选/重命名、编辑、批量删除 -->
    <div v-if="tab === 'manage'" class="manage-section fade-in">
      <div class="manage-head">
        <div>
          <h3 class="manage-title">我导入的知识条目（共 {{ manageTotalOwned }} 条）</h3>
          <p class="manage-sub">只显示你本人导入的内容，系统预置共享知识为只读；分类调整与批量删除即时生效。</p>
        </div>
        <BaseButton variant="ghost" size="sm" :disabled="manageLoading" @click="loadMyItems">{{ manageLoading ? '加载中…' : '刷新列表' }}</BaseButton>
      </div>

      <div v-if="manageError" class="search-error" role="alert">
        {{ manageError }} <BaseButton variant="ghost" size="sm" @click="loadMyItems">重试</BaseButton>
      </div>

      <div v-if="manageCategories.length" class="cat-chip-row" role="group" aria-label="按分类筛选我的条目">
        <button type="button" class="cat-chip" :class="{ active: manageCategory === '' }" @click="pickManageCategory('')">全部（{{ manageTotalOwned }}）</button>
        <button v-for="c in manageCategories" :key="c.name" type="button" class="cat-chip" :class="{ active: manageCategory === c.name }" @click="pickManageCategory(c.name)">
          {{ c.name }}（{{ c.count }}）
        </button>
      </div>

      <div v-if="manageCategory" class="cat-rename-row">
        <span>当前分类：<b>{{ manageCategory }}</b></span>
        <BaseInput v-model="renameCategoryTo" placeholder="输入新分类名称" />
        <BaseButton variant="ghost" size="sm" :disabled="catRenaming" @click="renameCategory">
          {{ catRenaming ? '处理中…' : '重命名此分类下我的条目' }}
        </BaseButton>
      </div>

      <div v-if="manageItems.length" class="batch-bar">
        <label class="batch-check"><input type="checkbox" :checked="allManageSelected" @change="toggleSelectAllManage" /> 全选当前筛选结果</label>
        <span>已选 {{ manageSelectedIds.length }} 条</span>
        <BaseButton variant="ghost" size="sm" :disabled="batchBusy || manageSelectedIds.length === 0" @click="batchRemove(manageSelectedIds, 'manage')">
          {{ batchBusy ? '删除中…' : '批量删除已选' }}
        </BaseButton>
      </div>

      <div v-if="!manageLoading && !manageError && !manageItems.length" class="search-empty">
        {{ manageCategory ? `「${manageCategory}」分类下暂无条目` : '你还没有导入任何个人知识条目，可先到「导入知识」添加（支持整段粘贴：项目复盘、常见八股、面试反思均可）。' }}
        <div style="margin-top: 10px;"><BaseButton variant="ghost" size="sm" @click="switchTab('import')">前往导入知识</BaseButton></div>
      </div>

      <div class="search-list">
        <div v-for="it in manageItems" :key="it.id" class="search-item">
          <div class="search-item-head">
            <label class="head-check" title="选中后可批量删除">
              <input type="checkbox" :checked="manageSelectedIds.includes(it.id)" @change="toggleOneManageId(it.id)" />
            </label>
            <span class="cat-badge">{{ it.category }}</span>
            <button class="link-btn" type="button" @click="openEditItem(it)">编辑</button>
            <button class="link-btn" type="button" :disabled="batchBusy" @click="removeDoc(it.id)">删除</button>
          </div>
          <div class="search-content">{{ it.content }}</div>
        </div>
      </div>
    </div>

    <!-- 编辑知识条目弹窗 -->
    <Teleport to="body">
      <div v-if="editOpen" class="modal-mask" role="dialog" aria-modal="true" aria-labelledby="kb-edit-title" @click.self="closeEditModal">
        <div class="kb-modal">
          <h3 id="kb-edit-title" class="kb-modal-title">编辑知识条目</h3>
          <label class="edit-label">分类（不超过 60 字）
            <input v-model="editCategory" class="edit-input" maxlength="60" placeholder="如：Spring、Java 基础" />
          </label>
          <label class="edit-label">知识内容（必填，最多 8192 字）
            <textarea v-model="editContent" class="edit-input edit-textarea" rows="8" maxlength="8192" placeholder="输入知识点正文"></textarea>
          </label>
          <p v-if="editError" class="edit-err" role="alert">{{ editError }}</p>
          <div class="edit-actions">
            <BaseButton variant="ghost" :disabled="editSaving" @click="closeEditModal">取消</BaseButton>
            <BaseButton variant="gradient" :loading="editSaving" :disabled="editSaving" @click="saveEditItem">
              {{ editSaving ? '保存中…' : '保存修改' }}
            </BaseButton>
          </div>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<script setup lang="ts">
import WorkspaceLead from '../components/WorkspaceLead.vue'
import { ref, computed, onMounted, onUnmounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import renderMarkdown from '../utils/markdown'
import { useEscClose } from '../utils/escClose'
import api, { AI_TIMEOUT, getErrMessage } from '../api'
import { getScoreColor } from '../utils/score'
import {
  scoreText,
  scoreTextWithUnit,
  scoreColor,
  scoreFill,
  type ScoreSample,
} from '../utils/scoreDisplay'
import { BaseButton, BaseInput, BaseTextarea, LoadErrorState } from '../components'
import { parseSearchHits, formatSimilarity, type SearchHit } from '../utils/knowledgeSearch'
import { asArray } from '../utils/safeData'

type Tab = 'ask' | 'search' | 'import' | 'manage' | 'wrong' | 'summary'
const tab = ref<Tab>('ask')

// ── 快速检索（G7）──
const searchQuery = ref('')
const searchLoading = ref(false)
const searchHits = ref<SearchHit[]>([])
const searchError = ref('')
const searchEmptyInput = ref('')
/** 区分「还没搜过」与「搜过但没结果」——后者才显示空态文案 */
const searched = ref(false)

const ownedSearchHits = computed(() => searchHits.value.filter((h) => h.owned && h.id))
const allOwnedSearchSelected = computed(() =>
  ownedSearchHits.value.length > 0 && ownedSearchHits.value.every((h) => selectedSearchIds.value.includes(h.id)))
const selectedSearchIds = ref<string[]>([])
const batchBusy = ref(false)

function toggleOneSearchId(id: string) {
  selectedSearchIds.value = selectedSearchIds.value.includes(id)
    ? selectedSearchIds.value.filter((x) => x !== id)
    : [...selectedSearchIds.value, id]
}
function toggleSelectAllSearch(ev: Event) {
  const checked = (ev.target as HTMLInputElement).checked
  selectedSearchIds.value = checked ? ownedSearchHits.value.map((h) => h.id) : []
}

async function searchKnowledge() {
  const q = searchQuery.value.trim()
  searchEmptyInput.value = ''
  if (!q) {
    searchEmptyInput.value = '请输入要检索的关键词或知识点描述（例如：HashMap 扩容机制）'
    ElMessage.warning(searchEmptyInput.value)
    return
  }
  searchLoading.value = true
  searchError.value = ''
  try {
    // 后端 data 是一段 JSON 字符串（不是数组），交给 parseSearchHits 归一
    const raw = await api.get('/api/knowledge/search', { params: { query: q, topK: 5 } })
    searchHits.value = parseSearchHits(raw)
    searched.value = true
    selectedSearchIds.value = []
    void loadRagStatus()
  } catch (e: unknown) {
    // 降级兜底：保留上次检索成功的结果供用户参考，同时给出明确故障说明与重试入口
    searchError.value = getErrMessage(e, '检索失败，可能是向量服务正在冷启动，请稍后重试')
    searched.value = true
    ElMessage.warning(searchError.value)
  } finally {
    searchLoading.value = false
  }
}

// ── 我的条目管理（编辑 / 分类 / 批量删除）──
interface MyKnowledgeItem { id: string; content: string; category: string }
const manageItems = ref<MyKnowledgeItem[]>([])
const manageCategories = ref<Array<{ name: string; count: number }>>([])
const manageTotalOwned = ref(0)
const manageLoading = ref(false)
const manageError = ref('')
const manageCategory = ref('')
const manageSelectedIds = ref<string[]>([])
const renameCategoryTo = ref('')
const catRenaming = ref(false)

const allManageSelected = computed(() =>
  manageItems.value.length > 0 && manageItems.value.every((it) => manageSelectedIds.value.includes(it.id)))

async function loadMyItems() {
  manageLoading.value = true
  manageError.value = ''
  try {
    const data = await api.get('/api/knowledge/my-items', {
      params: { category: manageCategory.value || undefined, limit: 200 },
    }) as unknown as {
      items?: MyKnowledgeItem[]
      categories?: Array<{ name: string; count: number }>
      totalOwned?: number
    }
    manageItems.value = asArray<MyKnowledgeItem>(data?.items)
    manageCategories.value = asArray<{ name: string; count: number }>(data?.categories)
    manageTotalOwned.value = Number(data?.totalOwned) || 0
    manageSelectedIds.value = []
  } catch (e: unknown) {
    manageError.value = getErrMessage(e, '加载我的知识条目失败，请重试')
  } finally {
    manageLoading.value = false
  }
}

function pickManageCategory(name: string) {
  manageCategory.value = name
  renameCategoryTo.value = ''
  void loadMyItems()
}
function toggleOneManageId(id: string) {
  manageSelectedIds.value = manageSelectedIds.value.includes(id)
    ? manageSelectedIds.value.filter((x) => x !== id)
    : [...manageSelectedIds.value, id]
}
function toggleSelectAllManage(ev: Event) {
  const checked = (ev.target as HTMLInputElement).checked
  manageSelectedIds.value = checked ? manageItems.value.map((it) => it.id) : []
}

async function batchRemove(ids: string[], from: 'search' | 'manage') {
  const unique = Array.from(new Set(ids))
  if (!unique.length || batchBusy.value) return
  try {
    await ElMessageBox.confirm(`确定删除选中的 ${unique.length} 条知识条目吗？删除后将不再出现在检索结果中，且不可恢复。`, '批量删除知识', {
      type: 'warning', confirmButtonText: '删除所选', cancelButtonText: '取消',
    })
  } catch { return }
  batchBusy.value = true
  try {
    const r = await api.post('/api/knowledge/batch-delete', { ids: unique }) as unknown as { removed?: number }
    const removedSet = new Set(unique)
    searchHits.value = searchHits.value.filter((h) => !removedSet.has(h.id))
    manageItems.value = manageItems.value.filter((it) => !removedSet.has(it.id))
    selectedSearchIds.value = []
    manageSelectedIds.value = []
    ElMessage.success(`已删除 ${r?.removed ?? unique.length} 条知识`)
    void loadRagStatus()
    if (from === 'manage' || tab.value === 'manage') await loadMyItems()
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '批量删除失败，请稍后重试'))
  } finally {
    batchBusy.value = false
  }
}

async function renameCategory() {
  const from = manageCategory.value
  const to = renameCategoryTo.value.trim()
  if (!to) {
    ElMessage.warning('请填写新分类名称后再重命名')
    return
  }
  if (to.length > 60) {
    ElMessage.warning('分类名称不能超过 60 个字')
    return
  }
  if (catRenaming.value) return
  catRenaming.value = true
  try {
    const r = await api.put('/api/knowledge/category/rename', { from, to }) as unknown as { updated?: number }
    ElMessage.success(`已将 ${r?.updated ?? 0} 条知识的分类改为「${to}」`)
    manageCategory.value = to
    renameCategoryTo.value = ''
    await loadMyItems()
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '分类重命名失败，请稍后重试'))
  } finally {
    catRenaming.value = false
  }
}

// ── 编辑弹窗 ──
const editOpen = ref(false)
// Esc 关闭（体验测试问题4）：知识库编辑弹窗键盘可达
useEscClose(editOpen, () => { if (!editSaving.value) editOpen.value = false })
const editId = ref('')
const editContent = ref('')
const editCategory = ref('')
const editError = ref('')
const editSaving = ref(false)

function openEditItem(item: { id: string; content: string; category?: string }) {
  editId.value = item.id
  editContent.value = item.content
  editCategory.value = item.category || '通用'
  editError.value = ''
  editOpen.value = true
}
function closeEditModal() {
  if (editSaving.value) return
  editOpen.value = false
}
async function saveEditItem() {
  if (editSaving.value) return
  editError.value = ''
  if (!editContent.value.trim()) {
    editError.value = '知识内容不能为空，请填写正文后再保存'
    ElMessage.warning(editError.value)
    return
  }
  editSaving.value = true
  try {
    const content = editContent.value.trim()
    const category = editCategory.value.trim() || '通用'
    await api.put(`/api/knowledge/${encodeURIComponent(editId.value)}`, { content, category })
    editOpen.value = false
    ElMessage.success('知识条目已保存更新')
    // 同步本地展示，避免等重新检索
    searchHits.value = searchHits.value.map((h) => h.id === editId.value ? { ...h, content, category } : h)
    manageItems.value = manageItems.value.map((it) => it.id === editId.value ? { ...it, content, category } : it)
    if (tab.value === 'manage') void loadMyItems()
  } catch (e: unknown) {
    editError.value = getErrMessage(e, '保存失败，请稍后重试')
    ElMessage.error(editError.value)
  } finally {
    editSaving.value = false
  }
}

// ── RAG 问答 ──
const question = ref('')
const answer = ref('')
const loading = ref(false)

// ── 导入知识 ──
const category = ref('')
const importText = ref('')
const importing = ref(false)
const importResult = ref<{ success: boolean; message: string } | null>(null)

// ── 错题总结 ──
interface WrongQuestion {
  id: number
  question: string
  category?: string
  difficulty?: string
  userAnswer?: string
  referenceAnswer?: string
  evaluationScore?: number
  sessionId?: string
  jobDescription?: string
  createdAt?: string
}
const threshold = ref(60)
const wrongList = ref<WrongQuestion[]>([])
const wrongLoading = ref(false)
/** P2-19：拉取失败必须显式提示，不能落进「暂无错题」空态（那等于告诉用户没答错过题） */
const wrongError = ref(false)

// ── 题目汇总 ──
interface GroupStat {
  category?: string
  difficulty?: string
  total: number
  answered: number
  wrong: number
  /** 平均分；`answered == 0` 时后端返回 null（历史脏数据可能是 0） */
  avgScore: number | null
}
interface Summary {
  totalQuestions: number
  answeredQuestions: number
  wrongQuestions: number
  /** 平均分；无已答题时为 null */
  averageScore: number | null
  byCategory?: GroupStat[]
  byDifficulty?: GroupStat[]
}
const summary = ref<Summary | null>(null)
const summaryLoading = ref(false)

const renderedAnswer = computed(() => {
  let text = answer.value || ''
  // P1-11：知识库降级时回答常带 [参考1] 角标，但页面没有来源列表可对应。
  // 这里直接去掉角标，避免用户误以为答案有可追溯出处。
  if (ragStatus.value && !ragStatus.value.available) {
    text = text.replace(/\[参考\s*\d+\]/g, '')
  }
  return renderMarkdown(text || '*等待提问...*')
})

/** 汇总页「平均分」的评分样本：answered=0 或无分数都视为无数据 */
const summarySample = computed<ScoreSample>(() => ({
  answered: summary.value?.answeredQuestions ?? 0,
  avgScore: summary.value?.averageScore ?? null,
}))

const ratePercent = computed(() => {
  if (!summary.value || !summary.value.totalQuestions) return 0
  return Math.round((summary.value.answeredQuestions / summary.value.totalQuestions) * 100)
})

/** 已等待秒数（仅用于等待提示，不影响请求） */
const askElapsedSec = ref(0)
let askTimer: number | undefined
/** F-05：请求序号——只应用最新一次请求的响应，丢弃乱序返回的旧响应 */
let askSeq = 0

function startAskTimer() {
  stopAskTimer()
  askElapsedSec.value = 0
  askTimer = window.setInterval(() => { askElapsedSec.value += 1 }, 1000)
}

function stopAskTimer() {
  if (askTimer !== undefined) {
    window.clearInterval(askTimer)
    askTimer = undefined
  }
}

async function ask() {
  if (!question.value.trim()) return ElMessage.warning('请输入问题')
  loading.value = true
  answer.value = ''
  // v1.34.1（UX P2-4）：RAG 问答实测约 12s（检索 + 生成），此前只有按钮转圈，
  // 用户无法判断「在正常处理」还是「卡住了」。补充实时已等待秒数与预期区间，
  // 降低等待焦虑；与其他 AI 视图（简历/岗位分析）的等待文案风格保持一致。
  startAskTimer()
  // F-05：记录本次请求序号；网络抖动下若旧请求后返回，其响应会被丢弃，避免覆盖新结果
  const seq = ++askSeq
  try {
    const data = await api.post('/api/knowledge/ask',
      { question: question.value },
      { timeout: AI_TIMEOUT }) as unknown as string
    if (seq !== askSeq) return
    answer.value = data || '(空回答)'
  } catch (e: unknown) {
    if (seq !== askSeq) return
    ElMessage.error(getErrMessage(e, '问答失败'))
  } finally {
    if (seq === askSeq) {
      stopAskTimer()
      loading.value = false
    }
  }
}

async function importKnowledge() {
  if (!importText.value.trim()) return ElMessage.warning('请输入知识内容')
  const chunks = importText.value
    .split('\n')
    .map(s => s.trim())
    .filter(s => s.length > 0)
  if (!chunks.length) return ElMessage.warning('未识别到有效知识内容')

  importing.value = true
  importResult.value = null
  try {
    const data = await api.post('/api/knowledge/import/batch',
      { category: category.value || '通用', chunks },
      { timeout: AI_TIMEOUT }) as unknown as { imported: number; category: string }
    importResult.value = {
      success: true,
      message: `成功导入 ${data.imported} 条知识（分类：${data.category}）`,
    }
    ElMessage.success('导入成功')
    importText.value = ''
  } catch (e: unknown) {
    const msg = getErrMessage(e, '导入失败')
    importResult.value = {
      success: false,
      message: msg,
    }
    // U4：toast 与内联提示统一文案，不再出现"导入失败/服务器内部错误"两种说法
    ElMessage.error(msg)
  } finally {
    importing.value = false
  }
}

/** 切换到错题/汇总 Tab 时自动加载数据 */
/** 知识库可用状态（v1.34.1 UX P3-5）：让"库不可用"这件事对用户可见 */
const ragStatus = ref<{ available: boolean; documents: number; notice?: string } | null>(null)
const ragChecking = ref(false)

async function loadRagStatus() {
  try {
    ragStatus.value = await api.get('/api/knowledge/status') as unknown as
      { available: boolean; documents: number; notice?: string }
  } catch {
    // 状态查询失败不影响主流程：静默即可，用户仍可正常提问
    ragStatus.value = null
  }
}

async function retryRagStatus() {
  if (ragChecking.value) return
  ragChecking.value = true
  try {
    await loadRagStatus()
    if (ragStatus.value?.available) {
      ElMessage.success('知识库检索状态正常')
    } else {
      ElMessage.info('尚未恢复：向量服务可能仍在启动中，请过 30–60 秒再试')
    }
  } finally {
    ragChecking.value = false
  }
}

onMounted(loadRagStatus)

// F-02：提问等待计时器（最长 180s）此前只在 ask() 的 finally 停止——若用户在请求
// 返回前切走路由，组件卸载后 setInterval 会一直空转、持续写 askElapsedSec。
// 卸载时兜底清理，杜绝定时器泄漏。
onUnmounted(stopAskTimer)

function switchTab(t: Tab) {
  tab.value = t
  if (t === 'wrong' && !wrongList.value.length && !wrongLoading.value) {
    loadWrong()
  } else if (t === 'summary' && !summary.value && !summaryLoading.value) {
    loadSummary()
  } else if (t === 'manage') {
    void loadMyItems()
  }
}

/**
 * 删除本人导入的知识条目（G-01）。
 *
 * <p>此前后端已有 `DELETE /api/knowledge/{docId}`（含归属校验），但前端没有任何入口 ——
 * 用户传错文件（别人的简历、含隐私的合同）后无法撤回，只能看着它出现在每次检索结果里。
 * 这里只对 `owned === true` 的条目显示删除按钮，避免误删系统预置共享知识。
 */
async function removeDoc(docId: string) {
  try {
    await ElMessageBox.confirm(
      '确定删除这条知识吗？删除后它将不再出现在检索结果中，且不可恢复。',
      '删除知识条目',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' },
    )
  } catch {
    return // 用户取消
  }
  try {
    await api.delete(`/api/knowledge/${encodeURIComponent(docId)}`)
    ElMessage.success('已删除')
    // 局部移除（后端已同步清检索缓存，刷新不会再搜出已删条目）
    searchHits.value = searchHits.value.filter((h) => h.id !== docId)
    manageItems.value = manageItems.value.filter((it) => it.id !== docId)
    selectedSearchIds.value = selectedSearchIds.value.filter((id) => id !== docId)
    manageSelectedIds.value = manageSelectedIds.value.filter((id) => id !== docId)
    void loadRagStatus()
    if (tab.value === 'manage') void loadMyItems()
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '删除失败'))
  }
}

async function loadWrong() {
  wrongLoading.value = true
  wrongError.value = false
  try {
    const data = await api.get('/api/knowledge/wrong-questions',
      { params: { threshold: threshold.value } }) as unknown as { total: number; questions: WrongQuestion[] }
    wrongList.value = asArray<WrongQuestion>(data.questions)
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '加载错题失败'))
    wrongList.value = []
    wrongError.value = true
  } finally {
    wrongLoading.value = false
  }
}

async function loadSummary() {
  summaryLoading.value = true
  try {
    const data = await api.get('/api/knowledge/question-summary') as unknown as Summary
    summary.value = data
  } catch (e: unknown) {
    ElMessage.error(getErrMessage(e, '加载汇总失败'))
    summary.value = null
  } finally {
    summaryLoading.value = false
  }
}

function diffClass(d?: string) {
  if (d === 'HARD') return 'tag-danger'
  if (d === 'MEDIUM') return 'tag-warning'
  return 'tag-success'
}

function diffLabel(d?: string) {
  if (d === 'EASY') return '简单'
  if (d === 'MEDIUM') return '中等'
  if (d === 'HARD') return '困难'
  return d || '未知'
}

function formatTime(t?: string) {
  if (!t) return ''
  try {
    const d = new Date(t.replace(' ', 'T'))
    return `${d.getMonth() + 1}/${d.getDate()} ${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
  } catch {
    return t
  }
}
</script>

<style scoped>
.rag-retry-btn { margin-left: auto; flex-shrink: 0; white-space: nowrap; }
.knowledge-page .tab-switch { flex-wrap: wrap; }
.knowledge-page .tab-switch button { white-space: nowrap; flex: 0 0 auto; }
.search-input-err { margin: 8px 0 0; font-size: 13px; color: var(--c-danger); }
.search-error { display: flex; flex-direction: column; gap: 8px; padding: 12px 14px; margin: 10px 0; border: 1px solid var(--c-danger-border); border-radius: var(--radius-md); background: var(--c-danger-light); color: var(--c-text); font-size: 13px; line-height: 1.6; }
.search-error-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; }
.search-fallback-note { font-size: 12px; color: var(--c-text-secondary); }
.batch-bar { display: flex; flex-wrap: wrap; align-items: center; gap: 10px; padding: 8px 12px; margin: 10px 0; border-radius: var(--radius-md); background: var(--c-bg-alt); font-size: 12px; color: var(--c-text-secondary); }
.batch-check, .head-check { display: inline-flex; align-items: center; gap: 6px; cursor: pointer; }
.head-check input, .batch-check input { accent-color: var(--brand-primary); cursor: pointer; }
.cat-badge { display: inline-flex; align-items: center; padding: 2px 8px; border-radius: var(--radius-full); background: var(--c-bg-alt); color: var(--c-text-secondary); font-size: 12px; }
.source-badge { display: inline-flex; align-items: center; padding: 2px 8px; border-radius: var(--radius-full); background: var(--c-bg-alt); color: var(--c-text-tertiary); font-size: 12px; border: 1px solid var(--c-border); }
.source-badge.mine { background: var(--brand-primary-50); color: var(--brand-primary); border-color: transparent; font-weight: 600; }
.search-item-head { flex-wrap: wrap; }
.manage-section { padding: 20px; border: 1px solid var(--c-border-light); border-radius: var(--radius-lg); background: var(--c-surface); }
.manage-head { display: flex; justify-content: space-between; align-items: flex-start; flex-wrap: wrap; gap: 12px; margin-bottom: 12px; }
.manage-title { margin: 0 0 4px; font-size: 16px; font-weight: 600; color: var(--c-text); }
.manage-sub { margin: 0; font-size: 12px; color: var(--c-text-tertiary); line-height: 1.6; }
.cat-chip-row { display: flex; flex-wrap: wrap; gap: 8px; margin: 10px 0; }
.cat-chip { padding: 5px 12px; border-radius: var(--radius-full); border: 1px solid var(--c-border); background: transparent; color: var(--c-text-secondary); font-size: 12px; cursor: pointer; }
.cat-chip.active { border-color: var(--brand-primary); background: var(--brand-primary-50); color: var(--brand-primary); font-weight: 600; }
.cat-rename-row { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; padding: 10px; margin-bottom: 8px; border-radius: var(--radius-md); background: var(--c-bg-alt); font-size: 12px; }
.cat-rename-row :deep(.base-input) { flex: 1; min-width: 160px; }
.modal-mask { position: fixed; inset: 0; z-index: var(--z-modal); background: rgba(0, 0, 0, 0.45); display: flex; align-items: center; justify-content: center; padding: 20px; }
.kb-modal { width: 100%; max-width: 560px; max-height: 90vh; overflow-y: auto; background: var(--c-surface); border-radius: var(--radius-lg); padding: 24px; box-shadow: var(--shadow-md); }
.kb-modal-title { margin: 0 0 16px; font-size: 18px; font-weight: 600; color: var(--c-text); }
.edit-label { display: flex; flex-direction: column; gap: 6px; margin-bottom: 12px; font-size: 13px; color: var(--c-text-secondary); }
.edit-input { width: 100%; padding: 9px 12px; font-family: inherit; font-size: 14px; color: var(--c-text); background: var(--c-bg-alt); border: 1px solid var(--c-border); border-radius: var(--radius-md); box-sizing: border-box; }
.edit-textarea { resize: vertical; line-height: 1.6; }
.edit-err { margin: 0 0 10px; font-size: 13px; color: var(--c-danger); }
.edit-actions { display: flex; justify-content: flex-end; gap: 10px; }

.knowledge-page {
  max-width: 900px;
  margin: 0 auto;
}

/* ── Tab ── */
.tab-switch {
  display: inline-flex;
  flex-wrap: wrap;
  background: var(--c-bg-alt);
  border-radius: var(--radius-md);
  padding: 4px;
  margin-bottom: 24px;
  gap: 4px;
}

.tab-switch button {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 8px 18px;
  font-size: 14px;
  font-weight: 500;
  color: var(--c-text-secondary);
  background: transparent;
  border: none;
  border-radius: var(--radius-sm);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  font-family: inherit;
}

.tab-switch button.active {
  background: var(--c-surface);
  color: var(--c-text);
  box-shadow: var(--shadow-sm);
}

/* ── 表单 ── */
.field-row {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin-bottom: 16px;
}

.field-row.inline {
  flex-direction: row;
  align-items: center;
  gap: 12px;
  margin-bottom: 0;
}

.field-row label {
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text);
}

.hint {
  color: var(--c-text-tertiary);
  font-weight: 400;
  font-size: 12px;
}

.field-row input,
.field-row textarea,
.field-row select {
  padding: 11px 14px;
  font-size: 14px;
  font-family: var(--font-sans);
  color: var(--c-text);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  outline: none;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  resize: vertical;
}

.field-row input:focus,
.field-row textarea:focus,
.field-row select:focus {
  border-color: var(--brand-primary);
  box-shadow: 0 0 0 3px rgba(15, 118, 110, 0.12);
}

/* ── 按钮 ── */
.btn-primary {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 11px 24px;
  font-size: 14px;
  font-weight: 600;
  color: #fff;
  background: var(--brand-gradient);
  border: none;
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  box-shadow: var(--shadow-brand);
  font-family: inherit;
}

.btn-primary:hover:not(:disabled) {
  transform: translateY(-1px);
  box-shadow: 0 6px 16px rgba(15, 118, 110, 0.4);
}

.btn-primary:disabled {
  opacity: 0.5;
  cursor: not-allowed;
  transform: none;
}

.btn-ghost {
  padding: 11px 22px;
  font-size: 14px;
  font-weight: 500;
  color: var(--c-text);
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: color var(--transition-fast), background-color var(--transition-fast), border-color var(--transition-fast), box-shadow var(--transition-fast), transform var(--transition-fast), opacity var(--transition-fast);
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-family: inherit;
}

.btn-ghost:hover:not(:disabled) {
  border-color: var(--brand-primary);
  color: var(--brand-primary);
  background: var(--brand-primary-light);
}

.btn-ghost:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.btn-sm {
  padding: 7px 14px;
  font-size: 13px;
}

.spinner {
  display: inline-block;
  width: 14px;
  height: 14px;
  /* R10-F09：随主题翻转（同 AdminView 的 .spinner） */
  border: 2px solid color-mix(in srgb, currentColor 40%, transparent);
  border-top-color: currentColor;
  border-radius: 50%;
  animation: spin 0.6s linear infinite;
}

.spinner-sm {
  display: inline-block;
  width: 13px;
  height: 13px;
  border: 2px solid rgba(15, 118, 110, 0.3);
  border-top-color: var(--brand-primary);
  border-radius: 50%;
  animation: spin 0.6s linear infinite;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

/* ── 答案卡片 ── */
.answer-card {
  margin-top: 24px;
  padding: 20px;
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-xs);
}

.answer-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--c-border-light);
}

.answer-head h4 {
  font-size: 14px;
  font-weight: 600;
  margin: 0;
  color: var(--c-text);
  font-family: var(--font-title);
}

/* AI 回答正文的排版统一由 styles/markdown.css 的 .md-body 提供（唯一来源）。
 * 此处此前自写了一套（h1-h3 / code / pre / p），与 AgentView、InterviewView
 * 各写一套 —— 三套覆盖范围差别巨大，同一份 markdown 在三处观感不同，
 * 且全站都没有表格样式。已收敛，并由 designGuards.test.ts 锁住。 */

/* ── 结果卡片 ── */
.result-card {
  margin-top: 16px;
  padding: 12px 16px;
  border-radius: var(--radius-md);
  font-size: 14px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.result-card.success {
  background: var(--c-accent-soft);
  color: var(--c-accent);
  border: 1px solid var(--c-accent-line);
}

.result-card.error {
  background: var(--c-danger-light);
  color: var(--c-danger);
  border: 1px solid var(--c-danger);
}

/* ── 错题总结 ── */
.wrong-controls {
  display: flex;
  align-items: flex-end;
  gap: 16px;
  margin-bottom: 20px;
  flex-wrap: wrap;
}

.wrong-controls .field-row.inline select {
  min-width: 140px;
}

.result-summary {
  font-size: 14px;
  color: var(--c-text-secondary);
  margin-bottom: 16px;
  padding: 10px 14px;
  background: var(--c-bg-alt);
  border-radius: var(--radius-md);
}

.result-summary strong {
  color: var(--c-accent);
  font-weight: 600;
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
}

.wrong-card {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-left: 3px solid var(--c-danger);
  border-radius: var(--radius-md);
  padding: 18px 20px;
  margin-bottom: 14px;
  box-shadow: var(--shadow-xs);
  animation: fadeInUp 0.4s ease both;
}

@keyframes fadeInUp {
  from { opacity: 0; transform: translateY(8px); }
  to { opacity: 1; transform: translateY(0); }
}

.wrong-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
  flex-wrap: wrap;
}

.tag {
  display: inline-flex;
  align-items: center;
  padding: 3px 10px;
  font-size: 12px;
  font-weight: 500;
  border-radius: var(--radius-full);
  letter-spacing: 0.3px;
  border: 1px solid transparent;
}

.tag-category {
  background: var(--brand-primary-light);
  color: var(--brand-primary);
  border-color: var(--brand-primary-100);
}

.tag-success {
  background: var(--c-accent-soft);
  color: var(--c-accent);
  border-color: var(--c-accent-line);
}

.tag-warning {
  background: var(--brand-primary-50);
  color: var(--brand-primary);
  border-color: var(--brand-primary-100);
}

.tag-danger {
  background: rgba(239, 68, 68, 0.08);
  color: var(--c-danger);
  border-color: rgba(220, 38, 38, 0.18);
}

.wrong-score {
  font-size: 14px;
  font-weight: 700;
  margin-left: auto;
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
}

.wrong-job {
  font-size: 12px;
  color: var(--c-text-tertiary);
}

.wrong-question {
  font-size: 16px;
  font-weight: 500;
  color: var(--c-text);
  margin: 0 0 14px;
  line-height: 1.5;
  letter-spacing: -0.2px;
  font-family: var(--font-title);
}

.wrong-body {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.wrong-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.field-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--c-text-tertiary);
  text-transform: uppercase;
  letter-spacing: 0.5px;
}

.field-content {
  font-size: 13px;
  color: var(--c-text-secondary);
  line-height: 1.6;
  background: var(--c-bg-alt);
  padding: 10px 12px;
  border-radius: var(--radius-sm);
  white-space: pre-wrap;
  word-break: break-word;
}

.field-content.ref-answer {
  border-left: 2px solid var(--brand-primary);
  background: var(--brand-primary-light);
  color: var(--c-text);
}

.wrong-meta {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--c-text-tertiary);
  margin-top: 4px;
}

/* ── 题目汇总 ── */
.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  gap: 14px;
  margin-bottom: 24px;
}

.stat-card {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-md);
  padding: 20px;
  text-align: center;
  box-shadow: var(--shadow-xs);
}

.stat-num {
  font-size: 32px;
  font-weight: 700;
  line-height: 1;
  margin-bottom: 6px;
  letter-spacing: -0.02em;
  color: var(--c-text);
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
}

.stat-name {
  font-size: 13px;
  color: var(--c-text-secondary);
  font-weight: 500;
}

.rate-bar-wrap {
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-md);
  padding: 16px 20px;
  margin-bottom: 28px;
}

.rate-bar-head {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  font-weight: 500;
  color: var(--c-text-secondary);
  margin-bottom: 8px;
}

.rate-bar-head span:last-child {
  color: var(--c-accent);
  font-weight: 600;
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
}

.rate-bar {
  height: 8px;
  background: var(--brand-primary-50);
  border-radius: var(--radius-full);
  overflow: hidden;
}

.rate-fill {
  height: 100%;
  background: var(--brand-primary);
  border-radius: var(--radius-full);
  transition: width 0.6s ease;
}

.group-section {
  margin-bottom: 28px;
}

.block-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--c-text);
  margin: 0 0 14px;
  padding-bottom: 8px;
  border-bottom: 1px solid var(--c-border-light);
  font-family: var(--font-title);
}

.group-row {
  margin-bottom: 14px;
}

.group-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 6px;
}

.group-name {
  font-size: 14px;
  font-weight: 500;
  color: var(--c-text);
}

.group-score {
  font-size: 13px;
  font-weight: 600;
  font-family: var(--font-mono);
  font-variant-numeric: tabular-nums;
}

.group-bar {
  height: 6px;
  background: var(--c-bg-alt);
  border-radius: var(--radius-full);
  overflow: hidden;
  margin-bottom: 4px;
}

.group-bar-fill {
  height: 100%;
  border-radius: var(--radius-full);
  transition: width 0.6s ease;
}

.group-meta {
  font-size: 12px;
  color: var(--c-text-tertiary);
}

/* ── 空状态 / 加载 ── */
.empty-state {
  text-align: center;
  padding: 60px 20px;
  color: var(--c-text-tertiary);
}

.empty-text {
  font-size: 16px;
  font-weight: 500;
  color: var(--c-text-secondary);
  margin-bottom: 6px;
}

.empty-hint {
  font-size: 13px;
  color: var(--c-text-tertiary);
}

.loading-hint {
  text-align: center;
  padding: 40px;
  color: var(--c-text-tertiary);
  font-size: 14px;
}

/* 知识库不可用提示（v1.34.1 UX P3-5）：温和的告警条，说明"为什么搜不到"且不阻断操作 */
.rag-notice {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin: 0 0 16px;
  padding: 12px 14px;
  border-radius: var(--radius-md);
  background: var(--c-warning-light);
  color: var(--c-warning);
  font-size: 13px;
  line-height: 1.6;
}

.rag-notice svg {
  flex-shrink: 0;
  margin-top: 1px;
}

/* 导入页的检索层状态提示（v1.99.0）：与 rag-notice 同族，样式复用告警条基调 */
.rag-import-notice {
  margin: 0 0 16px;
  padding: 12px 14px;
  border-radius: var(--radius-md);
  background: var(--c-warning-light);
  color: var(--c-warning);
  font-size: 13px;
  line-height: 1.6;
}

/* ── 响应式 ── */
@media (max-width: 640px) {
  .stat-grid {
    grid-template-columns: repeat(2, 1fr);
  }
  .stat-num {
    font-size: 26px;
  }
  .wrong-card,
  .stat-card,
  .rate-bar-wrap {
    padding: 14px;
  }
}

/* ── G7 快速检索 ── */
.search-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}

.search-hint {
  font-size: 12px;
  line-height: 1.6;
  color: var(--c-text-tertiary);
}

/* 错误态用常驻行内提示，不用 toast 一闪而过（DESIGN.md §5） */
.search-error {
  margin-bottom: 12px;
  padding: 10px 12px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--c-danger);
  background: var(--c-danger-light);
  border: 1px solid var(--c-danger-border);
  border-radius: var(--radius-sm);
}

.search-empty {
  padding: 16px 0;
  font-size: 13px;
  line-height: 1.7;
  color: var(--c-text-tertiary);
}

.search-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.search-item {
  padding: 12px 14px;
  background: var(--c-surface);
  border: 1px solid var(--c-border-light);
  border-radius: var(--radius-md);
}

.search-item-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 6px;
}

/* G-01：检索结果里的「删除」入口（仅本人导入的条目出现） */
.link-btn {
  margin-left: auto;
  padding: 2px 6px;
  font-size: 12px;
  color: var(--c-danger);
  background: none;
  border: none;
  cursor: pointer;
  border-radius: var(--radius-sm);
  transition: background var(--transition-fast);
}
.link-btn:hover {
  /* designGuards：仓库未定义 --c-danger-bg，直接用浅红实色（错误态统一口径） */
  background: rgba(239, 68, 68, 0.08);
}

.search-rank {
  font-family: var(--font-mono);
  font-size: 12px;
  color: var(--c-text-tertiary);
}

.search-sim {
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  color: var(--brand-primary);
}

.search-content {
  font-size: 13px;
  line-height: 1.75;
  color: var(--c-text-secondary);
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
