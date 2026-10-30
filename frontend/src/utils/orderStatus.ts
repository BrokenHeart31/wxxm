/** 工单八态与动作码的前端展示元数据（判定仍以后端 allowedActions 为准）。 */

export type Tone = "neutral" | "info" | "primary" | "warning" | "success" | "danger";

export interface StatusMeta {
  code: number;
  label: string;
  tone: Tone;
  /** 一句话说明"现在该谁做什么"（页面标题区与筛选提示共用）。 */
  help: string;
}

export const ORDER_STATUS: Record<number, StatusMeta> = {
  10: { code: 10, label: "已受理", tone: "neutral", help: "等待技师接单并开始诊断" },
  20: { code: 20, label: "诊断中", tone: "info", help: "技师正在检测，需提交诊断结论" },
  30: { code: 30, label: "待客户确认", tone: "warning", help: "报价已发送，等待客户确认或拒绝" },
  40: { code: 40, label: "维修中", tone: "primary", help: "报价已确认，正在维修与备件更换" },
  50: { code: 50, label: "待质检", tone: "info", help: "维修完成，等待质检判定" },
  60: { code: 60, label: "待交付", tone: "success", help: "质检通过/NFF 结案，等待客户取机" },
  70: { code: 70, label: "已交付", tone: "success", help: "终态：设备已交付并进入质保期" },
  80: { code: 80, label: "已取消", tone: "neutral", help: "终态：订单已取消或拒修" }
};

export const ORDER_STATUS_LIST = Object.values(ORDER_STATUS);

export function statusMeta(code: number): StatusMeta {
  return ORDER_STATUS[code] ?? { code, label: `状态 ${code}`, tone: "neutral", help: "未知状态" };
}

export interface ActionField {
  name: string;
  label: string;
  kind: "text" | "textarea" | "number" | "select" | "checkbox" | "readonly";
  required: boolean;
  placeholder?: string;
  help?: string;
  options?: Array<{ value: string; label: string }>;
}

export interface ActionMeta {
  code: string;
  label: string;
  permission: string;
  tone: "primary" | "warning" | "danger" | "neutral" | "success";
  /** 危险操作需要二次确认弹窗。 */
  confirm: boolean;
  /** 为空且 unsupportedReason 有值 = 当前前端无法完成（后端缺可读字段）。 */
  fields: ActionField[];
  unsupportedReason?: string;
  /**
   * 非通用抽屉承载的动作：`deliver` / `nff` 使用专用弹窗。
   *
   * <p>理由不是"抽屉不好看"，而是这两条动作的载荷无法从纯文本字段可靠构造：
   * 交付要选"已绑定本单的签名附件"并校验实收 ≥ 应收；NFF 要用**服务端下发的** `approvalId`。
   * 强行塞进抽屉只会让用户手填 id —— 那是伪造凭据的入口。
   */
  dialog?: "deliver" | "nff";
}

const CANCEL_REASONS = [
  { value: "1", label: "1 客户主动取消" },
  { value: "2", label: "2 重复报修" },
  { value: "3", label: "3 客户拒绝维修" },
  { value: "4", label: "4 无法联系客户" },
  { value: "5", label: "5 其他" }
];

