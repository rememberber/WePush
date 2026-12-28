import { type AiIntegrationBridge } from "./ai-integration";
import { type DesktopUpdateBridge } from "./updates";
import { type LifecycleBridge } from "./portable-lifecycle";

export interface DesktopCommandResult { ok: boolean; message: string; output: string; name?: string }

export interface DesktopServiceStatus { installed: boolean; running: boolean; platform: string; detail: string; systemRunning?: boolean;
  portable?: { available: boolean; owned: boolean; root?: string; running: boolean; phase?: "starting" | "running" | "stopping" | "stopped"; detail: string } }

export interface DesktopConnectionProfile { id: string; name: string; origin: string; hasToken: boolean }
export interface DesktopConnectionState {
  profiles: DesktopConnectionProfile[]; activeId: string; revision: string;
  edition: "full" | "lite" | "unknown"; blocked: boolean;
}
export interface DesktopConnectionProbe { product: string; version: string; mode: string; workspaces: Array<{ id: string; name: string }>; }
export interface DesktopConnectionBridge {
  state(): Promise<DesktopConnectionState>;
  add(revision:string,name:string,origin:string): Promise<DesktopConnectionState>;
  activate(revision:string,id:string,token?:string): Promise<DesktopConnectionState>;
  setToken(revision:string,token:string): Promise<DesktopConnectionState>;
  remove(revision:string,id:string): Promise<DesktopConnectionState>;
  reset(revision:string): Promise<DesktopConnectionState>;
  test(revision:string): Promise<DesktopConnectionProbe>;
}
export interface WePushDesktopBridge {
  connection?: DesktopConnectionBridge;
  ai?: AiIntegrationBridge;
  updates?: DesktopUpdateBridge;
  lifecycle?: LifecycleBridge;
  platform: string;
  versions: { chrome?: string; electron?: string; tauri?: string };
  runtime?: "tauri";
  token: { load(): Promise<string>; save(token: string): Promise<void>; clear(): Promise<void> };
  service: {
    status(): Promise<DesktopServiceStatus>;
    start(): Promise<DesktopCommandResult>;
    startPortable(): Promise<DesktopCommandResult>;
    selectPortable(): Promise<DesktopCommandResult>;
    stop(): Promise<DesktopCommandResult>;
    stopPortable(): Promise<DesktopCommandResult>;
    startSystem(): Promise<DesktopCommandResult>;
    stopSystem(): Promise<DesktopCommandResult>;
    logs(): Promise<DesktopCommandResult>;
    diagnose(): Promise<DesktopCommandResult>;
  };
  plugins: {
    selectAndStage(): Promise<DesktopCommandResult>;
    activate(name: string): Promise<DesktopCommandResult>;
    rollback(name: string): Promise<DesktopCommandResult>;
  };
}

declare global {
  interface Window { wepushDesktop?: WePushDesktopBridge }
}
