import { type ReactNode } from "react";
import { type Agent } from "@wepush-next/api-client";
import { Button, EmptyState } from "@wepush-next/ui";
import { type PageId, type IconName, navigation, pageTitles } from "./navigation";

export function ComingSoon({ page, onNavigate }: { page: PageId; onNavigate: (page: PageId) => void }) {
  return (
    <div className="page coming-page">
      <EmptyState icon={<Icon name={navigation.flatMap((group) => group.items).find((item) => item.id === page)?.icon ?? "task"} />} title={`${pageTitles[page]}正在构建`} description="模块入口和依赖边界已经预留，将在单机闭环 API 就绪后接入真实数据。" action={<Button onClick={() => onNavigate("overview")}>返回总览</Button>} />
    </div>
  );
}

export function agentTone(status: Agent["status"]): "neutral" | "success" | "warning" | "danger" {
  if (status === "ONLINE") return "success";
  if (status === "DRAINING" || status === "DEGRADED") return "warning";
  return "neutral";
}

export function PanelHeader({ title, description, action }: { title: string; description: string; action?: ReactNode }) {
  return <div className="panel-header"><div><h3>{title}</h3><p>{description}</p></div>{action}</div>;
}

export function prettyBody(value: string): string {
  try {
    return JSON.stringify(JSON.parse(value) as unknown, null, 2);
  } catch {
    return value;
  }
}

export function shortId(value: string): string {
  return value.length > 18 ? `${value.slice(0, 12)}…${value.slice(-4)}` : value;
}

export function initialTheme(): "light" | "dark" {
  try {
    const stored = localStorage.getItem("wepush.theme");
    if (stored === "light" || stored === "dark") return stored;
  } catch { /* use system preference */ }
  return window.matchMedia?.("(prefers-color-scheme: dark)").matches ? "dark" : "light";
}

export function formatTime(value: string): string {
  return new Intl.DateTimeFormat("zh-CN", {
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  }).format(new Date(value));
}

export function formatBytes(value: number): string {
  if (value < 1024) return `${value} B`;
  if (value < 1024 * 1024) return `${(value / 1024).toFixed(1)} KB`;
  return `${(value / 1024 / 1024).toFixed(1)} MB`;
}

export function downloadBlob(blob: Blob, name: string): void {
  const objectUrl = window.URL.createObjectURL(blob);
  const download = document.createElement("a");
  download.href = objectUrl; download.download = name; document.body.append(download);
  download.click(); download.remove(); window.setTimeout(() => window.URL.revokeObjectURL(objectUrl), 0);
}

export function runTone(state: string): "neutral" | "success" | "warning" | "danger" | "info" {
  if (state === "SUCCEEDED") return "success";
  if (state === "FAILED" || state === "CANCELLED") return "danger";
  if (state === "PARTIAL" || state === "CANCELLING") return "warning";
  if (state === "RUNNING" || state === "LEASED") return "info";
  return "neutral";
}

export function Icon({ name }: { name: IconName | "search" }) {
  const paths: Record<IconName | "search", ReactNode> = {
    home: <><path d="M3 10.5 10 4l7 6.5" /><path d="M5.5 9.5V17h9V9.5" /></>,
    plug: <><path d="M7 3v5M13 3v5M5 8h10v2a5 5 0 0 1-10 0V8ZM10 15v3" /></>,
    key: <><circle cx="7" cy="10" r="3.5" /><path d="m10 10 7-7M14 6l2 2M12 8l2 2" /></>,
    message: <><path d="M3 4h14v11H8l-4 3v-3H3V4Z" /><path d="M6 8h8M6 11h5" /></>,
    people: <><circle cx="7" cy="8" r="3" /><circle cx="14.5" cy="9" r="2.5" /><path d="M2.5 17c.5-3.3 2-5 4.5-5s4 1.7 4.5 5M12 13c3.2-.7 5 .7 5.5 4" /></>,
    task: <><rect x="4" y="3" width="12" height="14" rx="2" /><path d="M7 7h6M7 10h6M7 13h4" /></>,
    pulse: <><path d="M3 14h3l2-8 4 11 2-7 1 4h2" /><circle cx="10" cy="10" r="8" /></>,
    agent: <><rect x="4" y="5" width="12" height="11" rx="3" /><path d="M10 2v3M7 10h.01M13 10h.01M8 13h4" /></>,
    code: <><path d="m7 6-4 4 4 4M13 6l4 4-4 4M11 4 9 16" /></>,
    settings: <><circle cx="10" cy="10" r="3" /><path d="M10 2v2M10 16v2M2 10h2M16 10h2M4.3 4.3l1.4 1.4M14.3 14.3l1.4 1.4M15.7 4.3l-1.4 1.4M5.7 14.3l-1.4 1.4" /></>,
    search: <><circle cx="9" cy="9" r="5.5" /><path d="m13 13 4 4" /></>,
  };
  return <svg className="icon" viewBox="0 0 20 20" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">{paths[name]}</svg>;
}
