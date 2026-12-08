import { expect, test, type APIResponse, type BrowserContext, type Page } from "@playwright/test";
import { accessToken, apiContext, listQuotes, loginAs, orderDetail, uniqueSuffix } from "./support";

const roles = {
  admin: ["ADMIN", "运营总览"],
  manager: ["MGR", "运营总览"],
  cs01: ["CS", "客服工作台"],
  tech01: ["TECH", "技师工作台"],
  qc01: ["QC", "质检工作台"],
  wh01: ["WH", "仓管工作台"],
  fin01: ["FIN", "财务工作台"],
  cs02: ["CS", "客服工作台"],
  mgr02: ["MGR", "运营总览"]
} as const;

type Account = keyof typeof roles;
const accounts = Object.keys(roles) as Account[];
const png = Buffer.from("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==", "base64");

test.use({ reducedMotion: "reduce" });
test.setTimeout(210_000);

async function value<T>(response: APIResponse): Promise<T> {
  const envelope = (await response.json()) as { code: number; msg: string; data: T };
  expect(response.ok(), envelope.msg).toBeTruthy();
  expect(envelope.code, envelope.msg).toBe(0);
  return envelope.data;
}

async function identity(page: Page, username: Account) {
  const session = await page.evaluate(async () => {
    const access = sessionStorage.getItem("wxxm.access_token");
    const response = await fetch("/api/auth/me", { headers: { Authorization: `Bearer ${access}` } });
    if (!response.ok) throw new Error(`读取当前账号失败（${response.status}）`);
    return (await response.json()).data as { username: string; branchId: number; roles: { code: string }[]; perms: string[] };
  });
  expect(session.username).toBe(username);
  expect(session.roles.map(({ code }) => code)).toEqual([roles[username][0]]);
  return session;
}

async function loginTabs(context: BrowserContext, usernames: readonly Account[]) {
  const tabs = new Map<Account, Page>();
  for (const user of usernames) tabs.set(user, await context.newPage());
  await Promise.all([...tabs].map(async ([user, page]) => {
    await loginAs(page, user);
    await expect(page.getByRole("heading", { name: roles[user][1], exact: true })).toBeVisible();
    await identity(page, user);
  }));
  return tabs;
}

test("7 角色 9 账号同浏览器并行登录，刷新与单页登出保持各自会话", async ({ context, browser, baseURL }, info) => {
  const tabs = await loginTabs(context, accounts);
  const independent = await browser.newPage({ baseURL, reducedMotion: "reduce" });
  try {
    await loginAs(independent, "cs01");
    const pages = [...tabs.values(), independent];
    const tokens = await Promise.all(pages.map(accessToken));
    expect(new Set(tokens).size).toBe(10);
    await test.step("九个标签页分别刷新并回读身份", async () => {
      await Promise.all([...tabs].map(async ([user, page]) => {
        await page.reload();
        await expect(page.getByRole("heading", { name: roles[user][1], exact: true })).toBeVisible();
        await identity(page, user);
      }));
      expect((await identity(tabs.get("cs01")!, "cs01")).branchId)
        .not.toBe((await identity(tabs.get("cs02")!, "cs02")).branchId);
    });
    await test.step("客服主标签页退出，不影响另一客服、同账号独立窗口或其它角色", async () => {
      const leaving = tabs.get("cs01")!;
      await leaving.getByRole("button", { name: "退出登录", exact: true }).click();
      await expect(leaving.locator("#login-username")).toBeVisible();
      expect(await leaving.evaluate(() => sessionStorage.getItem("wxxm.access_token") === null)).toBe(true);
      await leaving.goto("/orders");
      await expect(leaving.locator("#login-username")).toBeVisible();
      await independent.reload();
      await expect(independent.getByRole("heading", { name: "客服工作台", exact: true })).toBeVisible();
      await identity(independent, "cs01");
      await Promise.all([...tabs].filter(([user]) => user !== "cs01").map(([user, page]) => identity(page, user)));
      await loginAs(leaving, "cs02");
      await identity(leaving, "cs02");
      await identity(tabs.get("admin")!, "admin");
    });
    await tabs.get("wh01")!.screenshot({ path: info.outputPath("concurrent-warehouse.png") });
    await tabs.get("fin01")!.screenshot({ path: info.outputPath("concurrent-finance.png") });
  } finally {
    await independent.close();
  }
});

