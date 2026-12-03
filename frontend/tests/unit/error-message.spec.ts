import { describe, expect, it } from "vitest";
import { ApiError, ForbiddenError, NetworkError, errorMessage } from "@/api/errors";

describe("业务错误的操作、原因和后续处理", () => {
  it.each([
    ["建立维修单", 400, "device.sn 不得包含空白字符", "设备序列号 不得包含空白字符"],
    ["保存诊断", 400, "payload.symptom 必填", "故障现象 必填"],
    ["保存保修裁决", 4107, "缺少有效审批", "有审批权限的人员"],
    ["发送报价", 4105, "报价已失效", "负责报价的人员"],
    ["提交质检", 4103, "必检项未录全", "必检项未录全"],
    ["登记交付", 400, "payload.signatureAttachmentId 必填", "签收凭证 必填"],
    ["查询设备档案", 400, "purchaseDate 不得晚于今天", "购买日期 不得晚于今天"],
    ["保存系统设置", 4103, "设置尚未生效", "设置尚未生效"]
  ])("说明%s为何失败", (operation, code, raw, expected) => {
    const message = errorMessage(new ApiError(code, 200, raw), { operation });
    expect(message).toContain(`${operation}未完成`);
    expect(message).toContain(expected);
    expect(message).not.toMatch(/payload\.|device\./);
  });

  it("退回状态显示待客户确认，并指向有权处理的人", () => {
    const error = new ApiError(4101, 200, "订单当前状态（30）不允许退回配件", {
      reason: "PART_MOVEMENT_STATUS", statusCode: 30
    });
    const message = errorMessage(error, { operation: "退回配件", write: true });
    expect(message).toContain("待客户确认");
    expect(message).toContain("服务经理");
    expect(message).not.toContain("30");
  });

  it("预留库存不足展示服务端可用量", () => {
    const message = errorMessage(new ApiError(4201, 200, "库存不足", { available: "2.00" }), { operation: "预留配件" });
    expect(message).toContain("当前可用 2.00");
    expect(message).toContain("核对配件和数量");
  });

  it("权限和请求结果不明给出不同指引", () => {
    expect(errorMessage(new ForbiddenError("缺少 part:reserve"), { operation: "预留配件", permission: "请联系库存人员。" }))
      .toBe("预留配件未完成。请联系库存人员。");
    expect(errorMessage(new NetworkError(), { operation: "登记交付", write: true }))
      .toContain("先刷新相关记录核对结果");
  });

  it("屏蔽异常、SQL 和裸 HTTP 状态", () => {
    for (const message of ["系统失败 SQLException: SELECT * FROM device", "HTTP 503 /api/orders", "内部错误\n at org.wxxm.Foo"]) {
      const context = { operation: "保存设备资料", write: true };
      expect(errorMessage(new ApiError(500, 500, message), context)).not.toContain(message);
      expect(errorMessage(new ApiError(400, 400, message), context)).not.toContain(message);
    }
  });
});
