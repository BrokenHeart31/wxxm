# 2026-11-12 · 主理人 · 业务闭环修复：阶段收敛 / 建单与导入 / 撤销报错 / 平板结构

> 范围：`frontend/src/views/{OrdersView,OrderDetailView}.vue`、`components/domain/{OrderActionDrawer,OrderCreateDrawer,OrderImportDrawer,Device3DPanel}.vue`、
> `utils/orderStatus.ts`、`api/endpoints.ts`、`device-graph/{catalog,types}.ts`、`three/catalog3d.ts`、
> 新增 `assets/device-graph/tablet-{front,inner}-v1.svg`、`tests/unit/{action-payload,stage-tabs}.spec.ts`。
> 无后端改动、无新依赖、**无 DDL**。

## 目标（全部来自用户实测反馈）

1. 撤销/拒修一提交就报 `cancelReasonCode 必须是整数`；
2. 已受理阶段能看到"报价与配件""质检与交付"，点进去全是空面板；
3. 设备结构里能手动把平板切成"笔记本/手机"，而这个值会写进 `order_fault_part.device_kind`；
4. 没有新建维修单、没有批量导入；
5. 抽屉与总览里是"写 `order_status_log`""所需权限：`diagnosis:write`"这类开发者语言；
6. 异常路径（终态、跨阶段、空数据）缺少人话解释。

## 关键判断

| 判断 | 依据 | 排除了什么 |
|---|---|---|
| 撤销报错的根因在**前端发字符串**，不是后端太严 | `<select>` 的 value 天生是字符串；`JsonBody.intOrNull` 只认 JSON 数字节点。日志里报的 `cancelReasonCode 必须是整数` 正是 `intOrNull` 的原文 | 放宽后端接受字符串——那会让"3"与 3 在库里混用 |
| 阶段收敛做在**分区（tab）层**，不做在按钮层 | 后端 `OrderStateMachine` 已经保证动作按状态给；真正多出来的是"整块面板"。藏按钮会留下一堆空面板，藏面板才是"这个阶段没有这件事" | 给每个按钮加 disabled + tooltip |
| 取消原因**不给默认值** | 原来预填 `3`（客户拒绝维修）。撤单是破坏性操作，预填等于替操作人写了一条事实 | 沿用默认值，减少一次点击 |
| 建单的"新客户/已有客户"做成开关 | 门店一半老客回修、一半新客到店；强制二选一必然让一半人绕路 | 只做客户搜索，搜不到就建不了 |
| 序列号在建单时**必填** | "开始检测"的 blocker 就是设备要有 SN；建单放空等于建出一张立刻卡住的单 | 跟随后端"SN 可空"的宽松口径 |
| 导入**先本地校验再逐行提交** | 后端只有单条 `POST /orders`；50 行里第 7 行错了，前 6 行不该回滚，用户也该知道错在第几列 | 自造批量端点（绕过现有事务与审计） |
| 平板结构族**brandPatterns 留空** | Apple/华为/小米/三星同时做手机与笔记本，品牌兜底会把 iPhone 认成平板 | 用品牌兜底提高命中率 |
| 3D 面板**删掉形态切换** | 切换值会随"标记故障部件"写进 `order_fault_part.device_kind`，切错就是脏数据 | 保留切换但只在识别失败时开放 |
| 识别不出时兜底**平板** | 主营平板维修，落到手机会让技师在平板上看到一台手机 | 沿用"按手机兜底" |

## 踩坑（现象 → 根因 → 处理）

1. **撤销抽屉"继续"后报 must be integer**：`buildPayload` 只对 `kind === "number"` 转数字，`select` 原样发字符串。
   → `ActionField` 增加 `numeric` 标记；组装逻辑抽成纯函数 `buildActionPayload` 并单测锁死。
2. **已受理就出现报价分区**：`tabs` 是写死的 8 项，与状态无关。
   → `STAGE_TABS` 按状态收敛，`watch` 在阶段推进后自动回落到第一个可用分区；口径抽到 `utils/orderStatus.ts` 并单测逐阶段断言。
