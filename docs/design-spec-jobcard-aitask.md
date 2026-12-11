# 交互规范：岗位卡结构 + AI 长任务等待/取消（P2-18 / P2-22）

> 令牌唯一来源 `frontend/src/styles/variables.css`；本文不出现任何 hex。

## 一、岗位卡

**判断**：去掉容器的 `role/tabindex`，改「标题按钮 + `::after` 覆盖层」。不用 stretched-link `<a>`：详情是开抽屉不是路由跳转，`href` 语义是假的。`::after` 的关键优势是覆盖层属于按钮的伪元素，**按钮在 DOM 里并不是收藏/申请/地图的祖先**，嵌套交互控件从结构上消失，而不是靠 `.stop` 打补丁。

### DOM 骨架

```html
<article class="job-card">
  <div class="job-card-main">
    <div class="job-card-header">
      <h3 class="job-title">
        <button type="button" class="job-title-btn" @click="showDetail(job)"
                :aria-label="`查看「${job.title}」详情`">{{ job.title }}</button>
      </h3>
      <span class="job-salary">{{ job.salary || '面议' }}</span>
    </div>
    <div class="job-company">{{ job.companyName }}</div>
    <div class="job-meta">
      <span class="meta-item">…<MapOpenLink :keyword="job.location" compact /></span>
    </div>
    <div class="job-tags">…</div>
  </div>
  <div class="job-card-side">
    <button class="fav-btn" type="button" :aria-label="…"><svg aria-hidden="true">…</svg></button>
    <span class="deadline">…</span>
    <a class="apply-btn" :href="…" target="_blank" rel="noopener noreferrer">立即申请</a>
  </div>
</article>
```

### 样式要点

```css
.job-card {
  position: relative;
  background: var(--c-surface);
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
  cursor: pointer;
  transition: box-shadow var(--transition-base), border-color var(--transition-base), transform var(--transition-base);
}
.job-title { margin: 0; font: inherit; }
.job-title-btn {
  all: unset;
  cursor: pointer;
  font: 600 var(--font-size-md)/1.4 var(--font-title);
  color: var(--c-text);
}
/* 覆盖层：视觉整卡可点，命中区域仍只属于标题按钮 */
.job-title-btn::after { content: ''; position: absolute; inset: 0; z-index: 0; border-radius: inherit; }
/* 3 个独立控件抬到覆盖层之上，否则点不到 */
.job-card-side, .meta-item :deep(a) { position: relative; z-index: 1; }

.job-card:hover { box-shadow: var(--shadow-lg); transform: translateY(-2px); }
.job-card:has(.job-title-btn:focus-visible) { outline: 2px solid var(--brand-primary); outline-offset: 2px; }
.job-card:has(.job-title-btn:active) { transform: none; border-color: var(--brand-primary); background: var(--c-bg-alt); }

.fav-btn, .apply-btn { min-height: 44px; min-width: 44px; }
@media (max-width: 767px) {
  .job-card { flex-direction: column; gap: var(--space-md); }
  .job-card-side { flex-direction: row; align-items: center; justify-content: space-between; }
  .fav-btn, .apply-btn { min-height: 48px; }
  /* 移动端降级：覆盖层收缩到内容区，避免点底部空白误开详情 */
  .job-card-main { position: relative; }
}
```

`:has()` 不支持时（老 Safari）降级为 `.job-title-btn:focus-visible { outline: 2px solid var(--brand-primary); outline-offset: 2px; }`——焦点环缩到标题上，可接受。

**焦点顺序**：标题 → 地图 → 收藏 → 立即申请（自然 DOM 顺序，无需 `tabindex` 干预）；**卡片本身 0 个 tab stop**。`h3` 顺带提供读屏标题导航。

**三态一致性**：hover 由伪元素冒泡到祖先自动触发；focus/active 用 `:has()` 从按钮反向选卡——三种反馈永远落在同一层 `.job-card` 上，不会「只有标题变色、卡片不动」。active 用「撤销上浮 + 描边加深 + 底色」代替 `scale(0.98)`：整宽大卡缩 2% 会让文字重排发虚，§5 要的是按下反馈而非缩放本身。

**移动端**：纵向堆叠后卡片仍是单矩形，覆盖层依然成立；唯一风险是变高后底部空白误触，故按上面的 `@media` 把定位上下文换成 `.job-card-main`，侧栏控件在覆盖层之外。

## 二、AI 长任务

**判断**：简历分析/JD 拆解走同步接口、没有 taskId，所以「取消」只能是前端放弃等待，文案不能叫「取消分析」。三个页面共用一个 `useAiWait()`（状态机 + AbortController + 计时 + 卸载清理），任务中心不新增取消入口（无 `serverTaskId` 时它本就不显示取消）。

