# STATUS.md · 当前可验证状态

> **只写“现在有效”的事实**。历史流水进 `docs/journal/`。
> 最后更新：2026-11-02 · 更新者：主理人 Agent（P3 收口 + P3.5 启动）
> 规模预算 ≤ 150 行。

---

## 1. 阶段与进度

| 项 | 值 |
|---|---|
| 当前阶段 | P1 ✅ / **P2 已冻结**（代码冻结点 `9423db6`；**冻结面** `db/`+`scripts/` 变更 **0 文件**）/ **P3 ✅ 已收口** / **P3.5 进行中**：`T-P304`(R16) ✅、`T-P305`(备份恢复) ✅、`T-P315`(R42) ✅、`T-P318`(R51) ✅；`T-P320`(R60) 实验完成待授权 |
| 本轮交付（第五轮） | **T-P305 备份恢复实证**（隔离库真删真还原，CHECKSUM 一致）；**R60 隔离实验**（权限阶梯实测、LOCK/改密/REVOKE/DROP/RENAME 行为矩阵、B/C 重新对比）；**T-P315 收尾**（附件 + NFF 姓名）；新增备份/恢复/实验 4 个工具 |
| 仍未完成 | **`T-P320`(R60) 待授权整改**（方案已按实测修订）；`T-P316`(R49)/`T-P317`(R50)/`T-P319`(R57) 决策完成待实施；`T-P307`/`T-P308` 未开始；`T-P314` 清理未授权 |
| 技术栈 | Spring Boot 4.1.2 + Java 17（JDK21 编译）+ MyBatis-Plus 3.5.18；Flyway 12.4.0；Spring Security 7.1.2；前端 Vue 3.5.44 + TS 5.9.3 + Vite 7.3.7 + Pinia 3.0.4 + Router 4.6.4（`ADR-0057`） |
| 后端工程 | `backend/`；端口 8081，context-path `/api`；**37/38 契约端点已实现**（唯一未实现：`POST /api/mini/auth/login`，属 `T-P701`） |
| 前端工程 | `frontend/`；端口 5174；17 UI + 6 业务组件（`AttachmentPanel`/`DeliverDialog`/`NffCloseDialog`/`ReportSummary` 等）；首屏 gzip ≈60KB |
| 契约版本【已核实】 | **`v2.3`**（`docs/api/api-spec.md`；LF 归一化 `sha1=9e4c98cd…`，645 行）；`endpoints-order d8bc2eef…`（362）/ `endpoints-qc-report 6144b0bf…`（283）/ `endpoints-quote-part 55c68124…`（323，未变） |
| RBAC 数据基线【已核实】 | `sys_role` 7 / `sys_menu` 37（5 目录 + 32 权限行）/ `sys_role_menu` 111 / `sys_user` **5**（本轮仅置备口令，未建号） |
| 数据库基线【已核实】 | 24 业务表 + `flyway_schema_history` = 25 表 / 7 触发器 / 65 `CHECK` / `flyway` 10 行（`success=1`）；**两轮均零迁移**（`db/` 未改） |
| 演示数据【已核实】 | `wxxm_test` **627 单**（616 为 `E2E 客户 *`）+ **238 附件**；种子单 **11 张**。**本轮 E2E 真实复跑新增 +35 单 / +19 附件**，全部在清理脚本 `E2E 客户 %` 范围内；`T-P314` **仍未执行删除**，旧清单需重跑 |
| 分支 / 提交 | `feat/p3-frontend-experience`（从 `9423d41` 切出）；**远端最后同步点仍 = `1c1194c`**（`ls-remote` 核实）；此后提交**仅在本地**。未推送数量用 `git rev-list --count origin/<branch>..HEAD` 现算 |

