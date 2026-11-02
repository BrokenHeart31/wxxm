# 2026-11-02 · 主理人 · P3 收口（读屏豁免）+ P3.5 启动（R16/R42/R51）

## 目标

按用户决定：读屏不再作硬门禁 → 收口 P3 → 启动 P3.5（R16 优先，R42/R49/R50/R51/R57 逐项处理）。

## 做法

| 动作 | 结果 |
|---|---|
| 基线核实（status/branch/HEAD/ls-remote/9423db6） | 干净；HEAD `5ac96aa`；远端 `main=1c1194c`，P3 分支未推送 |
| 读 ADR/路线图/风险表原文 | 确认 `T-P304~T-P309` 已有定义（第三轮已踩过"按编号猜"的坑，这次先读） |
| DECISIONS 预算治理 | 299/300 顶格 → 归档 ADR-0020/0025/0037/0055/0059/0060 正文到 `docs/archive/decisions/` |
| T-P313 豁免 | 写 `ADR-0063`：只豁免"真人读屏"，明确禁止"读屏已验证"表述 |
| R16 实施 | 静态反推权限（0 XML/0 DDL/0 临时表/0 存储过程）→ 只 4 项 DML；建 `wxxm_app`/`wxxm_it`；9 项越权断言；改两处 yml |
| E2E 真实复跑 | 73/73，在 `wxxm_app` 下完成，同时充当 R16 业务全链路验收 |
| R16 集成验证 | 238/238，用 `wxxm_it` |
| R51 工具 | `tools/verify-attachments.sh`：6 分类 + 脱敏 + `--strict`/`--json` |
| R42 调查 | 读 `AuditActor`/`JwtService`/`V1` 列注释，发现"缺 claim 即病根"的描述不准确 |
| R49/R50 决策 | 合并为 `docs/design/27-…md`，**不新立 ADR**（未引入依赖、未改模型） |

## 判断（含排除的备选）

1. **读屏豁免要写成"豁免"而不是"通过"**。用户明确要求，且证据链一旦混淆就再也分不清。
   排除：把 AX 树包装成读屏结果（会污染验收）。
2. **R16 不改 `db/`**。账号置备脚本放 `tools/`，沿用 `cleanup-e2e-data.sh` 的先例；`db/` 保持 0 变更。
   排除：放 `db/scripts/`（与 `provision-migrator.sh` 同族更自然，但会破冻结面表达式）。
3. **R16 故意破坏兼容**：应用口令变量从 `DB_PASSWORD` 改为 `WXXM_DB_PASSWORD`，旧变量失效即启动失败。
   排除：保留 `DB_PASSWORD` 兜底（会让"配错也能跑"变成默认行为）。
4. **R42 不把 username 塞进 JWT**。`id` 不可变，username 可改可复用；塞进令牌会把可变标识写进不可变历史。
   排除：补 claim 一行修好（最诱惑，但错）；现在加快照列（无改名 API，收益未出现）。
5. **R49/R50 只决策不实施**。缺引擎与基础设施，且加列要解冻 `db/`。
   排除：为了"看起来完成"先写个假 `ScanProvider`（会制造"已扫描"的假象）。

## 踩坑

| 现象 | 根因 | 处理 |
|---|---|---|
| E2E 首跑 `stats` 全 0、JSON 只有 config | `global-setup.ts` 调 `mysql` → `ENOENT`（客户端在 `D:/lims-tools/`，不在 PATH），且错误只进 `errors` 数组不报失败 | 设 `MYSQL_BIN` 重跑；把这条写进 HANDOFF 门禁第 8 项 |
| E2E 的 JSON 无法 `require`（`Unexpected token 'e'`） | setup 的 `console.log("库存基线已重置…")` 混进了 stdout | `awk '/^\{/{p=1} p'` 清洗后再解析 |
| `verify-attachments.sh` 报 `DB_PASSWORD: unbound variable` | 脚本 `set -u`，而 `env-local.sh` 内部用 `[ -z "$DB_PASSWORD" ]` 探测 | 加载期间 `set +u`，加载完再 `set -u` |
| 对账脚本首跑被 SIGTERM（空输出） | 238 条记录逐条算 sha256，同一 10MB 文件被重复读 174 次 | 加 `SHA_CACHE`/`SIZE_CACHE`，同一 `storage_key` 只算一次 |
| `git worktree add D:/wxxm-qa-final` 失败 | 该目录是 P2 遗留 worktree | 新建 `wxxm-p3final`（上轮）；本轮沿用 |
| DECISIONS 一加就超 300 行 | 预算顶格 | 归档 6 个已落地 ADR 正文，留一行摘要 |

## 验证

```bash
# R16
bash tools/provision-app.sh --verify wxxm_test      # 9/9 拒
cd backend && mvn -o -B test                        # 140/140
mvn -o -B -Pit test                                 # 238/238（wxxm_it）
cd ../frontend && A11Y_STRICT=1 npx playwright test # 73/73（wxxm_app）
npx vitest run                                      # 35/35
# R51
bash tools/verify-attachments.sh                    # 3 缺失 / 0 孤儿
```

## 可复用结论

1. **"给应用降权"要先静态反推 SQL 面**：0 Mapper XML + BaseMapper + 0 DDL + 0 临时表 ⇒ 4 项 DML 就够。
   凭"数据库应用一般需要 ALTER"的经验去授权，等于白降权。
2. **让测试与运行使用不同账号**，否则测试夹具的破坏性操作会直接打到运行身份上。
3. **口令变量改名是"故意破坏兼容"**，比保留兜底更安全——兜底会让"配错也能跑"成为默认。
4. **`DEFINER` 是账号最小权限的隐藏漏洞**：触发器以 DEFINER 身份执行，把 root 换掉但触发器还挂着 root，
   等于 root 仍在业务写入路径上。降权时必须一并核查 `information_schema.triggers`。
5. **"缺字段"未必是病根**。R42 被描述了三轮"JWT 缺 username"，实际 `AuditActor` 早就支持 username，
   真病根是列注释与实现不符。**读代码永远优先于读风险描述**。
6. **只读工具要能独立复现已知问题**才算有效：本轮的 3 个缺失文件正是上一轮人工发现的，工具一次跑出来了。