async function inOrder(page: Page, orderId: number, tab?: string) {
  await page.goto(`/orders/${orderId}`);
  if (tab) await page.getByRole("tab", { name: tab, exact: true }).click();
}

test("七角色仅显示能访问的导航、设备结构和业务操作", async ({ context }, info) => {
  const tabs = await loginTabs(context, ["admin", "manager", "cs01", "tech01", "qc01", "wh01", "fin01", "cs02"]);
  const admin = tabs.get("admin")!;
  const api = await apiContext(admin);
  const suffix = uniqueSuffix();
  try {
    const order = await value<{ orderId: number }>(await api.post("/api/orders", {
      headers: { "Idempotency-Key": `role-visibility-${suffix}` },
      data: {
        customer: { name: "权限验收客户", phone: `139${suffix.slice(0, 8)}`, type: 1 },
        device: { brand: "DemoWorks", model: "Pocket 6", sn: `RBAC-${suffix}`, deviceKind: "PHONE",
          purchaseDate: "2026-06-01", warrantyMonths: 24 },
        faultDesc: "设备结构权限验收", requestId: `role-visibility-${suffix}`
      }
    }));
    for (const [account, page] of tabs) {
      if (account === "cs02") continue;
      const deviceReader = account !== "wh01" && account !== "fin01";
      const links = page.getByRole("navigation", { name: "主导航" });
      await expect(links.getByRole("link", { name: "设备档案", exact: true })).toHaveCount(Number(deviceReader));
      await expect(links.getByRole("link", { name: "知识库", exact: true })).toHaveCount(Number(deviceReader));
      await expect(links.getByRole("link", { name: "配件库存", exact: true })).toHaveCount(Number(account !== "fin01"));
      await expect(links.getByRole("link", { name: "员工账户", exact: true })).toHaveCount(Number(account === "admin"));
      await inOrder(page, order.orderId);
      const structure = page.getByRole("tab", { name: "设备结构", exact: true });
      await expect(page.getByRole("tab", { name: "概览", exact: true })).toBeVisible();
      await expect(structure).toHaveCount(Number(deviceReader));
      if (deviceReader) {
        await structure.press("Enter");
        const model = page.getByRole("region", { name: "设备三维结构", exact: true });
        await expect(model).toBeVisible();
        await expect(model.locator(".parts__pick").filter({ hasText: "主板" })).toBeVisible();
      } else {
        await expect(page.locator("#panel-device")).toHaveCount(0);
        await expect(page.getByRole("button", { name: "更多操作", exact: false })).toHaveCount(0);
        await page.goto("/devices");
        await expect(page.getByRole("heading", { name: roles[account][1], exact: true })).toBeVisible();
        await expect(page.getByRole("heading", { name: "设备档案", exact: true })).toHaveCount(0);
      }
      if (account === "tech01" || account === "fin01") {
        await page.screenshot({ path: info.outputPath(`permissions-${account}.png`) });
      }
    }
    const technician = tabs.get("tech01")!;
    await technician.goto("/devices");
    await technician.locator("#device-sn").fill(`RBAC-${suffix}`);
    await technician.getByRole("button", { name: "查询", exact: true }).click();
    await technician.getByRole("row").filter({ hasText: `RBAC-${suffix}` })
      .getByRole("button", { name: "查看 Pocket 6 的 3D 结构", exact: true }).click();
    await expect(technician.getByRole("region", { name: "设备三维结构", exact: true })).toBeVisible();
    const otherBranch = tabs.get("cs02")!;
    await inOrder(otherBranch, order.orderId);
    await expect(otherBranch).toHaveURL(/\/orders$/);
    await expect(otherBranch.getByRole("tab", { name: "设备结构", exact: true })).toHaveCount(0);
  } finally {
    await api.dispose();
  }
});

async function action(page: Page, name: string, note?: string) {
  await page.getByRole("button", { name, exact: true }).first().click();
  const dialog = page.getByRole("dialog");
  if (note) await dialog.locator("textarea").first().fill(note);
  await dialog.getByRole("button", { name: "执行", exact: true }).click();
}

