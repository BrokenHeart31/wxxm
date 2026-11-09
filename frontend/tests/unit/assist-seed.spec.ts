import { describe, expect, it } from "vitest";
import { nextTick, ref } from "vue";
import { useAssistSeed, type AssistSeed } from "@/composables/useAssistSeed";

/**
 * 设备结构图 → 智能助手的预填契约（`P1-6`）。
 *
 * <p>被修复的缺陷：父组件把 `seed` 传给不声明该 prop 的组件（Vue 静默丢弃），
 * 且下游 `watch` 没开 `immediate`——子组件在"设置 seed + 切 tab"的同一 tick 被新建，
 * 挂载时 seed 已非空，但 watch 永远等不到"变化"，输入框一直是空的。
 */
describe("useAssistSeed", () => {
  it("挂载时 seed 已存在 → 立即预填（immediate 的关键作用）", () => {
    const seeded = ref<AssistSeed | null>({ text: "显示屏总成 排查", nonce: 1 });
    const question = ref("");
    useAssistSeed(() => seeded.value, question);
    expect(question.value).toBe("显示屏总成 排查");
  });

  it("挂载后再带入新问题 → 覆盖输入框", async () => {
    const seeded = ref<AssistSeed | null>(null);
    const question = ref("");
    useAssistSeed(() => seeded.value, question);
    expect(question.value).toBe("");

    seeded.value = { text: "电池总成 排查", nonce: 2 };
    await nextTick();
    expect(question.value).toBe("电池总成 排查");
  });

  it("同一个部件再次点击（nonce 变、文本同）也要重新写入", async () => {
    const question = ref("技师手动改过的内容");
    const seeded = ref<AssistSeed | null>({ text: "主板", nonce: 1 });
    useAssistSeed(() => seeded.value, question);
    question.value = "技师手动改过的内容";

    seeded.value = { text: "主板", nonce: 2 };
    await nextTick();
    expect(question.value).toBe("主板");
  });

  it("seed 为空时不覆盖用户已输入的内容", async () => {
    const seeded = ref<AssistSeed | null>(null);
    const question = ref("用户自己的问题");
    useAssistSeed(() => seeded.value, question);
    await nextTick();
    expect(question.value).toBe("用户自己的问题");
  });

  it("只预填不发送：composable 不产生任何副作用（无调用、无清空）", () => {
    const seeded = ref<AssistSeed | null>({ text: "摄像头", nonce: 1 });
    const question = ref("");
    useAssistSeed(() => seeded.value, question);
    // 文本原样保留在输入框；没有"已发送"标记、没有清空
    expect(question.value).toBe("摄像头");
  });
});
