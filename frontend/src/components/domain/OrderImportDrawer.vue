<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { RouterLink } from "vue-router";
import { orderApi, type CreateOrderPayload } from "@/api/endpoints";
import { errorMessage } from "@/api/errors";
import { useUiStore } from "@/stores/ui";
import { newIdempotencyKey, newRequestId } from "@/utils/ids";
import { parseDeviceKind } from "@/utils/deviceKind";
import AppButton from "@/components/ui/AppButton.vue";
import AppDrawer from "@/components/ui/AppDrawer.vue";

/**
 * 批量导入维修单（CSV）。
 *
 * <p><b>为什么不做一个"上传就完事"的按钮</b>：导入的失败方式太多——手机号少一位、
 * 序列号串行、客户姓名带空格。若直接后端批量写，用户只能拿到"第 4 行失败"，
 * 却不知道错在哪。所以这里**先在本地逐行校验并预览**，把错误标在行上，
 * 再逐行提交；每一行独立成败，不会因为第 7 行有问题就把前 6 行回滚。
 *
 * <p><b>为什么逐行提交而不是批量端点</b>：后端只有单条 `POST /orders`（幂等键按单条设计）。
 * 逐行调用能复用同一套校验与幂等，代价是慢一点——50 行的量级可以接受，
 * 换成自造批量接口反而会绕过现有的事务与审计。
 *
 * <p>兼容七列格式，第八列可填写设备类型。
 */
const props = defineProps<{ open: boolean; canCreate: boolean }>();
const emit = defineEmits<{ close: []; imported: [] }>();

const ui = useUiStore();
interface ParsedRow {
  line: number;
  name: string;
  phone: string;
  brand: string;
  model: string;
  sn: string;
  purchaseDate: string;
  faultDesc: string;
  deviceKindText: string;
  error: string | null;
}

type Phase = "input" | "importing" | "done";

interface RowResult {
  line: number;
  ok: boolean;
  orderNo: string;
  message: string;
  orderId: number | null;
}

const MAX_ROWS = 50;

const text = ref("");
const fileName = ref("");
const rows = ref<ParsedRow[]>([]);
const phase = ref<Phase>("input");
const progress = ref({ done: 0, total: 0 });
const results = ref<RowResult[]>([]);
const parseError = ref<string | null>(null);

const validRows = computed(() => rows.value.filter((row) => row.error === null));
const invalidCount = computed(() => rows.value.filter((row) => row.error !== null).length);
const canImport = computed(
  () => props.canCreate && phase.value === "input" && validRows.value.length > 0 && invalidCount.value === 0
);

const TEMPLATE = "客户姓名,手机号,品牌,型号,序列号,购买日期,故障描述,设备类型（可选）\n陈嘉禾,13800000001,Apple 苹果,iPad Air 5,SN2026001,2025-03-01,屏幕右下角出现亮线,平板\n";

watch(
  () => props.open,
  (open) => {
    if (!open) return;
    text.value = "";
    fileName.value = "";
    rows.value = [];
    results.value = [];
    parseError.value = null;
    phase.value = "input";
    progress.value = { done: 0, total: 0 };
  }
);

/** 单个 CSV 行 → 字段数组（支持双引号包裹与 `""` 转义）。 */
function splitCsvLine(line: string): string[] {
  const out: string[] = [];
  let current = "";
  let quoted = false;
  for (let i = 0; i < line.length; i++) {
    const ch = line[i];
    if (quoted) {
      if (ch === '"') {
        if (line[i + 1] === '"') {
          current += '"';
          i++;
        } else {
          quoted = false;
        }
      } else {
        current += ch;
      }
      continue;
    }
    if (ch === '"') {
      quoted = true;
    } else if (ch === "," || ch === "\t") {
      out.push(current.trim());
      current = "";
    } else {
      current += ch;
    }
  }
  out.push(current.trim());
  return out;
}

function isHeader(cells: string[]): boolean {
  const first = (cells[0] ?? "").toLowerCase();
  const second = (cells[1] ?? "").toLowerCase();
  return first.includes("姓名") || first === "name" || first.includes("客户") || second.includes("手机") || second === "phone";
}

