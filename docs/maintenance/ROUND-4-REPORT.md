# ROUND-4 报告 · 并发验收 / EGO 多账户桌面端实测 / 设备模型重建

> 分支 `feat/round3-assets-3d`（延续 Round-3）· 执行：主理人 Agent · 日期 2026-11-13 ~ 2026-11-16
> 证据分级遵循 `AGENTS §3.2`：`【已核实】`= 本轮真实命令输出/真实界面操作；`【推断】`；`【待确认】`。
> 原始证据目录：`_logs/r4/`（gitignored）、`docs/qa/round-4/`（入库）。

## 0. 结论先行（最终验收表）

| # | 验收项 | 结论 | 证据 / 说明 |
|---:|---|---|---|
| 1 | 后端编译 | **PASS** | `mvn -o -B -DskipTests package` → BUILD SUCCESS |
| 2 | 后端单元测试 | **PARTIAL** | `Tests run: 366, Failures: 1`：`ClamAvScanProviderTest.shouldReportNotReadyWhenStreamLimitTooSmall`（**既有失败**，与本轮改动无关，见 §5.1） |
| 3 | 后端集成测试 | **PASS** | 干净隔离库 `wxxm_it_r4it`：`Tests run: 365, Failures: 0, Errors: 0, Skipped: 13` → BUILD SUCCESS |
| 4 | 前端类型检查 / ESLint / Vitest / Build | **PASS** | `vue-tsc` 0 错、`eslint` 0 错、Vitest **82/82**、`vite build` 成功 |
| 5 | 数据库迁移链 | **PASS** | 空库→v20（40 表/11 触发器）、V15→v20、V18→v20、重复执行幂等、失败可修复、应用账号 DDL 全被拒（§1） |
| 6 | R118 双实例并发 | **PASS（先修 2 个真实缺陷）** | 90 轮 + 锁等待场景全部符合预期，`ACTIVE_DUP=0`（§2） |
| 7 | 七角色权限 | **PASS（8/9，1 项真实缺陷）** | ①~⑦⑨ 通过；⑧ 退出登录后旧令牌仍可用 → **R123**（§3.4） |
| 8 | EGO 桌面端业务流程 A~G | **PASS** | 七个流程逐条录像 + 截图 + 数据库核对（§3.1）；过程中发现 **R121/R122**，R122 已修 |
| 9 | 桌面端四档分辨率 | **PASS（修复后）** | 修复前 3 档 19px 横向溢出；修复后四档 0px（§3.3） |
| 10 | 笔记本 / 平板 / 手机模型 | **PARTIAL** | 结构重建完成（15/8/11 部件，238/105/86 网格）；**真实 CAD/GLB 获取 BLOCKED**（无外网） |
| 11 | 模型浏览器交互 | **PASS** | 旋转/缩放/选中/拆解 70%/还原/切换形态，录像 `10-model-lab-3d.mp4` |
| 12 | 录像"看得到鼠标光标" | **PARTIAL** | 录像为**页面真实渲染帧**（1~4 fps），ego 的 agent 光标不在合成层 → 画面里没有光标轨迹（`browser-errors.md §2`） |
| 13 | 浏览器控制台 | **PASS** | `/orders`、`/orders/9991262`、`/lab/models` 错误数均为 0（CDP `Runtime/Log` 采集） |

**一句话**：并发与桌面端业务链本轮真正跑通了，但**不是"零缺陷通过"**——过程中修了 3 个真实缺陷
（建单 500、并发双双插入、质检通过不可用 + 横向溢出），发现 3 个未修缺陷（R121/R123/R124），
模型仍是程序化示意件（CAD 获取被网络阻断）。

---

## 1. Phase 0 · 基线（【已核实】）

