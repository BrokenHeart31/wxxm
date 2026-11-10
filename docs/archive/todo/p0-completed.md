# 已归档任务：P0 项目考古与治理基线（2026-10-27 完成）

## P0 · 项目考古与治理基线（本轮，已收尾）

| ID | 任务 | 依赖 | 涉及文件 | 验收标准 | 状态 |
|---|---|---|---|---|---|
| T-P001 | 环境与仓库基线核实 | — | `docs/audit/00-environment-baseline.md` | 命令可复现；Git 状态、工具链、端口全部落表 | ✅完成(2026-10-27 本轮命令) |
| T-P002 | 参考仓库后端考古 | T-P001 | `docs/audit/01-backend-audit.md` | 启动/认证/分层/状态机/判定/报告均有 `文件:行号` | ✅完成(540 行，含 Mermaid 调用链) |
| T-P003 | 前端考古 | T-P001 | `docs/audit/02-frontend-audit.md` | 路由/请求/令牌/组件/页面映射 + 技术债 | ✅完成(735 行) |
| T-P004 | 数据库与测试考古 | T-P001 | `docs/audit/03-data-and-test-audit.md` | 28 表地图 + 迁移幂等审查 + 27 类/261 项核对 | ✅完成(2026-10-27 复跑编译) |
| T-P005 | 知识模块 / RAG 链路考古 | T-P001 | `docs/audit/04-knowledge-module-audit.md` | 模型接入/SSE/护栏/检索/降级逐项有证据 | ✅完成(明确"词法检索非向量") |
| T-P006 | 记忆与交接体系审计 | T-P001 | `docs/audit/05-memory-system-audit.md` | 10 项缺陷 + 根因 + 新体系设计 | ✅完成 |
| T-P007 | 复用与迁移矩阵 | T-P002~P005 | `docs/design/01-reuse-matrix.md` | ≥ 20 个模块，每项含原路径/评级/理由/风险/验证 | ✅完成 |
| T-P008 | 目标业务模型草案 | T-P002,T-P007 | `docs/design/02-domain-model.md` | 角色矩阵/8 态状态机/实体/规则边界/异常分支 | ✅完成 |
| T-P009 | 分阶段路线图 | T-P007,T-P008 | `docs/design/03-roadmap.md` | P0~P8 各含目标/依赖/验收/风险/回退 | ✅完成 |
| T-P010 | 知识助手 / RAG / 双模型方案 | T-P005 | `docs/design/04-knowledge-assistant-plan.md` | 分层架构/选型候选/评测口径/风险清单 | ✅完成 |
| T-P011 | 现代 UI 与 Three.js 方案 | T-P003 | `docs/design/05-ui-3d-plan.md` | 设计令牌/关键页面/3D 场景与预算/迁移代价 | ✅完成 |
| T-P012 | 小程序接入规划 | T-P003,T-P010 | `docs/design/06-miniprogram-plan.md` | 端到端架构/登录/权限/页面范围/前置条件 | ✅完成 |
| T-P013 | 记忆体系落地 | T-P006 | `STATUS.md` `TODO.md` `HANDOFF.md` `DECISIONS.md` `.workbuddy-ai/memory/INDEX.md` `docs/journal/` `docs/knowledge/` `.agents/skills/` | 每个职责唯一权威；规模不超预算；链接可解析 | ✅完成(2026-10-27 `bash scripts/preflight.sh`) |
| T-P014 | README 与分支提交 | T-P013 | `README.md`、分支 docs/p0-archaeology | README 含快速开始；提交不含 `_reference/`；**不 push** | ✅完成(2026-10-27 本地提交) |
| T-P015 | 第一轮完成报告 | T-P001~P014 | `docs/audit/06-round-1-report.md` | 交叉核对 §3 解释所有文档冲突；含下一轮入口 | ✅完成 |
| T-P017 | 第二轮独立架构评审 | T-P015 | `docs/review/01-architecture-review-r2.md` | 13 条判决；每条含代码/官方文档证据；给出替代方案与回退 | ✅完成(2026-10-27) |
| T-P018 | 按评审修订方案 | T-P017 | `docs/design/02-domain-model.md`、`03`、`04`、`05`、`06` | 业务模型 v2（四边表/售后事件/报价版本/配件台账）；A/B/C 分层；UI/3D/小程序修正 | ✅完成(2026-10-27) |
| T-P019 | 命名迁移：自有标识去 `ai` | 用户指示 | `AGENTS.md §14`、`docs/design/04-knowledge-assistant-plan.md`、全量引用 | 产品名去"AI 驱动"；9 处引用更新；例外清单明确 | ✅完成(2026-10-27) |
| T-P016 | **环境与运行基线就绪**：JDK 17+ 可用 / MySQL 8 可用 / 库 `wxxm` 已建 / 端口 8081·5174 已定 | 用户操作 | 本机环境（非仓库文件） | `mvn -o test` 可跑；`information_schema.SCHEMATA` 有 `wxxm`（utf8mb4）；8081/5174 空闲 | ✅完成(2026-10-27 JDK21 编译+261 单测通过；`wxxm` 库已建；`ADR-0017/0018`) |

---

