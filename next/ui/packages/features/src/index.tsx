import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { type Agent, type ProviderSummary, ApiError, type SystemInfo, type Workspace, type RunOverview, WePushClient } from "@wepush-next/api-client";
import { EmptyState } from "@wepush-next/ui";
import { PushWizard } from "./push-wizard";
import { sessionInfo, type AdminSession } from "./admin-api";
import { ClassicMigrationPage } from "./classic-migration";
import { useProductUpdates, UpdateNotice } from "./updates";
import { type PageId, pageTitles, implementedPages } from "./navigation";
import { serviceDisplayHost, Sidebar, Topbar, CommandPalette } from "./app-shell";
import { Overview } from "./overview-page";
import { ProvidersPage } from "./providers-page";
import { AccountsPage } from "./accounts-page";
import { MessagesPage } from "./messages-page";
import { AudiencesPage } from "./audiences-page";
import { JobsPage } from "./jobs-page";
import { RunsPage } from "./runs-page";
import { AgentsPage } from "./agents-page";
import { ApiDocsPage } from "./api-docs-page";
import { SettingsPage } from "./settings-page";
import { ComingSoon, initialTheme, Icon } from "./feature-shared";

export type { WePushDesktopBridge } from "./desktop-bridge";

export function WePushApp({ apiBaseUrl }: { apiBaseUrl?: string }) {
  const client = useMemo(() => new WePushClient(apiBaseUrl), [apiBaseUrl]);
  const [credentialReady, setCredentialReady] = useState(() => !window.wepushDesktop);
  const [navigationHistory, setNavigationHistory] = useState<{ pages: PageId[]; index: number }>({ pages: ["overview"], index: 0 });
  const activePage = navigationHistory.pages[navigationHistory.index] ?? "overview";
  const [commandOpen, setCommandOpen] = useState(false);
  const navigate = useCallback((page: PageId) => {
    setNavigationHistory((current) => current.pages[current.index] === page ? current : {
      pages: [...current.pages.slice(0, current.index + 1), page], index: current.index + 1,
    });
  }, []);
  const historyStep = useCallback((direction: number) => {
    setNavigationHistory((current) => ({ ...current, index: Math.max(0, Math.min(current.pages.length - 1, current.index + direction)) }));
  }, []);
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === "k") {
        event.preventDefault();
        setCommandOpen((current) => !current);
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);
  useEffect(() => { window.scrollTo({ top: 0, behavior: "instant" }); }, [activePage]);
  const [system, setSystem] = useState<SystemInfo>();
  const [providers, setProviders] = useState<ProviderSummary[]>([]);
  const [agents, setAgents] = useState<Agent[]>([]);
  const [workspaces, setWorkspaces] = useState<Workspace[]>([]);
  const [session, setSession] = useState<AdminSession>();
  const [workspaceId, setWorkspaceId] = useState("ws_default");
  const [overview, setOverview] = useState<RunOverview>();
  const [loading, setLoading] = useState(true);
  const [connectionError, setConnectionError] = useState<string>();
  const refreshSequence = useRef(0);
  const updates = useProductUpdates(client, window.wepushDesktop?.updates, credentialReady && Boolean(system) && !connectionError);
  const canManageWorkspace = Boolean(session && (session.systemAdministrator || session.workspaces.some((item) => item.id === workspaceId && item.role === "ADMIN")));
  const [theme, setTheme] = useState<"light" | "dark">(() => initialTheme());

  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    try { localStorage.setItem("wepush.theme", theme); } catch { /* theme remains active for this session */ }
  }, [theme]);

  const refresh = useCallback(async (signal?: AbortSignal) => {
    const sequence = ++refreshSequence.current;
    const requestSignal = signal ? AbortSignal.any([signal, AbortSignal.timeout(4_000)]) : AbortSignal.timeout(4_000);
    try {
      const nextSystem = await client.systemInfo(requestSignal);
      // The additive session endpoint lets workspace-scoped users connect without
      // probing global administrator-only endpoints. Older Service versions still work.
      const nextSession = await sessionInfo(client, requestSignal).catch((error: unknown) => {
        if (error instanceof ApiError && error.status === 404) return undefined;
        throw error;
      });
      const [nextProviders, nextAgents, nextWorkspaces] = await Promise.all([
        client.providers(requestSignal),
        !nextSession || nextSession.systemAdministrator ? client.agents(requestSignal) : Promise.resolve([]),
        nextSession ? Promise.resolve(nextSession.workspaces) : client.workspaces(requestSignal),
      ]);
      const nextWorkspaceId = nextWorkspaces.some((item) => item.id === workspaceId) ? workspaceId
        : nextWorkspaces.find((item) => item.id === "ws_default")?.id ?? nextWorkspaces[0]?.id ?? "ws_default";
      const nextOverview = await client.overview(nextWorkspaceId, requestSignal);
      if (signal?.aborted || sequence !== refreshSequence.current) return;
      setSystem(nextSystem);
      // Keep Schema form state intact while background connection checks refresh identical providers.
      setProviders((current) => JSON.stringify(current) === JSON.stringify(nextProviders) ? current : nextProviders);
      setAgents(nextAgents);
      setWorkspaces(nextWorkspaces);
      setSession(nextSession ?? { securityEnabled: true, systemAdministrator: true, principalId: "legacy", tokenId: null,
        workspaces: nextWorkspaces.map((workspace) => ({ ...workspace, role: "ADMIN" as const })), legacy: true });
      setWorkspaceId(nextWorkspaceId);
      setOverview(nextOverview);
      setConnectionError(undefined);
    } catch (error) {
      if (signal?.aborted || sequence !== refreshSequence.current) return;
      setSystem(undefined); setOverview(undefined);
      // A transient connection failure must not reset a draft form. Clear private
      // identity metadata when credentials are actually rejected.
      if (error instanceof ApiError && (error.status === 401 || error.status === 403)) {
        setSession(undefined); setAgents([]); setWorkspaces([]);
      }
      setConnectionError(error instanceof Error ? error.message : "无法连接 Service");
    } finally {
      if (!signal?.aborted && sequence === refreshSequence.current) setLoading(false);
    }
  }, [client, workspaceId]);

  useEffect(() => {
    try { localStorage.removeItem("wepush.apiToken"); } catch { /* remove legacy persistent browser credential when possible */ }
    const bridge = window.wepushDesktop;
    if (!bridge) { setCredentialReady(true); return; }
    let active = true;
    void bridge.token.load().then((token) => {
      if (active) client.setToken(token);
    }).catch(() => {
      if (active) client.setToken("");
    }).finally(() => {
      if (active) setCredentialReady(true);
    });
    return () => { active = false; };
  }, [client]);

  useEffect(() => {
    if (!credentialReady) return;
    const controller = new AbortController();
    void refresh(controller.signal);
    const timer = window.setInterval(() => void refresh(controller.signal), 5_000);
    return () => { window.clearInterval(timer); controller.abort(); };
  }, [credentialReady, refresh, activePage]);

  return (
    <div className="app-shell" data-desktop-platform={window.wepushDesktop?.platform ?? "web"} data-desktop-runtime={window.wepushDesktop?.runtime ?? (window.wepushDesktop ? "electron" : "web")}>
      <Sidebar activePage={activePage} onNavigate={navigate} connected={!connectionError && Boolean(system)}
        system={system} workspaces={workspaces} workspaceId={workspaceId} onWorkspaceChange={setWorkspaceId}
        activeRuns={overview?.activeRuns ?? 0} serviceHost={serviceDisplayHost(client.baseUrl)} globalAdmin={Boolean(session?.systemAdministrator)} workspaceAdmin={canManageWorkspace} />
      <div className="app-workspace">
        <Topbar title={pageTitles[activePage]} connected={!connectionError && Boolean(system)}
          theme={theme} onToggleTheme={() => setTheme((current) => current === "dark" ? "light" : "dark")}
          onOpenCommand={() => setCommandOpen(true)}
          canBack={navigationHistory.index > 0} canForward={navigationHistory.index < navigationHistory.pages.length - 1}
          onBack={() => historyStep(-1)} onForward={() => historyStep(1)} />
        <UpdateNotice updates={updates} onSettings={() => navigate("settings")} />
        <main className="app-content">
          {activePage === "overview" ? (
            <Overview
              client={client}
              canWrite={Boolean(session && (session.systemAdministrator || session.workspaces.some((item) => item.id === workspaceId && item.role !== "VIEWER")))}
              system={system}
              providers={providers}
              agents={agents}
              overview={overview}
              workspaceId={workspaceId}
              loading={loading}
              error={connectionError}
              onRefresh={() => void refresh()}
              onNavigate={navigate}
            />
          ) : null}
          {activePage === "wizard" ? <PushWizard key={workspaceId} client={client} workspaceId={workspaceId} providers={providers} canManageSecrets={canManageWorkspace} onOpenRuns={() => navigate("runs")} onOpenAdvanced={() => navigate("jobs")} /> : null}
          {activePage === "providers" ? <ProvidersPage key={workspaceId} client={client} workspaceId={workspaceId} providers={providers} loading={loading} canManageSecrets={canManageWorkspace} /> : null}
          {activePage === "accounts" ? <AccountsPage key={workspaceId} client={client} workspaceId={workspaceId} onNavigate={navigate} /> : null}
          {activePage === "messages" ? <MessagesPage key={workspaceId} client={client} workspaceId={workspaceId} providers={providers} /> : null}
          {activePage === "audiences" ? <AudiencesPage key={workspaceId} client={client} workspaceId={workspaceId} /> : null}
          {activePage === "jobs" ? <JobsPage key={workspaceId} client={client} workspaceId={workspaceId} onNavigate={navigate} /> : null}
          {activePage === "runs" ? <RunsPage key={workspaceId} client={client} workspaceId={workspaceId} onNavigate={navigate} canCheckReceipt={Boolean(session && (session.systemAdministrator || session.workspaces.some(item => item.id === workspaceId && ["ADMIN", "OPERATOR"].includes(item.role))))} /> : null}
          {activePage === "agents" ? (session?.systemAdministrator ? <AgentsPage client={client} /> : <div className="page"><EmptyState icon={<Icon name="agent" />} title="仅系统管理员可管理 Agents" description="请在设置中切换具有相应权限的身份。" /></div>) : null}
          {activePage === "docs" ? <ApiDocsPage client={client} /> : null}
          {activePage === "migration" ? (canManageWorkspace ? <ClassicMigrationPage key={workspaceId} client={client} workspaceId={workspaceId} /> : <div className="page"><EmptyState icon={<Icon name="task" />} title="迁移需要 Workspace 管理员权限" description="请在设置中切换身份或选择有权限的工作区。" /></div>) : null}
          {activePage === "settings" ? <SettingsPage key={workspaceId} client={client} workspaceId={workspaceId} onServiceChanged={() => void refresh()} updates={updates} session={session} onWorkspaceChange={setWorkspaceId} /> : null}
          {!implementedPages.includes(activePage) ? (
            <ComingSoon page={activePage} onNavigate={navigate} />
          ) : null}
        </main>
      </div>
      <CommandPalette globalAdmin={Boolean(session?.systemAdministrator)} workspaceAdmin={canManageWorkspace} open={commandOpen} onClose={() => setCommandOpen(false)} onNavigate={(page) => { navigate(page); setCommandOpen(false); }} />
    </div>
  );
}
