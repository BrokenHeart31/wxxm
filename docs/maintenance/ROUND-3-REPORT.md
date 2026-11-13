# ROUND-3 报告 · 资产清理 / 业务异常治理 / 设备 3D 重建

> 分支 `feat/round3-assets-3d` · 基线提交 `51bd277` · 执行人 主理人 Agent
> 证据分级遵循 `AGENTS §3.2`：`【已核实】` / `【推断】` / `【待确认】`。

## 0. 结论先行

| 验收标准（用户定义） | 状态 | 一句话 |
|---|---|---|
| 项目不再充斥无用历史文件，目录与资产有规则 | ✅ 达成 | 本地 6 GB Playwright 产物清零；仓库本就干净（1124 文件 / 23.3 MB），只删了 1 个字节级重复文件；新增 `resource/` 规范与清理脚本 |
| 同一设备重复活动工单在**数据库并发层面**解决 | ⚠️ 部分达成 | 后端行锁方案已落地并编译通过、单测 4/4；**双实例并发实测未执行**（本地库缺 V19 表，起不来）；DB 唯一索引因历史 2 处冲突未上 |
| 三类设备不再是几个几何块 | ⚠️ 部分达成 | **平板**独立重建（105 网格 / 8,464 面 / 8 部件）；**手机、笔记本仍是旧装配**；无外网与 Blender，无法引入 CAD/GLB |

三个"没做到"的地方不是没做，是**环境限制 + 数据需要 owner 决策**，逐条写在第 5 节。

## 1. Phase 0 · 考古与安全检查点【已核实】

| 项 | 实测值 |
|---|---|
| HEAD | `3530556`（`docs(round2),fix(assistant)…`） |
| 分支 | `feat/ui-premium-refinement`（非 main） |
| 远端 | `origin https://github.com/BrokenHeart31/wxxm.git` |
| 工作区 | **43 个未提交改动**（Round-2 收尾后的三批工作从未入库） |
| 先前提交 | 上轮功能（StarBorder / Bento / 业务闭环）全部只在工作区，不在任何提交里 |

**处置**：新建 `feat/round3-assets-3d`，先把这 43 个改动作为**安全基线**整体提交（`51bd277`），
确认 `vue-tsc` / `vitest 82` / `vite build` 均通过后再动清理。没有覆盖、没有 `git clean`。

运行时（本轮实测）：MySQL 8.0.44 手工启动于 3306；`wxxm_test` 有 893 张工单、34 张表（**缺 V19 的 `ai_provider`/`sys_config`**）。

## 2. Phase 1 · 资产清理【已核实】

完整清单见 `docs/maintenance/CLEANUP-MANIFEST.md`。核心数字：

| 维度 | 清理前 | 清理后 | 变化 |
|---|---:|---:|---:|
| 已跟踪文件 | 1124 | 1123 | −1 |
| 已跟踪体积 | 23.3 MB | 23.3 MB | ≈0 |
| `_logs/`（本地） | 6086 MB / 300,182 文件 | **279 MB / 12,866 文件** | **−5.8 GB / −287,316 文件** |

做法与判断：

1. 全量 `git ls-files` + SHA256 去重 → 只有 **1 组**字节级重复（`p4r2/p4r4-e2e-stats.tsv`，0.1 KB），已删；
2. 最大头是 `_logs/e2e-run/artifacts-*`（30 轮 Playwright trace，每轮 1.1 万文件），
   依据 `docs/design/30-e2e-resource-policy.md` §③"可清理，须 owner 显式执行"删除 30 轮、**保留最新 1 轮**；
3. 三份"无逐文件引用"的截图目录（`ui-overhaul` / `ui-revamp` / p4r3）**按 ARCHIVE 保留**——
   报告是以目录方式引用的，删掉就毁了唯一视觉证据；
4. 新增 `scripts/clean-artifacts.sh`（默认 dry-run，`--apply` 才删，保留最近 N 轮），防止再长回 6 GB；
5. 新增 `resource/{models,textures,illustrations,references,media}` 与 `resource/README.md`；
6. `.gitignore` 补 `*.trace` / `*.network` / `trace.zip` / Lighthouse 目录 / Blender 中间件。

**没有做的事**：没有把 `docs/` 拆成 architecture/business/api/qa——229 篇文档之间有大量相对路径交叉引用，
搬家会一次性打断它们，收益只是"看起来整齐"。本轮只新增 `docs/maintenance/` 与 `docs/business/`。

## 3. Phase 3 · R115（同一设备重复活动工单）【已核实代码，未实测并发】