> **P2 冻结声明（2026-10-30，仍然有效）**
> - **代码冻结点**：`9423db6`，已通过最终独立 QA 定点确认（`docs/review/06-t-p215-final-confirmation.md`）。
> - 该点之后**不得**改 `db/`、`scripts/` 与 P2 业务测试；`backend/` 若要改必须记录“冻结后变更”并重跑门禁。
> - **P3 已发生两次后端变更**：① 附件端点 + 详情只读补口（`ADR-0061`）；② 畸形 multipart 映射（`MultipartException → 400`）。
>   两次均已重跑门禁（140 单测 / 238 集成）；**状态机、白名单、业务码、幂等 scope、历史迁移一字未改**（`git diff 9423db6..HEAD -- db/` 为空）。
> - 冻结表示 **P2 业务闭环基线固定**，**不代表**整个项目完成或已上线。

## 2. 环境矩阵【已核实·2026-11-02】

| 工具 | 实测 | 判定 |
|---|---|---|
| Git / Maven / JDK21 | 2.55.0 / 3.8.8 / Temurin 21.0.12.1 | ✅ |
| MySQL | 8.0.44 @ 127.0.0.1:3306；`CHECK` 强制；**客户端需 `--default-character-set=utf8mb4`** 才能匹配中文 | ✅/⚠️ |
| Node / pnpm | v24.21.0 / 11.28.5 | ✅ |
| 浏览器 | Edge（Chromium）+ playwright-core 1.64.1 | ✅ |
| Lighthouse | 13.6.0，`--chrome-flags="--headless=new --no-sandbox"` 可用 | ✅ |
| 默认 shell `java` | 1.8.0_504（PATH 仍是 JDK 8） | ⚠️ 必须显式 `JAVA_HOME` |
| 宿主环境变量 | `SERVER__PORT=52739` 会覆盖 `server.port` | ⚠️ 启动须显式 `--server.port=8081` |
| 读屏 | **NVDA 未安装、无安装包、无外网**；讲述人可启动但**语音不可捕获**（无日志、TTS ETW 仅轨迹头、无回环录音） | ❌ `T-P313` |
| 批量删除 | 无沙箱 `rm` 批量删除（`safe-delete` 拦截 >50 文件）；Playwright 产物需每次换 `--output` 目录 | ⚠️ |

### 2.1 本地运行基线（改则三处同改）

| 项 | 值 |
|---|---|
| 应用库（目标） | `wxxm` @ 127.0.0.1:3306（**0 表**，未触碰） |
| 本地开发/测试库 | `wxxm_test`（`ADR-0050`）；`lims` 未写入 |
| 迁移 | `bash db/scripts/migrate.sh`（`WXXM_MIGRATOR_PASSWORD`；root 硬拒绝） |
| 后端启动 | `java -jar target/*.jar --spring.profiles.active=dev --server.port=8081`（需 `DB_PASSWORD`+`WXXM_JWT_SECRET`+`WXXM_DEV_*`） |
| 前端启动 | 开发 `pnpm run dev`；**生产式预览** `pnpm run build && pnpm run preview`（Lighthouse / 性能 / E2E 用它） |
| 附件存储 | `wxxm.attachment.root`，默认 `_data/attachments`（gitignored；不可写则启动失败） |
| E2E 数据清理 | `bash tools/cleanup-e2e-data.sh`（默认 dry-run）→ 确认后 `WXXM_CONFIRM_CLEANUP=yes … --apply` |
| 凭据 | 只在环境变量或 gitignored `_logs/`；仓库 grep 零命中 |

## 3. 测试基线（只写真实跑过的）

