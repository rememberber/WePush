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
import "./session-safety.css";
import { PortableQuickControl } from "./portable-quick-control";

export type { WePushDesktopBridge, DesktopConnectionState, DesktopConnectionBridge, DesktopConnectionProbe, DesktopConnectionProfile } from "./desktop-bridge";

export function WePushApp({ apiBaseUrl, transport, connectionBlocked = false }: { apiBaseUrl?: string; transport?: typeof fetch; connectionBlocked?: boolean }) {
  const client = useMemo(() => new WePushClient(apiBaseUrl, transport ? "" : undefined, transport), [apiBaseUrl, transport]);
  const [credentialReady, setCredentialReady] = useState(() => !window.wepushDesktop || Boolean(window.wepushDesktop.connection));
  const [navigationHistory, setNavigationHistory] = useState<{ pages: PageId[]; index: number }>({ pages: ["overview"], index: 0 });
  const activePage = navigationHistory.pages[navigationHistory.index] ?? "overview";
  const [commandOpen, setCommandOpen] = useState(false);
  const [requestedRunId, setRequestedRunId] = useState<string>();
  const [wizardMounted, setWizardMounted] = useState(false);
  const [draftState, setDraftState] = useState({ dirty: false, busy: false, hasPendingLive: false });
  const navigate = useCallback((page: PageId) => {
    if (page === "wizard") setWizardMounted(true);
    if (page !== "runs") setRequestedRunId(undefined);
    setNavigationHistory((current) => current.pages[current.index] === page ? current : {
      pages: [...current.pages.slice(0, current.index + 1), page], index: current.index + 1,
    });
  }, []);
  const openRun = useCallback((id: string) => { setRequestedRunId(id); navigate("runs"); }, [navigate]);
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
  useEffect(() => { window.scrollTo({ top: 0, behavior: "instant" }); if (activePage === "wizard") setWizardMounted(true); }, [activePage]);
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
  const refreshController = useRef<AbortController | undefined>(undefined);
  const verifiedIdentity = useRef<string | undefined>(undefined);
  const [identityEpoch, setIdentityEpoch] = useState(0);
  const isLocalConnection = !connectionBlocked && (!window.wepushDesktop?.connection || client.baseUrl === "http://127.0.0.1:18990");
  const connected = credentialReady && Boolean(system) && !connectionError;
  const canWrite = Boolean(connected && session && (session.systemAdministrator || session.workspaces.some((item) => item.id === workspaceId && item.role !== "VIEWER")));
  const globalAdmin = Boolean(connected && session?.systemAdministrator);
  const resetScope = useCallback(() => {
    setIdentityEpoch((epoch) => epoch + 1);
    setWizardMounted(false);
    setDraftState({ dirty: false, busy: false, hasPendingLive: false });
    setRequestedRunId(undefined);
  }, []);
  const confirmScopeChange = useCallback(() => {
    if (draftState.busy || draftState.hasPendingLive) {
      window.alert("推送操作仍有待确认的结果，请先回到向导确认，暂不能切换连接或工作区。");
      return false;
    }
    return !draftState.dirty || window.confirm("切换身份、连接或工作区将清除当前未保存的推送草稿。确定继续？");
  }, [draftState]);
  const changeWorkspace = useCallback((id: string) => {
    if (id === workspaceId || !id || !confirmScopeChange()) return;
    ++refreshSequence.current;
    refreshController.current?.abort();
    resetScope(); setOverview(undefined); setLoading(true);
    setSystem(undefined); setConnectionError(undefined); setWorkspaceId(id);
  }, [workspaceId, confirmScopeChange, resetScope]);
  const scopeKey = `${identityEpoch}:${workspaceId}`;
  const updates = useProductUpdates(client, window.wepushDesktop?.updates, credentialReady && Boolean(system) && !connectionError);
  const canManageWorkspace = Boolean(connected && session && (session.systemAdministrator || session.workspaces.some((item) => item.id === workspaceId && item.role === "ADMIN")));
  const [theme, setTheme] = useState<"light" | "dark">(() => initialTheme());

  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    try { localStorage.setItem("wepush.theme", theme); } catch { /* theme remains active for this session */ }
  }, [theme]);

  const refresh = useCallback(async (signal?: AbortSignal) => {
    refreshController.current?.abort();
    const controller = new AbortController();
    refreshController.current = controller;
    const sequence = ++refreshSequence.current;
    const requestSignal = AbortSignal.any([controller.signal, ...(signal ? [signal] : []), AbortSignal.timeout(4_000)]);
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
      const verified = nextSession ?? { securityEnabled: true, systemAdministrator: true, principalId: "legacy", tokenId: null,
        workspaces: nextWorkspaces.map((workspace) => ({ ...workspace, role: "ADMIN" as const })), legacy: true };
      const identity = JSON.stringify([verified.principalId, verified.tokenId, verified.systemAdministrator,
        verified.workspaces.find(({ id }) => id === nextWorkspaceId)?.role ?? null]);
      // Route components hold scoped data and forms. Never retain them across
      // verified identity/role changes, and never authorize an offline session.
      if (verifiedIdentity.current !== undefined && verifiedIdentity.current !== identity) resetScope();
      verifiedIdentity.current = identity;
      if (nextWorkspaceId !== workspaceId) resetScope();
      setSystem(nextSystem);
      // Keep Schema form state intact while background connection checks refresh identical providers.
      setProviders((current) => JSON.stringify(current) === JSON.stringify(nextProviders) ? current : nextProviders);
      setAgents(nextAgents);
      setWorkspaces(nextWorkspaces);
      setSession(verified);
      setWorkspaceId(nextWorkspaceId);
      setOverview(nextOverview);
      setConnectionError(undefined);
    } catch (error) {
      if (signal?.aborted || sequence !== refreshSequence.current) return;
      setSystem(undefined); setOverview(undefined);
      // A transient connection failure must not reset a draft form. Clear private
      // identity metadata when credentials are actually rejected.
      if (error instanceof ApiError && (error.status === 401 || error.status === 403)) {
        if (verifiedIdentity.current !== undefined) resetScope();
        verifiedIdentity.current = undefined;
        setSession(undefined); setAgents([]); setWorkspaces([]); setProviders([]);
      }
      setConnectionError(error instanceof Error ? error.message : "无法连接 Service");
    } finally {
      if (!signal?.aborted && sequence === refreshSequence.current) setLoading(false);
    }
  }, [client, workspaceId, resetScope]);

  useEffect(() => {
    try { localStorage.removeItem("wepush.apiToken"); } catch { /* remove legacy persistent browser credential when possible */ }
    const bridge = window.wepushDesktop;
    if (!bridge || bridge.connection) { setCredentialReady(true); return; }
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
    const check = () => { if (!document.hidden) void refresh(controller.signal); };
    const timer = window.setInterval(check, 5_000);
    const reconnect = () => check();
    const offline = () => {
      ++refreshSequence.current; refreshController.current?.abort();
      setSystem(undefined); setOverview(undefined); setConnectionError("网络已断开，已暂停写入操作。");
    };
    document.addEventListener("visibilitychange", reconnect);
    window.addEventListener("online", reconnect);
    window.addEventListener("offline", offline);
    return () => {
      window.clearInterval(timer); controller.abort();
      document.removeEventListener("visibilitychange", reconnect);
      window.removeEventListener("online", reconnect);
      window.removeEventListener("offline", offline);
    };
  }, [credentialReady, refresh]);

  const credentialsChanged = useCallback(() => {
    ++refreshSequence.current; refreshController.current?.abort();
    verifiedIdentity.current = undefined;
    resetScope(); setSystem(undefined); setSession(undefined); setProviders([]); setAgents([]); setWorkspaces([]); setOverview(undefined);
    setLoading(true); setConnectionError(undefined);
    void refresh();
  }, [refresh, resetScope]);
  const allowedNavigate = useCallback((page: PageId) => {
    if (page === "wizard" && !canWrite) return;
    navigate(page);
  }, [canWrite, navigate]);
  const protectedPage = activePage !== "settings" && activePage !== "overview" && !session;

  return (
    <div className="app-shell" data-desktop-platform={window.wepushDesktop?.platform ?? "web"} data-desktop-runtime={window.wepushDesktop?.runtime ?? (window.wepushDesktop ? "electron" : "web")}>
      <Sidebar activePage={activePage} onNavigate={allowedNavigate} connected={connected}
        system={system} workspaces={workspaces} workspaceId={workspaceId} onWorkspaceChange={changeWorkspace}
        canWrite={canWrite} portableControl={isLocalConnection && window.wepushDesktop && activePage !== "settings" && (activePage !== "overview" || connected) ?
          <PortableQuickControl canControl={canWrite || !connected && !session} activeRuns={overview?.activeRuns ?? 0}
            onChanged={() => void refresh()} onSettings={() => navigate("settings")} /> : undefined} activeRuns={overview?.activeRuns ?? 0} serviceHost={serviceDisplayHost(client.baseUrl)} globalAdmin={globalAdmin} workspaceAdmin={canManageWorkspace} />
      <div className="app-workspace">
        <Topbar title={pageTitles[activePage]} connected={connected}
          theme={theme} onToggleTheme={() => setTheme((current) => current === "dark" ? "light" : "dark")}
          onOpenCommand={() => setCommandOpen(true)}
          canBack={navigationHistory.index > 0} canForward={navigationHistory.index < navigationHistory.pages.length - 1}
          onBack={() => historyStep(-1)} onForward={() => historyStep(1)} />
        <UpdateNotice updates={updates} onSettings={() => navigate("settings")} />
        <main className="app-content">
          {!connected && activePage !== "overview" && activePage !== "settings" ? <div className="connection-warning" role="status">Service 尚未连接或身份待验证，写操作已暂停。<button className="text-button" onClick={() => navigate("settings")}>检查连接</button></div> : null}
          {connected && !canWrite && activePage !== "settings" ? <div className="connection-warning" role="status">当前身份为只读，不能创建、修改或执行推送。</div> : null}
          {activePage === "overview" ? (
            <Overview key={scopeKey}
              client={client}
              canWrite={canWrite}
              system={system}
              providers={providers}
              agents={agents}
              overview={overview}
              workspaceId={workspaceId}
              loading={loading}
              error={connectionError}
              onRefresh={() => void refresh()}
              onNavigate={allowedNavigate}
              onOpenRun={openRun}
              isLocalConnection={isLocalConnection}
            />
          ) : null}
          {session && (wizardMounted || activePage === "wizard") ? <div hidden={activePage !== "wizard" || !canWrite}>
            <PushWizard key={scopeKey} active={activePage === "wizard" && canWrite} canWrite={canWrite} onDraftStateChange={setDraftState}
              client={client} workspaceId={workspaceId} providers={providers} canManageSecrets={canManageWorkspace} onOpenRuns={() => navigate("runs")} onOpenAdvanced={() => navigate("jobs")} />
          </div> : null}
          {activePage === "wizard" && !canWrite ? <div className="page"><EmptyState icon={<Icon name="message" />} title="新建推送需要可写连接" description="请连接 Service，并选择拥有工作区操作权限的身份。" /></div> : null}
          {protectedPage && activePage !== "wizard" ? <div className="page"><EmptyState icon={<Icon name="key" />} title="等待身份验证" description="身份验证后才会加载工作区数据。"/></div> : null}
          {!protectedPage && activePage === "providers" ? <ProvidersPage key={scopeKey} client={client} workspaceId={workspaceId} providers={providers} loading={loading} canWrite={canWrite} canManageSecrets={canManageWorkspace} isLocalConnection={isLocalConnection} /> : null}
          {!protectedPage && activePage === "accounts" ? <AccountsPage key={scopeKey} client={client} workspaceId={workspaceId} canWrite={canWrite} onNavigate={allowedNavigate} /> : null}
          {!protectedPage && activePage === "messages" ? <MessagesPage key={scopeKey} client={client} workspaceId={workspaceId} providers={providers} canWrite={canWrite} /> : null}
          {!protectedPage && activePage === "audiences" ? <AudiencesPage key={scopeKey} client={client} workspaceId={workspaceId} canWrite={canWrite} /> : null}
          {!protectedPage && activePage === "jobs" ? <JobsPage key={scopeKey} client={client} workspaceId={workspaceId} canWrite={canWrite} onNavigate={allowedNavigate} /> : null}
          {!protectedPage && activePage === "runs" ? <RunsPage key={scopeKey} client={client} workspaceId={workspaceId} requestedRunId={requestedRunId} canWrite={canWrite} onNavigate={allowedNavigate} canCheckReceipt={canWrite} /> : null}
          {!protectedPage && activePage === "agents" ? (globalAdmin ? <AgentsPage key={scopeKey} client={client} /> : <div className="page"><EmptyState icon={<Icon name="agent" />} title="仅系统管理员可管理 Agents" description="请在设置中切换具有相应权限的身份。" /></div>) : null}
          {!protectedPage && activePage === "docs" ? <ApiDocsPage key={scopeKey} client={client} workspaceId={workspaceId} canWrite={canWrite} /> : null}
          {!protectedPage && activePage === "migration" ? (canManageWorkspace ? <ClassicMigrationPage key={scopeKey} client={client} workspaceId={workspaceId} /> : <div className="page"><EmptyState icon={<Icon name="task" />} title="迁移需要 Workspace 管理员权限" description="请在设置中切换身份或选择有权限的工作区。" /></div>) : null}
          {activePage === "settings" ? <SettingsPage key={scopeKey} client={client} workspaceId={workspaceId} onServiceChanged={() => void refresh()} onCredentialsChanged={credentialsChanged} onBeforeScopeChange={confirmScopeChange}
            updates={updates} isLocalConnection={isLocalConnection} session={connected ? session : undefined} onWorkspaceChange={changeWorkspace} /> : null}
          {!implementedPages.includes(activePage) ? (
            <ComingSoon page={activePage} onNavigate={navigate} />
          ) : null}
        </main>
      </div>
      <CommandPalette globalAdmin={globalAdmin} workspaceAdmin={canManageWorkspace} canWrite={canWrite} open={commandOpen} onClose={() => setCommandOpen(false)} onNavigate={(page) => { allowedNavigate(page); setCommandOpen(false); }} />
    </div>
  );
}
