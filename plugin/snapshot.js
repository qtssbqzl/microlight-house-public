import {ledgerForBackup} from './ledger.js'
import {acquire,originOf} from './ownership.js'
import fs from 'node:fs'
import path from 'node:path'
import {randomUUID,createHash} from 'node:crypto'
import {isDeepStrictEqual} from 'node:util'
import {defaults,validate} from './settings.js'
import {kinds,loadJournal,validateRows} from './journal.js'
import {validateWake} from './wake.js'
import {historyIndex,blockSize,readBlock,writeBlock,blockKey} from './history.js'
import {sniff} from './media.js'
import {validateLife} from './life.js'
import {tagsOf,validateFavorites,stickerHints} from './collections.js'

const MB=1024*1024
const hash=v=>createHash('sha256').update(v).digest('hex')
const isHash=s=>typeof s==='string'&&/^[a-f0-9]{64}$/.test(s)
const int=v=>Number.isSafeInteger(v)&&v>=0
const str=(s,max)=>typeof s==='string'&&s.length>0&&s.length<=max&&!s.includes('\0')
function check(condition,message='备份格式或内容校验失败'){
  if(!condition)throw Error(message)
}
const pick=(source,fields)=>Object.fromEntries(fields.filter(k=>Object.hasOwn(source,k)).map(k=>[k,source[k]]))
const serialize=obj=>Buffer.from(JSON.stringify(obj))
const write=(file,data)=>fs.writeFileSync(file,Buffer.isBuffer(data)?data:serialize(data),{flag:'wx',mode:0o600,flush:true})
function read(file,max,optional=false){
  const st=fs.lstatSync(file,{throwIfNoEntry:false})
  if(optional&&!st)return
  check(st?.isFile()&&st.nlink===1&&st.size<=max,'文件缺失、超限或为链接')
  return fs.readFileSync(file)
}
function json(file,max,otherwise){
  const bytes=read(file,max,otherwise!==undefined)
  return bytes?JSON.parse(bytes):otherwise
}
function directory(root){
  const abs=path.resolve(root)
  check(fs.statSync(abs).isDirectory()&&path.relative(abs,fs.realpathSync.native(abs))==='','目录不可用或含链接')
  return abs
}
function fresh(parent,prefix,source,fill){
  const root=directory(parent)
  const relative=path.relative(source,root)
  check(relative!==''&&(relative==='..'||relative.startsWith('..'+path.sep)||path.isAbsolute(relative)),
    '输出位置须在原资料目录或备份之外')
  const tmp=fs.mkdtempSync(path.join(root,'.wn-partial-'))
  const result=path.join(root,prefix+randomUUID())
  try{
    const stats=fill(tmp)
    check(!fs.existsSync(result))
    fs.renameSync(tmp,result)
    return {dir:result,...stats}
  }catch(err){
    // This directory was just allocated here; never remove a caller-supplied path.
    if(path.dirname(tmp)===root&&path.basename(tmp).startsWith('.wn-partial-'))fs.rmSync(tmp,{recursive:true,force:true})
    throw err
  }
}

