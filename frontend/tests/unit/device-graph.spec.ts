import { describe, expect, it } from "vitest";
import { matchDeviceFamily } from "@/device-graph/catalog";

describe("已确认类型决定二维结构", () => {
  it.each([
    ["PHONE", "PHONE-GENERIC"],
    ["TABLET", "TABLET-GENERIC"],
    ["LAPTOP", "LAPTOP-GENERIC"]
  ] as const)("%s 使用对应结构及可打开的默认视图", (kind, familyName) => {
    const match = matchDeviceFamily(kind);
    expect(match?.family.deviceType).toBe(kind);
    expect(match?.family.modelFamily).toBe(familyName);
    expect(match?.family.views.map((view) => view.viewId)).toContain(match?.defaultViewId);
  });

  it("旧档案缺类型时不展示模板", () => {
    expect(matchDeviceFamily(null)).toBeNull();
    expect(matchDeviceFamily()).toBeNull();
  });

  it("手机结构中没有电脑专用部件", () => {
    const ids = matchDeviceFamily("PHONE")?.family.views.flatMap((view) => view.components.map((item) => item.id));
    expect(ids).not.toContain("keyboard");
    expect(ids).toContain("display");
  });
});
