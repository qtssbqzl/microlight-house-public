import fs from 'node:fs'
import path from 'node:path'
import os from 'node:os'
import {randomBytes} from 'node:crypto'
import {once} from 'node:events'
import {startTransport} from '../plugin/transport.js'
import {bindings} from '../plugin/catalog.js'

export async function startLab(port=0,allowProactive=false){
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'micro-chat-'))
  const store=bindings(dir)
  const bound=store.change([{id:'usb-demo'}],{id:'usb-demo',revision:0})
  const config={...bound,port,allowProactive,phoneKey:randomBytes(32).toString('hex'),toolKey:randomBytes(32).toString('hex')}
  const agent={session:{header:{id:bound.id}},followup(message){
    const [header,body]=message.content[0].text.split('\n')
    const ticket=header.match(/[a-f0-9]{48}/)[0]
    const {attachment,action,play}=JSON.parse(body)
    const respond=play?(play.end?{}:{op:'interaction_perform',action:play.game,move:play.legal[Math.floor(Math.random()*play.legal.length)]}):
      {action:action?.startsWith('掷骰子·')?'掷骰子':action?.startsWith('猜拳·')?['猜拳·石头','猜拳·剪刀','猜拳·布'][Math.floor(Math.random()*3)]:action}
    setImmediate(async()=>{
      try{
        const res=await fetch('http://127.0.0.1:'+server.address().port+'/v1/reply',{
          method:'POST',headers:{authorization:'Bearer '+config.toolKey,'content-type':'application/json'},
          body:JSON.stringify({ticket,mediaId:attachment?.id,...respond,text:'电脑模拟回传 · '+(attachment?'已收到附件':'已收到消息')})
        })
        if(!res.ok)throw Error()
      }catch{console.warn('模拟回传失败')}
    })
  }}
  const ctx={get:key=>key==='agents'?{get:id=>id===bound.id?agent:null}:null}
  const server=startTransport({ctx,store,dir,config,lockRoot:dir})
  server.once('close',()=>fs.rmSync(dir,{recursive:true,force:true}))
  await once(server,'listening')
  async function ping(){
    const response=await fetch('http://127.0.0.1:'+server.address().port+'/v1/reply',{
      method:'POST',redirect:'error',headers:{authorization:'Bearer '+config.toolKey,'content-type':'application/json'},
      body:JSON.stringify({op:'chat_initiate',messageId:randomBytes(16).toString('hex'),text:'微光小屋 · 后台收信测试'})
    })
    await response.text()
    return response.status
  }
  return {server,phoneKey:config.phoneKey,ping}
}
