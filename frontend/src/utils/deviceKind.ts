export const deviceKindLabels = {
  LAPTOP: "电脑",
  PHONE: "手机",
  TABLET: "平板"
} as const;

export type DeviceKind = keyof typeof deviceKindLabels;

export function deviceKindLabel(kind?: DeviceKind | null): string {
  return kind ? deviceKindLabels[kind] : "类型待确认";
}

export function parseDeviceKind(value: string): DeviceKind | undefined {
  const text = value.trim();
  return (Object.keys(deviceKindLabels) as DeviceKind[]).find((key) => key === text.toUpperCase() || deviceKindLabels[key] === text);
}
