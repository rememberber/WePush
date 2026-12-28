// Turn the narrow Rust API broker into a Fetch-shaped transport. Native owns
// endpoint validation, authorization and TLS; JS neither retrieves nor forwards a key.
import { Channel, invoke } from "@tauri-apps/api/core";
import type { DesktopConnectionState } from "@wepush-next/features";

interface Start { kind: "start"; status: number; statusText: string; headers: Record<string,string> }
type Event = Start | { kind:"chunk"; data:string } | { kind:"end" };
type Invoke = <T>(name:string,args:Record<string,unknown>)=>Promise<T>;
interface ProgressChannel { onmessage: (event:Event)=>void; }

const MAX_BODY = 32*1024*1024;
function encode(bytes:Uint8Array):string {
  let output="";
  // Multiples of three keep concatenated Base64 blocks valid.
  for(let i=0;i<bytes.length;i+=48*1024) output+=btoa(String.fromCharCode(...bytes.subarray(i,i+48*1024)));
  return output;
}
function decode(value:string):Uint8Array<ArrayBuffer> {
  return Uint8Array.from(atob(value), character=>character.charCodeAt(0));
}
async function readBounded(body:ReadableStream<Uint8Array>, signal:AbortSignal):Promise<Uint8Array<ArrayBuffer>>{
  const reader=body.getReader();
  const chunks:Uint8Array[]=[];
  let length=0;
  const abort=()=>void reader.cancel().catch(()=>undefined);
  signal.addEventListener("abort",abort,{once:true});
  try{
    while(true){
      if(signal.aborted)throw abortReason(signal);
      const {value,done}=await reader.read();
      if(done)break;
      length+=value.byteLength;
      if(length>MAX_BODY){await reader.cancel();throw new Error("Service 请求体超出 32 MiB 限制");}
      chunks.push(value);
    }
    if(signal.aborted)throw abortReason(signal);
    const bytes=new Uint8Array(length);
    let offset=0;
    for(const chunk of chunks){bytes.set(chunk,offset);offset+=chunk.byteLength;}
    return bytes;
  }finally{signal.removeEventListener("abort",abort);reader.releaseLock();}
}
function errorOf(value:unknown):Error {return value instanceof Error?value:new Error(String(value));}
function abortReason(signal:AbortSignal):unknown {return signal.reason??new DOMException("Request cancelled","AbortError");}

export function createNativeTransport(state:DesktopConnectionState,invokeCommand:Invoke=invoke,
  createChannel:()=>ProgressChannel=()=>new Channel<Event>()):typeof fetch {
  const profile=state.profiles.find(row=>row.id===state.activeId);
  // This closure deliberately captures the immutable revision. A stale client
  // can never silently execute against a newly activated profile.
  return async(input,init)=>{
    if(state.blocked||!profile)throw new Error("Service 连接配置不可用，请在设置中修复。");
    const request=new Request(input,init);
    const signal=request.signal;
    if(signal.aborted)throw abortReason(signal);
    const url=new URL(request.url);
    if(url.origin!==profile.origin||url.username||url.password||url.hash)throw new Error("禁止跨 Service 源站请求");
    const headers:Record<string,string>={};
    request.headers.forEach((value,key)=>{ if(key.toLowerCase()!=="authorization")headers[key]=value; });
    let body:string|undefined;
    if(request.body!==null){
      body=encode(await readBounded(request.body,signal));
    }
    if(signal.aborted)throw abortReason(signal);
    const requestId=crypto.randomUUID();
    const channel=createChannel();
    return new Promise<Response>((resolve,reject)=>{
      let controller:ReadableStreamDefaultController<Uint8Array<ArrayBuffer>>|undefined;
      let started=false,done=false;
      const cleanup=()=>signal.removeEventListener("abort",abort);
      const fail=(cause:unknown)=>{
        if(done)return;
        done=true;cleanup();
        if(started)controller?.error(cause);else reject(cause);
      };
      const abort=()=>{
        if(done)return;
        void invokeCommand("desktop_api_cancel",{requestId}).catch(()=>undefined);
        fail(abortReason(signal));
      };
      channel.onmessage=(event)=>{
        if(done)return;
        try{
          if(event.kind==="start"){
            if(started)throw new Error("重复 Service 响应");
            const noBody=[204,205,304].includes(event.status);
            const stream=noBody?null:new ReadableStream<Uint8Array<ArrayBuffer>>({
              start(value){controller=value;},
              cancel(){if(!done){done=true;cleanup();void invokeCommand("desktop_api_cancel",{requestId}).catch(()=>undefined);}}
            });
            const response=new Response(stream,{status:event.status,statusText:event.statusText,headers:event.headers});
            started=true;resolve(response);
          }else if(event.kind==="chunk"){
            if(!started)throw new Error("无效 Service 响应顺序");
            controller?.enqueue(decode(event.data));
          }else if(event.kind==="end"){
            if(!started)throw new Error("缺少 Service 响应");
            done=true;cleanup();controller?.close();
          }
        }catch(cause){
          void invokeCommand("desktop_api_cancel",{requestId}).catch(()=>undefined);
          fail(cause);
        }
      };
      signal.addEventListener("abort",abort,{once:true});
      // Register native request before checking a racing AbortSignal. Native also
      // remembers early cancel IDs so reordered IPC cannot send cancelled drafts.
      void invokeCommand("desktop_api_request",{spec:{revision:state.revision,requestId,url:request.url,method:request.method,headers,body},channel})
        .catch((cause)=>fail(errorOf(cause)));
      if(signal.aborted)abort();
    });
  };
}

export async function probeConnection(state:DesktopConnectionState,transport=createNativeTransport(state)){
  const active=state.profiles.find(row=>row.id===state.activeId);
  if(!active||state.blocked)throw new Error("Service 连接配置不可用");
  const signal=AbortSignal.timeout(12_000);
  const read=async(path:string)=>{
    const response=await transport(active.origin+path,{headers:{Accept:"application/json"},signal});
    if(!response.ok)throw Object.assign(new Error(`Service 返回 HTTP ${response.status}，请检查地址与 Token。`),{status:response.status});
    return response.json();
  };
  const info=await read("/api/v1/system/info");
  if(!info||info.product!=="WePush Next"||typeof info.version!=="string"||!info.version.startsWith("1.")||typeof info.mode!=="string")throw new Error("目标不是兼容的 WePush Next Service");
  let workspaces:unknown;
  try { workspaces=(await read("/api/v1/session")).workspaces; }
  catch(cause){if((cause as {status?:number})?.status!==404)throw cause;workspaces=await read("/api/v1/workspaces");}
  if(!Array.isArray(workspaces)||workspaces.some(row=>!row||typeof row.id!=="string"||typeof row.name!=="string"))throw new Error("Service Workspace 响应不兼容");
  return {product:info.product,version:info.version,mode:info.mode,workspaces:workspaces.map(row=>({id:row.id as string,name:row.name as string}))};
}
