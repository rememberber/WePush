import { useCallback, useEffect, useRef, useState } from "react";
import type { DesktopServiceStatus } from "./desktop-bridge";

/** Compact link to the existing owned-backend controls; never operates system services. */
export function PortableQuickControl({ canControl, activeRuns, onChanged, onSettings }: {
  canControl: boolean; activeRuns: number; onChanged: () => void; onSettings: () => void;
}) {
  const bridge = window.wepushDesktop?.service;
  const [status, setStatus] = useState<DesktopServiceStatus>();
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const inFlight = useRef(false);
  const generation = useRef(0);
  const refresh = useCallback(async () => {
    if (!bridge || inFlight.current || document.hidden) return;
    const current = ++generation.current;
    inFlight.current = true;
    try {
      const next = await bridge.status();
      if (current === generation.current) setStatus(next);
    } catch {
      if (current === generation.current) setStatus(undefined);
    } finally { inFlight.current = false; }
  }, [bridge]);
  useEffect(() => {
    void refresh();
    const timer = window.setInterval(() => void refresh(), 5_000);
    const visible = () => { if (!document.hidden) void refresh(); };
    document.addEventListener("visibilitychange", visible);
    return () => {
      ++generation.current;
      window.clearInterval(timer);
      document.removeEventListener("visibilitychange", visible);
    };
  }, [refresh]);

  const owned = Boolean(status?.portable?.owned);
  const phase = status?.portable?.phase ?? (owned && status?.portable?.running ? "running" : owned ? "starting" : "stopped");
  const mayStart = Boolean(status && !status.installed && !status.running && status.portable?.available && !owned);
  const mayStop = owned && phase === "running";
  const label = !status ? "后端检测中" : phase === "running" ? "便携后端运行中" : phase === "starting" ? "便携后端启动中" : phase === "stopping" ? "便携后端停止中" : status.systemRunning || status.running ? "独立 Service 运行中" : "便携后端未运行";
  async function operate() {
    if (!bridge || !canControl || busy || inFlight.current || (!mayStart && !mayStop)) return;
    if (mayStop && !window.confirm(`停止此程序管理的便携式后端？当前活动运行：${activeRuns}；这可能中断工作。不会停止系统服务。`)) return;
    setBusy(true); setMessage(""); inFlight.current = true;
    try {
      const now = await bridge.status();
      if (mayStop && !now.portable?.owned) throw new Error("后端所有权已变化，请前往设置检查。");
      if (mayStart && (now.running || now.installed || !now.portable?.available || now.portable.owned)) throw new Error("本机后端状态已变化，请前往设置检查。");
      const result = await (mayStop ? bridge.stopPortable() : bridge.startPortable());
      setMessage(result.ok ? "" : result.message);
      setStatus(await bridge.status());
      if (result.ok) onChanged();
    } catch (error) { setMessage(error instanceof Error ? error.message : "本机后端操作失败"); }
    finally { inFlight.current = false; setBusy(false); }
  }

  if (!bridge) return null;
  return <section className="portable-quick" aria-label="本机便携式后端">
    <button type="button" className="portable-quick-label" onClick={onSettings} title={label}>{label}</button>
    {canControl && (mayStart || mayStop) ? <button type="button" className="portable-quick-button" onClick={() => void operate()} disabled={busy}>{busy ? "处理中…" : mayStop ? "停止" : "启动"}</button> : null}
    {message ? <small role="status" title={message}>{message}</small> : null}
  </section>;
}
