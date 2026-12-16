<script setup lang="ts">
import { computed, reactive, ref, watch } from "vue";
import { useRouter } from "vue-router";
import { masterDataApi, orderApi, type CreateOrderPayload } from "@/api/endpoints";
import { ApiError, NetworkError, errorMessage } from "@/api/errors";
import type { DeviceKind } from "@/utils/deviceKind";
import DeviceKindField from "@/components/domain/DeviceKindField.vue";
import type { CustomerItem, DeviceItem } from "@/api/types";
import { useAuthStore } from "@/stores/auth";
import { useUiStore } from "@/stores/ui";
import { newIdempotencyKey, newRequestId } from "@/utils/ids";
import AppButton from "@/components/ui/AppButton.vue";
import AppDrawer from "@/components/ui/AppDrawer.vue";
import FormField from "@/components/ui/FormField.vue";

/**
 * 建单抽屉（`POST /orders`）。
 *
 * <p><b>为什么客户分两种模式</b>：门店场景一半是老客回修（手机号一搜就有），
 * 一半是第一次到店。强迫二选一会让其中一半人在表单里绕路，所以给一个开关，
 * 默认"已有客户"，搜不到时可一键切到"新客户"并把刚输入的手机号带过去。
 *
 * <p><b>为什么序列号必填</b>：后端建单不强制，但"开始检测"的前置就是设备要有 SN
 * （`OrderCapabilityPlanner` 的 blocker）。在这里放空，等于建出一张立刻卡住的单。
 *
 * <p><b>不做的事</b>：不选网点（由令牌推导）、不选初始状态（固定已受理）、
 * 不填金额（报价要等检测结论）。少给三个字段，少三种填错的可能。
 */
const props = defineProps<{ open: boolean; canCreate: boolean }>();
const emit = defineEmits<{ close: []; created: [orderId: number] }>();

const router = useRouter();
const ui = useUiStore();
const auth = useAuthStore();

type CustomerMode = "existing" | "new";

const mode = ref<CustomerMode>("existing");
const keyword = ref("");
const searching = ref(false);
const searched = ref(false);
const results = ref<CustomerItem[]>([]);
const selected = ref<CustomerItem | null>(null);
const registered = ref<DeviceItem | null>(null);
const findingDevice = ref(false);
const deviceValid = ref(false);

const form = reactive({
  name: "",
  phone: "",
  brand: "",
  model: "",
  sn: "",
  deviceKind: "" as DeviceKind | "",
  purchaseDate: "",
  purchaseChannel: "",
  warrantyMonths: "",
  faultDesc: ""
});

const errors = reactive<Record<string, string>>({});
const submitError = ref<string | null>(null);
const submitting = ref(false);
// 仅在当前抽屉内保留同一份表单的请求标识，丢失响应后可安全重放。
let attempt: { signature: string; key: string; requestId: string } | null = null;

/**
 * 「同一设备已有未结束工单」的冲突（后端 `data.reason=ACTIVE_ORDER_EXISTS`，ADR-0090）。
 *
 * <p>这不是普通错误：用户不该重试，该去处理那张已经存在的单。
 * 所以单独存下来，在表单里给一个能直接点过去的入口，而不是把中文错误丢在红框里。
 */
const activeOrderConflict = ref<{ orderId: number; orderNo: string; statusLabel: string } | null>(null);

const BRANDS = ["Apple 苹果", "华为 HUAWEI", "小米 Xiaomi", "荣耀 HONOR", "联想 Lenovo", "三星 SAMSUNG", "微软 Microsoft", "OPPO", "vivo", "其他"];

const canSubmit = computed(() => {
  if (!props.canCreate) return false;
  return mode.value === "existing" ? selected.value !== null : form.name.trim() !== "" && form.phone.trim() !== "";
});

function clearErrors(): void {
  for (const key of Object.keys(errors)) delete errors[key];
  submitError.value = null;
  activeOrderConflict.value = null;
}

