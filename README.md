# wxxm · 数码设备售后维修与质保追溯平台

> 本科毕业设计项目。目标不是"又一个维修工单系统"，而是在复用成熟工程机制（状态机 / 规则判定 / 权限 / 审计 / 测试）的基础上，
> 把业务领域迁移到**数码设备售后维修、故障诊断、保修判定、维修协同、质检交付、质保追溯**，并叠加可落地的知识助手与现代化前端。

- **当前阶段**：**P0 完成，P1 未启动**（业务代码 0 行）
- **上一轮交接**：`HANDOFF.md`（先读这个）
- **上游参考**：`_reference/lims`（食品检验 LIMS，**只读**，被 `.gitignore` 排除，禁入提交）

## 快速开始（给新 Agent / 新同学）

```bash
# 1) 环境自检（只读，不改文件）
bash scripts/preflight.sh

# 2) 按顺序读（≤ 20 分钟）
#    .workbuddy-ai/memory/INDEX.md   导航：我要做 X → 读哪几个文件
#    STATUS.md                       现在什么状态、测试基线、风险
#    HANDOFF.md                      上一轮停在哪、下一轮第一件事
#    DECISIONS.md                    现行有效决策（只看 Accepted）
#    TODO.md                         本轮任务号、依赖、涉及文件、验收标准
```

**动手前必须完成** `docs/governance/START-CHECKLIST.md` 第 1~5 项；收尾必须过 `docs/governance/END-CHECKLIST.md`。

## 本地运行基线（唯一口径）

| 项 | 值 |
|---|---|
| 数据库 | **`wxxm`** @ `127.0.0.1:3306`，`utf8mb4` / `utf8mb4_0900_ai_ci` |
| 后端 | **`:8081`**，`server.servlet.context-path=/api` |
| 前端 | **`:5174`**，dev 代理 `/api → http://127.0.0.1:8081` |
| 凭据 | 只在 `backend/src/main/resources/application-dev.yml`（已 gitignore）与本机初始化脚本，**不进仓库** |

> 8080 上跑着另一个 LIMS 实例、5173 被别的项目占用，所以端口错开。**不要 kill 他人进程。**

## 构建与测试（命令已在参考项目上验证，本项目尚无代码）

```bash
# 后端（注意：默认 JAVA_HOME 是 jdk-8，必须显式指定 17+）
cd _reference/lims/backend
JAVA_HOME="/d/lims-tools/jdk-21.0.12.1+1" mvn -o test     # 261/261 通过

# 前端
cd _reference/lims/frontend
npx vue-tsc --noEmit && npx vite build
```

环境陷阱（JDK 不在 PATH、MySQL 不在 PATH、8080 被占）见 `docs/knowledge/2026-10-27-build-env.md`。

## 文档地图

| 我想知道 | 去哪 |
|---|---|
| 上游到底怎么实现的（有 `文件:行号` 证据） | `docs/audit/01`~`05` |
| 本轮做了什么、哪些旧结论被推翻 | `docs/audit/06-round-1-report.md` |
| 哪些能复用、哪些必须重写 | `docs/design/01-reuse-matrix.md` |
| 新业务的状态机/角色/实体/规则 | `docs/design/02-domain-model.md` |
| 先做什么、后做什么、怎么验收 | `docs/design/03-roadmap.md` |
| 知识助手 / RAG / 双模型怎么做 | `docs/design/04-knowledge-assistant-plan.md` |
| UI 设计系统与 3D 边界 | `docs/design/05-ui-3d-plan.md` |
| 小程序怎么接 | `docs/design/06-miniprogram-plan.md` |
| 踩过的坑与可复用方法 | `docs/knowledge/`、`.agents/skills/` |

## 四条不可动摇的方向

1. **可复用优先**：能复用成熟机制就复用，每项改动要能回答"为什么不能复用"。
2. **确定性优先于智能**：金额、责任、保修资格、质检结论必须由可测试的确定性规则完成；大模型只辅助。
3. **可验证优先于好看**：无法复现的"已完成"等于未完成。
4. **答辩可用**：代码、文档、测试、演示数据构成可自证链路。

## 目录

```
wxxm/
├── AGENTS.md  STATUS.md  TODO.md  HANDOFF.md  DECISIONS.md
├── .workbuddy-ai/memory/INDEX.md   # 记忆入口（唯一）
├── .agents/skills/                 # 可复用技能
├── docs/{audit,design,api,governance,journal,knowledge,test,archive}/
├── scripts/preflight.sh
└── _reference/lims/                # 只读上游副本（gitignore，禁入提交）
```

## 安全纪律

治理文档、种子数据、示例配置**零凭据**。只写"去哪里取"，不写值。发现已泄露凭据只登记位置与性质，不复述其值。
