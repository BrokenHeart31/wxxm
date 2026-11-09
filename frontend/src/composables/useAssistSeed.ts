import { watch, type Ref } from "vue";

/**
 * 外部带入的预填问题（设备结构图 → 智能助手，`P1-6`）。
 *
 * <p>{@code nonce} 用于区分"同一个问题又被点了一次"：只比较文本时，技师重复点击同一部件
 * 不会触发预填（看起来像坏了）。
 */
export interface AssistSeed {
  text: string;
  nonce: number;
}

/**
 * 把 `seed` 落到一个输入框 ref 上（**只预填，不发送**）。
 *
 * <p><b>为什么必须 `immediate: true`</b>：这正是 P1-6 的断链根因。
 * 父组件在同一 tick 里"设置 seed + 切换 tab"，子组件是被 `v-if` **新建**出来的，
 * 挂载时 `seed` 已经非空；非 immediate 的 `watch` 只在**后续变化**时触发，
 * 于是新建的子组件永远收不到那一次预填。
 *
 * <p>不用事件总线/全局 store：预填是**父子之间的显式契约**，
 * 走 prop + composable 才能被类型检查与单测覆盖（`tests/unit/assist-seed.spec.ts`）。
 *
 * @param seed     来源（务必传 getter：`() => props.seed`）
 * @param question 目标输入框
 */
export function useAssistSeed(
  seed: () => AssistSeed | null | undefined,
  question: Ref<string>
): void {
  watch(
    seed,
    (value) => {
      if (value && value.text) {
        question.value = value.text;
      }
    },
    { immediate: true }
  );
}
