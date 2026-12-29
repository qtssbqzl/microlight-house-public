import {optionalTransport} from '../plugin/transport.js'
import {setTimeout as delay} from 'node:timers/promises'
import {once} from 'node:events'
import {profiles,defaults} from '../plugin/settings.js'
import {bindings,catalog} from '../plugin/catalog.js'
import fs from 'node:fs'
import path from 'node:path'
import {randomUUID} from 'node:crypto'
import {openNetwork} from '../plugin/network.js'
export const name='whalenest-lab'
export const inject=['agents']
export function apply(ctx){
  const dir=process.env.WN_LAB
  if(!dir||path.resolve(dir)!==path.resolve(process.env.DSH_HOME)||!fs.existsSync(path.join(dir,'sandbox.only')))throw Error('lab only')
  const config=JSON.parse(fs.readFileSync(path.join(dir,'transport.json'),'utf8'))
  const store=bindings(dir)
  let server,starting=false
  ctx.on('agent/created',async ({agent})=>{
    if(starting||server||agent.session.header.parentSession)return
    starting=true
    const preset=process.env.WN_TEST_PRESET
    const alternate=await ctx.get('agents').create({
      ...(preset?{agentPreset:preset,setup:async scope=>{await ctx.get('agentPresets').mount(scope,preset)}}:{}),
      sessionId:'session-'+randomUUID(),agentOptions:{provider:'wn-lab',model:'lab-model'}
    })
    const chosen=config.scheduler?alternate.agent:agent
    const other=config.scheduler?agent:alternate.agent
    const id=chosen.session.header.id
    if(preset&&ctx.get('sessionTitle')){
      const titles=ctx.get('sessionTitle')
      for(const label of ['测试小屋','小屋已改名']){
        titles.rename(chosen.session,label)
        if((await catalog(ctx)).find(row=>row.id===id)?.title!==label)throw Error('DSH title mismatch')
        // Exercise the non-projected list path using the actual title snapshot API.
        if(ctx.get('sessionQuery')?.readTitleSnapshots){
          const queryOnly={get:key=>key==='sessionQuery'?ctx.get(key):undefined}
          if((await catalog(queryOnly)).find(row=>row.id===id)?.title!==label)throw Error('DSH title snapshot mismatch')
        }
      }
      fs.writeFileSync(path.join(dir,'titles.verified'),'ok')
    }
    const bound=store.change([{id}],{id,revision:store.read().revision})
    fs.writeFileSync(path.join(dir,'transport.json'),JSON.stringify({...config,...bound}))
    let time=new Date(2026,10,18,12,0).getTime()
    if(config.scheduler)profiles(dir).save(id,0,{...defaults,identity:preset?'WN-PRIVATE-ROLE-TEST':'',wake:true,natural:true,skipNotes:true})
    const draws=[.25,.9,.5,.2,.75,.1,0]
    server=optionalTransport(ctx,store,dir,config.scheduler?()=>time:Date.now,{lockRoot:path.join(dir,"owners"),random:()=>draws.shift()??0})
    if(!server.listening)await once(server,'listening')
    if(config.routes){
      const net=await openNetwork(server,config.phoneKey,config.routes,config.networkPort)
      fs.writeFileSync(path.join(dir,'pairing.tmp'),net.pairing,{mode:0o600,flag:'wx'})
      fs.renameSync(path.join(dir,'pairing.tmp'),path.join(dir,'pairing.ready'))
    }
    server.unref()

    try{
      for(const tool of ['room_status','room_routine','room_act','chat_send','chat_wait','chat_history','interaction_perform','interaction_status','presence_status','home_reply','chat_initiate','media_view','sticker_list','sticker_collect','favorite','image_create','voice_create','generation_status','record_search','record_read','record_write','record_archive','character_read','character_evolve',...(config.scheduler?['wake_rest','wake_interest','thought']:[])]){
        const name='mcp__whalenest__'+tool
        const denied=a=>ctx.get('tools').checkGuards({agent:a,name,arguments:{}})
        if(denied(chosen)||!denied(other))throw Error('Unexpected tool scope')
      }
      fs.writeFileSync(path.join(dir,'guard.pass'),config.scheduler?'26':'23')
      if(config.scheduler){
        time+=135*60000
        server.wake.tick()
        const missed=server.wake.status()
        if(missed.used!==0||missed.rhythm?.decision!=='miss')throw Error('Unexpected wake on first check')
        for(const minutes of [150,165]){
          time+=minutes*60000
          server.wake.tick()
          for(let n=0;n<150&&chosen.status!=='idle';n++)await delay(50)
        }
        const status=server.wake.status()
        fs.writeFileSync(path.join(dir,'wake.pass'),JSON.stringify({outcome:status.outcome,reason:status.reason,status:chosen.status,phase:chosen.phase?.kind}))
      }
    }finally{await alternate.dispose()}
  })
  ctx.on('agent/disposed',({agent})=>{if(agent.session.header.id===store.read().id)server?.close()})
  return ()=>server?.close()
}