watch(
  () => props.open,
  (open) => {
    attempt = null;
    if (!open) return;
    mode.value = "existing";
    keyword.value = "";
    results.value = [];
    searched.value = false;
    selected.value = null;
    registered.value = null;
    Object.assign(form, { deviceKind: "", name: "", phone: "", brand: "", model: "", sn: "", purchaseDate: "", purchaseChannel: "", warrantyMonths: "", faultDesc: "" });
    clearErrors();
  }
);

async function search(): Promise<void> {
  const text = keyword.value.trim();
  if (text === "") {
    errors.keyword = "请输入完整手机号或客户姓名";
    return;
  }
  delete errors.keyword;
  searching.value = true;
  searched.value = true;
  try {
    const filter = /^1\d{10}$/.test(text) ? { phone: text } : { keyword: text };
    const page = await masterDataApi.customers({ ...filter, size: 8 });
    results.value = page.records;
    if (page.records.length === 0) {
      delete errors.keyword;
    }
  } catch (ex) {
    errors.keyword = errorMessage(ex, { operation: "查找客户" });
    results.value = [];
  } finally {
    searching.value = false;
  }
}

function choose(customer: CustomerItem): void {
  selected.value = customer;
}

/** 搜不到就切到新客户，并把搜索词当手机号带走（门店最常见的路径）。 */
function switchToNew(): void {
  mode.value = "new";
  selected.value = null;
  const text = keyword.value.trim();
  if (/^\d{6,11}$/.test(text)) {
    form.phone = text;
  }
}

watch(() => [form.sn.trim(), selected.value?.customerId, mode.value] as const, ([sn, customer, customerMode]) => {
  if (registered.value && (registered.value.sn !== sn || registered.value.customerId !== customer || customerMode !== "existing")) {
    registered.value = null;
    form.deviceKind = "";
  }
});

async function bringInDevice(): Promise<void> {
  const sn = form.sn.trim();
  const customerId = selected.value?.customerId;
  if (!sn || !customerId) return;
  findingDevice.value = true;
  delete errors.sn;
  try {
    const { records } = await masterDataApi.devices({ current: 1, size: 1, sn, customerId });
    if (sn !== form.sn.trim() || customerId !== selected.value?.customerId || mode.value !== "existing") return;
    const match = records[0];
    if (!match) {
      errors.sn = "未找到该客户的设备档案，可以填写设备资料继续建单。";
      return;
    }
    registered.value = match;
    Object.assign(form, {
      brand: match.brand, model: match.model, deviceKind: match.deviceKind ?? "",
      purchaseDate: match.purchaseDate ?? "", purchaseChannel: match.purchaseChannel ?? "",
      warrantyMonths: match.warrantyMonths?.toString() ?? ""
    });
  } catch (caught) {
    submitError.value = errorMessage(caught, { operation: "带入设备档案" });
  } finally {
    findingDevice.value = false;
  }
}

function validate(): boolean {
  clearErrors();
  let ok = true;
  if (mode.value === "existing" && !selected.value) {
    errors.customer = "请先搜索并选择客户";
    ok = false;
  }
  if (mode.value === "new") {
    if (form.name.trim() === "") {
      errors.name = "请填写客户姓名";
      ok = false;
    }
    if (!/^1\d{10}$/.test(form.phone.trim())) {
      errors.phone = "请填写 11 位手机号";
      ok = false;
    }
  }
  if (form.brand.trim() === "") {
    errors.brand = "请选择或填写品牌";
    ok = false;
  }
  if (form.model.trim() === "") {
    errors.model = "请填写具体型号";
    ok = false;
  }
  if (!deviceValid.value) {
    errors.deviceKind = "请选择设备类型。若与目录结果不同，请先核对并确认。";
    ok = false;
  }
  if (form.sn.trim() === "") {
    errors.sn = "请填写序列号（机身或系统设置里可查）";
    ok = false;
  }
  if (form.faultDesc.trim() === "") {
    errors.faultDesc = "请描述故障现象";
    ok = false;
  }
  if (form.faultDesc.length > 1000) {
    errors.faultDesc = "故障描述不超过 1000 字";
    ok = false;
  }
  if (form.warrantyMonths !== "" && !/^\d{1,2}$/.test(form.warrantyMonths)) {
    errors.warrantyMonths = "保修月数填 0~99 的整数";
    ok = false;
  }
  return ok;
}