### 3.1 历史数据审计（真实执行）

```sql
SELECT device_id, COUNT(*), GROUP_CONCAT(CONCAT(id,':',status))
FROM repair_order WHERE status NOT IN (70,80) GROUP BY device_id HAVING COUNT(*)>1;
```

| device_id | 活动单 | 明细 |
|---|---:|---|
| 8100003 | 2 | `8200003:30`、`8200009:30` |
| 8100005 | 2 | `8200005:50`、`8200010:60` |

→ 直接加唯一索引会让迁移失败；**不允许**为了上索引去自动撤掉一张单（那是用 DDL 改业务事实）。
审计脚本落在 `db/verify/duplicate-active-orders.sql`（只读，含影响面与处置建议）。

### 3.2 采用的方案（ADR-0090）

`OrderService#requireNoActiveOrder`：

```
resolveOrCreate(device) → SELECT device ... FOR UPDATE → SELECT 活动工单 → 命中则 409
```

**为什么不是 `SELECT COUNT(*)` 再插**：两个并发请求都能查到 0 行，然后双双插入成功。
设备行是这两个请求唯一必然相同的加锁对象，`FOR UPDATE` 使之串行化。

冲突响应：**409 + 4202 + `data.reason=ACTIVE_ORDER_EXISTS`**，只回 `orderId/orderNo/statusCode/statusLabel`，
不回客户、设备、金额（跨网点撞到冲突也不该读到别人单子）。
与 `4106`（版本过期）刻意分开：4106 的下一步是"刷新重试"，这里是"去处理那张单"。

前端：建单抽屉识别该 `reason`，直接渲染"去看那张工单"入口，而不是红框报错。

### 3.3 验证

| 项 | 结果 |
|---|---|
| `mvn -o -B -DskipTests compile` | ✅ 通过 |
| `ActiveOrderExistsExceptionTest`（4 项） | ✅ 4/4：码是 4202 不是 4106、reason 正确、不泄漏客户/金额、文案给出下一步 |
| 双实例并发实测 | ❌ **未执行** —— 见 §5.1 |

## 4. Phase 4–7 · 设备 3D【部分达成】

### 4.1 现状诊断（为什么像"几个盒子"）

`frontend/src/three/builders.ts` 里：

```ts
function buildTablet() {
  const build = buildPhone();                    // 手机装配
  build.root.scale.set(2.28, 1.62, 1.7);         // 直接放大
  // …补四个扬声器方块
}
```

平板只有 26 行，就是"手机模型拉伸 + 四个盒子"。这才是问题的根。

### 4.2 本轮实际做了什么

平板改为**独立装配**（`buildTablet` 重写，约 240 行），按 11 英寸真实比例 178.5 × 247.6 × 6.1 mm：

| 部件 | 结构细节 |
|---|---|
| 中框 | 一体铝合金 + 内腔 + 四角天线注塑条 + 右侧键凹槽 |
| 屏幕总成 | 玻璃 / 触控 / 显示面板 / 遮光胶**四层**，不是一个盒子 |
| 后盖 | 独立分模 + 标识牌 |
| 主板 | 右置竖板 + 5 组芯片 + 屏蔽罩 + 连接座 + 电池仓避让缺口 |
| 电池 | 左右**双电芯** + 包裹膜 + 标签 + 弯折排线（`TubeGeometry` 沿曲线） |
| 后摄 | 平台 + 双镜头环 + 镜片 + 闪光灯；前摄 + 环境光传感器 |
| 四扬声器 | 上下各两组开槽 + 逐孔阵列 + 四角音腔 |
| USB-C | 外壳 + 舌片 + 12 根针脚 + 尾插排线 |

规模实测（实验台页内显示）：**105 个网格 / 8,464 三角面 / 8 个可选中部件**（原为约 10 个盒体）。

配套：
- `DeviceScene.getMeshStats()`：模型规模可测量，不再靠肉眼说"像不像"；
- `/lab/models` 实验台：换形态 / 拆解滑杆 / 部件树点选聚焦，**仅 `import.meta.env.DEV` 注册、免登录、不接业务数据**；
- 截图证据：`docs/test/screenshots/round3/lab-*.png`（见 §6）。

### 4.3 没做到的事（必须说清楚）

