import { describe, expect, it } from "vitest";
import { buildActionPayload, actionMeta } from "@/utils/orderStatus";

/**
 * 动作抽屉的载荷组装（`T-P714`）。
 *
 * <p>锁死一条曾经真实踩过的坑：`<select>` 的 value 是字符串 `"3"`，
 * 后端 `JsonBody.intOrNull` 只认 JSON 数字，于是撤销工单在最后一步报
 * "cancelReasonCode 必须是整数"——界面上完全看不出原因。
 */
describe("动作载荷组装", () => {
  it("取消原因码以数字发送，不再是字符串", () => {
    const meta = actionMeta("CANCEL_EARLY");
    const payload = buildActionPayload(
      meta,
      { reason: "客户改去官方售后", cancelReasonCode: "3" },
      { secondConfirm: true }
    );
    expect(payload.cancelReasonCode).toBe(3);
    expect(typeof payload.cancelReasonCode).toBe("number");
    expect(payload.reason).toBe("客户改去官方售后");
    expect(payload.secondConfirm).toBe(true);
  });

  it("空值与未勾选不进入载荷（后端会按必填拦截，而不是收到空串）", () => {
    const meta = actionMeta("CANCEL_DIAGNOSING");
    const payload = buildActionPayload(meta, { reason: "  ", cancelReasonCode: "" }, {});
    expect(payload).toEqual({});
  });

  it("普通文本字段保持字符串，数字字段转数字", () => {
    const meta = actionMeta("ROLLBACK_STEP");
    const payload = buildActionPayload(meta, { reason: "客户要求重新报价" }, {});
    expect(payload.reason).toBe("客户要求重新报价");

    const numericMeta = {
      ...meta!,
      fields: [
        { name: "expectedVersion", label: "版本", kind: "number" as const, required: true },
        { name: "alias", label: "别名", kind: "text" as const, required: false }
      ]
    };
    const mixed = buildActionPayload(numericMeta, { expectedVersion: "7", alias: "v7" }, {});
    expect(mixed.expectedVersion).toBe(7);
    expect(mixed.alias).toBe("v7");
  });

  it("未选动作时返回空载荷", () => {
    expect(buildActionPayload(null, { reason: "x" }, {})).toEqual({});
  });
});