function buildPayload(): CreateOrderPayload {
  const payload: CreateOrderPayload = {
    device: {
      brand: form.brand.trim(),
      model: form.model.trim(),
      sn: form.sn.trim(),
      deviceKind: form.deviceKind || undefined
    },
    faultDesc: form.faultDesc.trim(),
    requestId: newRequestId()
  };
  if (mode.value === "existing" && selected.value) {
    payload.customerId = selected.value.customerId;
  } else {
    payload.customer = { name: form.name.trim(), phone: form.phone.trim() };
  }
  if (form.purchaseDate) payload.device.purchaseDate = form.purchaseDate;
  if (form.purchaseChannel.trim()) payload.device.purchaseChannel = form.purchaseChannel.trim();
  if (form.warrantyMonths !== "") payload.device.warrantyMonths = Number(form.warrantyMonths);
  return payload;
}

async function submit(): Promise<void> {
  if (submitting.value || !props.canCreate || !validate()) return;
  submitting.value = true;
  submitError.value = null;
  activeOrderConflict.value = null;
  try {
    const payload = buildPayload();
    const signature = JSON.stringify({ ...payload, requestId: undefined });
    if (attempt?.signature !== signature) {
      attempt = { signature, key: newIdempotencyKey(), requestId: payload.requestId ?? newRequestId() };
    }
    payload.requestId = attempt.requestId;
    const created = await orderApi.create(payload, attempt.key);
    attempt = null;
    ui.pushToast("success", "维修单已创建", `${created.orderNo} 已进入「${created.statusLabel}」，可以开始检测了。`);
    emit("created", created.orderId);
    emit("close");
    void router.push(`/orders/${created.orderId}`);
  } catch (ex) {
    if (ex instanceof ApiError && ex.reason === "ACTIVE_ORDER_EXISTS" && typeof ex.data?.orderId === "number") {
      const data = ex.data as Record<string, unknown>;
      activeOrderConflict.value = {
        orderId: Number(data.orderId),
        orderNo: String(data.orderNo ?? ""),
        statusLabel: String(data.statusLabel ?? "")
      };
      return;
    }
    if (ex instanceof NetworkError || (ex instanceof ApiError && ex.httpStatus >= 500)) {
      submitError.value = "没有收到建单确认。请保留本页，服务恢复后直接点“建单”重试。若已关闭页面，请先按序列号查单。";
      return;
    }
    submitError.value = errorMessage(ex, { operation: "建立维修单", write: true });
  } finally {
    submitting.value = false;
  }
}

function openActiveOrder(): void {
  const conflict = activeOrderConflict.value;
  if (!conflict) return;
  emit("close");
  void router.push(`/orders/${conflict.orderId}`);
}
</script>

