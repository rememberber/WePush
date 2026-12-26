import { expect, test, type Page } from "@playwright/test";
import { readFile } from "node:fs/promises";

const fingerprint = "a".repeat(64);
const sha256 = "b".repeat(64);
const source = Buffer.from("SQLite format 3\0synthetic browser fixture only");
const entries = [
  { kind: "ACCOUNT", classicId: 1, name: "Classic · 邮件 (#1)", providerId: "wepush.email.smtp", providerVersion: "0.1.0", status: "READY", reason: "账号默认停用待核对", recipientCount: 0 },
  { kind: "MESSAGE", classicId: 2, name: "Classic · 旧格式 (#2)", providerId: "wepush.email.smtp", providerVersion: "0.1.0", status: "SKIP", reason: "复杂 Velocity 需手动转换", recipientCount: 0 },
  { kind: "AUDIENCE", classicId: 3, name: "Classic · 同名名单 (#3)", providerId: "wepush.email.smtp", providerVersion: "0.1.0", status: "DUPLICATE", reason: "不覆盖现有数据", recipientCount: 0 },
];

async function mockMigration(page: Page, stale = false) {
  const writes: Array<{ path: string; query: string; body: Buffer | null; contentType: string }> = [];
  await page.route("**/api/v1/**",async route=>{
    const req=route.request(), url=new URL(req.url()), path=url.pathname;
    const ws={id:"ws_default",name:"Local workspace",role:"ADMIN",status:"ACTIVE",createdAt:"2026-08-01T00:00:00Z",version:0};
    if(path.includes("/classic-migration/")) {
      writes.push({path,query:url.search,body:req.postDataBuffer(),contentType:req.headers()["content-type"]??""});
      if(path.endsWith("/preview")) return route.fulfill({status:200,json:{sha256,fingerprint,entries,readyCount:1,skippedCount:1,duplicateCount:1}});
      return stale?route.fulfill({status:409,json:{code:"CLASSIC_PREVIEW_CHANGED",detail:"changed"}}):route.fulfill({status:200,json:{imported:1,accounts:1,messages:0,audiences:0}});
    }
    if(path==="/api/v1/system/info")return route.fulfill({json:{product:"WePush Next",version:"1.4.0",mode:"standalone",serverTime:ws.createdAt}});
    if(path==="/api/v1/session")return route.fulfill({json:{securityEnabled:false,systemAdministrator:true,principalId:"standalone-local",tokenId:null,workspaces:[ws]}});
    if(path.endsWith("/providers")||path.endsWith("/agents"))return route.fulfill({json:[]});
    if(path.endsWith("/overview"))return route.fulfill({json:{activeRuns:0,totalRuns:0,succeededRuns:0,problemRuns:0,active:[],recent:[],trend:[]}});
    return route.fulfill({json:{items:[],page:{hasMore:false}}});
  });
  return writes;
}

async function setup(page:Page) {
  await page.goto("/");
  await page.getByRole("button",{name:"Classic 迁移",exact:true}).click();
  const file=page.getByLabel("Classic 数据库副本（最多 32 MiB）");
  await file.setInputFiles({name:"WePush.db",mimeType:"application/x-sqlite3",buffer:source});
  await expect(page.getByRole("button",{name:"读取并预览"})).toBeDisabled();
  await page.getByLabel(/我已备份源文件并确认目标 Service 可信/).check();
  await page.getByRole("button",{name:"读取并预览"}).click();
  await expect(page.getByRole("heading",{name:"迁移预览"})).toBeVisible();
}

test("Classic migration previews and confirms a backed-up exact database before a single commit",async({page})=>{
  const writes=await mockMigration(page);await setup(page);
  await expect(page.getByText("可导入 1",{exact:true})).toBeVisible();
  await expect(page.getByText("需手动处理 1",{exact:true})).toBeVisible();
  await expect(page.getByText("重复 1",{exact:true})).toBeVisible();
  await page.getByLabel("筛选").selectOption("SKIP");
  await expect(page.getByText("复杂 Velocity 需手动转换")).toBeVisible();
  await expect(page.getByText("不覆盖现有数据")).toHaveCount(0);
  await expect(page.getByRole("button",{name:"确认导入 1 项"})).toBeDisabled();
  const pending=page.waitForEvent("download");
  await page.getByRole("button",{name:"下载原始数据库备份"}).click();
  const download=await pending;
  expect(download.suggestedFilename()).toContain(sha256.slice(0,12));
  expect(await readFile((await download.path())!)).toEqual(source);
  await page.getByLabel(/我已确认备份文件保存成功/).check();
  await page.getByRole("button",{name:"确认导入 1 项"}).click();
  await expect(page.getByRole("heading",{name:"迁移完成"})).toBeVisible();
  expect(writes.map(w=>w.path.split("/").at(-1))).toEqual(["preview","commit"]);
  expect(writes.every(w=>w.contentType==="application/octet-stream"&&w.body?.equals(source))).toBe(true);
  expect(writes[1].query).toContain(`fingerprint=${fingerprint}`);
  expect(writes[1].query).toContain("backupConfirmed=true");
});

test("stale migration preview is discarded after a conflict",async({page})=>{
  const writes=await mockMigration(page,true);await setup(page);
  const download=page.waitForEvent("download");await page.getByRole("button",{name:"下载原始数据库备份"}).click();await download;
  await page.getByLabel(/我已确认备份文件保存成功/).check();
  await page.getByRole("button",{name:"确认导入 1 项"}).click();
  await expect(page.getByRole("alert")).toContainText("请重新预览");
  await expect(page.getByRole("button",{name:"确认导入 1 项"})).toHaveCount(0);
  expect(writes).toHaveLength(2);
});

test("explicit source timezone invalidates old preview and is bound to preview and commit",async({page})=>{
  const writes=await mockMigration(page);await setup(page);
  await page.getByLabel(/Classic 原本地调度时区/).fill("Asia/Shanghai");
  await expect(page.getByRole("heading",{name:"迁移预览"})).toHaveCount(0);
  await page.getByRole("button",{name:"读取并预览"}).click();
  await expect(page.getByRole("heading",{name:"迁移预览"})).toBeVisible();
  const download=page.waitForEvent("download");await page.getByRole("button",{name:"下载原始数据库备份"}).click();await download;
  await page.getByLabel(/我已确认备份文件保存成功/).check();
  await page.getByRole("button",{name:"确认导入 1 项"}).click();
  await expect(page.getByRole("heading",{name:"迁移完成"})).toBeVisible();
  expect(new URLSearchParams(writes[1].query).get("scheduleTimezone")).toBe("Asia/Shanghai");
  expect(new URLSearchParams(writes[2].query).get("scheduleTimezone")).toBe("Asia/Shanghai");
});
