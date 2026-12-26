import { useCallback, useEffect, useState } from "react";
import { Button } from "@wepush-next/ui";
import "./portable-lifecycle.css";

interface Result { ok: boolean; message: string; output: string }
interface Preferences { firstRunComplete: boolean; launchAtLogin: boolean; autoStartPortable: boolean }
interface LifecycleState {
  preferences: Preferences;
  busy: boolean;
  stopped: boolean;
  ownedRunning: boolean;
  recoveryPending: boolean;
  rollbackAvailable: boolean;
  dataRoot: string;
  backupsRoot: string;
  backendVersion: string;
  initialized: boolean;
  ports: { port: number; occupied: boolean; owned: boolean }[];
}
interface LifecycleBridge {
  state(): Promise<LifecycleState>;
  preferences(value: Partial<Preferences>): Promise<Result>;
  openData(): Promise<Result>;
  openBackups(): Promise<Result>;
  backup(): Promise<Result>;
  restore(): Promise<Result>;
  importSystem(): Promise<Result>;
  exportSystem(): Promise<Result>;
  upgrade(): Promise<Result>;
  rollback(): Promise<Result>;
}
function getLifecycleBridge() {
  return (window as unknown as { wepushDesktop?: { lifecycle?: LifecycleBridge } }).wepushDesktop?.lifecycle;
}

