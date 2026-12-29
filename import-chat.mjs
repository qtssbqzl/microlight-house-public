import fs from 'node:fs'
import path from 'node:path'
import {createHash} from 'node:crypto'
import {TextDecoder} from 'node:util'
import {importOffline} from './import-books.mjs'
import {checkThoughts} from './plugin/thoughts.js'
import {sniff} from './plugin/media.js'
import {historyStore} from './plugin/history.js'
import {validateFavorites,tagsOf,stickerHints} from './plugin/collections.js'

const MB=1024*1024
const digest=value=>createHash('sha256').update(value).digest('hex')
const validDate=name=>/^\d{4}-\d{2}-\d{2}\.jsonl$/.test(name)
const ext={jpg:'image/jpeg',jpeg:'image/jpeg',png:'image/png',gif:'image/gif',webp:'image/webp',
  mp3:'audio/mpeg',wav:'audio/wav',ogg:'audio/ogg',m4a:'audio/mp4'}
function check(ok,message='聊天流水格式异常，已停止导入'){
  if(!ok)throw Error(message)
}
function folder(p,optional=false){
  const dir=path.resolve(p)
  const st=fs.lstatSync(dir,{throwIfNoEntry:false})
  if(optional&&!st)return null
  check(st?.isDirectory()&&path.relative(dir,fs.realpathSync.native(dir))==='','资料目录缺失或含链接')
  return dir
}
function read(file,max,optional=false){
  const st=fs.lstatSync(file,{throwIfNoEntry:false})
  if(optional&&!st)return null
  check(st?.isFile()&&st.nlink===1&&st.size<=max,'文件缺失、超限或含链接')
  const bytes=fs.readFileSync(file)
  check(st.size===bytes.length,'读取时文件发生变化')
  return bytes
}
function write(file,data){
  fs.writeFileSync(file,Buffer.isBuffer(data)?data:JSON.stringify(data),{mode:0o600,flag:'wx',flush:true})
}

// Only a staged manifest and its local images are in scope. Never follow old URLs.
function importShelf(root,output,stats,fingerprint,byContent){
  const raw=read(path.join(root,'stickers.json'),8*MB,true)
  if(!raw)return
  fingerprint.update(raw)
  const rows=JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(raw))
  check(Array.isArray(rows)&&rows.length<=5000,'旧表情清单异常')
  const images=folder(path.join(root,'sticker-images'),true)
  const index=new Map(),shelf=new Map()
  for(const name of images?fs.readdirSync(images):[]){
    const m=/^([a-f0-9]{32})\.(png|jpe?g|gif|webp)$/i.exec(name)
    if(!m)continue
    const key=m[1].toLowerCase()
    check(!index.has(key),'同一表情有多个候选文件')
    index.set(key,name)
  }
  stats.missingStickers=0
  stats.duplicateStickers=0
  for(const row of rows){
    check(row&&typeof row==='object'&&!Array.isArray(row),'旧表情条目异常')
    const key=String(row.md5??'').trim().toLowerCase()
    const file=index.get(key)
    if(!file){stats.missingStickers++;continue}
    let item=shelf.get(key)
    if(!item){
      const bytes=read(path.join(images,file),12*MB)
      const mime=sniff(bytes)
      check(mime===ext[file.split('.').pop().toLowerCase()]&&createHash('md5').update(bytes).digest('hex')===key,
        '旧表情内容与文件名或类型不符')
      const id=createHash('sha256').update('image').update(bytes).digest('hex')
      fingerprint.update(id)
      if(!byContent.has(id)){
        check(byContent.size<500,'唯一附件超过 500 个，未截断导入')
        const meta={id,kind:'image',mime,size:bytes.length,created:Math.max(0,Date.parse(row.createdAt)||0)}
        byContent.set(id,meta)
        stats.uniqueMedia++
        if(output){
          const dir=output+'.media'
          fs.mkdirSync(dir,{recursive:true,mode:0o700})
          write(path.join(dir,id),bytes)
          write(path.join(dir,id+'.json'),meta)
        }
      }
      item={id,labels:new Set(),tags:new Set(),notes:new Set()}
      shelf.set(key,item)
    }else stats.duplicateStickers++
    const clean=(v,max)=>{
      check(v==null||typeof v==='string'&&v.length<=max&&!v.includes('\0'),'表情备注或标签无效')
      return (v||'').replace(/[\x00-\x1f]+/g,' ').trim()
    }
    const desc=clean(row.desc,200)
    if(desc)item.labels.add(desc)
    for(const v of [row.localNote,row.usage]){
      const text=clean(v,200)
      if(text)item.notes.add(text)
    }
    check(row.tags==null||Array.isArray(row.tags)&&row.tags.length<=20,'旧表情标签无效')
    for(const v of row.tags||[]){
      const tag=clean(v,24)
      if(!tag)continue
      if(tag.length<=16&&item.tags.size<8)item.tags.add(tag)
      else item.notes.add(tag)
    }
  }
  const result=Array.from(shelf.values(),({id,labels,tags,notes},i)=>{
    const title=[...labels][0]||[...tags][0]||'表情 '+(i+1)
    const label=title.slice(0,36).replace(/[\uD800-\uDBFF]$/,'')
    const hints=[...labels,...notes].filter(t=>t!==label).join('\n')
    return {id,label,tags:tagsOf([...tags]),...stickerHints(hints)}
  })
  stats.stickers=result.length
  if(output&&result.length){
    check(result.length<=100,'可用表情超过 100 张，请先在副本中筛选')
    write(output+'.media.stickers',result)
  }
}