| 门禁 | 命令 | 结果 | 证据 |
|---|---|---|---|
| **后端单测** | `cd backend && mvn -o -B test` | ✅ **144/144**（`T-P315` +4） | `docs/test/2026-11-02-p35-t315-actor-display.md §6.3` |
| **后端集成（真库）** | `mvn -o -B -Pit test` | ✅ **238/238**（独立 QA 复跑一致） | 同上 |
| 附件定向 | `-Dtest=AttachmentIT` | ✅ 10/10 | 同上 |
| NFF 定向（集成） | `-Dtest=NffCloseIT` | ✅ 15/15 | QA 复跑记录 |
| **前端类型检查 / Lint** | `vue-tsc --noEmit` / `eslint .` | ✅ 0 / 0 | — |
| **前端单测** | `vitest run --reporter=json` | ✅ **42/42**（`T-P315` +7） | `docs/test/e2e/unit-frontend.json` |
| **浏览器 E2E** | `A11Y_STRICT=1 playwright test`（生产预览） | ✅ **73/73 本轮真实复跑**（0 failed / 0 flaky / 0 skip） | `docs/test/e2e/r16-e2e.json` |
| 附件安全审计 | `e2e/security-attachments.spec.ts` | ✅ 9 组 / **30 项** | `docs/test/security/attachment-audit.json` |
| 总览数据核对 | `e2e/dashboard-data.spec.ts` | ✅ 4/4 | 同上 |
| axe 严格模式 | 12 用例 / 18 次扫描 | ✅ **0 violations** | `docs/test/a11y/axe-violations.json` |
| 可访问性树 | `e2e/a11y-tree.spec.ts` | ✅ 8/8 + 11 份快照 | `docs/test/a11y/ax-tree/` |
| 键盘与焦点 | `e2e/keyboard.spec.ts` | ✅ 9/9 | E2E JSON |
| CLS | `e2e/perf.spec.ts`（生产构建） | ✅ 三页 **各 3 次全 0**（产物 9 条；此前"各 4 次"系文档误记，已订正） | `docs/test/perf/perf-samples.json` |
| Lighthouse | `lighthouse /login --preset=desktop` ×3 | ✅ **100/100/100**（仅匿名页） | `docs/test/perf/lh-run-1..3` |
| 视觉截图 | `node scripts/screenshots.mjs` | ✅ **27 张**，无 console 错误 | `docs/test/screenshots/` |
| 独立 QA | `git worktree` @ **`94b3819`** 只读复核 | ⚠️ **有条件通过**（P0=0；1×P1 已关闭、1×P1 待授权；新增 P2×2、P3×1） | `docs/review/08-t-p303-final-qa-94b3819.md` |
| NUL→400（真 HTTP） | 起 8081 + admin 登录 + 手构 `\x00` 文件名 | ✅ **400 + 零落库**（附件 219→219） | 本轮 journal §验证 |

## 4. 本轮关键修订（第三轮）

| # | 修订 | 结果 |
|---|---|---|
| 1 | **T-P313 环境判定** | NVDA 三重阻断（未装/无包/网络全断）；**0 场景完成，不造假证**；产出 11 场景执行包 |
| 2 | 最终独立 QA 固定到 `94b3819` | 新建 worktree；**140/140**；P0=0；原 P1-1 关闭 |
| 3 | **NUL→400 真 HTTP 复现** | `400 {"code":400,...}` + 服务端 WARN；**零落库**（219→219） |
| 4 | 性能采样口径订正 | 产物实为 **3 页×3 次**；"各 4 次"为文档误记，已改 |
| 5 | T-P314 只读审计 | 清单 581/210/9/11 + SHA256；**0 外键**；`quote_item` 303 孤儿（R58） |
| 6 | 发现种子附件缺文件 | 3 个 key 无磁盘文件 → 演示 404（R59，既存） |

## 5. 进行中（文件所有权声明）

| 任务 | Owner | 占用文件 | 说明 |
|---|---|---|---|
| `T-P313` / `T-P314` / `T-P303` / `T-P312` | 主理人 Agent | `frontend/e2e/**`、`docs/test/**`、`docs/review/**`、`tools/cleanup-e2e-data.sh` | 下一轮若需改 `backend/**` 须先声明所有权；QA worktree `D:/wxxm-qa-p3final` 只读保留 |

## 6. 未决与风险