| 项 | 实测值 |
|---|---|
| 分支 / HEAD | `feat/round3-assets-3d` / `775a129 docs(round3): 交付报告 + 三件套同步` |
| 工作区 | 干净（Round-3 的 5 个提交都在：`51bd277`、`85854fc`、`3f99acd`、`8f7c832`、`775a129`） |
| 远端 | `origin https://github.com/BrokenHeart31/wxxm.git` |
| MySQL | 8.0.44 便携版（`D:\lims-tools\mysql-8.0.44-winx64`），3306 |
| 后端 | Spring Boot 4.1.2 / JDK 21，本轮跑 8081（主）+ 8091/8092（并发） |
| 前端 | Vue 3 + Vite 7.3.7，`5174`（**preview 生产构建**，原因见 §3.5） |
| EGO | ego lite 0.6.3.12（Chromium 156 / Node 24），8 个空间 |

**Round-3 遗留的两处"待确认"本轮已核实并更正**：

1. `wxxm_test` **不是**"停在 V18 且迁移记录与表结构不一致"，而是**停在 V15**（flyway 19 条记录、34 表、7 触发器），
   与 V15 的结构完全一致——只是"没迁到最新"，不是"迁移链坏了"。
2. `device.sn` **不区分大小写**：`uk_device_sn` 的排序规则是 `utf8mb4_0900_ai_ci`，
   `abc` 与 `ABC` 是同一台设备。Round-3 报告里的 B-2 说法不成立。

处置：**没有手工补 DDL**。用官方脚本把 `wxxm_test` 从 V15 迁到 V20（`Successfully applied 6 migrations ... now at version v20`，
`tables=40 triggers=11`，893 张历史工单原样保留）。

## 2. Phase 1 · R118 双实例并发（本轮 P0）

### 2.1 数据库环境：从空库重建，而不是修修补补

| 验证 | 命令/对象 | 结果 |
|---|---|---|
| 空库全量迁移 | `wxxm_it_r4conc`（新建） | `Successfully applied 21 migrations ... now at v20`，40 表 / 11 触发器 |
| 重复执行 | 同一库再跑 | `Schema is up to date. No migration necessary.` |
| V15 历史库升级 | `wxxm_test` 的克隆 `wxxm_it_r4v15`（893 单） | 6 个迁移，v20，数据无损 |
| V18 升级 | `wxxm_it_r4v18`（`-Dflyway.target=18` 后升级） | 38 表 → 40 表，v20 |
| 失败恢复 | 注入 `V21__intentional_failure.sql` | 失败行 `success=0`；重跑被拒（`Detected failed migration to version 21`）；`flyway:repair` 后 `up to date` |
| 应用账号权限 | `provision-app.sh --verify` | CREATE/DROP/ALTER/CREATE USER/GRANT/跨库读/读 `mysql.user`/SHUTDOWN/TRUNCATE **全部被拒** |
| 不污染 | `lims` / `wxxm` / `wxxm_test` | 迁移前后表数：`lims 28→28`、`wxxm 0→0`；`wxxm_test` 只做正式升级（34→40） |

迁移账号全程 `ACCOUNT LOCK`，用完即锁回；`wxxm_migrator` 只持有 8 项 schema 级权限。

### 2.2 两个真实缺陷（修完才可能通过）

**缺陷 1：建单接口 500 —— SQL 文本块吞掉空格（R118-a）**

```
java.sql.SQLSyntaxErrorException: ... near 'SELECTid, order_no, customer_id, ...'
```

`findActiveByDeviceId` 用 `"""SELECT """ + COLUMNS` 拼接，Java 文本块会去掉行尾空格 →
`SELECT` 与列名粘成 `SELECTid`。Round-3 只有 mock 单测，这条 SQL **从未在真实请求里执行过**。
修复：改成普通字符串拼接。

**缺陷 2：行锁生效但两张单都落库（R118-b，最关键）**

修完 1 之后，30 轮实测**两个请求全部 200，库里两张活动单**。根因是隔离级别：

