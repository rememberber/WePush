import { useCallback, useEffect, useRef, useState } from "react";
import { type VersionCheck, type WePushClient } from "@wepush-next/api-client";
import { Badge, Button } from "@wepush-next/ui";

interface UpdatePreferences { autoCheck: boolean; autoDownload: boolean }
interface UpdateState {
  currentVersion: string; latestVersion?: string; releaseUrl?: string; releaseNotes?: string;
  status: "idle" | "checking" | "current" | "available" | "downloading" | "ready" | "installing" | "error";
  preferences: UpdatePreferences; percent?: number; checkedAt?: string; message?: string;
  supported: boolean; fileName?: string; installResult?: string; preferencesConfigured?: boolean;
}
export interface DesktopUpdateBridge {
  state(): Promise<UpdateState>;
  preferences(value: UpdatePreferences): Promise<UpdateState>;
  check(): Promise<UpdateState>;
  download(): Promise<UpdateState>;
  install(): Promise<UpdateState>;
  reveal(): Promise<void>;
}

const daily = 24 * 60 * 60 * 1000;
export function useProductUpdates(client: WePushClient, bridge: DesktopUpdateBridge | undefined, connected: boolean) {
  const [desktopState, setDesktopState] = useState<UpdateState>();
  const [serviceState, setServiceState] = useState<VersionCheck>();
  const [error, setError] = useState<string>();
  const [serviceBusy, setServiceBusy] = useState(false);
  const [busy, setBusy] = useState(false);
  // Web choices apply to this service only. No API tokens or telemetry are sent to GitHub.
  const preferenceKey = "wepush.update.autoCheck." + client.baseUrl;
  const [webAutoCheck, setWebAutoCheck] = useState(() => {
    try { return localStorage.getItem(preferenceKey) === "true"; } catch { return false; }
  });
  const checking = useRef(false);
  const serviceChecking = useRef(false);
  const lastChecked = useRef(0);
  const checkService = useCallback(async () => {
    if (serviceChecking.current) return;
    serviceChecking.current = true; setServiceBusy(true); setError(undefined);
    try {
      lastChecked.current = Date.now();
      setServiceState(await client.versionCheck(AbortSignal.timeout(20_000)));
    } catch (problem) { setError(problem instanceof Error ? problem.message : "Service 版本检查失败"); }
    finally { serviceChecking.current = false; setServiceBusy(false); }
  }, [client]);
  const action = useCallback(async (kind: "check" | "download" | "install" | "reveal", preferences?: UpdatePreferences) => {
    if (checking.current) return;
    checking.current = true; setBusy(true); setError(undefined);
    try {
      if (bridge) {
        if (preferences) setDesktopState(await bridge.preferences(preferences));
        else if (kind === "reveal") await bridge.reveal();
        else setDesktopState(await bridge[kind]());
      } else if (kind === "check") {
        await checkService();
      }
    } catch (problem) { setError(problem instanceof Error ? problem.message : "版本操作失败"); }
    finally { setBusy(false); checking.current = false; }
  }, [bridge, checkService]);
  useEffect(() => {
    if (!bridge) return;
    let active = true;
    const poll = () => void bridge.state().then((state) => { if (active) setDesktopState(state); }).catch(() => undefined);
    poll();
    const timer = window.setInterval(poll, 1000);
    return () => { active = false; window.clearInterval(timer); };
  }, [bridge]);
  useEffect(() => {
    if (bridge || !webAutoCheck || !connected) return;
    const check = () => {
      if (Date.now() - lastChecked.current >= daily) void action("check");
    };
    check();
    const timer = window.setInterval(check, 60_000);
    return () => window.clearInterval(timer);
  }, [bridge, webAutoCheck, connected, action]);
  const toggleWeb = (enabled: boolean) => {
    setWebAutoCheck(enabled);
    try { localStorage.setItem(preferenceKey, String(enabled)); } catch { /* session only */ }
    if (enabled) lastChecked.current = 0;
  };
  return { desktopState, serviceState, error, busy, action, webAutoCheck, toggleWeb, desktop: Boolean(bridge), checkService, serviceBusy };
}
export type ProductUpdates = ReturnType<typeof useProductUpdates>;

export function UpdateNotice({ updates, onSettings }: { updates: ProductUpdates; onSettings: () => void }) {
  const state = updates.desktopState;
  const [dismissed, setDismissed] = useState<string>();
  const version = updates.desktop
    ? (state && ["available", "downloading", "ready", "installing"].includes(state.status) ? state.latestVersion : undefined)
    : updates.serviceState?.updateAvailable ? updates.serviceState.latestVersion : undefined;
  if (!version && state?.supported && state.preferencesConfigured === false && !state.preferences.autoCheck) return <div className="update-notice" role="region" aria-label="自动更新设置">
    <span>开启自动检查新版本，及时发现安全与功能更新。</span>
    <div className="update-actions">
      <Button variant="ghost" disabled={updates.busy} onClick={() => void updates.action("check", { autoCheck: true, autoDownload: false })}>启用自动检查</Button>
      <Button variant="ghost" disabled={updates.busy} onClick={() => void updates.action("check", { autoCheck: false, autoDownload: false })}>暂不启用</Button>
    </div>
  </div>;
  if (!version || dismissed === version) return null;
  const description = state?.status === "ready" ? "更新已下载并通过 SHA-256 校验"
    : state?.status === "downloading" ? `正在下载新版 ${state.percent ?? 0}%`
    : state?.status === "installing" ? "正在准备安装更新" : "发现新稳定版";
  return <div className="update-notice" role="status">
    <div><Badge tone="info">Next {version}</Badge> <span>{description}</span></div>
    <div className="update-actions"><Button variant="ghost" onClick={onSettings}>查看更新</Button>
      <Button variant="ghost" onClick={() => setDismissed(version)}>稍后</Button></div>
  </div>;
}

