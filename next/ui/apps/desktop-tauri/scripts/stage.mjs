// Prepare local Tauri-only renderer/resources. Never edit shared WebUI or the
// existing Electron release, and never use an installed profile as backend.
import { cp, mkdir, readdir, readFile, realpath, rm, stat, writeFile, lstat, chmod } from "node:fs/promises";
import { dirname, join, resolve, relative, sep, isAbsolute } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const repo = resolve(root, "../../../..");
const next = join(repo,"next");
const metadata = JSON.parse(await readFile(join(root,"package.json"),"utf8"));
const generated = join(root,"generated");
const web = join(generated,"web");
const resources = join(generated,"resources");
async function verifyResourceTree(path, base) {
  const info = await lstat(path);
  if (info.isSymbolicLink()) {
    const target = await realpath(path);
    const rel = relative(base, target);
    if (rel === ".." || rel.startsWith(".."+sep)||isAbsolute(rel)) throw Error("资源符号链接越界");
    // Dereference links within the official runtime only, never from user files.
    if (!(await stat(target)).isFile()) throw Error("运行时目录链接不支持");
  } else if (info.isDirectory()) {
    for (const name of await readdir(path)) await verifyResourceTree(join(path,name),base);
  } else if (!info.isFile()) throw Error("后端资源包含非普通文件");
}
await rm(generated,{recursive:true,force:true});
await mkdir(web,{recursive:true}); await mkdir(join(resources,"backend"),{recursive:true});
await cp(join(next,"ui/apps/web/dist"),web,{recursive:true});
const index=join(web,"index.html");
const html=await readFile(index,"utf8");
if (!html.includes("connect-src 'self'")) throw Error("Web CSP 未找到");
await writeFile(index,html.replace(/connect-src 'self'[^;]*;/,"connect-src 'self' ipc: http://ipc.localhost;"));
await cp(join(next,"ui/packages/ai-integration/dist"),join(resources,"ai"),{recursive:true});
for(const name of ["UNSIGNED-NOTICE.md","SECURITY.md","THIRD-PARTY-NOTICES.md"]) await cp(join(next,name),join(resources,name));
await cp(join(repo,"LICENSE.txt"),join(resources,"LICENSE.txt"));
const backend=process.env.WEPUSH_DESKTOP_BACKEND_ROOT;
if (backend) {
  const source=await realpath(backend);
  const jar=join(source,"lib","wepush-next-service.jar");
  const java=join(source,"runtime","bin",process.platform==="win32"?"java.exe":"java");
  if (!(await stat(jar)).isFile()||!(await stat(java)).isFile()||(await readFile(join(source,"portable-control-stdin.version"),"utf8")).trim()!=="1") throw Error("缺少完整 Java Runtime 或安全关停标记");
  await verifyResourceTree(join(source,"runtime"),source);
  await mkdir(join(resources,"backend","lib"));
  await cp(jar,join(resources,"backend","lib","wepush-next-service.jar"));
  await cp(join(source,"portable-control-stdin.version"),join(resources,"backend","portable-control-stdin.version"));
  await cp(join(source,"runtime"),join(resources,"backend","runtime"),{recursive:true,dereference:true,preserveTimestamps:true});
  // The Tauri macOS bundler removes extended attributes before signing.
  // Official runtime legal notices can be read-only; make only staged copies writable.
  async function writable(path) {
    const info=await stat(path);
    await chmod(path,info.mode | 0o200);
    if(info.isDirectory()) for(const name of await readdir(path)) await writable(join(path,name));
  }
  await writable(join(resources,"backend","runtime"));
} else await writeFile(join(resources,"backend","README.txt"),"Lite edition: select an extracted official backend or connect to a separately running Service.\n");
await writeFile(join(resources,"wepush-next-package.json"),JSON.stringify({product:"wepush-next-tauri",version:metadata.version,edition:backend?"full":"lite"})+"\n");
console.log("Staged Tauri renderer and "+(backend?"full portable backend":"lite shell")+" "+metadata.version);
