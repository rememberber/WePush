import { useEffect, useRef, useState } from "react";
import { Badge, Button } from "@wepush-next/ui";
import { type DesktopCommandResult, type DesktopServiceStatus } from "./desktop-bridge";
import { PanelHeader } from "./feature-shared";

export function LocalServiceSetup({ onChanged }: { onChanged: () => void }) {
  const desktop = window.wepushDesktop;
  const [status, setStatus] = useState<DesktopServiceStatus>();
  const [result, setResult] = useState<DesktopCommandResult>();
  const [busy, setBusy] = useState<string>();
  const operating = useRef(false);
  const statusRequest = useRef(0);
  useEffect(() => {
    if (!desktop) return;
    let active = true;
    const check = () => {
      if (operating.current) return;
      const request = ++statusRequest.current;
      void desktop.service.status().then((next) => {
        if (active && request === statusRequest.current) setStatus(next);
      }).catch((error: unknown) => {
        if (active && request === statusRequest.current) setResult({ ok: false, message: String(error), output: "" });
      });
    };
    check();
    const timer = window.setInterval(check, 5_000);
    return () => { active = false; window.clearInterval(timer); };
  }, [desktop]);

  async function operate(action: "startSystem" | "startPortable" | "selectPortable" | "stopPortable" | "stopSystem" | "logs" | "diagnose") {
    if (!desktop || operating.current) return;
    operating.current = true;
    ++statusRequest.current;
    setBusy(action); setResult(undefined);
    try {
      const next = await desktop.service[action]();
      setResult(next);
      setStatus(await desktop.service.status());
      if (action === "startSystem" || action === "startPortable" || action === "stopPortable" || action === "stopSystem") onChanged();
    } catch (error) {
      setResult({ ok: false, message: error instanceof Error ? error.message : String(error), output: "" });
    } finally { operating.current = false; setBusy(undefined); }
  }

  const portable = status?.portable;
  const portablePhase = busy === "startPortable" ? "starting" : busy === "stopPortable" ? "stopping" :
    portable?.phase ?? (portable?.running ? "running" : portable?.owned ? "starting" : "stopped");
  const portableRunning = portablePhase === "running";
  const portableActive = portablePhase !== "stopped";
  const portableChanging = portablePhase === "starting" || portablePhase === "stopping";
  const systemRunning = status?.systemRunning ?? Boolean(status?.installed && status?.running && !portable?.owned);
  const systemChanging = busy === "startSystem" || busy === "stopSystem";
  const portableLabel = !status ? "检测中" : portablePhase === "starting" ? "启动中" : portablePhase === "stopping" ? "停止中" :
    portableRunning ? "运行中" : "已停止";
  const systemLabel = !status ? "检测中" : busy === "startSystem" ? "启动中" : busy === "stopSystem" ? "停止中" :
    systemRunning ? "运行中" : status.installed ? "已停止" : "未安装";
  const confirmStop = (mode: "便携式后端" | "系统服务") => window.confirm("停止" + mode + "可能中断正在执行的任务，确定停止？");

  return <section className="panel recent-panel service-setup">
    <PanelHeader title="本机 WePush Next Service" description="首次使用：先启动后端，再配置 Provider、消息和受众。"
      action={<Badge tone={status?.running ? "success" : "neutral"}>{status?.running ? "运行中" : !status && desktop ? "检测中" : "未运行"}</Badge>} />
    <div className="service-setup-options">
      <div role="group" aria-label="便携式后端"><div className="service-option-heading"><h3>便携式启动（个人电脑推荐）</h3>
        {desktop ? <span aria-live="polite"><Badge tone={portableRunning ? "success" : portableChanging ? "info" : "neutral"}>{portableLabel}</Badge></span> : null}</div>
        <p>无需管理员权限、无需安装系统服务。使用内置后端或官方完整后端包，数据保存在当前用户的独立目录；退出 Desktop 会停止该 Desktop 启动的后端。</p>
        {desktop ? <>
          <p>{portableActive ? "此后端由 Desktop 管理，停止后保留本机数据。" : status?.installed ? "检测到已安装的系统 Service，请使用下方系统服务选项，避免两套数据冲突。" :
            portable?.available ? "已找到后端发行包，可以直接启动。" : "尚未找到后端。请从官方发行页下载含 Java runtime 的完整后端包并解压，选择解压后的目录（包含 lib/ 和 runtime/）。"}</p>
          <div className="form-actions">
            {!portableActive && !status?.installed && !portable?.available ? <Button disabled={Boolean(busy) || !status} onClick={() => void operate("selectPortable")}>选择已解压后端包</Button> : null}
            <Button variant={portableActive ? "secondary" : "primary"}
              disabled={Boolean(busy) || !status || portableChanging || (!portableActive && (!portable?.available || status.installed || status.running))}
              onClick={() => { if (portableActive) { if (confirmStop("便携式后端")) void operate("stopPortable"); } else void operate("startPortable"); }}>
              {portablePhase === "starting" ? "正在启动便携式后端…" : portablePhase === "stopping" ? "正在停止便携式后端…" : portableActive ? "停止便携式后端" : "启动便携式后端"}
            </Button>
          </div></> : <p>下载并解压完整后端包，在解压目录运行 <code>bin/wepush-service</code>（Windows 使用对应启动脚本），再重新连接。</p>}
      </div>
      <div role="group" aria-label="系统服务"><div className="service-option-heading"><h3>系统服务（长期后台运行）</h3>
        {desktop ? <span aria-live="polite"><Badge tone={systemRunning ? "success" : systemChanging ? "info" : "neutral"}>{systemLabel}</Badge></span> : null}</div>
        <p>适合关闭 Desktop 后仍需持续运行、调度的场景。{desktop && status?.installed ? "已检测到系统 Service。" : "请从发行页下载完整后端包，校验 SHA256SUMS，解压后进入目录执行下方安装命令。此操作需要管理员权限。"}</p>
        {!status?.installed ? <div className="service-install-command">
          {desktop?.platform !== "win32" ? <p>macOS / Linux：<code>sudo ./install/install.sh</code></p> : null}
          {!desktop || desktop.platform === "win32" ? <p>Windows 管理员 PowerShell：<code>{"& .\\install\\install.ps1"}</code></p> : null}
        </div> : null}
        {desktop && status?.installed ? <div className="form-actions"><Button variant={systemRunning ? "secondary" : "primary"}
          disabled={Boolean(busy) || (!systemRunning && portableActive)}
          onClick={() => { if (systemRunning) { if (confirmStop("系统服务")) void operate("stopSystem"); } else void operate("startSystem"); }}>
          {busy === "startSystem" ? "正在启动系统服务…" : busy === "stopSystem" ? "正在停止系统服务…" : systemRunning ? "停止系统服务" : "启动系统服务"}
        </Button></div> : null}
        <p><a href="https://github.com/rememberber/WePush/releases" target="_blank" rel="noreferrer">查看官方发行包与安装说明 ↗</a></p>
      </div>
    </div>
    {status?.detail ? <details><summary>当前检测详情</summary><pre className="response-body"><code>{status.detail}</code></pre></details> : null}
    {result ? <div className={result.ok ? "inline-success" : "inline-error"} role="status">{result.message}</div> : null}
    {result?.output && result.output !== result.message ? <pre className="response-body"><code>{result.output}</code></pre> : null}
    {desktop ? <div className="form-actions">
      <Button disabled={Boolean(busy)} onClick={() => void operate("logs")}>最近日志</Button>
      <Button disabled={Boolean(busy)} onClick={() => void operate("diagnose")}>诊断</Button>
      <Button disabled={Boolean(busy)} onClick={onChanged}>重新连接</Button>
    </div> : <Button onClick={onChanged}>重新连接</Button>}
  </section>;
}