1. `create()` 的第一条一致性读（查设备）打开快照；
2. `SELECT ... FOR UPDATE` 是当前读，**不刷新快照**；
3. 随后的活动工单查询仍用旧快照 → 看不到对方刚提交的单；
4. 双双通过断言。

修复：`@Transactional(isolation = Isolation.READ_COMMITTED)`（互斥仍由设备行锁提供）。
完整论证见 `docs/decisions/ADR-0090-active-order-uniqueness.md §9`。

### 2.3 修复后的实测（90 轮 + 1 次锁等待）

两个**独立 JVM**：8091 / 8092，各自独立端口、独立附件目录、独立日志；共用隔离库 `wxxm_it_r4conc`。
请求由 Node 驱动在**同一事件循环 tick** 内发出（实测发送偏差中位数 0.28ms、最大 1.2ms）。

| 场景 | 轮次 | 通过 | 结果分布 | 备注 |
|---|---:|---:|---|---|
| s1 同设备并发建单（设备已存在） | 30 | 30 | `200/0` ×30、`409/4202 ACTIVE_ORDER_EXISTS` ×30 | 每轮一成一败 |
| s1b 同 SN 并发建档+建单（设备不存在） | 10 | 10 | 同上 | 覆盖 `uk_device_sn` 冲突路径 |
| s2 外部会话持锁 6s | 1 | 1 | 阻塞 **4670ms** 后 200 | 真等锁 |
| s3 A 事务回滚 → B 建单 | 20 | 20 | A=403 ×12 / A=409 ×8，B=200 ×20 | 12 轮走真回滚，8 轮退化为冲突，均无重复单 |
| s4 不同设备并发 | 10 | 10 | `200/0` ×20 | 无排队（p50 29ms） |
| s5 旧单已交付(70) → 再送修 | 5 | 5 | 一成一败 | 终态不阻断再送修 |
| s6 旧单已取消(80) → 再送修 | 5 | 5 | 一成一败 | 同上 |
| s7 两网点同时建同一设备 | 10 | 10 | 一成一败 | cs01@MAIN vs cs02@BR2 |

耗时（ms，两实例合计样本）：s1 `min 21 / p50 36.8 / max 143.9`；s4 `19.5 / 29.4 / 50.5`；
s7 `16.1 / 25.1 / 56.3`。

**数据库终态（【已核实】）**

```sql
SELECT COUNT(*) FROM (SELECT device_id FROM repair_order
  WHERE status NOT IN (70,80) GROUP BY device_id HAVING COUNT(*)>1) t;
-- 0
```

**SQL 锁等待证据（`sys.innodb_lock_waits` 采样，`_logs/r4/lock-waits-*.txt`）**

```
14:29:07 | X,REC_NOT_GAP <- X,REC_NOT_GAP | device.PRIMARY
         | waiting: SELECT ... FROM device WHERE id=? ... FOR UPDATE
         | blocked_by: INSERT INTO repair_order (...)
14:29:20 | waiting: SELECT ... FOR UPDATE | blocked_by: SELECT SLEEP(2.5)   ← 场景 s2
```

即：**后到者确实卡在设备行锁上**，等先到者的建单事务提交后才继续——这正是 ADR-0090 设计的机制，
本轮第一次拿到真实证据。

### 2.4 设备身份是否"统一"

- API 只接受 `device.sn`，不接受 `deviceId`，所以"换一个 deviceId 绕过约束"在本系统**不可能发生**；
- `uk_device_sn` 排序规则 `utf8mb4_0900_ai_ci` → 大小写不敏感，`R4-x` 与 `r4-X` 命中同一行（本轮实测）；
- `sn` 含空白字符 → 400；`sn` 已属其他客户 → 400（`DeviceService.reuseOrConflict`）。

## 3. Phase 2 · EGO 桌面端多账户验收

### 3.1 七个流程（全部真实点击；录像 + 截图 + 数据库核对）

