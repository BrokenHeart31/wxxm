# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`。
> 规模预算 ≤ 150 行。本轮：**T-P320 实施前验证（七触发器 / 生命周期 / 恢复一致性）2026-11-03**。

---

## 0. 三十秒版

**P3 已收口。真人读屏按产品决策豁免（未执行、不记为通过）。P3.5 的地基（R16）已落地。**

| 项 | 值 |
|---|---|
| P2 冻结点 | **`9423db6`** —— `git diff 9423db6..HEAD -- db/ scripts/` **仍为空** |
| 分支 | `feat/p3-frontend-experience`（P3.5 增量仍在此分支，未新建） |
| 远端 | `main`=`1c1194c`（`ls-remote` 实测）；**全部提交仅在本地，未推送** |
| P3 状态 | **✅ 已收口**：`T-P303`/`T-P312` 关闭；读屏 `🚫豁免（ADR-0063）` |
| P3.5 状态 | `T-P304`(R16) ✅、`T-P305`(备份恢复) ✅、`T-P315`(R42) ✅、`T-P318`(R51) ✅；`T-P320`(R60) **实施前验证完成，待授权** |
| 应用数据库身份 | **`wxxm_app`@`localhost`**，仅 `SELECT/INSERT/UPDATE/DELETE ON wxxm_test.*` |

**下一轮唯一入口：`T-P315`（R42 展示层）→ `T-P307`（可观测性）；扫描/存储需先解冻 `db/`。**

## 1. 本轮完成了什么

| # | 产出 | 位置 |
|---|---|---|
| 1 | **T-P305 备份恢复实证**：库+附件+清单一体，隔离库真删真还原 | `tools/backup-app.sh`、`tools/restore-app.sh`、`docs/test/2026-11-02-p35-t305-backup-restore.md` |
| 2 | **R60 隔离实验**：权限阶梯、B/C 对比、LOCK/改密/REVOKE/DROP/RENAME 行为矩阵 | `tools/r60-probe*.sh`、`docs/test/2026-11-02-p35-r60-probe.md` |
| 3 | **T-P315 收尾**：附件与 NFF 审批也显示当前姓名 | `AttachmentVO`/`ApprovalView`、`AttachmentPanel`/`NffCloseDialog` |
| 4 | 方案 §3.2 权限矩阵按实测修正（旧"2 表 SELECT"作废） | `docs/design/28-r60-trigger-definer.md §10` |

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

1. **`T-P320`（R60 整改）待授权** —— 最小集已实测（`TRIGGER+SELECT(触发表)+SELECT(体内表)`）；前置 T-P305 已达成。
2. **`R65` 备份恢复会把 DEFINER 带回 `root`** —— 整改后从旧备份恢复 = 静默撤销整改，恢复后必须校验。
3. **`R60` 的 `DROP/RENAME` 在 8.0.44 不被阻止**，之后触发器 `1449` 静默失效。
4. **`T-P314` 清理未授权**（现 772+ 单，旧清单已失效）。
5. **`R58` `quote_item` 孤儿 / `R59` 3 个种子附件缺文件** 未修。
6. **`T-P316`(R49) / `T-P317`(R50) 未实施**；`T-P307`/`T-P308` 未开始。
7. **`R62` 历史主体两种格式**（`STAFF:id` 与裸 username），裸值不回填。
8. **`R63` a11y 依赖样本 / `R64` aftersales flaky** —— 均非功能缺陷，但会让全量跑偶发红。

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
T-P320 整改（唯一入口，需用户授权）
   |  授权两件事：① 在 wxxm_test 上 DROP/CREATE TRIGGER；② 接受 wxxm_migrator 长期作 DEFINER（不可删）
   |  步骤见 docs/test/2026-11-03-t320-precheck.md §8（含 DDL 来源/顺序/正反测试/回滚/校验）
   |  完成后：tools/check-definer.sh wxxm_test 必须 rc=0
   |
   |  前置已完成：T-P305 备份恢复 ✅、七触发器 14/14 验证 ✅、失败路径 5 条 ✅
   v
T-P308 启动自检 → T-P307 可观测性 → T-P316/T-P317（需引擎/解冻 db/）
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
