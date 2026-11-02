# T-P305 实证：数据库 + 附件备份与恢复

> 日期：2026-11-02 · 分支 `feat/p3-frontend-experience` · 基线 `47cb296`
> 全部操作在**新建隔离 schema `wxxm_restore_t305`** 与 `_backup/` 下完成。
> **未触碰 `wxxm_test` / `wxxm` / `lims` 的数据**（只读它们做备份）。

---

## 1. 备份范围（为什么不能只 dump 数据库）

| 组成 | 是否在库里 | 处理 |
|---|---|---|
| 25 张业务表（结构+数据） | ✅ | `mysqldump --single-transaction --routines --triggers` |
| 7 个触发器（含 DEFINER） | ✅ | 同上（`SHOW CREATE` 级别的完整 DDL） |
| 索引 / CHECK / 约束 | ✅ | 随表结构导出 |
| **附件字节（11 MB / 9 文件）** | ❌ **不在库里** | 单独 `tar` + 逐文件 sha256 |
| 库↔盘关联 | 库里只有 `storage_key`/`sha256` | 恢复后做双向集合比对 |
| 口令 / 密钥 | 在 `_logs/env-local.sh`（gitignored） | **不备份进产物** |

> **只备库 = 恢复后所有附件链接指向不存在的文件。** 这是本任务最容易被省略的一步。

## 2. 工具

| 脚本 | 作用 |
|---|---|
| `tools/backup-app.sh` | 产出 `db.sql` / `attachments.tar.gz` / `attachments.sha256` / `meta.txt` / `table-rows.tsv` / `triggers.tsv` / `SHA256SUMS` |
| `tools/restore-app.sh` | 恢复到隔离 schema（**白名单校验 + `--yes` 双闸门**），并输出行数/触发器/附件对比 |

安全设计：
- 目标 schema 必须匹配 `wxxm_restore_*` / `wxxm_r60_*` / `wxxm_probe_*`，**显式拒绝** `wxxm`/`wxxm_test`/`lims`/`mysql`/`sys`/`performance_schema`；
- 不加 `--yes` 只打印计划；
- 导入前断言 `DATABASE()` 等于目标库（防止 `-D` 未生效写到别处）；
- 产物落 `_backup/`（已加入 `.gitignore`），**不含口令**。

## 3. 备份产物（实测）

```
generated_at    = 2026-11-02T17:28:54+08:00
server_version  = 8.0.44
table_count     = 25
trigger_count   = 7
attachment_rows = 314
attach_files    = 9
db_sql_bytes    = 4 594 680
attachments_bytes = 11 384
```

`sha256sum -c SHA256SUMS` 通过（7 个产物）。

## 4. 恢复校验（隔离 schema）

| 项 | 结果 |
|---|---|
| 表结构 | ✅ 25 张全部重建 |
| **逐表行数与备份完全一致** | ✅ 25/25（`diff table-rows.tsv table-rows.restored.txt` 无差异） |
| 触发器数量/名称/表/事件/时机 | ✅ 7/7 一致 |
| **触发器 DEFINER** | ⚠️ 仍为 `root@localhost`（**与源库一致，原样保留**） |
| 附件文件数 + sha256 | ✅ 9/9 一致 |
| 库→盘缺失 | **3**（`demo/8800007.png`、`demo/8800010.jpg`、`p2demo/sign/143215`）——**与源库完全相同的既存缺陷（`R59`）** |
| 盘→库孤儿 | **0** |
| 关键业务可读 | ✅ 772 单 / 378 报价版本 / 17 报告 / 80 售后 / 95 质检 |
| 报告快照 JSON 可读 | ✅ 17 条，最长 1 491 字符 |
| **恢复后触发器仍生效** | ✅ 改已签发报告被拒：`ERROR 1644 (45000) IMMUTABLE: report content is frozen once issued` |

> **恢复"忠实"的判据**：连既存缺陷（3 个缺失文件）都原样复现，说明不是"挑好看的数据恢复"。