<template>
  <AppDrawer
    :open="open"
    title="新建维修单"
    @close="emit('close')"
  >
    <form class="create" @submit.prevent="submit">
      <p v-if="!canCreate" class="notice">你的账号没有建单权限，请联系门店管理员开通。</p>

      <section class="block">
        <h3 class="block__title">客户</h3>
        <div class="segmented" role="group" aria-label="客户来源">
          <button type="button" class="segmented__item" :class="{ 'is-active': mode === 'existing' }" :aria-pressed="mode === 'existing'" @click="mode = 'existing'">已有客户</button>
          <button type="button" class="segmented__item" :class="{ 'is-active': mode === 'new' }" :aria-pressed="mode === 'new'" @click="mode = 'new'">新客户</button>
        </div>

        <template v-if="mode === 'existing'">
          <div class="search">
            <input
              v-model="keyword"
              class="control"
              type="search"
              placeholder="完整手机号或客户姓名"
              aria-label="搜索客户"
              @keyup.enter.prevent="search"
            />
            <AppButton variant="secondary" :loading="searching" @click="search">搜索</AppButton>
          </div>
          <p v-if="errors.keyword" class="field-error" role="alert">{{ errors.keyword }}</p>

          <div v-if="selected" class="picked">
            <span class="picked__name">{{ selected.name }}</span>
            <span class="picked__phone mono">{{ selected.phoneMasked }}</span>
            <button type="button" class="link" @click="selected = null">重选</button>
          </div>

          <ul v-else-if="results.length" class="results">
            <li v-for="item in results" :key="item.customerId">
              <button type="button" class="result" @click="choose(item)">
                <span class="result__name">{{ item.name }}</span>
                <span class="result__phone mono">{{ item.phoneMasked }}</span>
              </button>
            </li>
          </ul>

          <p v-else-if="searched" class="empty-hint">
            没找到这个客户。如果是第一次到店，<button type="button" class="link" @click="switchToNew">按新客户登记</button>。
          </p>
        </template>

        <div v-else class="grid2">
          <FormField label="客户姓名" for-id="create-name" required :error="errors.name ?? null">
            <input id="create-name" v-model="form.name" class="control" maxlength="20" autocomplete="off" />
          </FormField>
          <FormField label="手机号" for-id="create-phone" required :error="errors.phone ?? null">
            <input id="create-phone" v-model="form.phone" class="control" inputmode="numeric" maxlength="11" autocomplete="off" />
          </FormField>
        </div>
      </section>

      <section class="block">
        <h3 class="block__title">设备</h3>
        <div class="grid2">
          <FormField label="品牌" for-id="create-brand" required :error="errors.brand ?? null">
            <input id="create-brand" v-model="form.brand" :readonly="!!registered" class="control" list="brand-options" placeholder="Apple 苹果" autocomplete="off" />
            <datalist id="brand-options">
              <option v-for="brand in BRANDS" :key="brand" :value="brand" />
            </datalist>
          </FormField>
          <FormField label="型号" for-id="create-model" required :error="errors.model ?? null" hint="例如 iPad Air 5、MatePad 11">
            <input id="create-model" v-model="form.model" :readonly="!!registered" class="control" maxlength="60" autocomplete="off" />
          </FormField>
        </div>

        <DeviceKindField id="create-device-kind" v-model="form.deviceKind" :brand="form.brand" :model="form.model"
        :enabled="open" :registered="registered" :error="errors.deviceKind" @valid="deviceValid = $event" />
      <FormField label="序列号" for-id="create-sn" required :error="errors.sn ?? null">
          <input id="create-sn" v-model="form.sn" class="control mono" maxlength="40" autocomplete="off" />
          <AppButton v-if="mode === 'existing' && selected && auth.hasPerm('device:read')" size="sm"
            :loading="findingDevice" :disabled="!form.sn.trim()" @click="bringInDevice">
