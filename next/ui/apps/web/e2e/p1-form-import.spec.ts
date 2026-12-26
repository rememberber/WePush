import {expect,test} from "@playwright/test";
import {deflateRawSync} from "node:zlib";
import {Buffer} from "node:buffer";

const now="2026-12-26T10:00:00Z";
const accountSchema={type:"object",required:["baseUrl"],additionalProperties:false,properties:{
  baseUrl:{type:"string",format:"uri",pattern:"^https?://"},
  auth:{oneOf:[{type:"object",properties:{type:{const:"NONE"}},required:["type"],additionalProperties:false},
    {type:"object",properties:{type:{const:"BEARER"},secret:{type:"object",required:["namespace","name","version"],properties:{namespace:{type:"string",default:"http"},name:{type:"string","x-wepush-secret":true},version:{type:"string",default:"v1"}}}},required:["type","secret"],additionalProperties:false}]},
  headers:{type:"object",additionalProperties:{type:"string"},default:{}},
  statuses:{type:"array",items:{type:"integer",minimum:100,maximum:599},uniqueItems:true,default:[200]}
}};
const messageSchema={type:"object",required:["bodyTemplate"],properties:{bodyTemplate:{type:"string","x-wepush-variable":true,"x-wepush-code-language":"json"}}};
test.beforeEach(async ({page})=>{
  await page.route("**/api/v1/**",async route=>{
    const path=new URL(route.request().url()).pathname;
    if(path.endsWith("/session")){ await route.fulfill({status:404,json:{message:"legacy service"}}); return; }
    let result:unknown={items:[],page:{hasMore:false}};
    if(path.endsWith("/system/info"))result={product:"WePush Next",version:"1.4.0",mode:"standalone",serverTime:now};
    else if(path.endsWith("/providers"))result=[{providerId:"http",displayName:"HTTP",implementationVersion:"1.0.0",capabilities:["DRY_RUN"],maximumConcurrency:16,
      links:{accountSchema:"/api/v1/schemas/account",messageSchema:"/api/v1/schemas/message",recipientSchema:"/api/v1/schemas/recipient"}}];
    else if(path.endsWith("/schemas/account"))result=accountSchema;
    else if(path.endsWith("/schemas/message"))result=messageSchema;
    else if(path.endsWith("/agents")||path.endsWith("/api-tokens"))result=[];
    else if(path.endsWith("/workspaces"))result=[{id:"ws_default",name:"QA",status:"ACTIVE",version:1,createdAt:now}];
    else if(path.endsWith("/overview"))result={activeRuns:0,totalRuns:0,succeededRuns:0,problemRuns:0,active:[],recent:[],trend:[]};
    else if(path.endsWith("/audience-imports")&&route.request().method()==="POST")result={id:"audimp_test",workspaceId:"ws_default",name:"QA",format:"CSV",itemIdColumn:"itemId",fieldMapping:{},status:"PREVIEW_READY",
      totalRows:1,acceptedRows:1,rejectedRows:0,duplicateRows:0,acceptedPreview:[{sequence:1,itemId:"001",fields:{name:"QA"},rawLine:"",accepted:true,errorCode:"",errorMessage:""}],errorPreview:[],createdAt:now,updatedAt:now,errorsUrl:""};
    await route.fulfill({json:result});
  });
});
test("recursive schema controls, branch selection and local variable previews",async({page})=>{
  await page.goto("/");
  await expect(page.getByText("Service 已连接")).toBeVisible();
  await page.getByRole("button",{name:"Providers",exact:true}).click();
  const save=page.getByRole("button",{name:"保存账号"});
  await expect(save).toBeDisabled();
  await page.locator("#schema-field-baseUrl").fill("https://example.test");
  await expect(save).toBeEnabled();
  await page.locator("#schema-field-auth").selectOption("1");
  await expect(save).toBeDisabled();
  await page.locator('[id="schema-field-auth.secret.name"]').fill("fixture-key");
  await expect(save).toBeEnabled();
  await page.locator("#schema-field-auth").selectOption("0");
  await expect(page.locator('[id="schema-field-auth.secret.name"]')).toHaveCount(0);
  await page.locator("#schema-field-headers").click();
  await page.getByRole("textbox",{name:"键名"}).fill("X-Test");
  await page.getByRole("textbox",{name:"键名"}).press("Tab");
  await page.locator('[id="schema-field-headers.X-Test"]').fill("fixture");
  await page.locator("#schema-field-statuses").click();
  await page.locator('[id="schema-field-statuses.1"]').fill("200");
  await expect(save).toBeDisabled();
  await page.locator('[id="schema-field-statuses.1"]').fill("201");
  await expect(save).toBeEnabled();
  await page.getByRole("button",{name:"消息",exact:true}).click();
  await page.locator("#schema-field-bodyTemplate").fill('{"body":"Hello {{name}}"}');
  await page.getByText("变量预览（1 项，仅本地示例）").click();
  await page.getByPlaceholder("输入示例值").fill('<测试>"');
  await expect(page.locator(".schema-variable-preview pre")).toContainText('Hello <测试>\\"');
  await expect(page.locator(".schema-variable-preview script")).toHaveCount(0);
});
function crc32(data:Buffer):number {
  let crc=0xffffffff;
  for(const byte of data){crc^=byte;for(let i=0;i<8;i++)crc=(crc>>>1)^(crc&1?0xedb88320:0);}
  return(crc^0xffffffff)>>>0;
}
function zip(entries:Record<string,string>):Buffer {
  const parts:Buffer[]=[],centers:Buffer[]=[];let offset=0;
  for(const [path,text] of Object.entries(entries)){
    const name=Buffer.from(path),data=Buffer.from(text),packed=deflateRawSync(data),crc=crc32(data);
    const local=Buffer.alloc(30);local.writeUInt32LE(0x04034b50,0);local.writeUInt16LE(20,4);local.writeUInt16LE(8,8);local.writeUInt32LE(crc,14);local.writeUInt32LE(packed.length,18);local.writeUInt32LE(data.length,22);local.writeUInt16LE(name.length,26);
    const central=Buffer.alloc(46);central.writeUInt32LE(0x02014b50,0);central.writeUInt16LE(20,4);central.writeUInt16LE(20,6);central.writeUInt16LE(8,10);central.writeUInt32LE(crc,16);central.writeUInt32LE(packed.length,20);central.writeUInt32LE(data.length,24);central.writeUInt16LE(name.length,28);central.writeUInt32LE(offset,42);
    parts.push(local,name,packed);centers.push(central,name);offset+=local.length+name.length+packed.length;
  }
  const center=Buffer.concat(centers),end=Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50,0);end.writeUInt16LE(Object.keys(entries).length,8);end.writeUInt16LE(Object.keys(entries).length,10);end.writeUInt32LE(center.length,12);end.writeUInt32LE(offset,16);
  return Buffer.concat([...parts,center,end]);
}
function workbook(formula=false):Buffer {
  const ns="http://schemas.openxmlformats.org/spreadsheetml/2006/main",rel="http://schemas.openxmlformats.org/officeDocument/2006/relationships";
  const cell=(ref:string,content:string)=>'<c r="'+ref+'" t="inlineStr"><is><t>'+content+'</t></is></c>';
  const sheet=(name:string)=>'<worksheet xmlns="'+ns+'"><sheetData><row r="1">'+cell("A1","itemId")+cell("B1","姓名")+'</row><row r="2">'+cell("A2","001")+(formula?'<c r="B2"><f>1+1</f><v>2</v></c>':cell("B2",name))+'</row></sheetData></worksheet>';
  return zip({"xl/workbook.xml":'<workbook xmlns="'+ns+'" xmlns:r="'+rel+'"><sheets><sheet name="名单一" sheetId="1" r:id="rId1"/><sheet name="名单二" sheetId="2" r:id="rId2"/></sheets></workbook>',
    "xl/_rels/workbook.xml.rels":'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="'+rel+'/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="'+rel+'/worksheet" Target="worksheets/sheet2.xml"/></Relationships>',
    "xl/worksheets/sheet1.xml":sheet("张三"),"xl/worksheets/sheet2.xml":sheet("李四")});
}
test("Excel worksheet, GB18030 CSV and pasted tabular text normalize before explicit preview",async({page})=>{
  await page.goto("/");
  await expect(page.getByText("Service 已连接")).toBeVisible();
  await page.getByRole("button",{name:"受众",exact:true}).click();
  const input=page.locator("input[type=file]"),upload=page.getByRole("button",{name:"上传并预览"});
  const capture=()=>page.waitForRequest(r=>r.url().endsWith("/audience-imports")&&r.method()==="POST");
  await input.setInputFiles({name:"formula.xlsx",mimeType:"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",buffer:workbook(true)});
  await expect(page.getByRole("alert")).toContainText("包含公式");
  await expect(upload).toBeDisabled();
  await input.setInputFiles({name:"fixture.xlsx",mimeType:"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",buffer:workbook()});
  await expect(page.getByLabel("Excel 工作表")).toBeVisible();
  await page.getByLabel("Excel 工作表").selectOption("名单二");
  await expect(page.getByText(/Excel 工作表：名单二/)).toBeVisible();
  let request=capture(); await upload.click();
  expect((await request).postDataBuffer()?.toString("utf8")).toContain("001,李四");
  await expect(page.getByRole("button",{name:"确认并生成 Snapshot"})).toBeVisible();
  await input.setInputFiles({name:"gbk.csv",mimeType:"text/csv",buffer:Buffer.from("6974656d49642cd0d5c3fb0d0a3030312cd5c5c8fd0d0a","hex")});
  await expect(page.getByText(/文件编码：GB18030/)).toBeVisible();
  request=capture();await upload.click();
  expect((await request).postDataBuffer()?.toString("utf8")).toContain("001,张三");
  await page.getByLabel("名单来源").selectOption("paste");
  await page.getByLabel("首行为表头（支持从 Excel 复制多列）").check();
  await page.getByLabel("名单内容").fill("itemId\t姓名\n001\t王五");
  await page.getByRole("button",{name:"解析名单"}).click();
  await expect(page.getByText(/粘贴名单 · UTF-8/)).toBeVisible();
  request=capture(); await upload.click();
  const posted=(await request).postDataBuffer()?.toString("utf8");
  expect(posted).toContain("001\t王五");
  expect(posted).toContain('name="delimiter"');
});
