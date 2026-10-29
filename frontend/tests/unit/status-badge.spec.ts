import { describe, expect, it } from "vitest";
import { mount } from "@vue/test-utils";
import StatusBadge from "@/components/ui/StatusBadge.vue";

describe("StatusBadge", () => {
  it("同时输出文字与语义色调，不只靠颜色", () => {
    const wrapper = mount(StatusBadge, { props: { label: "待客户确认", tone: "warning" } });
    expect(wrapper.text()).toContain("待客户确认");
    expect(wrapper.classes()).toContain("badge--warning");
    expect(wrapper.find(".dot").exists()).toBe(true);
  });

  it("dot=false 时不渲染色点", () => {
    const wrapper = mount(StatusBadge, { props: { label: "已交付", tone: "success", dot: false } });
    expect(wrapper.find(".dot").exists()).toBe(false);
  });
});