const blank={memory:'',diary:'',notes:''}
function profileData(p){
  check(int(p.version)&&int(p.updated??0)&&p.values)
  const clean=v=>validate({...v,...blank})
  return {version:p.version,updated:p.updated??0,values:clean(p.values),previous:p.previous?clean(p.previous):null}
}
function records(rows,kind){
  validateRows(rows)
  const clean=r=>pick(r,['key','version','title','text','created','updated','stateVersion'])
  const result=rows.map(r=>r.previous?{...clean(r),previous:clean(r.previous),...(r.revisions?{revisions:r.revisions.map(clean)}:{})}:clean(r))
  check(serialize({format:1,owner:'0'.repeat(64),kind,rows:result}).length<=8*MB)
  return result
}
function wakeData(s){
  if(s===null)return null
  validateWake(s)
  return {...pick(s,['format','since','last','day','used','sleepUntil','armedAt','thoughts']),armed:false,outcome:'waiting',turn:null}
}
function attachment(m){
  check(isHash(m.id)&&int(m.size)&&m.size>0&&m.size<=12*MB&&int(m.created))
  check(['voice','image','sticker'].includes(m.kind)&&str(m.mime,40))
  check(m.mime.startsWith(m.kind==='voice'?'audio/':'image/'))
  return pick(m,['id','size','kind','mime','created'])
}
function chatData(chat,stickers,retired){
  check(int(chat.seq)&&Array.isArray(chat.events)&&chat.events.length<=500)
  check(Array.isArray(stickers)&&stickers.length<=100&&new Set(stickers.map(m=>m.id)).size===stickers.length)
  check(Array.isArray(retired)&&retired.every(isHash))
  const who=k=>k==='user'||k==='agent'
  const events=chat.events.map((e,i)=>{
    check(e.seq===chat.seq-chat.events.length+i+1&&int(e.time)&&who(e.kind)&&str(e.requestId,100))
    check(e.text===undefined||str(e.text,8000))
    check(e.action===undefined||str(e.action,80))
    check(e.proactive===undefined||e.proactive===true&&e.kind==='agent')
    if(e.count!==undefined||e.index!==undefined)check(int(e.count)&&e.count<=6&&int(e.index)&&e.index<e.count)
    const out=pick(e,['seq','kind','time','text','action','proactive','count','index'])
    out.requestId=/^archive:[a-f0-9]{64}$/.test(e.requestId)?e.requestId:'archive:'+hash(e.requestId)
    if(e.attachment)out.attachment=attachment(e.attachment)
    if(e.images){
      check(Array.isArray(e.images)&&e.images.length>=2&&e.images.length<=9&&e.images[0]?.id===out.attachment?.id)
      out.images=e.images.map(attachment)
    }
    if(e.quoted){
      const q=e.quoted
      check(int(q.seq)&&q.seq>0&&q.seq<e.seq&&who(q.kind))
      check((q.text===undefined||str(q.text,240))&&(q.action===undefined||str(q.action,80)))
      out.quoted=pick(q,['seq','kind','text','action'])
    }
    check(out.attachment||out.text||out.action)
    return out
  })
  const shelf=stickers.map(m=>{
    check(str(m.label,36)&&m.kind!=='voice')
    return {...attachment(m),label:m.label,...(m.tags?{tags:tagsOf(m.tags)}:{}),...stickerHints(m.hints)}
  })
  return {seq:chat.seq,...pick(chat,['agentRead']),events,stickers:shelf,retired:[...new Set(retired)].sort()}
}
function files(chat,all=new Map()){
  for(const item of [...chat.events.flatMap(e=>e.images||[e.attachment]).filter(Boolean),...(chat.life?.items||[]).map(e=>e.image).filter(Boolean),...chat.stickers]){
    const meta=attachment(item)
    if(all.has(meta.id))check(isDeepStrictEqual(all.get(meta.id),meta))
    all.set(meta.id,meta)
  }
  check(all.size<=10000)
  return all
}
function mediaBytes(root,m){
  const data=read(path.join(root,m.id),12*MB)
  check(data.length===m.size&&sniff(data)===m.mime&&createHash('sha256').update(m.kind).update(data).digest('hex')===m.id,'媒体附件校验失败')
  return data
}
function history(chat,from,to,all,strict=false){
  const {missing,blocks}=historyIndex(chat)
  if(!blocks.length)return
  const normalized=blocks.map((key,i)=>{
    const last=missing+(i+1)*blockSize
    const batch=readBlock(from,key,last-blockSize)
    const page=chatData({seq:last,events:batch},[],[])
    files(page,all)
    const result=typeof to==='function'?to(serialize(page.events)):to?writeBlock(to,page.events):blockKey(page.events)
    if(strict)check(result===key,'历史分段格式异常')
    return result
  })
  return {missing,blocks:normalized}
}
function summarize(data,all){
  const {chat,books}=data
  const earlierUnavailable=historyIndex(chat).missing
  return {records:Object.fromEntries(kinds.map(k=>[k,books[k].length])),messages:chat.seq-earlierUnavailable,earlierUnavailable,
    media:all.size,stickers:chat.stickers.length,profileVersion:data.profile.version}
}

