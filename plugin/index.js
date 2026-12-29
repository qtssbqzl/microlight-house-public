import {existsSync,writeFileSync} from 'node:fs'
import {randomBytes} from 'node:crypto'
import {homedir} from 'node:os'
import {join} from 'node:path'
import {catalog,bindings} from './catalog.js'
import {profiles,Invalid} from './settings.js'
import {optionalTransport} from './transport.js'
import {monitorPreset} from './preset-status.js'

export const name='dsh-whalenest'
export const inject=['webServer']
export function apply(ctx){
  const dir=join(homedir(),'.whalenest','desktop')
  const stop=mount(ctx,dir,{preset:()=>observer.read(),batchWindowMs:8000})
  const observer=monitorPreset(ctx,dir)
  return ()=>{observer.close();stop()}
}
export function mount(ctx,dir,options){
  const reasons={WN_BINDING:'unbound',WN_STALE:'stale',WN_IN_USE:'occupied',WN_LEGACY:'legacy',WN_CHECK:'unchecked',EADDRINUSE:'port'}
  let transport,failed,firstSetup=false
  const channel=join(dir,'transport.json')
  const fresh=()=>!transport&&!existsSync(channel)&&!existsSync(join(dir,'device-network.json'))
  function paused(){
    const code=failed||transport?.conflict()
    if(code)return {reason:reasons[code]||'startup',paused:true}
  }
  const store=bindings(dir)
  const agents=profiles(dir)
  const token=randomBytes(32).toString('hex')
  const route='/whalenest/v1/binding'
  const server=ctx.get('webServer')
  const handler=async(req,res)=>{
    function reply(status,data){
      res.writeHead(status,{'content-type':'application/json; charset=utf-8','cache-control':'no-store'})
      res.end(JSON.stringify(data))
    }
    try{
      if(new URL(req.url,'http://localhost').pathname!==route)return reply(404,{})
      if(!['127.0.0.1','::1','::ffff:127.0.0.1'].includes(req.socket.remoteAddress)
        ||req.headers['x-whalenest']!==token)return reply(403,{})
      if(!['GET','POST'].includes(req.method))return reply(405,{})
      let edit
      if(req.method==='POST'){
        if(req.headers['content-type']!=='application/json')return reply(415,{})
        let body=''
        req.setEncoding('utf8')
        for await(const part of req){body+=part;if(body.length>220000)return reply(413,{})}
        try{edit=JSON.parse(body)}catch{return reply(400,{})}
        if(!edit||!Number.isSafeInteger(edit.revision))return reply(400,{})
      }
      const rows=await catalog(ctx)
      if(edit&&paused())return reply(409,{error:'通道已暂停，请先排除冲突并重新加载插件'})
      let binding=store.read()
      if(firstSetup&&edit&&!edit.action)return reply(409,{error:'请先重开 DSH 以完成首次启用'})
      let mediaCheck,pairing,care
      const quick=edit?.action==='quickSetup'
      const enabling=quick||edit?.action==='firstSetup'
      if(enabling||(edit&&!edit.action&&edit.id!==null)){
        const target=rows.find(r=>r.id===edit.id)
        if(!target||edit.revision!==binding.revision||enabling&&(!fresh()||binding.id!==(quick?null:target.id)))
          return reply(409,{error:'会话或通道已变化，请刷新后重试。'})
        try{agents.initialize(target.id)}
        catch{return reply(422,{error:'无法准备资料目录，请检查小屋目录的写入权限。'})}
      }
      if(enabling){
        if(quick)binding=store.change(rows,edit)
        const initial={...binding,enabled:true,care:true,journal:true,scheduler:true,allowProactive:true,
          port:18767,networkPort:18768,managedNetwork:true,trustedNetworks:[],
          phoneKey:randomBytes(32).toString('hex'),toolKey:randomBytes(32).toString('hex')}
        try{writeFileSync(channel,JSON.stringify(initial),{mode:0o600,flag:'wx',flush:true})}
        catch{return reply(409,{error:'会话已绑定，但通道创建失败。请刷新后检查目录权限或已有配置。'})}
        firstSetup=true
      }else if(edit?.action==='care'){
        if(!binding.id||binding.id!==edit.id||binding.revision!==edit.revision||!transport?.care||
          !rows.some(r=>r.id===binding.id))return reply(409,{error:'当前会话暂不可操作，请刷新'})
        try{care=transport.care.operate(edit.command,edit.input)}
        catch(e){return reply(409,{error:e.status?e.message:'操作未完成，请检查资料或备份目录'})}
      }else if(edit?.action==='network'){
        if(!binding.id||binding.id!==edit.id||binding.revision!==edit.revision||!transport?.links)
          return reply(409,{error:'网络管理不可用，请检查服务与会话绑定'})
        try{
          const links=transport.links
          if(edit.command==='refresh')await links.refresh()
          else pairing=links.edit(edit.command,edit.arg)
        }catch{return reply(409,{error:'请刷新网络，检查是否连上可信热点或已达到 12 台设备上限'})}
      }else if(edit?.action==='checkMedia'){
        if(!binding.id||binding.id!==edit.id||binding.revision!==edit.revision||!transport?.listening)
          return reply(409,{error:'请检查绑定与独立服务状态'})
        try{mediaCheck=await transport.inspectGeneration()}
        catch{return reply(409,{error:'通道已切换，请刷新后重试'})}
      }else if(edit?.action==='settings'){
        if(!binding.id||binding.id!==edit.id||edit.revision!==binding.revision||
          !rows.some(r=>r.id===binding.id))return reply(409,{error:'目标会话已变化，请刷新'})
        try{agents.save(binding.id,edit.version,edit.values)}
        catch(e){if(e instanceof Invalid)return reply(422,{error:e.message});throw e}
      }else if(edit?.action==='rest'){
        if(!binding.id||binding.id!==edit.id||binding.revision!==edit.revision||
           !rows.some(r=>r.id===binding.id)||!transport?.wake)return reply(409,{error:'请检查绑定及唤醒通道'})
        try{transport.wake.rest(edit.minutes)}
        catch{return reply(409,{error:'未能修改休息时间，请刷新后检查唤醒状态'})}
      }else if(edit){
        if(edit.action)return reply(400,{})
        try{binding=store.change(rows,edit)}
        catch{return reply(409,{error:'会话或绑定状态已变化，请刷新后重试'})}
      }
      if(edit?.action==='settings')transport?.wake?.tick()
      const network=transport?.links?.status()
      let activity
      try{activity=transport?.activity?.()}catch{}
      reply(200,{binding,rows,canQuickSetup:!binding.id&&fresh(),canSetup:!!binding.id&&fresh(),libraryRoot:dir,firstSetup,network,pairing,activity,care,canCare:!!transport?.care,preset:options?.preset?.(),mediaCheck,canCheckMedia:!!transport?.listening&&!paused(),wake:paused()??transport?.wake?.status(),profile:binding.id&&rows.some(r=>r.id===binding.id)?agents.read(binding.id):null})
    }catch{reply(503,{error:'无法读取会话或绑定文件，请检查 DSH 服务与目录权限'})}
  }
  const unregister=server.register({kind:'exact',path:route,handler})
  const unsubscribe=ctx.on('webserver/index-inject',items=>{
    items.push({kind:'global',name:'__WHALE_NEST__',value:{route,token}})
  })
  try{
    transport=optionalTransport(ctx,store,dir,Date.now,options)
    transport?.once('error',error=>{if(!transport.listening)failed=error.code||'startup'})
  }catch(error){
    failed=error.code||'startup'
    console.warn('[微光小屋] 通道未启动，请查看控制台')
  }
  return ()=>{transport?.close();transport?.closeAllConnections();unsubscribe?.();unregister?.()}
}