export const ACTION_META: Record<string, ActionMeta> = {
  START_DIAGNOSIS: {
    code: "START_DIAGNOSIS",
    label: "开始诊断",
    permission: "diagnosis:write",
    tone: "primary",
    confirm: false,
    fields: []
  },
  SUBMIT_DIAGNOSIS: {
    code: "SUBMIT_DIAGNOSIS",
    label: "提交诊断",
    permission: "diagnosis:write",
    tone: "primary",
    confirm: false,
    fields: [
      {
        name: "diagnosisRevisionId",
        label: "诊断版本 ID",
        kind: "number",
        required: true,
        help: "默认填当前生效诊断版本"
      }
    ]
  },
  CONFIRM_QUOTE: {
    code: "CONFIRM_QUOTE",
    label: "确认报价",
    permission: "quote:confirm",
    tone: "primary",
    confirm: true,
    fields: [
      { name: "quoteVersionId", label: "报价版本 ID", kind: "number", required: true },
      { name: "snapshotHash", label: "快照哈希", kind: "readonly", required: true, help: "由服务端下发，用于防篡改校验" }
    ]
  },
  COMPLETE_REPAIR: {
    code: "COMPLETE_REPAIR",
    label: "维修完成",
    permission: "repair:write",
    tone: "primary",
    confirm: false,
    fields: [{ name: "repairNote", label: "维修说明", kind: "textarea", required: false, placeholder: "更换了哪些部件、做了哪些测试" }]
  },
  ROLLBACK_STEP: {
    code: "ROLLBACK_STEP",
    label: "回退一步",
    permission: "order:rollback",
    tone: "warning",
    confirm: true,
    fields: [
      { name: "reason", label: "回退原因", kind: "textarea", required: true, placeholder: "必填；将写入状态流水" },
      { name: "secondConfirm", label: "已与客户/主管确认", kind: "checkbox", required: false }
    ]
  },
  REQUEST_MORE_DIAGNOSIS: {
    code: "REQUEST_MORE_DIAGNOSIS",
    label: "要求补充诊断",
    permission: "diagnosis:write",
    tone: "warning",
    confirm: true,
    fields: [{ name: "reason", label: "补充诊断原因", kind: "textarea", required: true }]
  },
  REFUSE_REPAIR: {
    code: "REFUSE_REPAIR",
    label: "客户拒修",
    permission: "order:cancel",
    tone: "danger",
    confirm: true,
    fields: [
      { name: "reason", label: "拒修原因", kind: "textarea", required: true },
      { name: "cancelReasonCode", label: "取消原因码", kind: "select", required: true, options: CANCEL_REASONS }
    ]
  },
  CANCEL_EARLY: {
    code: "CANCEL_EARLY",
    label: "撤单",
    permission: "order:cancel",
    tone: "danger",
    confirm: true,
    fields: [
      { name: "reason", label: "撤单原因", kind: "textarea", required: true },
      { name: "cancelReasonCode", label: "取消原因码", kind: "select", required: true, options: CANCEL_REASONS },
      { name: "secondConfirm", label: "已二次确认撤单", kind: "checkbox", required: true }
    ]
  },
  CANCEL_DIAGNOSING: {
    code: "CANCEL_DIAGNOSING",
    label: "诊断阶段撤单",
    permission: "order:cancel",
    tone: "danger",
    confirm: true,
    fields: [
      { name: "reason", label: "撤单原因", kind: "textarea", required: true },
      { name: "cancelReasonCode", label: "取消原因码", kind: "select", required: true, options: CANCEL_REASONS }
    ]
  },
  PASS_QC: {
    code: "PASS_QC",
    label: "质检通过",
    permission: "qc:inspect",
    tone: "primary",
    confirm: false,
    fields: [],
    unsupportedReason: "请在「质检与报告」分区的质检面板提交轮次并通过（本抽屉不重复提供入口，避免选错轮次）。"
  },
  QC_RETURN: {
    code: "QC_RETURN",
    label: "质检退回",
    permission: "qc:return",
    tone: "warning",
    confirm: true,
    fields: [],
    unsupportedReason: "请在「质检与报告」分区的质检面板提交轮次并通过（本抽屉不重复提供入口，避免选错轮次）。"
  },
  DELIVER: {
    code: "DELIVER",
    label: "交付",
    permission: "order:deliver",
    tone: "success",
    confirm: true,
    fields: [],
    // 交付需要"签名附件 + 实收金额 ≥ 应收"，表单由 DeliverDialog 承担（通用抽屉拼不出来）
    dialog: "deliver"
  },
  NFF_CLOSE: {
    code: "NFF_CLOSE",
    label: "NFF 结案",
    permission: "diagnosis:write",
    tone: "warning",
    confirm: true,
    fields: [],
    // 需要 diagnosisRevisionId + approvalId，凭据来自详情只读补口（ADR-0061）
    dialog: "nff"
  }
};

export function actionMeta(code: string): ActionMeta | null {
  return ACTION_META[code] ?? null;
}