// Only read an explicitly staged state copy. Never carry old tickets or timers.
function continuity(root,account,rows,stats,fingerprint,ms){
  const raw=read(path.join(root,'social-v2.json'),64*MB,true)
  const result={agentRead:stats.events}
  if(!raw)return result
  fingerprint.update(raw)
  const state=JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(raw))
  const old=state?.conversations?.[account]
  check(old&&typeof old==='object','状态副本缺少指定私聊')
  const {pendingThoughts=[],unread=[],wakeConfig={}}=old
  check(Array.isArray(pendingThoughts)&&Array.isArray(unread),'旧待聊或未读格式异常')
  const thoughts=[]
  stats.expiredThoughts=0
  stats.duplicateThoughts=0
  for(const t of pendingThoughts){
    check(typeof t?.text==='string'&&t.text.trim()&&Number.isSafeInteger(t.expiresAt)&&t.expiresAt>0,
      '待聊事项缺少有效期限或内容，请核对副本')
    if(t.expiresAt<=ms){stats.expiredThoughts++;continue}
    const text=t.text.trim(),key='old_'+digest(text).slice(0,32)
    const item={key,text,version:1,ready:ms,until:t.expiresAt}
    if(t.motivation)item.motivation=t.motivation
    const prior=thoughts.find(x=>x.key===key)
    if(prior){
      stats.duplicateThoughts++
      if(item.until>prior.until)Object.assign(prior,item)
    }else thoughts.push(item)
  }
  checkThoughts(thoughts)
  stats.pendingThoughts=thoughts.length
  const until=wakeConfig?.sleepUntil?Date.parse(wakeConfig.sleepUntil):0
  check(Number.isSafeInteger(until),'旧休息截止时间无效')
  stats.reviewPause=!!(state.paused||wakeConfig?.infinite)
  stats.sleeping=until>ms
  if(thoughts.length||stats.sleeping){
    const d=new Date(ms)
    result.wake={format:1,since:ms,day:d.getFullYear()*10000+(d.getMonth()+1)*100+d.getDate(),
      last:0,used:0,armed:false,armedAt:ms,outcome:'waiting',turn:null,sleepUntil:until>ms?until:0,thoughts}
  }
  // Old sequence numbers may have restarted. Require a unique timestamp match too.
  stats.unmatchedUnread=0
  stats.unread=unread.length
  const byTime=new Map()
  for(const r of rows)if(r.kind==='user'){
    if(!byTime.has(r.time))byTime.set(r.time,[])
    byTime.get(r.time).push(r)
  }
  for(const u of unread){
    const hits=(byTime.get(u?.time)||[]).filter(r=>u.isSelf!==true&&
      (u.seq!=null&&r.oldSeq!=null?u.seq===r.oldSeq:typeof u.text==='string'&&r.text===u.text))
    if(hits.length!==1){stats.unmatchedUnread++;continue}
    result.agentRead=Math.min(result.agentRead,hits[0].start-1)
  }
  return result
}

