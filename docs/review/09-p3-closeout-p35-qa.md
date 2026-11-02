# P3 收口 + P3.5 启动的独立 QA（固定 `286327a`）

> 日期：2026-11-02 · 复核对象 **`286327a`**（本轮 4 个提交后的 HEAD）
> 方式：`git worktree add D:/wxxm-qa-p35 286327a`（detached、干净），**只读**
> 独立性：同一 Agent 实现 + 复核，独立性弱于第三方；以固定 commit + 可复现命令弥补。

---

## 1. 复跑结果

| 项 | 结果 | 说明 |
|---|---|---|
| 后端单测（worktree 内） | ✅ **140/140 BUILD SUCCESS** | `mvn -o -B test`，JDK 21 |
| 冻结面 | ✅ **0 文件** | `git diff --name-only 9423db6..HEAD -- db/ scripts/` |
| 工作区 | ✅ 干净 | `git status --short` 为空 |

**未在 worktree 复跑**：238 集成（需 `WXXM_IT_PASSWORD`，会写库）、73 E2E（无 `node_modules`）。
两者均已在主工作区本轮真实跑过（见 `docs/test/2026-11-02-p35-r16-account.md §4.3`）。

## 2. 逐项检查（用户指定 6 项）

| # | 检查项 | 结论 | 证据 |
|---|---|---|---|
| 1 | `tools/cleanup-e2e-data.sh` dry-run 安全 | ✅ **默认只统计** | `APPLY=0`（`:34`），无参数走 `:109-115` 只跑 COUNT 后 `exit 0` |
| 2 | 双重确认 | ✅ **有效** | `--apply` + `WXXM_CONFIRM_CLEANUP=yes`（`:57-60`），缺一即 `exit 1`；库名硬编码 `wxxm_test` |
| 3 | 附件日志不泄露 `storage_key` | ⚠️ **未完全达成** | 上传成功日志已去除（`:154` 只有 id/bizType/bizId/size/sha256）；但 **`:177` `log.error("附件读取失败 attachmentId={} key={}", …)` 仍打印**。级别 **P3**：值是内容寻址路径（日期+sha256），仅故障时输出，不含用户信息 |
| 4 | 最终单测新增内容有效 | ✅ **有效** | `GlobalExceptionHandlerTest#shouldResolveMostSpecificHandler` 用 Spring `ExceptionHandlerMethodResolver` 断言分派优先级（能失败，非注释推理） |
| 5 | NUL 文件名返回 400 真实回归 | ✅ **有真实覆盖** | handler 存在（`MultipartException` 4 处引用）；E2E `UP-NAME-NUL` 用例在**本轮 73/73 复跑中执行并通过** |
| 6 | 文档与提交一致 | ✅ **一致** | `STATUS.md` 记 140/238/73/35、`627 单/238 附件`、`R16` 关闭，均与实测吻合；`DECISIONS.md` 299/300、`TODO.md` 189/250、`HANDOFF.md` 126/150 均在预算内 |

## 3. 新发现（均为 P3，不阻塞）

| # | 问题 | 位置 | 建议 |
|---|---|---|---|
| P3-1 | cleanup 脚本提示路径仍写 `scripts/`，实际在 `tools/` | `tools/cleanup-e2e-data.sh:9,10,114` | 执行清理前一并改正（本轮未改，因未授权动该脚本） |
| P3-2 | `storage_key` 仍在 **error** 日志 | `AttachmentService.java:177` | 改 `key={}` 为 `attachmentId` 或仅打 key 前 8 位 |
| P3-3 | 触发器 `DEFINER` 仍 `root@localhost` | `information_schema.triggers` | 已登记 `R60`，需 DDL 解冻 |

## 4. 结论

**【已核实】通过 —— P0 = 0，P1 = 0，新增 3 个 P3（均为既有遗留，非本轮引入）。**

- 本轮的核心变更是 **R16（账号最小权限）**，其验收证据（越权 9/9 拒 + 140/238/73/35 全绿）成立且可复现。
- 单测在固定 commit 的独立 worktree 内复跑一致（140/140）。
- 文档与实测数字一致，未发现"声称完成但无证据"的项。
- `T-P314` 清理**仍未执行**，`--apply` 路径未被触碰。
