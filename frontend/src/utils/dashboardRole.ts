/**
 * 七角色工作台配置（纯函数，无 Vue 依赖）。
 *
 * <p>这里只决定“首页先看什么”，不决定“能访问什么”。API 请求和入口仍由权限码控制；
 * 多角色账号按固定优先级取一个工作台，避免把多个角色的信息硬拼到同屏。
 */
export type DashboardRole = "ADMIN" | "MGR" | "CS" | "TECH" | "QC" | "WH" | "FIN";
export type QueueTone = "primary" | "warning" | "info" | "success";

export interface QueueSpec {
  code: number;
  label: string;
  tone: QueueTone;
}

export interface RoleViewSpec {
  eyebrow: string;
  title: string;
  description: string;
  heroSecondaryLabel: string;
  queues: QueueSpec[];
}

export const ROLE_ORDER: readonly DashboardRole[] = ["ADMIN", "MGR", "CS", "TECH", "QC", "WH", "FIN"];

const QUEUE_LABELS: Record<number, string> = {
  10: "待受理",
  20: "诊断中",
  30: "待客户确认",
  40: "维修中",
  50: "待质检",
  60: "待交付",
  70: "已交付"
};

export const OPERATIONS_SPEC: RoleViewSpec = {
  eyebrow: "运营 · Operations",
  title: "运营总览",
  description: "先看待处理调度（谁在等下一步），再看整体面。所有数字来自实时接口，不缓存、不估算。",
  heroSecondaryLabel: "在途调度",
  queues: [
    { code: 30, label: QUEUE_LABELS[30]!, tone: "warning" },
    { code: 50, label: QUEUE_LABELS[50]!, tone: "info" },
    { code: 60, label: QUEUE_LABELS[60]!, tone: "success" }
  ]
};

export const ROLE_VIEWS: Record<DashboardRole, RoleViewSpec> = {
  ADMIN: OPERATIONS_SPEC,
  MGR: OPERATIONS_SPEC,
  CS: {
    eyebrow: "受理 · Customer Operations",
    title: "客服工作台",
    description: "先处理新报修与等待客户确认的报价，再跟进待交付设备。数字来自当前数据范围，不代表个人归属。",
    heroSecondaryLabel: "当前关注队列",
    queues: [
      { code: 10, label: QUEUE_LABELS[10]!, tone: "primary" },
      { code: 30, label: QUEUE_LABELS[30]!, tone: "warning" },
      { code: 60, label: QUEUE_LABELS[60]!, tone: "success" }
    ]
  },
  TECH: {
    eyebrow: "维修 · Technician Workbench",
    title: "技师工作台",
    description: "按诊断、维修、待质检的推进顺序组织队列。设备结构与知识库入口用于辅助判断，不替代人工提交。",
    heroSecondaryLabel: "当前推进队列",
    queues: [
      { code: 20, label: QUEUE_LABELS[20]!, tone: "info" },
      { code: 40, label: QUEUE_LABELS[40]!, tone: "primary" },
      { code: 50, label: QUEUE_LABELS[50]!, tone: "warning" }
    ]
  },
  QC: {
    eyebrow: "质检 · Quality Workbench",
    title: "质检工作台",
    description: "质检通过后进入交付队列；已交付数量只作背景，不代表可回退或可修改。",
    heroSecondaryLabel: "当前质检队列",
    queues: [
      { code: 50, label: QUEUE_LABELS[50]!, tone: "primary" },
      { code: 60, label: QUEUE_LABELS[60]!, tone: "info" },
      { code: 70, label: QUEUE_LABELS[70]!, tone: "success" }
    ]
  },
  WH: {
    eyebrow: "仓储 · Warehouse Workbench",
    title: "仓管工作台",
    description: "以配件可用量为主，维修中工单只作业务背景。未初始化库存不会被误报为缺货。",
    heroSecondaryLabel: "当前库存关注",
    queues: [
      { code: 40, label: QUEUE_LABELS[40]!, tone: "info" },
      { code: 50, label: QUEUE_LABELS[50]!, tone: "warning" },
      { code: 60, label: QUEUE_LABELS[60]!, tone: "success" }
    ]
  },
  FIN: {
    eyebrow: "财务 · Finance Workbench",
    title: "财务工作台",
    description: "先看待确认报价与待交付工单；金额只在工单详情与交付流程出现，本页不拼接全库财务汇总。",
    heroSecondaryLabel: "当前业务队列",
    queues: [
      { code: 30, label: QUEUE_LABELS[30]!, tone: "warning" },
      { code: 60, label: QUEUE_LABELS[60]!, tone: "info" },
      { code: 70, label: QUEUE_LABELS[70]!, tone: "success" }
    ]
  }
};

/** 多角色账号取固定优先级首个命中；未知角色退回运营视图（仅渲染，权限仍由后端决定）。 */
export function resolveDashboardRole(roles: readonly string[]): DashboardRole {
  const hit = ROLE_ORDER.find((role) => roles.includes(role));
  return hit ?? "MGR";
}

export function dashboardViewFor(roles: readonly string[]): RoleViewSpec {
  return ROLE_VIEWS[resolveDashboardRole(roles)];
}
