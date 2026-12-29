import fs from 'node:fs'
import path from 'node:path'
import {randomUUID} from 'node:crypto'

function service(ctx,key){
  try{return ctx.get(key)}catch{return undefined}
}
function titleOf(value){
  const title=typeof value==='string'?value:value?.title
  if(typeof title!=='string')return ''
  return Array.from(title.replace(/[\r\n\t]+/g,' ').trim()).slice(0,90).join('')
}

// The desktop list uses a title projection. Older hosts may only expose
// sessionQuery title snapshots. Keep cold sessions cold and never read prompts.
async function resolveTitles(ctx,rows,headers,active){
  const projections=service(ctx,'sessionProjections')
  const query=service(ctx,'sessionQuery')
  const missing=[]
  for(const row of rows.values()){
    const session=active.get(row.id)
    try{
      const view=session?projections?.getProjections?.(session,['title']):
        projections?.getProjectionsFromCache?.(headers.get(row.id),['title'],{acceptLowerFormatVersion:true})
      const title=titleOf(view?.values?.title)
      if(title){row.title=title;continue}
      if(view?.values?.title===null)continue
    }catch{ /* A stale cache should not hide other sessions. */ }
    if(!row.title)missing.push(row.id)
  }
  if(!missing.length||!query)return
  const controller=new AbortController()
  const {signal}=controller
  let timer
  const deadline=new Promise(resolve=>{timer=setTimeout(()=>{controller.abort();resolve()},4000)})
  function accept(id,value){
    if(signal.aborted||!rows.has(id)||value?.session?.id&&value.session.id!==id)return
    const title=titleOf(value?.title??value)
    if(title)rows.get(id).title=title
  }
  async function read(){
    if(typeof query.readTitleSnapshots==='function'){
      try{
        const results=await query.readTitleSnapshots(missing,signal)
        for(const [i,result] of results.entries()){
          const id=result.sessionId??result.value?.session?.id??missing[i]
          if(result.status==='fulfilled'&&rows.has(id)&&!rows.get(id).title)accept(id,result.value)
        }
        return
      }catch{ /* Try the single-title API on hosts without batch support. */ }
    }
    const one=query.readTitle??query.readTitleSnapshot
    if(typeof one!=='function')return
    let next=0
    async function worker(){
      while(!signal.aborted&&next<missing.length){
        const id=missing[next++]
        try{accept(id,await one.call(query,id,signal))}catch{ /* This title alone is unavailable. */ }
      }
    }
    await Promise.all(Array.from({length:Math.min(4,missing.length)},worker))
  }
  try{await Promise.race([read(),deadline])}finally{clearTimeout(timer)}
}

export async function catalog(ctx){
  const rows=new Map(),headers=new Map(),active=new Map(),excluded=new Set()
  let sources=0
  for(const [service,method] of [['sessionQuery','listSessions'],['sessions','list'],['sessionPersistence','list']]){
    if(service==='sessionPersistence' && rows.size) break
    try{
      const records=await ctx.get(service)?.[method]?.()
      if(!Array.isArray(records))continue
      sources++
      for(const record of records){
        const h=record?.header
        if(typeof h?.id!=='string'||!h.id)continue
        if(h.parentSession||h.archived||record.archived){excluded.add(h.id);rows.delete(h.id);continue}
        if(excluded.has(h.id))continue
        headers.set(h.id,h)
        if(service==='sessions')active.set(h.id,record)
        const previous=rows.get(h.id)
        const title=[record.projections?.values?.title,record.title,h.title,h.name,previous?.title].map(titleOf).find(Boolean)
        rows.set(h.id,{id:h.id,title:title||'',created:Number(h.createdAt)||previous?.created||0,
          live:!!(previous?.live||record.live===true||service==='sessions')})
      }
    }catch{ /* Some DSH profiles only provide live sessions. */ }
  }
  if(!sources)throw Error('会话服务尚未就绪')
  await resolveTitles(ctx,rows,headers,active)
  for(const row of rows.values())if(!row.title)row.title='会话 · '+row.id.replace(/^session-/,'').slice(0,8)
  return [...rows.values()].sort((a,b)=>Number(b.live)-Number(a.live)||b.created-a.created)
}

export function bindings(dir){
  const file=path.join(dir,'binding.json')
  function read(){
    if(!fs.existsSync(file))return {id:null,revision:0}
    const data=JSON.parse(fs.readFileSync(file,'utf8'))
    if(!Number.isSafeInteger(data.revision)||(data.id!==null&&typeof data.id!=='string'))throw Error('绑定文件无效')
    return {id:data.id,revision:data.revision}
  }
  function change(rows,{id,revision}){
    if(read().revision!==revision)throw Error('绑定已更改，请刷新')
    if(id!==null&&!rows.some(r=>r.id===id))throw Error('该会话已不可用')
    const next={id,revision:revision+1}
    fs.mkdirSync(dir,{recursive:true,mode:0o700})
    const temp=file+'.'+randomUUID()
    fs.writeFileSync(temp,JSON.stringify(next),{flag:'wx',mode:0o600})
    fs.renameSync(temp,file)
    return next
  }
  return {read,change}
}