test("同一张工单由七角色交接，核对库存、签收、财务与数据权限", async ({ context }, info) => {
  const tabs = await loginTabs(context, accounts);
  const admin = tabs.get("admin")!;
  const customerService = tabs.get("cs01")!;
  const tech = tabs.get("tech01")!;
  const manager = tabs.get("manager")!;
  const finance = tabs.get("fin01")!;
  const warehouse = tabs.get("wh01")!;
  const quality = tabs.get("qc01")!;
  const adminApi = await apiContext(admin);
  const financeApi = await apiContext(finance);
  const warehouseApi = await apiContext(warehouse);
  const otherBranchApi = await apiContext(tabs.get("cs02")!);
  const branchManagerApi = await apiContext(tabs.get("mgr02")!);
  const techApi = await apiContext(tech);
  try {
    await test.step("管理员查实际员工角色，财务不可打开管理页", async () => {
      await admin.goto("/system/users");
      await expect(admin.getByRole("row").filter({ hasText: "fin01" })).toContainText("财务");
      await expect(admin.getByRole("row").filter({ hasText: "wh01" })).toContainText("仓管");
      await admin.screenshot({ path: info.outputPath("admin-staff.png") });
      await finance.goto("/system/users");
      await expect(finance.getByRole("heading", { name: "财务工作台", exact: true })).toBeVisible();
      await expect(finance.getByRole("heading", { name: "员工账户", exact: true })).toHaveCount(0);
      expect((await financeApi.get("/api/admin/users")).status()).toBe(403);
    });

    const suffix = uniqueSuffix();
    const orderId = await test.step("客服在页面建一张有明确适配型号的维修单", async () => {
      await customerService.goto("/orders");
      await customerService.getByRole("button", { name: "新建维修单", exact: true }).click();
      const dialog = customerService.getByRole("dialog");
      await dialog.getByRole("button", { name: "新客户", exact: true }).click();
      for (const [name, text] of Object.entries({ name: "多角色验收客户", phone: `139${suffix.slice(0, 8)}`,
        brand: "DemoWorks", model: "Pocket 6", sn: `ROLE-${suffix}`, fault: "充电后续航异常，需要检查电池" })) {
        await dialog.locator(`#create-${name}`).fill(text);
      }
      await dialog.getByRole("combobox", { name: /^设备类型/ }).selectOption("PHONE");
      await expect(dialog.getByText(/正在核对型号目录/)).toHaveCount(0);
      await dialog.getByRole("button", { name: "建单", exact: true }).click();
      await customerService.waitForURL(/\/orders\/\d+$/);
      return Number(new URL(customerService.url()).pathname.split("/").at(-1));
    });
    const detail = () => orderDetail(adminApi, orderId);
    const status = (code: number) => expect.poll(async () => (await detail()).statusCode).toBe(code);
    await status(10);

    await test.step("跨网点权限与同网点技师的诊断入口", async () => {
      expect((await otherBranchApi.get(`/api/orders/${orderId}`)).status()).toBe(403);
      expect((await branchManagerApi.get(`/api/orders/${orderId}`)).status()).toBe(200);
      await inOrder(tech, orderId);
      await action(tech, "开始检测");
      await status(20);
      await tech.getByRole("tab", { name: "诊断与维修", exact: true }).click();
      await tech.locator("#dx-fault").fill("电池续航异常");
      await tech.locator("#dx-symptom").fill("充满后短时间电量下降");
      await tech.locator("#dx-action").fill("检测电池容量并更换同型号电池");
      await tech.getByRole("button", { name: "正式提交诊断", exact: true }).click();
      await expect.poll(async () => (await detail()).currentDiagnosis).toMatchObject({ revisionNo: 1 });
      await tech.screenshot({ path: info.outputPath("technician-diagnosis.png") });
    });

    await test.step("经理保修裁决、技术人员提交诊断", async () => {
      await inOrder(manager, orderId);
      await manager.getByRole("button", { name: "评估保修资格", exact: true }).click();
      await manager.getByRole("combobox", { name: "人工裁决", exact: true }).selectOption("OUT_OF_WARRANTY");
      await manager.getByRole("textbox", { name: "裁决理由", exact: true }).fill("验收模拟购机凭证与质保期限不符，按保外送修。");
      await manager.getByRole("button", { name: "保存保修裁决", exact: true }).click();
      await expect.poll(async () => (await detail()).warrantyStatus).toBe(2);
      await manager.screenshot({ path: info.outputPath("manager-warranty.png") });
      await inOrder(tech, orderId, "诊断与维修");
      await action(tech, "提交诊断");
      await status(30);
    });

    const catalog = await value<{ records: { partId: number; code: string; selectable: boolean }[] }>(
      await warehouseApi.get("/api/parts", { params: { orderId, size: 100 } }));
    const part = catalog.records.find(({ code }) => code === "DEMO-PHONE-BATTERY")!;
    expect(part?.selectable).toBe(true);

    await test.step("客服报价、发送，财务复核金额后由客服代录确认", async () => {
      await inOrder(customerService, orderId, "报价与配件");
      const quote = customerService.getByRole("region", { name: "报价写操作" });
      await quote.getByRole("button", { name: "新建报价", exact: true }).click();
      await quote.locator("#q-part").selectOption(String(part.partId));
      await quote.getByRole("button", { name: "加入配件", exact: true }).click();
      await quote.getByRole("button", { name: "保存草稿", exact: true }).click();
      await quote.getByRole("button", { name: "发送给客户", exact: true }).click();
      await expect.poll(async () => (await listQuotes(adminApi, orderId))[0]?.status).toBe("SENT");
      const [sent] = await listQuotes(financeApi, orderId);
      await inOrder(finance, orderId, "报价与配件");
      await expect(finance.getByText(new RegExp(String(sent.amountGross).replace(".", "\\."))).first()).toBeVisible();
      await expect(finance.getByRole("button", { name: "记录客户确认", exact: true })).toHaveCount(0);
      await expect(finance.getByRole("region", { name: "配件台账", exact: true })).toHaveCount(0);
      await expect(finance.getByRole("region", { name: "报价写操作", exact: true })).toHaveCount(0);
      expect((await financeApi.get("/api/parts")).status()).toBe(403);
      await finance.screenshot({ path: info.outputPath("finance-quote.png") });
      await quote.getByRole("button", { name: "记录客户确认", exact: true }).click();
      await customerService.getByRole("button", { name: "确认并开工", exact: true }).click();
      await status(40);
      await customerService.screenshot({ path: info.outputPath("customer-quote-confirmed.png") });
    });

    const stock = async () => {
      const result = await value<{ qtyOnHand: string; qtyReserved: string }>(await warehouseApi.get(`/api/parts/${part.partId}/stock`));
      return { onHand: Number(result.qtyOnHand), reserved: Number(result.qtyReserved) };
    };
    const balance = await stock();
    await test.step("仓管预留，技师核销，实物库存仅在核销时减少", async () => {
      await inOrder(warehouse, orderId, "报价与配件");
      const ledger = warehouse.getByRole("region", { name: "配件台账" });
      await ledger.locator("#pm-part").selectOption(String(part.partId));
      await ledger.locator("#pm-qty").fill("1.00");
      await ledger.getByRole("button", { name: "预留", exact: true }).click();
      await expect.poll(stock).toEqual({ onHand: balance.onHand, reserved: balance.reserved + 1 });
      await warehouse.screenshot({ path: info.outputPath("warehouse-reserved.png") });
      await inOrder(tech, orderId, "报价与配件");
      const technicianLedger = tech.getByRole("region", { name: "配件台账" });
      expect((await identity(tech, "tech01")).perms).not.toContain("part:issue");
      await technicianLedger.locator("#pm-part").selectOption(String(part.partId));
      await expect(technicianLedger.getByRole("button", { name: "预留", exact: true })).toHaveCount(0);
      await technicianLedger.locator("#pm-source").selectOption("ledger");
      await technicianLedger.locator("#pm-part").selectOption(String(part.partId));
      await technicianLedger.locator("#pm-qty").fill("1.00");
      await technicianLedger.getByRole("button", { name: "消耗", exact: true }).click();
      await expect.poll(stock).toEqual({ onHand: balance.onHand - 1, reserved: balance.reserved });
      await action(tech, "完成维修", "已更换电池并完成充放电测试。");
      await status(50);
    });

    await test.step("质检员录入检查项并放行，客服上传签收凭证并交付", async () => {
      await inOrder(quality, orderId, "质检与交付");
      await quality.getByRole("button", { name: "提交质检轮次", exact: true }).click();
      await quality.getByRole("button", { name: "提交本轮质检", exact: true }).click();
      await expect(quality.locator(".qc-panel")).toContainText("最新第 1 轮：通过");
      await quality.getByRole("button", { name: "质检通过（放行）", exact: true }).click();
      await quality.getByRole("button", { name: "确认通过", exact: true }).click();
      await status(60);
      await quality.screenshot({ path: info.outputPath("quality-passed.png") });
      const [confirmed] = await listQuotes(adminApi, orderId);
      await inOrder(customerService, orderId);
      await customerService.getByRole("button", { name: "交付签收", exact: true }).click();
      const dialog = customerService.getByRole("dialog");
      await dialog.locator('input[type="file"]').setInputFiles({ name: "验收签收.png", mimeType: "image/png", buffer: png });
      await expect(dialog.getByText("上传成功。")).toBeVisible();
      await dialog.locator("#deliver-name").fill("多角色验收签收人");
      await dialog.locator("#deliver-phone").fill(`139${suffix.slice(0, 8)}`);
      await dialog.locator("#deliver-paid").fill(String(confirmed.amountGross));
      await dialog.getByRole("button", { name: "确认交付", exact: true }).click();
      await status(70);
      expect(await detail()).toMatchObject({ receiverName: "多角色验收签收人" });
      await customerService.screenshot({ path: info.outputPath("customer-delivered.png") });
    });

    await test.step("财务审批、客服受退款权限限制，管理员按审批结果结案", async () => {
      const afterSales = await value<{ caseId: number }>(await adminApi.post("/api/after-sales-cases", {
        headers: { "Idempotency-Key": `role-refund-${suffix}` },
        data: { orderId, type: "REFUND", reason: "多角色验收退款审批", refundAmount: "1.00", requestId: `role-refund-${suffix}` }
      }));
      const approval = { bizType: 3, bizId: afterSales.caseId, decision: "APPROVED", comment: "验收核对：退款金额与实收一致" };
      const csApi = await apiContext(customerService);
      try {
        expect((await csApi.post("/api/approvals", { data: approval })).status()).toBe(403);
      } finally {
        await csApi.dispose();
      }
      await inOrder(admin, orderId, "售后");
      const refund = admin.locator(".as-item").filter({ hasText: "多角色验收退款审批" });
      await expect(refund.getByRole("button", { name: "通过退款审批", exact: true })).toHaveCount(0);
      await inOrder(finance, orderId, "售后");
      const financeRefund = finance.locator(".as-item").filter({ hasText: "多角色验收退款审批" });
      await expect(financeRefund).toContainText("等待财务审批");
      await financeRefund.getByRole("button", { name: "驳回退款审批", exact: true }).click();
      await finance.getByLabel("拒绝原因").fill("验收先检查驳回状态回读");
      await finance.getByRole("dialog").getByRole("button", { name: "确认", exact: true }).click();
      await expect(financeRefund).toContainText("退款审批已驳回");
      await financeRefund.getByRole("button", { name: "通过退款审批", exact: true }).click();
      await finance.getByLabel("审批说明").fill(approval.comment);
      await finance.getByRole("dialog").getByRole("button", { name: "确认", exact: true }).click();
      await expect(financeRefund).toContainText("退款审批已通过");
      await finance.screenshot({ path: info.outputPath("finance-refund-case.png") });
      await inOrder(admin, orderId, "售后");
      const list = await value<{ caseId: number; approvedRefundId: number }[]>(
        await adminApi.get(`/api/after-sales-cases/by-order/${orderId}`)
      );
      const recorded = list.find(item => item.caseId === afterSales.caseId);
      expect(recorded?.approvedRefundId).toBeGreaterThan(0);
      await refund.getByRole("button", { name: "受理", exact: true }).click();
      await admin.getByRole("dialog").getByRole("button", { name: "确认", exact: true }).click();
      await expect(refund).toContainText("处理中");
      await inOrder(customerService, orderId, "售后");
      const staffRefund = customerService.locator(".as-item").filter({ hasText: "多角色验收退款审批" });
      await expect(staffRefund.getByRole("button", { name: "关闭", exact: true })).toHaveCount(0);
      await expect(staffRefund).toContainText("请联系管理员完成退款结案。");
      await refund.getByRole("button", { name: "关闭", exact: true }).click();
      await admin.locator("#as-close").fill("已核对财务审批并完成测试结案");
      await expect(admin.getByRole("dialog")).toContainText("本次结案将引用已通过的退款审批");
      await admin.getByRole("button", { name: "确认关闭", exact: true }).click();
      await expect(refund).toContainText("已关闭");
      await status(70);
      await info.attach("验收工单", { body: JSON.stringify({ orderId, approvalId: recorded?.approvedRefundId, stockBefore: balance, stockAfter: await stock() }), contentType: "application/json" });
    });

    await Promise.all([...tabs].map(([user, page]) => identity(page, user)));
    expect((await techApi.get("/api/admin/users")).status()).toBe(403);
  } finally {
    await Promise.all([adminApi, financeApi, warehouseApi, otherBranchApi, branchManagerApi, techApi].map((api) => api.dispose()));
  }
});
