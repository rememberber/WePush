import { describe,expect,it,vi } from "vitest";
import { createNativeTransport, probeConnection } from "./native-transport";
import type { DesktopConnectionState } from "@wepush-next/features";

const state:DesktopConnectionState={profiles:[{id:"remote-fixture",name:"Fixture",origin:"https://fixture.invalid",hasToken:true}],activeId:"remote-fixture",revision:"r1",edition:"lite",blocked:false};
const start={kind:"start" as const,status:200,statusText:"OK",headers:{"content-type":"application/json"}};
function channelFixture(){ return { onmessage:(_event:never)=>{} }; }

describe("native Service transport",()=>{
  it("serializes only current origin, safe body and revision; never passes Authorization",async()=>{
    const channel=channelFixture();
    const invoke=vi.fn(async(_name:string,args:Record<string,unknown>)=>{
      (args.channel as {onmessage(event:unknown):void}).onmessage(start);
      (args.channel as {onmessage(event:unknown):void}).onmessage({kind:"chunk",data:btoa('{"ok":true}')});
      (args.channel as {onmessage(event:unknown):void}).onmessage({kind:"end"});
    });
    const transport=createNativeTransport(state,invoke as never,()=>channel as never);
    const response=await transport("https://fixture.invalid/api/v1/demo",{method:"POST",headers:{Authorization:"Bearer should-not-cross-ipc","Content-Type":"application/json"},body:'{"sample":1}'});
    expect(await response.json()).toEqual({ok:true});
    const payload=invoke.mock.calls[0]![1].spec as Record<string,unknown>;
    expect(payload.revision).toBe("r1");expect(payload.url).toBe("https://fixture.invalid/api/v1/demo");
    expect(payload.headers).toEqual({"content-type":"application/json"});expect(atob(payload.body as string)).toBe('{"sample":1}');
    await expect(transport("https://wrong.invalid/api/v1/demo")).rejects.toThrow("禁止跨");
    expect(invoke).toHaveBeenCalledTimes(1);
  });

  it("abort after response headers cancels broker and errors the stream",async()=>{
    const channel=channelFixture();
    const invoke=vi.fn((_name:string,args:Record<string,unknown>)=>{
      if(_name==="desktop_api_request")(args.channel as {onmessage(event:unknown):void}).onmessage(start);
      return Promise.resolve();
    });
    const transport=createNativeTransport(state,invoke as never,()=>channel as never);
    const controller=new AbortController();
    const response=await transport(state.profiles[0]!.origin+"/api/v1/events",{signal:controller.signal});
    const pending=response.text(); controller.abort();
    await expect(pending).rejects.toThrow();
    expect(invoke.mock.calls.some(([name])=>name==="desktop_api_cancel")).toBe(true);
  });

  it("probe reads only synthetic system info and workspace data",async()=>{
    const mock=vi.fn().mockResolvedValueOnce(new Response(JSON.stringify({product:"WePush Next",version:"1.8.0",mode:"standalone"})))
      .mockResolvedValueOnce(new Response(JSON.stringify({workspaces:[{id:"ws_demo",name:"Synthetic Workspace"}]})));
    expect(await probeConnection(state,mock)).toEqual({product:"WePush Next",version:"1.8.0",mode:"standalone",workspaces:[{id:"ws_demo",name:"Synthetic Workspace"}]});
    expect(mock.mock.calls.map(call=>call[0])).toEqual(["https://fixture.invalid/api/v1/system/info","https://fixture.invalid/api/v1/session"]);
  });
});
