# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。本轮：**P3 收口（读屏豁免）+ P3.5 启动：R16 落地 / R42 决策 / R51 工具（2026-11-02）**。

---

## 0. 三十秒版

**P3 已收口。真人读屏按产品决策豁免（未执行、不记为通过）。P3.5 的地基（R16）已落地。**

| 项 | 值 |
|---|---|
| P2 冻结点 | **`9423db6`** —— `git diff 9423db6..HEAD -- db/ scripts/` **仍为空** |
| 分支 | `feat/p3-frontend-experience`（P3.5 增量仍在此分支，未新建） |
| 远端 | `main`=`1c1194c`（`ls-remote` 实测）；**全部提交仅在本地，未推送** |
| P3 状态 | **✅ 已收口**：`T-P303`/`T-P312` 关闭；读屏 `🚫豁免（ADR-0063）` |
| P3.5 状态 | `T-P304`(R16) ✅、`T-P318`(R51) ✅；`T-P315`(R42)/`T-P316`(R49)/`T-P317`(R50)/`T-P319`(R57) **决策完成、未实施** |
| 应用数据库身份 | **`wxxm_app`@`localhost`**，仅 `SELECT/INSERT/UPDATE/DELETE ON wxxm_test.*` |

**下一轮唯一入口：`T-P315`（R42 展示层）→ `T-P307`（可观测性）；扫描/存储需先解冻 `db/`。**

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | **读屏豁免决策**（只覆盖"真人读屏"，不豁免其他项） | `ADR-0063`、`TODO.md` `T-P313` |
| 2 | **P3 收口**：`T-P303`/`T-P312` 关闭 | `TODO.md`、本文件 §3 |
| 3 | **R16 落地**：`wxxm_app`/`wxxm_it` 账号、4 项 DML、越权 9/9 拒 | `tools/provision-app.sh`、`ADR-0064`、`docs/test/2026-11-02-p35-r16-account.md` |
| 4 | **R42 决策**：纠正"缺 claim 即病根"的误判 | `ADR-0065`、`docs/design/26-audit-identity.md` |
| 5 | **R51 只读对账工具**：6 分类、脱敏、`--strict`/`--json` | `tools/verify-attachments.sh` |
| 6 | **R49/R50 技术决策**：扫描 fail-closed、存储抽象 | `docs/design/27-attachment-scan-and-storage.md` |
| 7 | **R57 定义核对**：确认为多态外键，撞号 0，与其他风险不重复 | `TODO.md` `T-P319` |

## 2. Git 状态

| 项 | 值 |
|---|---|
| 冻结面 | `db/`、`scripts/` **0 变更**（新脚本放 `tools/`，沿用 cleanup 先例） |
| `wxxm` / `lims` | **未被写入**（`wxxm` 无业务表；`lims` 是上游，跑在 8080） |
| `wxxm_test` | **627 单 / 616 为 E2E 残留**；**238 附件**；`sys_user` 5 行。本轮 E2E **+35 单 / +19 附件** |
| 新增账号 | `wxxm_app`、`wxxm_it`（口令只在 gitignored `_logs/env-local.sh`） |

## 3. 验证结果（本轮真跑）

| 项 | 结果 | 说明 |
|---|---|---|
| 后端单测 | ✅ **140/140** | `mvn -o -B test`（JDK21） |
| 后端集成 | ✅ **238/238** | `-Pit`，用 **`wxxm_it`** 账号 |
| 浏览器 E2E | ✅ **73/73**（0 failed/flaky/skip） | `A11Y_STRICT=1`，用 **`wxxm_app`**，`docs/test/e2e/r16-e2e.json` |
| 前端单测 | ✅ **35/35** | `vitest run` |
| 越权反向断言 | ✅ **9/9 被拒** | `tools/provision-app.sh --verify` |
| 附件对账 | ✅ 3 缺失 / 0 孤儿 / 0 大小或哈希不符 | `tools/verify-attachments.sh`，`attachment-reconcile.json` |
| 应用启动身份 | ✅ `wxxm_app`（`processlist` 实测） | `schema readiness OK, version=9` |

## 4. 未解决问题与风险（按优先级）

1. **`T-P315`（R42 未实施）** —— 决策已定：审计主体保持 `ptype:id`，**不把 username 塞进 JWT**；缺的是"显示层按 id 关联姓名"。
2. **`R60` 触发器 `DEFINER` 仍是 `root@localhost`** —— root 改密/删除后业务写入会报 `definer does not exist`。修需 `DROP/CREATE TRIGGER`（DDL + 冻结面）。
3. **`T-P314` 清理仍未授权** —— 现为 **627/616**（本轮 E2E 增量），旧清单/哈希**已失效需重跑**。
4. **`R58` `quote_item` 303 孤儿** 仍在清理脚本上；执行前必须补 SQL。
5. **`R59` 3 个种子附件缺文件**（`demo/8800007.png` 等）→ 演示下载 404。
6. **`T-P316`(R49) / `T-P317`(R50) 未实施** —— 需引擎/基础设施，且加列要解冻 `db/`。
7. **`R61` 口令变量改名** —— 只配 `DB_PASSWORD` 的环境会启动失败（**故意的 fail-fast**）。
8. `R46` 总览 8 次 COUNT、`R41` 契约表述、`R47'` 折扣 UI 仍在。