| 流程 | 关键结果 | 数据库 |
|---|---|---|
| A 新建工单（cs01） | 建单成功 → 详情页"已受理"，出现"开始检测" | `9991262 / status=10` |
| B 诊断（tech01） | 3D 拖拽旋转/滚轮缩放/选"屏幕总成"/标记故障部件/上传证据/提交诊断 | `order_fault_part(display)`、诊断版本 #2、`status=30` |
| C 报价（cs01） | 两行报价 → 保存草稿 → 发送 → 记录客户确认 → 开工 | 单 9991263：`quote V1 ¥655.40`、`quote_status=3`；单 9991262：`¥2462.27` |
| D 维修（wh01 预留 + tech01 消耗） | 预留 1 件 → 消耗 → 完成维修 | `SCREEN-001 10→9`、`part_stock_txn` 2 条（预留/消耗）、`status=50` |
| E 质检（qc01） | 第 1 轮屏幕不合格 → 退回维修(→40) → 返修 → 第 2 轮全合格 → 通过(→60) | `qc_check #1 result=2 / #2 result=1` |
| F 交付（fin01 核对 + cs01 交付） | 保修在保、应收 0、实收 0、签收人张伟 | `status=70`、`warranty_end_at=2027-02-13` |
| G 售后（cs01） | 新建售后事件（返修） | `SH20261113000008`，关联原单，原单状态不变 |

细节与截图索引见 `docs/qa/round-4/workflow-results.md`。

### 3.2 过程中发现并修复的前端缺陷

**R122 · "质检通过"按钮必然 400**：`PASS_QC` 需要 `payload.qcCheckId`，但统一动作抽屉没有这个字段，
点下去服务端回 `payload.qcCheckId 必填`，导致 **50→60 在界面上不可达**，整条交付链断在最后一步。
修复（`OrderActionDrawer.vue`）：`PASS_QC`/`QC_RETURN` 从 `order.qcRounds` 取最后一轮补 `qcCheckId`。
修复后重试 → 状态 60，流程 F 才能继续。**注意：这条缺陷是"点出来的"，静态评审看不出来。**

**横向溢出 19px**：1600/1440/1366 三档由 `canvas.star-border__light`（比按钮大 96px）撑出横向滚动条。
修复：`base.css` 对 `html, body` 用 `overflow-x: clip`（不建立滚动容器，不影响 sticky 头部），四档复测 0px。

### 3.3 分辨率

| 1920×1080 | 1600×900 | 1440×900 | 1366×768 |
|---|---|---|---|
| PASS（0px 溢出，抽屉贴合视口） | PASS | PASS | PASS |

截图 `D0/D1-responsive-*.png`。四档下主按钮均可见、抽屉右/下边界贴合视口（1910/1080、1590/900、1430/900、1356/768）。

### 3.4 权限对抗

| 项 | 结果 |
|---|---|
| 技师读系统配置 / 仓管改配置 / 财务下载诊断附件 | 403 / 403 / 403 |
| 技师直达 `/system/users` 与刷新 | 跳 `/403`，刷新仍在 `/403`，无数据泄漏 |
| 跨网点（BR2 经理读 MAIN 工单） | 200 可读，但 `allowedActions=[]`（**读全局、写受限**，现状策略） |
| 清空会话后访问列表 | 跳 `/login?redirect=/orders` |
| 同版本并发 PATCH | 200 + 409（4106 版本过期） |
| **退出登录后旧令牌** | **200，仍可用** → R123 |

明细 `docs/qa/round-4/permission-matrix-results.md`。

### 3.5 录像方法（重要，别把它当"桌面录屏"）

