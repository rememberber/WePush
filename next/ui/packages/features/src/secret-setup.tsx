import {useEffect,useId,useRef,useState} from "react";
import {ApiError,type WePushClient} from "@wepush-next/api-client";
import {Button} from "@wepush-next/ui";
import "./secret-setup.css";

const referencePart=/^[\p{L}\p{N}][\p{L}\p{N}._-]{0,127}$/u;
function secureService(client:WePushClient):boolean{
  try{
    const url=new URL(client.baseUrl||window.location.origin,window.location.href);
    return !url.username&&!url.password&&(url.protocol==="https:"||url.protocol==="http:"&&["localhost","127.0.0.1","[::1]"].includes(url.hostname));
  }catch{return false;}
}

/** A workspace-admin-only panel; parent gates visibility and Service enforces authorization. */
export function SecretSetupPanel({client,workspaceId}:{client:WePushClient;workspaceId:string}){
  const id=useId(),[namespace,setNamespace]=useState(""),[name,setName]=useState(""),[version,setVersion]=useState("v1");
  const [busy,setBusy]=useState(false),[hasValue,setHasValue]=useState(false),[status,setStatus]=useState<{ok:boolean;message:string}>();
  const password=useRef<HTMLInputElement>(null),pending=useRef<AbortController | undefined>(undefined);
  const allowed=secureService(client);
  const referenceValid=[namespace,name,version].every(value=>referencePart.test(value));
  function clearPassword(){if(password.current)password.current.value="";setHasValue(false);}
  useEffect(()=>{
    pending.current?.abort();pending.current=undefined;
    setBusy(false);setStatus(undefined);
    setNamespace("");setName("");setVersion("v1");
    if(password.current)password.current.value="";setHasValue(false);
    return()=>{pending.current?.abort();pending.current=undefined;if(password.current)password.current.value="";};
  },[client,workspaceId]);
  function edit(setter:(value:string)=>void,value:string){
    setter(value);setStatus(undefined);clearPassword();
  }
  async function configured(signal:AbortSignal){
    try{
      return (await client.secureSecretMetadata(namespace,name,version,workspaceId,signal)).configured;
    }catch(problem){if(problem instanceof ApiError&&problem.status===404)return false;throw problem;}
  }
  async function operation(save:boolean){
    if(pending.current||!allowed||!referenceValid||save&&!password.current?.value)return;
    const controller=new AbortController();pending.current=controller;setBusy(true);setStatus(undefined);
    const signal=AbortSignal.any([controller.signal,AbortSignal.timeout(15_000)]);
    try{
      const present=await configured(signal);
      if(controller.signal.aborted)return;
      if(!save){
        setStatus({ok:true,message:present?"该密钥版本已配置。不会显示明文。":"该密钥版本尚未配置。可以创建。"});
        return;
      }
      if(present&&!window.confirm("将覆盖当前工作区的 "+namespace+"/"+name+"/"+version+"。所有引用此版本的账号可能受到影响。建议改用新的版本标识。确认覆盖？")){
        setStatus({ok:true,message:"已取消覆盖，原密钥未修改。"});return;
      }
      // Password stays in a native masked input until the explicit save action.
      // Clear it before transfer; never put it in React state, storage, error text or logs.
      const secret=password.current?.value??"";
      clearPassword();
      if(!secret)return;
      const metadata=await client.replaceSecretSecure(namespace,name,version,secret,workspaceId,signal);
      if(!controller.signal.aborted)setStatus({ok:metadata.configured,message:metadata.configured?
        "密钥版本已配置。请在账号表单中填写相同命名空间、名称和版本。":"服务未确认配置成功，请检查密钥状态。"});
    }catch(problem){
      if(!controller.signal.aborted){
        const statusCode=problem instanceof ApiError?problem.status:undefined;
        // Do not display response bodies or exception messages; they are external data.
        setStatus({ok:false,message:statusCode===401||statusCode===403?"缺少管理该工作区密钥的权限。":save?"密钥保存未获确认，请检查连接和该版本的配置状态后再决定是否重试。":"无法查询密钥状态，请检查 Service 连接与权限。"});
      }
    }finally{
      if(pending.current===controller){pending.current=undefined;setBusy(false);if(save)clearPassword();}
    }
  }
  return <details className="secret-setup" onToggle={event=>{if(!event.currentTarget.open)clearPassword();}}>
    <summary>密钥准备 / Secret</summary>
    <p>仅工作区管理员使用。账号配置保存密钥引用，不保存密码、Token 或 Webhook 原文。建议新建版本并保留旧版本，以便其他账号继续使用。</p>
    {!allowed?<div className="inline-error" role="alert">密钥管理只允许 HTTPS 或本机回环地址（localhost / 127.0.0.1 / ::1）。请先安全连接 Service。</div>:null}
    <div className="secret-reference-grid">
      <label className="simple-field" htmlFor={id+"-namespace"}><span>密钥命名空间</span><input id={id+"-namespace"} value={namespace} maxLength={128} placeholder="例如 smtp" disabled={busy||!allowed} autoComplete="off" onChange={event=>edit(setNamespace,event.currentTarget.value)}/></label>
      <label className="simple-field" htmlFor={id+"-name"}><span>密钥名称</span><input id={id+"-name"} value={name} maxLength={128} placeholder="例如 account-password" disabled={busy||!allowed} autoComplete="off" onChange={event=>edit(setName,event.currentTarget.value)}/></label>
      <label className="simple-field" htmlFor={id+"-version"}><span>密钥版本</span><input id={id+"-version"} value={version} maxLength={128} placeholder="例如 v1" disabled={busy||!allowed} autoComplete="off" onChange={event=>edit(setVersion,event.currentTarget.value)}/></label>
    </div>
    {!referenceValid&&(namespace||name)?<small>标识须以字母或数字开头，仅使用字母、数字、点、短横线或下划线。</small>:null}
    <label className="simple-field" htmlFor={id+"-value"}><span>密钥值（仅保存）</span><input id={id+"-value"} ref={password} type="password"
      maxLength={65536} autoComplete="new-password" spellCheck={false} disabled={busy||!allowed} onChange={event=>setHasValue(Boolean(event.currentTarget.value))}/></label>
    <div className="form-actions">
      <Button disabled={busy||!allowed||!referenceValid} onClick={()=>void operation(false)}>查询密钥状态</Button>
      <Button variant="primary" disabled={busy||!allowed||!referenceValid||!hasValue} onClick={()=>void operation(true)}>{busy?"处理中…":"保存密钥版本"}</Button>
    </div>
    {status?<div role="status" className={status.ok?"inline-success":"inline-error"}>{status.message}</div>:null}
  </details>;
}
