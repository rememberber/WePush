import { contextBridge, ipcRenderer } from "electron";

contextBridge.exposeInMainWorld("wepushDesktop", Object.freeze({
  platform: process.platform,
  versions: Object.freeze({
    chrome: process.versions.chrome,
    electron: process.versions.electron,
  }),
  updates: Object.freeze({
    state: () => ipcRenderer.invoke("wepush:update:state"),
    preferences: (preferences: { autoCheck: boolean; autoDownload: boolean }) => ipcRenderer.invoke("wepush:update:preferences", preferences),
    check: () => ipcRenderer.invoke("wepush:update:check"),
    download: () => ipcRenderer.invoke("wepush:update:download"),
    install: () => ipcRenderer.invoke("wepush:update:install"),
    reveal: () => ipcRenderer.invoke("wepush:update:reveal"),
  }),
  lifecycle: Object.freeze({
    state: () => ipcRenderer.invoke("wepush:lifecycle:state"),
    preferences: (preferences: { firstRunComplete?: boolean; launchAtLogin?: boolean; autoStartPortable?: boolean }) =>
      ipcRenderer.invoke("wepush:lifecycle:preferences", preferences),
    openData: () => ipcRenderer.invoke("wepush:lifecycle:open-data"),
    openBackups: () => ipcRenderer.invoke("wepush:lifecycle:open-backups"),
    backup: () => ipcRenderer.invoke("wepush:lifecycle:backup"),
    restore: () => ipcRenderer.invoke("wepush:lifecycle:restore"),
    importSystem: () => ipcRenderer.invoke("wepush:lifecycle:import-system"),
    exportSystem: () => ipcRenderer.invoke("wepush:lifecycle:export-system"),
    upgrade: () => ipcRenderer.invoke("wepush:lifecycle:upgrade"),
    rollback: () => ipcRenderer.invoke("wepush:lifecycle:rollback"),
  }),
  token: Object.freeze({
    load: () => ipcRenderer.invoke("wepush:token:load") as Promise<string>,
    save: (token: string) => ipcRenderer.invoke("wepush:token:save", token) as Promise<void>,
    clear: () => ipcRenderer.invoke("wepush:token:clear") as Promise<void>,
  }),
  ai: Object.freeze({
    install: (target: "codex" | "skill" | "generic", url: string, workspace: string) =>
      ipcRenderer.invoke("wepush:ai:install", target, url, workspace),
  }),
  service: Object.freeze({
    status: () => ipcRenderer.invoke("wepush:service:status"),
    start: () => ipcRenderer.invoke("wepush:service:start"),
    startPortable: () => ipcRenderer.invoke("wepush:service:portable-start"),
    selectPortable: () => ipcRenderer.invoke("wepush:service:select-portable"),
    stop: () => ipcRenderer.invoke("wepush:service:stop"),
    stopPortable: () => ipcRenderer.invoke("wepush:service:portable-stop"),
    startSystem: () => ipcRenderer.invoke("wepush:service:system-start"),
    stopSystem: () => ipcRenderer.invoke("wepush:service:system-stop"),
    logs: () => ipcRenderer.invoke("wepush:service:logs"),
    diagnose: () => ipcRenderer.invoke("wepush:service:diagnose"),
  }),
  plugins: Object.freeze({
    selectAndStage: () => ipcRenderer.invoke("wepush:plugin:select-stage"),
    activate: (name: string) => ipcRenderer.invoke("wepush:plugin:activate", name),
    rollback: (name: string) => ipcRenderer.invoke("wepush:plugin:rollback", name),
  }),
}));
