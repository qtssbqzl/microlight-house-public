import fs from 'node:fs'
import {randomUUID} from 'node:crypto'

const fail=(status,message)=>{throw Object.assign(Error(message),{status})}
export function tagsOf(tags=[]){
  if(!Array.isArray(tags)||tags.length>8||tags.some(t=>typeof t!=='string'||!t.trim()||t.length>16||/[\x00-\x1f]/.test(t)))
    fail(400,'最多 8 个标签，每个 1–16 字')
  return [...new Set(tags.map(t=>t.trim()))]
}
export function stickerHints(value){
  if(value===undefined)return {}
  if(typeof value!=='string'||value.length>1600||value.includes('\0'))fail(400,'表情使用说明无效')
  return value?{hints:value}:{}
}
export function matchStickers(items,data,events,lastSent=()=>0){
  const words=tagsOf(data.tags).map(t=>t.toLowerCase())
  const used=new Map()
  for(const e of events)if(e.kind==='agent'&&e.attachment)used.set(e.attachment.id,e.seq)
  const matches=items.map(item=>{
    const tags=[item.label,...tagsOf(item.tags)].map(t=>t.toLowerCase())
    const hints=(item.hints||'').toLowerCase()
    const score=words.reduce((s,t)=>s+(tags.includes(t)?3:tags.some(v=>v.includes(t))?2:hints.includes(t)?1:0),0)
    return {...item,score,lastUsed:used.get(item.id)||lastSent(item.id)||0}
  }).filter(i=>!words.length||i.score)
  matches.sort((a,b)=>b.score-a.score||a.lastUsed-b.lastUsed)
  const start=data.offset??0,end=start+(data.limit??(words.length?6:100))
  if(!Number.isSafeInteger(start)||start<0||start>100)fail(400,'表情页码无效')
  return {total:matches.length,items:matches.slice(start,end),...(matches.length>end?{nextOffset:end}:{})}
}
export function validateFavorites(items,max){
  if(!Array.isArray(items)||items.length>2000||new Set(items.map(i=>i?.by+':'+i?.seq)).size!==items.length||
    items.some(i=>!i||!Number.isSafeInteger(i.seq)||i.seq<1||i.seq>max||!['user','agent'].includes(i.by)||
      typeof i.reason!=='string'||i.reason.length>200||!Number.isSafeInteger(i.savedAt)||i.savedAt<0||
      Object.keys(i).some(k=>!['seq','by','reason','savedAt'].includes(k))))fail(409,'收藏数据异常或已满')
  return items
}
export function favorites(file,ledger,history,by,data,now){
  const stat=fs.lstatSync(file,{throwIfNoEntry:false})
  if(stat&&(!stat.isFile()||stat.nlink!==1||stat.size>4*1024*1024))fail(409,'收藏存档不可用')
  const items=stat?validateFavorites(JSON.parse(fs.readFileSync(file,'utf8')),ledger.seq):[]
  const event=seq=>seq>history.missing&&history.range(ledger,seq,seq)[0]
  if(data.action==='list'){
    const {offset=0,limit=15}=data
    if(!Number.isSafeInteger(offset)||offset<0||!Number.isInteger(limit)||limit<1||limit>30)fail(400,'收藏分页无效')
    return {total:items.length,items:items.slice(offset,offset+limit).map(i=>({...i,message:event(i.seq)||null}))}
  }
  const {seq,reason='',action}=data
  if(!Number.isSafeInteger(seq)||seq<1||seq>ledger.seq||typeof reason!=='string'||reason.length>200||
    !['save','remove'].includes(action))fail(400,'收藏参数有误')
  const rows=items.filter(i=>i.seq!==seq||i.by!==by)
  if(action==='save'){
    if(!event(seq))fail(404,'原消息不可用')
    rows.unshift({seq,reason:reason.trim(),by,savedAt:now()})
  }
  validateFavorites(rows,ledger.seq)
  const tmp=file+'.'+randomUUID()
  try{
    fs.writeFileSync(tmp,JSON.stringify(rows),{flag:'wx',mode:0o600,flush:true})
    fs.renameSync(tmp,file)
  }catch{try{fs.unlinkSync(tmp)}catch{};fail(503,'收藏保存失败')}
  return {saved:action==='save'}
}
