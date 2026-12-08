# wxxm · 数码设备售后维修与质保追溯平台

> 本科毕业设计项目。不是"又一个维修工单系统"：在复用成熟工程机制（状态机 / 规则判定 / RBAC / 审计 / 测试）的基础上，
> 把领域迁移到**数码设备售后维修、故障诊断、保修判定、维修协同、质检交付、质保追溯**，并叠加知识助手与现代前端。

- [当前功能、测试与已知问题](STATUS.md)
- [开发交接](HANDOFF.md)
- **上游参考**：`_reference/lims`（食品检验 LIMS，**只读**，被 `.gitignore` 排除，禁入提交）

## 快速开始

> **换了一台电脑？先读 [`docs/governance/environment-setup.md`](docs/governance/environment-setup.md)**
> —— 从装工具链、建库、配环境变量到七角色登录冒烟，逐条可复制。下面的命令假设环境已配好。

```bash
# 1) 环境自检（只读）
bash scripts/preflight.sh

# 2) 迁移数据库（唯一入口；账号 wxxm_migrator，root 会被拒绝）
WXXM_MIGRATOR_PASSWORD=*** bash db/scripts/migrate.sh

# 3) 演示数据（独立受限账号；先置备一次）
DB_PASSWORD=*** WXXM_DEMO_PASSWORD=*** bash db/scripts/provision-demo.sh
WXXM_DEMO_PASSWORD=*** bash scripts/reset-demo.sh

# 4) 后端（dev profile 才会执行开发口令置备）
cd backend && mvn -o -B -DskipTests package
WXXM_DEV_PROVISION_ENABLED=true WXXM_DEV_USERS=admin WXXM_DEV_PASSWORD=*** WXXM_JWT_SECRET=*** \
  java -jar target/wxxm-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev

# 5) 前端（另一个终端）
cd frontend && pnpm install && pnpm run dev
# 打开 http://127.0.0.1:5174/login
```

完整步骤、环境变量与排错见 `docs/design/19-local-runbook.md`。

登录后，在权限范围内的维修工单选择「设备结构」，或从「设备档案」打开「3D 结构」。默认可查看的角色和业务操作见 [角色工作区](docs/journal/2026-12-04-codex-role-workspaces.md)。

按[资产包恢复说明](tools/release/README.md)获取与 `tools/release/asset-active.lock.json` 一致的授权 GLB 包，执行校验与安装后运行 `npm --prefix frontend run build:release`。当前 RC1 候选 v4 仅通过相对提升与格式门禁，绝对商业级视觉不宣告完成。开发环境资源缺失时仍可使用二维部件清单。

## 运行基线

| 项 | 值 |
|---|---|
| 本地开发库 | `wxxm_test` |
| 后端 | `127.0.0.1:8081`，context-path `/api` |
| 前端 | `127.0.0.1:5174`，dev 反代 `/api → 8081` |
| 迁移账号 | `wxxm_migrator@localhost`（8 项 schema 级权限，无 DDL 扩权） |
| 演示账号 | `wxxm_demo@localhost`（逐表 SELECT/INSERT/DELETE + `part_stock` UPDATE） |
| 凭据 | 只从环境变量读取；仓库零明文（`DB_PASSWORD` / `WXXM_JWT_SECRET` / `WXXM_MIGRATOR_PASSWORD` / `WXXM_DEMO_PASSWORD` / `WXXM_DEV_PASSWORD`） |

## 构建与测试

```bash
# 后端单元测试
cd backend
mvn -o -B test

# 前端类型、代码规范、单测与构建
cd frontend
pnpm run typecheck
pnpm run lint
pnpm test
pnpm run build

# 视觉验收（需前后端已启动 + 演示数据）
WXXM_DEV_PASSWORD=*** pnpm run screenshots
```

> 真库集成和浏览器写入测试使用独立数据库。运行前核对 [数据库手册](db/README.md) 与 [当前验收记录](STATUS.md) 中的目标库和端口。

## 文档地图

| 我想知道 | 去哪 |
|---|---|
| 现在什么状态、测试基线、风险 | `STATUS.md` |
| 下一轮第一件事 / 前置条件 | `HANDOFF.md` |
| 任务台账与依赖 | `TODO.md` |
| 现行架构与安全决策 | `DECISIONS.md` |
| 领域模型 / 状态机 / 架构 | `docs/design/07-domain-arch.md`、`docs/design/11-p2-core-loop-arch.md` |
| 数据库资产与生命周期 | [数据库台账](docs/design/db-table-lifecycle.md) |
| 三维设备资产与发布 | [模型生产与授权](resource/models/README.md) |
| 迁移账号最小权限 | `docs/design/13-db-migrator-least-privilege.md` |
| 演示数据账号与安全边界 | `docs/design/14-demo-data-account.md` |
| P3 UI 设计系统 | `docs/design/20-ui-design-system.md` |
| P3 信息架构与 API 映射 | `docs/design/21-ui-information-architecture.md` |
| 接口契约（唯一权威） | `docs/api/api-spec.md` + 三分册 |
| **换机器 / 从零配环境** | **`docs/governance/environment-setup.md`** |
| 本地运行与排错（P3 时期） | `docs/design/19-local-runbook.md`（与上文冲突时以 `environment-setup.md` 与脚本为准） |
| 最新测试与验收证据 | [STATUS.md](STATUS.md) |
| 每轮过程与踩坑 | `docs/journal/` |
| 可复用知识与技能 | `docs/knowledge/`、`.agents/skills/` |

## 四条不可动摇的方向

1. **可复用优先**：能复用成熟机制就复用，每项改动要能回答"为什么不能复用"。
2. **确定性优先于智能**：金额、责任、保修资格、质检结论必须由可测试的确定性规则完成；大模型只辅助。
3. **可验证优先于好看**：无法复现的"已完成"等于未完成。
4. **答辩可用**：代码、文档、测试、演示数据构成可自证链路。

## 目录

```
wxxm/
├── AGENTS.md  STATUS.md  TODO.md  HANDOFF.md  DECISIONS.md
├── backend/     Spring Boot 4.1.2 + MyBatis-Plus（com.wxxm）
├── frontend/    Vue 3 + TS + Vite + Pinia + Router（P3）
├── db/          migrations / seed / verify / scripts（唯一 DDL 真相）
├── docs/        audit / design / api / governance / journal / knowledge / test / review / archive
├── scripts/     preflight、reset-demo 等本地工具
└── _reference/lims/  只读上游副本（gitignore，禁入提交）
```

## 安全纪律

治理文档、种子数据、示例配置**零凭据**。只写"去哪里取"，不写值。发现已泄露凭据只登记位置与性质，不复述其值。
