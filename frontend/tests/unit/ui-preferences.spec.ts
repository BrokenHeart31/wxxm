import { beforeEach, describe, expect, it } from "vitest";
import { createPinia, setActivePinia } from "pinia";
import { useUiStore } from "@/stores/ui";

describe("ui preferences", () => {
  beforeEach(() => {
    localStorage.clear();
    delete document.documentElement.dataset.reducedMotion;
    setActivePinia(createPinia());
  });

  it("减少动态效果持久化，并同步为 html 数据属性供 CSS/3D 读取", () => {
    const ui = useUiStore();
    expect(ui.reducedMotion).toBe(false);
    ui.setReducedMotion(true);
    expect(ui.reducedMotion).toBe(true);
    expect(localStorage.getItem("wxxm.ui.reducedMotion")).toBe("1");
    expect(document.documentElement.dataset.reducedMotion).toBe("true");
    ui.setReducedMotion(false);
    expect(localStorage.getItem("wxxm.ui.reducedMotion")).toBe("0");
    expect(document.documentElement.dataset.reducedMotion).toBe("false");
  });
});
