import type { DeviceKind } from "@/utils/deviceKind";

/**
 * 与后端契约逐字对应的前端类型（字段名必须与 VO 一致）。
 *
 * 维护规则：后端改 VO → 本文件同步；不得在前端"猜"字段或把金额当 number。
 * 金额/数量一律 string（后端以 `BigDecimal` 2 位小数字符串出网）。
 */

export interface ApiEnvelope<T> {
  code: number;
  msg: string;
  data: T;
}

export interface PageResult<T> {
  records: T[];
  total: number;
  current: number;
  size: number;
  pages: number;
}

export interface RoleItem {
  code: string;
  name: string;
}

export interface StaffUser {
  ptype: "STAFF";
  id: number;
  username: string;
  realName: string | null;
  branchId: number | null;
  roles: Array<string | RoleItem>;
  perms: string[];
}

export interface CustomerUser {
  ptype: "CUSTOMER";
  customerId: number;
  name: string;
  phoneMasked: string;
  perms: string[];
}

export type MeResponse = StaffUser | CustomerUser;

export interface LoginUser {
  id: number;
  username: string;
  realName: string | null;
  branchId: number | null;
  roles: string[];
  perms: string[];
}

export interface LoginResponse {
  accessToken: string;
  refreshToken: string;
  expiresIn: number;
  user: LoginUser;
}

export interface TokenPair {
  accessToken: string;
  refreshToken: string;
  expiresIn: number;
}

export interface OrderListItem {
  orderId: number;
  orderNo: string;
  statusCode: number;
  statusLabel: string;
  customerName: string;
  customerPhoneMasked: string;
  deviceBrand: string;
  deviceModel: string;
  deviceSn: string;
  branchId: number | null;
  createdAt: string;
  deliveredAt: string | null;
  warrantyStatus: number | null;
}

export interface CustomerView {
  customerId: number;
  name: string;
  phoneMasked: string;
  type: number | null;
}

export interface DeviceView {
  deviceKind: DeviceKind | null;
  structureKind?: DeviceKind | null;
  deviceId: number;
  brand: string;
  model: string;
  sn: string;
  purchaseDate: string | null;
  purchaseChannel: string | null;
  warrantyMonths: number | null;
}

export interface DiagnosisView {
  symptom?: string | null;
  revisionId: number;
  revisionNo: number;
  faultType: string;
  result: string;
  suggestedAction: string;
  materialChange: number;
  changeSummary: string | null;
  qcRequired: number | null;
  createdAt: string;
}

export interface QuoteSummaryView {
  versionId: number;
  versionNo: number;
  status: string;
  amountNet: string;
  taxAmount: string;
  amountGross: string;
  snapshotHash: string;
  sentAt: string | null;
  confirmedAt: string | null;
}

export interface QcRoundView {
  /** `PASS_QC` / `QC_RETURN` 的 `payload.qcCheckId` 来源（ADR-0059 只读补口）。 */
  qcCheckId: number;
  roundNo: number;
  result: number;
  inspector: string | null;
  checkedAt: string | null;
}

export interface ReportRefView {
  reportVersionId: number;
  reportNo: string;
  versionNo: number;
  status: number;
  contentHash: string;
}

