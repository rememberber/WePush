// Independently verify persisted signed manifest and exact OTA bytes.
import {createPublicKey, createHash, verify} from 'node:crypto';
import {createReadStream} from 'node:fs';
import {readFile,lstat} from 'node:fs/promises';
import {join} from 'node:path';
const [directory,tag,commit]=process.argv.slice(2);
const keyId='wepush-next-official-2026',publicKey='MCowBQYDK2VwAyEAhA5tGnKYYhv1THgZ5P7MnFXbr3z0B1Q0dpwtTPOCyhA=';
if(!directory||!/^v[0-9]+\.[0-9]+\.[0-9]+$/.test(tag||'')||!/^[0-9a-f]{40}$/.test(commit||''))throw Error('Invalid Classic release identity');
const body=await readFile(join(directory,'classic-update-manifest.txt')),sig=await readFile(join(directory,'classic-update-manifest.txt.sig'));
const pub=createPublicKey({key:Buffer.from(publicKey,'base64'),format:'der',type:'spki'});
if(sig.length!==64||!verify(null,Buffer.concat([Buffer.from('wepush-classic-update-v1\n','ascii'),body]),pub,sig))throw Error('Classic signature verification failed');
const lines=['repository=rememberber/WePush',`tag=${tag}`,`commit=${commit}`,`keyId=${keyId}`];
for(const platform of ['mac-apple-silicon','mac-intel','windows-x64','linux-x64']){
  const name=`WePush-${tag.slice(1)}-classic-update-${platform}.zip`,path=join(directory,name),info=await lstat(path);
  if(!info.isFile()||info.size<1||info.size>1024**3)throw Error('Missing/oversize Classic OTA asset '+name);
  const hash=createHash('sha256');for await(const chunk of createReadStream(path))hash.update(chunk);
  lines.push(`${platform}\t${name}\t${info.size}\t${hash.digest('hex')}`);
}
if(!body.equals(Buffer.from(lines.join('\n')+'\n','ascii')))throw Error('Classic wrong identity or OTA digest mismatch');
console.log('Pinned Classic signature, commit and four OTA digests verified');
