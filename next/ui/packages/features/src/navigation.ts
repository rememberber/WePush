

export type PageId =
  | "overview"
  | "wizard"
  | "providers"
  | "accounts"
  | "messages"
  | "audiences"
  | "jobs"
  | "runs"
  | "agents"
  | "docs"
  | "migration"
  | "settings";

export interface NavigationItem {
  id: PageId;
  label: string;
  icon: IconName;
}

export type IconName = "home" | "plug" | "key" | "message" | "people" | "task" | "pulse" | "agent" | "code" | "settings";

export const navigation: { label: string; items: NavigationItem[] }[] = [
  { label: "工作台", items: [{ id: "overview", label: "总览", icon: "home" }, { id: "wizard", label: "新建推送", icon: "message" }, { id: "runs", label: "运行中心", icon: "pulse" }] },
  {
    label: "配置",
    items: [
      { id: "providers", label: "Providers", icon: "plug" },
      { id: "accounts", label: "账号", icon: "key" },
      { id: "messages", label: "消息", icon: "message" },
      { id: "audiences", label: "受众", icon: "people" },
      { id: "jobs", label: "任务与调度", icon: "task" },
    ],
  },
  { label: "系统", items: [{ id: "agents", label: "Agents", icon: "agent" }, { id: "docs", label: "API 文档", icon: "code" }, { id: "migration", label: "Classic 迁移", icon: "task" }, { id: "settings", label: "设置", icon: "settings" }] },
];

export const pageTitles: Record<PageId, string> = Object.fromEntries(
  navigation.flatMap((group) => group.items.map((item) => [item.id, item.label])),
) as Record<PageId, string>;

export const implementedPages: readonly PageId[] = [
  "overview", "wizard", "providers", "accounts", "messages", "audiences", "jobs", "runs", "agents", "docs", "migration", "settings",
];