function sourceData(root,output){
  const {id,revision}=json(path.join(root,'binding.json'),4096)
  check(str(id,256)&&int(revision)&&revision>0,'请指定已绑定的独立资料副本')
  const owner=hash(id)
  const origin=originOf(root,owner)
  const profDir=path.join(root,'profiles')
  if(fs.existsSync(profDir))directory(profDir)
  const profile=json(path.join(profDir,owner+'.json'),MB,{version:0,values:defaults})
  const books={}
  for(const k of kinds)books[k]=records(loadJournal(profile.values[k]||root,owner,k).rows,k)
  const wakeFile=path.join(root,'wake-'+owner+'.json')
  check(!fs.existsSync(wakeFile+'.lock'),'唤醒存档仍被占用')
  const wake=wakeData(json(wakeFile,32768,null))
  const channel=path.join(root,'channel-'+hash(JSON.stringify([id,revision]))+'.json')
  const ledger=ledgerForBackup(channel,json(channel,64*MB,{events:[],seq:0,requests:{}}))
  const media=channel+'.media'
  if(fs.existsSync(media))directory(media)
  const shelf=json(media+'.stickers',MB,[])
  check(Array.isArray(shelf)&&shelf.length<=100)
  const stickers=shelf.map(({id,label,tags,hints})=>{
    check(isHash(id))
    const m=json(path.join(media,id+'.json'),4096)
    check(m.id===id)
    return {...m,label,tags,hints}
  })
  const retired=[...(ledger.retired??[]),...Object.keys(ledger.requests),...Object.keys(ledger.proactive??{})]
  const chat=chatData(ledger,stickers,retired)
  const life=json(channel+'.life',4*MB,null)
  if(life)chat.life=validateLife(life)
  const favorites=json(channel+'.favorites',4*MB,[])
  if(validateFavorites(favorites,chat.seq).length)chat.favorites=favorites
  const all=files(chat)
  const archive=history(ledger,channel+'.history',typeof output==='function'?output:output&&path.join(output,'history'),all)
  if(archive)chat.archive=archive
  return {data:{format:archive?'whalenest-2':'whalenest-1',owner,...(origin===owner?{}:{origin}),revision,profile:profileData(profile),books,wake,chat},media,all}
}

// Run from a background worker. Blocks and attachments are immutable, and we
// publish the new root only if a second read observes the same committed state.
export function capture(source,id,revision,put){
  const root=directory(source)
  const {data,all,media}=sourceData(root,put)
  check(data.owner===hash(id)&&data.revision===revision,'会话绑定已改变')
  const raw=serialize(data)
  check(raw.length<=64*MB,'数据超过导出上限')
  const attachments=[]
  for(const item of all.values())attachments.push([item.id,put(mediaBytes(media,item))])
  check(isDeepStrictEqual(data,sourceData(root).data),'资料正在更新，请稍后重试')
  return {root:put(raw),attachments,blocks:data.chat.archive?.blocks??[],...summarize(data,all)}
}