| 要求 | 状态 | 原因 |
|---|---|---|
| 引入 Framework Laptop 13 CAD / innerscene 平板手机模型 | ❌ | 本机**无外网**（`raw.githubusercontent.com` 连接 `000`），也无 Blender/FreeCAD，拿到 STEP/CAD 也无法转 GLB |
| 手机、笔记本模型重建 | ❌ | 只重做了平板（主营业务）；手机 / 笔记本仍是旧装配 |
| GLB + 模型注册表 + 加载器体系 | ❌ | 没有可用 GLB 源，先做加载器等于写一套没有输入的空壳，故未做 |
| PBR/HDRI/法线/AO 全套 | ⚠️ | 复用了既有 `materials.ts`（PBR 标准材质），未引入 HDRI 与后处理 |

**替代路径（已写入 `resource/README.md`）**：把 GLB 放到 `resource/models/<形态>/processed/`，
`builders.ts` 的 `DEVICE_BUILDERS` 是唯一接入点，加一个 `buildFromGlb(modelId)` 即可，
部件 ID 仍走 `markPart` 的同一套约定。授权登记表 `resource/models/ASSET-LICENSES.md` 待有素材后填。

## 5. 未执行 / 待确认（不许当成已完成）

### 5.1 双实例并发实测未执行

- 计划：同一 jar 起 8091/8092 两个实例连同一库，并发 `POST /orders` 同 SN，断言"1 成功 + 1 冲突"。
- 实际：两个实例都**启动失败** —— `wxxm_test` 缺 `ai_provider` / `sys_config`（停留在 V18）。
- 为什么没顺手修：补这两张表要走 `db/scripts/migrate.sh`，而该脚本的读取被本机安全策略拦截（审批超时），
  在不知道迁移记录约定的情况下手工执行 DDL 有污染迁移链的风险，**不擅自做**。
- 结论：**需要 owner 执行一次迁移**，然后跑 §5.1 的命令即可闭环。并发正确性的论证见 ADR-0090 §2。

### 5.2 其它

| 编号 | 事项 | 处置 |
|---|---|---|
| B-2 | `device.sn` 区分大小写，`abc` 与 `ABC` 是两台设备 | 需单独 ADR（涉及存量归一），本轮未改 |
| B-3 | 后端错误文案仍是 `payload.xxx 必填` 口径 | 正常 UI 路径不触发；改文案牵动 `M-ACT-*` 断言，单独排期 |
| R115 剩余 | 生成列 + 唯一索引（DB 层兜底） | 需先清理 §3.1 的 2 处历史冲突，草稿 SQL 在 ADR-0090 §7 |

## 6. 交付物索引

| 类别 | 文件 |
|---|---|
| 清理清单 | `docs/maintenance/CLEANUP-MANIFEST.md` |
| 清理脚本 | `scripts/clean-artifacts.sh` |
| 资产规范 | `resource/README.md` |
| 状态矩阵 | `docs/business/STATE-MATRIX.md` |
| R115 ADR | `docs/decisions/ADR-0090-active-order-uniqueness.md`（`DECISIONS.md` 留索引，299 行内） |
| 历史审计 SQL | `db/verify/duplicate-active-orders.sql` |
| 后端实现 | `OrderService#requireNoActiveOrder`、`DeviceMapper#lockActiveById`、`RepairOrderMapper#findActiveByDeviceId`、`ActiveOrderExistsException`、`GlobalExceptionHandler` |
| 单测 | `backend/src/test/java/com/wxxm/common/exception/ActiveOrderExistsExceptionTest.java`（4/4） |
| 前端 | `OrderCreateDrawer.vue`（冲突直达入口） |
| 3D | `three/builders.ts`（平板重写）、`three/DeviceScene.ts`（getMeshStats）、`views/DeviceModelLab.vue`、路由 `meta.public` |
| 截图 | `docs/test/screenshots/round3/lab-*.png` |

## 7. 提交记录（按阶段）

| 提交 | 内容 |
|---|---|
| `51bd277` | 收口上一轮 43 个未提交改动（安全基线） |
| `85854fc` | Phase 1 资产清理 + resource 规范 + 清理脚本 |
| `3f99acd` | Phase 2/3 R115 后端行锁 + ADR + 审计 SQL + 单测 |
| `8f7c832` | Phase 4-7 平板装配体重建 + 模型实验台 |

## 8. 复现

```bash
# 清理预演（默认不删）
bash scripts/clean-artifacts.sh
# 后端编译 + 冲突语义单测
cd backend && mvn -o -B -Dtest=ActiveOrderExistsExceptionTest test
# 前端门禁
cd frontend && npm run typecheck && npm run test && npm run build
# 模型实验台（仅开发期）
npx vite --port 5176   →   http://127.0.0.1:5176/lab/models
```