| ID | 风险 | 影响 | 处置 |
|---|---|---|---|
| **R53** | 真人读屏未实测（**0/11 场景**） | `T-P303`/`T-P312` 无法收口 | 转 `T-P313`：需装有 NVDA 的机器；第三轮已穷尽 7 条获取路径（含镜像与绕代理），全阻断；11 场景执行包见 `docs/test/2026-11-02-p3-round3.md §2.4` |
| **R56** | E2E 残留占演示库 581/592 | 演示时会看到大量 `E2E 客户` 单 | `tools/cleanup-e2e-data.sh`（dry-run 默认、双闸门、单事务）；**删除待授权** → `T-P314` |
| **R58** | 清理脚本漏删 `quote_item`（**303 条**将成孤儿） | 清理后库不"干净"；加外键/统计会踩坑 | 先补 SQL（插在删 `quote_version` 之前）再执行；见 `T-P314-AUDIT.md P1-1` |
| **R59** | **3 个种子附件磁盘文件缺失**（`demo/8800007.png`、`demo/8800010.jpg`、`p2demo/sign/143215`） | 演示时点附件下载 **404** | 既存缺陷（非清理引入）；补文件或改由脚本生成，归 `T-P309` |
| **R57** | `attachment.biz_id` 为多态外键（可指 order 或 revision，两表 id 同域） | 将来 id 重叠会误判归属 | 第三轮实测：`biz_type=1` 中 **27 挂 order / 144 挂 revision / 6 暂存 / 0 孤儿**，撞号 0；P3.5 加 `owner_type` 或复合校验 |
| **R42** | 审计主体为 `STAFF:{id}` | **范围比原登记更大**：令牌 claims 无 `username`，`created_by/uploaded_by/approver/operator` 全部如此 | 本轮只做展示层可读化（`actorLabel`）；写入语义与历史回填归 P3.5 |
| **R49** | 附件无病毒扫描；去重仅在服务层 | 恶意文件可被存储（下载侧已用 `nosniff`+`sandbox`+`attachment` 兜底） | 需引擎/沙箱；`ADR-0061` 明确“未做”，不得宣称“已安全上传” |
| **R50** | 附件为本地盘存储 | 多实例不共享 | 上多实例前换对象存储（键规则可复用，另立 ADR） |
| **R51** | 崩溃窗口可能留孤儿文件 | 磁盘占用增长 | 对账脚本（只报告）归 P3；定时清理归 P3.5 |
| ~~R54~~ | **已关闭**：`NFF_CLOSE` 浏览器 E2E 9 条 | — | 报告 §2 |
| ~~R48~~ | **已关闭**：列表页 CLS 0.0419 → 三页全 0 | — | 报告 §6 |
| **R46** | 总览仍是 8 次逐态 COUNT（生产共 33 请求） | 数据量增长后变慢 | 聚合端点归 `T-P208` 后续 |
| **R47'** | 折扣场景 UI 未开放 | 开放前须重验金额预览 | 未变 |
| **R41** | `T-P211` 契约 §8 ⑤ 与 §6 ③ 表述矛盾 | 契约表述待修 | 只改表述，不改端点 |
| ~~R16~~ | **已关闭**（2026-11-02 `T-P304`）：应用改用 `wxxm_app`，仅 `SELECT/INSERT/UPDATE/DELETE ON wxxm_test.*` | — | 越权 9/9 拒；`ADR-0064`；`docs/test/2026-11-02-p35-r16-account.md` |
| ~~R60~~ | **已关闭**（2026-11-03 `T-P320`）：7 个守卫触发器 DEFINER 改为 `wxxm_migrator`，最小权限 6 条表级 | — | 14/14 + E2E 73/73；`docs/test/2026-11-03-t320-formal.md` |
| **R62** | `order_status_log.operator` 存在**两种历史格式**：`STAFF:{id}`（2414+278+169 条）与裸 `username`（`tech01` 20、`cs01` 19、`qc01` 2、`manager` 1） | 裸 username 无法关联员工资料，只能原样显示 | **不回填**（回填等于改写历史审计事实）；前端已两种都能显示 |
| **R63** | 无障碍扫描结果**依赖所选样本状态**：`a11y.spec` 取"列表第一单"，只有该单已取消才走到 `opacity` 分支 | "某次全绿"≠"所有状态合规"；本轮因此才发现 1.86:1 对比度缺陷 | 已修（只淡化 marker）；后续应固定覆盖关键状态而非随机首单 |
| **R64** | `write-aftersales.spec` 全量跑偶发 `售后` tab 超时（单跑 4/4 通过） | 串行执行下的时序/数据累积 flaky，**非功能缺陷** | 已核对 tab 为静态渲染；后续可加显式等待或固定样本 |
| **R65** | **备份恢复会把触发器 `DEFINER` 原样带回**：从整改前 `db.sql` 恢复到新库，7 个仍是 `root@localhost` | R60 整改后若从旧备份恢复，整改会被**静默撤销** | 恢复后必须校验 DEFINER（已写入 `docs/test/2026-11-02-p35-t305-backup-restore.md §5`） |
| **R66** | 迁移链 V1–V9 **无 `ALTER` 语句**（仅 CREATE TABLE/TRIGGER/临时表），全部落在 migrator 8 项权限内；但**未来 V10+ 若需 `ALTER`** 会 `1142` | 部署流程若默认"8 项够用"会在新迁移上失败 | 实测已确认：`ALTER` 必须走"临时扩权→迁移→收回"，写入 T-P320 生命周期 |
| ~~R67~~ | **已修复**（2026-11-03）：`table-rows.tsv` 的 CRLF 污染与"空文件相等"假验证；新增 `tools/lib/table-rows.sh` 结构断言 + 11 条回归用例 | 历史备份的 `table-rows.tsv` 仍不可信（修复前产物） | 新备份起有效；`docs/test/2026-11-03-r67-t308-t307.md` |
| **R61** | 应用口令变量由 `DB_PASSWORD` 改为 `WXXM_DB_PASSWORD`，旧环境变量**故意失效** | 只配旧变量的环境启动会失败 | 已在 `_logs/env-local.sh` 与 R16 报告写明；失败信息可诊断（`SchemaReadinessChecker`） |
| R30/R31 | `sameRelease` 口径；1205/1213 未压测 | 极端下 409 | `T-P306`（P3.5） |
| R36 | 演示数据与 `-Pit` 共享 `wxxm_test` | 并发跑会污染 | 互斥执行；未变 |

