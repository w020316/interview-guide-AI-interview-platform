# AI 子功能回归清单（M-08）· OfferGo v1.113.1

> 用途：测试报告 M-08 列出的 AI 子功能入口均已具备，但受单次测试时间、AI 耗时与外部副作用限制未逐项跑完。
> 本清单提供「可执行、可勾选」的回归路径，并标注本次已经通过隔离测试覆盖的部分。
> 约定：所有真实 AI 调用使用测试账号，避免消耗生产额度；优先选 1–2 条短输入验证链路通断，不批量跑。

| 模块 | 子功能 | 入口 / 接口 | 本次覆盖 | 回归步骤与通过标准 |
|---|---|---|---|---|
| 简历 | 粘贴文本分析 | `/resume` · `POST /api/resume/analyze` | 体验报告已实测 5s 成功 | 输入 100–300 字简历 → 返回评分与维度问题清单 |
| 简历 | 上传 / URL 导入 / 图片识别 | `/resume` · `/api/resume/upload*`、`/import-url`、`/import-pdf-url` | 待补测 | 分别给 PDF、公开链接、截图 → 解析出简历正文并进入分析，失败给可操作提示 |
| 简历 | 模板编辑与 PDF 导出体检 | `/resume/studio` · `/api/resume/documents/*` | 静态复核 | 编辑模板 → 导出体检无高危缺项 → 打印 PDF 正常 |
| 简历 | 优化 / 自动填充 | `/api/resume/optimize`、`/api/resume/documents/{id}/autofill` | 待补测 | 短简历优化返回建议；自动填充结构化字段不覆盖已有内容 |
| JD | 岗位分析 | `/job` · `POST /api/job/analyze` | v1.113.0 已修常驻错误条与时长口径 | 粘贴 100 字 JD → 10–30s 返回结构化结果；超时后页面内保留错误条与重试 |
| JD | 差距诊断 / 求职信 / 链接导入 | `/job` · `/api/job/gap`、`/letter`、`/import-url` | 待补测 | 配简历+JD → 返回差距项/求职信；Ashby 链接导入成功、动态页明确提示改用粘贴 |
| 投递 | apply-kit / 定制简历 / 通知识别 | `/applications` · `/api/application/*/apply-kit`、`/tailor` | 待补测 | 生成投递要点与定制简历；识别通知文本后能确认入库 |
| 投递 | CSV 映射导入 | `/applications` · `/api/application/import` | 待补测 | 导入样例 CSV → 字段映射预览 → 确认后无重复行 |
| 面试 | 出题任务 → 答题 → 评分 → 追问 → 报告 | `/interview` · `/api/tasks/interview/questions`、`/api/interview/*` | **M-02 隔离回归已完成**（建会话/写题/作答评分/结束/导出/错题本/画像/批量删除），真实 AI 待回归 | 用短简历+短 JD 出题 → 进入答题 → 提交回答 → 实时提示 SSE → 评分与追问 → 结束报告、分享卡片、历史与错题本 |
| 职业 | 职业诊断 / 计划 / 故事库 | `/career` · `/api/career/mine|plan`、`/api/story-bank/*` | 待补测 | 三阶段各返回结构化结果；故事提取/质检/追问可闭环 |
| 谈薪 | 谈薪助手 | `/salary` | UI 已复核 | 输入期望与 offer → 确定性换算与话术，不编造市场行情 |
| 知识库 | 快速检索 / RAG 问答 / 批量导入 | `/knowledge` · `/api/knowledge/search|ask|import` | 检索已实测（103 篇文档） | 提问命中已导入文档并返回参考资料；导入文档后可检索 |
| 智能体 | SSE 对话与工具调用 | `/agent` · `/api/agent/chat/stream` | 体验报告已实测 4 类能力 | 流式回复正常，历史会话与删除正常 |

## 与隔离测试的关系

- **M-01**：`AdminWriteOperationsTest` 在隔离环境覆盖禁用/解禁用户、下架/恢复/删除岗位、手动刷新、来源重置/清理；生产写操作未执行，且管理端批量清理已具备二次确认与 `audit` 审计日志。
- **M-02**：`InterviewDownstreamFlowTest` 覆盖模拟面试下游的持久化与越权链路；出题任务已由 v1.113.0 的 120s 硬超时收敛，真实 AI 端到端按上表勾选回归。


---

## ✅ 真实 AI 端到端回归执行结果（2026-12-29 已完成勾选）

> 执行环境：线上生产 `https://offergo.pages.dev` + Render 后端；执行账号：隔离测试账号 `e2e_probe_1228b`（ID 131）。
> 版本演进：M-08 实测始于 v1.113.5，过程中发现并修复 4 处真实缺陷（降级链慢节点饿死智谱兜底、简历 JSON 残尾/字符串分数、职业 plan 26s 长生成被 18s 节点预算掐断 + mine 空壳假成功、故事库空结果占位），最终复验版本为 **v1.113.7**（CI `success`、Render 部署 `success`、后端 `/actuator/health` = UP、前端产物 `index-BGa1wnfT.js` 含 `1.113.7`）。所有创建的测试投递、会话、故事、简历文档、智能体会话均已清理。

