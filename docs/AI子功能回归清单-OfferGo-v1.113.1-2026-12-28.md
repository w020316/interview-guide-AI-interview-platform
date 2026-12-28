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
