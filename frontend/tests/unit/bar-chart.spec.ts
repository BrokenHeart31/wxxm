import { describe, expect, it } from "vitest";
import { mount } from "@vue/test-utils";
import BarChart from "@/components/ui/BarChart.vue";

describe("BarChart", () => {
  it("每个数据点都有文字值，图形带可读的 aria-label", () => {
    const wrapper = mount(BarChart, {
      props: {
        title: "状态分布",
        unit: "单",
        data: [
          { label: "已受理", value: 2, tone: "neutral" },
          { label: "维修中", value: 5, tone: "primary" }
        ]
      }
    });
    expect(wrapper.findAll(".chart__bar")).toHaveLength(2);
    expect(wrapper.text()).toContain("2");
    expect(wrapper.text()).toContain("5");
    expect(wrapper.find("[role='img']").attributes("aria-label")).toContain("维修中 5单");
  });
});