function validateRow(row: ParsedRow): string | null {
  if (row.name === "") return "缺客户姓名";
  if (!/^1\d{10}$/.test(row.phone)) return "手机号不是 11 位";
  if (row.brand === "") return "缺品牌";
  if (row.model === "") return "缺型号";
  if (row.deviceKindText && !parseDeviceKind(row.deviceKindText)) return "设备类型请填电脑、手机或平板";
  if (row.sn === "") return "缺序列号";
  if (row.faultDesc === "") return "缺故障描述";
  if (row.faultDesc.length > 1000) return "故障描述超过 1000 字";
  if (row.purchaseDate !== "" && !/^\d{4}-\d{2}-\d{2}$/.test(row.purchaseDate)) return "购买日期写成 2025-03-01 这种格式";
  return null;
}

function parse(): void {
  parseError.value = null;
  results.value = [];
  phase.value = "input";
  const lines = text.value
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter((line) => line !== "");
  if (lines.length === 0) {
    rows.value = [];
    parseError.value = "还没有内容。可以粘贴 CSV，或下载模板填好再上传。";
    return;
  }
  let start = 0;
  const firstCells = splitCsvLine(lines[0]);
  if (isHeader(firstCells)) {
    start = 1;
  }
  const parsed: ParsedRow[] = [];
  for (let i = start; i < lines.length; i++) {
    const cells = splitCsvLine(lines[i]);
    const row: ParsedRow = {
      line: i + 1,
      name: cells[0] ?? "",
      phone: cells[1] ?? "",
      brand: cells[2] ?? "",
      model: cells[3] ?? "",
      sn: cells[4] ?? "",
      purchaseDate: cells[5] ?? "",
      faultDesc: cells[6] ?? "",
      deviceKindText: cells[7] ?? "",
      error: null
    };
    row.error = validateRow(row);
    parsed.push(row);
  }
  if (parsed.length === 0) {
    parseError.value = "只找到表头，没有数据行。";
    rows.value = [];
    return;
  }
  if (parsed.length > MAX_ROWS) {
    parseError.value = `一次最多导入 ${MAX_ROWS} 行，当前 ${parsed.length} 行。请分两批。`;
    rows.value = parsed.slice(0, MAX_ROWS);
    return;
  }
  // 同一文件里重复的序列号：多半是复制粘贴重复，提前拦下来比让后端报"设备冲突"更好读
  const seen = new Map<string, number>();
  for (const row of parsed) {
    if (row.error !== null || row.sn === "") continue;
    const key = row.sn.toUpperCase();
    const first = seen.get(key);
    if (first !== undefined) {
      row.error = `序列号与第 ${first} 行重复`;
    } else {
      seen.set(key, row.line);
    }
  }
  rows.value = parsed;
}

function onFile(event: Event): void {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  if (!file) return;
  fileName.value = file.name;
  const reader = new FileReader();
  reader.onload = () => {
    text.value = String(reader.result ?? "");
    parse();
  };
  reader.onerror = () => {
    parseError.value = "读取文件失败，请改用粘贴。";
  };
  reader.readAsText(file, "utf-8");
  input.value = "";
}

function downloadTemplate(): void {
  const blob = new Blob([`\uFEFF${TEMPLATE}`], { type: "text/csv;charset=utf-8" });
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = "维修单导入模板.csv";
  link.click();
  URL.revokeObjectURL(url);
}

function payloadFor(row: ParsedRow): CreateOrderPayload {
  const payload: CreateOrderPayload = {
    customer: { name: row.name, phone: row.phone },
    device: { brand: row.brand, model: row.model, sn: row.sn, deviceKind: parseDeviceKind(row.deviceKindText) },
    faultDesc: row.faultDesc,
    requestId: newRequestId()
  };
  if (row.purchaseDate !== "") {
    payload.device.purchaseDate = row.purchaseDate;
  }
  return payload;
}