## 7. 交付物索引

| 类别 | 文件 |
|---|---|
| **后端** | `backend/`（附件：`service/attachment/**`、`controller/AttachmentController`、`vo/AttachmentVO`；异常映射：`common/handler/GlobalExceptionHandler`） |
| **契约** | `docs/api/api-spec.md`（`v2.3`）+ 三分册；`docs/api/README.md`（哈希 `9e4c98cd…`） |
| **前端** | `frontend/src/**`（`AttachmentPanel`/`DeliverDialog`/`NffCloseDialog`/`ReportSummary`、`DashboardView`） |
| **测试** | **`docs/test/2026-11-02-p3-round3.md`**、`2026-11-02-p35-r16-account.md`、`2026-11-02-p3-round2.md`、`docs/test/e2e/{r16-e2e,p3-round2,unit-frontend}.json`、`docs/test/a11y/ax-tree/`、`docs/test/cleanup/` |
| **设计决策** | `docs/design/26-audit-identity.md`（R42）、`docs/design/27-attachment-scan-and-storage.md`（R49/R50） |
| **工具** | `tools/provision-app.sh`（账号置备 + 反向断言）、`tools/verify-attachments.sh`（只读对账）、`tools/cleanup-e2e-data.sh`（未授权执行） |
| **清理审计** | `docs/test/cleanup/T-P314-AUDIT.md` + 6 份 TSV + `t-p314-disk-files.txt` + `SHA256SUMS.txt` |
| **QA** | `docs/review/08-t-p303-final-qa-94b3819.md`（本轮）、`07-…-r2.md`（上轮，固定 `dd073c7`） |
| 治理 | `DECISIONS.md`（`ADR-0061`/`ADR-0062`）、`TODO.md`、`HANDOFF.md`、`docs/journal/2026-11-02-lead-p3-round3.md`、**`tools/cleanup-e2e-data.sh`** |
