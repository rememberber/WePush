import { type ReactNode, useEffect, useRef, useState } from "react";
import { type SystemInfo, type Workspace } from "@wepush-next/api-client";
import { Badge } from "@wepush-next/ui";
import { type PageId, navigation } from "./navigation";
import { Icon } from "./feature-shared";

export function serviceDisplayHost(baseUrl: string): string {
  try { return new URL(baseUrl || window.location.origin).host || "Service"; } catch { return baseUrl || "Service"; }
}

export function Sidebar({ activePage, onNavigate, connected, system, workspaces, workspaceId, onWorkspaceChange,
  activeRuns, serviceHost, globalAdmin, workspaceAdmin, canWrite, portableControl }: { activePage: PageId; onNavigate: (page: PageId) => void; connected: boolean;
    system?: SystemInfo; workspaces: Workspace[]; workspaceId: string; onWorkspaceChange: (id: string) => void;
    activeRuns: number; serviceHost: string; globalAdmin: boolean; workspaceAdmin: boolean; canWrite: boolean; portableControl?: ReactNode }) {
  const standalone = system?.mode.toLowerCase() === "standalone";
  const selected = workspaces.find((workspace) => workspace.id === workspaceId);
  return (
    <aside className="sidebar">
      {window.wepushDesktop?.platform === "darwin" ? <div className="sidebar-window-drag" aria-hidden="true" /> : null}
      <div className="brand-row">
        <img className="brand-mark" src="/brand/wepush-logo.png" alt="WePush Logo" width="30" height="30" draggable={false} />
        <span>WePush</span>
        <Badge tone="neutral">Next</Badge>
      </div>
      <label className="workspace-switcher" title={selected?.name ?? (standalone ? "Local workspace" : workspaceId)}>
        <span className="workspace-avatar">L</span>
        <span><strong>{selected?.name ?? (standalone ? "Local workspace" : workspaceId)}</strong><small>{standalone ? "Standalone" : system ? "Self-hosted Server" : "等待 Service 连接"}</small></span>
        {workspaces.length > 1 ? <select aria-label="选择 Workspace" value={workspaceId}
          onChange={(event) => onWorkspaceChange(event.target.value)}>{workspaces.map((workspace) =>
            <option key={workspace.id} value={workspace.id}>{workspace.name}</option>)}</select> : null}
      </label>
      <nav className="sidebar-nav" aria-label="主导航">
        {navigation.map((group) => (
          <section key={group.label}>
            <h2>{group.label}</h2>
            {group.items.filter((item) => (globalAdmin || item.id !== "agents") && (workspaceAdmin || item.id !== "migration") && (canWrite || item.id !== "wizard")).map((item) => (
              <button
                type="button"
                key={item.id}
                className={item.id === activePage ? "nav-item nav-item--active" : "nav-item"}
                title={item.label}
                aria-label={item.id === "runs" ? item.label + " " + activeRuns : item.label}
                aria-current={item.id === activePage ? "page" : undefined}
                onClick={() => onNavigate(item.id)}
              >
                <Icon name={item.icon} />
                <span>{item.label}</span>
                {item.id === "runs" ? <span className="nav-count">{activeRuns}</span> : null}
              </button>
            ))}
          </section>
        ))}
      </nav>
      <div className="sidebar-status">
        <span className={connected ? "status-dot status-dot--online" : "status-dot"} />
        <span><strong>{connected ? "Service 已连接" : "Service 未连接"}</strong><small title={serviceHost}>{serviceHost}</small></span>
      </div>
      {portableControl}
      <button className="profile-row" type="button" title="设置与诊断" aria-label="设置与诊断" onClick={() => onNavigate("settings")}>
        <span className="profile-avatar"><Icon name="settings" /></span>
        <span><strong>设置与诊断</strong><small>Service · Token</small></span>
        <span aria-hidden="true">›</span>
      </button>
    </aside>
  );
}

