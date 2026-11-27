import { execFileSync } from "node:child_process";

/**
 * E2E 全局前置（`T-P303` / 本轮：E2E 隔离化）。
 *
 * <p>**为什么需要它**：配件库存是共享状态，写操作 E2E 会改 `part_stock`。
 * `clean-demo.sql` 的库存复原只在"仍是演示终态"时生效（防误覆盖真实写入），
 * 一旦被 E2E 改动，`reset-demo.sh` 就再也回不到基线 —— 测试于是不可重复。
 *
 * <p>**本轮关键变化（隔离化）**：目标库与账号不再硬编码 `wxxm_test` / `wxxm_demo`，
 * 而是**必须显式**由 `WXXM_E2E_DB` + `WXXM_E2E_DB_USER` + `WXXM_E2E_DB_PASSWORD` 指定，
 * 并做前缀白名单校验：
 * <ul>
 *   <li>只接受 `wxxm_e2e_<后缀>`；</li>
 *   <li>只有当显式设置 `WXXM_E2E_ALLOW_SHARED=1` 时，才允许 `wxxm_test`（本地临时调试用）；</li>
 *   <li>其它一律抛错，**不静默回退**。</li>
 * </ul>
 *
 * <p>真正的兜底不是这段代码，而是**账号权限**：`wxxm_e2e_app` 只被授予 E2E schema 的 DML，
 * 连 `wxxm_test` 都连不上（`1044 Access denied`）。即使有人把 `WXXM_E2E_DB` 填错，
 * 也写不进共享库。本文件的白名单只是第二道闸门。
 *
 * <p>不做的事：不删订单、不动 `wxxm`/`lims`、不改任何表结构。
 */
export default async function globalSetup(): Promise<void> {
  const targetDb = process.env.WXXM_E2E_DB;
  const dbUser = process.env.WXXM_E2E_DB_USER ?? "wxxm_e2e_app";
  const password = process.env.WXXM_E2E_DB_PASSWORD;
  const mysqlBin = process.env.WXXM_MYSQL_BIN ?? process.env.MYSQL_BIN ?? "mysql";
  const allowShared = process.env.WXXM_E2E_ALLOW_SHARED === "1";
  const port = process.env.WXXM_E2E_DB_PORT ?? "3306";
  if (!/^[1-9]\d{0,4}$/.test(port) || Number(port) > 65535) {
    throw new Error("[e2e] WXXM_E2E_DB_PORT 必须是合法 TCP 端口");
  }

  if (!targetDb) {
    throw new Error(
      "[e2e] 未设置 WXXM_E2E_DB。E2E 必须在隔离库执行（wxxm_e2e_*）；" +
        "请用 tools/e2e/run-e2e.sh 启动，或显式设置 WXXM_E2E_DB"
    );
  }
  const isIsolated = /^wxxm_e2e_[0-9_]+$/.test(targetDb);
  const isShared = targetDb === "wxxm_test";
  if (!isIsolated && !(isShared && allowShared)) {
    throw new Error(
      `[e2e] 目标库 '${targetDb}' 不在允许范围：只接受 wxxm_e2e_*` +
        (isShared ? "（wxxm_test 需显式 WXXM_E2E_ALLOW_SHARED=1）" : "")
    );
  }

  if (!password) {
    console.warn("[e2e] 未设置 WXXM_E2E_DB_PASSWORD：跳过库存基线重置（失败可归因于此）。");
    return;
  }

  const run = (sql: string): string =>
    execFileSync(
      mysqlBin,
      ["--batch", "--raw", "-h", "127.0.0.1", "-P", port, "-u", dbUser, "-D", targetDb, "-N", "-B", "-e", sql],
      { env: { ...process.env, MYSQL_PWD: password }, encoding: "utf8" }
    ).trim();

  const who = run("SELECT CONCAT(DATABASE(),'/',CURRENT_USER());");
  const [database, currentUser] = who.split("/");
  if (database !== targetDb) {
    throw new Error(`[e2e] DATABASE() 断言失败：期望 ${targetDb}，实际 ${database}`);
  }
  console.log(`[e2e] 目标库确认：db=${database} user=${currentUser}`);

  const before = run("SELECT CONCAT(part_id,':',qty_on_hand,'/',qty_reserved) FROM part_stock WHERE branch_id=1 ORDER BY part_id;");
  run(
    "UPDATE part_stock SET qty_on_hand = 10.00, qty_reserved = 0.00 WHERE branch_id = 1 AND part_id IN (1,2,3);"
  );
  const after = run("SELECT CONCAT(part_id,':',qty_on_hand,'/',qty_reserved) FROM part_stock WHERE branch_id=1 ORDER BY part_id;");
  console.log(`[e2e] 库存基线已重置：${before.replace(/\n/g, " ")} -> ${after.replace(/\n/g, " ")}`);
}