export interface OrderDetail {
  orderId: number;
  orderNo: string;
  statusCode: number;
  statusLabel: string;
  version: number;
  quoteStatusCode: number;
  nff: number;
  blockedReason: string | null;
  faultDesc: string;
  inspectionFee: string | null;
  paidAmount: string | null;
  receiverName: string | null;
  receiverPhoneMasked: string | null;
  deliveredAt: string | null;
  warrantyStatus: number;
  warrantyStatusLabel: string;
  warrantyRuleCode: string | null;
  warrantyBasis: string | null;
  warrantyMonths: number | null;
  warrantyEndAt: string | null;
  receivableAmount: string | null;
  customer: CustomerView;
  device: DeviceView;
  currentDiagnosis: DiagnosisView | null;
  currentQuoteSummary: QuoteSummaryView | null;
  qcRounds: QcRoundView[];
  reports: ReportRefView[];
  allowedActions: string[];
  blockedSince: string | null;
  /**
   * 操作能力计划（`ROUND-2` / 七）：由服务端给出「当前阶段 + 主操作 + 每个动作可不可执行及原因」。
   *
   * <p>前端**必须**据此渲染按钮，不得自行用「状态码 + 本地权限表」再猜一遍：
   * 两套判断迟早会分叉，表现为"按钮能点但一点就报错"或"明明能做却看不到入口"。
   * 客户视图 / 财务视图为 null（它们没有业务动作权限）。
   */
  capability: OrderCapability | null;
  /** 本单可见附件（`ADR-0061` 只读补口）；客户视图为空数组。 */
  attachments: AttachmentItem[];
  /** NFF 通过审批；无则 null（客户视图恒为 null）。 */
  nffApproval: NffApprovalView | null;
  canReviewNoFault?: boolean;
  /** 本单已标记的故障部件（`ROUND-2` / 2.1）；客户视图与财务视图为空数组。 */
  faultParts: FaultPartView[];
}

/** 故障部件（结构部件 ↔ 工单）。 */
export interface FaultPartView {
  partId: string;
  partName: string;
  deviceKind: string;
  note: string | null;
  createdBy: string;
  createdAt: string;
}

/** 单个动作的可执行性投影（与服务端 `ActionCapabilityVO` 同形）。 */
export interface ActionCapability {
  code: string;
  label: string;
  permission: string;
  allowed: boolean;
  permitted: boolean;
  enabled: boolean;
  /** PRIMARY 唯一主操作 / SECONDARY 常用辅助 / EXCEPTION 异常分支。 */
  prominence: "PRIMARY" | "SECONDARY" | "EXCEPTION";
  requireReason: boolean;
  blockers: string[];
  successHint: string | null;
  riskHint: string | null;
  roleHint: string | null;
}

/** 工单当前阶段的完整操作计划。 */
export interface OrderCapability {
  stageLabel: string;
  stageHint: string;
  primaryAction: string | null;
  actions: ActionCapability[];
}

/** 附件元数据（出网视图不含 storageKey；下载只走 id）。 */
export interface AttachmentItem {
  attachmentId: number;
  /** 1 诊断 / 2 质检 / 3 交付签名 / 4 售后 / 5 客户证件 / 6 保修证据。 */
  bizType: number;
  bizId: number;
  fileName: string;
  contentType: string;
  sizeBytes: number;
  uploadedBy: string;
  /** 上传人当前显示名（读取时关联；非历史快照，见 ADR-0065） */
  uploadedByName?: string | null;
  uploadedByActive?: boolean | null;
  createdAt: string | null;
}

/** NFF 结案的通过审批（`NFF_CLOSE` 的 `payload.approvalId` 来源）。 */
export interface NffApprovalView {
  approvalId: number;
  approver: string;
  /** 审批人当前显示名（读取时关联；非历史快照，见 ADR-0065） */
  approverName?: string | null;
  approverActive?: boolean | null;
  approvedAt: string | null;
  comment: string | null;
}

/** 上传响应（`POST /attachments`）。 */
export interface AttachmentUploadResult {
  attachmentId: number;
  bizType: number;
  bizId: number;
  fileName: string;
  contentType: string;
  sizeBytes: number;
  sha256: string;
  uploadedBy: string;
  uploadedByName?: string | null;
  uploadedByActive?: boolean | null;
  createdAt: string | null;
  deduped: boolean;
}

