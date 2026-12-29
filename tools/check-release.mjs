// Compare the reviewed file list to the actual Git blobs, not an untracked build tree.
import {createHash} from 'node:crypto'
import {execFileSync} from 'node:child_process'
import {fileURLToPath} from 'node:url'
import path from 'node:path'
import assert from 'node:assert/strict'
const root=fileURLToPath(new URL('../',import.meta.url))
const git=(args,input)=>execFileSync('git',args,{cwd:root,windowsHide:true,maxBuffer:128*1024*1024,input})
const fatal=new TextDecoder('utf-8',{fatal:true})
const rel='tools/source-files.json'
assert.equal(path.resolve(git(['rev-parse','--show-toplevel']).toString().trim()),path.resolve(root))
const tree=git(['write-tree']).toString().trim()
const files=git(['ls-tree','-rz',tree]).toString().split('\0').filter(Boolean).map(line=>{
  const e=line.match(/^100644 blob ([a-f0-9]{40,64})\t(.+)$/)
  assert(e,'Only ordinary source files allowed')
  return {name:e[2],oid:e[1]}
})
const list=JSON.parse(git(['show',tree+':'+rel]))
assert.deepEqual(files.map(f=>f.name).sort(),list.slice().sort(),'Review the source manifest')
const rules=[
  /-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----|\b(?:sk-[\w.-]{16,}|gh[oprsu]_[\w]{24,}|github_pat_[\w]{20,}|AKIA[A-Z0-9]{16})\b/,
  /(?:phoneKey|toolKey|api[_-]?key|access[_-]?token|secret|password|passphrase|bearer|authorization|pairing|ticket)["']?\s*[:= ]\s*["']?[A-Za-z0-9+_/-]{22,}|\bbearer\s+[A-Za-z0-9+_./=-]{22,}/i,
  /session-[0-9a-f-]{32,}|(?:private|group):\d{6,}|[A-Z]:[\\/]Users[\\/]|[A-Z]:[\\/](?:workspace|android-toolchain|DSH)/i,
  /\b[a-f0-9]{48,}\b|[A-Za-z0-9+/_=-]{160,}/i
]
// Reviewed binaries are pinned individually, including all embedded metadata.
const apk='releases/MicroLight-0.32.2.apk'
const binaries=new Map([
  ['art/house.png',['dz2YVfijVfcxNZeLeczl04y7w9Zkrj2fTlSB5SJ9VpM=',3]],
  ['assets/peer.mha',['WvDMehdOC1m4eE8wK+vFpfdGt8QhaiNRKwXYaxRzXic=',45]],
  [apk,['ME04SvmRq3VNezt1zmuywVFMi7YSlYOpePfnpgMQMQM=',50]]
])
for(const name of [...binaries.keys(),apk+'.sha256','assets/credits.txt'])assert(list.includes(name),name)
const data=git(['cat-file','--batch'],files.map(f=>f.oid+'\n').join(''))
const text=new Map()
let i=0
for(const {name,oid} of files){
  assert(!/(?:^|\/)(?:private|node_modules|\.lab|\.git|dist|build|\.env|data)(?:\/|\.|$)/i.test(name),name)
  const binary=binaries.get(name)
  assert(binary||name==='assets/credits.txt'||name===apk+'.sha256'||/^(?:LICENSE|\.gitignore|\.gitattributes)$|\.(?:js|mjs|ps1|java|md|xml|json|yml)$/.test(name),name)
  const j=data.indexOf(10,i)
  const [hash,type,len]=data.toString('ascii',i,j).split(' ')
  assert(hash===oid&&type==='blob'&&Number.isSafeInteger(+len)&&+len>0&&+len<(binary?binary[1]*1024*1024:2097152),name)
  const b=data.subarray(j+1,j+1+Number(len))
  i=j+2+Number(len)
  if(binary){
    assert.equal(createHash('sha256').update(b).digest('base64'),binary[0],name)
    continue
  }
  if(name===apk+'.sha256'){
    const digest=Buffer.from(binaries.get(apk)[0],'base64').toString('hex')
    assert.equal(fatal.decode(b),digest+'  '+path.posix.basename(apk)+'\n',name)
    continue
  }
  assert(!b.includes(0),name)
  const source=fatal.decode(b)
  text.set(name,source)
  for(const [k,line] of source.split('\n').entries()){
    if(rules.some(pattern=>pattern.test(line)))throw Error('Review sensitive data at '+name+':'+(k+1))
  }
  if(name.endsWith('.md'))for(const m of source.matchAll(/\]\(([^)#\s]+)(?:#[^)]*)?\)/g)){
    if(!/^https:\/\//.test(m[1]))assert(list.includes(path.posix.join(path.posix.dirname(name),m[1])),'Missing document link in '+name)
  }
}
assert.equal(i,data.length)
const pkg=JSON.parse(text.get('plugin/package.json'))
assert.equal(pkg.license,'PolyForm-Noncommercial-1.0.0')
assert(text.get('LICENSE').startsWith('# PolyForm Noncommercial License 1.0.0'))
assert(text.get('LICENSE').includes('Required Notice: Copyright (c) 2026 MicroLight House contributors (https://github.com/qtssbqzl/microlight-house-public)'))
assert.equal(pkg.version,JSON.parse(text.get('plugin/dsh.plugin.json')).version)
assert.equal(apk,'releases/MicroLight-'+pkg.version+'.apk')
for(const credit of ['星玄Sivan','https://www.aplaybox.com/details/model/VloE0SZVoBu3','ZipZipPipe','上善无形','CC BY-NC-SA 4.0'])
  assert(text.get('assets/credits.txt').includes(credit),credit)
const android=text.get('mobile/AndroidManifest.xml')
assert(android.includes('package="home.channel.house"'))
assert(android.includes('android:versionName="'+pkg.version.replace(/\.0$/,'')+'"'))
assert(list.includes('art/house.png')&&text.get('art/house.xml').includes('@drawable/house_art'))
assert(!/dsh-tool-(fs|pwsh)/.test(text.get('plugin/cordis.patch.yml')))
assert(!/\.credentials\.yaml/.test(text.get('plugin/media-profile.js')))
console.log('PASS '+files.length+' source files · '+pkg.version+' · '+tree)
