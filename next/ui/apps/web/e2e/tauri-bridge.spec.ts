import { expect, test } from "@playwright/test";

test("Tauri uses native origin-bound Service transport, write-only credentials, and isolated profile switching", async ({ page }) => {
  await page.addInitScript(() => {
    Object.defineProperty(navigator, "platform", { value: "MacIntel" });
    const calls: { command: string; args: unknown }[] = [];
    const callbacks = new Map<number,(message:unknown)=>void>();
    let callbackId=0;
    const state={profiles:[{id:"local",name:"本机 Service",origin:"http://127.0.0.1:18990",hasToken:true}],activeId:"local",revision:"r1",edition:"full",blocked:false};
    const now="2026-12-28T00:00:00Z";
    const workspace={id:"ws_remote",name:"Synthetic remote workspace",status:"ACTIVE",createdAt:now,version:1,role:"VIEWER"};
    Object.assign(window, {
      isTauri: true,
      tauriCalls: calls,
      __TAURI_INTERNALS__: {
        metadata: { currentWindow: { label: "main" }, currentWebview: { label: "main" } },
        transformCallback:(callback:(message:unknown)=>void)=>{const id=++callbackId;callbacks.set(id,callback);return id;},
        unregisterCallback:(id:number)=>callbacks.delete(id),
        invoke: async (name: string, payload: {
          command?: string; args?: Record<string, unknown>;
          spec?:{url:string;revision:string;headers?:Record<string,string>;method:string}; channel?:{id:number};
        }) => {
          const command = payload?.command ?? name;
          calls.push({ command, args: payload?.args ?? (command==="desktop_api_request"?payload.spec:payload) });
          switch (command) {
            case "connection.state": return structuredClone(state);
            case "connection.setToken":
              if(payload.args?.token==="bad-token")throw "Service 返回 HTTP 401，未保存凭据";
              state.profiles.find(p=>p.id===state.activeId)!.hasToken=Boolean(payload.args?.token);
              state.revision="r2";
              return structuredClone(state);
            case "connection.add":
              state.profiles.push({id:"remote-fixture",name:String(payload.args?.name),origin:String(payload.args?.origin),hasToken:false});
              return structuredClone(state);
            case "connection.activate":
              if(payload.args?.token==="bad-token")throw "Service 返回 HTTP 401，未切换连接";
              state.activeId=String(payload.args?.id);
              state.profiles.find(p=>p.id===state.activeId)!.hasToken=Boolean(payload.args?.token);
              state.revision="r3";
              return structuredClone(state);
            case "desktop_api_request": {
              const spec=payload.spec!;
              const profile=state.profiles.find(row=>row.id===state.activeId)!;
              if(spec.revision!==state.revision||new URL(spec.url).origin!==profile.origin)throw "旧 Service 连接已取消";
              if(spec.headers?.authorization||spec.headers?.Authorization)throw "No renderer authorization";
              const path=new URL(spec.url).pathname;
              let status=503;
              let body:unknown={message:"isolated offline Service"};
              if(state.activeId!=="local"){
                status=200;
                if(path.endsWith("/system/info"))body={product:"WePush Next",version:"1.8.0",mode:"standalone",serverTime:now};
                else if(path.endsWith("/session"))body={securityEnabled:true,systemAdministrator:false,principalId:"synthetic",tokenId:"token-fixture",workspaces:[workspace]};
                else if(path.endsWith("/providers")||path.endsWith("/agents"))body=[];
                else if(path.endsWith("/overview"))body={activeRuns:0,totalRuns:0,succeededRuns:0,problemRuns:0,active:[],recent:[],trend:[]};
                else body={items:[],page:{hasMore:false}};
              }
              const callback=callbacks.get(payload.channel!.id);
              callback?.({index:0,message:{kind:"start",status,statusText:status===200?"OK":"Unavailable",headers:{"content-type":"application/json"}}});
              const bytes=new TextEncoder().encode(JSON.stringify(body));
              callback?.({index:1,message:{kind:"chunk",data:btoa(String.fromCharCode(...bytes))}});
              callback?.({index:2,message:{kind:"end"}});
              callback?.({index:3,end:true});
              return undefined;
            }
            case "desktop_api_cancel": return undefined;
            case "service.status": {
              if(state.activeId!=="local")throw "remote profile cannot manage local services";
              return {
                installed:false,running:false,platform:"darwin",detail:"isolated test",
                portable:{available:true,owned:false,running:false,phase:"stopped",detail:""}
              };
            }
            case "updates.state": return {
              currentVersion: "1.8.0", status: "idle", preferences: { autoCheck: true, autoDownload: true },
              supported: true, preferencesConfigured: false,
            };
            case "lifecycle.state": return {
              preferences: { firstRunComplete: true, launchAtLogin: false, autoStartPortable: false },
              busy: false, stopped: true, ownedRunning: false, recoveryPending: false, rollbackAvailable: false,
              initialized: false, dataRoot: "/isolated", backupsRoot: "/isolated/backups", backendVersion: "1.8.0", ports: [],
            };
            case "service.startPortable": return { ok: true, message: "测试启动完成", output: "" };
            case "ai.install": return { ok: false, message: "测试安装未执行", output: "" };
            case "desktop_ready": return undefined;
            case "app.openExternal": return undefined;
            case "plugin:window|start_dragging": return undefined;
            default: throw "unsupported test command";
          }
        },
      },
    });
  });
  const requests: string[] = [];
  await page.route("http://127.0.0.1:18990/**", async (route) => {
    requests.push(route.request().url());
    await route.abort();
  });
  await page.route("https://remote.example.invalid/**",route=>route.abort());
  page.on("dialog",dialog=>void dialog.accept());
  await page.goto("/");
  await expect(page.locator(".app-shell")).toHaveAttribute("data-desktop-runtime", "tauri");
  await expect(page.locator(".sidebar-window-drag")).toBeVisible();
  const calls = () => page.evaluate(() => (window as unknown as { tauriCalls: { command: string; args?: unknown }[] }).tauriCalls);
  await expect.poll(async () => (await calls()).some(call=>call.command==="desktop_api_request")).toBe(true);
  expect(requests).toHaveLength(0);
  await expect.poll(async () => (await calls()).some((call) => call.command === "desktop_ready")).toBe(true);
  await page.locator(".sidebar-window-drag").click();
  await expect.poll(async () => (await calls()).filter((call) => call.command === "plugin:window|start_dragging").length).toBe(1);
  await page.getByRole("button", { name: "设置", exact: true }).click();
  await expect(page.getByLabel("当前连接的 API Token（只写）")).toHaveValue("");
  await expect(page.getByLabel("启动时及每 24 小时自动检查")).toBeChecked();
  await expect(page.getByLabel("后台自动下载（安装前仍需确认）")).toBeChecked();
  await expect(page.getByRole("region", { name: "自动更新设置" })).toHaveCount(0);
  await page.getByRole("link", { name: "GitHub 发行页" }).click();
  await expect.poll(async () => (await calls()).some((call) => call.command === "app.openExternal" &&
    JSON.stringify(call.args) === JSON.stringify({ url: "https://github.com/rememberber/WePush/releases" }))).toBe(true);
  await page.evaluate(() => {
    const anchor = document.createElement("a");
    anchor.href = "https://attacker.invalid/";
    anchor.target = "_blank";
    document.body.append(anchor); anchor.click(); anchor.remove();
  });
  expect((await calls()).filter((call) => call.command === "app.openExternal")).toHaveLength(1);
  await page.getByLabel("当前连接的 API Token（只写）").fill("bad-token");
  await page.getByRole("button", { name: "验证并保存 Token" }).click();
  await expect(page.getByText("Service 返回 HTTP 401，未保存凭据")).toBeVisible();
  await page.getByLabel("当前连接的 API Token（只写）").fill("mock-new-token");
  await page.getByRole("button", { name: "验证并保存 Token" }).click();
  await expect.poll(async () => (await calls()).some((call) => call.command === "connection.setToken" &&
    JSON.stringify(call.args).includes("mock-new-token"))).toBe(true);
  await expect.poll(() => page.evaluate(() => sessionStorage.getItem("wepush.apiToken"))).toBeNull();
  // Successful identity replacement remounts the application; revisit Settings.
  await page.getByRole("button", { name: "设置", exact: true }).click();
  await page.getByRole("button", { name: "启动便携式后端", exact: true }).click();
  await expect(page.getByText("测试启动完成")).toBeVisible();
  await expect.poll(async () => (await calls()).filter((call) => call.command === "plugin:window|start_dragging").length).toBe(1);

  await page.getByLabel("连接名称").fill("Synthetic remote");
  await page.getByLabel("HTTPS Service 地址").fill("https://remote.example.invalid");
  await page.getByRole("button",{name:"添加并信任源站"}).click();
  await page.getByRole("combobox",{name:"选择连接",exact:true}).selectOption("remote-fixture");
  await page.getByLabel("目标源站的 API Token（可选，只写）").fill("bad-token");
  await page.getByRole("button",{name:"验证并切换"}).click();
  await expect(page.getByText("Service 返回 HTTP 401，未切换连接")).toBeVisible();
  await expect(page.getByRole("button",{name:"启动便携式后端",exact:true})).toBeVisible();
  await page.getByLabel("目标源站的 API Token（可选，只写）").fill("remote-fixture-token");
  await page.getByRole("button",{name:"验证并切换"}).click();
  await expect(page.locator(".sidebar-status")).toContainText("remote.example.invalid");
  await expect(page.locator(".workspace-switcher")).toContainText("Synthetic remote workspace");
  await page.getByRole("button",{name:"设置",exact:true}).click();
  await expect(page.getByText("当前为远端连接",{exact:false})).toBeVisible();
  await expect(page.getByRole("button",{name:"启动便携式后端",exact:true})).toHaveCount(0);
  await page.getByRole("button",{name:"测试连接",exact:true}).click();
  await expect(page.getByText("连接成功",{exact:true})).toBeVisible();
  await expect(page.locator(".connection-result")).toContainText("WePush Next 1.8.0");
  await page.getByRole("navigation", { name: "主导航" }).getByRole("button", { name: "API 文档", exact: true }).click();
  const downloaded = page.waitForEvent("download");
  await page.getByRole("button", { name: "下载 OpenAPI YAML", exact: true }).click();
  expect((await downloaded).suggestedFilename()).toBe("openapi.yaml");
  const recorded=await calls();
  expect(recorded.some(call=>call.command==="desktop_api_request"&&JSON.stringify(call.args).includes("https://remote.example.invalid/openapi.yaml"))).toBe(true);
  expect(recorded.some(call=>call.command==="token.load"||call.command==="token.save")).toBe(false);
  expect(recorded.filter(call=>call.command==="desktop_api_request"&&JSON.stringify(call.args).includes("r3")).every(call=>JSON.stringify(call.args).includes("https://remote.example.invalid"))).toBe(true);
  expect(recorded.filter(call=>call.command==="desktop_api_request").every(call=>!JSON.stringify(call.args).includes("fixture-token")&&!JSON.stringify(call.args).includes("mock-new-token"))).toBe(true);
});