ego 0.6.3.12 把 8 个空间托管在**一个** "Spaces" 面板窗口里，被驱动页面渲染在缩略图表面：
`ffmpeg -f gdigrab` 只能拍到面板，`Page.startScreencast` 只有 ~1 fps。
最终采用**对 Page 真实渲染结果定频抓帧 + ffmpeg 编码**（1~4 fps），帧来自浏览器真实输出、时间轴是真实操作时间。
**局限**：画面里没有鼠标光标轨迹（ego 的 agent 光标不在页面合成层）。
因此"鼠标操作"的证据 = 动作日志（每步一条 `STEP`）+ 元素级截图（焦点/输入值）+ 状态变化，
而不是光标动画。完整能力矩阵见 `docs/qa/round-4/browser-errors.md`。

## 4. Phase 3 · 设备模型（R119）

### 4.1 资源获取：BLOCKED（如实记录）

| 资源 | 结果 |
|---|---|
| `frame.work` / `github.com` / `raw.githubusercontent.com` / `innerscene.com` | 连接超时（curl `000`） |
| `sketchfab.com` | 可达（200），但下载需账号令牌且逐模型授权；按"先登记再入库"纪律**未下载** |
| 本机 Blender / FreeCAD | 未安装 → 即使拿到 STEP 也无法转 GLB |

结论：**没有引入任何第三方模型**；`resource/models/ASSET-LICENSES.md` 记录了尝试清单与原因。

### 4.2 重建结果（程序化装配，按形态独立建模）

| 形态 | 部件 | 网格 | 三角面 | 相比上一轮 |
|---|---:|---:|---:|---|
| 笔记本 14" | 15 | **238** | **25,656** | 原来是 ~10 个盒体；现在：78 键独立键帽、双风扇各 11 叶、双热管+28 片鳍片、4 芯电池+BMS、M.2/双 SO-DIMM、6 个接口、底壳腔体/脚垫/螺柱 |
| 平板 11" | 8 | 105 | 8,464 | Round-3 已建，本轮未动 |
| 手机 6.1" | 11 | **86** | **5,960** | 原来 11 个粗件；现在：四边框+天线断点、四层屏幕、三摄（镜环/镜筒/镜片）+闪光+LiDAR、L 形主板、双电芯+BMS、USB-C 12 针、6 出音孔、线性马达 |

浏览器实测（`G0~G2-final-*.png`、`10-model-lab-3d.mp4`）：旋转、滚轮缩放、点选部件、拆解到 70%、还原到 0%、
切换三种形态均正常；模型在独立路由 `/lab/models`，**不影响工单页**（`LAB_ISOLATED=true`）。

### 4.3 教训（写给自己）

- 第一版笔记本把"厚度"当 Z、又按 Y-up 场景渲染，结果整机是"立着的板"；改成整体绕 X 轴 −90° 后才是笔记本。
- 拆解向量必须与最终朝向一致：第一次用 `[0,10,6]` 把屏幕推到画面外，改成 `[0,0,13]` 才是"向上抬"。
- 相机的取景系数从 `1.62` 收到 `1.18`，否则 14 寸机器只占画面 1/3。

## 5. Phase 4 · 回归

### 5.1 后端

| 项 | 命令 | 结果 |
|---|---|---|
| 编译/打包 | `mvn -o -B -DskipTests package` | BUILD SUCCESS |
| 单元测试 | `mvn -o -B test` | **366 跑，1 失败** |
| 集成测试 | `mvn -o -B -Pit test -Dtest='*IT'`（`WXXM_DB_NAME=wxxm_it_r4it`） | **365 跑，0 失败，0 错误，13 跳过** → BUILD SUCCESS |

**关于那 1 个单元失败**：`ClamAvScanProviderTest.shouldReportNotReadyWhenStreamLimitTooSmall`
断言 `readiness.streamLimitOk()` 非空，实际为 null；单独重跑同样失败。
本轮改动文件（`git status`：`OrderService`、`RepairOrderMapper`、`OrderActionDrawer.vue`、`routes.ts`、
`base.css`、`DeviceScene.ts`、`builders.ts`、`provision-app.sh`）**不涉及附件扫描链路**，
故判定为**既有失败**（环境/假服务器行为），未在本轮修复，列入 R124。