export function PortableLifecyclePanel({ onChanged }: { onChanged: () => void }) {
  const bridge = getLifecycleBridge();
  const [state, setState] = useState<LifecycleState>();
  const [result, setResult] = useState<Result>();
  const [busy, setBusy] = useState(false);
  const refresh = useCallback(async () => {
    if (!bridge) return;
    try { setState(await bridge.state()); }
    catch (error) { setResult({ ok: false, message: String(error), output: "" }); }
  }, [bridge]);
  useEffect(() => {
    if (!bridge) return;
    void refresh();
    const timer = window.setInterval(() => void refresh(), 5000);
    return () => window.clearInterval(timer);
  }, [bridge, refresh]);
  if (!bridge) return null;
  const act = async (operation: () => Promise<Result>, changed = false) => {
    if (busy) return;
    setBusy(true); setResult(undefined);
    try {
      const response = await operation();
      setResult(response);
      if (changed) onChanged();
    } catch (error) { setResult({ ok: false, message: error instanceof Error ? error.message : String(error), output: "" }); }
    finally { await refresh(); setBusy(false); }
  };
  const disabled = busy || !state || state.busy;
  const maintenance = disabled || !state.stopped || state.recoveryPending;
  const conflict = state?.ports.some((port) => port.occupied && !port.owned);
  return <section className="panel portable-lifecycle-panel" aria-label="便携式后端与数据维护">
    <header className="portable-lifecycle-heading">
      <div><h3>便携式后端与数据维护</h3><p>个人电脑自带的独立运行环境；不会自动操作安装于系统的 Service。</p></div>
      {state && <span className="portable-lifecycle-version">后端版本 {state.backendVersion}</span>}
    </header>
    {state && !state.preferences.firstRunComplete && !state.initialized &&
      <div className="portable-guide">
        <h4>首次启动 · 三步开始</h4>
        <ol><li>选择便携式启动，无需管理员权限；安装版适合长期后台调度。</li>
          <li>在本机 Service 卡片启动后端，等待界面显示已连接。</li>
          <li>配置账号及消息，导入受众后先使用 Dry Run。</li></ol>
        <Button variant="secondary" disabled={disabled} onClick={() => void act(() => bridge.preferences({ firstRunComplete: true }))}>知道了</Button>
      </div>}
    <div className="portable-lifecycle-grid">
      <article>
        <h4>启动偏好与端口诊断</h4>
        <label className="portable-lifecycle-toggle"><input type="checkbox" checked={state?.preferences.launchAtLogin ?? false} disabled={disabled}
          onChange={(event) => void act(() => bridge.preferences({ launchAtLogin: event.currentTarget.checked }))} /> 登录系统时启动 Desktop</label>
        <label className="portable-lifecycle-toggle"><input type="checkbox" checked={state?.preferences.autoStartPortable ?? false} disabled={disabled}
          onChange={(event) => void act(() => bridge.preferences({ autoStartPortable: event.currentTarget.checked }))} /> 打开 Desktop 后自动启动便携后端</label>
        <p>默认关闭；自动启动不会控制既有系统服务。开启前请确认调度任务。</p>
        <div className="portable-port-list">{state?.ports.map((item) =>
          <span key={item.port} className={item.occupied && !item.owned ? "portable-port-conflict" : ""}>
            {item.port} · {item.occupied ? item.owned ? "便携后端运行中" : "已占用" : "空闲"}
          </span>)}</div>
        {conflict && <div className="inline-error">端口已被其他服务占用。可连接已有 Service，或停止不再需要的程序后刷新；不会强制关闭任何进程。</div>}
        <Button disabled={disabled} onClick={() => void refresh()}>刷新端口状态</Button>
      </article>
      <article>
        <h4>备份与恢复</h4>
        <p>备份会在需要时先安全停止便携后端并保持停止；恢复仅在停止时执行。备份含主密钥，请在可信私人目录妥善保存；恢复不自动启动。</p>
        <div className="form-actions">
          <Button disabled={disabled} onClick={() => void act(bridge.openData)}>打开数据目录</Button>
          <Button disabled={disabled || state.recoveryPending || (!state.stopped && !state.ownedRunning) || !state.initialized} onClick={() => void act(bridge.backup, true)}>一键备份</Button>
          <Button disabled={maintenance} onClick={() => void act(bridge.restore, true)}>恢复便携备份</Button>
        </div>
      </article>
      <article>
        <h4>手动升级与回滚</h4>
        <p>请选择已经校验 SHA256SUMS 且保留官方目录名称的完整新版后端。升级前保留数据快照并验证实际运行；失败恢复原版本和数据。</p>
        {state?.recoveryPending && <div className="inline-error">此前升级未完成，必须先回滚，暂不可启动新后端。</div>}
        <div className="form-actions">
          <Button disabled={maintenance} onClick={() => void act(bridge.upgrade, true)}>选择新版后端并升级</Button>
          <Button disabled={disabled || !state?.stopped || !state.rollbackAvailable} onClick={() => void act(bridge.rollback, true)}>回滚后端与数据</Button>
          <Button disabled={disabled} onClick={() => void act(bridge.openBackups)}>打开升级备份目录</Button>
        </div>
      </article>
      <article>
        <h4>系统 Service 数据迁移</h4>
        <p>仅支持默认 Standalone 本地 SQLite 及文件存储。先按官方文档 backup 并解压（含 BACKUP-MANIFEST、SHA256SUMS、payload）。迁移不是合并，源服务和源备份不会被修改。</p>
        <div className="form-actions">
          <Button disabled={maintenance} onClick={() => void act(bridge.importSystem, true)}>导入离线系统备份</Button>
          <Button disabled={maintenance || !state?.initialized} onClick={() => void act(bridge.exportSystem)}>生成系统迁移恢复包</Button>
        </div>
        <p>导出需选择目标平台官方备份作为配置模板，再由管理员使用对应 restore 脚本恢复。避免同时运行两份任务调度。</p>
      </article>
    </div>
    {state && !state.stopped && <p className="portable-lifecycle-hint">停止便携后端后可执行数据维护。系统 Service 不会由这些操作停止。</p>}
    {busy && <p role="status">正在执行维护，请勿退出 Desktop…</p>}
    {result && <div className={result.ok ? "inline-success" : "inline-error"} role="status">
      <strong>{result.message}</strong>{result.output && <p className="portable-lifecycle-output">{result.output}</p>}
    </div>}
  </section>;
}