export interface TimelineItem {
  id: number;
  eventType: number;
  eventTypeLabel: string;
  action: string;
  fromStatus: number | null;
  toStatus: number | null;
  reason: string | null;
  /** 稳定主体（`ptype:id`），落库原值，永不被姓名替换 */
  operator: string;
  /** 操作人**当前**显示名（读取时关联；查不到为 null）。不是操作时快照，见 ADR-0065 */
  operatorName?: string | null;
  /** 该员工当前是否启用；null=非员工或查不到 */
  operatorActive?: boolean | null;
  operatedAt: string;
  requestId: string | null;
  warrantyChange?: { from: number; to: number; evidenceAttachmentIds?: number[] } | null;
}

export type WarrantyDecision = "IN_WARRANTY" | "OUT_OF_WARRANTY" | "WAIVED";

export interface WarrantyEvaluation {
  suggestedStatus: WarrantyDecision | "PENDING";
  ruleCode: string;
  basis: string;
  missingInputs: string[];
  computed: {
    warrantyEndAt: string | null;
    purchaseDate: string | null;
    warrantyMonths: number | null;
    waiverApprovalId?: number;
  };
}

export interface WarrantyDecisionResult {
  warrantyStatus: number;
  warrantyOriginalValue: number | null;
  ruleCode: string;
  basis: string;
  decidedBy: string;
  decidedAt: string;
  version: number;
  evidenceAttachmentIds?: number[];
}

export interface QuoteItemView {
  lineNo: number;
  itemType: number;
  partId: number | null;
  name: string;
  unit: string;
  unitPrice: string;
  qty: string;
  amount: string;
}

export interface QuoteVersion {
  versionId: number;
  versionNo: number;
  status: string;
  amountNet: string;
  taxAmount: string;
  amountGross: string;
  taxRate: string;
  discountPct: string;
  discountAmount: string;
  voidReason: number | null;
  /** `CONFIRM_QUOTE` 的 `payload.snapshotHash` 来源（ADR-0059 只读补口）。 */
  snapshotHash: string;
  sentAt: string | null;
  confirmedAt: string | null;
  isCurrent: boolean;
  items: QuoteItemView[];
}

export type PartCompatibility = "MATCHED" | "INCOMPATIBLE" | "UNCONFIRMED" | "UNCLASSIFIED" | "DISABLED";

export interface PartItem {
  partId: number;
  code: string;
  name: string;
  unit: string;
  refPrice: string;
  status: number;
  deviceKind: DeviceKind | null;
  category: string | null;
  compatibleBrand: string | null;
  compatibleModel: string | null;
  compatibility: PartCompatibility | null;
  selectable: boolean;
}

export interface PartStockView {
  partId: number;
  branchId: number;
  qtyOnHand: string;
  qtyReserved: string;
  available: string;
  version: number;
  stockInitialized: boolean;
  updatedAt: string | null;
}

export interface CustomerItem {
  customerId: number;
  name: string;
  phoneMasked: string;
  type: number | null;
  createdAt: string;
}

export interface DeviceItem {
  deviceKind: DeviceKind | null;
  structureKind?: DeviceKind | null;
  deviceId: number;
  customerId: number;
  brand: string;
  model: string;
  sn: string;
  purchaseDate: string | null;
  purchaseChannel: string | null;
  warrantyMonths: number | null;
}

export interface ReportTraces {
  diagnosisRevisionId: number | null;
  quoteVersionId: number | null;
  qcCheckId: number | null;
}

export interface ReportDetail {
  reportId: number;
  reportNo: string;
  orderId: number;
  versionNo: number;
  status: number;
  statusLabel: string;
  templateCode: string;
  templateVersion: string;
  contentHash: string;
  traces: ReportTraces;
  supersedesVersionId: number | null;
  generatedBy: string;
  generatedAt: string;
  issuedBy: string | null;
  issuedAt: string | null;
  voidReason: string | null;
  snapshot: unknown;
}

export interface ActionPayloadMap {
  [action: string]: Record<string, unknown>;
}

export interface ActionResponse {
  orderId: number;
  statusCode: number;
  statusLabel: string;
  version: number;
  allowedActions: string[];
  effects: Record<string, unknown>;
}