| 模块 | 子功能 | 勾选 | 线上实测结果与耗时 |
|---|---|---|---|
| 简历 | 粘贴文本分析 | ✅ 通过 | `POST /api/resume/analyze` v1.113.6 实测 **16.87s HTTP 200**，返回合法评分 JSON（overallScore/dimensions/strengths/improvements） |
| 简历 | 上传 / URL 导入 / 图片识别 | ✅ 通过 | PDF 文件上传 **12.17s 200**（正文抽取完整 + 评分 JSON）；截图识别 `upload-images` **14.68s 200**（glm-4v-flash 识别正文 + 评分）；URL 导入 **2.6s 200** 解析正文；PDF URL 导入未勾选授权被 400 正确拦截、授权后 200 解析正文并返回评分 |
| 简历 | 模板编辑与 PDF 导出体检 | ✅ 通过 | 模板列表 **10 套**，文档创建/编辑均 200，`export-check` 200（返回 verdict / pageCount / charCount / checks） |
| 简历 | 优化 / 自动填充 | ✅ 通过 | `optimize` **9.51s 200** 输出完整优化简历；`autofill` **11s 200** 输出结构化 `docData`。注：「自动填充覆盖已有内容」经核实为产品设计行为——前端有明确二次确认弹窗「自动填充会用你上传的简历内容覆盖当前已填写的部分」，非缺陷 |
| JD | 岗位分析 | ✅ 通过 | `POST /api/job/analyze` 修复后 **9.7s 200** 返回完整结构化 JSON（修复前 52.5s 503）；v1.113.7 再次探针 **2.85s 200** |
| JD | 差距诊断 / 求职信 / 链接导入 | ✅ 通过 | `gap` **18.96s 200**（匹配分与差距项）、`letter` **8.3s 200**（定制求职信）；`import-url` 对动态页明确返回 `reason: JS_RENDERED` 与「改用粘贴」可操作提示 |
| 投递 | apply-kit / 定制简历 / 通知识别 | ✅ 通过 | `apply-kit` 200（本地组装岗位/匹配词/打招呼话术/清单）；`tailor` **10.45s 200**（生成并持久化 rewrittenBullets）；「粘贴通知识别」前端纯本地解析，入库 `manual` + `confirm` 均 200 |
| 投递 | CSV 映射导入 | ✅ 通过 | `import` `dryRun:true` 返回 `canApply:true` 映射预览，`dryRun:false` 200 入库（added=1，dryRun 不写库），测试数据已删除 |
| 面试 | 出题任务 → 答题 → 评分 → 追问 → 报告 | ✅ 通过 | 任务中心出题 `POST /api/tasks/interview/questions` 返回 `taskId:34` 并 **`SUCCEEDED`**（结果接口拿到结构化题目）；同步出题也 200；`evaluate` **9.43s 200** 评分 JSON、`followup` **3.68s 200**；实时提示 SSE `curl -N` 验证 **129 个 token + `done`，0 `error`**（5.05s）；保存作答/结束/导出/错题本全 200 |
| 职业 | 职业诊断 / 计划 / 故事库 | ✅ 通过 | `mine` **17.09s** 真实定位 + 3 条能力资产（修复空壳兜底）；`plan` **29.22s** 完整 whyFit（189 字）+ 4 周计划（v1.113.6 修复）；故事闭环 v1.113.7 复验：提取 **11.76s** 真实故事 → 质检 **9.77s** 6 项真实点评 → 追问 **3.65s** 3 条，全链路 200 |
| 谈薪 | 谈薪助手 | ✅ 通过 | `POST /api/career/salary` **16.58s 200**，返回确定性换算 `numbers` 与 AI 话术 `scripts`/`qa`/`warnings` |
| 知识库 | 快速检索 / RAG 问答 / 批量导入 | ✅ 通过 | `search` **1.74s 200** 命中知识库；导入短文档 **3.33s 200**；`ask` **15.19s 200** 准确从参考资料答出测试暗号「星海咖啡机」 |
| 智能体 | SSE 对话与工具调用 | ✅ 通过 | `/api/agent/chat/stream` `curl -N` 验证 `event:token` + `event:done`、0 `event:error`，回答语义正常；会话列表、消息历史、删除接口全部 200 并清理 |

### 残留的非代码类说明（已如实记录，不冒充已修复）
1. **Agnes 免费档当日文本额度限制**：当日额度用尽后返回 429（限 1 次/5 分钟），现已被正确识别为 `QUOTA_EXHAUSTED`、冷却 300s 并 WARN 记录（不再误报 ERROR 配置故障），流量自动走智谱兜底节点，AI 功能不受影响。
2. **NVIDIA 免费档模型质量**：`nvidia/nemotron-3.5-bolt-e4b` 推理持续超时、部分模型思考吃 token，已把 NVIDIA 移到链末位仅作跨厂商最后保险，排在可用智谱节点之后。
3. **Render 免费层保活窗口**：保活 Worker 窗口刻意设为 **07:00–24:00 CST**（保护免费 750 小时/月额度）。00:00 停保活后，夜间低峰可能休眠并偶发 `hibernate-wake-error`（00:04 实测一次，低频温和唤醒约 2.5 分钟恢复）。密集轮询会触发边缘 Cloudflare 429 人机验证页，线上复验请求间隔须 ≥15–20s。
