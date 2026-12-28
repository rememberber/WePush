// The shared Web/Electron frontend installs this narrow compatibility adapter
// only inside Tauri. The Rust dispatcher remains independently allowlisted.
import { invoke, isTauri } from "@tauri-apps/api/core";
import { getCurrentWindow } from "@tauri-apps/api/window";
import { probeConnection } from "./native-transport";
import type { DesktopConnectionState, WePushDesktopBridge } from "@wepush-next/features";

const command = <T>(name: string, args: Record<string, unknown> = {}): Promise<T> =>
  invoke<T>("desktop_command", { command: name, args }).catch((error: unknown) => {
    throw error instanceof Error ? error : new Error(String(error));
  });

export const connectionChangedEvent = "wepush-desktop-connection-changed";
const connectionMutation = async (action:string,args:Record<string,unknown>) => {
  const next = await command<DesktopConnectionState>("connection."+action,args);
  window.dispatchEvent(new CustomEvent(connectionChangedEvent,{detail:next}));
  return next;
};

export function installTauriBridge(): boolean {
  if (window.wepushDesktop || !isTauri()) return false;
  const platform = /Mac/.test(navigator.platform) ? "darwin"
    : /Win/.test(navigator.platform) ? "win32" : "linux";
  const bridge: WePushDesktopBridge = {
    platform,
    runtime: "tauri",
    versions: {},
    updates: Object.freeze<NonNullable<WePushDesktopBridge["updates"]>>({
      state: () => command("updates.state"),
      preferences: (preferences) => command("updates.preferences", { preferences }),
      check: () => command("updates.check"),
      download: () => command("updates.download"),
      install: () => command("updates.install"),
      reveal: () => command("updates.reveal"),
    }),
    lifecycle: Object.freeze<NonNullable<WePushDesktopBridge["lifecycle"]>>({
      state: () => command("lifecycle.state"),
      preferences: (preferences) => command("lifecycle.preferences", { preferences }),
      openData: () => command("lifecycle.openData"),
      openBackups: () => command("lifecycle.openBackups"),
      backup: () => command("lifecycle.backup"),
      restore: () => command("lifecycle.restore"),
      importSystem: () => command("lifecycle.importSystem"),
      exportSystem: () => command("lifecycle.exportSystem"),
      upgrade: () => command("lifecycle.upgrade"),
      rollback: () => command("lifecycle.rollback"),
    }),
    connection: Object.freeze<NonNullable<WePushDesktopBridge["connection"]>>({
      state:()=>command("connection.state"),
      add:(revision,name,origin)=>connectionMutation("add",{revision,name,origin}),
      activate:(revision,id,token)=>connectionMutation("activate",{revision,id,token}),
      setToken:(revision,token)=>connectionMutation("setToken",{revision,token}),
      remove:(revision,id)=>connectionMutation("remove",{revision,id}),
      reset:(revision)=>connectionMutation("reset",{revision}),
      test:async(revision)=>{
        const state=await command<DesktopConnectionState>("connection.state");
        if(state.revision!==revision)throw new Error("连接已切换，请重新测试");
        return probeConnection(state);
      }
    }),
    token: Object.freeze<NonNullable<WePushDesktopBridge["token"]>>({
      // Retain the compatibility shape, never expose native Token plaintext.
      load: async () => "",
      save: async () => { throw new Error("请通过 Service 连接管理凭据"); },
      clear: async () => { throw new Error("请通过 Service 连接管理凭据"); },
    }),
    ai: Object.freeze<NonNullable<WePushDesktopBridge["ai"]>>({
      install: (target, url, workspace) => command("ai.install", { target, url, workspace }),
    }),
    service: Object.freeze<NonNullable<WePushDesktopBridge["service"]>>({
      status: () => command("service.status"),
      start: () => command("service.start"),
      startPortable: () => command("service.startPortable"),
      selectPortable: () => command("service.selectPortable"),
      stop: () => command("service.stop"),
      stopPortable: () => command("service.stopPortable"),
      startSystem: () => command("service.startSystem"),
      stopSystem: () => command("service.stopSystem"),
      logs: () => command("service.logs"),
      diagnose: () => command("service.diagnose"),
    }),
    plugins: Object.freeze<NonNullable<WePushDesktopBridge["plugins"]>>({
      selectAndStage: () => command("plugins.selectAndStage"),
      activate: (name) => command("plugins.activate", { name }),
      rollback: (name) => command("plugins.rollback", { name }),
    }),
  };
  Object.defineProperty(window, "wepushDesktop", { value: Object.freeze(bridge), enumerable: true });
  // WebKit does not implement Electron's CSS app-region. Preserve native traffic
  // lights and drag only the blank header, never interactive descendants.
  if (platform === "darwin") document.addEventListener("mousedown", (event) => {
    if (event.button !== 0 || !(event.target instanceof Element)) return;
    if (!event.target.closest(".sidebar-window-drag, .brand-row, .topbar")) return;
    if (event.target.closest("button, a, input, select, textarea, [role=button], [contenteditable=true], .connection-pill")) return;
    void getCurrentWindow().startDragging().catch(() => { /* system title bar remains usable */ });
  });
  // Keep all privileged webview content local. Existing docs/release links open
  // in the user's browser through the native dispatcher's independent URL allowlist.
  document.addEventListener("click", (event) => {
    if (!(event.target instanceof Element)) return;
    const anchor = event.target.closest<HTMLAnchorElement>('a[target="_blank"]');
    if (!anchor || anchor.hasAttribute("download")) return;
    event.preventDefault();
    const url = new URL(anchor.href);
    const official = url.origin === "https://github.com" &&
      (url.pathname === "/rememberber/WePush" || url.pathname.startsWith("/rememberber/WePush/"));
    const localApi = url.origin === "http://127.0.0.1:18990" && url.pathname === "/openapi.yaml";
    if (url.username || url.password || !(official || localApi)) return;
    void command("app.openExternal", { url: url.href }).catch(() => window.alert("无法打开链接，请在浏览器中手动访问。"));
  });
  return true;
}

export function notifyDesktopReady(): void {
  void invoke("desktop_ready").catch(() => { /* updater readiness handshake is non-blocking */ });
}
