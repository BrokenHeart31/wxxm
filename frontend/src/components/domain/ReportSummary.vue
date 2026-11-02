<script setup lang="ts">
import { computed } from "vue";
import { formatMoney } from "@/utils/format";

/**
 * 维修报告的**可读文本替代**（`T-P312`）。
 *
 * <p>为什么需要它：报告正文在 `sandbox=""` 的 iframe 里渲染（安全隔离，不能也不该放开），
 * 但隔离框对两类用户等于空白 —— ① 读屏用户（部分读屏器不会进入隔离框）；
 * ② 只能拿到页面结构的自动化工具（`axe` 无法注入空 sandbox 的 iframe）。
 *
 * <p>因此这里用**同一份 `snapshot`** 渲染一份纯文本要点：它与 iframe 里的版式原件同源，
 * 不是"另写一份数据"，也不是给自动化工具看的空壳。
 */
const props = defineProps<{ snapshot: unknown }>();

type Dict = Record<string, unknown>;

function asDict(value: unknown): Dict | null {
  return value && typeof value === "object" && !Array.isArray(value) ? (value as Dict) : null;
}

function asArray(value: unknown): Dict[] {
  return Array.isArray(value) ? value.map(asDict).filter((item): item is Dict => item !== null) : [];
}

function text(source: Dict | null, key: string): string {
  const value = source?.[key];
  if (value === null || value === undefined || value === "") {
    return "—";
  }
  return String(value);
}

/** 金额单独走一遍：缺值时显示「—」，不能把占位符包成「¥ —」。 */
function money(source: Dict | null, key: string): string {
  const value = source?.[key];
  if (value === null || value === undefined || value === "") {
    return "—";
  }
  return formatMoney(String(value));
}

const root = computed(() => asDict(props.snapshot) ?? {});
const diagnosis = computed(() => asDict(root.value.diagnosis));
const quote = computed(() => asDict(root.value.quote));
const qc = computed(() => asDict(root.value.qc));
const delivery = computed(() => asDict(root.value.delivery));
const parts = computed(() => asArray(root.value.parts));
const qcItems = computed(() => asArray(qc.value?.items));

const hasDiagnosis = computed(() => diagnosis.value !== null && Object.keys(diagnosis.value).length > 0);
const hasQuote = computed(() => quote.value !== null && Object.keys(quote.value).length > 0);
const hasQc = computed(() => qc.value !== null && Object.keys(qc.value).length > 0);
const hasDelivery = computed(() => delivery.value !== null && Object.keys(delivery.value).length > 0);
</script>

