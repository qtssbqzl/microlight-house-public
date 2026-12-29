import fs from 'node:fs'
import {join} from 'node:path'
import {bindings} from './catalog.js'

// Only observe a loaded agent or the preset's own scope. Never create a session.
export function monitorPreset(ctx,dir){
  let timer,closed=false,last
  const target='microlight-private'
  const store=bindings(dir)
  async function check(){
    let lease,report={at:Date.now(),state:'unavailable'}
    try{
      const {id}=store.read()
      const registry=ctx.get('agentPresets'),tools=ctx.get('tools')
      if(!id||!registry||!tools)return
      const agent=ctx.get('agents')?.get(id)
      if(!agent)lease=await registry.acquireScope(target)
      const selected=agent?registry.composedPreset(agent.ctx):target
      const names=[...tools.visible(agent??lease.key).keys()]
      const mcp=names.filter(n=>n.startsWith('mcp__'))
      const channel=mcp.filter(n=>n.startsWith('mcp__whalenest__')).length
      report={...report,state:agent?'loaded':'preset',matched:selected===target,
        total:names.length,channel,other:mcp.length-channel}
    }catch(e){report.code=e.code==='agent-preset/invalid'?'invalid':'unavailable'}
    finally{
      if(lease)await lease[Symbol.asyncDispose]()
      if(!closed){
        last=report
        fs.mkdirSync(dir,{recursive:true})
        fs.writeFileSync(join(dir,'preset-status.json'),JSON.stringify(report))
      }
    }
  }
  function schedule(){
    clearTimeout(timer)
    if(!closed)timer=setTimeout(()=>check().catch(()=>{}),1200)
  }
  const off=['agent/created','agent/disposed','agent/status','tools/change'].map(k=>ctx.on(k,schedule))
  schedule()
  return {read:()=>last,close(){closed=true;clearTimeout(timer);for(const fn of off)fn?.()}}
}
