import type { RouteRecordRaw } from "vue-router";
import AppShell from "@/layouts/AppShell.vue";

/** 导航分组（顺序即侧边栏顺序）。 */
export type NavGroup = "运营" | "业务" | "知识" | "系统";

export interface RouteMetaShape {
  title: string;
  /** 任一权限满足即可进入；空数组 = 不要求权限（仍要求登录）。 */
  perms?: string[];
  navGroup?: NavGroup;
  icon?: string;
  /** 不在侧边栏展示（详情页/错误页）。 */
  hideInNav?: boolean;
  /** 计划中模块：页面显式显示"未开放"而不是伪造数据。 */
  planned?: boolean;
  /** 免登录（仅开发期实验页使用；生产构建不注册）。 */
  public?: boolean;
  breadcrumb?: string;
}

/**
 * 显式路由注册表（AGENTS §8.2：禁止 import.meta.glob 自动扫描）。
 * 侧边栏菜单与权限判定**同源**读取本数组。
 * catch-all 必须最后注册（AGENTS §8.3）。
 */
export const routes: RouteRecordRaw[] = [
  {
    path: "/login",
    name: "login",
    component: () => import("@/views/LoginView.vue"),
    meta: { title: "登录", hideInNav: true, perms: [] } satisfies RouteMetaShape
  },

  // 设备模型实验台（Round-3 Phase 7）：**默认不进生产包**，只在两种情况下注册——
  //   ① 开发服务器（import.meta.env.DEV）；
  //   ② 显式以 VITE_ENABLE_MODEL_LAB=1 构建的"模型评审包"（Round-4 Phase 3 验收用）。
  // 为什么不常驻：它不接业务数据、免登录，生产环境暴露等于给未授权访问开一个口子。
  ...(import.meta.env.DEV || import.meta.env.VITE_ENABLE_MODEL_LAB === "1"
    ? [
        {
          path: "/lab/models",
          name: "device-model-lab",
          component: () => import("@/views/DeviceModelLab.vue"),
          meta: { title: "设备模型实验台", hideInNav: true, perms: [], public: true } satisfies RouteMetaShape
        } as RouteRecordRaw
      ]
    : []),
  {
    path: "/",
    component: AppShell,
    children: [
      {
        path: "",
        name: "dashboard",
        component: () => import("@/views/DashboardView.vue"),
        meta: {
          title: "运营总览",
          navGroup: "运营",
          icon: "dashboard",
          perms: ["order:read"]
        } satisfies RouteMetaShape
      },
      {
        path: "orders",
        name: "orders",
        component: () => import("@/views/OrdersView.vue"),
        meta: {
          title: "维修工单",
          navGroup: "业务",
          icon: "orders",
          perms: ["order:read"]
        } satisfies RouteMetaShape
      },
      {
        path: "orders/:id",
        name: "order-detail",
        component: () => import("@/views/OrderDetailView.vue"),
        meta: {
          title: "工单详情",
          hideInNav: true,
          perms: ["order:read"],
          breadcrumb: "维修工单"
        } satisfies RouteMetaShape
      },
      {
        path: "parts",
        name: "parts",
        component: () => import("@/views/PartsView.vue"),
        meta: {
          title: "配件库存",
          navGroup: "业务",
          icon: "package",
          perms: ["part:read"]
        } satisfies RouteMetaShape
      },
      {
        path: "customers",
        name: "customers",
        component: () => import("@/views/CustomersView.vue"),
        meta: {
          title: "客户档案",
          navGroup: "业务",
          icon: "users",
          perms: ["customer:read"]
        } satisfies RouteMetaShape
      },
      {
        path: "devices",
        name: "devices",
        component: () => import("@/views/DevicesView.vue"),
        meta: {
          title: "设备档案",
          navGroup: "业务",
          icon: "device",
          perms: ["device:read"]
        } satisfies RouteMetaShape
      },
      {
        path: "knowledge",
        name: "knowledge",
        component: () => import("@/views/KnowledgeView.vue"),
        meta: {
          title: "知识库",
          navGroup: "知识",
          icon: "knowledge",
          perms: ["kb:read"]
        } satisfies RouteMetaShape
      },
      {
        path: "knowledge/:id",
        name: "knowledge-detail",
        component: () => import("@/views/KnowledgeDetailView.vue"),
        meta: {
          title: "知识文档",
          hideInNav: true,
          perms: ["kb:read"],
          breadcrumb: "知识库"
        } satisfies RouteMetaShape
      },
      {
        path: "assistant-stats",
        name: "assistant-stats",
        component: () => import("@/views/AssistantStatsView.vue"),
        meta: {
          title: "助手调用统计",
          navGroup: "系统",
          icon: "chart",
          perms: ["assistant:admin"]
        } satisfies RouteMetaShape
      },
      {
        path: "system",
        name: "admin-overview",
        component: () => import("@/views/admin/AdminOverviewView.vue"),
        meta: {
          title: "系统管理",
          navGroup: "系统",
          icon: "settings",
          perms: ["sys:config:read"]
        } satisfies RouteMetaShape
      },
      {
        path: "system/users",
        name: "admin-users",
        component: () => import("@/views/admin/AdminUsersView.vue"),
        meta: {
          title: "员工账户",
          navGroup: "系统",
          icon: "users",
          perms: ["sys:user:read"]
        } satisfies RouteMetaShape
      },
      {
        path: "system/roles",
        name: "admin-roles",
        component: () => import("@/views/admin/AdminRolesView.vue"),
        meta: {
          title: "角色与权限",
          navGroup: "系统",
          icon: "shield",
          perms: ["sys:role:read"]
        } satisfies RouteMetaShape
      },
      {
        path: "system/branches",
        name: "admin-branches",
        component: () => import("@/views/admin/AdminBranchesView.vue"),
        meta: {
          title: "网点管理",
          navGroup: "系统",
          icon: "map",
          perms: ["sys:branch:read"]
        } satisfies RouteMetaShape
      },
      {
        path: "system/audit",
        name: "admin-audit",
        component: () => import("@/views/admin/AdminAuditView.vue"),
        meta: {
          title: "操作审计",
          navGroup: "系统",
          icon: "list",
          perms: ["sys:audit:read"]
        } satisfies RouteMetaShape
      },
      {
        path: "system/config",
        name: "admin-config",
        component: () => import("@/views/admin/AdminSystemView.vue"),
        meta: {
          title: "系统配置",
          navGroup: "系统",
          icon: "sliders",
          perms: ["sys:config:read"]
        } satisfies RouteMetaShape
      },
      {
        path: "workspace",
        alias: "403",
        name: "workspace-home",
        component: () => import("@/views/WorkspaceHomeView.vue"),
        meta: { title: "工作台", hideInNav: true, perms: [] } satisfies RouteMetaShape
      },
      {
        // catch-all 必须最后注册（AGENTS §8.3）
        path: ":pathMatch(.*)*",
        name: "not-found",
        component: () => import("@/views/NotFoundView.vue"),
        meta: { title: "页面不存在", hideInNav: true, perms: [] } satisfies RouteMetaShape
      }
    ]
  }
];

export interface NavItem {
  name: string;
  path: string;
  title: string;
  icon: string;
  group: NavGroup;
  perms: string[];
  planned: boolean;
}

/** 侧边栏数据**从路由表派生**，保证"菜单可见 = 路由存在"。 */
export const navItems: NavItem[] = routes
  .flatMap((route) => route.children ?? [])
  .filter((route) => {
    const meta = route.meta as RouteMetaShape | undefined;
    return !!meta && !meta.hideInNav && !!meta.navGroup;
  })
  .map((route) => {
    const meta = route.meta as RouteMetaShape;
    return {
      name: String(route.name),
      path: "/" + route.path,
      title: meta.title,
      icon: meta.icon ?? "dot",
      group: meta.navGroup as NavGroup,
      perms: meta.perms ?? [],
      planned: !!meta.planned
    };
  });
