import { execFileSync } from "node:child_process";

/**
 * E2E 全局前置（`T-P303`）。
 *
 * <p>**为什么需要它**：配件库存是共享状态，写操作 E2E 会改 `part_stock`。
 * `clean-demo.sql` 的库存复原只在"仍是演示终态"时生效（防误覆盖真实写入），
 * 一旦被 E2E 改动，`reset-demo.sh` 就再也回不到基线 —— 测试于是不可重复。
 *
 * <p>本前置只做一件很小的事：把 **演示库 `wxxm_test`** 的演示配件库存重置到种子基线（10/0）。
 * 安全边界：
 * <ul>
 *   <li>库名硬编码 allowlist `wxxm_test`，连接后再次用 `DATABASE()` 断言；</li>
 *   <li>口令只从 `WXXM_DEMO_PASSWORD` 读，不进命令行；</li>
 *   <li>无口令时**不静默跳过**：打印明确警告，让失败可归因（可能是库存不足导致的断言失败）。</li>
 * </ul>
 *
 * <p>不做的事：不删订单、不动 `wxxm`/`lims`、不改任何表结构。
 */
export default async function globalSetup(): Promise<void> {
  const password = process.env.WXXM_DEMO_PASSWORD;
  const mysqlBin = process.env.WXXM_MYSQL_BIN ?? process.env.MYSQL_BIN ?? "mysql";
  if (!password) {
    console.warn(
      "[e2e] 未设置 WXXM_DEMO_PASSWORD：跳过库存基线重置。若配件用例因\"起点有未结预留\"失败，请先运行 reset-demo.sh --reset。"
    );
    return;
  }

  const run = (sql: string): string =>
    execFileSync(mysqlBin, ["--batch", "--raw", "-h", "127.0.0.1", "-P", "3306", "-u", "wxxm_demo", "-D", "wxxm_test", "-N", "-B", "-e", sql], {
      env: { ...process.env, MYSQL_PWD: password },
      encoding: "utf8"
    }).trim();

  const database = run("SELECT DATABASE();");
  if (database !== "wxxm_test") {
    throw new Error(`[e2e] 目标库不是 wxxm_test（实际 ${database}），拒绝重置库存`);
  }

  const before = run("SELECT CONCAT(part_id,':',qty_on_hand,'/',qty_reserved) FROM part_stock WHERE branch_id=1 ORDER BY part_id;");
  run(
    "UPDATE part_stock SET qty_on_hand = 10.00, qty_reserved = 0.00 WHERE branch_id = 1 AND part_id IN (1,2,3);"
  );
  const after = run("SELECT CONCAT(part_id,':',qty_on_hand,'/',qty_reserved) FROM part_stock WHERE branch_id=1 ORDER BY part_id;");
  console.log(`[e2e] 库存基线已重置：${before.replace(/\n/g, " ")} -> ${after.replace(/\n/g, " ")}`);
}
