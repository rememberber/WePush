import { type AiIntegrationBridge } from "./ai-integration";
import { type DesktopUpdateBridge } from "./updates";
import { type LifecycleBridge } from "./portable-lifecycle";

export interface DesktopCommandResult { ok: boolean; message: string; output: string; name?: string }

export interface DesktopServiceStatus { installed: boolean; running: boolean; platform: string; detail: string; systemRunning?: boolean;
  portable?: { available: boolean; owned: boolean; root?: string; running: boolean; phase?: "starting" | "running" | "stopping" | "stopped"; detail: string } }

export interface WePushDesktopBridge {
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
