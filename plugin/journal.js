import fs from 'node:fs'
import path from 'node:path'
import {createHash,randomUUID} from 'node:crypto'
import {profiles} from './settings.js'

export const kinds=['memory','diary','notes']
const maxBytes=8*1024*1024
const fail=(status,message)=>{throw Object.assign(Error(message),{status})}
const valid=(s,max)=>typeof s==='string'&&s.trim()&&s.length<=max&&!s.includes('\0')
const keyOK=s=>typeof s==='string'&&/^[a-zA-Z0-9_-]{1,80}$/.test(s)
const versionOK=v=>Number.isSafeInteger(v)&&v>=0
const canonical=p=>process.platform==='win32'?p.toLowerCase():p
const day=ms=>{
  const d=new Date(ms)
  return [d.getFullYear(),String(d.getMonth()+1).padStart(2,'0'),String(d.getDate()).padStart(2,'0')].join('-')
}

// Only open our own per-session file. Never enumerate an existing personal directory.
export function loadJournal(root,owner,kind){
  try{
    if(!path.isAbsolute(root)||canonical(fs.realpathSync.native(root))!==canonical(root))throw Error()
    const file=path.join(root,'whalenest-'+owner+'-'+kind+'.json')
    const stat=fs.lstatSync(file,{throwIfNoEntry:false})
    if(!stat)return {file,rows:[]}
    if(!stat.isFile()||stat.nlink!==1||stat.size>maxBytes)throw Error()
    const data=JSON.parse(fs.readFileSync(file,'utf8'))
    if(data.format!==1||data.owner!==owner||data.kind!==kind||!Array.isArray(data.rows))throw Error()
    validateRows(data.rows)
    return {file,rows:data.rows}
  }catch{fail(409,'资料目录不可用或存档异常，已停止读写')}
}
export function validateRows(rows){
  if(!Array.isArray(rows))throw Error('资料格式错误')
  const keys=new Set()
  const usable=r=>r&&keyOK(r.key)&&versionOK(r.version)&&r.version>0&&
    valid(r.title,100)&&valid(r.text,8000)&&Number.isSafeInteger(r.created)&&Number.isSafeInteger(r.updated)
  for(const r of rows){
    if(!usable(r)||keys.has(r.key)||(r.stateVersion!==undefined&&!versionOK(r.stateVersion)))throw Error()
    if(r.version===1){
      if(r.previous!==undefined)throw Error()
    }else if(!usable(r.previous)||r.previous.key!==r.key||r.previous.version!==r.version-1||
      r.previous.created!==r.created||r.previous.previous!==undefined)throw Error()
    if(r.revisions!==undefined&&(!Array.isArray(r.revisions)||r.revisions.length>18||
      r.revisions.some((v,i)=>!usable(v)||v.key!==r.key||v.created!==r.created||v.version!==r.version-i-2||v.previous||v.revisions)))throw Error()
    keys.add(r.key)
  }
}
function persist(file,owner,kind,rows){
  const data=JSON.stringify({format:1,owner,kind,rows})
  if(Buffer.byteLength(data)>maxBytes)fail(409,'该资料库已满，未覆盖原记录')
  const tmp=file+'.'+randomUUID()
  try{
    fs.writeFileSync(tmp,data,{flag:'wx',mode:0o600,flush:true})
    fs.renameSync(tmp,file)
  }catch{
    try{fs.unlinkSync(tmp)}catch{}
    fail(503,'资料未保存，请检查目录权限和空间')
  }
}
function preview(text,query){
  const hit=query?text.toLowerCase().indexOf(query):-1
  if(hit<0||hit+query.length<=150)return text.slice(0,150)
  const width=Math.max(150,query.length)
  const start=Math.min(text.length-width,Math.max(0,hit-Math.floor((width-query.length)/2)))
  return (start?'…':'')+text.slice(start,start+width)+(start+width<text.length?'…':'')
}
export function journal(dir,id,clock=Date.now){
  const profile=profiles(dir)
  const owner=createHash('sha256').update(id).digest('hex')
  return data=>{
    const {op,kind,key,version,limit=10,offset=0,query='',date}=data
    const p=profile.read(id)
    if(op==='character_read'){
      const {name,identity,personality,evolve}=p.values
      return {name,identity,personality,evolve,version:p.version}
    }
    if(op==='character_evolve'){
      if(p.values.evolve!==true)fail(403,'性格演化未开启')
      if(!valid(data.personality,16000)||!versionOK(version)||
        Object.keys(data).some(k=>!['ticket','op','personality','version'].includes(k)))fail(400,'只允许更新性格栏')
      const personality=data.personality.trim()
      if(p.values.personality===personality)return {version:p.version,unchanged:true}
      if(p.version!==version)fail(409,'角色卡已变化，请先重新读取')
      const saved=profile.save(id,version,{...p.values,personality})
      return {version:saved.version}
    }
    if(!kinds.includes(kind))fail(400,'请选择资料类型')
    const root=p.values[kind]||dir
    const {file,rows}=loadJournal(root,owner,kind)
    if(op==='record_search'){
      if(data.archived!==undefined&&typeof data.archived!=='boolean')fail(400,'归档筛选无效')
      if(typeof query!=='string'||query.length>200||!versionOK(offset)||!Number.isInteger(limit)||limit<1||limit>30||
        date!==undefined&&(typeof date!=='string'||!/^\d{4}-\d{2}-\d{2}$/.test(date)))fail(400,'检索条件无效')
      const q=query.trim().toLowerCase()
      const matches=rows.filter(r=>((r.stateVersion??0)%2===1)===(data.archived===true)&&(!date||day(r.created)===date)&&
        (!q||r.title.toLowerCase().includes(q)||r.text.toLowerCase().includes(q)))
      return {total:matches.length,items:matches.slice(offset,offset+limit).map(r=>({
        key:r.key,title:r.title,version:r.version,created:r.created,updated:r.updated,
        date:day(r.created),preview:preview(r.text,q),stateVersion:r.stateVersion??0,archived:(r.stateVersion??0)%2===1
      }))}
    }
    if(!keyOK(key))fail(400,'记录编号无效')
    const old=rows.find(r=>r.key===key)
    // Lifecycle changes must not replace either revision of the actual writing.
    // Each transition toggles the state. Even revisions are active, odd archived.
    const stateVersion=old?.stateVersion??0,archived=stateVersion%2===1
    if(op==='record_archive'){
      if(!old)fail(404,'没有此记录')
      if(typeof data.archived!=='boolean'||!versionOK(data.stateVersion)||!versionOK(version))fail(400,'请指定归档状态和两个版本号')
      if(version!==old.version)fail(409,'正文已变化，请重新读取')
      if(data.archived===archived)return {key,archived,stateVersion,version,unchanged:true}
      if(data.stateVersion!==stateVersion||!versionOK(stateVersion+1))fail(409,'归档状态已变化，请重新读取')
      old.stateVersion=stateVersion+1
      persist(file,owner,kind,rows)
      return {key,version,stateVersion:old.stateVersion,archived:data.archived}
    }
    if(op==='record_read'){
      if(!old)fail(404,'没有此记录')
      const older=[old.previous,...(old.revisions??[])].filter(Boolean)
      const r=data.readVersion!==undefined?older.find(v=>v.version===data.readVersion):data.previous===true?old.previous:old
      if(!r)fail(404,'没有上一版')
      return {key:r.key,title:r.title,text:r.text,version:r.version,created:r.created,updated:r.updated,hasPrevious:!!r.previous,...(data.versions===true?{versions:older.map(v=>v.version)}:{}),stateVersion,archived}
    }
    if(op!=='record_write'||!valid(data.title,100)||!valid(data.text,8000)||!versionOK(version))fail(400,'标题、正文或版本无效')
    if(archived)fail(409,'已归档，恢复后才能修改')
    if((data.stateVersion??0)!==stateVersion)fail(409,'归档状态已变化，请读取并传入当前 stateVersion')
    const title=data.title.trim(),text=data.text.trim()
    if(old?.title===title&&old.text===text)return {key,version:old.version,unchanged:true}
    if(version!==(old?.version??0))fail(409,'记录版本冲突，请先重新读取')
    const now=clock()
    const row={key,title,text,version:version+1,created:old?.created??now,updated:now}
    if(stateVersion)row.stateVersion=stateVersion
    if(old){
      row.previous={...old,previous:undefined,revisions:undefined,stateVersion:undefined}
      if(old.previous)row.revisions=[old.previous,...(old.revisions??[])].slice(0,18)
    }
    persist(file,owner,kind,[row,...rows.filter(r=>r!==old)])
    return {key,version:row.version}
  }
}