> 第一次跑 IT 时有 2 个 `DataScopeIT` 错误：`Duplicate entry '2' for key 'branch.PRIMARY'`——
> 因为并发测试在同一个库 `wxxm_it_r4conc` 里建过 `BR2(id=2)`。**不是产品缺陷**，
> 换到干净库 `wxxm_it_r4it` 后全绿。这条也说明"并发夹具与集成测试不能共用一个库"。

### 5.2 前端

| 项 | 命令 | 结果 |
|---|---|---|
| 类型检查 | `npx vue-tsc --noEmit` | 0 错 |
| Lint | `npx eslint .` | 0 错 |
| 单元测试 | `npx vitest run` | **82/82**（16 文件） |
| 生产构建 | `npx vite build` | 成功（`builders` chunk 537.98 kB / gzip 140.7 kB） |

### 5.3 数据库

见 §1、§2.1：空库、V15、V18 三条升级路径 + 幂等 + 失败修复 + 权限反向断言，全部通过。

## 6. 未完成 / 缺陷清单（不许当成已完成）

| 编号 | 事项 | 影响 | 处置 |
|---|---|---|---|
| **R121** | **保修评估/裁决没有界面**：`/warranty-evaluations`、`/warranty-decisions` 只有后端接口 | 新单必然卡在"提交诊断"（保修待判定），只能用接口推进 | 本轮以 MGR 会话走契约接口完成（`03-warranty-decide.mjs`），并把"无 UI"写进流程说明；需要产品补一个裁决面板 |
| **R122** | 质检通过按钮缺 `qcCheckId` | 50→60 界面不可达，交付链断 | **已修**（`OrderActionDrawer.vue`），复测通过 |
| **R123** | 退出登录不吊销访问令牌 | 共用电脑上 30 分钟内旧令牌仍可读 | **未修**（涉及认证链路）；建议 bump `auth_version` 或 `jti` 黑名单 |
| **R124** | `ClamAvScanProviderTest` 一个用例失败 | 单测不全绿 | 未修；与扫描探针/假服务器行为有关，需单独排查 |
| **R125** | 客户侧登录不存在 | "客户确认报价"只能客服代录 | 能力边界，已在报告与界面文案标注 |
| **R126** | 真实 CAD/GLB 未引入 | 模型仍是示意件 | 外网恢复后按 `resource/models/README.md §3` 接入 |
| **R127** | 重新构建后旧页面切路由报 `Failed to fetch dynamically imported module` | 用户只能手动刷新；`vite preview` 还把缺失分包回退成 `200 + text/html`，掩盖真实原因 | **已修**（`main.ts` + `vite.config.ts`，见 §6.1），实测自动重载生效 |
| — | 跨网点"读隔离" | 现状读全局、写受限 | 现状记录，是否收紧需产品决策 |

### 6.1 R127 复盘：产物更新后的旧页面自愈

**现象**（交付后由用户实际使用发现）：浏览器控制台报
`Failed to fetch dynamically imported module: http://127.0.0.1:5174/assets/OrdersView-D_vaxclL.js`。

**根因**（三层，缺一不可）：

1. `dist` 在 08:51 被重新构建，`OrdersView` 的 hash 由 `D_vaxclL` 变为 `BHDOy6Ar`（现为 `DhKIjV4-`）；
2. 标签页仍停留在重构前的 `index.html`，路由懒加载按旧清单请求已删除的分包；
3. `vite preview` 的 sirv 以 SPA 模式（`single: true`）运行，**对缺失的 `/assets/*.js` 回退 `index.html`
   并返回 `200 + Content-Type: text/html`**，浏览器把 HTML 当 ES module 解析，于是报"fetch 失败"——
   错误信息指向网络，实际是产物已重建；监控还会把它记成 200 成功。

**修复**：

