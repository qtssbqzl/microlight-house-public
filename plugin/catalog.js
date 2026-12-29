import fs from 'node:fs'
import path from 'node:path'
import {randomUUID} from 'node:crypto'

export async function catalog(ctx){
  const rows=new Map()
  let sources=0
  for(const [service,method] of [['sessionQuery','listSessions'],['sessions','list'],['sessionPersistence','list']]){
    if(service==='sessionPersistence' && rows.size) break
    try{
      const records=await ctx.get(service)?.[method]?.()
      if(!Array.isArray(records))continue
      sources++
      for(const record of records){
        const h=record?.header
        if(typeof h?.id!=='string'||!h.id||h.parentSession||h.archived||record.archived)continue
        const previous=rows.get(h.id)
        const title=[record.title,h.title,h.name,previous?.title].find(v=>typeof v==='string'&&v.trim())
        rows.set(h.id,{id:h.id,title:title?.slice(0,90)||'',created:Number(h.createdAt)||previous?.created||0,
          live:!!(previous?.live||record.live===true||service==='sessions')})
      }
    }catch{ /* Some DSH profiles only provide live sessions. */ }
  }
  if(!sources)throw Error('会话服务尚未就绪')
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
