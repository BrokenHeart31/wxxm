<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { masterDataApi, type DeviceModelMatch } from "@/api/endpoints";
import FormField from "@/components/ui/FormField.vue";
import { deviceKindLabel, deviceKindLabels, type DeviceKind } from "@/utils/deviceKind";

const props = defineProps<{
  id: string;
  brand: string;
  model: string;
  enabled: boolean;
  registered?: { deviceKind: DeviceKind | null } | null;
  error?: string | null;
}>();
const kind = defineModel<DeviceKind | "">({ required: true });
const emit = defineEmits<{ valid: [boolean] }>();

const result = ref<DeviceModelMatch | null>(null);
const loading = ref(false);
const unavailable = ref(false);
const overrideConfirmed = ref(false);
let autoKind: DeviceKind | null = null;

const conflict = computed(() => !!result.value?.deviceKind && !!kind.value && kind.value !== result.value.deviceKind);
const ready = computed(() => !!props.registered || (!!kind.value && !loading.value && (!conflict.value || overrideConfirmed.value)));
const hint = computed(() => {
  if (props.registered) return `已登记设备：${deviceKindLabel(props.registered.deviceKind)}`;
  if (loading.value) return "正在核对型号目录…";
  if (unavailable.value) return "暂时无法核对型号目录，请按实际设备选择类型。";
  if (result.value?.deviceKind) return `型号目录匹配为${deviceKindLabel(result.value.deviceKind)}。`;
  if (result.value?.count) return "目录中有多条同名型号，请核对设备并选择类型。";
  if (result.value) return "目录中没有匹配型号，请按实际设备选择类型。";
  return null;
});

watch(ready, (valid) => emit("valid", valid), { immediate: true });
watch(() => [props.brand.trim(), props.model.trim(), props.enabled, props.registered] as const,
  ([brand, model, enabled, registered], _, onCleanup) => {
    result.value = null;
    unavailable.value = false;
    overrideConfirmed.value = false;
    loading.value = false;
    if (!enabled || registered) {
      autoKind = null;
      return;
    }
    const wasAuto = autoKind !== null && kind.value === autoKind;
    autoKind = null;
    if (wasAuto) kind.value = "";
    if (!brand || !model) return;
    let pending = true;
    loading.value = true;
    const timer = window.setTimeout(async () => {
      try {
        const match = await masterDataApi.deviceModelMatch(brand, model);
        if (!pending) return;
        result.value = match;
        if (!kind.value && match.deviceKind) {
          autoKind = match.deviceKind;
          kind.value = match.deviceKind;
        }
      } catch {
        if (pending) unavailable.value = true;
      } finally {
        if (pending) loading.value = false;
      }
    }, 180);
    onCleanup(() => { pending = false; window.clearTimeout(timer); });
  }, { immediate: true });

function choose(): void {
  autoKind = null;
  overrideConfirmed.value = false;
}
</script>

<template>
  <FormField label="设备类型" :for-id="id" :required="!registered" :hint="hint ?? undefined" :error="error ?? null">
    <select :id="id" v-model="kind" class="control" :disabled="!!registered" @change="choose">
      <option value="">{{ registered ? "类型待确认" : "请选择设备类型" }}</option>
      <option v-for="(label, value) in deviceKindLabels" :key="value" :value="value">{{ label }}</option>
    </select>
    <label v-if="conflict && !registered" class="device-kind-confirm">
      <input v-model="overrideConfirmed" type="checkbox" />
      已核对实际设备，确认使用所选类型
    </label>
  </FormField>
</template>

<style scoped>
.device-kind-confirm { display: flex; gap: var(--space-2); align-items: center; font-size: var(--text-sm); }
</style>