function scan(root,account,output,ms=Date.now()){
  check(/^private:\d{1,20}$/.test(account),'需明确指定私聊编号')
  const owner=account.slice(8)
  const daily=folder(path.join(root,'transcript'))
  const media=folder(path.join(root,'app-media'),true)
  const fingerprint=createHash('sha256')
  const rows=[],seen=new Set()
  const stats={days:0,rows:0,user:0,agent:0,unidentifiedIncoming:0,duplicates:0,
    events:0,references:0,uniqueMedia:0,missing:0,images:0,voices:0}
  let remaining=64*MB
  for(const name of fs.readdirSync(daily).sort()){
    if(!validDate(name)){
      check(!/\.jsonl$/i.test(name),'流水文件命名不符合日期格式')
      continue
    }
    const day=name.slice(0,10)
    const date=Date.parse(day+'T00:00:00Z')
    check(Number.isFinite(date)&&new Date(date).toISOString().slice(0,10)===day,'流水文件日期无效')
    const bytes=read(path.join(daily,name),remaining)
    remaining-=bytes.length
    fingerprint.update(name).update(digest(bytes))
    stats.days++
    const lines=new TextDecoder('utf-8',{fatal:true}).decode(bytes).split(/\r?\n/)
    for(const [line,raw] of lines.entries()){
      if(!raw.trim())continue
      check(raw.length<=65536&&++stats.rows<=100000,'聊天流水超过容量限制')
      let r
      try{r=JSON.parse(raw)}catch{throw Error('流水含损坏的 JSON 行')}
      check(r&&Number.isSafeInteger(r.t)&&r.t>0&&r.t<=8640000000000000&&
        ['in','out'].includes(r.dir)&&['app','qq'].includes(r.ch)&&r.isSelf===(r.dir==='out')&&
        typeof r.text==='string'&&r.text.length<=8000&&!r.text.includes('\0'))
      check(r.isOwner===true&&(!r.key||r.key===account)&&(!r.convKey||r.convKey===account)&&
        !r.groupId&&!r.group_id,'流水包含未确认或其他会话，必须使用单一私聊副本')
      if(!r.isSelf){
        if(r.uid==null||r.uid===''){
          check(r.ch==='app','缺少私聊发送者编号')
          stats.unidentifiedIncoming++
        }else check(String(r.uid)===owner,'来信编号与目标私聊不符')
      }
      const ids=r.mediaIds??[]
      check(Array.isArray(ids)&&ids.length<=9&&ids.every(s=>typeof s==='string'&&
        /^[a-zA-Z0-9-]{1,120}\.(jpg|jpeg|png|gif|webp|mp3|wav|ogg|m4a)$/i.test(s)),
        '附件引用不是受支持的本地文件名')
      const count=Math.max(ids.length,r.media??0)
      check(Number.isInteger(r.media??0)&&(r.media??0)>=0&&count<=9&&
        (count>0||r.text.length>0)&&['','voice','image'].includes(r.mk??''))
      // A repeated sentence is not evidence of duplicate delivery.
      if(typeof r.mid==='string'&&r.mid&&r.mid!=='0'){
        const identity=digest(raw)
        if(seen.has(identity)){stats.duplicates++;continue}
        seen.add(identity)
      }
      const kind=r.isSelf?'agent':'user'
      stats[kind]++
      rows.push({time:r.t,kind,text:r.text,ids,count,mk:r.mk,oldSeq:r.seq,source:name+'#'+line})
    }
  }
  check(rows.length,'没有可导入的聊天记录')
  // Stable timestamp order retains file/line order for tied timestamps.
  rows.sort((a,b)=>a.time-b.time)
  const data={seq:0,events:[],requests:{}}
  const history=output&&historyStore(output+'.history',data)
  const byName=new Map(),byContent=new Map()
  function attachment(name,time,declared){
    if(!name)return null
    if(!byName.has(name)){
      check(byName.size<5000,'附件文件数量超过限制')
      const bytes=media&&read(path.join(media,name),12*MB,true)
      fingerprint.update(name).update(bytes?digest(bytes):'missing')
      if(!bytes)byName.set(name,null)
      else{
        const mime=sniff(bytes)
        check(mime&&mime===ext[name.split('.').pop().toLowerCase()],'附件内容与扩展名不符')
        const kind=mime.startsWith('image/')?'image':'voice'
        const id=createHash('sha256').update(kind).update(bytes).digest('hex')
        if(!byContent.has(id)){
          check(byContent.size<500,'唯一附件超过 500 个，未截断导入')
          const meta={id,kind,mime,size:bytes.length,created:time}
          byContent.set(id,meta)
          stats.uniqueMedia++
          if(output){
            const dir=output+'.media'
            fs.mkdirSync(dir,{recursive:true,mode:0o700})
            write(path.join(dir,id),bytes)
            write(path.join(dir,id+'.json'),meta)
          }
        }
        byName.set(name,byContent.get(id))
      }
    }
    const item=byName.get(name)
    check(!item||!declared||item.kind===declared,'附件类型与流水不一致')
    return item
  }
  for(const row of rows){
    row.start=stats.events+1
    stats.references+=row.count
    for(let i=0;i<Math.max(1,row.count);i++){
      const item=attachment(row.ids[i],row.time,row.mk)
      const missing=row.count>0&&!item
      if(missing)stats.missing++
      if(item)stats[item.kind==='image'?'images':'voices']++
      const event={kind:row.kind,time:row.time,requestId:'archive:'+digest(row.source+'#'+i)}
      if(!i&&row.text)event.text=row.text
      if(item)event.attachment=item
      if(missing){
        if(!event.text)event.text='[旧附件缺失]'
        else event.text+='\n[旧附件缺失]'
      }
      const text=event.text
      if(text?.length>8000){
        event.text=row.text
        emit(event)
        emit({...event,requestId:'archive:'+digest(row.source+'#missing'),text:'[旧附件缺失]'})
      }else emit(event)
    }
  }
  function emit(event){
    stats.events++
    if(!output)return
    data.events.push({...event,seq:++data.seq})
    history.prepare(data)
  }
  const saved=read(path.join(root,'app-favorites.json'),16*MB,true)
  if(saved){
    fingerprint.update(saved)
    const entries=JSON.parse(new TextDecoder('utf-8',{fatal:true}).decode(saved))
    check(Array.isArray(entries)&&entries.length<=2000,'旧收藏格式异常或超过上限')
    const index=new Map(),stars=new Map()
    for(const r of rows){
      if(!index.has(r.time))index.set(r.time,[])
      index.get(r.time).push(r)
    }
    stats.unmatchedFavorites=0
    for(const f of entries){
      const m=f?.message
      check(m&&typeof m.isSelf==='boolean'&&['me','her'].includes(f.by)&&typeof f.reason==='string','旧收藏字段异常')
      const ids=Array.isArray(m.media)?m.media.map(a=>a.appMediaId):[]
      const candidates=(index.get(m.time)||[]).filter(r=>r.kind===(m.isSelf?'agent':'user')&&r.text===m.text&&
        (m.seq==null||m.seq===r.oldSeq)&&(!ids.length||JSON.stringify(ids)===JSON.stringify(r.ids)))
      if(candidates.length!==1){stats.unmatchedFavorites++;continue}
      const row=candidates[0],by=f.by==='her'?'agent':'user'
      for(let n=0;n<Math.max(row.count,1);n++){
        const seq=row.start+n
        stars.set(by+':'+seq,{by,seq,reason:f.reason,savedAt:f.savedAt})
      }
    }
    const items=validateFavorites([...stars.values()],stats.events)
    stats.favorites=items.length
    if(output&&items.length)write(output+'.favorites',items)
  }
  importShelf(root,output,stats,fingerprint,byContent)
  const state=continuity(root,account,rows,stats,fingerprint,ms)
  if(output)write(output,{...data,agentRead:state.agentRead})
  return {stats,wake:state.wake,fingerprint:fingerprint.digest('hex')}
}
export function auditChat(source,account){
  return scan(folder(source),account).stats
}
export function importChat(source,parent,account,{books=false,allowMissing=false,personalDiary=false}={}){
  return importOffline(source,parent,account,{books,personalDiary,chat(root,tmp,id,scope){
    const output=path.join(tmp,'channel-'+digest(JSON.stringify([id,1]))+'.json')
    const now=Date.now(),result=scan(root,scope,output,now)
    if(result.wake)write(path.join(tmp,'wake-'+digest(id)+'.json'),result.wake)
    check(allowMissing||(!result.stats.missing&&!result.stats.missingStickers),'存在缺失附件或表情。可运行 audit-chat 查看数量，或补齐后重试')
    check(scan(root,scope,undefined,now).fingerprint===result.fingerprint,'转换期间流水或附件发生变化')
    return result.stats
  }})
}