async function runImport(): Promise<void> {
  if (!canImport.value) return;
  phase.value = "importing";
  const list = validRows.value;
  progress.value = { done: 0, total: list.length };
  const collected: RowResult[] = [];
  for (const row of list) {
    try {
      const created = await orderApi.create(payloadFor(row), newIdempotencyKey());
      collected.push({ line: row.line, ok: true, orderNo: created.orderNo, message: "已创建", orderId: created.orderId });
    } catch (ex) {
      collected.push({ line: row.line, ok: false, orderNo: "—", message: errorMessage(ex, { operation: "导入本行", write: true }), orderId: null });
    }
    progress.value = { done: collected.length, total: list.length };
    results.value = [...collected];
  }
  phase.value = "done";
  const okCount = collected.filter((item) => item.ok).length;
  const failCount = collected.length - okCount;
  if (failCount === 0) {
    ui.pushToast("success", "导入完成", `${okCount} 张维修单已创建，均已进入「已受理」。`);
  } else {
    ui.pushToast("warning", "导入完成，有失败行", `成功 ${okCount} 行，失败 ${failCount} 行，失败原因见列表。`);
  }
  emit("imported");
}

function reset(): void {
  text.value = "";
  fileName.value = "";
  rows.value = [];
  results.value = [];
  parseError.value = null;
  phase.value = "input";
  progress.value = { done: 0, total: 0 };
}
</script>

<template>
  <AppDrawer
    :open="open"
    title="导入维修单"
    description="按模板填好客户与设备，一次最多 50 行；有问题的行会先标出来，不会带着错数据建单。"
    @close="emit('close')"
  >
    <div class="import">
      <p v-if="!canCreate" class="notice">你的账号没有建单权限，无法导入。</p>

      <template v-if="phase === 'input'">
        <ol class="steps">
          <li>下载模板，按列填写：客户姓名、手机号、品牌、型号、序列号、购买日期、故障描述。</li>
          <li>把内容粘贴到下面，或选择 CSV 文件。</li>
          <li>核对预览，确认没有标红的行后开始导入。</li>
        </ol>

        <div class="bar">
          <AppButton variant="secondary" size="sm" icon="download" @click="downloadTemplate">下载模板</AppButton>
          <label class="file">
            选择 CSV
            <input type="file" accept=".csv,text/csv,text/plain" @change="onFile" />
          </label>
          <span v-if="fileName" class="file-name">{{ fileName }}</span>
        </div>

        <textarea
          v-model="text"
          class="control control--area"
          rows="8"
          placeholder="客户姓名,手机号,品牌,型号,序列号,购买日期,故障描述&#10;陈嘉禾,13800000001,Apple 苹果,iPad Air 5,SN2026001,2025-03-01,屏幕右下角出现亮线"
          aria-label="CSV 内容"
        />

        <div class="bar">
          <AppButton variant="secondary" size="sm" @click="parse">解析预览</AppButton>
          <span v-if="rows.length" class="summary">
            共 {{ rows.length }} 行，可导入 <strong>{{ validRows.length }}</strong> 行
            <template v-if="invalidCount">，有问题 <strong class="bad">{{ invalidCount }}</strong> 行</template>
          </span>
        </div>

        <p v-if="parseError" class="form-error" role="alert">{{ parseError }}</p>

        <div v-if="rows.length" class="preview">
          <table>
            <caption class="visually-hidden">导入预览</caption>
            <thead>
              <tr>
                <th scope="col">行</th>
                <th scope="col">客户</th>
                <th scope="col">设备</th>
                <th scope="col">序列号</th>
                <th scope="col">检查结果</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in rows" :key="row.line" :class="{ 'row--bad': row.error }">
                <td class="mono">{{ row.line }}</td>
                <td>{{ row.name || "—" }}<span v-if="row.phone" class="sub mono">{{ row.phone }}</span></td>
                <td>{{ row.brand || "—" }} {{ row.model }}</td>
                <td class="mono">{{ row.sn || "—" }}</td>
                <td>
                  <span v-if="row.error" class="bad">{{ row.error }}</span>
                  <span v-else class="ok">可以导入</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>

      <template v-else>
        <p v-if="phase === 'importing'" class="progress" role="status">
          正在导入 {{ progress.done }} / {{ progress.total }} …
        </p>
        <p v-else class="progress">
          已完成：成功 {{ results.filter((item) => item.ok).length }} 行，失败
          {{ results.filter((item) => !item.ok).length }} 行。
        </p>

        <ul class="results">
          <li v-for="item in results" :key="item.line" class="result" :class="{ 'result--bad': !item.ok }">
            <span class="result__line mono">第 {{ item.line }} 行</span>
            <span v-if="item.ok" class="result__text">
              已创建 <RouterLink v-if="item.orderId" :to="`/orders/${item.orderId}`" class="link">{{ item.orderNo }}</RouterLink>
            </span>
            <span v-else class="result__text">{{ item.message }}</span>
          </li>
        </ul>

        <p v-if="phase === 'done' && results.length === 0" class="progress">没有需要导入的行。</p>
      </template>
    </div>

    <template #footer>
      <AppButton variant="secondary" :disabled="phase === 'importing'" @click="emit('close')">关闭</AppButton>
      <AppButton v-if="phase === 'done'" variant="primary" @click="reset">再导入一批</AppButton>
      <AppButton v-else variant="primary" :loading="phase === 'importing'" :disabled="!canImport" @click="runImport">
        开始导入
      </AppButton>
    </template>
  </AppDrawer>
