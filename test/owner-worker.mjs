import {once} from 'node:events'
import fs from 'node:fs'
import path from 'node:path'
import {bindings} from '../plugin/catalog.js'
import {startTransport} from '../plugin/transport.js'

const [root]=process.argv.slice(2)
const lockRoot=path.join(root,'locks')
const trace=path.join(root,'delivery.log')
let server,time,crash
process.on('message',async m=>{
  try{
    time=m.time
    crash=m.crash
    if(m.dir){
      const store=bindings(m.dir)
      const bound=store.read()
      const config={...bound,scheduler:true,allowProactive:true,port:0,phoneKey:'a'.repeat(64),toolKey:'b'.repeat(64)}
      const agent={status:'idle',session:{header:{id:bound.id}},followup(){
        fs.appendFileSync(trace,String(time)+'\n',{flush:true})
        // Exit between mock delivery and recording the acknowledgement.
        if(crash)process.exit(71)
      }}
      const ctx={get:k=>k==='agents'?{get:()=>agent}:null}
      server=startTransport({dir:m.dir,lockRoot,config,store,ctx,now:()=>time})
      await once(server,'listening')
    }else if(m.stop){
      await server.retire()
      process.send({stopped:true})
      return
    }else server.wake.tick()
    process.send({port:server.address().port,...server.wake.status()})
  }catch(e){process.send({code:e.code||'unexpected'})}
})
process.send({ready:true})