3. **"尚未生成报价"指向一个不存在的地方**：空态文案硬编码"去「报价与配件」"。
   → `quoteEmptyHint` 按阶段给不同说法（检测前 / 正常 / 终态）。
4. **iPad 单在设备结构里显示"暂无结构图"，3D 里却能切成笔记本**：二维目录只有手机/笔记本两族，三维却有 TABLET 构建器。
   → 补 TABLET 族（两张示意图 + 6 个部件热点）；`DeviceType` 增加 `TABLET`；三维面板去掉人工切换。
5. **加平板族后 Samsung 兜底测试失败**：`inferDeviceType` 的品牌唯一性判断被打破（Samsung 同时出现在平板与手机品牌表）。
   → 平板族 `brandPatterns: []`，只按型号关键词命中；同步改写两条原本断言"平板不命中"的单测（这是有意的行为变更，不是迁就测试）。
6. **导入抽屉的 textarea 只有两行高**：抽屉正文是 flex 列，`textarea` 被 `flex-shrink` 压扁。
   → `min-height: 148px; flex: none`。
7. **Drawer 里的 `取消` 按钮点不到**：`getByRole('button', {name:'取消'}).first()` 命中了页面背后同名按钮。
   → 截图脚本改用 `Escape` 关闭（AppDrawer 原生支持），顺带验证了键盘可用。
8. **本地预览是旧包**：5174 上跑的是 `vite preview`（构建产物），改代码不生效，一度误判"按钮没渲染"。
   → 换 5175 起 dev server 验证；结论：**验收前先确认端口上跑的是 dev 还是 preview**。

## 验证（本轮真实执行）

| 项 | 命令/方式 | 结果 |
|---|---|---|
| 类型 | `npm run typecheck` | 0 error |
| Lint | `npm run lint` | 0 error（34 条既有 warning） |
| 单测 | `npm run test` | **82 / 82**（16 文件；新增 `action-payload` 4 项、`stage-tabs` 7 项） |
| 构建 | `npm run build` | 通过 |
| 真实后端联调 | 5175 dev + 8081 真实实例 + 演示账号 | 已受理（#17 iPad Pro 12.9）：分区=概览/诊断与维修/设备结构/时间线/附件；动作=开始检测+更多操作；已交付（#14）：分区含"售后"；0 console error |
| 平板结构 | 直接渲染两张 SVG | 正面/内部均可辨认，热点坐标与图形对齐 |
| 撤销抽屉 | 真实打开（未提交） | 文案="确认后立即生效，并记入这张工单的处理记录。/取消后不可恢复。"，无表名与权限码 |
| 导入抽屉 | 真实粘贴 3 行（未提交） | 预览标出"手机号不是 11 位""购买日期写成 2025-03-01 这种格式" |

## 未做（明确留给下一轮）

1. **同一设备重复建单未拦截**：后端 `POST /orders` 没有"该设备是否已有未结束工单"的前置。
   这属于业务规则，应落在后端（前端拦是提示不是边界），需要单独一条 ADR + IT；
   本轮只在 `STATUS.md` 登记为风险 `R114`，没有用前端 hack 冒充解决。
2. **后端错误文案仍是技术口径**（如 `payload.diagnosisRevisionId 必填`）：正常 UI 路径不会触发，
   改文案会牵动 `M-ACT-*` 断言，留作独立任务。
3. **告警（R115）**：`order_fault_part.device_kind` 历史数据里可能已有被人工切错的值，本轮只堵住新增。

## 可复用结论

- 阶段收敛要收敛"整块面板"，不是收敛"按钮"：用户看到的空面板本身就是错误信息。
- 破坏性操作不要给默认值：预填的"原因"会变成一条谁都没确认过的记录。
- 结构图谱这类"静态资源 + 坐标"的配置，新增一族就要同步改三处（类型、资源、匹配），
  少一处就会表现成"某个机型没有图"——用单测把"每族都能命中自己"钉住。