export function ProductUpdatePanel({ updates }: { updates: ProductUpdates }) {
  const { desktopState: state, serviceState: service, action, busy } = updates;
  const blocked = busy || (state && ["checking", "downloading", "installing"].includes(state.status));
  const url = updates.desktop ? state?.releaseUrl ?? "https://github.com/rememberber/WePush/releases" : service?.releaseUrl;
  const showRelease = url === "https://github.com/rememberber/WePush/releases" || url?.startsWith("https://github.com/rememberber/WePush/releases/");
  const labels = { idle: "尚未检查", checking: "正在检查", current: "已是最新版本", available: "发现新版本",
    downloading: "正在下载", ready: "已校验，可安装", installing: "正在准备安装", error: "更新操作失败" };
  return <div className="product-update-panel">
    {updates.desktop ? <>
      <p>Desktop 和内置便携后端作为一个发行包更新，不依赖 Service 在线。用户数据独立保存。</p>
      <div className="update-preferences">
        <label><input type="checkbox" checked={state?.preferences.autoCheck ?? false} disabled={!state || busy}
          onChange={(event) => void action("check", { autoCheck: event.target.checked, autoDownload: event.target.checked && Boolean(state?.preferences.autoDownload) })} /> 启动时及每 24 小时自动检查</label>
        <label><input type="checkbox" checked={state?.preferences.autoDownload ?? false} disabled={!state?.preferences.autoCheck || !state.supported || busy}
          onChange={(event) => void action("check", { autoCheck: true, autoDownload: event.target.checked })} /> 后台自动下载（安装前仍需确认）</label>
      </div>
      <div className="form-actions">
        <Button disabled={Boolean(blocked)} onClick={() => void action("check")}>检查 Desktop 更新</Button>
        {state?.supported && state.fileName && ["available", "error"].includes(state.status) ? <Button variant="primary" disabled={Boolean(blocked)}
          onClick={() => void action("download")}>下载更新</Button> : null}
        {state?.status === "ready" ? <>
          <Button variant="primary" disabled={busy} onClick={() => void action("install")}>退出并自动安装</Button>
          <Button disabled={busy} onClick={() => void action("reveal")}>打开下载位置</Button>
        </> : null}
        {showRelease ? <a href={url} target="_blank" rel="noreferrer">GitHub 发行页</a> : null}
      </div>
      {state ? <div className="update-state" role="status">
        <Badge tone={state.status === "error" ? "danger" : state.status === "ready" ? "success" : "info"}>{labels[state.status]}</Badge>
        <span>Desktop {state.currentVersion}{state.latestVersion ? ` · 最新 ${state.latestVersion}` : ""}</span>
        {state.checkedAt ? <small>检查于 {new Date(state.checkedAt).toLocaleString()}</small> : null}
        {state.status === "downloading" ? <progress value={state.percent ?? 0} max={100} aria-label="更新下载进度" /> : null}
        {state.message ? <p>{state.message}</p> : null}
        {state.installResult ? <small>{state.installResult}</small> : null}
        {state.releaseNotes && state.status !== "current" ? <details><summary>发行说明</summary><pre>{state.releaseNotes}</pre></details> : null}
      </div> : null}
      <p className="update-help">系统服务或远程服务器请由管理员单独升级；权限不足时可使用已下载的校验包手动安装。</p>
      <div className="form-actions"><Button disabled={updates.serviceBusy} onClick={() => void updates.checkService()}>检查连接的 Service 版本</Button></div>
      {service ? <div className={service.successful ? "inline-success" : "inline-error"} role="status">
        {service.successful ? <>Service {service.currentVersion} · 最新 {service.latestVersion} · {service.updateAvailable ? "有新版本" : "已是最新"}</> : service.diagnostic}
      </div> : null}
    </> : <>
      <p>浏览器随 Service 发布；自动检查只在此浏览器连接服务时运行，不会自动重启服务器。</p>
      <div className="update-preferences"><label><input type="checkbox" checked={updates.webAutoCheck}
        onChange={(event) => updates.toggleWeb(event.target.checked)} /> 自动检查 Service 新版本（每 24 小时）</label></div>
      <div className="form-actions"><Button disabled={busy} onClick={() => void action("check")}>检查 Service 更新</Button>
        {showRelease && service?.updateAvailable ? <a href={url} target="_blank" rel="noreferrer">查看发行版及下载</a> : null}
      </div>
      {service ? <div className={service.successful ? "inline-success" : "inline-error"} role="status">
        {service.successful ? <>Service {service.currentVersion} · 最新 {service.latestVersion || "未知"} · {service.updateAvailable ? "有新版本" : "已是最新"}</> : service.diagnostic}
      </div> : null}
      <details><summary>服务器安全升级说明</summary><p>管理员在维护窗口下载对应平台的完整后端包，核对 SHA256SUMS，使用当前安装版的升级脚本：
        Linux / macOS <code>sudo ./install/linux/upgrade.sh &lt;发行包&gt; &lt;SHA256&gt;</code>（macOS 使用 <code>install/macos/upgrade.sh</code>），
        Windows 管理员 PowerShell <code>install\windows\upgrade.ps1 -Archive &lt;发行包&gt; -ExpectedSha256 &lt;SHA256&gt;</code>。
        脚本先备份再升级，验证失败恢复旧版和数据。容器部署请按部署方式升级镜像。</p></details>
    </>}
    {updates.error ? <div className="inline-error" role="alert">{updates.error}</div> : null}
  </div>;
}
