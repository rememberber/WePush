/** Local conversion only: existing Service handles row validation, deduplication and immutable snapshots. */
export type AudienceEncoding = "auto" | "utf-8" | "gb18030" | "utf-16le" | "utf-16be";
export type AudienceDelimiter = "auto" | "," | ";" | "\t";
export interface PreparedAudienceSource {
  file: File; format: "CSV" | "TXT"; headers: string[]; delimiter?: string;
  description: string; sheets?: string[]; selectedSheet?: string;
}
const INPUT_LIMIT = 24 * 1024 * 1024;
const ZIP_XML_LIMIT = 24 * 1024 * 1024;
const ZIP_TOTAL_LIMIT = 48 * 1024 * 1024;
const MAX_ROWS = 100_001;
const MAX_COLUMNS = 256;
const MAX_CELLS = 500_000;
const MAX_CELL_CHARS = 32_767;
function checked(condition: unknown, message: string): asserts condition {
  if (!condition) throw new Error(message);
}
export function decodeAudienceText(bytes: Uint8Array, choice: AudienceEncoding): {text: string; encoding: string} {
  let encoding: Exclude<AudienceEncoding, "auto"> = choice === "auto" ? "utf-8" : choice;
  if (choice === "auto") {
    if (bytes[0] === 0xff && bytes[1] === 0xfe) encoding = "utf-16le";
    else if (bytes[0] === 0xfe && bytes[1] === 0xff) encoding = "utf-16be";
    else {
      // A little UTF-16 without BOM is unambiguous when ASCII header letters have alternating zero bytes.
      const sample = bytes.subarray(0,128);
      let evenZero = 0, oddZero = 0;
      for (let i=0; i<sample.length; i++) if (!sample[i]) { if (i % 2) oddZero++; else evenZero++; }
      if (sample.length >= 6 && oddZero > sample.length / 5 && !evenZero) encoding = "utf-16le";
      else if (sample.length >= 6 && evenZero > sample.length / 5 && !oddZero) encoding = "utf-16be";
      else {
        try { const text = new TextDecoder("utf-8", {fatal:true}).decode(bytes); checked(!text.includes("\0"), "文本包含无效 NUL 字符"); return {text, encoding:"UTF-8"}; }
        catch { encoding = "gb18030"; }
      }
    }
  }
  let text: string;
  try { text = new TextDecoder(encoding, {fatal:true}).decode(bytes).replace(/^\uFEFF/, ""); }
  catch { throw new Error("无法按所选编码读取文件，请手动选择正确编码。"); }
  checked(!text.includes("\0"), "文本包含无效 NUL 字符，请选择正确编码。");
  return {text, encoding:encoding.toUpperCase()};
}
export interface Header { values: string[]; end: number }
/** Parse a single RFC4180 header, including quotes, doubled quotes and embedded delimiters. */
export function readDelimitedHeader(text: string, delimiter: string): Header {
  const values: string[] = [];
  let cell = "", quoted = false, closed = false, i = 0;
  for (; i<text.length; i++) {
    const char = text[i]!;
    if (quoted) {
      if (char === '"' && text[i+1] === '"') { cell += '"'; i++; }
      else if (char === '"') { quoted = false; closed = true; }
      else cell += char;
    } else if (char === delimiter) {
      values.push(cell); cell = ""; closed = false;
    } else if (char === "\r" || char === "\n") {
      if (char === "\r" && text[i+1] === "\n") i++;
      i++; break;
    } else if (char === '"' && !cell && !closed) quoted = true;
    else { checked(!closed && char !== '"', "表头引号或分隔符格式错误"); cell += char; }
    checked(i < 1_048_576 && values.length < MAX_COLUMNS, "表头过长或列数超过 256");
  }
  checked(!quoted, "表头引号未闭合");
  values.push(cell);
  return {values, end:i};
}
export function detectDelimiter(text: string): "," | ";" | "\t" {
  const candidates = ([",","\t",";"] as const).map(delimiter => {
    try { return {delimiter, count:readDelimitedHeader(text, delimiter).values.length}; }
    catch { return {delimiter, count:0}; }
  }).sort((a,b)=>b.count-a.count);
  return candidates[0]!.delimiter;
}
function safeHeaders(values: string[]): string[] {
  const names = values.map(v => v.trim());
  checked(names.length > 0 && names.length <= MAX_COLUMNS, "受众表格需有 1 至 256 个字段");
  checked(names.every(name => name && name.length <= 256 && !/[\r\n\0]/.test(name)), "表头不能空白、超过 256 字符或包含换行");
  checked(new Set(names).size === names.length, "发现重复表头，请修改后重试");
  checked(names.every(name => !["__proto__","constructor","prototype"].includes(name)), "表头包含保留字段名，请修改后重试");
  return names;
}
export function csvField(value: string, delimiter = ","): string {
  return value.includes(delimiter) || /["\r\n]/.test(value) ? '"' + value.replaceAll('"','""') + '"' : value;
}
function normalizedFile(text: string, filename: string, format: "CSV" | "TXT"): File {
  const result = new File([text], filename, {type: format === "CSV" ? "text/csv" : "text/plain"});
  checked(result.size <= INPUT_LIMIT, "转换后文件超过 24 MiB，请分批导入。");
  return result;
}
export function prepareText(text: string, name: string, format: "CSV" | "TXT", delimiterChoice: AudienceDelimiter, description: string): PreparedAudienceSource {
  checked(text.length <= INPUT_LIMIT, "名单超过 24 MiB，请分批导入");
  checked(text.trim(), "名单为空");
  checked(!text.includes("\0"), "名单包含无效 NUL 字符");
  if (format === "TXT") return {file: normalizedFile(text, name, "TXT"), format, headers:["value"], description};
  const delimiter = delimiterChoice === "auto" ? detectDelimiter(text) : delimiterChoice;
  const header = readDelimitedHeader(text, delimiter), headers = safeHeaders(header.values);
  const body = text.slice(header.end);
  checked(body.trim(), "表格需要表头和至少一条数据");
  const normalized = headers.map(h => csvField(h,delimiter)).join(delimiter) + "\r\n" + body;
  return {file:normalizedFile(normalized, name, format), format, headers, delimiter, description};
}
interface ZipEntry {offset: number; packed: number; size: number; method: number; crc: number}
const crcTable=Uint32Array.from({length:256},(_,byte)=>{
  let crc=byte; for(let i=0;i<8;i++) crc=(crc>>>1)^(crc&1?0xedb88320:0); return crc>>>0;
});
function crc32(data: Uint8Array): number {
  let crc = 0xffffffff;
  for (const byte of data) crc = (crc >>> 8) ^ crcTable[(crc ^ byte)&255]!;
  return (crc ^ 0xffffffff) >>> 0;
}
class WorkbookZip {
  private readonly data: Uint8Array; private readonly view: DataView;
  private readonly entries = new Map<string, ZipEntry>(); private expanded = 0;
  constructor(buffer: ArrayBuffer) {
    this.data = new Uint8Array(buffer); this.view = new DataView(buffer);
    checked(buffer.byteLength <= INPUT_LIMIT && buffer.byteLength >= 22, "Excel 文件太大或不是有效的 .xlsx");
    let end = buffer.byteLength - 22;
    for (; end >= Math.max(0, buffer.byteLength - 65557); end--) {
      if (this.u32(end) === 0x06054b50 && end + 22 + this.u16(end+20) === buffer.byteLength) break;
    }
    checked(end >= Math.max(0,buffer.byteLength-65557), "Excel ZIP 目录缺失");
    const count = this.u16(end+10), size = this.u32(end+12), start = this.u32(end+16);
    checked(this.u16(end+4) === 0 && this.u16(end+6) === 0 && this.u16(end+8) === count &&
      count > 0 && count <= 4096 && start + size === end, "不支持分卷、ZIP64 或损坏的 Excel");
    let cursor = start;
    for (let i=0;i<count;i++) {
      checked(cursor + 46 <= end && this.u32(cursor) === 0x02014b50, "Excel ZIP 目录损坏");
      const flags = this.u16(cursor+8), method = this.u16(cursor+10), packed = this.u32(cursor+20), expanded = this.u32(cursor+24);
      const n = this.u16(cursor+28), extra = this.u16(cursor+30), comment = this.u16(cursor+32), offset = this.u32(cursor+42);
      checked(!((flags & 1) || this.u16(cursor+34)) && (method === 0 || method === 8), "不支持加密或未知压缩格式的 Excel");
      checked(cursor+46+n+extra+comment <= end && offset + 30 <= start, "Excel ZIP 项越界");
      const name = new TextDecoder("utf-8", {fatal:true}).decode(this.data.subarray(cursor+46,cursor+46+n));
      checked(!this.entries.has(name), "Excel 包含重复文件项");
      checked(this.u32(offset) === 0x04034b50 && this.u16(offset+8) === method, "Excel ZIP 本地头损坏");
      const len = this.u16(offset+26), local = offset+30+len+this.u16(offset+28);
      checked(local + packed <= start && new TextDecoder().decode(this.data.subarray(offset+30,offset+30+len)) === name, "Excel ZIP 数据越界");
      this.entries.set(name,{offset:local,packed,size:expanded,method,crc:this.u32(cursor+16)});
      cursor += 46+n+extra+comment;
    }
    checked(cursor===end, "Excel ZIP 文件项数不一致");
  }
  private u16(offset:number) { return this.view.getUint16(offset,true); }
  private u32(offset:number) { return this.view.getUint32(offset,true); }
  has(name:string) { return this.entries.has(name); }
  async xml(name:string): Promise<Document> {
    const entry = this.entries.get(name);
    checked(entry, "Excel 缺少 " + name);
    checked(entry.size <= ZIP_XML_LIMIT && this.expanded + entry.size <= ZIP_TOTAL_LIMIT, "Excel 解压超出安全大小上限");
    this.expanded += entry.size;
    const packed = this.data.slice(entry.offset,entry.offset+entry.packed);
    let data: Uint8Array;
    if (entry.method === 0) { checked(entry.packed === entry.size,"Excel 文件长度错误"); data = packed; }
    else {
      checked(typeof DecompressionStream !== "undefined", "当前浏览器无法解压 Excel，请另存为 CSV");
      const reader = new Blob([packed]).stream().pipeThrough(new DecompressionStream("deflate-raw")).getReader();
      const output = new Uint8Array(entry.size); let offset = 0;
      try {
        while(true) {
          const {done,value} = await reader.read(); if (done) break;
          checked(offset+value.length <= output.length,"Excel 展开长度超限");
          output.set(value,offset); offset+=value.length;
        }
      } finally { await reader.cancel().catch(()=>{}); reader.releaseLock(); }
      checked(offset===entry.size,"Excel 文件展开长度不一致"); data=output;
    }
    checked(crc32(data)===entry.crc,"Excel 文件校验失败");
    const xml = new TextDecoder("utf-8",{fatal:true}).decode(data);
    checked(!/<!DOCTYPE|<!ENTITY/i.test(xml),"Excel XML 含禁止的实体声明");
    const doc = new DOMParser().parseFromString(xml,"application/xml");
    checked(!doc.getElementsByTagName("parsererror").length,"Excel XML 解析失败");
    return doc;
  }
}
function elements(root: Document | Element, local: string): Element[] { return Array.from(root.getElementsByTagNameNS("*",local)); }
function packagePath(target:string): string {
  const path = target.startsWith("/") ? target.slice(1) : "xl/" + target;
  checked(path.startsWith("xl/") && !/[\\?#:%]/.test(path) && path.split("/").every(p=>p && p !== "." && p !== ".."),"Excel 工作表引用不安全");
  return path;
}
function xlsxText(cell:Element):string {return elements(cell,"t").map(t=>t.textContent??"").join("");}
function columnIndex(ref:string):number {
  const match = /^([A-Z]{1,3})[1-9]\d*$/.exec(ref); checked(match,"Excel 单元格坐标无效");
  let value=0; for(const letter of match[1]!) value=value*26+letter.charCodeAt(0)-64;
  checked(value<=MAX_COLUMNS,"Excel 列数超过 256，请缩减表格"); return value-1;
}
export class WorkbookSheetError extends Error {
  readonly sheets:string[]; readonly selectedSheet:string;
  constructor(message:string, sheets:string[], selectedSheet:string) { super(message); this.sheets=sheets;this.selectedSheet=selectedSheet; }
}
export async function convertWorkbook(buffer:ArrayBuffer, requestedSheet?:string):Promise<{text:string; headers:string[]; sheets:string[]; selectedSheet:string}> {
  let archive: WorkbookZip;
  try { archive = new WorkbookZip(buffer); } catch (error) { if (error instanceof RangeError) throw new Error("Excel 文件结构损坏"); throw error; }
  const book = await archive.xml("xl/workbook.xml"), relation = await archive.xml("xl/_rels/workbook.xml.rels");
  const sheetList = elements(book,"sheet").map(sheet=>({name:sheet.getAttribute("name")??"", relation:sheet.getAttributeNS("http://schemas.openxmlformats.org/officeDocument/2006/relationships","id")??sheet.getAttribute("r:id")??""}));
  checked(sheetList.length>0 && sheetList.length<=256 && sheetList.every(s=>s.name&&s.relation),"Excel 工作表目录无效或过多");
  const selected = sheetList.find(s=>s.name===requestedSheet) ?? sheetList[0]!;
  const sheets=sheetList.map(s=>s.name);
  try {
  const match = elements(relation,"Relationship").find(el=>el.getAttribute("Id")===selected.relation);
  checked(match && match.getAttribute("TargetMode")!=="External" && match.getAttribute("Type")?.endsWith("/worksheet"),"Excel 工作表引用无效");
  const shared = archive.has("xl/sharedStrings.xml") ? elements(await archive.xml("xl/sharedStrings.xml"),"si").map(xlsxText) : [];
  checked(shared.length<=MAX_CELLS && shared.every(s=>s.length<=MAX_CELL_CHARS),"Excel 共享文本或单元格过长");
  const worksheet = await archive.xml(packagePath(match.getAttribute("Target")??""));
  const data = elements(worksheet,"sheetData")[0]; checked(data,"Excel 工作表缺少数据");
  const rows: string[][] = []; let count=0, cellCount=0, expandedCells=0, textChars=0;
  for(const row of elements(data,"row")) {
    checked(++count<=MAX_ROWS,"Excel 超过 100,000 行，请分批导入");
    const cells:string[]=[]; let last=-1;
    for(const c of elements(row,"c")) {
      checked(++cellCount<=MAX_CELLS,"Excel 单元格数量超过 500,000");
      const index = c.hasAttribute("r") ? columnIndex(c.getAttribute("r")!) : last+1;
      checked(index>last && index<MAX_COLUMNS,"Excel 单元格顺序或列数无效"); last=index;
      checked(!elements(c,"f").length,"Excel 包含公式，请将公式复制为值后重新导入");
      const type=c.getAttribute("t"), raw=elements(c,"v")[0]?.textContent??"";
      let value=raw;
      if(type==="s") { const i=Number(raw); checked(/^\d+$/.test(raw)&&Number.isSafeInteger(i)&&i<shared.length,"Excel 共享文本索引无效"); value=shared[i]!; }
      else if(type==="inlineStr") value=xlsxText(c);
      else if(type==="e") throw new Error("Excel 包含错误单元格，请修复后重新导入");
      else if(type==="b") value=raw==="1" ? "TRUE" : "FALSE";
      // Keep raw textual or numeric values; Excel formatting/rounding cannot restore original IDs.
      // Repeated shared-string references must count toward the converted payload, not just ZIP XML size.
      checked(value.length<=MAX_CELL_CHARS,"Excel 单元格文本超过 32767 字符");
      textChars+=value.length; checked(textChars<=INPUT_LIMIT,"Excel 转换后超出 24 MiB，请分批导入");
      cells[index]=value;
    }
    if(cells.some(v=>v?.trim())) {
      expandedCells+=cells.length;checked(expandedCells<=MAX_CELLS,"Excel 稀疏表格太大，请缩减行列");
      rows.push(Array.from({length:cells.length},(_,i)=>cells[i]??""));
    }
  }
  checked(rows.length>=2,"Excel 工作表需要表头和至少一条数据");
  const headers=safeHeaders(rows[0]!);
  const lines=[headers.map(value=>csvField(value)).join(",")]; const encoder=new TextEncoder(); let total=encoder.encode(lines[0]!).byteLength;
  for(const row of rows.slice(1)) {
    checked(row.length<=headers.length || row.slice(headers.length).every(v=>!v),"Excel 数据包含没有表头的列");
    // Compute the escaped output length before joining to avoid a large allocation on forged shared strings.
    const fields=headers.map((_,i)=>csvField(row[i]??""));
    const bytes=fields.reduce((n,value)=>n+encoder.encode(value).byteLength,Math.max(0,fields.length-1)+2);
    total+=bytes; checked(total<=INPUT_LIMIT,"Excel 转换后超出 24 MiB，请分批导入"); lines.push(fields.join(","));
  }
  return {text:lines.join("\r\n"),headers,sheets,selectedSheet:selected.name};
  } catch (problem) {
    throw new WorkbookSheetError(problem instanceof Error?problem.message:"工作表读取失败",sheets,selected.name);
  }
}
export async function prepareAudienceFile(file:File, encoding:AudienceEncoding, delimiter:AudienceDelimiter, sheet?:string):Promise<PreparedAudienceSource> {
  checked(file.size>0&&file.size<=INPUT_LIMIT,"请选择不超过 24 MiB 的文件；较大名单请分批导入");
  const ext=file.name.split(".").at(-1)?.toLowerCase();
  if(ext==="xlsx"){
    const result=await convertWorkbook(await file.arrayBuffer(),sheet);
    return {file:normalizedFile(result.text,file.name.replace(/\.xlsx$/i,".csv"),"CSV"),format:"CSV",headers:result.headers,delimiter:",",
      sheets:result.sheets,selectedSheet:result.selectedSheet,description:"Excel 工作表："+result.selectedSheet+"；数字按存储值转换，号码/ID 请在 Excel 中预先设为文本。"};
  }
  checked(ext==="csv"||ext==="txt"||ext==="tsv","此格式不支持；旧版 .xls 请另存为 .xlsx 或 CSV");
  const decoded=decodeAudienceText(new Uint8Array(await file.arrayBuffer()),encoding);
  return prepareText(decoded.text,file.name,ext==="txt"?"TXT":"CSV",ext==="tsv"?"\t":delimiter,"文件编码："+decoded.encoding+" · 转换为 UTF-8");
}
