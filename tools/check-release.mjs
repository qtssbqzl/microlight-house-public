// Compare the reviewed file list to the actual Git blobs, not an untracked build tree.
import fs from 'node:fs'
import {execFileSync} from 'node:child_process'
import {fileURLToPath} from 'node:url'
import path from 'node:path'
import assert from 'node:assert/strict'
const root=fileURLToPath(new URL('../',import.meta.url))
const git=(args,input)=>execFileSync('git',args,{cwd:root,windowsHide:true,maxBuffer:32*1024*1024,input})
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
const data=git(['cat-file','--batch'],files.map(f=>f.oid+'\n').join(''))
const text=new Map()
let i=0
for(const {name,oid} of files){
  assert(!/(?:^|\/)(?:private|node_modules|\.lab|\.git|dist|build|\.env|data)(?:\/|\.|$)/i.test(name),name)
  assert(/^(?:LICENSE|\.gitignore|\.gitattributes)$|\.(?:js|mjs|ps1|java|md|xml|json|yml)$/.test(name),name)
  const j=data.indexOf(10,i)
  const [hash,type,len]=data.toString('ascii',i,j).split(' ')
  assert(hash===oid&&type==='blob'&&Number.isSafeInteger(+len)&&+len>0&&+len<2097152,name)
  const b=data.subarray(j+1,j+1+Number(len))
  i=j+2+Number(len)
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
const android=text.get('mobile/AndroidManifest.xml')
assert(android.includes('package="home.channel.house"'))
assert(android.includes('android:versionName="'+pkg.version.replace(/\.0$/,'')+'"'))
assert(!/dsh-tool-(fs|pwsh)/.test(text.get('plugin/cordis.patch.yml')))
assert(!/\.credentials\.yaml/.test(text.get('plugin/media-profile.js')))
console.log('PASS '+files.length+' source files · '+pkg.version+' · '+tree)
