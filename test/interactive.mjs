import {setTimeout as delay} from 'node:timers/promises'
import assert from 'node:assert/strict'
import {randomUUID} from 'node:crypto'
import {spawn} from 'node:child_process'
import {once} from 'node:events'
import fs from 'node:fs'
import path from 'node:path'

// Use the real agent and MCP transport, but no external model or user profile.
export function interactive({api,config,check,lab}){
  const issued=new Set()
  const marker=randomUUID()
  const attempted=new Set()
  let recalled=false
  let closing=false
  let ready=false,finished=false,failed,round=0
  async function networkPhone(){
    const file=path.join(lab,'pairing.ready')
    for(let n=0;n<150&&!fs.existsSync(file);n++)await delay(80)
    if(!fs.existsSync(file))throw Error('网络监听未就绪，请检查 JDK 和端口')
    const pairing=fs.readFileSync(file,'utf8')
    fs.unlinkSync(file)
    if(!check){
      console.log('隔离 DSH 会话 · 模拟模型。配对串仅供自己的手机使用，勿分享。闲置约 3 分钟结束。\n'+pairing)
      return
    }
    const phone=spawn(process.env.WN_JAVA,['-cp',process.env.WN_JAVA_CP,'PhoneSmoke','network-dsh'],
      {windowsHide:true,stdio:['pipe','ignore','inherit'],timeout:20000})
    phone.stdin.end(pairing+'\n')
    assert.equal((await once(phone,'close'))[0],0)
    assert.equal((await api('events?latest=1')).events.length,6)
    finished=true
  }
  async function exercise(){
    const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=','base64')
    const response=await fetch('http://127.0.0.1:'+config.port+'/v1/media',{method:'POST',redirect:'error',
      headers:{authorization:'Bearer '+config.phoneKey,'content-type':'image/png'},body:png})
    assert.ok(response.ok)
    const {id}=await response.json()
    for(const action of ['抱抱','早安','摸头']){
      if(action==='早安')await delay(1200)
      const mediaId=action==='早安'?id:undefined
      const requestId=randomUUID()
      assert.equal((await api('messages',{requestId,text:'隔离测试',action,mediaId})).status,'queued')
      for(let i=0;;i++){
        const {events}=await api('events?latest=1')
        const reply=events.find(e=>e.requestId===requestId&&e.kind==='agent')
        if(reply){
          assert.equal(reply.action,action)
          assert.equal(reply.attachment?.id,mediaId)
          assert.equal(events.filter(e=>e.requestId===requestId).length,2)
          assert.equal(reply.text,'DSH 隔离测试 · 已收到')
          break
        }
        if(i>=100)throw Error('未收到对应回执')
        await delay(80)
      }
    }
    finished=true
  }
  async function handle(body,res){
    const n=++round
    res.writeHead(200,{'content-type':'text/event-stream'})
    function chunk(delta,finish_reason=null){
      res.write('data: '+JSON.stringify({id:'chatcmpl-usb'+n,object:'chat.completion.chunk',created:1700000000,
        model:'lab-model',choices:[{index:0,delta,finish_reason}]})+'\n\n')
    }
    chunk({role:'assistant'})
    let tool=body.tools?.find(t=>t.function?.name==='mcp__whalenest__chat_send')
    let args
    if(tool){
      if(!ready){
        assert.equal((await api('ready')).ready,true)
        ready=true
        if(config.routes)networkPhone().catch(e=>{failed=e})
        else if(check)exercise().catch(e=>{failed=e})
        else console.log('独立 DSH · 本地模拟模型，未接入正式会话。\n手机 USB 端口 '+config.port+'，临时 phoneKey：\n'+config.phoneKey+'\n闲置约 3 分钟后结束，按 Ctrl+C 退出。')
      }
      const seen=new Set()
      for(const msg of body.messages??[]){
        if(msg.role!=='user')continue
        const text=typeof msg.content==='string'?msg.content:(msg.content??[]).map(c=>c.text).join('\n')
        for(const match of text.matchAll(/回执编号 ([a-f0-9]{48})\n(\{[^\n]*\})/g)){
          let data
          try{data=JSON.parse(match[2])}catch{continue}
          seen.add(data.seq)
          if(!args&&!issued.has(match[1])){
            const ticket=match[1]
            if(check&&issued.size<2&&!attempted.has(ticket)){
              const write=issued.size===0
              const operation=write?'record_write':'record_read'
              tool=body.tools.find(t=>t.function?.name==='mcp__whalenest__'+operation)
              attempted.add(ticket)
              args={ticket,kind:'memory',key:'test-sea',...(write?{title:'隔离测试',text:marker,version:0}:{})}
              continue
            }
            if(check&&issued.size===1){
              const result=body.messages.filter(m=>m.role==='tool').at(-1)
              recalled=JSON.stringify(result?.content??'').includes(marker)
            }
            issued.add(match[1])
            args={ticket:match[1],text:'DSH 隔离测试 · 已收到',action:data.action,mediaId:data.attachment?.id}
          }
        }
      }
      // A queued followup is consumed only after the current model response ends.
      if(!args){
        const until=Date.now()+180000
        let beat=Date.now()
        while(!closing&&!finished&&!failed&&!res.destroyed&&Date.now()<until){
          const {events}=await api('events?latest=1')
          if(events.some(e=>e.kind==='user'&&!seen.has(e.seq)&&!events.some(r=>r.kind==='agent'&&r.requestId===e.requestId)))break
          if(Date.now()-beat>5000){res.write(': waiting\n\n');beat=Date.now()}
          await delay(200)
        }
      }
    }
    if(args)chunk({tool_calls:[{index:0,id:'call_usb'+n,type:'function',function:{name:tool.function.name,arguments:JSON.stringify(args)}}]})
    else chunk({content:'OK'})
    chunk({},args?'tool_calls':'stop')
    res.end('data: [DONE]\n\n')
  }
  return {handle,stop(){closing=true},verify(){
    if(failed)throw failed
    if(!ready||check&&!finished)throw Error('独立会话没有完成多轮验证')
    if(check)assert.ok(recalled,'DSH did not return saved memory via MCP')
    if(check&&config.routes)console.log('PASS HTTPS handover: Java phone, DSH, MCP, image and WAV round trips')
    if(check)console.log('PASS cross-turn memory recall and 3 consecutive mobile requests through DSH and MCP')
  }}
}