## 5. 明确没做的事

| 没做 | 原因 |
|---|---|
| `git push` | 未获授权 |
| **真人读屏** | 按 `ADR-0063` 产品决策豁免；**未执行、未记为通过** |
| **E2E 数据清理执行** | 破坏性，未获授权 |
| 病毒扫描 / 对象存储 | 缺引擎与基础设施；本轮只做决策 |
| 改 `db/`（迁移、触发器 DEFINER） | P2 冻结面 |
| 把 username 塞进 JWT | 会污染不可变历史（`ADR-0065` 明确排除） |

## 6. 下一轮从哪开始（唯一入口）

```
P3.5 继续（依赖顺序）
   |  ① T-P315 R42 展示层：actorLabel → 姓名（#N），标注"当前名称"
   |     不改令牌、不改历史、不加列
   |  ② T-P307 可观测性：一条 requestId 串 HTTP→Service→SQL
   |  ③ T-P308 启动自检：缺变量即非零退出
   |  ④ T-P305 备份恢复（真删真还原一次）
   |  ⑤ R60 触发器 DEFINER 迁移（需解冻 db/，先立 ADR）
   v
P4 RAG（T-P401~T-P405）/ P5 双模型（T-P501~T-P504）
```

### 6.1 启动前必读（按序，≤15 分钟）

1. `STATUS.md §1` + `§6` 风险（**R60/R61 是本轮新增**）。
2. `docs/test/2026-11-02-p35-r16-account.md`（R16 全部证据）。
3. `docs/design/26-audit-identity.md`（R42，含"禁止把历史 id 改写成用户名"）。
4. `docs/design/27-attachment-scan-and-storage.md`（R49/R50）。
5. `ADR-0063`（读屏豁免边界）、`ADR-0064`（账号分离）、`ADR-0065`（审计主体）。

### 6.2 启动门禁

| # | 门禁 | 判据 |
|---|---|---|
| 1 | 工作区清洁 | `git status --short` 为空 |
| 2 | 冻结面未动 | `git diff 9423db6..HEAD -- db/ scripts/` 为空 |
| 3 | 远端状态 | `git ls-remote --heads origin`（**不要**用 `git rev-parse origin/…`） |
| 4 | 后端基线 | `mvn -o -B test` = 140；`-Pit` = 238（**跑前想清楚要不要污染演示库**） |
| 5 | 前端基线 | `typecheck` / `lint` / `test`(35) / `build` 全绿 |
| 6 | 端口 | 后端显式 `--server.port=8081`（**8080 是上游 lims**）；前端 `vite preview` 5174 |
| 7 | 账号 | `WXXM_DB_USER=wxxm_app` + `WXXM_DB_PASSWORD`；测试用 `WXXM_IT_*`；**`DB_PASSWORD` 只给置备脚本** |
| 8 | E2E 前置 | 设 `MYSQL_BIN`（`D:/lims-tools/mysql-8.0.44-winx64/bin/mysql.exe`），否则 `global-setup` 会 `ENOENT` |
| 9 | E2E 产物 | 每次换 `--output=run-artifacts/<唯一>`；JSON 会被 setup 日志行污染，需 `awk '/^\{/{p=1} p'` 清洗 |

## 7. 开工前必须知道的约束

1. **P2 冻结基线不可改**（`db/`、`scripts/`）；新增运维脚本放 `tools/`。
2. **单一写入者**：同一时间只允许一个 Agent 改 `backend/**` / `frontend/**` / `db/**`。
3. **读屏证据不可替代**；若被问及，答"未做，按 `ADR-0063` 豁免，边界如下"，不要说"无障碍已验证"。
4. **审计主体永远是 `ptype:id`**；**禁止**把历史 `STAFF:{id}` 改写成用户名。
5. **应用账号只有 4 项 DML**；任何"顺手授个 ALTER"都是回退 R16。
6. **`wxxm_test` 无任何外键**：删错顺序不报错，只静默孤儿 → 删除类操作必须前后逐表对账。
7. **附件安全四条**：类型只信魔术字节、路径只信 id、`storage_key` 不出网、下载必带 `nosniff`+`CSP sandbox`。
   > 注：`AttachmentService:177` 的 **error** 日志仍打印 `storage_key`（上传成功日志已去除）。
8. **契约冻结**：新增端点/字段先立 ADR + 改 `docs/api` 并重算 LF 归一化哈希。
9. **E2E 断言用服务端事实**；不要用 SQL 改库造业务前置。
10. **不要用 `root` 跑应用**；也不要把 `DB_PASSWORD` 传给应用进程。
