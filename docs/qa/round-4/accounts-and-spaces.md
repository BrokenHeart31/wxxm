# Round-4 · EGO 空间与账户清单

> 环境：**ego lite 0.6.3.12（Chromium 156 / Node 24）**，Windows 桌面端；
> 被测应用：`http://127.0.0.1:5174`（Vite 生产构建 preview）→ 反代 `http://127.0.0.1:8081`（Spring Boot）。
> 证据口径见 `AGENTS §3.2`：本文所有账户都是**真实登录**得到的会话，不是复制令牌。

## 1. 为什么要多空间

EGO 的 `TaskSpace` 是**独立浏览器上下文**：独立窗口、独立 `sessionStorage`/`localStorage`、独立页面生命周期。
本项目把访问令牌放在 `sessionStorage`（`ADR-0048`：多标签页隔离），**不使用 Cookie**（实测 `document.cookie` 为空，
见 `browser-errors.md` 的"能力边界"）。因此"多账户"的隔离点就是**每个空间自己的 sessionStorage**，
而不是靠复制 token 冒充。

## 2. 空间与账户

| 空间 | spaceId | 账号 | 角色 | 网点 | 登录后 JWT `sub` | `roles` | `jti`（前 8 位） |
|---|---|---:|---|---|---:|---|---|
| A `wxxm-r4-admin` | 4 | `admin` | ADMIN 管理员 | MAIN 总店（id=1） | 1 | `["ADMIN"]` | `3620019c` |
| B `wxxm-r4-cs` | 5 | `cs01` | CS 客服 | MAIN | 3 | `["CS"]` | `1f69dfd2` |
| C `wxxm-r4-tech` | 6 | `tech01` | TECH 技师 | MAIN | 4 | `["TECH"]` | `e36ebb45` |
| D `wxxm-r4-qc` | 7 | `qc01` | QC 质检 | MAIN | 5 | `["QC"]` | `c443d48b` |
| E `wxxm-r4-fin` | 8 | `fin01` | FIN 财务 | MAIN | 9960006 | `["FIN"]` | `cc0552e1` |
| F `wxxm-r4-mgr2` | 9 | `mgr02` | MGR 网点经理 | **BR2 城东网点**（id=9790001） | 9960005 | `["MGR"]` | `ad63a386` |
| G `wxxm-r4-wh` | 10 | `wh01` | WH 仓管 | MAIN | 9960007 | `["WH"]` | `75c2e743` |
| H `wxxm-r4-cs2` | 11 | `cs02` | CS 客服 | **BR2 城东网点** | 9960004 | `["CS"]` | `507de692` |

- 七个角色（ADMIN/MGR/CS/TECH/QC/WH/FIN）**全部有真实账号**，覆盖用户要求的 A~G；H 用于跨网点对照。
- `sub` 与 `jti` 各不相同 → 八个会话互相独立，不存在"同一令牌换账号"。
- 账号由**管理接口**创建（`POST /api/admin/users`，操作人 `admin`），不是直接改库；见 `tools/concurrency/seed-accounts.py`。
- 登录口令通过 `--spring.profiles.active=dev` + `WXXM_DEV_PASSWORD` 置备，只在环境变量与本地 gitignored 文件里，
  **不进入任何截图/录像/提交**。

## 3. 每个空间的验证动作

| 空间 | 截图 | 录像 | 主要验证 |
|---|---|---|---|
| A | `10-space-A-admin.png`、`01b-admin-dashboard-1920.png` | `01a-login-admin.mp4` | 全量菜单、系统管理入口、审计页 |
| B | `11-space-B-cs01.png`、`20-cs01-orders-list.png` | `02-flow-a-create-order.mp4`、`04-flow-c-quote-confirm.mp4`、`08-flow-f-deliver.mp4` | 建单、报价、客户确认代录、交付 |
| C | `12-space-C-tech01.png`、`40-flowB-1-tech-order-detail.png` | `03-flow-b-diagnosis-3d.mp4`、`05-flow-d-repair.mp4` | 检测、3D 部件、维修完成 |
| D | `13-space-D-qc01.png`、`90-flowE-1-qc-order.png` | `06-flow-e-qc-fail-return.mp4`、`07-flow-e-qc-pass.mp4` | 质检两轮、退回与放行 |
| E | `14-space-E-fin01.png`、`A1-flowF-2-finance-check.png` | `01b-login-fin.mp4` | 只读财务视角核对金额/保修 |
| F | `15-space-F-mgr02.png` | — | 网点经理身份、`order:waiver` 权限（保修裁决） |
| G | `16-space-G-wh01.png`、`84-flowD-5-wh-reserved.png` | — | 仓管预留配件（技师无 `part:issue`，必须跨角色） |
| H | `17-space-H-cs02.png` | — | 跨网点：BR2 客服访问 MAIN 工单的实际结果 |

## 4. 客户侧账号：为什么没有

系统当前**没有客户登录入口**（无客户门户、无小程序端登录流程），`customer` 不是认证主体。
因此"客户确认报价"由客服按客户答复**代录**（`记录客户确认` → 写 `confirmed_by=STAFF:3`），
审计能区分"谁代录的"。这一点在报告里单列为能力边界，不用假账号冒充客户。

## 5. 复现

```bash
# 1) 起两个服务（开发库 wxxm_test）
bash tools/concurrency/instance.sh 8081 _logs/r4/instance-main.log      # R4_ALLOW_SHARED_DB=1
cd frontend && VITE_ENABLE_MODEL_LAB=1 npx vite build && npx vite preview --port 5174

# 2) 建 8 个空间并登录（会写 _logs/r4/spaces.json）
ego-browser nodejs < tools/qa/round4/00-login-all.mjs
```