| 位置 | 动作 |
|---|---|
| `frontend/src/main.ts` | 新增 `reloadOnceForNewBuild()`：`router.onError`（路由懒加载失败）+ `vite:preloadError`（被 `__vitePreload` 包装的 chunk/CSS 失败）双入口，命中即整页重载；`sessionStorage` 记录时刻做 10 秒节流，服务器真缺文件时只失败一次，不死循环 |
| `frontend/vite.config.ts` | 新增 `wxxm:preview-asset-guard`：`/assets/*` 先自查文件存在性，缺失如实 404（`text/plain`），页面导航仍走 SPA 回退 |

**为什么必须两个入口**：Vite 只给**带 CSS 依赖**的 chunk 包 `__vitePreload`；`LoginView` 这类无样式依赖的页面
走原生 `import()`，失败时 `vite:preloadError` 不派发（实测：只注册该监听时页面不重载），必须由 `router.onError` 兜住。

**验证**（ego lite 0.6.3.12，真实浏览器，`Network.setCacheDisabled`）：

| 检查 | 结果 |
|---|---|
| 旧 hash 请求 | 修前 `200 text/html` → 修后 **`404 text/plain`** |
| 当前 hash / 深链接 `/orders` | `200 text/javascript` / `200 text/html` |
| 删掉 `LoginView` 分包后访问 | `performance.navigation.type` 由 `navigate` 变 **`reload`**，节流戳写入 |
| 缺文件时 / 补回后 | 登录表单 `false` / **`true`** |
| 10 秒内重复触发 | 不重载（节流生效，无刷新死循环） |

## 7. 交付物索引

| 类别 | 路径 |
|---|---|
| 本报告 | `docs/maintenance/ROUND-4-REPORT.md` |
| QA 目录 | `docs/qa/round-4/`（`accounts-and-spaces.md`、`workflow-results.md`、`permission-matrix-results.md`、`browser-errors.md`） |
| 截图 | `docs/qa/round-4/screenshots/`（00~G2，共 110+ 张） |
| 录像 | `docs/qa/round-4/videos/`（01a/01b 登录、02~09 流程 A~G、10 模型实验台，共 11 段） |
| 模型说明 | `resource/models/README.md`、`resource/models/ASSET-LICENSES.md` |
| 并发工具 | `tools/concurrency/`（`instance.sh`、`fixtures.sh`、`r4-concurrency.mjs`、`run-all.sh`、`seed-accounts.py`） |
| EGO 脚本 | `tools/qa/round4/`（`lib.mjs`、`00~14-*.mjs`、`record.sh`、`encode.sh`、`focus-window.ps1`） |
| 决策修订 | `docs/decisions/ADR-0090-active-order-uniqueness.md §9` |
| 原始日志 | `_logs/r4/`（`conc-*.jsonl`、`lock-waits-*.txt`、`backend-test.log`、`backend-it2.log`、`fe-*.log`、`permissions*.json`、`responsive.json`） |

## 8. 复现（最短路径）

```bash
# 0) 环境
source _logs/env-local.sh

# 1) 干净库 + 迁移
MYSQL_PWD="$DB_PASSWORD" "$MYSQL_BIN" -uroot -e "CREATE DATABASE wxxm_it_r4it ..."
bash db/scripts/provision-migrator.sh wxxm_it_r4it
DB_NAME=wxxm_it_r4it WXXM_ALLOW_ISOLATED=1 bash db/scripts/migrate.sh

# 2) 双实例并发（90 轮 + 锁等待）
bash tools/concurrency/instance.sh 8091 _logs/r4/instance-a.log &
bash tools/concurrency/instance.sh 8092 _logs/r4/instance-b.log &
python tools/concurrency/seed-accounts.py --base http://127.0.0.1:8091
bash tools/concurrency/run-all.sh

# 3) 桌面端（需先起 8081 + 5174 preview）
ego-browser nodejs < tools/qa/round4/00-login-all.mjs
ego-browser nodejs < tools/qa/round4/01-flow-a-create-order.mjs   # 依次 02~14
```
