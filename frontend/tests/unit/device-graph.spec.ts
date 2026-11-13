import { describe, expect, it } from "vitest";
import { describeDeviceGraphGap, inferDeviceType, matchDeviceFamily } from "@/device-graph/catalog";

/**
 * P6 设备结构图选择逻辑（`T-P621` / P1-5）。
 *
 * <p>核心不变量：**品牌不能覆盖设备类型**。
 * 反例（三轮审测实测）：`Apple / iPad Pro 12.9` 与 `Apple / Watch Series 9` 都被
 * 品牌兜底成手机族并渲染手机正面图——技师据此会去找不存在的部件。
 */
describe("设备类型优先匹配", () => {
  it("iPhone 命中手机族", () => {
    const match = matchDeviceFamily("Apple", "iPhone 15 Pro");
    expect(match?.family.deviceType).toBe("PHONE");
    expect(match?.family.modelFamily).toBe("PHONE-GENERIC");
  });

  it("Android 手机命中手机族（型号片段）", () => {
    expect(matchDeviceFamily("Xiaomi", "Xiaomi 14")?.family.deviceType).toBe("PHONE");
    expect(matchDeviceFamily("HUAWEI", "Mate 60 Pro")?.family.deviceType).toBe("PHONE");
  });

  it("品牌只在唯一覆盖一个类型时才用于兜底", () => {
    // Samsung 不在任何 modelPatterns 里，但只出现在手机族的 brandPatterns；
    // 类型由品牌唯一覆盖推出，族匹配再落到同类型的品牌兜底。
    const match = matchDeviceFamily("Samsung", "Mystery A54");
    expect(match?.family.deviceType).toBe("PHONE");
    expect(match?.matchedOn).toContain("品牌");
  });

  it("iPad 命中平板族，不会被 apple 兜底成手机", () => {
    const match = matchDeviceFamily("Apple", "iPad Pro 12.9");
    expect(match?.family.modelFamily).toBe("TABLET-GENERIC");
    expect(match?.family.deviceType).toBe("TABLET");
    expect(inferDeviceType("Apple", "iPad Pro 12.9")).toBe("TABLET");
  });

  it("Apple Watch 不命中任何结构图", () => {
    expect(matchDeviceFamily("Apple", "Watch Series 9")).toBeNull();
    expect(inferDeviceType("Apple", "Watch Series 9")).toBe("WEARABLE");
    expect(describeDeviceGraphGap("Apple", "Watch Series 9").reason).toContain("手表");
  });

  it("Android 平板同样命中平板族（品牌不得跨类型）", () => {
    for (const [brand, model] of [
      ["Xiaomi", "Xiaomi Pad 6"],
      ["小米", "小米平板 6 Pro"],
      ["HUAWEI", "MatePad 11"],
      ["Samsung", "Galaxy Tab S9"]
    ] as const) {
      const match = matchDeviceFamily(brand, model);
      expect(match?.family.modelFamily, `${brand} ${model}`).toBe("TABLET-GENERIC");
      expect(inferDeviceType(brand, model), `${brand} ${model}`).toBe("TABLET");
    }
  });

  it("笔记本命中笔记本族（ThinkPad 不被当成平板）", () => {
    for (const [brand, model] of [
      ["Apple", "MacBook Pro 14"],
      ["Lenovo", "ThinkPad X1 Carbon"],
      ["Microsoft", "Windows 笔记本 15"],
      ["HUAWEI", "MateBook X Pro"]
    ] as const) {
      const match = matchDeviceFamily(brand, model);
      expect(match?.family.deviceType, `${brand} ${model}`).toBe("LAPTOP");
      expect(inferDeviceType(brand, model), `${brand} ${model}`).toBe("LAPTOP");
    }
  });

  it("未识别设备显示暂无结构图", () => {
    expect(matchDeviceFamily("Zzz", "Unknown-X1")).toBeNull();
    expect(inferDeviceType("Zzz", "Unknown-X1")).toBe("UNKNOWN");
  });

  it("型号为空时不按品牌猜类型", () => {
    expect(matchDeviceFamily("Apple", "")).toBeNull();
    expect(inferDeviceType("Apple", "")).toBe("UNKNOWN");
    // 跨类型品牌（Apple 同时是手机与笔记本）即使型号乱七八糟也不能猜
    expect(matchDeviceFamily("Apple", "Mystery-X")).toBeNull();
    expect(inferDeviceType("Apple", "Mystery-X")).toBe("UNKNOWN");
  });

  it("品牌为空但型号可识别时仍按型号匹配", () => {
    expect(matchDeviceFamily("", "iPhone 13")?.family.deviceType).toBe("PHONE");
    expect(matchDeviceFamily(null, "MacBook Air")?.family.deviceType).toBe("LAPTOP");
  });

  it("品牌与型号都为空时不做任何匹配", () => {
    expect(matchDeviceFamily("", "")).toBeNull();
    expect(inferDeviceType(null, null)).toBe("UNKNOWN");
  });

  it("显式声明的类型优先于文本推断（为将来 device_type 列预留）", () => {
    expect(inferDeviceType("Apple", "iPad Pro", "LAPTOP")).toBe("LAPTOP");
    expect(inferDeviceType("Apple", "MacBook Pro", "PHONE")).toBe("PHONE");
  });

  it("每个结构族的 deviceType 与其部件语义一致（手机族不出现笔记本部件）", () => {
    const phone = matchDeviceFamily("Apple", "iPhone 15");
    const laptop = matchDeviceFamily("Apple", "MacBook Pro");
    expect(phone?.family.views.flatMap((v) => v.components).map((c) => c.id)).not.toContain("keyboard");
    expect(laptop?.family.views.flatMap((v) => v.components).map((c) => c.id)).not.toContain("battery-pack");
  });
});
