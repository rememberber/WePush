import {useEffect,useRef,useState} from "react";
import {Button} from "@wepush-next/ui";
import {prepareAudienceFile,prepareText,WorkbookSheetError} from "./audience-input";
import "./import-tools.css";
import type {AudienceDelimiter,AudienceEncoding,PreparedAudienceSource} from "./audience-input";
export type {PreparedAudienceSource} from "./audience-input";

/** Downloads never occur here; only an explicit caller preview uploads the selected normalized file. */
export function AudienceImportSource({onPrepared,disabled=false}:{onPrepared:(source?:PreparedAudienceSource)=>void;disabled?:boolean}) {
  const [mode,setMode]=useState<"file"|"paste">("file"),[file,setFile]=useState<File>();
  const [encoding,setEncoding]=useState<AudienceEncoding>("auto"),[delimiter,setDelimiter]=useState<AudienceDelimiter>("auto");
  const [sheet,setSheet]=useState<string>(),[source,setSource]=useState<PreparedAudienceSource>();
  const [sheetOptions,setSheetOptions]=useState<string[]>([]),[visibleSheet,setVisibleSheet]=useState<string>();
  const [paste,setPaste]=useState(""),[table,setTable]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState<string>();
  const callback=useRef(onPrepared); callback.current=onPrepared;
  useEffect(()=>{
    if(mode!=="file"||!file)return;
    let active=true;
    setBusy(true);setError(undefined);setSource(undefined);callback.current(undefined);
    void prepareAudienceFile(file,encoding,delimiter,sheet).then(value=>{
      if(!active)return;setSource(value);setSheetOptions(value.sheets??[]);setVisibleSheet(value.selectedSheet);callback.current(value);
    }).catch(problem=>{
      if(!active)return;setError(problem instanceof Error?problem.message:"无法读取名单");
      if(problem instanceof WorkbookSheetError){setSheetOptions(problem.sheets);setVisibleSheet(problem.selectedSheet);}
    })
      .finally(()=>{if(active)setBusy(false);});
    return()=>{active=false;};
  },[file,mode,encoding,delimiter,sheet]);
  function invalidate(){setSource(undefined);setError(undefined);callback.current(undefined);setBusy(false);}
  function parsePaste(){
    setError(undefined);
    try{
      const value=prepareText(paste,table?"pasted.csv":"pasted.txt",table?"CSV":"TXT",delimiter,"粘贴名单 · UTF-8");
      setSource(value);callback.current(value);
    }catch(problem){invalidate();setError(problem instanceof Error?problem.message:"无法解析名单");}
  }
  const excel=file?.name.toLowerCase().endsWith(".xlsx");
  return <div className="audience-input-source">
    <label className="simple-field"><span>名单来源</span><select value={mode} disabled={disabled} onChange={event=>{
      invalidate();setFile(undefined);setSheet(undefined);setSheetOptions([]);setVisibleSheet(undefined);setPaste("");setMode(event.currentTarget.value==="paste"?"paste":"file");
    }}><option value="file">上传本地文件</option><option value="paste">粘贴名单 / 表格</option></select></label>
    {mode==="file"?<>
      <label className="simple-field"><span>CSV / TXT / Excel 文件</span><input type="file" accept=".csv,.txt,.tsv,.xlsx,text/csv,text/plain,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        disabled={disabled} onChange={event=>{invalidate();setSheet(undefined);setSheetOptions([]);setVisibleSheet(undefined);setFile(event.currentTarget.files?.[0]);}} /></label>
      {!excel&&<label className="simple-field"><span>文件编码</span><select value={encoding} disabled={disabled} onChange={event=>{invalidate();setEncoding(event.currentTarget.value as AudienceEncoding);}}>
        <option value="auto">自动识别（UTF-8 / GB18030 / UTF-16）</option><option value="utf-8">UTF-8（含 BOM）</option><option value="gb18030">GB18030（兼容 GBK / GB2312）</option><option value="utf-16le">UTF-16 LE</option><option value="utf-16be">UTF-16 BE</option>
      </select></label>}
      {excel&&sheetOptions.length>1?<label className="simple-field"><span>Excel 工作表</span><select value={visibleSheet??""} disabled={disabled||busy} onChange={event=>{invalidate();setVisibleSheet(event.currentTarget.value);setSheet(event.currentTarget.value);}}>
        {sheetOptions.map(name=><option key={name}>{name}</option>)}
      </select></label>:null}
      <small>支持 .xlsx（不执行公式）、.csv、.tsv、.txt；每份文件 ≤ 24 MiB。旧版 .xls 请另存为 .xlsx 或 CSV。</small>
    </>:<>
      <label className="simple-field"><span>名单内容</span><textarea rows={5} placeholder={table?"itemId,name\n001,示例":"每行一个手机号、邮箱或其他受众 ID"} value={paste} disabled={disabled}
        onChange={event=>{invalidate();setPaste(event.currentTarget.value);}} /></label>
      <label><input type="checkbox" disabled={disabled} checked={table} onChange={event=>{invalidate();setTable(event.currentTarget.checked);}} /> 首行为表头（支持从 Excel 复制多列）</label>
      <Button disabled={disabled||!paste.trim()} onClick={parsePaste}>解析名单</Button>
    </>}
    {((mode==="file"&&!excel&&!file?.name.toLowerCase().endsWith(".txt"))||(mode==="paste"&&table))&&
      <label className="simple-field"><span>字段分隔符</span><select disabled={disabled} value={delimiter} onChange={event=>{invalidate();setDelimiter(event.currentTarget.value as AudienceDelimiter);}}>
        <option value="auto">自动识别</option><option value=",">逗号</option><option value=";">分号</option><option value={"\t"}>Tab 制表符</option>
      </select></label>}
    {busy&&<div role="status">正在本地读取文件…</div>}
    {error&&<div className="inline-error" role="alert">{error}</div>}
    {source&&<div className="inline-success" role="status">{source.description} · {source.headers.length} 个字段已识别，下一步可上传并预览。</div>}
  </div>;
}