</template>

<style scoped>
.import { display: flex; flex-direction: column; gap: var(--space-4); }
.steps { margin: 0; padding-left: var(--space-5); color: var(--color-text-secondary); font-size: var(--text-xs); line-height: 1.9; }
.bar { display: flex; align-items: center; gap: var(--space-3); flex-wrap: wrap; }
.file {
  display: inline-flex;
  align-items: center;
  height: var(--control-height-sm);
  padding: 0 var(--space-4);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  color: var(--color-text);
  font-size: var(--text-xs);
  cursor: pointer;
}
.file input { display: none; }
.file-name { color: var(--color-text-tertiary); font-size: var(--text-xs); }
.summary { color: var(--color-text-secondary); font-size: var(--text-xs); }
.control {
  width: 100%;
  padding: var(--space-3);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  font-family: var(--font-mono);
  font-size: var(--text-xs);
  line-height: 1.7;
  color: var(--color-text);
  resize: vertical;
}
.control:focus { outline: none; border-color: var(--color-primary); box-shadow: var(--shadow-focus); }
/* 抽屉正文是 flex 列，textarea 会被压缩成两行——显式给高度并禁止收缩 */
.control--area { min-height: 148px; flex: none; }
.preview { max-height: 300px; overflow: auto; border: var(--border-default); border-radius: var(--radius-sm); }
.preview table { width: 100%; border-collapse: collapse; font-size: var(--text-xs); }
.preview th, .preview td { padding: var(--space-2) var(--space-3); text-align: left; border-bottom: 1px solid var(--color-border-subtle); }
.preview th { position: sticky; top: 0; background: var(--color-surface-sunken); color: var(--color-text-tertiary); font-weight: var(--weight-medium); }
.preview .sub { display: block; color: var(--color-text-tertiary); font-size: 10px; }
.row--bad { background: var(--color-danger-soft); }
.ok { color: var(--color-success); }
.bad { color: var(--color-danger); }
.progress { margin: 0; color: var(--color-text-secondary); font-size: var(--text-sm); }
.results { display: flex; flex-direction: column; gap: 2px; margin: 0; padding: 0; max-height: 320px; overflow: auto; list-style: none; }
.result { display: flex; gap: var(--space-3); padding: var(--space-2) var(--space-3); border-radius: var(--radius-xs); font-size: var(--text-xs); }
.result--bad { background: var(--color-danger-soft); color: var(--color-danger); }
.result__line { flex: 0 0 64px; color: var(--color-text-tertiary); }
.result--bad .result__line { color: var(--color-danger); }
.result__text { min-width: 0; }
.link { color: var(--color-primary); text-decoration: underline; }
.form-error {
  margin: 0;
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-danger-border);
  border-radius: var(--radius-sm);
  background: var(--color-danger-soft);
  color: var(--color-danger);
  font-size: var(--text-sm);
}
.notice {
  margin: 0;
  padding: var(--space-3) var(--space-4);
  border-radius: var(--radius-sm);
  background: var(--color-warning-soft);
  color: var(--color-warning-strong);
  font-size: var(--text-sm);
}
</style>
