import fs from 'node:fs'
import {randomUUID} from 'node:crypto'

const who=v=>v==='agent'||v==='user'
const num=v=>Number.isSafeInteger(v)&&v>0
const clean=(v,n)=>typeof v==='string'&&v.length<=n&&!v.includes('\0')
const types=['post','photo','date']
const moods=['❤️','😂','🥺','👍','✨','抱抱']
const validDate=d=>typeof d==='string'&&/^\d{4}-\d\d-\d\d$/.test(d)&&Number.isFinite(Date.parse(d))&&new Date(d).toISOString().startsWith(d)
const fail=(message,status=400)=>{throw Object.assign(Error(message),{status})}
export function validateLife(s){
  if(!s||!Number.isSafeInteger(s.rev)||s.rev<0||!Array.isArray(s.items)||!Array.isArray(s.reactions)||
    !clean(s.status,72)||!Array.isArray(s.ids)||s.ids.some(v=>!clean(v,80))||
    s.items.some(x=>!types.includes(x.type)||!who(x.by)||!num(x.id)||!num(x.at)||!clean(x.text,600)||
      x.type==='date'&&!validDate(x.date)||x.type==='photo'&&!x.image||
      x.image&&(!/^[0-9a-f]{64}$/.test(x.image.id)||!['image','sticker'].includes(x.image.kind))||
      !Array.isArray(x.likes)||x.likes.some(v=>!who(v))||!Array.isArray(x.comments)||
      x.comments.some(c=>!who(c.by)||!clean(c.text,400)||!num(c.at)))||
    s.reactions.some(r=>!num(r.seq)||!who(r.by)||!moods.includes(r.emoji)))fail('生活册存档无效',409)
  return s
}
// Append to a separate, binding-scoped archive. No synthetic chat messages or scheduled wakes.
export function lifeStore(path,clock,getImage,find){
  let saved
  const read=()=>{
    if(saved)return saved
    const stat=fs.lstatSync(path,{throwIfNoEntry:false})
    if(stat&&(!stat.isFile()||stat.nlink!==1||stat.size>4*1024*1024))fail('生活册读取失败',409)
    return saved=stat?validateLife(JSON.parse(fs.readFileSync(path,'utf8'))):{rev:0,items:[],reactions:[],ids:[],status:''}
  }
  function apply(d,by){
    const {verb='list',type,seq,emoji,date,mediaId,id,requestId}=d
    const s=read()
    if(verb==='list'){
      if(by==='user')return s
      const list=s.items.filter(x=>(!id||x.id===id)&&(!type||x.type===type))
      const start=Number.isSafeInteger(d.offset)&&d.offset>0?d.offset:0
      return {status:s.status,lastUser:s.lastUser,total:list.length,items:list.slice(start,start+6).map(x=>({...x,comments:x.comments.slice(-5)})),reactions:s.reactions.slice(-10)}
    }
    if(requestId!==undefined&&(!clean(requestId,80)||requestId.length<10))fail('编号错误')
    const result=v=>by==='user'?v:{saved:true,rev:v.rev}
    if(requestId&&s.ids.includes(requestId))return result(s)
    const next=structuredClone(s),at=clock(),text=typeof d.text==='string'?d.text.trim():''
    next.rev++
    if(!clean(text,600))fail('内容过长')
    if(verb==='status'&&by==='agent'&&text.length<=72)next.status=text
    else if(verb==='react'){
      if(!num(seq)||!find(seq)||emoji!==''&&!moods.includes(emoji))fail('消息或回应无效')
      next.reactions=next.reactions.filter(r=>r.seq!==seq||r.by!==by)
      if(emoji)next.reactions.push({seq,by,emoji})
    }else if(verb==='add'){
      if(!types.includes(type)||type==='date'&&(!validDate(date)||!text)||type==='photo'&&!mediaId||!mediaId&&!text)fail('请检查内容、图片和日期')
      const image=mediaId?getImage(mediaId,by):undefined
      if(image&&!['image','sticker'].includes(image.kind))fail('仅支持图片')
      next.items.unshift({id:next.rev,at,by,type,text,image,date:type==='date'?date:undefined,likes:[],comments:[]})
    }else{
      const x=next.items.find(i=>i.id===id)
      if(!x)fail('找不到条目',404)
      if(verb==='like'){
        x.likes=x.likes.filter(v=>v!==by)
        if(d.like!==false)x.likes.push(by)
      }else if(verb==='comment'&&text&&text.length<=400)x.comments.push({by,text,at})
      else if(verb==='remove'&&x.by===by)next.items=next.items.filter(i=>i.id!==id)
      else fail('操作无效或无权修改')
    }
    if(requestId)next.ids=[...s.ids.slice(-127),requestId]
    if(by==='user')next.lastUser={rev:next.rev,verb,id:verb==='add'?next.rev:num(id)?id:undefined,seq:num(seq)?seq:undefined}
    const raw=JSON.stringify(next)
    if(Buffer.byteLength(raw)>4*1024*1024)fail('生活册已满，请先备份并整理',409)
    const tmp=path+'.'+randomUUID()
    fs.writeFileSync(tmp,raw,{flag:'wx',mode:0o600,flush:true})
    fs.renameSync(tmp,path)
    saved=next
    return result(saved)
  }
  return {read,apply,shared:id=>read().items.some(x=>x.image?.id===id)}
}