export function Topbar({ title, connected, theme, onToggleTheme, onOpenCommand, canBack, canForward, onBack, onForward }: {
  title: string; connected: boolean; theme: "light" | "dark"; onToggleTheme: () => void;
  onOpenCommand: () => void; canBack: boolean; canForward: boolean; onBack: () => void; onForward: () => void;
}) {
  const mac = window.wepushDesktop?.platform === "darwin" || /Mac|iPhone|iPad/.test(navigator.platform);
  return (
    <header className="topbar">
      <div className="topbar-title">
        <div className="history-controls">
          <button type="button" aria-label="后退" title="后退" onClick={onBack} disabled={!canBack}>‹</button>
          <button type="button" aria-label="前进" title="前进" onClick={onForward} disabled={!canForward}>›</button>
        </div>
        <h1>{title}</h1>
      </div>
      <div className="topbar-actions">
        <button className="theme-toggle" type="button" onClick={onToggleTheme}
          aria-label={theme === "dark" ? "切换到浅色主题" : "切换到深色主题"}
          aria-pressed={theme === "dark"} title={theme === "dark" ? "浅色主题" : "深色主题"}>
          <span aria-hidden="true">{theme === "dark" ? "☀" : "☾"}</span>
        </button>
        <button className="command-button" type="button" aria-label="搜索或跳转" title="搜索或跳转" onClick={onOpenCommand}>
          <Icon name="search" /><span>搜索或跳转</span><kbd>{mac ? "⌘ K" : "Ctrl K"}</kbd>
        </button>
        <span className={connected ? "connection-pill connection-pill--online" : "connection-pill"} aria-label={connected ? "Service 已连接" : "Service 未连接"} title={connected ? "Service 已连接" : "Service 未连接"}>
          <span className={connected ? "status-dot status-dot--online" : "status-dot"} />{connected ? "已连接" : "未连接"}
        </span>
      </div>
    </header>
  );
}

export function CommandPalette({ open, onClose, onNavigate, globalAdmin, workspaceAdmin, canWrite }: { open: boolean; onClose: () => void; onNavigate: (page: PageId) => void; globalAdmin: boolean; workspaceAdmin: boolean; canWrite: boolean }) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);
  const [query, setQuery] = useState("");
  const [selection, setSelection] = useState(0);
  const searchTerms: Record<PageId, string> = {
    overview: "home dashboard 总览 首页", wizard: "wizard push 向导 新建发送 推送", runs: "runs 执行 运行 结果 日志", providers: "provider 渠道 通道 插件",
    accounts: "account 账号 凭据", messages: "message 模板 消息", audiences: "audience 受众 收件人 CSV",
    jobs: "job schedule 定时 任务 调度", agents: "agent 执行器", docs: "api 文档 接口", migration: "classic migrate 迁移 导入 旧版", settings: "setting 设置 诊断 token AI MCP",
  };
  const matches = navigation.flatMap((group) => group.items.map((item) => ({ ...item, group: group.label })))
    .filter((item) => (globalAdmin || item.id !== "agents") && (workspaceAdmin || item.id !== "migration") && (canWrite || item.id !== "wizard"))
    .filter((item) => (item.label + " " + searchTerms[item.id]).toLowerCase().includes(query.trim().toLowerCase()));
  useEffect(() => {
    const dialog = dialogRef.current;
    if (open && dialog && !dialog.open) {
      setQuery(""); setSelection(0); dialog.showModal(); inputRef.current?.focus();
    } else if (!open && dialog?.open) dialog.close();
  }, [open]);
  const current = matches[Math.min(selection, Math.max(0, matches.length - 1))];
  return (
    <dialog className="command-palette" ref={dialogRef} aria-labelledby="command-title" onCancel={(event) => { event.preventDefault(); onClose(); }}
      onClick={(event) => { if (event.target === event.currentTarget) onClose(); }}>
      <div className="command-content">
        <header><h2 id="command-title">跳转到页面</h2><button type="button" className="text-button" onClick={onClose} aria-label="关闭搜索">Esc ×</button></header>
        <div className="command-input"><Icon name="search" /><input ref={inputRef} value={query} aria-label="搜索页面" placeholder="搜索页面名称，例如：账号、Provider、设置"
          onChange={(event) => { setQuery(event.target.value); setSelection(0); }}
          onKeyDown={(event) => {
            if (event.key === "ArrowDown") { event.preventDefault(); setSelection((i) => Math.min(i + 1, Math.max(0, matches.length - 1))); }
            if (event.key === "ArrowUp") { event.preventDefault(); setSelection((i) => Math.max(i - 1, 0)); }
            if (event.key === "Enter" && current) { event.preventDefault(); onNavigate(current.id); }
          }} /></div>
        <div className="command-results" aria-label="搜索结果">
          {matches.map((item, index) => <button type="button" key={item.id} className={item.id === current?.id ? "command-result command-result--active" : "command-result"}
            onMouseEnter={() => setSelection(index)} onClick={() => onNavigate(item.id)}>
            <Icon name={item.icon} /><span>{item.label}</span><small>{item.group}</small>
          </button>)}
          {!matches.length ? <p className="command-empty">没有匹配的页面，试试其他关键词。</p> : null}
        </div>
        <footer>↑ ↓ 选择 · Enter 跳转</footer>
      </div>
    </dialog>
  );
}
