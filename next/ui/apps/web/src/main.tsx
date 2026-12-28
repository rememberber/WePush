import { StrictMode, useEffect, useMemo, useState } from "react";
import { createRoot } from "react-dom/client";

import "tailwindcss";
import "@wepush-next/design-tokens/theme.css";
import "@wepush-next/features/styles.css";
import { WePushApp, type DesktopConnectionState } from "@wepush-next/features";
import { createNativeTransport } from "./native-transport";
import { installTauriBridge, notifyDesktopReady, connectionChangedEvent } from "./tauri-bridge";
import "./webview-compat";

const tauri = installTauriBridge();

try {
  const stored = localStorage.getItem("wepush.theme");
  document.documentElement.dataset.theme = stored === "light" || stored === "dark" ? stored
    : window.matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light";
} catch { /* React applies the system theme after mounting */ }

const root = document.getElementById("root");
if (!root) {
  throw new Error("Missing #root application mount point");
}

function DesktopRoot() {
  const bridge = window.wepushDesktop?.connection;
  const [state,setState]=useState<DesktopConnectionState>();
  const [error,setError]=useState<string>();
  const [attempt,setAttempt]=useState(0);
  useEffect(()=>{
    if(!bridge)return;
    let live=true;
    const changed=(event:Event)=>setState((event as CustomEvent<DesktopConnectionState>).detail);
    window.addEventListener(connectionChangedEvent,changed);
    void bridge.state().then(value=>{if(live){setState(value);setError(undefined);}})
      .catch(cause=>{if(live)setError(cause instanceof Error?cause.message:String(cause));});
    return ()=>{live=false;window.removeEventListener(connectionChangedEvent,changed);};
  },[bridge,attempt]);
  // Preserve the same immutable transport until scope/credential changes. A new
  // scope remounts all pages and cancels existing effects/drafts atomically.
  const origin=state?.profiles.find(row=>row.id===state.activeId)?.origin;
  const transport=useMemo(()=>state?createNativeTransport(state):undefined,[state?.revision,origin]);
  if(!state||!origin||!transport)return <div className="page" role="status"><p>{error??"正在加载 Desktop Service 连接…"}</p>{error?<button type="button" onClick={()=>setAttempt(value=>value+1)}>重试</button>:null}</div>;
  return <WePushApp key={state.revision} apiBaseUrl={origin} transport={transport} connectionBlocked={state.blocked}/>;
}

createRoot(root).render(<StrictMode>{tauri?<DesktopRoot/>:<WePushApp/>}</StrictMode>);

if (tauri) requestAnimationFrame(() => requestAnimationFrame(notifyDesktopReady));
