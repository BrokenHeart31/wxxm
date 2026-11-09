# HANDOFF.md · 最近一次交接

> **只保留最近一次交接**。历史交接移入 `docs/archive/handoff/`（上一轮：`2026-11-06-p6-round3-qa.md` 对应的三轮审测）。
> 规模预算 ≤ 150 行。本轮：**P6 四轮 · P0 + 八项 P1 集中修复**，2026-11-09。
> 正式报告：`docs/test/2026-11-09-p6-round4-report.md`（A~I）；过程与踩坑：`docs/journal/2026-11-09-lead-p6-round4-fix.md`。
> **本轮只修缺陷，未新增 3D/设备族/管理模块，未启动 P7。**

---

## 0. 三十秒版

基线 `f95af50`（三轮审测的 4 个文档提交之后），四个逻辑组各自独立提交，终态 `35177b8` + 文档提交。
**P0-1 与八项 P1 全部关闭**，另修一个审计中发现、会阻断多网点业务的缺陷（单号撞号）。

| 项 | 值 |
|---|---|
| 最终 HEAD | `35177b8`（+ 报告提交，见 `git log -1`） |
| 最终构建 | JAR `9c1c9a33…d82768d5`（62,780,266 B）；dist 聚合 `45b25660…d47beef3`（73 文件 / 783 KB） |
| 数据库 | **V18**（`order_seq` + `sys_user.row_version`），37 表 / 11 触发器 / DEFINER 全 `wxxm_migrator` |
| 隔离环境 | `wxxm_e2e_p6r4`（运行+浏览器）、`wxxm_it_p6r4`（IT）、`wxxm_up_p6r4`（V16 起升级）、`wxxm_it_p6r4fresh`（全新） |
| 门禁 | 单测 345（1 项基线既有失败）；**全量 IT 352 / 0F / 0E / 10S**；七角色 62/62；P0 并发 17/17；FIN 19/19；浏览器 18/18 |
| 远端 | 未推送；`main` 与 `feat/p3-frontend-experience` 仍指向 `f95af50` |

**下一轮第一件事**：处理 §2 的 P2 级遗留（优先 P2-1 认证 500 与 P2-5 迁移窗口脚本），再考虑 P7。

---

## 1. 本轮改了什么（按组）

| 组 | 提交 | 关键文件 | 一句话 |
|---|---|---|---|
| G1 P0-1 | `86bb472` | `service/admin/{LastAdminGuard,AdminUserService}`、`mapper/AdminQueryMapper` | `sys_role(ADMIN)` 单行 `FOR UPDATE` 做全局互斥 + `FOR UPDATE` 当前读重算；审计移到提交后 |
| G2 | `36d923b` | `service/attachment/AttachmentVisibilityPolicy`、`OrderService#detail`、`device-graph/catalog.ts`、`V18` | FIN 只看交付签收/售后凭证 + 详情投影；设备先定类型再匹配族；单号计数器全局化 |
| G3 | `1c709fc` | `MybatisPlusConfig`、`AdminUserService`、`DbAuditRecorder`、`AdminAuditService` | 分页拦截器；`row_version` + `expectedVersion`；审计二级前缀映射 |
| G4 | `35177b8` | `composables/useAssistSeed.ts`、`OrderDetailView.vue`、`R__seed_reference.sql`、`ConfigCenterService` | 预填 immediate + 空对话落点；分区条自身滚动；R__ 结构不变量；配置来源模型 |

**新增 ADR**：`0084`（单号全局）、`0085`（row_version 与 auth_version 分工）、`0086`（分页模块依赖）、`0087`（配置来源）。
**归档 ADR**：`0076`、`0079`、`0080`（`DECISIONS.md` 300 行预算；正文在 `docs/archive/decisions/`）。

---

## 2. 未做的事（明确交接）

| ID | 事项 | 为什么没做 | 建议 |
|---|---|---|---|
| R103 / P2-1 | DB 不可用时认证过滤器裸 500（空 body，5s） | 属 P2，不在本轮 8 项 P1 内 | 捕获 `DataAccessException` → 503 + `Retry-After`，复用 JSON 错误壳 |
| R104 / P2-2 | 审计 `actor` 混用 `STAFF:1` 与用户名 | 需统一 Actor 模型，会牵动多处 | 单独一轮收敛 |
| R105 / P2-5 | migrator `UNLOCK→migrate→LOCK` 无脚本 | 需管理员口令，属运维面 | 写 `db/scripts/migrate-window.sh`（trap 保证异常也 LOCK） |
| — / P2-6 | 管理 UI 建号未选角色只在服务端报错 | 纯体验项 | 前端本地校验 + 高亮角色区 |
| — / P2-8 | 远端无 `feat/p3-frontend-experience` | 任务明确"不推送远端" | 由人决定是否推送 |
| R106 | 4 条前端单测 + 1 条 ClamAV 单测在基线即失败 | 与本轮改动无关，已核基线复现 | 单列测试债，不要混进功能提交 |
| R107 | `branch.seq_value` 停用未删除 | 删列会破坏"回滚到 V17" | 保留并注释；若将来清理，需先确认无人回滚 |
| R108 / P3-1 | 平板/手表无结构图 | 刻意"宁可缺图不可错图" | 新增族必须同时提供 SVG + 坐标 + 单测 |
| — | T-P314、历史隔离库清理 | 任务禁止 | 保持原样 |

---

## 3. 复现本轮验证（三条命令）

```bash
# 1) 起两个实例（需先 source _logs/env-local.sh 与 _logs/p6r4.env）
bash _logs/run-p6r4.sh A &   bash _logs/run-p6r4.sh B &

# 2) 并发与权限（脚本自带断言，失败会非 0 退出）
WXXM_QA_BASE_A=http://127.0.0.1:18196/api WXXM_QA_BASE_B=http://127.0.0.1:18197/api \
  python tools/tests/p6r4-admin-concurrency.py
python tools/tests/p6r4-fin-access.py

# 3) 浏览器（跑 dist，需 vite preview 指向被测实例）
WXXM_E2E_API_TARGET=http://127.0.0.1:18196 ./frontend/node_modules/.bin/vite preview --port 5174 &
WXXM_DEV_PASSWORD=*** node frontend/scripts/p6r4-browser.mjs
```

**注意**：`_logs/env-local.sh` 引用了未定义变量，**不能在 `set -u` 之后 source**（本轮踩过）。

---

## 4. 给下一个人的三条提醒

1. **`sys_user` 有两个版本字段**：`auth_version`（授权代次，改了踢人下线）与 `row_version`（乐观并发）。
   改员工时想清楚要动哪一个——用错会把"别人先改了"变成"强制重登"，或让旧令牌继续有效。
2. **`order_seq` 是全局计数器**：`branch.seq_value` 已停用。新增任何单号（前缀 + 日期 + 6 位）都必须走
   `OrderNoGenerator`，并保持"发号与业务 INSERT 同事务"。
3. **`sys_config` 的来源是"谁接管了这一行"**（v1=部署配置 / v2+=配置中心），不是优先级排序。
   新增可管理键时，必须在 `ConfigCenterService` 的部署快照与 `apply()` 里同时登记，否则页面来源会显示 `DEFAULT`。