// Archive names and all destination paths are derived here, never taken from the manifest.
function checked(folder){
  const root=directory(folder)
  const entries=fs.readdirSync(root).sort()
  const info=json(path.join(root,'manifest.json'),4096)
  check(isDeepStrictEqual(Object.keys(info).sort(),['created','format','sha256']),'清单字段无效')
  const raw=read(path.join(root,'data.json'),64*MB)
  check(info.format===1&&int(info.created)&&info.sha256===hash(raw),'备份摘要不匹配')
  const d=JSON.parse(raw)
  const segmented=d.format==='whalenest-2'
  check((segmented||d.format==='whalenest-1')&&isHash(d.owner)&&int(d.revision)&&d.revision>0)
  const expected=segmented?['data.json','history','manifest.json','media']:['data.json','manifest.json','media']
  check(isDeepStrictEqual(entries,expected),'备份目录出现额外文件或缺少文件')
  const data={format:d.format,owner:d.owner,revision:d.revision,profile:profileData(d.profile),
    books:Object.fromEntries(kinds.map(k=>[k,records(d.books[k],k)])),wake:wakeData(d.wake),
    chat:chatData(d.chat,d.chat.stickers,d.chat.retired)}
  if(d.chat.life!==undefined)data.chat.life=validateLife(d.chat.life)
  if(d.chat.favorites!==undefined)data.chat.favorites=validateFavorites(d.chat.favorites,data.chat.seq)
  if(d.origin!==undefined){
    check(isHash(d.origin),'迁移来源标识无效')
    data.origin=d.origin
  }
  const all=files(data.chat)
  if(segmented){
    const dir=directory(path.join(root,'history'))
    const archive=history(d.chat,dir,null,all,true)
    check(archive&&isDeepStrictEqual(fs.readdirSync(dir).sort(),archive.blocks.map(k=>k+'.json').sort()),'历史分段数量或名称异常')
    data.chat.archive=archive
  }else historyIndex(data.chat)
  check(isDeepStrictEqual(d,data),'备份包含意外字段或无效路径')
  const media=directory(path.join(root,'media'))
  const listed=fs.readdirSync(media)
  check(listed.length===all.size&&listed.every(name=>all.has(name)))
  for(const m of all.values())mediaBytes(media,m)
  return {data,media,info,all}
}
export function verify(folder){
  const {data,info,all}=checked(folder)
  return {...summarize(data,all),...info}
}
export function backup(source,parent,lockRoot){
  const root=directory(source)
  const {release}=acquire(root,undefined,lockRoot)
  try{return exportBackup(root,parent)}finally{release()}
}
function exportBackup(root,parent){
  return fresh(parent,'wn-backup-',root,tmp=>{
    const {data,media,all}=sourceData(root,tmp)
    const raw=serialize(data)
    check(raw.length<=64*MB,'备份数据超限')
    const out=path.join(tmp,'media')
    fs.mkdirSync(out,{mode:0o700})
    for(const m of all.values())write(path.join(out,m.id),mediaBytes(media,m))
    write(path.join(tmp,'data.json'),raw)
    write(path.join(tmp,'manifest.json'),{format:1,created:Date.now(),sha256:hash(raw)})
    check(isDeepStrictEqual(data,sourceData(root).data),'导出期间资料有改动，请停止写入后再试')
    return verify(tmp)
  })
}

export function restore(folder,parent,id){
  check(str(id,256)&&id===id.trim(),'需要新的隔离会话标识')
  const {data,media,all}=checked(folder)
  const owner=hash(id)
  check(data.owner!==owner,'恢复必须使用不同的隔离会话标识')
  return fresh(parent,'wn-restored-',directory(folder),tmp=>{
    const safe=v=>({...v,...blank,wake:false,evolve:false})
    const p=data.profile
    const profile={...p,values:safe(p.values),previous:p.previous?safe(p.previous):null}
    fs.mkdirSync(path.join(tmp,'profiles'),{mode:0o700})
    write(path.join(tmp,'profiles',owner+'.json'),profile)
    for(const k of kinds)write(path.join(tmp,'whalenest-'+owner+'-'+k+'.json'),{format:1,owner,kind:k,rows:data.books[k]})
    if(data.wake)write(path.join(tmp,'wake-'+owner+'.json'),data.wake)
    const channel=path.join(tmp,'channel-'+hash(JSON.stringify([id,1]))+'.json')
    const {events,seq,stickers,retired}=data.chat
    const archive=history(data.chat,path.join(folder,'history'),channel+'.history',new Map(),true)
    write(channel,{seq,events,retired,archive,...pick(data.chat,['agentRead']),requests:{}})
    const target=channel+'.media'
    fs.mkdirSync(target,{mode:0o700})
    for(const m of all.values()){
      write(path.join(target,m.id),mediaBytes(media,m))
      write(path.join(target,m.id+'.json'),m)
      mediaBytes(target,m)
    }
    write(target+'.stickers',stickers.map(({id,label,tags,hints})=>({id,label,tags,hints})))
    if(data.chat.life)write(channel+'.life',data.chat.life)
    if(data.chat.favorites)write(channel+'.favorites',data.chat.favorites)
    write(path.join(tmp,'binding.json'),{id,revision:1})
    const origin=data.origin??data.owner
    const expected={...data,profile,owner,revision:1}
    if(origin!==owner){
      write(path.join(tmp,'origin-'+owner+'.json'),origin)
      expected.origin=origin
    }else delete expected.origin
    const copy=sourceData(tmp).data
    check(isDeepStrictEqual(copy,expected),'恢复后重新读取的资料不一致')
    return summarize(copy,all)
  })
}
