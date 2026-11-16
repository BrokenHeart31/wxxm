# 2026-11-16 · 主理人 Agent · Round-4（并发 / 桌面端 / 模型）

## 目标

1. 关闭 R118：两个**独立 JVM** 共库，证明"一机一单"在真实并发下成立；
2. 用 ego lite 做**多空间、多账户、真实点击**的桌面端业务验收（A~G）+ 权限对抗；
3. 重建笔记本与手机模型（R119）；
4. 全量回归 + 可自证的交付报告。

## 做法（按阶段）

### 数据库：先建隔离库，不修旧库

- 查清 `wxxm_test` 的真实状态：**flyway 19 条记录、34 表、7 触发器 = V15**，不是 Round-3 写的 V18，也没有"记录与结构不一致"。
- 新建 `wxxm_it_r4conc` 从空库跑完整链 → 21 个迁移、40 表/11 触发器；再把 `wxxm_test` 的克隆（893 单）从 V15 升到 V20，验证历史库可平滑升级。
- 失败恢复：注入 `V21__intentional_failure.sql`，确认 `success=0` 阻断后续迁移、`flyway:repair` 后可继续。
- 应用账号反向断言：CREATE/DROP/ALTER/GRANT/跨库读/`mysql.user`/SHUTDOWN/TRUNCATE 全被拒。

### 并发：先让它在真实请求下跑起来

- 第一版跑 5 轮：**全部 500**。日志里是 `near 'SELECTid, order_no...'` —— Java 文本块吞掉了 `SELECT ` 的行尾空格。
  这条 SQL 在 Round-3 只有 mock 单测，从没在真实请求里执行过。
- 修好后跑 5 轮：**两个请求都 200、库里两张活动单**。根因不是锁没生效（`sys.innodb_lock_waits` 抓到等待），
  而是 **REPEATABLE READ 下加锁读不刷新快照**：第一个一致性读（查设备）就固定了 read view，
  拿到设备锁之后的活动工单查询仍看旧快照，于是两边都通过断言。
- 改成 `@Transactional(isolation = READ_COMMITTED)` 后 30/30 通过，再补齐 7 个场景共 90 轮。

### 桌面端：把"界面能不能走通"当成验收对象

- 8 个空间 8 个账号（含 BR2 网点两个），JWT `sub`/`jti` 全不同 → 不是复制令牌。
- 流程 A~G 全部真实点击；发现并修掉"质检通过必然 400"（缺 `qcCheckId`），否则交付链根本走不到 70。
- 发现"保修裁决没有界面"（R121），只能由 MGR 会话走契约接口；如实记录而不是假装点过。
- 分辨率四档发现 19px 横向溢出，来源是按钮光效 canvas，`overflow-x: clip` 修掉。

### 模型：先确认拿不到 CAD，再决定程序化

- `frame.work` / `github.com` / `raw.githubusercontent.com` / `innerscene.com` 全部 000；
  `sketchfab.com` 可达但要账号令牌 + 逐模型授权 → 按纪律不下载。
- 于是把笔电与手机按"分层装配"重写：78 个独立键帽、双风扇 11 叶、双热管 + 28 片鳍片、4 芯电池；
  手机三摄镜组、L 形主板、双电芯、USB-C 12 针。

## 判断（为什么这么做）

| 选择 | 理由 | 排除了什么 |
|---|---|---|
| 新建隔离库而不是修 `wxxm_test` | 旧库是"没迁到最新"，不是"链坏了"；先证明链本身没问题 | 手工补 DDL（会掩盖问题、污染迁移链） |
| READ_COMMITTED 而不是给活动工单查询加 `FOR UPDATE` | 互斥已由设备行锁提供；再加一把锁会引入间隙锁与死锁面 | 降级到 SERIALIZABLE（代价过大） |
| 录像用"页面真实帧捕获" | ego 没有录像 API，桌面录屏只能拍到 Spaces 面板 | 用截图拼接假装录像（明确禁止） |
| 模型程序化 | 无 CAD、无 Blender；程序化可射线拾取、部件 ID 稳定 | 下载来源不明的 GLB（授权风险） |
| `overflow-x: clip` 而不是 `hidden` | clip 不建立滚动容器，不影响 sticky 头部 | 给每个按钮加 `overflow:hidden`（会裁掉光效） |

## 踩坑（现象 → 根因 → 处理）

| 现象 | 根因 | 处理 |
|---|---|---|
| 建单 500 `SELECTid` | Java 文本块去掉行尾空格 | 改普通字符串拼接 |
| 并发两张单 | RR 快照 + 当前读不刷新 | 建单事务降为 READ_COMMITTED |
| `fill()` 后登录按钮仍 disabled | 自定义输入组件不响应 programmatic value | 点击 + `keyboard.type` |
| 点头部按钮报 `<header> intercepts` | 粘性头部遮挡 | 先 `scrollTo(0,0)` |
| `text=登录` 命中 4 个元素 | 快照文本模糊匹配 | 改 `role=button[name=...]` / `>> nth=0` |
| Vite dev server 100% CPU 不响应 | 依赖预构建/工作区监听异常（R114 复现） | 改用 `vite preview` 跑生产构建（并在报告写明） |
| 集成测试 2 个 `Duplicate entry '2' for key 'branch.PRIMARY'` | 并发夹具在同一库建过 `BR2(id=2)` | 换干净库 `wxxm_it_r4it` 重跑，全绿 |
| 笔记本渲染成"立着的板" | 场景是 Y-up，而模型按 Z-up 建 | 整体绕 X 轴 −90°，铰链改 −1.83 rad |
| 拆解后屏幕飞出画面 | explode 向量与新朝向不一致 | 全部改成沿本地 Z 轴分层 |

## 验证（可复现）

- 并发：`tools/concurrency/run-all.sh` → 90 轮 + 锁等待，`ACTIVE_DUP=0`；
- 后端：`mvn -o -B test`（366/1 既有失败）、`-Pit`（365/0/0/13）；
- 前端：`vue-tsc` / `eslint` / `vitest 82` / `vite build`；
- 桌面端：`tools/qa/round4/00~14-*.mjs`，录像 11 段 + 截图 110+；
- 迁移：空库 / V15 / V18 / 重复 / 失败恢复 / 权限反向断言。

## 可复用结论

1. **"编译通过 + mock 单测"不能证明 SQL 能跑**：注解 SQL 必须至少有一条真实请求路径的测试。
2. **行锁不等于串行化查询**：RR 下必须显式降隔离级别，或在锁后只做当前读。
3. **UI 验收要盯"可达性"**：按钮在、状态机在，不代表这条路能走通（质检通过缺 `qcCheckId` 就是例子）。
4. **测试库要分离**：并发夹具和集成测试共库必然互相污染。
5. **拿不到的资源要写清"为什么拿不到"**，比假装有更可信。
