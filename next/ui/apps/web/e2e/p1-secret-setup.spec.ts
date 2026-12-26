import {expect,test,type Page} from "@playwright/test";
const now="2026-12-26T10:00:00Z";
async function fixture(page:Page,role:"ADMIN"|"OPERATOR"){
  let configured=false;
  const requests:string[]=[];
  await page.route("**/api/v1/**",async route=>{
    const req=route.request(),path=new URL(req.url()).pathname;
    let result:unknown={items:[],page:{hasMore:false}};
    const workspace={id:"ws_default",name:"QA",role,status:"ACTIVE",version:1,createdAt:now};
    if(path.endsWith("/system/info"))result={product:"WePush Next",version:"1.4.0",mode:"standalone",serverTime:now};
    else if(path.endsWith("/session"))result={securityEnabled:true,systemAdministrator:false,principalId:"fixture",tokenId:"test",workspaces:[workspace]};
    else if(path.endsWith("/providers"))result=[{providerId:"smtp",displayName:"SMTP",implementationVersion:"1.0.0",capabilities:["DRY_RUN"],maximumConcurrency:16,
      links:{accountSchema:"/api/v1/schemas/account",messageSchema:"/api/v1/schemas/message",recipientSchema:"/api/v1/schemas/recipient"}}];
    else if(path.endsWith("/schemas/account"))result={type:"object",properties:{host:{type:"string",default:"localhost"}},required:["host"]};
    else if(path.endsWith("/workspaces"))result=[workspace];
    else if(path.endsWith("/agents")||path.endsWith("/api-tokens"))result=[];
    else if(path.endsWith("/overview"))result={activeRuns:0,totalRuns:0,succeededRuns:0,problemRuns:0,active:[],recent:[],trend:[]};
    else if(path.includes("/secrets/")){
      if(req.method()==="PUT"){requests.push((req.postDataJSON() as {value:string}).value);configured=true;}
      if(!configured){await route.fulfill({status:404,json:{code:"SECRET_NOT_FOUND"}});return;}
      result={workspaceId:workspace.id,namespace:"smtp",name:"qa-password",secretVersion:"v1",configured,recordVersion:requests.length,createdAt:now,updatedAt:now};
    }
    await route.fulfill({json:result});
  });
  return requests;
}
test("workspace administrator saves a masked secret; existing version requires explicit confirmation",async({page})=>{
  const writes=await fixture(page,"ADMIN");
  await page.goto("/");
  await expect(page.getByText("Service 已连接")).toBeVisible();
  await page.getByRole("button",{name:"Providers",exact:true}).click();
  const panel=page.locator(".secret-setup");
  await panel.getByText("密钥准备 / Secret").click();
  await panel.getByLabel("密钥命名空间").fill("smtp");
  await panel.getByLabel("密钥名称").fill("qa-password");
  await panel.getByRole("button",{name:"查询密钥状态"}).click();
  await expect(panel.getByRole("status")).toContainText("尚未配置");
  const input=panel.getByLabel("密钥值（仅保存）"), save=panel.getByRole("button",{name:"保存密钥版本"});
  await expect(input).toHaveAttribute("type","password");
  await input.fill("fixture-secret-first");
  await save.click();
  await expect(panel.getByRole("status")).toContainText("密钥版本已配置");
  await expect(input).toHaveValue("");
  expect(writes).toEqual(["fixture-secret-first"]);
  await input.fill("fixture-secret-cancel");
  page.once("dialog",dialog=>dialog.dismiss());
  await save.click();
  await expect(panel.getByRole("status")).toContainText("已取消覆盖");
  await expect(input).toHaveValue("");
  expect(writes).toHaveLength(1);
  await input.fill("fixture-secret-overwrite");
  page.once("dialog",dialog=>dialog.accept());
  await save.click();
  await expect(panel.getByRole("status")).toContainText("密钥版本已配置");
  await expect(input).toHaveValue("");
  expect(writes).toEqual(["fixture-secret-first","fixture-secret-overwrite"]);
  expect(await page.evaluate(()=>JSON.stringify({local:{...localStorage},session:{...sessionStorage}}))).not.toContain("fixture-secret");
});
test("workspace operator cannot access the Secret management panel",async({page})=>{
  await fixture(page,"OPERATOR");
  await page.goto("/");
  await expect(page.getByText("Service 已连接")).toBeVisible();
  await page.getByRole("button",{name:"Providers",exact:true}).click();
  await expect(page.locator(".secret-setup")).toHaveCount(0);
  await expect(page.getByText(/密钥请由工作区管理员准备/)).toBeVisible();
});