<template>
  <section class="summary" aria-labelledby="report-summary-title">
    <h3 id="report-summary-title" class="summary__title">报告要点（文字版）</h3>
    <p class="summary__lead">与下方版式原件同源（同一份快照），供读屏与小屏阅读；版式差异以原件为准。</p>

    <dl class="summary__grid">
      <div><dt>报告号</dt><dd class="mono">{{ text(root, "reportNo") }}</dd></div>
      <div><dt>版本</dt><dd class="mono">V{{ text(root, "versionNo") }}</dd></div>
      <div><dt>模板</dt><dd>{{ text(root, "templateCode") }} / {{ text(root, "templateVersion") }}</dd></div>
      <div><dt>生成时间</dt><dd>{{ text(root, "generatedAt") }}</dd></div>
      <div><dt>工单号</dt><dd class="mono">{{ text(root, "orderNo") }}</dd></div>
      <div><dt>设备</dt><dd>{{ text(root, "deviceBrand") }} {{ text(root, "deviceModel") }}</dd></div>
      <div><dt>序列号</dt><dd class="mono">{{ text(root, "deviceSn") }}</dd></div>
      <div><dt>维修说明</dt><dd>{{ text(root, "repairNote") }}</dd></div>
    </dl>

    <section v-if="hasDiagnosis" class="summary__block">
      <h4>诊断</h4>
      <dl class="summary__grid">
        <div><dt>故障类型</dt><dd class="mono">{{ text(diagnosis, "faultType") }}</dd></div>
        <div><dt>结论</dt><dd>{{ text(diagnosis, "result") }}</dd></div>
        <div class="summary__wide"><dt>故障现象</dt><dd>{{ text(diagnosis, "symptom") }}</dd></div>
        <div class="summary__wide"><dt>根本原因</dt><dd>{{ text(diagnosis, "rootCause") }}</dd></div>
        <div class="summary__wide"><dt>建议处置</dt><dd>{{ text(diagnosis, "suggestedAction") }}</dd></div>
      </dl>
    </section>

    <section v-if="hasQuote" class="summary__block">
      <h4>报价</h4>
      <dl class="summary__grid">
        <div><dt>折后净额</dt><dd class="mono">{{ money(quote, "amountNet") }}</dd></div>
        <div><dt>税额</dt><dd class="mono">{{ money(quote, "taxAmount") }}</dd></div>
        <div><dt>总额</dt><dd class="mono">{{ money(quote, "amountGross") }}</dd></div>
      </dl>
    </section>

    <section v-if="parts.length > 0" class="summary__block">
      <h4>更换配件</h4>
      <ul class="summary__list">
        <li v-for="(part, index) in parts" :key="index">
          {{ text(part, "name") }} × {{ text(part, "qty") }} {{ text(part, "unit") }}（单价 {{ money(part, "unitPrice") }}）
        </li>
      </ul>
    </section>

    <section v-if="hasQc" class="summary__block">
      <h4>质检（第 {{ text(qc, "roundNo") }} 轮）</h4>
      <p class="summary__line">结论：{{ text(qc, "result") }}</p>
      <ul v-if="qcItems.length > 0" class="summary__list">
        <li v-for="(item, index) in qcItems" :key="index">
          {{ text(item, "checkName") }}：{{ text(item, "conclusion") }}
        </li>
      </ul>
    </section>

    <section v-if="hasDelivery" class="summary__block">
      <h4>交付</h4>
      <dl class="summary__grid">
        <div><dt>交付时间</dt><dd>{{ text(delivery, "deliveredAt") }}</dd></div>
        <div><dt>签收人</dt><dd>{{ text(delivery, "receiverName") }}</dd></div>
        <div><dt>实收</dt><dd class="mono">{{ money(delivery, "paidAmount") }}</dd></div>
        <div><dt>质保至</dt><dd>{{ text(delivery, "warrantyEndAt") }}</dd></div>
      </dl>
    </section>
  </section>
</template>

<style scoped>
.summary { padding: var(--space-4) var(--space-5); border: var(--border-default); border-radius: var(--radius-sm); background: var(--color-surface-sunken); }
.summary__title { font-size: var(--text-sm); font-weight: var(--weight-medium); color: var(--color-text); }
.summary__lead { margin-top: var(--space-1); color: var(--color-text-tertiary); font-size: 10px; }
.summary__grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-3); margin: var(--space-3) 0 0; }
.summary__grid dt { color: var(--color-text-tertiary); font-size: 10px; }
.summary__grid dd { margin: 2px 0 0; color: var(--color-text); font-size: var(--text-xs); overflow-wrap: anywhere; }
.summary__wide { grid-column: 1 / -1; }
.summary__block { margin-top: var(--space-4); padding-top: var(--space-3); border-top: var(--border-default); }
.summary__block h4 { font-size: var(--text-xs); font-weight: var(--weight-medium); color: var(--color-text-secondary); }
.summary__list { margin-top: var(--space-2); display: flex; flex-direction: column; gap: 2px; color: var(--color-text); font-size: var(--text-xs); }
.summary__line { margin-top: var(--space-2); color: var(--color-text); font-size: var(--text-xs); }
@media (max-width: 720px) { .summary__grid { grid-template-columns: 1fr; } }
</style>