## 5. 破坏性恢复演练（隔离库）

选 `branch`（1 行 / 11 列 / 3 索引，非核心）：

| 步骤 | 结果 |
|---|---|
| 记录摘要 | 行数 1；`CHECKSUM TABLE` = **1601757113**；列 11；索引 3；`SHOW CREATE` 结构 MD5 = **ebc96d1d…** |
| `DROP TABLE branch` | 成功 |
| 确认已丢失 | `ERROR 1146 Table 'wxxm_restore_t305.branch' doesn't exist` |
| 从 `db.sql` 恢复 | 成功 |
| **恢复后摘要** | 行数 **1**；CHECKSUM **1601757113**；列 **11**；索引 **3**；结构 MD5 **ebc96d1d…** |

**六项全部一致**，含数据校验和与结构指纹。

> 同时验证了整库重放会**重建 7 个触发器并把 DEFINER 一起带回 `root`** —— 这条对 R60 很关键（见 `docs/test/2026-11-02-p35-r60-probe.md §5`）。

## 6. 与原验收口径的差异（必须显式说明）

`TODO.md` 的 `T-P305` 验收写的是「**真删一张表 → 恢复 → 行数与校验和一致**」。
本轮是在**隔离恢复库**里真删真还原，**不是在 `wxxm_test` 上删**——因为后者会破坏 E2E 基线与共享环境。

| 项 | 原口径 | 本轮 | 判定 |
|---|---|---|---|
| 真删一张表 | 未指明库 | 在 `wxxm_restore_t305` 上删 `branch` | ✅ 满足"真删"的实质 |
| 恢复 | 从备份 | 从 `db.sql` 整库重放 | ✅ |
| 行数与校验和一致 | 要求 | 行数 + `CHECKSUM TABLE` + 结构 MD5 全一致 | ✅ |
| 在 `wxxm_test` 上演练 | 可能被理解为原库 | **未做** | ⚠️ **明确声明差异**，不冒充 |

**为什么不在 `wxxm_test` 上做**：它是 E2E 与集成测试的共享库，删表会让 73 条 E2E 与后续清理基线失效；而"备份能恢复"这件事**与被恢复的库是哪一个无关**——隔离库已证明链路可用。

## 7. 失败与恢复步骤（含本轮踩到的坑）

| 现象 | 根因 | 处理 |
|---|---|---|
| 恢复后报"库→盘缺失 314" | 把"记录数"当成"文件数"，且 `storage_key` 单列输出带 Windows `\r` | 改用 `comm` 做**集合比较**（distinct key vs 实际文件），并 `tr -d '\r'` |
| 脚本 `syntax error near '/'` | `case` 模式用 `/` 分隔（应为 `|`） | 修正 |
| 临时文件被 `safe-delete` 拦 | `mktemp` 生成 `/tmp/...` 路径 | 改到 `_logs/`（gitignored） |

**失败时的正确姿势**（已写进脚本）：
1. 导入失败 → 目标 schema 保留现场，**不自动删库**；
2. 校验不一致 → 脚本只报告差异，**不自动重试/覆盖**；
3. 需要重来 → 手动 `DROP DATABASE <隔离库>` 后重跑（脚本本身不做破坏性清理）。

## 8. 结论

**`T-P305` 达成【已核实】**：备份含库+附件+清单+元信息；恢复到隔离库后行数/触发器/附件 sha256 全一致；真删一张表后能从备份恢复且校验和一致。

**限制**：未在 `wxxm_test` 上做破坏性演练（见 §6），这是刻意的安全取舍，不是遗漏。

## 9. 复现命令

```bash
cd /d/wxxm
bash tools/backup-app.sh                             # 产出 _backup/<ts>/
bash tools/restore-app.sh _backup/<ts> wxxm_restore_t305            # 只打印计划
bash tools/restore-app.sh _backup/<ts> wxxm_restore_t305 --yes      # 真恢复
```