带入设备档案
</AppButton>
        </FormField>

        <div class="grid3">
          <FormField label="购买日期" for-id="create-date" hint="用于判断保修">
            <input id="create-date" v-model="form.purchaseDate" class="control" type="date" />
          </FormField>
          <FormField label="购买渠道" for-id="create-channel">
            <input id="create-channel" v-model="form.purchaseChannel" class="control" maxlength="40" placeholder="门店 / 官网 / 电商" />
          </FormField>
          <FormField label="保修月数" for-id="create-warranty" :error="errors.warrantyMonths ?? null">
            <input id="create-warranty" v-model="form.warrantyMonths" class="control" inputmode="numeric" maxlength="2" placeholder="12" />
          </FormField>
        </div>
      </section>

      <section class="block">
        <h3 class="block__title">故障</h3>
        <FormField label="客户描述的故障现象" for-id="create-fault" required :error="errors.faultDesc ?? null">
          <textarea id="create-fault" v-model="form.faultDesc" class="control control--textarea" rows="4" maxlength="1000" />
        </FormField>
      </section>

      <p v-if="submitError" class="form-error" role="alert">{{ submitError }}</p>

      <div v-if="activeOrderConflict" class="conflict" role="alert">
        <p class="conflict__title">这台设备还有一张没结束的工单</p>
        <p class="conflict__body">
          <strong class="mono">{{ activeOrderConflict.orderNo }}</strong>
          （{{ activeOrderConflict.statusLabel }}）还没处理完。同一台设备同时只能有一张在修的工单，
          请先把那张处理完或撤销，再回来建单。
        </p>
        <AppButton variant="secondary" size="sm" @click="openActiveOrder">去看那张工单</AppButton>
      </div>
    </form>

    <template #footer>
      <AppButton variant="secondary" :disabled="submitting" @click="emit('close')">取消</AppButton>
      <AppButton variant="primary" :loading="submitting" :disabled="!canSubmit || submitting" @click="submit">建单</AppButton>
    </template>
  </AppDrawer>
</template>

<style scoped>
.create { display: flex; flex-direction: column; gap: var(--space-5); }
.block { display: flex; flex-direction: column; gap: var(--space-3); }
.block__title {
  margin: 0;
  font-size: var(--text-sm);
  font-weight: var(--weight-semibold);
  color: var(--color-text);
}
.control {
  width: 100%;
  min-height: 36px;
  padding: var(--space-2) var(--space-3);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  font-size: var(--text-sm);
  color: var(--color-text);
}
.control:focus { outline: none; border-color: var(--color-primary); box-shadow: var(--shadow-focus); }
.control--textarea { resize: vertical; line-height: 1.6; }
.grid2 { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--space-3); }
.grid3 { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--space-3); }
.search { display: flex; gap: var(--space-2); }
.search .control { flex: 1; }
.picked {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  padding: var(--space-2) var(--space-3);
  border: 1px solid var(--color-primary-soft-border);
  border-radius: var(--radius-sm);
  background: var(--color-primary-soft);
}
.picked__name { font-size: var(--text-sm); font-weight: var(--weight-medium); color: var(--color-primary); }
.picked__phone { color: var(--color-primary); font-size: var(--text-xs); }
.picked .link { margin-left: auto; }
.results {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin: 0;
  padding: 0;
  max-height: 220px;
  overflow: auto;
  list-style: none;
}
.result {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  width: 100%;
  padding: var(--space-2) var(--space-3);
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  background: transparent;
  cursor: pointer;
  text-align: left;
}
.result:hover { background: var(--color-surface-sunken); border-color: var(--color-border); }
.result__name { font-size: var(--text-sm); color: var(--color-text); }
.result__phone { font-size: var(--text-xs); color: var(--color-text-tertiary); }
.empty-hint { margin: 0; color: var(--color-text-tertiary); font-size: var(--text-xs); line-height: 1.6; }
.link {
  border: none;
  background: none;
  padding: 0;
  color: var(--color-primary);
  font-size: var(--text-xs);
  text-decoration: underline;
  cursor: pointer;
}
.field-error { margin: 0; color: var(--color-danger); font-size: var(--text-xs); }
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
/* 冲突不是错误：给的是"下一步去哪儿"，所以用信息色而不是红色 */
.conflict {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-warning-border);
  border-left: 3px solid var(--color-warning);
  border-radius: var(--radius-sm);
  background: var(--color-warning-soft);
}
.conflict__title { margin: 0; color: var(--color-warning-strong); font-size: var(--text-sm); font-weight: var(--weight-semibold); }
.conflict__body { margin: 0; color: var(--color-text-secondary); font-size: var(--text-xs); line-height: 1.7; }
@media (max-width: 640px) {
  .grid2, .grid3 { grid-template-columns: 1fr; }
}
</style>
