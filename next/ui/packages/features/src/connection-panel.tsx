import { useEffect, useRef, useState } from "react";
import { Badge, Button, Spinner } from "@wepush-next/ui";
import { type DesktopConnectionBridge, type DesktopConnectionProbe, type DesktopConnectionState } from "./desktop-bridge";
import { PanelHeader } from "./feature-shared";

interface Props {
  connection: DesktopConnectionBridge;
  onChanged: () => void;
  onBeforeSwitch?: () => boolean;
}

export function ConnectionPanel({ connection, onChanged, onBeforeSwitch }: Props) {
  const [state,setState]=useState<DesktopConnectionState>();
  const [name,setName]=useState("");
  const [origin,setOrigin]=useState("");
  const [token,setToken]=useState("");
  const [selectedId,setSelectedId]=useState<string>();
  const [candidate,setCandidate]=useState("");
  const [result,setResult]=useState<DesktopConnectionProbe>();
  const [busy,setBusy]=useState<string>();
  const [error,setError]=useState<string>();
  const alive=useRef(false);
  const operating=useRef(false);
  const active=state?.profiles.find(row=>row.id===state.activeId);
  const local=active?.id==="local";
  const selected=state?.profiles.find(row=>row.id===selectedId)||active;

  useEffect(()=>{
    alive.current=true;
    void connection.state().then(next=>{if(alive.current)setState(next);}).catch(cause=>{
      if(alive.current)setError(cause instanceof Error?cause.message:"无法读取 Service 连接");
    });
    return()=>{alive.current=false;};
  },[connection]);

  async function perform(action:string, operation:()=>Promise<DesktopConnectionState>, scopeChange=false) {
    if(operating.current)return;
    if(scopeChange && !(onBeforeSwitch ? onBeforeSwitch() : window.confirm("切换连接或身份会清除当前页面未保存的草稿，确定继续？")))return;
    operating.current=true;setBusy(action);setError(undefined);setResult(undefined);
    try{
      const next=await operation();
      if(alive.current){setState(next);setToken("");setCandidate("");setSelectedId(undefined);}
      if(scopeChange)onChanged();
    }catch(cause){if(alive.current)setError(cause instanceof Error?cause.message:"Service 连接操作失败");}
    finally{operating.current=false;if(alive.current)setBusy(undefined);}
  }

  async function test(){
    if(!state||operating.current)return;
    operating.current=true;setBusy("test");setResult(undefined);setError(undefined);
    try{
      const probe=await connection.test(state.revision);
      if(alive.current)setResult(probe);
    }catch(cause){if(alive.current)setError(cause instanceof Error?cause.message:"Service 测试连接失败");}
    finally{operating.current=false;if(alive.current)setBusy(undefined);}
  }

  return <section className="panel recent-panel connection-panel">
    <PanelHeader title="Service 连接" description="本机 Full/Lite 与自部署远端 Service。不同源站的凭据隔离，切换时不沿用身份、工作区或旧请求。" action={<Badge tone={local?"info":"neutral"}>{local?"本机范围":"远端范围"}</Badge>}/>
    {!state?<div className="loading-row">{!error?<><Spinner/>读取连接配置…</>:null}</div>:null}
    {state?.blocked?<div className="inline-error" role="alert">
      连接配置损坏，已阻止所有自动请求。重置会保留原配置备份，不清除系统凭据。
      <div className="form-actions"><Button disabled={Boolean(busy)} onClick={()=>void perform("reset",()=>connection.reset(state.revision),true)}>重置连接配置</Button></div>
    </div>:null}
    {state&&!state.blocked&&active?<>
      <p><strong>{active.name}</strong> · <code>{active.origin}</code> · Desktop {state.edition==="unknown"?"开发版":state.edition.toUpperCase()}</p>
      <p>{local?(state.edition==="lite"?"Lite 不内置便携式后端。可连接独立安装的本机 Service，或添加 HTTPS 远端连接。":"本机连接仅管理本机后端；远端 Service 不受本机生命周期操作影响。")
        :"当前为远端连接，仅通过通过 WebPKI TLS 证书校验（不接受私有 CA 或自签名证书）的 HTTPS API 访问。远端后端的启停、数据备份、插件以及升级须由服务器管理员独立执行。切换连接不会自动启停本机后端。"}</p>
      <div className="compact-form">
        <label className="simple-field"><span>选择连接</span>
          <select aria-label="选择连接" value={selected?.id??active.id} disabled={Boolean(busy)} onChange={event=>{setSelectedId(event.target.value);setCandidate("");setResult(undefined);setError(undefined);}}>
            {state.profiles.map(profile=><option key={profile.id} value={profile.id}>{profile.name} · {profile.origin}</option>)}
          </select>
        </label>
        {selected&&selected.id!==active.id?<div className="compact-form">
          <label className="simple-field"><span>目标源站的 API Token（可选，只写）</span><input type="password" autoComplete="off" spellCheck={false} disabled={Boolean(busy)} value={candidate} onChange={event=>setCandidate(event.target.value)} placeholder={selected.hasToken?"留空使用已登记凭据":"如远端要求认证，请输入 Token"}/></label>
          <p>{selected.id==="local"?"本机后端未启动时也可切回本机连接。":"先验证目标 Service 的版本和工作区访问权限，再切换；失败不会改变当前连接或已保存凭据。"}</p>
          <div className="form-actions"><Button variant="primary" disabled={Boolean(busy)} onClick={()=>void perform("activate",()=>connection.activate(state.revision,selected.id,candidate.trim()||undefined),true)}>{busy==="activate"?"验证中…":selected.id==="local"?"切换到本机":"验证并切换"}</Button></div>
        </div>:null}
        <label className="simple-field"><span>当前连接的 API Token（只写）</span>
          <input type="password" autoComplete="off" spellCheck={false} value={token} disabled={Boolean(busy)} placeholder={active.hasToken?"已登记系统凭据；输入新 Token 替换":"输入 wpu.… 或 bootstrap token"} onChange={event=>setToken(event.target.value)} />
        </label>
        <p>Token 始终绑定此源站，由操作系统安全存储保护。锁定或不可用时拒绝保存明文；若服务要求认证，请先验证并保存 Token。Desktop 单次请求上限 32 MiB，响应上限 64 MiB；更大的 CSV 或导出请通过同源 Web 或服务端工具处理。</p>
        <div className="form-actions">
          <Button variant="primary" disabled={Boolean(busy)||!token.trim()} onClick={()=>void perform("token",()=>connection.setToken(state.revision,token),true)}>验证并保存 Token</Button>
          <Button disabled={Boolean(busy)||!active.hasToken} onClick={()=>{if(window.confirm("清除当前源站的保存凭据？"))void perform("token",()=>connection.setToken(state.revision,""),true);}}>清除 Token</Button>
          <Button disabled={Boolean(busy)} onClick={()=>void test()}>{busy==="test"?"正在验证…":"测试连接"}</Button>
        </div>
      </div>
      {result?<div className="connection-result" role="status">
        <Badge tone="success">连接成功</Badge> <strong>{result.product} {result.version}</strong> <span>{result.mode}</span>
        <p>可访问 {result.workspaces.length} 个 Workspace：{result.workspaces.slice(0,8).map(item=>item.name).join("、")||"无"}{result.workspaces.length>8?" 等":""}</p>
      </div>:null}
      <div className="compact-form">
        <PanelHeader title="添加远端连接" description="填写明确可信的 HTTPS 源站，不接受 HTTP、URL 路径或内嵌凭据。添加后选择目标源站，使用独立 Token 验证并切换。"/>
        <label className="simple-field"><span>连接名称</span><input value={name} maxLength={80} disabled={Boolean(busy)} onChange={event=>setName(event.target.value)} placeholder="例如：生产环境" /></label>
        <label className="simple-field"><span>HTTPS Service 地址</span><input type="url" autoComplete="off" spellCheck={false} value={origin} maxLength={2048} disabled={Boolean(busy)} onChange={event=>setOrigin(event.target.value)} placeholder="https://wepush.example.invalid" /></label>
        <div className="form-actions"><Button disabled={Boolean(busy)||!name.trim()||!origin.trim()} onClick={()=>void perform("add",async()=>{
          const next=await connection.add(state.revision,name.trim(),origin.trim());
          if(next.profiles.some(row=>row.name===name.trim())){setName("");setOrigin("");}
          return next;
        })}>添加并信任源站</Button></div>
      </div>
      {state.profiles.some(row=>row.id!=="local"&&row.id!==active.id)?<div className="audit-list">
        <PanelHeader title="其他远端连接" description="删除前先确认不再使用该源站。会清除其系统凭据；不会修改服务器数据。"/>
        {state.profiles.filter(row=>row.id!=="local"&&row.id!==active.id).map(profile=><article key={profile.id}>
          <Badge tone="neutral">{profile.hasToken?"凭据已登记":"无凭据"}</Badge><div><strong>{profile.name}</strong><small>{profile.origin}</small></div>
          <Button variant="ghost" disabled={Boolean(busy)} onClick={()=>{if(window.confirm(`移除连接 ${profile.name}（${profile.origin}）并清除其本机系统凭据？`))void perform("remove",()=>connection.remove(state.revision,profile.id));}}>移除</Button>
        </article>)}
      </div>:null}
    </>:null}
    {error?<div className="inline-error" role="alert">{error}</div>:null}
  </section>;
}