### 状态机

```
idle ──start──▶ waking (wakeState.status === 'probing') ──ready──▶ running
running ──≥8s 点「停止等待」/ 组件卸载──▶ cancelled (abort)
running ──resolve──▶ done
waking|running ──reject 且非 abort──▶ failed
cancelled|failed ──重新分析──▶ waking|running
```

### 文案表

| 场景 | 主文案 | 次文案 | 按钮 |
|---|---|---|---|
| waking | 正在唤醒分析服务 | 免费实例休眠后首次唤醒约 3–6 分钟 · 已等待 01:24 | 停止等待 |
| running | AI 正在拆解岗位要求 | 已用 12s · 典型 10–20s，冷启动可达 2 分钟 | 停止等待 |
| cancelled | 已停止等待 | 服务端可能仍在计算，本次结果未保留 · 用时 42s | 重新分析 |
| failed | 分析失败 | {后端 error 原文} | 重试 |
| done | — | — | 结果卡片 |

**取消按钮时机**：8s 后出现。低于实测中位（7s）摆取消键纯属误触；超过 8s 用户开始怀疑卡死。waking 阶段例外——已告知要等 3–6 分钟，立即给出口。位置在 loading 卡片内、主按钮下方，`variant="ghost" size="sm"` 但 `min-height: 44px`。

**取消后**：保留全部输入（不清空 `jdText`/`resumeText`），清 loading，按钮回到可点态；结果区给空态引导——**不要用 `EMPTY`**，`EMPTY` 是「记录存在但字段缺失」，这里没有记录。回执用常驻可关闭行内提示（§5），不用 toast。

**离页拦截判据**

```ts
onBeforeRouteLeave(async () => {
  if (busy.value) return true          // 同步等待中：不拦，卸载即 abort
  if (!dirty.value) return true        // 无未提交输入：不拦
  return ElMessageBox.confirm(
    '填写的岗位描述还没有分析，离开后不会保留。',
    '离开这一页？',
    { confirmButtonText: '仍然离开', cancelButtonText: '留在此页', type: 'warning' }
  ).then(() => true).catch(() => false)
})
```

- `busy` **不拦**：没有 taskId、结果也没落地，拦了保不住任何东西，只把「离开」变成两次点击。
- `dirty` **拦**：输入是纯 `ref`，未持久化，离开即丢。
- 已出结果 / 输入为空：不拦。
- 措辞禁用「确定/取消」——用户要读的是后果。

**坚持离开后回来**：任务中心留一条「已中断」记录。需给 `AiTask` 加 `cancelled?: boolean`，done 卡片按它渲染「已中断」而非「失败」，且不显示「去看看」。不能「什么都没发生」——用户会以为还在跑，回来重发就是双份计费。

**冷启动 vs 分析中**（三处都要区分）：① 首行「唤醒 / 分析」；② 计时口径——唤醒报「已等待 + 3–6 分钟预期」，分析报「已用 Ns + 10–20s 典型值」，不报剩余时间；③ 视觉——唤醒用中性描边 + 静态脉冲点（`--c-text-secondary`），分析用 brand 色 spinner。目的是让用户看出「不是 AI 慢，是机器没开机」。

**进度表达**：仅当后端 `progress` 有值（`serverTask` 的 `TaskView.progress`）才显示真实百分比；同步链路一律「已用时 + 参考区间」。不做假进度条——卡在 90% 比转圈更焦虑，且违反「不确定就说不知道」。已用时用 mono 数字。

## 三、落地检查清单

1. `.job-card` 上再无 `role="button"` / `tabindex` / `@keydown.*`。
2. 卡内 3 个控件位于覆盖层之上，点收藏/申请不被 `::after` 吃掉。
3. Tab 序列 = 标题 → 地图 → 收藏 → 立即申请；卡片本身不停留。
4. 键盘聚焦标题时焦点环画在整卡外沿（`:has` 或降级 outline）。
5. 新增样式零 hex，只用 variables.css 令牌。
6. ≤767 覆盖层收缩到 `.job-card-main`，侧栏控件可独立点击。
7. 触控目标 ≥44px（≤767 为 48px）。
8. 三处 AI 等待共用同一 composable，文案一致；`onBeforeUnmount` 必 abort。

## 四、不要做

1. 不要给整卡加 `role="button"` 再用 `.stop` 逐个补洞——ARIA 结构错，读屏仍当单按钮。
2. 不要做假进度条或伪造「解析中 30%」这类阶段名。
3. 不要在同步等待中途弹「确定离开吗」——无收益，只是把等待焦虑换成拦截焦虑。
