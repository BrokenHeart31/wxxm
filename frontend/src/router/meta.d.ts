import "vue-router";

declare module "vue-router" {
  interface RouteMeta {
    title?: string;
    perms?: string[];
    hideInNav?: boolean;
    breadcrumb?: string;
    navGroup?: string;
    icon?: string;
  }
}
