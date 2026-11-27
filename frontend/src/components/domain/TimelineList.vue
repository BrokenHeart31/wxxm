<script setup lang="ts">
import type { TimelineItem } from "@/api/types";
import { actorLabel } from "@/utils/format";
import { formatDateTime, warrantyLabel } from "@/utils/format";
import { statusMeta } from "@/utils/orderStatus";
import EmptyState from "@/components/ui/EmptyState.vue";

defineProps<{ items: TimelineItem[] }>();

const ACTION_LABELS: Record<string, string> = {
  ORDER_CREATE: "建单受理",
  START_DIAGNOSIS: "开始诊断",
  SUBMIT_DIAGNOSIS: "提交诊断",
  CONFIRM_QUOTE: "确认报价",
  COMPLETE_REPAIR: "维修完成",
  PASS_QC: "质检通过",
  DELIVER: "交付签收",
  QC_RETURN: "质检退回",
  REQUEST_MORE_DIAGNOSIS: "要求补充诊断",
  ROLLBACK_STEP: "回退一步",
  NFF_CLOSE: "NFF 异常结案",
  REFUSE_REPAIR: "客户拒修",
  CANCEL_EARLY: "撤单",
  CANCEL_DIAGNOSING: "诊断阶段撤单",
  QUOTE_SEND: "发送报价",
  QUOTE_REJECT: "客户拒绝报价",
  WARRANTY_DECISION: "保修裁决",
  FIELD_UPDATE: "字段变更"
};

const EVENT_LABELS: Record<number, string> = {
  1: "正向流转",
  2: "退回",
  3: "回退",
  4: "异常结案",
  5: "售后事件",
  6: "字段变更"
};

const TONE: Record<number, string> = { 1: "primary", 2: "warning", 3: "neutral", 4: "danger", 5: "info", 6: "neutral" };

function actionLabel(action: string): string {
  return ACTION_LABELS[action] ?? action;
}
</script>

<template>
  <EmptyState v-if="items.length === 0" title="暂无时间线记录" description="建单后会产生第一条流水；当前工单没有可展示的状态记录。" />
  <ol v-else class="timeline">
    <li v-for="item in items" :key="item.id" class="timeline__item" :class="`timeline__item--${TONE[item.eventType] ?? 'neutral'}`">
      <span class="timeline__marker" aria-hidden="true" />
      <div class="timeline__content">
        <div class="timeline__head">
          <strong class="timeline__action">{{ actionLabel(item.action) }}</strong>
          <span class="timeline__event">{{ EVENT_LABELS[item.eventType] ?? `事件 ${item.eventType}` }}</span>
          <time class="timeline__time mono" :datetime="item.operatedAt">{{ formatDateTime(item.operatedAt) }}</time>
        </div>
        <p class="timeline__transition">
          <template v-if="item.warrantyChange">{{ warrantyLabel(item.warrantyChange.from).label }} → {{ warrantyLabel(item.warrantyChange.to).label }}</template>
          <template v-else>
            <template v-if="item.fromStatus !== null">{{ statusMeta(item.fromStatus).label }} → </template>
            <template v-if="item.toStatus !== null">{{ statusMeta(item.toStatus).label }}</template>
          </template>
        </p>
        <p v-if="item.reason" class="timeline__reason">原因：{{ item.reason }}</p>
        <p class="timeline__meta">
          操作人
          <span
            class="mono"
            :title="item.operatorName ? '当前名称（读取时关联，非操作时快照）' : item.operator"
            data-testid="actor"
          >{{ actorLabel(item.operator, item.operatorName, item.operatorActive) }}</span>
          <template v-if="item.requestId"> · 请求 <span class="mono" :title="item.requestId">{{ item.requestId }}</span></template>
        </p>
      </div>
    </li>
  </ol>
</template>

<style scoped>
.timeline { display: flex; flex-direction: column; }
.timeline__item { position: relative; display: grid; grid-template-columns: 20px 1fr; gap: var(--space-4); padding-bottom: var(--space-5); }
.timeline__item::before { content: ""; position: absolute; left: 9px; top: 18px; bottom: 0; width: 1px; background: var(--color-border); }
.timeline__item:last-child::before { display: none; }
.timeline__marker { width: 9px; height: 9px; margin: 7px auto 0; border-radius: 50%; background: var(--color-neutral); box-shadow: 0 0 0 4px var(--color-neutral-soft); z-index: 1; }
.timeline__item--primary .timeline__marker { background: var(--color-primary); box-shadow: 0 0 0 4px var(--color-primary-soft); }
.timeline__item--warning .timeline__marker { background: var(--color-warning); box-shadow: 0 0 0 4px var(--color-warning-soft); }
.timeline__item--danger .timeline__marker { background: var(--color-danger); box-shadow: 0 0 0 4px var(--color-danger-soft); }
.timeline__item--info .timeline__marker { background: var(--color-info); box-shadow: 0 0 0 4px var(--color-info-soft); }
.timeline__content { padding-bottom: var(--space-2); min-width: 0; }
.timeline__head { display: flex; align-items: baseline; gap: var(--space-3); flex-wrap: wrap; }
.timeline__action { font-size: var(--text-sm); }
.timeline__event { color: var(--color-text-tertiary); font-size: 10px; }
.timeline__time { margin-left: auto; color: var(--color-text-tertiary); font-size: 10px; }
.timeline__transition { margin-top: var(--space-1); color: var(--color-text-secondary); font-size: var(--text-xs); }
.timeline__reason { margin-top: var(--space-2); padding: var(--space-2) var(--space-3); background: var(--color-surface-sunken); border-left: 2px solid var(--color-border-strong); color: var(--color-text-secondary); font-size: var(--text-xs); }
.timeline__meta { margin-top: var(--space-2); color: var(--color-text-tertiary); font-size: 10px; }
</style>
