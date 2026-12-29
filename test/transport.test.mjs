import test from 'node:test'
import assert from 'node:assert/strict'
import {once} from 'node:events'
import {spawn} from 'node:child_process'
import {createInterface} from 'node:readline'
import {fileURLToPath} from 'node:url'
import {randomBytes} from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import {bindings} from '../plugin/catalog.js'
import {startTransport} from '../plugin/transport.js'

async function setup(t,options={},now=Date.now,random){
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'wn-channel-'))
  const store=bindings(dir)
  store.change([{id:'sandbox'}],{id:'sandbox',revision:0})
  const sent=[]
  const agent={session:{header:{id:'sandbox'}},followup:m=>sent.push(m)}
  const ctx={get:k=>k==='agents'?{get:id=>id==='sandbox'?agent:null}:null}
  const config={...store.read(),...options,phoneKey:randomBytes(32).toString('hex'),toolKey:randomBytes(32).toString('hex'),port:0}
  let server,port
  const file=path.join(dir,'transport.json')
  async function restart(){
    if(server)await new Promise(done=>server.close(done))
    server=startTransport({ctx,store,dir,config,now,random,lockRoot:dir})
    await once(server,'listening')
    port=server.address().port
    fs.writeFileSync(file,JSON.stringify({...config,port,enabled:true}))
  }
  await restart()
  t.after(async()=>{await new Promise(done=>server.close(done));fs.rmSync(dir,{recursive:true,force:true})})
  const request=async(route,body,key=config.phoneKey)=>{
    const r=await fetch('http://127.0.0.1:'+port+'/v1/'+route,{method:body?'POST':'GET',headers:{authorization:'Bearer '+key,'content-type':'application/json'},body:JSON.stringify(body)})
    return {status:r.status,...await r.json()}
  }
  return {request,restart,store,config,sent,agent,file,scheduler:()=>server.wake,stop:()=>new Promise(done=>server.close(done))}
}
const message={requestId:'client-12345678',text:'你好'}
test('phone → specified agent → MCP stdio → persisted phone events',{timeout:10000},async t=>{
  const {request,restart,file,sent}=await setup(t)
  assert.equal((await request('messages',message)).status,'queued')
  const ticket=sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const proc=spawn(process.execPath,[fileURLToPath(new URL('../plugin/mcp.mjs',import.meta.url)),file],{windowsHide:true})
  t.after(()=>proc.stdin.end())
  const stream=createInterface({input:proc.stdout})[Symbol.asyncIterator]()
  function send(method,params,id){proc.stdin.write(JSON.stringify({jsonrpc:'2.0',method,params,id})+'\n')}
  async function call(method,params){send(method,params,1);return JSON.parse((await stream.next()).value).result}
  assert.ok((await call('initialize',{protocolVersion:'2025-06-18'})).capabilities.tools)
  send('notifications/initialized')
  assert.equal((await call('tools/list')).tools[0].name,'home_reply')
  const payload={name:'home_reply',arguments:{ticket,text:'来啦',action:'抱抱'}}
  assert.equal((await call('tools/call',payload)).isError,false)
  assert.equal((await call('tools/call',payload)).isError,false)
  await restart()
  assert.equal((await request('messages',message)).duplicate,true)
  assert.equal(sent.length,1)
  const result=await request('events?after=1')
  assert.equal(result.events.length,1)
  assert.equal(result.events[0].text,'来啦')
  assert.equal(result.events[0].action,'抱抱')
  assert.equal(result.cursor,2)
  assert.ok(!JSON.stringify(result).includes(ticket))
})
test('wrong identity, missing authorization and stale binding cannot deliver',async t=>{
  const {request,store,agent,config,sent}=await setup(t)
  assert.equal((await request('messages',message,config.toolKey)).status,401)
  agent.session.header.id='other'
  assert.equal((await request('messages',message)).status,503)
  store.change([],{id:null,revision:1})
  assert.equal((await request('events')).status,409)
  assert.equal(sent.length,0)
})
test('parallel retries deliver once and unsupported action preserves text',async t=>{
  const {request,config,sent}=await setup(t)
  await Promise.all([request('messages',message),request('messages',message)])
  assert.equal(sent.length,1)
  assert.equal((await request('messages',{...message,text:'不同正文'})).status,409)
  const ticket=sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  assert.equal((await request('reply',{ticket,text:'ok',action:'unknown'},config.toolKey)).actionSkipped,true)
  assert.equal((await request('events')).events[1].text,'ok')
})
test('ambiguous host error is not retried',async t=>{
  const {request,agent,restart}=await setup(t)
  let count=0
  agent.followup=()=>{count++;throw Error('timeout')}
  assert.equal((await request('messages',message)).status,502)
  await restart()
  assert.equal((await request('messages',message)).status,'uncertain')
  assert.equal(count,1)
})
test('Java phone adapter sends Unicode, retries and resumes by cursor',{skip:!process.env.WN_JAVA_CP,timeout:12000},async t=>{
  const {file,config,agent,request}=await setup(t)
  const {port}=JSON.parse(fs.readFileSync(file))
  agent.followup=m=>{
    const content=m.content[0].text
    assert.ok(content.includes('你好 🌙'))
    const ticket=content.match(/[a-f0-9]{48}/)[0]
    setImmediate(()=>request('reply',{ticket,text:'晚安'},config.toolKey))
  }
  const child=spawn(process.env.WN_JAVA,['-cp',process.env.WN_JAVA_CP,'PhoneSmoke',String(port)],{windowsHide:true,stdio:['pipe','ignore','inherit']})
  child.stdin.end(config.phoneKey+'\n')
  assert.equal((await once(child,'exit'))[0],0)
})

import {guardFor} from '../plugin/transport.js'
test('DSH guard rejects foreign, missing, child and stale callers',async t=>{
  const {store,agent}=await setup(t)
  const guard=guardFor(store,'sandbox',1)
  const name='mcp__whalenest__chat_history'
  assert.equal(guard({agent,name}),undefined)
  assert.equal(guard({name:'other_tool'}),undefined)
  assert.ok(guard({name}))
  for(const header of [{id:'foreign'},{id:'sandbox',parentSession:'parent'},{id:'sandbox',archived:true}]){
    assert.ok(guard({name,agent:{session:{header}}}))
  }
  store.change([],{id:null,revision:1})
  assert.ok(guard({agent,name}))
})
test('MCP wait coexists with status, history and action-only messages',{timeout:10000},async t=>{
  const {file,request,sent,config}=await setup(t)
  await request('messages',message)
  const ticket=sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const proc=spawn(process.execPath,[fileURLToPath(new URL('../plugin/mcp.mjs',import.meta.url)),file],{windowsHide:true})
  t.after(()=>proc.stdin.end())
  const stream=createInterface({input:proc.stdout})[Symbol.asyncIterator]()
  const send=(method,params,id)=>proc.stdin.write(JSON.stringify({jsonrpc:'2.0',method,params,id})+'\n')
  const read=async()=>JSON.parse((await stream.next()).value)
  const invoke=(id,name,args={})=>send('tools/call',{name,arguments:{ticket,...args}},id)
  const data=r=>JSON.parse(r.result.content[0].text)
  send('initialize',{},1);await read();send('notifications/initialized')
  send('tools/list',{},2)
  const available=(await read()).result.tools
  assert.equal(available.length,19)
  assert.ok(available.some(t=>t.name==='together')&&available.some(t=>t.name==='room_decorate'))
  const schedule=available.find(t=>t.name==='room_routine')
  assert.equal(schedule.inputSchema.properties.steps.items.enum.length,15)
  invoke(33,'room_routine',{steps:['tea']})
  assert.equal(data(await read()).room,'unavailable')
  assert.ok(available.some(t=>t.name==='room_status'))
  invoke(32,'room_status',{})
  assert.equal(data(await read()).scene.mode,'unknown')
  assert.ok(available.some(t=>t.name==='room_act'))
  invoke(31,'room_act',{action:'wave'})
  assert.equal(data(await read()).room,'queued')
  assert.equal((await request('room')).actions[0].action,'wave')
  for(const name of ['chat_detail','chat_unread','chat_mark_read'])assert.ok(available.some(t=>t.name===name))
  assert.ok(available.some(tool=>tool.name==='sticker_collect'))
  assert.equal(available.find(t=>t.name==='chat_wait').inputSchema.properties.timeoutMs.maximum,600000)
  invoke(30,'chat_wait',{after:1,timeoutMs:600001})
  assert.equal((await read()).result.isError,true)
  invoke(3,'chat_wait',{after:1,timeoutMs:600000})
  for(let i=0;i<20;i++){
    invoke(4,'presence_status')
    const status=await read()
    assert.equal(status.id,4)
    if(data(status).waiting)break
    assert.ok(i<19)
  }
  invoke(5,'interaction_perform',{action:'抱抱',roomAction:'approach'})
  assert.equal(data(await read()).status,'replied')
  await request('messages',{requestId:'another-phone-id',action:'摸头'})
  const wake=await read()
  assert.equal(wake.id,3)
  assert.equal(data(wake).arrived,true)
  assert.equal(data(wake).delivery,'inline')
  assert.match(data(wake).currentTime,/【当前时间】\d{4}-\d\d-\d\d 星期. \d\d:\d\d:\d\d/)
  assert.equal(data(wake).messages[0].action,'摸头')
  assert.notEqual(data(wake).ticket,ticket)
  assert.equal(sent.length,1)
  invoke(6,'interaction_status')
  assert.deepEqual(data(await read()).events.map(e=>e.action),['抱抱','摸头'])
  invoke(7,'chat_history',{limit:2})
  const history=data(await read())
  assert.equal(history.events.length,2)
  assert.ok(!JSON.stringify(history).includes(ticket))
  invoke(8,'chat_send',{text:'重复'})
  assert.equal((await read()).result.isError,true)
  invoke(9,'chat_wait',{after:history.cursor,timeoutMs:10})
  const expiredWait=data(await read())
  assert.equal(expiredWait.arrived,false)
  assert.equal(expiredWait.wait.limitMs,10)
  assert.equal(expiredWait.wait.maxMs,600000)
  invoke(10,'chat_send',{ticket:data(wake).ticket,text:'收到',roomAction:'sit',waitMs:3000})
  for(let i=0;i<30;i++){
    const latest=await request('events?latest=1')
    if(latest.presence==='waiting')break
    assert.ok(i<29)
    await new Promise(r=>setTimeout(r,10))
  }
  await request('messages',{requestId:'another-reply-id',text:'继续'})
  const next=data(await read())
  assert.equal(next.messages[0].text,'继续')
  assert.deepEqual((await request('room')).actions.map(r=>r.action),['wave','approach','sit'])
  assert.equal(sent.length,1)
  invoke(11,'chat_send',{ticket:next.ticket,text:'好'})
  assert.equal(data(await read()).status,'replied')
  assert.equal((await request('query',{ticket:'0'.repeat(48),op:'chat_history'},config.toolKey)).status,403)
  assert.equal((await request('query',{ticket,op:'chat_history'})).status,401)
})
test('proactive defaults off, retries persist, mismatches and wrong credentials denied',async t=>{
  const {request,restart,config,store}=await setup(t)
  const p={op:'chat_initiate',messageId:'proactive-0001',text:'在吗'}
  const send=body=>request('reply',body,config.toolKey)
  assert.equal((await send(p)).status,403)
  config.allowProactive=true
  await restart()
  assert.equal((await request('reply',p)).status,401)
  assert.equal((await send(p)).status,'sent')
  await restart()
  assert.equal((await send(p)).duplicate,true)
  assert.equal((await send({...p,text:'changed'})).status,409)
  assert.equal((await send({...p,messageId:'proactive-0002'})).status,429)
  assert.equal((await request('events')).events.length,1)
  store.change([],{id:null,revision:1})
  assert.equal((await send(p)).status,409)
})
test('bad quotes and malformed batches never partially commit',async t=>{
  const {request,sent,config,restart}=await setup(t)
  assert.equal((await request('messages',{...message,replyTo:999})).status,409)
  assert.equal(sent.length,0)
  await request('messages',message)
  const ticket=sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const payload={ticket,text:'A',action:'抱抱',replyTo:1,additional:['B','C']}
  const reply=body=>request('reply',body,config.toolKey)
  assert.equal((await reply({...payload,replyTo:10})).status,409)
  for(const additional of [['B',''],Array(6).fill('B'),['x'.repeat(8000)]]){
    assert.equal((await reply({...payload,additional})).status,400)
  }
  assert.equal((await request('events')).events.length,1)
  assert.equal((await reply(payload)).count,3)
  await restart()
  assert.equal((await reply(payload)).duplicate,true)
  const page=await request('events?after=1')
  assert.deepEqual(page.events.map(e=>e.text),['A','B','C'])
  assert.deepEqual(page.events.map(e=>e.action),['抱抱',undefined,undefined])
  assert.equal(page.events[0].quoted.text,message.text)
  assert.equal(page.events[1].quoted,undefined)
  await request('messages',{...message,requestId:'phone-next-001',replyTo:4})
  assert.match(sent[1].content[0].text,/"quoted":\{"seq":4,"kind":"agent","text":"C"/)
})



const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=','base64')
test('0.32 photo groups share one receipt, prompt, durable record and scoped album',async t=>{
  const a=await setup(t)
  const imageIds=[]
  for(let i=0;i<3;i++)imageIds.push((await (await mediaClient(a).upload(Buffer.concat([png,Buffer.from([i])]))).json()).id)
  const staged=imageIds.pop()
  const req={...message,imageIds}
  assert.equal((await a.request('gallery',req)).status,'queued')
  assert.equal((await a.request('gallery',req)).duplicate,true)
  assert.equal((await a.request('gallery',{...req,imageIds:[...imageIds].reverse()})).status,409)
  assert.equal((await a.request('gallery',{...req,imageIds:[staged]})).status,400)
  assert.equal(a.sent.length,1)
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const rpc=x=>a.request('query',{op:'together',ticket,...x},a.config.toolKey)
  assert.equal((await rpc({verb:'add',type:'photo',mediaId:staged})).status,404)
  assert.equal((await rpc({verb:'add',type:'photo',mediaId:imageIds[1]})).saved,true)
  assert.equal((await rpc({verb:'status',text:'看云'})).saved,true)
  const add={verb:'add',type:'date',date:'2028-02-29',text:'闰年',requestId:'date-example-01'}
  assert.equal((await a.request('life',{...add,date:'2027-02-29'})).status,400)
  assert.equal((await a.request('life',add)).items.length,2)
  assert.equal((await a.request('life',add)).items.length,2)
  assert.equal((await a.request('life',{verb:'comment',text:'nice',id:1})).items[1].comments.length,1)
  assert.equal((await a.request('life',{verb:'remove',id:1})).status,400)
  assert.equal((await a.request('life',{verb:'react',seq:1,emoji:'✨'})).reactions.length,1)
  assert.equal((await rpc({verb:'react',seq:1,emoji:'❤️'})).saved,true)
  assert.equal((await rpc({verb:'react',seq:100,emoji:'✨'})).status,400)
  await a.restart()
  const life=await a.request('life',{})
  assert.equal(life.reactions.length,2)
  assert.equal(life.status,'看云')
  const page=await a.request('events?after=0')
  assert.equal(page.events.length,1)
  assert.deepEqual(page.events[0].images.map(e=>e.id),imageIds)
  const {backup,restore}=await import('../plugin/snapshot.js')
  const parent=fs.mkdtempSync(path.join(os.tmpdir(),'wn-life-export-'))
  t.after(()=>fs.rmSync(parent,{recursive:true,force:true}))
  await a.stop()
  const root=path.dirname(a.file)
  const backupDir=backup(root,parent,parent)
  assert.equal(backupDir.media,2)
  const restored=restore(backupDir.dir,parent,'new-home')
  const side=fs.readdirSync(restored.dir).find(n=>n.endsWith('.life'))
  assert.deepEqual(JSON.parse(fs.readFileSync(path.join(restored.dir,side))).items,life.items)
  await a.restart()
  assert.equal(a.sent.length,1)
})
test('0.32 room decoration needs current consent, active room and matching revision',async t=>{
  const {request,config,sent}=await setup(t)
  await request('messages',message)
  const ticket=sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const rpc=extra=>request('query',{op:'room_decorate',ticket,item:'床',x:1,z:1,angle:90,revision:5,...extra},config.toolKey)
  const scene={mode:'open',night:true,size:[0,0],pose:'standing',action:'idle',
    items:Array.from({length:9},()=>[0,0,0]),day:[0,0,0,0,0,0,0,0,0,0],space:[0,5,[],[],[]]}
  const phone=receipts=>request('room',{scene,life:1,receipts})
  await phone()
  assert.equal((await rpc()).status,409)
  scene.decorate=true;await phone()
  assert.equal((await rpc({item:'你'})).status,400)
  assert.equal((await rpc({revision:4})).status,409)
  assert.equal((await rpc()).result,'queued')
  const act=(await phone()).actions[0]
  assert.equal(act.routine.movement.angle,90)
  assert.equal((await phone([{id:act.id,result:'blocked'}])).actions.length,0)
  assert.equal(sent.length,1)
})
function mediaClient({file,config}){
  const url='http://127.0.0.1:'+JSON.parse(fs.readFileSync(file)).port+'/v1/media'
  const auth={authorization:'Bearer '+config.phoneKey}
  return {
    upload:(body,mime='image/png',sticker=false)=>fetch(url,{method:'POST',headers:{...auth,'content-type':mime,...(sticker?{'x-sticker':'1'}:{})},body}),
    get:(id,headers={})=>fetch(url+'/'+id,{headers:{...auth,...headers}})
  }
}
test('agent can collect shared images without changing a phone label or accessing a staged upload',async t=>{
  const a=await setup(t)
  const {id}=await (await mediaClient(a).upload(png)).json()
  await a.request('messages',message)
  const collect=()=>a.request('query',{op:'sticker_collect',ticket:a.sent.at(-1).content[0].text.match(/[a-f0-9]{48}/)[0],mediaId:id,label:'开心'},a.config.toolKey)
  assert.equal((await collect()).status,404)
  await a.request('messages',{...message,requestId:'picture-222222',mediaId:id})
  assert.equal((await collect()).saved,true)
  await a.request('stickers',{id,label:'原来的名字'})
  assert.equal((await collect()).unchanged,true)
  assert.equal((await a.request('stickers')).items[0].label,'原来的名字')
})
test('shared favorites keep original image references per collector and tags locate the right reaction',async t=>{
  const a=await setup(t)
  const {id}=await (await mediaClient(a).upload(png)).json()
  await a.request('messages',{...message,mediaId:id,text:'[图片]'})
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const tool=args=>a.request('query',{ticket,...args},a.config.toolKey)
  await a.request('favorites',{action:'save',seq:1,reason:'记得这张'})
  await tool({op:'favorite',action:'save',seq:1,reason:'很可爱'})
  await a.request('stickers',{id,label:'猫猫',tags:['贴贴']})
  await tool({op:'sticker_collect',mediaId:id,label:'猫',tags:['贴贴','晚安']})
  await a.restart()
  const stars=await tool({op:'favorite',action:'list'})
  assert.equal(stars.total,2)
  assert.equal(stars.items[0].message.attachment.id,id)
  await tool({op:'favorite',action:'remove',seq:1})
  assert.equal((await a.request('favorites',{action:'list'})).items[0].by,'user')
  const matches=await tool({op:'sticker_list',tags:['晚安']})
  assert.equal(matches.items[0].label,'猫猫')
  assert.deepEqual(matches.items[0].tags,['贴贴','晚安'])
  assert.equal((await tool({op:'sticker_list',tags:['生气']})).total,0)
  assert.equal((await tool({op:'sticker_list',tags:[null]})).status,400)
  assert.equal((await a.request('reply',{ticket,mediaId:matches.items[0].id},a.config.toolKey)).status,'replied')
  assert.equal((await tool({op:'sticker_list',tags:['贴贴']})).items[0].lastUsed,2)
})
test('agent can annotate a library sticker before first send without exposing private hints to phone',async t=>{
  const a=await setup(t)
  const {id}=await (await mediaClient(a).upload(png)).json()
  await a.request('stickers',{id,label:'鲸鱼'})
  await a.request('messages',message)
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const args={ticket,mediaId:id,label:'不覆盖',usage:'晚自习回来时打气'}
  assert.equal(JSON.parse((await invokeMcp(t,a.file,'sticker_collect',args)).text).saved,true)
  const collect=usage=>a.request('query',{...args,op:'sticker_collect',usage},a.config.toolKey)
  assert.equal((await collect(args.usage)).unchanged,true)
  assert.equal((await collect(ticket)).status,400)
  assert.equal((await a.request('stickers')).items[0].label,'鲸鱼')
  await a.request('stickers',{id,label:'小鲸鱼',hints:'覆盖'})
  assert.ok(!JSON.stringify(await a.request('stickers')).includes('晚自习'))
  await a.restart()
  const list=await a.request('query',{ticket,op:'sticker_list',tags:['晚自习']},a.config.toolKey)
  assert.equal(list.items[0].label,'小鲸鱼')
  assert.equal(list.items[0].hints,args.usage)
})
test('media scope, integrity, sharing and sticker lifecycle',async t=>{
  const a=await setup(t),b=await setup(t)
  const {upload,get}=mediaClient(a)
  const media=await (await upload(png)).json()
  const {id}=media
  assert.equal((await (await upload(png)).json()).id,id)
  assert.equal((await upload(png,'audio/wav')).status,415)
  assert.equal((await get(id,{authorization:'Bearer '+a.config.toolKey})).status,401)
  assert.equal((await mediaClient(b).get(id)).status,404)
  assert.deepEqual(Buffer.from(await (await get(id)).arrayBuffer()),png)
  await a.request('messages',message)
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const preview=()=>a.request('query',{ticket,op:'media_view',mediaId:id},a.config.toolKey)
  assert.equal((await preview()).status,404)
  for(const label of ['早呀','晚安'])await a.request('stickers',{id,label})
  const list=await a.request('query',{ticket,op:'sticker_list'},a.config.toolKey)
  assert.equal(list.items.length,1)
  assert.equal(list.items[0].label,'晚安')
  assert.equal((await preview()).content.data,png.toString('base64'))
  assert.deepEqual(await previewMcp(t,a.file,ticket,id),{type:'image',mimeType:'image/png',data:png.toString('base64')})
  assert.equal((await a.request('reply',{ticket,mediaId:id},a.config.toolKey)).status,'replied')
  await a.request('stickers',{id,remove:true})
  await a.restart()
  assert.deepEqual((await a.request('stickers')).items,[])
  assert.equal((await a.request('events')).events[1].attachment.id,id)
})
test('voice-only delivery, partial audio and model preview',async t=>{
  const a=await setup(t)
  const {upload,get}=mediaClient(a)
  const wav=Buffer.alloc(1644)
  wav.write('RIFF');wav.writeUInt32LE(1636,4);wav.write('WAVEfmt ',8);wav.writeUInt32LE(16,16)
  wav.writeUInt16LE(1,20);wav.writeUInt16LE(1,22);wav.writeUInt32LE(8000,24);wav.writeUInt32LE(16000,28)
  wav.writeUInt16LE(2,32);wav.writeUInt16LE(16,34);wav.write('data',36);wav.writeUInt32LE(1600,40)
  for(let i=0;i<800;i++)wav.writeInt16LE(Math.round(4000*Math.sin(i*.3456)),44+i*2)
  const {id}=await (await upload(wav,'audio/wav')).json()
  const partial=await get(id,{range:'bytes=44-87'})
  assert.equal(partial.status,206)
  assert.deepEqual(Buffer.from(await partial.arrayBuffer()),wav.subarray(44,88))
  assert.equal((await get(id,{range:'bytes=9999-'})).status,416)
  assert.equal((await a.request('stickers',{id,label:'bad'})).status,400)
  await a.request('messages',{requestId:message.requestId,mediaId:id})
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const result=await a.request('query',{ticket,op:'media_view',mediaId:id},a.config.toolKey)
  assert.equal(result.content.type,'audio')
  assert.deepEqual(await previewMcp(t,a.file,ticket,id),result.content)
  assert.equal(result.content.data,wav.toString('base64'))
})


async function previewMcp(t,file,ticket,mediaId){
  return invokeMcp(t,file,'media_view',{ticket,mediaId})
}
async function invokeMcp(t,file,name,args){
  const proc=spawn(process.execPath,[fileURLToPath(new URL('../plugin/mcp.mjs',import.meta.url)),file],{windowsHide:true,timeout:6000})
  t.after(()=>proc.stdin.end())
  const stream=createInterface({input:proc.stdout})[Symbol.asyncIterator]()
  function send(method,params,id){proc.stdin.write(JSON.stringify({jsonrpc:'2.0',id,method,params})+'\n')}
  send('initialize',{},1)
  await stream.next()
  send('notifications/initialized')
  send('tools/call',{name,arguments:args},2)
  const result=JSON.parse((await stream.next()).value).result
  assert.equal(result.isError,false)
  return result.content[0]
}

import http from 'node:http'
import {EventEmitter} from 'node:events'
import {synthesize,inspectGeneration} from '../plugin/generation.js'

async function generateTest(t,generation){
  const a=await setup(t)
  a.config.generation=generation
  await a.restart()
  await a.request('messages',message)
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const query=(op,args={})=>a.request('query',{ticket,op,...args},a.config.toolKey)
  async function wait(jobId){
    for(let i=0;i<120;i++){
      const result=await query('generation_status',{jobId})
      if(result.state!=='running')return result
      await new Promise(done=>setTimeout(done,100))
    }
    assert.fail('timeout')
  }
  return {a,query,wait,reply:args=>a.request('reply',{ticket,...args},a.config.toolKey)}
}

test('local Windows voice generates a playable WAV and sends only on demand',{skip:process.platform!=='win32'},async t=>{
  const {a,query,wait,reply}=await generateTest(t,{voice:{provider:'windows'}})
  const {jobId}=await query('voice_create',{text:'你好，今天是晴天。'})
  const result=await wait(jobId)
  assert.equal(result.state,'ready',JSON.stringify(result))
  assert.ok(result.size>10000)
  assert.equal((await a.request('events')).events.length,1)
  assert.equal((await reply({mediaId:result.mediaId,action:'抱抱'})).status,'replied')
  assert.equal((await a.request('events')).events[1].attachment.mime,'audio/wav')
})

test('ComfyUI loopback, task isolation, deduplication, preview and sending',async t=>{
  let count=0,graph,release
  const allowed=new Promise(resolve=>{release=resolve})
  t.after(()=>release())
  const server=http.createServer(async(req,res)=>{
    if(req.url==='/prompt'){
      let body=''
      for await(const c of req)body+=c
      graph=JSON.parse(body).prompt
      await allowed
      count++
      return res.end('{"prompt_id":"abc"}')
    }
    if(req.url==='/history/abc')return res.end(JSON.stringify({abc:{outputs:{7:{images:[{filename:'lab.png',type:'temp',subfolder:''}]}}}}))
    if(req.url==='/view?filename=lab.png&type=temp')return res.end(png)
    res.writeHead(404).end()
  })
  server.listen(0,'127.0.0.1')
  await once(server,'listening')
  t.after(()=>server.close())
  const {a,query,wait,reply}=await generateTest(t,{image:{provider:'comfyui',port:server.address().port,checkpoint:'lab'}})
  const create=()=>query('image_create',{prompt:'snow'})
  const {jobId}=await create()
  try{
    assert.equal((await create()).jobId,jobId)
    assert.equal((await a.request('events?latest=1')).presence,'image')
  }finally{release()}
  const {mediaId,state}=await wait(jobId)
  assert.notEqual((await a.request('events')).presence,'image')
  assert.equal(state,'ready')
  assert.equal(count,1)
  assert.equal(graph[2].inputs.text,'snow')
  assert.equal(graph[7].class_type,'PreviewImage')
  assert.equal((await query('media_view',{mediaId})).content.data,png.toString('base64'))
  await a.request('messages',{...message,requestId:'client-other-1234'})
  const ticket=a.sent[1].content[0].text.match(/[a-f0-9]{48}/)[0]
  assert.equal((await query('generation_status',{jobId,ticket})).status,404)
  assert.equal((await reply({mediaId,text:'雪'})).status,'replied')
})
test('local diagnostics never submit a task, LoRA reaches both encoders and sampler only from settings',async t=>{
  let graph
  const server=http.createServer(async(req,res)=>{
    if(req.url==='/object_info/CheckpointLoaderSimple')
      return res.end(JSON.stringify({CheckpointLoaderSimple:{input:{required:{ckpt_name:[['base']]}}}}))
    if(req.url==='/object_info/LoraLoader')
      return res.end(JSON.stringify({LoraLoader:{input:{required:{lora_name:['COMBO',{options:['local.safetensors']}]}}}}))
    if(req.url==='/prompt'){
      let body=''
      for await(const c of req)body+=c
      graph=JSON.parse(body).prompt
      res.writeHead(400)
      return res.end('private exception, do not expose')
    }
    res.writeHead(404).end()
  })
  server.listen(0,'127.0.0.1')
  await once(server,'listening')
  t.after(()=>server.close())
  const image={provider:'comfyui',port:server.address().port,checkpoint:'base',lora:'local.safetensors',strength:.6}
  assert.match((await inspectGeneration({image})).image,/已找到模型和 LoRA/)
  assert.match((await inspectGeneration({image:{...image,lora:'missing'}})).image,/未列出指定 LoRA/)
  assert.match((await inspectGeneration({image:{...image,lora:'../unsafe'}})).image,/请检查 LoRA/)
  assert.match((await inspectGeneration({image:{...image,strength:9}})).image,/强度/)
  assert.equal(graph,undefined)
  const {query,wait}=await generateTest(t,{image})
  const job=await query('image_create',{prompt:'test',lora:'not-configured'})
  const result=await wait(job.jobId)
  assert.equal(result.state,'failed')
  assert.match(result.error,/拒绝任务/)
  assert.doesNotMatch(result.error,/private/)
  assert.equal(graph[8].inputs.lora_name,image.lora)
  assert.equal(graph[8].inputs.strength_model,.6)
  assert.deepEqual(graph[2].inputs.clip,['8',1])
  assert.deepEqual(graph[3].inputs.clip,['8',1])
  assert.deepEqual(graph[5].inputs.model,['8',0])
})
test('disabled generators, invalid input and failed jobs preserve the text reply',async t=>{
  const {query,wait,reply}=await generateTest(t,{image:{provider:'comfyui',port:0,checkpoint:'lab'}})
  assert.equal((await query('voice_create',{text:'test'})).status,403)
  assert.equal((await query('image_create',{prompt:'  '})).status,400)
  assert.equal((await query('image_create',{ticket:'bad',prompt:'a'})).status,403)
  assert.equal((await wait((await query('image_create',{prompt:'test'})).jobId)).state,'failed')
  assert.equal((await reply({text:'好'})).status,'replied')
})
test('private voice-only MCP keeps image tools disabled',async t=>{
  const home=fs.mkdtempSync(path.join(os.tmpdir(),'wn-only-voice-'))
  t.after(()=>fs.rmSync(home,{recursive:true,force:true}))
  const dir=path.join(home,'.whalenest','media')
  fs.mkdirSync(dir,{recursive:true})
  fs.writeFileSync(path.join(dir,'profile.json'),JSON.stringify({voice:{provider:'qwen',voice:'fixture'},image:{provider:'comfyui',checkpoint:'fixture'}}))
  const config=path.join(home,'transport.json')
  fs.writeFileSync(config,JSON.stringify({generation:{privateProfile:true,voiceOnly:true},enabled:true,toolKey:'a'.repeat(64),port:12345}))
  const proc=spawn(process.execPath,['plugin/mcp.mjs',config],{env:{...process.env,USERPROFILE:home,HOME:home},windowsHide:true,timeout:8000})
  const exit=once(proc,'close')
  const lines=createInterface({input:proc.stdout})
  proc.stdin.end(['initialize','notifications/initialized','tools/list'].map((method,id)=>JSON.stringify({method,jsonrpc:'2.0',id,params:{}})).join('\n')+'\n')
  let names=[]
  for await(const line of lines){
    const msg=JSON.parse(line)
    if(msg.id===2)names=msg.result.tools.map(t=>t.name)
  }
  assert.equal((await exit)[0],0)
  assert.ok(names.includes('voice_create')&&names.includes('generation_status'))
  assert.ok(!names.includes('image_create')&&!names.includes('image_references'))
  const profile=JSON.parse(fs.readFileSync(path.join(dir,'profile.json')))
  profile.image.references=[{name:'sample',tags:'solo',identity:'person'}]
  fs.writeFileSync(path.join(dir,'profile.json'),JSON.stringify(profile))
  fs.writeFileSync(config,JSON.stringify({generation:{privateProfile:true,singleOnly:true},enabled:true,toolKey:'a'.repeat(64),port:12345}))
  const single=spawn(process.execPath,['plugin/mcp.mjs',config],{env:{...process.env,USERPROFILE:home,HOME:home},windowsHide:true,timeout:8000})
  const done=once(single,'close')
  const replies=createInterface({input:single.stdout})
  single.stdin.end(['initialize','notifications/initialized','tools/list'].map((method,id)=>JSON.stringify({method,jsonrpc:'2.0',id,params:{}})).join('\n')+'\n')
  let tools=[]
  for await(const line of replies){
    const msg=JSON.parse(line)
    if(msg.id===2)tools=msg.result.tools
  }
  assert.equal((await done)[0],0)
  assert.ok(tools.some(t=>t.name==='image_references')&&tools.some(t=>t.name==='voice_create'))
  const fields=tools.find(t=>t.name==='image_create').inputSchema.properties
  assert.ok(fields.reference&&fields.changeOutfit&&!fields.reference2&&!fields.changeOutfit2)
})

test('Qwen mock duplex protocol, binary audio and failure',async()=>{
  for(const ok of [true,false]){
    const socket=new EventEmitter(),sent=[]
    socket.send=s=>sent.push(JSON.parse(s))
    socket.terminate=()=>{}
    const result=synthesize(socket,'model','voice','你好',new AbortController().signal)
    socket.emit('open')
    const event=event=>socket.emit('message',JSON.stringify({header:{event,task_id:sent[0].header.task_id}}),false)
    event('task-started')
    assert.deepEqual(sent.map(s=>s.header.action),['run-task','continue-task','finish-task'])
    assert.equal(sent[1].payload.input.text,'你好')
    socket.emit('message',Buffer.from('ab'),true)
    socket.emit('message',Buffer.from('cd'),true)
    event(ok?'task-finished':'task-failed')
    if(ok)assert.equal((await result).toString(),'abcd')
    else await assert.rejects(result)
  }
})
import {startLab} from './usb-lab.mjs'
test('Android local demo media and sticker state',{skip:!process.env.WN_JAVA_CP},async()=>{
  const child=spawn(process.env.WN_JAVA,['-cp',process.env.WN_JAVA_CP,'home.channel.DemoSmoke'],{windowsHide:true,stdio:'inherit'})
  assert.equal((await once(child,'exit'))[0],0)
})
test('USB lab server echoes attachments and actions to Java',{skip:!process.env.WN_JAVA_CP},async t=>{
  const {server,phoneKey}=await startLab()
  t.after(()=>server.close())
  const child=spawn(process.env.WN_JAVA,['-cp',process.env.WN_JAVA_CP,'PhoneSmoke',String(server.address().port),'usb'],{windowsHide:true,stdio:['pipe','ignore','inherit']})
  child.stdin.end(phoneKey+'\n')
  assert.equal((await once(child,'exit'))[0],0)
})

import {journal} from '../plugin/journal.js'
import {profiles,defaults} from '../plugin/settings.js'
const sample={kind:'memory',key:'sea-1',title:'周末',text:'去看蓝色的海',version:0}
test('MCP can archive and reopen a single note without publishing it',async t=>{
  const a=await setup(t,{journal:true})
  await a.request('messages',message)
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const args={ticket,kind:'notes',key:sample.key,version:1,stateVersion:0,archived:true}
  await invokeMcp(t,a.file,'record_write',{ticket,...sample,kind:'notes'})
  assert.equal(JSON.parse((await invokeMcp(t,a.file,'record_archive',args)).text).archived,true)
  await a.restart()
  const list=await invokeMcp(t,a.file,'record_search',{ticket,kind:'notes',archived:true})
  assert.equal(JSON.parse(list.text).items[0].preview,sample.text)
  const restore=await invokeMcp(t,a.file,'record_archive',{...args,stateVersion:1,archived:false})
  assert.equal(JSON.parse(restore.text).archived,false)
  assert.equal((await a.request('events')).events.length,1)
})
test('MCP journal persists across restart and does not leak into chat or consume a reply',async t=>{
  const a=await setup(t,{journal:true})
  await a.request('messages',message)
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const write={ticket,...sample}
  const r=await invokeMcp(t,a.file,'record_write',write)
  assert.equal(JSON.parse(r.text).version,1)
  const query=(op,extra={})=>a.request('query',{op,ticket,kind:'memory',...extra},a.config.toolKey)
  assert.equal((await query('record_write',sample)).unchanged,true)
  assert.equal((await query('record_search',{ticket:'bogus'})).status,403)
  assert.equal((await a.request('query',{ticket,op:'record_search',kind:'memory'})).status,401)
  await a.restart()
  assert.equal((await query('record_search',{query:'蓝色'})).total,1)
  assert.equal((await query('record_read',{key:sample.key})).text,sample.text)
  assert.equal((await a.request('reply',{ticket,text:'好'},a.config.toolKey)).status,'replied')
  assert.ok(!JSON.stringify(await a.request('events')).includes(sample.text))
  a.store.change([],{id:null,revision:1})
  assert.equal((await query('record_search')).status,409)
})
test('journals are disabled by default and reject arbitrary paths',async t=>{
  const a=await setup(t)
  await a.request('messages',message)
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  assert.equal((await a.request('query',{op:'record_write',ticket,...sample},a.config.toolKey)).status,403)
  const run=journal(path.dirname(a.file),'A')
  for(const extra of [{key:'../bad'},{kind:'../bad'},{text:'  '},{title:'x'.repeat(101)},{version:-1}]){
    assert.throws(()=>run({op:'record_write',...sample,...extra}),{status:400})
  }
})
test('shared custom folders isolate sessions and categories, preserve files and fail closed on corruption',async t=>{
  const dir=path.dirname((await setup(t)).file)
  const config={...defaults}
  for(const kind of ['memory','diary','notes']){
    config[kind]=path.join(dir,kind)
    fs.mkdirSync(config[kind])
    fs.writeFileSync(path.join(config[kind],'old.md'),'untouched')
  }
  for(const id of ['A','B'])profiles(dir).save(id,0,config)
  const a=journal(dir,'A'),b=journal(dir,'B')
  for(const kind of ['memory','diary','notes']){
    a({op:'record_write',...sample,kind,text:kind})
    assert.equal(b({op:'record_search',kind}).total,0)
    assert.equal(a({op:'record_read',kind,key:sample.key}).text,kind)
    assert.equal(fs.readFileSync(path.join(config[kind],'old.md'),'utf8'),'untouched')
  }
  const file=path.join(config.memory,fs.readdirSync(config.memory).find(f=>f.endsWith('.json')))
  const malformed=JSON.parse(fs.readFileSync(file))
  malformed.rows[0].version=2
  fs.writeFileSync(file,JSON.stringify(malformed))
  assert.throws(()=>a({op:'record_search',kind:'memory'}),{status:409})
  fs.writeFileSync(file,'broken')
  assert.throws(()=>a({op:'record_write',...sample}),{status:409})
  assert.equal(fs.readFileSync(file,'utf8'),'broken')
  fs.renameSync(config.notes,config.notes+'-moved')
  assert.throws(()=>a({op:'record_write',...sample,kind:'notes'}),{status:409})
})
test('versioned edits retain last record, reject stale writes, search by date and page',async t=>{
  const run=journal(path.dirname((await setup(t)).file),'A')
  const write=extra=>run({op:'record_write',...sample,...extra})
  write({})
  write({key:'sea-2'})
  assert.equal(write({version:1,text:'看月亮'}).version,2)
  assert.throws(()=>write({version:1,text:'过时'}),{status:409})
  assert.equal(run({op:'record_read',kind:'memory',key:sample.key,previous:true}).text,sample.text)
  const page=run({op:'record_search',kind:'memory',limit:1})
  assert.equal(page.total,2)
  assert.equal(page.items[0].key,sample.key)
  assert.equal(run({op:'record_search',kind:'memory',date:page.items[0].date,offset:1}).items[0].key,'sea-2')
})
test('character evolution requires consent, preserves identity, directory privacy and rollback',async t=>{
  const dir=path.dirname((await setup(t)).file)
  const p=profiles(dir),run=journal(dir,'A')
  const change={op:'character_evolve',version:1,personality:'安静'}
  assert.throws(()=>run(change),{status:403})
  p.save('A',0,{...defaults,identity:'测试角色',personality:'开朗',evolve:true,memory:dir})
  assert.throws(()=>run({...change,identity:'覆盖'}),{status:400})
  assert.equal(run(change).version,2)
  assert.equal(run(change).unchanged,true)
  assert.throws(()=>run({...change,personality:'冲突'}),{status:409})
  const card=run({op:'character_read'})
  assert.equal(card.identity,'测试角色')
  assert.equal(card.personality,'安静')
  assert.equal(card.memory,undefined)
  assert.equal(p.read('A').previous.personality,'开朗')
  p.save('A',2,{...p.read('A').values,evolve:false})
  assert.throws(()=>run({...change,version:3}),{status:403})
})
import {quietNow,rhythmOdds} from '../plugin/wake.js'

async function wakeLab(t,extra={},initial=new Date(2026,10,18,12).getTime(),random){
  let time=initial
  const a=await setup(t,{scheduler:true,allowProactive:true,journal:true},()=>time,random)
  a.agent.status='idle'
  const profile=profiles(path.dirname(a.file))
  function change(delta){
    const old=profile.read('sandbox')
    profile.save('sandbox',old.version,{...old.values,...delta})
    a.scheduler().tick()
  }
  change({wake:true,minutes:10,limit:3,...extra})
  const advance=minutes=>{time+=minutes*60000;a.scheduler().tick()}
  const token=()=>a.sent.at(-1).content[0].text.match(/[a-f0-9]{48}/)[0]
  const send=(messageId,text='想去散步吗')=>a.request('reply',{op:'chat_initiate',messageId,text},a.config.toolKey)
  const rest=(ticket,minutes)=>a.request('query',{op:'wake_rest',ticket,minutes},a.config.toolKey)
  const advanceTo=ms=>{assert.ok(ms>=time);time=ms;a.scheduler().tick()}
  return {...a,change,advance,advanceTo,token,send,rest,status:()=>a.request('wake')}
}

test('fortnight: idle rhythm, private recall and sticker rotation across history blocks and restarts',{timeout:90000},async t=>{
  const minute=60000,day=1440*minute,start=new Date(2026,0,5).getTime()
  let seed=20261223
  const random=()=>((seed=(Math.imul(seed,1664525)+1013904223)>>>0)/4294967296)
  const a=await wakeLab(t,{natural:true,quiet:false,limit:20},start,random)
  const state=()=>a.scheduler().status()
  const query=(op,fields={})=>a.request('query',{op,ticket:a.token(),...fields},a.config.toolKey)
  const shelf=[]
  for(let i=0;i<4;i++){
    const {id}=await (await mediaClient(a).upload(Buffer.concat([png,Buffer.from([i])]))).json()
    assert.ok((await a.request('stickers',{id,label:'月亮'+i,tags:[i===3?'初见':'晚安']})).saved)
    shelf.push(id)
  }
  const stats={checks:0,active:0,miss:0,nightChecks:0,opportunities:0,initiated:0,quietNotes:0,rest:0,
    incoming:0,stickers:0,recalls:0,restarts:0,maxDaily:0}
  const title='虚构的灯塔',key='fortnight',kind='memory'
  const text='海岸'.repeat(130)+'白帆停在北岸'
  let lastUser=0,previousCheck=start,previousSticker,phoneTicket
  const rotation=new Set()
  const scheduled=[]
  for(let d=0;d<14;d++){
    for(const base of [8*60,13*60,21*60]){
      for(let j=0;j<7;j++)scheduled.push(start+d*day+(base+j*3)*minute)
    }
  }
  const end=start+14*day
  for(let count=0;count<1000;count++){
    const {chat,notes}=state().rhythm
    const ms=Math.min(chat,notes,scheduled[0]??Infinity)
    if(ms>=end)break
    const before=a.sent.length
    a.advanceTo(ms)
    const s=state()
    assert.ok(s.used<=20)
    stats.maxDaily=Math.max(stats.maxDaily,s.used)
    if(chat===ms){
      assert.ok(ms-previousCheck>=120*minute&&ms-previousCheck<180*minute)
      previousCheck=ms
      stats.checks++
      const h=new Date(ms).getHours()
      if(h>=23||h<8)stats.nightChecks++
      if(s.rhythm.decision==='active')stats.active++
      if(s.rhythm.decision==='miss')stats.miss++
      if(ms-lastUser<30*minute)assert.notEqual(s.rhythm.decision,'selected')
    }
    assert.ok(a.sent.length<=before+1)
    if(a.sent.length>before){
      const e=s.rhythm.history[0]
      assert.equal(e.at,ms)
      if(e.kind==='notes'){
        stats.quietNotes++
        assert.equal((await a.send(a.token())).status,403)
      }else{
        assert.ok(ms-lastUser>=30*minute)
        // Deterministic test actor: these choices are not predictions of a real model.
        stats.opportunities++
        if(stats.opportunities%3===1){
          assert.equal((await a.send(a.token())).status,'sent')
          stats.initiated++
        }else{
          const pause=stats.opportunities%3===2?60:0
          assert.equal((await a.rest(a.token(),pause)).outcome,pause?'rest':'skipped')
          if(pause)stats.rest++
        }
      }
    }
    if(scheduled[0]!==ms)continue
    scheduled.shift()
    lastUser=ms
    const i=stats.incoming++
    assert.equal((await a.request('messages',{requestId:'fortnight-phone-'+i,text:'测试来信 '+i})).status,'queued')
    phoneTicket=a.token()
    if(i===0){
      assert.equal((await query('record_write',{key,kind,title,text,version:0})).version,1)
    }else if(i%21===0){
      const found=await query('record_search',{kind,query:'白帆',date:'2026-01-05'})
      assert.equal(found.total,1)
      assert.match(found.items[0].preview,/白帆停在北岸/)
      assert.equal((await query('record_read',{kind,key:found.items[0].key})).text,text)
      stats.recalls++
    }
    let mediaId=i===0?shelf[3]:undefined
    if(mediaId)stats.stickers++
    if(i%21===20){
      const matches=await query('sticker_list',{tags:['晚安']})
      mediaId=matches.items[0].id
      assert.ok(shelf.includes(mediaId))
      assert.notEqual(mediaId,previousSticker)
      rotation.add(mediaId)
      if(i%63===62){assert.equal(rotation.size,3);rotation.clear()}
      previousSticker=mediaId
      stats.stickers++
    }
    assert.equal((await a.request('reply',{ticket:a.token(),text:'测试回复',mediaId},a.config.toolKey)).status,'replied')
    if(i%42===41){
      const plan=state().rhythm
      await a.restart()
      stats.restarts++
      assert.deepEqual(state().rhythm,plan)
    }
  }
  assert.equal(scheduled.length,0)
  assert.equal(stats.recalls,13)
  assert.ok(stats.active>0&&stats.rest>0&&stats.initiated>0&&stats.miss>0&&stats.quietNotes>0&&stats.nightChecks>0)
  const latest=await a.request('history?limit=1')
  assert.equal(latest.cursor,2*stats.incoming+stats.initiated)
  assert.ok(latest.cursor>500)
  const early=(await a.request('history?before=12')).events.find(e=>e.attachment?.id===shelf[3])
  assert.ok(early)
  const remembered=await query('sticker_list',{tags:['初见'],ticket:phoneTicket})
  assert.equal(remembered.status,200)
  assert.equal(remembered.items[0].lastUsed,early.seq)
  t.diagnostic('fortnight '+JSON.stringify({...stats,events:latest.cursor}))
})

test('natural rhythm stacks local night, pending interest and recent reply factors',()=>{
  const at=h=>new Date(2026,10,18,h).getTime()
  for(const h of [23,0,7,8,22]){
    const ms=at(h),night=h>=23||h<8
    const rows=Array.from({length:5},()=>({kind:'agent',time:ms-1000}))
    assert.equal(rhythmOdds([],ms).probability,night?.35*.3:.35)
    assert.equal(rhythmOdds(rows,ms,ms+1).probability,.49*.5*(night?.3:1)*.3)
    assert.equal(rhythmOdds(rows,ms+3600000,ms).probability,rhythmOdds([],ms+3600000).probability)
  }
})

test('natural checks survive restart, never reroll a miss or a busy check, and never catch up in bursts',async t=>{
  const rolls=[.5,.36,0,0,0,0]
  const a=await wakeLab(t,{natural:true,skipNotes:true,quiet:false},undefined,()=>rolls.shift()??0)
  a.advance(149)
  await a.restart()
  a.advance(1)
  assert.equal((await a.status()).rhythm.decision,'miss')
  a.advance(119)
  a.agent.status='running'
  a.advance(1)
  assert.equal((await a.status()).rhythm.decision,'busy')
  a.agent.status='idle'
  a.advance(1)
  assert.equal(a.sent.length,0)
  a.advance(1440)
  a.advance(0)
  assert.equal(a.sent.length,1)
  assert.equal((await a.send(a.token())).status,'sent')
  a.change({natural:false})
  assert.equal((await a.status()).rhythm,undefined)
})

test('natural wake yields to private messages and respects the full idle window',async t=>{
  const a=await wakeLab(t,{natural:true,skipNotes:true},undefined,()=>0)
  a.advance(91)
  await a.request('messages',message)
  a.advance(29)
  assert.equal((await a.status()).rhythm.decision,'active')
  a.advance(90)
  await a.request('messages',{...message,requestId:'client-87654321'})
  a.advance(30)
  assert.equal(a.sent.length,3)
  const ticket=a.token()
  await a.request('messages',{...message,requestId:'client-11111111'})
  assert.equal((await a.send(ticket)).status,403)
})

test('local prompt time for autonomous and immediate phone delivery',async t=>{
  const a=await wakeLab(t,{natural:true,quiet:false},undefined,()=>0)
  a.advance(120)
  assert.ok(a.sent[0].content[0].text.includes('【当前时间】2026-11-18 星期三 14:00:00'))
  await a.request('messages',message)
  assert.ok(a.sent[1].content[0].text.includes('【当前时间】2026-11-18 星期三 14:00:00'))
})
test('silent notes defer while busy, allow journal writes and reject phone delivery',async t=>{
  const a=await wakeLab(t,{natural:true},undefined,()=>.9)
  a.agent.status='running'
  a.advance(180)
  assert.equal(a.sent.length,0)
  a.agent.status='idle'
  a.advance(5)
  assert.equal(a.sent.length,1)
  assert.ok(a.sent[0].content[0].text.includes('【当前时间】2026-11-18 星期三 15:05:00'))
  const ticket=a.token()
  assert.equal((await a.request('query',{op:'record_write',ticket,...sample},a.config.toolKey)).version,1)
  const archive=kind=>a.request('query',{op:'record_archive',ticket,kind,key:sample.key,version:1,stateVersion:0,archived:true},a.config.toolKey)
  assert.equal((await archive('memory')).status,403)
  assert.equal((await a.request('query',{op:'record_write',ticket,...sample,kind:'notes'},a.config.toolKey)).version,1)
  assert.equal((await archive('notes')).archived,true)
  assert.equal((await a.send(ticket)).status,403)
  assert.equal((await a.request('events')).events.length,0)
  a.advance(179)
  assert.equal(a.sent.length,1)
  a.advance(1)
  assert.equal(a.sent.length,2)
})

test('pending interest changes odds without bringing the scheduled check forward',async t=>{
  const a=await wakeLab(t,{natural:true,skipNotes:true},undefined,()=>.4)
  const planned=(await a.status()).rhythm.chat
  a.advance(60)
  await a.request('messages',message)
  const ticket=a.token()
  const result=await a.request('query',{op:'wake_interest',ticket},a.config.toolKey)
  assert.ok(result.interestUntil)
  assert.equal((await a.status()).rhythm.chat,planned)
  a.advance(84)
  assert.equal(a.sent.length,2)
  assert.equal((await a.status()).rhythm.probability,.49)
  await a.rest(a.token(),180)
  a.advance(144)
  assert.equal((await a.status()).rhythm.decision,'sleep')
  assert.equal((await a.status()).rhythm.probability,.35)
  assert.equal(a.sent.length,2)
})

test('a future thought survives restart, affects only the right window and completes on successful delivery',async t=>{
  const a=await wakeLab(t,{natural:true,skipNotes:true},undefined,()=>.4)
  await a.request('messages',message)
  const ticket=a.token()
  const create={ticket,action:'keep',key:'exam',version:0,text:'虚构的考试',delay:144,durationMinutes:60}
  assert.equal(JSON.parse((await invokeMcp(t,a.file,'thought',create)).text).version,1)
  assert.equal((await a.status()).rhythm.probability,.35)
  await a.restart()
  a.advance(144)
  const status=await a.status()
  assert.equal(status.rhythm.probability,.49)
  assert.equal(status.rhythm.ready,1)
  assert.ok(!JSON.stringify(status).includes(create.text))
  assert.ok(!JSON.stringify(a.sent).includes(create.text))
  const id=a.token()
  assert.notEqual(id,ticket)
  const items=await a.request('query',{op:'thought',ticket:id,action:'list'},a.config.toolKey)
  assert.equal(items.items[0].text,create.text)
  const publish=version=>a.request('reply',{op:'chat_initiate',messageId:id,action:'抱抱',completed:{key:'exam',version}},a.config.toolKey)
  assert.equal((await publish(2)).status,409)
  assert.equal((await a.status()).rhythm.pending,1)
  assert.equal((await publish(1)).status,'sent')
  const after=(await a.status()).rhythm
  assert.equal(after.pending,0)
  assert.equal(after.history[0].outcome,'sent')
  assert.equal((await a.request('events')).events.at(-1).action,'抱抱')
})

test('a ready thought produces just one count hint on a later message and does not reveal its contents',async t=>{
  const a=await wakeLab(t,{natural:true,skipNotes:true},undefined,()=>.99)
  const post=async id=>{
    await a.request('messages',{...message,requestId:'test-thought-'+id})
    return a.sent.at(-1).content[0].text
  }
  await post(1)
  const text='只写在待聊事项的虚构内容'
  const item=await a.request('query',{ticket:a.token(),op:'thought',action:'keep',version:0,key:'book',text,delay:2},a.config.toolKey)
  assert.equal(item.version,1)
  assert.doesNotMatch(await post(2),/readyOnly/)
  a.advance(3)
  assert.equal(a.sent.length,2)
  const ready=await post(3)
  assert.match(ready,/1件待聊事项.*readyOnly/)
  assert.doesNotMatch(await post(4),/readyOnly/)
  assert.ok(!JSON.stringify(a.sent).includes(text))
  assert.ok(!JSON.stringify(await a.request('events')).includes(text))
})

test('thoughts expire, can be deferred and dropped, and reject stale edits or secrets',async t=>{
  const a=await wakeLab(t,{natural:true},undefined,()=>.99)
  await a.request('messages',message)
  const query=args=>a.request('query',{ticket:a.token(),op:'thought',key:'book',version:0,action:'keep',text:'虚构书目',...args},a.config.toolKey)
  assert.equal((await query({text:a.token()})).status,400)
  assert.equal((await query({durationMinutes:30})).version,1)
  assert.equal((await query({delay:45})).status,409)
  assert.equal((await query({version:1,delay:45})).version,2)
  assert.equal((await a.status()).rhythm.ready,0)
  assert.equal((await query({action:'drop',version:2})).removed,true)
  await query({durationMinutes:30})
  a.advance(30)
  assert.equal((await query({action:'list'})).items.length,0)
  assert.equal((await a.status()).rhythm.probability,.35)
  a.change({natural:false})
  assert.equal((await query({action:'list'})).status,403)
})

test('only a recent latest phone turn may change autonomous sleep, never a manual pause',async t=>{
  const a=await wakeLab(t,{natural:true},undefined,()=>0)
  await a.request('messages',message)
  const ticket=a.token()
  assert.equal((await a.rest(ticket,90)).outcome,'rest')
  await a.request('messages',{...message,requestId:'client-22222222'})
  assert.equal((await a.rest(ticket,20)).status,403)
  assert.equal((await a.rest(a.token(),120)).outcome,'rest')
  assert.equal((await a.rest(a.token(),0)).outcome,'waiting')
  a.scheduler().rest(60)
  assert.equal((await a.rest(a.token(),0)).status,403)
  a.scheduler().rest(0)
  a.advance(5)
  assert.equal((await a.rest(a.token(),10)).status,403)
})

test('quiet hours use local inclusive start and exclusive end, overnight or same day',()=>{
  const at=(h,m=0)=>new Date(2026,10,18,h,m).getTime()
  for(const [h,m,expected] of [[22,59,false],[23,0,true],[0,0,true],[7,59,true],[8,0,false]]){
    assert.equal(quietNow(defaults,at(h,m)),expected)
  }
  const lunch={...defaults,start:'12:00',end:'13:30'}
  assert.equal(quietNow(lunch,at(12)),true)
  assert.equal(quietNow(lunch,at(13,30)),false)
  assert.equal(quietNow({...lunch,quiet:false},at(12)),false)
})

test('wake requires opt-in and a known idle main agent with no pending work',async t=>{
  const a=await wakeLab(t,{wake:false})
  a.advance(90)
  assert.equal((await a.status()).reason,'disabled')
  a.change({wake:true})
  a.advance(9)
  assert.equal(a.sent.length,0)
  a.agent.status='running'
  a.advance(1)
  assert.equal((await a.status()).reason,'busy')
  a.agent.status=undefined
  a.advance(1)
  a.agent.status='idle'
  a.agent.phase={kind:'maintenance'}
  a.advance(1)
  a.agent.phase={kind:'idle'}
  a.agent.inbox={hasPending:true}
  a.advance(1)
  a.agent.inbox.hasPending=false
  a.agent.session.header.archived=true
  a.advance(1)
  assert.equal((await a.status()).reason,'offline')
  assert.equal(a.sent.length,0)
  a.agent.session.header.archived=false
  a.advance(0)
  assert.equal(a.sent.length,1)
  a.change({wake:false})
  assert.equal((await a.send(a.token())).status,403)
})

test('isolated wake is silent by default, reads journal and may send once with no ticket leak',async t=>{
  const a=await wakeLab(t)
  assert.equal((await a.send('invented-message-id')).status,403)
  a.advance(10)
  const ticket=a.token()
  assert.equal((await a.request('events')).events.length,0)
  const write=await a.request('query',{op:'record_write',ticket,...sample},a.config.toolKey)
  assert.equal(write.version,1)
  assert.equal((await a.request('reply',{ticket,text:'错误通道'},a.config.toolKey)).status,403)
  assert.equal((await a.send(ticket)).status,'sent')
  assert.equal((await a.send(ticket)).duplicate,true)
  assert.equal((await a.send(ticket,'另一条')).status,409)
  const page=await a.request('events')
  assert.equal(page.events.length,1)
  assert.equal(page.events[0].proactive,true)
  assert.ok(!JSON.stringify(page).includes(ticket))
  assert.ok(!JSON.stringify(await a.status()).includes(ticket))
  await a.restart()
  assert.equal((await a.send(ticket)).duplicate,true)
  assert.equal(a.sent.length,1)
})

test('incoming chat cancels pending initiation without blocking a regular reply or creating a wake bubble',async t=>{
  const a=await wakeLab(t)
  a.advance(10)
  const wake=a.token()
  a.advance(2)
  await a.request('messages',message)
  assert.equal((await a.send(wake)).status,403)
  const ticket=a.token()
  assert.equal((await a.rest(ticket,120)).status,403)
  assert.equal((await a.request('reply',{ticket,text:'来了'},a.config.toolKey)).status,'replied')
  a.advance(9)
  assert.equal(a.sent.length,2)
  a.advance(1)
  assert.equal(a.sent.length,3)
  assert.equal((await a.request('events')).events.length,2)
})

test('sleep and silence persist, manual pause revokes an active turn, incoming chat still works',async t=>{
  const a=await wakeLab(t)
  a.advance(10)
  const ticket=a.token()
  assert.equal((await a.rest(ticket,1441)).status,400)
  const r=await invokeMcp(t,a.file,'wake_rest',{ticket,minutes:60})
  assert.equal(JSON.parse(r.text).outcome,'rest')
  assert.equal((await a.send(ticket)).status,403)
  await a.restart()
  a.advance(20)
  assert.equal((await a.status()).reason,'sleep')
  assert.equal((await a.request('messages',message)).status,'queued')
  assert.equal((await a.request('reply',{ticket:a.token(),text:'晚安'},a.config.toolKey)).status,'replied')
  a.advance(39)
  assert.equal(a.sent.length,2)
  a.advance(1)
  assert.equal((await a.rest(a.token(),0)).outcome,'skipped')
  assert.equal((await a.request('events')).events.length,2)
  a.advance(10)
  a.scheduler().rest(60)
  a.scheduler().rest(0)
  assert.equal((await a.send(a.token())).status,403)
})

test('daily quota counts silent attempts and skips missed intervals across midnight',async t=>{
  const a=await wakeLab(t,{limit:1},new Date(2026,10,18,22,49).getTime())
  a.advance(10)
  const first=a.token()
  a.advance(1)
  assert.equal((await a.send(first)).status,403)
  assert.equal((await a.status()).reason,'quiet')
  a.advance(60)
  assert.equal((await a.status()).used,0)
  a.advance(8*60)
  assert.equal(a.sent.length,2)
  await a.restart()
  a.advance(120)
  assert.equal((await a.status()).reason,'limit')
  assert.equal(a.sent.length,2)
  a.advance(48*60)
  assert.equal(a.sent.length,3)
  a.advance(-60)
  assert.equal((await a.status()).reason,'clock')
  assert.equal(a.sent.length,3)
})

test('ambiguous wake reserves quota before followup and never repeats after restart or unbinding',async t=>{
  const a=await wakeLab(t)
  a.agent.followup=m=>{a.sent.push(m);throw Error('unknown')}
  a.advance(10)
  assert.equal((await a.status()).outcome,'uncertain')
  assert.equal((await a.send(a.token())).status,403)
  await a.restart()
  a.advance(9)
  assert.equal(a.sent.length,1)
  a.store.change([],{id:null,revision:1})
  a.advance(5)
  assert.equal(a.sent.length,1)
  assert.equal((await a.status()).status,409)
})

test('expired wake ID and corrupt scheduler file cannot authorize a send',async t=>{
  const a=await wakeLab(t)
  a.advance(10)
  const id=a.token()
  a.advance(5)
  assert.equal((await a.send(id)).status,403)
  const dir=path.dirname(a.file)
  const file=path.join(dir,fs.readdirSync(dir).find(f=>f.startsWith('wake-')))
  fs.writeFileSync(file,'broken')
  a.advance(20)
  assert.equal((await a.status()).reason,'error')
  assert.equal(fs.readFileSync(file,'utf8'),'broken')
  assert.equal(a.sent.length,1)
})

test('re-enabling requires a new idle interval and never restores an old wake capability',async t=>{
  const a=await wakeLab(t)
  a.advance(10)
  const previous=a.token()
  a.change({wake:false})
  a.change({wake:true})
  assert.equal((await a.send(previous)).status,403)
  a.advance(9)
  assert.equal(a.sent.length,1)
  a.advance(1)
  assert.equal(a.sent.length,2)
  assert.equal((await a.status()).used,2)
})

test('restarting on the same binding invalidates a pending wake ticket',async t=>{
  const a=await wakeLab(t)
  a.advance(10)
  const old=a.token()
  await a.restart()
  assert.equal((await a.status()).used,1)
  assert.equal((await a.send(old)).status,403)
  assert.equal((await a.rest(old,20)).status,403)
  a.advance(10)
  assert.equal(a.sent.length,2)
  assert.equal((await a.send(a.token())).status,'sent')
})

test('rebind preserves daily quota but rejects the previous wake ID',async t=>{
  const a=await wakeLab(t,{limit:1})
  a.advance(10)
  const old=a.token()
  a.store.change([],{id:null,revision:1})
  Object.assign(a.config,a.store.change([{id:'sandbox'}],{id:'sandbox',revision:2}))
  await a.restart()
  assert.equal((await a.send(old)).status,403)
  a.advance(100)
  assert.equal((await a.status()).reason,'limit')
  assert.equal(a.sent.length,1)
})

test('actual scheduler timer fires at most once per interval and stops on server close',async t=>{
  t.mock.timers.enable({apis:['setInterval']})
  let now=new Date(2026,10,18,12).getTime()
  const a=await setup(t,{scheduler:true,allowProactive:true},()=>now)
  a.agent.status='idle'
  profiles(path.dirname(a.file)).save('sandbox',0,{...defaults,wake:true,minutes:1})
  t.mock.timers.tick(15000)
  now+=60000
  t.mock.timers.tick(60000)
  assert.equal(a.sent.length,1)
  await a.stop()
  now+=60000
  t.mock.timers.tick(60000)
  assert.equal(a.sent.length,1)
})

test('reference catalog, outfit override and distinct scene jobs stay local',async t=>{
  const prompts=[]
  const server=http.createServer(async(req,res)=>{
    if(req.url==='/prompt'){
      let body=''
      for await(const c of req)body+=c
      prompts.push(JSON.parse(body).prompt[2].inputs.text)
      return res.end('{"prompt_id":"test"}')
    }
    if(req.url==='/history/test')return res.end(JSON.stringify({test:{outputs:{7:{images:[{filename:'a.png',type:'temp',subfolder:''}]}}}}))
    if(req.url==='/view?filename=a.png&type=temp')return res.end(png)
    res.writeHead(404).end()
  })
  server.listen(0,'127.0.0.1')
  await once(server,'listening')
  t.after(()=>server.close())
  const {query,wait}=await generateTest(t,{image:{provider:'comfyui',port:server.address().port,checkpoint:'lab',
    prefix:'art',references:[{name:'冬装',tags:'violet eyes, scarf',identity:'violet eyes',file:'private.jpg'},
      {name:'常态',tags:'violet eyes, apron'}]}})
  assert.deepEqual((await query('image_references')).items,[{name:'冬装',canChangeOutfit:true},{name:'常态',canChangeOutfit:false}])
  const draw=(reference,changeOutfit)=>query('image_create',{reference,changeOutfit,prompt:'snow'})
  for(const args of [['../private.jpg'],['常态',true],[undefined,true],['冬装','false']])
    assert.equal((await draw(...args)).status,400)
  for(const args of [['冬装'],['冬装',true],['常态']]){
    const job=await draw(...args)
    assert.equal((await wait(job.jobId)).state,'ready')
  }
  assert.deepEqual(prompts,['art, violet eyes, scarf, snow','art, violet eyes, snow','art, violet eyes, apron, snow'])
})

test('MP3 transport and favorite keep exact fixture bytes',{skip:!process.env.WN_JAVA_CP},async t=>{
  const {server,phoneKey}=await startLab()
  t.after(()=>server.close())
  const child=spawn(process.env.WN_JAVA,['-cp',process.env.WN_JAVA_CP,'PhoneSmoke',String(server.address().port),'mp3'],
    {windowsHide:true,stdio:['pipe','inherit','inherit'],timeout:20000})
  child.stdin.end(phoneKey+'\n')
  assert.equal((await once(child,'exit'))[0],0)
})

test('MCP read confirmation is scoped to a fetched page and survives restart',async t=>{
  const a=await setup(t)
  const incoming=async n=>{
    await a.request('messages',{...message,requestId:'client-12345678-'+n,text:'来信'+n})
    return a.sent.at(-1).content[0].text.match(/[a-f0-9]{48}/)[0]
  }
  const ticket=await incoming(1)
  const query=(op,extra={})=>a.request('query',{op,ticket,...extra},a.config.toolKey)
  const page=JSON.parse((await invokeMcp(t,a.file,'chat_unread',{ticket})).text)
  assert.equal(page.throughSeq,1)
  const other=await incoming(2)
  assert.equal((await query('chat_mark_read',{ticket:other,throughSeq:1})).status,409)
  assert.equal((await query('chat_mark_read',{throughSeq:2})).status,409)
  assert.equal((await query('chat_mark_read',{throughSeq:1})).throughSeq,1)
  assert.equal((await query('chat_mark_read',{throughSeq:1})).status,200)
  await a.request('reply',{ticket,text:'回信'},a.config.toolKey)
  await a.restart()
  await incoming(3)
  const next=await query('chat_unread',{limit:1})
  assert.equal(next.more,true)
  assert.deepEqual(next.events.map(e=>e.seq),[2])
  assert.equal((await query('chat_detail',{seq:3})).event.text,'回信')
  assert.equal((await query('chat_detail',{seq:5})).status,404)
  assert.deepEqual((await query('chat_history',{kind:'agent'})).events.map(e=>e.seq),[3])
  assert.equal((await query('chat_history',{kind:'other'})).status,400)
  assert.equal((await query('chat_mark_read',{throughSeq:next.throughSeq})).throughSeq,2)
  assert.deepEqual((await query('chat_unread')).events.map(e=>e.seq),[4])
})

test('deferring keeps the original deadline and restores normal odds until ready again',async t=>{
  const a=await wakeLab(t,{natural:true,skipNotes:true},undefined,()=>.99)
  await a.request('messages',message)
  const ticket=a.token()
  const ask=args=>a.request('query',{ticket,op:'thought',...args},a.config.toolKey)
  const old=await ask({action:'keep',key:'rain',version:0,text:'看雨',durationMinutes:90})
  const defer={action:'defer',key:'rain',version:1,delay:40}
  assert.equal((await ask({...defer,delay:90})).status,409)
  assert.equal((await ask(defer)).until,old.until)
  assert.equal((await ask(defer)).status,409)
  await a.restart()
  const list=()=>ask({action:'list',readyOnly:true})
  assert.equal((await list()).items.length,0)
  assert.equal((await a.status()).rhythm.probability,.35)
  a.advance(40)
  assert.equal((await list()).items[0].text,'看雨')
  assert.equal((await a.status()).rhythm.probability,.49)
  a.advance(50)
  assert.equal((await list()).items.length,0)
  assert.equal(a.sent.length,1)
})

test('a new thought without a deadline can reach the first natural check without forcing a delivery',async t=>{
  const a=await wakeLab(t,{natural:true,skipNotes:true},undefined,()=>.99)
  await a.request('messages',message)
  const ticket=a.token()
  const result=await a.request('query',{op:'thought',action:'keep',key:'later',version:0,text:'想听后续',ticket},a.config.toolKey)
  assert.equal(Date.parse(result.until)-Date.parse(result.ready),210*60000)
  a.advance(180)
  const check=(await a.status()).rhythm
  assert.equal(check.ready,1)
  assert.equal(check.history[0].decision,'miss')
  assert.equal(a.sent.length,1)
  a.advance(30)
  assert.equal((await a.status()).rhythm.pending,0)
})

test('15x15 moves through 225, gravity and reverse boards respect legal moves',async t=>{
  const a=await setup(t)
  const phone=(action,n)=>a.request('messages',{action,requestId:'board-variant-'+n})
  const ticket=()=>a.sent.at(-1).content[0].text.match(/[a-f0-9]{48}/)[0]
  const play=()=>JSON.parse(a.sent.at(-1).content[0].text.split('\n').at(-1)).play
  const answer=(action,move)=>a.request('reply',{ticket:ticket(),op:'interaction_perform',action,move},a.config.toolKey)
  assert.equal((await phone('五子棋:v0:A',1)).status,'queued')
  assert.equal(play().width,15);assert.equal(play().legal.at(-1),225)
  const res=await invokeMcp(t,a.file,'interaction_perform',{ticket:ticket(),action:'五子棋',move:225})
  assert.equal(JSON.parse(res.text).status,'replied')
  const last=(await a.request('events')).events.at(-1).action
  assert.equal(last,'五子棋:v1:A'+String.fromCharCode(0x3400+224))
  assert.equal((await phone(last+'B',2)).status,'queued')
  assert.equal((await answer('五子棋',225)).status,409)
  assert.equal((await answer('五子棋',224)).status,'replied')
  assert.equal((await phone('重力四连:0:A',3)).status,409)
  assert.equal((await phone('重力四连:0:q',4)).status,'queued')
  assert.deepEqual(play().legal,[36,44,45,46,47,48,49])
  assert.equal((await answer('重力四连',1)).status,409)
  assert.equal((await answer('重力四连',36)).status,'replied')
  assert.equal((await phone('反井棋:0:A',5)).status,'queued')
  assert.match(play().rule,/输/);assert.equal(play().width,4)
  assert.equal((await answer('反井棋',8)).status,'replied')
})

test('game cards persist across restart, validate turns and permit a move plus text',async t=>{
  const a=await setup(t)
  const phone=(action,n)=>a.request('messages',{action,requestId:'board-message-'+n})
  const ticket=()=>a.sent.at(-1).content[0].text.match(/[a-f0-9]{48}/)[0]
  const answer=move=>a.request('reply',{ticket:ticket(),op:'interaction_perform',action:'井字棋',move},a.config.toolKey)
  assert.equal((await phone('井字棋:0:A',1)).status,'queued')
  assert.equal((await answer(1)).status,409)
  const result=await invokeMcp(t,a.file,'interaction_perform',{ticket:ticket(),action:'井字棋',move:4,text:'轮到你啦'})
  assert.equal(JSON.parse(result.text).status,'replied')
  await a.restart()
  assert.equal((await phone('井字棋:1:ADB',2)).status,'queued')
  assert.equal((await phone('井字棋:1:ADC',3)).status,409)
  assert.equal((await answer(5)).status,'replied')
  assert.equal((await phone('井字棋:1:ADBEC',4)).status,'queued')
  assert.equal((await answer(6)).status,409)
  const events=(await a.request('events')).events
  assert.equal(events[1].text,'轮到你啦')
  assert.equal(events[1].action,'井字棋:1:AD')
  assert.equal(events.length,5)
  assert.equal((await phone('五子棋:0:_',5)).status,'queued')
  assert.equal((await phone('小纸条',6)).status,'queued')
})
test('hotspot demo responds with game results and a legal board',async t=>{
  const {server,phoneKey}=await startLab()
  t.after(()=>server.close())
  const call=async(route,body)=>(await fetch('http://127.0.0.1:'+server.address().port+'/v1/'+route,{
    headers:{authorization:'Bearer '+phoneKey,'content-type':'application/json'},method:body?'POST':'GET',body:JSON.stringify(body)})).json()
  for(const [i,action] of ['五子棋:0:A','掷骰子','猜拳·剪刀'].entries()){
    assert.equal((await call('messages',{action,requestId:'game-hotspot-'+i})).status,'queued')
    for(let n=0;n<50&&(await call('events')).events.length<2*i+2;n++)await new Promise(done=>setTimeout(done,25))
  }
  const {events}=await call('events')
  assert.match(events[1].action,/^五子棋:1:A[^A]$/)
  assert.match(events[3].action,/^掷骰子·[1-6]·[1-6]$/)
  assert.match(events[5].action,/^猜拳·剪刀·(石头|剪刀|布)$/)
})

test('phone status updates without messages and exposes no raw session details',async t=>{
  const {request,agent,sent}=await setup(t)
  const status=async()=>await request('events?after=0')
  agent.status='idle'
  assert.equal((await status()).presence,'idle')
  agent.status='running'
  agent.phase={kind:'private detail'}
  const page=await status()
  assert.equal(page.presence,'busy')
  assert.equal(JSON.stringify(page).includes('private detail'),false)
  assert.equal(page.cursor,0)
  agent.inbox={hasPending:true}
  assert.equal((await status()).presence,'queued')
  agent.session.header.archived=true
  assert.equal((await status()).presence,'offline')
  assert.equal(sent.length,0)
})

test('sketch card delivers drawing and links the guess to its message',async t=>{
  const a=await setup(t)
  const {id}=await (await mediaClient(a).upload(png)).json()
  const sent=await a.request('messages',{requestId:'sketch-test-0001',action:'你画我猜',mediaId:id})
  assert.equal(sent.status,'queued')
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const answer=await a.request('reply',{ticket,replyTo:1,text:'是朵花吗？'},a.config.toolKey)
  assert.equal(answer.status,'replied')
  const {events}=await a.request('events?after=0')
  assert.equal(events[0].attachment.id,id)
  assert.equal(events[1].quoted.seq,1)
  assert.equal(events[1].quoted.action,'你画我猜')
})

test('proactive invitation with a sticker stays optional, survives retry and opens on phone move',async t=>{
  const a=await setup(t,{allowProactive:true})
  const {id}=await (await mediaClient(a).upload(png)).json()
  await a.request('stickers',{id,label:'来玩',tags:['邀请']})
  const invite={op:'chat_initiate',messageId:'invite-123456',action:'邀请井字棋',mediaId:id,text:'来一局？'}
  const post=()=>a.request('reply',invite,a.config.toolKey)
  assert.equal((await post()).status,'sent')
  await a.restart()
  assert.equal((await post()).duplicate,true)
  const {events}=await a.request('events')
  assert.equal(events.length,1)
  assert.equal(events[0].proactive,true)
  assert.equal(events[0].action,'邀请井字棋')
  assert.equal(events[0].attachment.id,id)
  assert.equal(a.sent.length,0)
  assert.equal((await a.request('messages',{requestId:'accept-123456',action:'井字棋:0:E'})).status,'queued')
  assert.equal(JSON.parse(a.sent[0].content[0].text.split('\n').at(-1)).play.legal.length,8)
})
test('proactive dice and RPS do not expose a move before the invitation is accepted',async t=>{
  for(const [action,expected] of [['掷骰子','邀请掷骰子'],['猜拳·布','邀请猜拳']]){
    const a=await setup(t,{allowProactive:true})
    assert.equal((await a.request('reply',{op:'chat_initiate',messageId:'invite-123456',action},a.config.toolKey)).status,'sent')
    assert.equal((await a.request('events')).events[0].action,expected)
  }
})

test('album sticker is searchable after restart without posting a message or waking the agent',async t=>{
  const a=await setup(t)
  const file=await (await mediaClient(a).upload(png,'image/png',true)).json()
  assert.equal(file.kind,'sticker')
  await a.request('stickers',{id:file.id,label:'小星星',tags:['晚安','贴贴']})
  await a.restart()
  assert.equal((await a.request('events')).cursor,0)
  assert.equal(a.sent.length,0)
  assert.equal((await a.request('stickers')).items[0].label,'小星星')
  await a.request('messages',message)
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const hits=await a.request('query',{ticket,op:'sticker_list',tags:['晚安']},a.config.toolKey)
  assert.equal(hits.items[0].id,file.id)
})

async function untilBatch(check){
  for(let i=0;i<100&&!check();i++)await new Promise(r=>setTimeout(r,25))
  assert.ok(check())
}
test('batch: immediately visible, one turn across restart, receipts and quoted text stay distinct',async t=>{
  const a=await setup(t,{batchWindowMs:450})
  const first={...message,text:'等下'},second={requestId:'continuation-002',text:'接着说',replyTo:1}
  assert.equal((await a.request('messages',first)).status,'queued')
  assert.equal((await a.request('messages',first)).duplicate,true)
  assert.equal((await a.request('messages',second)).status,'queued')
  assert.equal(a.sent.length,0)
  assert.deepEqual((await a.request('events')).events.map(e=>e.text),['等下','接着说'])
  await a.restart()
  await untilBatch(()=>a.sent.length===1)
  const prompt=a.sent[0].content[0].text,ticket=prompt.match(/[a-f0-9]{48}/)[0]
  const {messages}=JSON.parse(prompt.split('\n').at(-1))
  assert.deepEqual(messages.map(m=>m.seq),[1,2])
  assert.equal(messages[1].quoted.text,'等下')
  const reply=()=>a.request('reply',{ticket,text:'知道了',replyTo:1},a.config.toolKey)
  assert.equal((await reply()).status,'replied')
  assert.equal((await reply()).duplicate,true)
  await a.restart()
  for(const {requestId} of [first,second])assert.equal((await a.request('receipt',{requestId})).status,'replied')
  assert.equal((await a.request('events')).events.length,3)
  assert.equal(a.sent.length,1)
})
test('batch: action ends collection immediately with playable board and one receipt',async t=>{
  const a=await setup(t,{batchWindowMs:8000})
  await a.request('messages',message)
  const board={action:'井字棋:0:A',requestId:'client-board-0002'}
  assert.equal((await a.request('messages',board)).status,'queued')
  assert.equal(a.sent.length,1)
  const p=a.sent[0].content[0].text
  assert.ok(JSON.parse(p.split('\n').at(-1)).messages[1].play)
  const ticket=p.match(/[a-f0-9]{48}/)[0]
  const r=await a.request('reply',{ticket,op:'interaction_perform',action:'井字棋',move:5},a.config.toolKey)
  assert.equal(r.status,'replied')
  assert.equal((await a.request('events')).events[2].action,'井字棋:2:AE')
})
test('batch: never redeliver when followup may have succeeded',async t=>{
  const a=await setup(t,{batchWindowMs:100})
  let calls=0
  a.agent.followup=()=>{calls++;throw Error('host closed')}
  await a.request('messages',message)
  await untilBatch(()=>calls===1)
  await a.restart()
  assert.equal((await a.request('messages',message)).status,'uncertain')
  assert.equal(calls,1)
})
test('dual reference: real local files, ordered temporary uploads, two sides and VAE conditioning',async t=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'wn-references-'))
  t.after(()=>fs.rmSync(dir,{recursive:true,force:true}))
  const left=png,right=Buffer.concat([png,Buffer.from('test')])
  fs.writeFileSync(path.join(dir,'a.png'),left)
  fs.writeFileSync(path.join(dir,'b.png'),right)
  const uploads=[],graphs=[]
  const server=http.createServer(async(req,res)=>{
    if(req.url==='/upload/image'){
      const form=await new Response(req,{headers:req.headers}).formData()
      const image=form.get('image')
      uploads.push({bytes:Buffer.from(await image.arrayBuffer()),name:image.name,type:form.get('type')})
      return res.end(JSON.stringify({name:image.name,type:'temp',subfolder:''}))
    }
    if(req.url==='/prompt'){
      let body=''
      for await(const c of req)body+=c
      graphs.push(JSON.parse(body).prompt)
      return res.end('{"prompt_id":"test"}')
    }
    if(req.url==='/history/test')return res.end(JSON.stringify({test:{outputs:{7:{images:[{filename:'a.png',type:'temp',subfolder:''}]}}}}))
    if(req.url.startsWith('/view?'))return res.end(png)
    res.writeHead(404).end()
  })
  server.listen(0,'127.0.0.1');await once(server,'listening')
  t.after(()=>server.close())
  const {query,wait}=await generateTest(t,{image:{provider:'comfyui',port:server.address().port,checkpoint:'test',referenceDir:dir,
    references:[{name:'左',tags:'solo, 1girl, blue hair',file:'a.png',front:[0,0,1,1]},{name:'右',tags:'1girl, solo, white hair, scarf',identity:'white hair',file:'b.png'},
      {name:'异常',tags:'test',file:'../a.png'}]}})
  const draw=opts=>query('image_create',{prompt:'sitting together',...opts})
  for(const args of [{reference2:'右'},{reference:'左',reference2:'左'},{reference:'左',reference2:'异常'},{reference:'左',changeOutfit2:true}])
    assert.equal((await draw(args)).status,400)
  const opts={reference:'左',reference2:'右',changeOutfit2:true}
  const job=await draw(opts)
  assert.equal((await wait(job.jobId)).state,'ready')
  assert.equal((await draw(opts)).jobId,job.jobId)
  assert.deepEqual(uploads.map(u=>u.bytes),[left,right])
  assert.ok(uploads.every(u=>u.type==='temp'))
  const g=graphs[0]
  assert.equal(g[10].inputs.image,uploads[0].name+' [temp]')
  assert.equal(g[12].inputs.image,uploads[1].name+' [temp]')
  assert.deepEqual(g[20].inputs,{image:['10',0],x:0,y:0,width:1,height:1})
  assert.deepEqual(g[11].inputs.image,['20',0])
  assert.deepEqual(g[13].inputs.image,['12',0])
  assert.equal(g[15].inputs.x,0);assert.equal(g[16].inputs.x,512)
  assert.equal(g[4].class_type,'VAEEncode')
  assert.deepEqual(g[4].inputs.pixels,['16',0])
  assert.equal(g[5].inputs.denoise,.82)
  assert.equal(g[2].inputs.text,'two people, left person: blue hair, right person: white hair, sitting together')
  assert.equal(graphs.length,1)
})


test('batch: 8 seconds measured from first message, no extra wait at turn end',async t=>{
  let clock=new Date(2026,11,25,23,59,55).getTime()
  const a=await setup(t,{batchWindowMs:8000},()=>clock)
  await a.request('messages',message)
  clock+=7900
  await a.request('messages',{...message,requestId:'client-12345679'})
  assert.equal(a.sent.length,0)
  clock+=100
  await a.request('messages',{...message,requestId:'client-12345680'})
  assert.equal(a.sent.length,1)
  const p=a.sent[0].content[0].text
  assert.equal(JSON.parse(p.split('\n').at(-1)).messages.length,2)
  assert.ok(p.includes('【当前时间】2026-12-26 星期六 00:00:03'))
  const r=await a.request('reply',{ticket:p.match(/[a-f0-9]{48}/)[0],text:'晚安'},a.config.toolKey)
  assert.equal(r.status,'replied')
  assert.equal((await a.request('receipt',{requestId:'client-12345680'})).status,'queued')
})
test('batch: binding switch cannot dispatch pending messages to another agent',async t=>{
  const a=await setup(t,{batchWindowMs:75})
  await a.request('messages',message)
  a.store.change([{id:'elsewhere'}],{id:'elsewhere',revision:a.config.revision})
  await new Promise(resolve=>setTimeout(resolve,180))
  assert.equal(a.sent.length,0)
})

test('short inline wait accepts consecutive messages before a longer merge timer',async t=>{
  const a=await setup(t,{care:true,batchWindowMs:8000})
  await a.request('messages',{...message,action:'摸头'})
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const waiting=a.request('reply',{ticket,op:'chat_send',text:'回复',waitMs:1600},a.config.toolKey)
  for(let i=0;i<60;i++){
    if((await a.request('events?latest=1')).presence==='waiting')break
    assert.ok(i<59)
    await new Promise(resolve=>setTimeout(resolve,10))
  }
  for(const text of ['a','b'])await a.request('messages',{requestId:'test-window-'+text,text})
  const result=await waiting
  assert.equal(result.delivery,'inline')
  assert.deepEqual(result.messages.map(e=>e.text),['a','b'])
  assert.equal(a.sent.length,1)
})

test('continued chat: batch in same turn, multiple calls, restart, stale receipt and timeout',async t=>{
  const a=await setup(t,{batchWindowMs:65})
  const post=(id,text)=>a.request('messages',{requestId:'client-long-'+id,text})
  const reply=(ticket,opts)=>a.request('reply',{ticket,op:'chat_send',...opts},a.config.toolKey)
  await a.request('messages',{...message,action:'摸头'})
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  assert.equal((await reply(ticket,{text:'a',waitMs:600001})).status,400)
  assert.equal((await reply(ticket,{text:'a'})).status,'replied')
  const waiting=reply(ticket,{text:'b',part:2,waitMs:3000})
  for(let n=0;n<60;n++){
    if((await a.request('events?latest=1')).presence==='waiting')break
    assert.ok(n<59)
    await new Promise(r=>setTimeout(r,10))
  }
  await post('one','c');await post('two','d')
  const result=await waiting
  assert.equal(result.delivery,'inline')
  assert.deepEqual(result.messages.map(e=>e.text),['c','d'])
  assert.equal(a.sent.length,1)
  assert.equal((await reply(ticket,{text:'late',part:3})).status,409)
  const recent=result.ticket
  assert.equal((await reply(recent,{text:'e',additional:['f']})).count,2)
  const last={text:'g',part:2,waitMs:20}
  assert.equal((await reply(recent,last)).arrived,false)
  await a.restart()
  assert.equal((await reply(recent,last)).duplicate,true)
  assert.equal((await reply(recent,{text:'h',part:2})).status,409)
  assert.equal((await reply(recent,{text:'h',part:4})).status,409)
  assert.equal((await reply(recent,{text:'h',part:3,additional:['i','j','k']})).status,409)
  assert.equal((await reply(recent,{text:'h',part:3,additional:['i','j']})).count,3)
  await a.request('messages',{requestId:'next-round-id',action:'抱抱'})
  assert.equal(a.sent.length,2)
  assert.deepEqual((await a.request('events?latest=1')).events.slice(1,-1).map(e=>e.text),[...'abcdefghij'])
})
test('continued chat: cancelled wait releases delivery, no message disappears',async t=>{
  const a=await setup(t,{batchWindowMs:60})
  await a.request('messages',{...message,action:'抱抱'})
  const ticket=a.sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const port=JSON.parse(fs.readFileSync(a.file)).port
  const controller=new AbortController()
  const q=fetch('http://127.0.0.1:'+port+'/v1/query',{method:'POST',signal:controller.signal,
    headers:{authorization:'Bearer '+a.config.toolKey,'content-type':'application/json'},
    body:JSON.stringify({op:'chat_wait',ticket,after:1,inline:true,timeoutMs:3000})}).catch(e=>e.name)
  for(const state of ['waiting','idle']){
    for(let i=0;i<100;i++){
      const p=(await a.request('events?latest=1')).presence
      if((p==='waiting')===(state==='waiting'))break
      assert.ok(i<99)
      await new Promise(resolve=>setTimeout(resolve,5))
    }
    if(state==='waiting'){controller.abort();assert.equal(await q,'AbortError')}
  }
  await a.request('messages',{requestId:'post-cancel-message',action:'摸头'})
  assert.equal(a.sent.length,2)
})
test('life room invitation during chat_wait arrives once and carries the matching gesture',async t=>{
  const {request,config,sent}=await setup(t,{batchWindowMs:100})
  await request('messages',{...message,action:'摸头'})
  const ticket=sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const waiting=request('reply',{ticket,op:'chat_send',text:'在呢',waitMs:3000},config.toolKey)
  for(let i=0;i<60;i++){
    if((await request('events?latest=1')).presence==='waiting')break
    assert.ok(i<59)
    await new Promise(r=>setTimeout(r,10))
  }
  const requestId='client-life-654321'
  await request('messages',{requestId,action:'小屋邀请·一起入睡'})
  const result=await waiting
  assert.equal(result.delivery,'inline')
  assert.equal(result.messages[0].invite,'invite_sleep')
  const scene={mode:'open',night:true,size:[0,0],pose:'standing',action:'idle',items:Array.from({length:9},()=>[0,0,0])}
  await request('room',{scene,life:1})
  const reply={ticket:result.ticket,op:'chat_send',text:'好呀',roomAction:'invite_sleep'}
  assert.equal((await request('reply',reply,config.toolKey)).room,'queued')
  const [motion]=(await request('room',{scene,life:1})).actions
  assert.equal(motion.reply,requestId)
  assert.equal(motion.action,'invite_sleep')
  assert.equal(sent.length,1)
  assert.equal((await request('events?latest=1')).cursor,4)
})
test('space feedback follows the actual lying pose, committed changes and room transitions',async t=>{
  const {request,config,sent}=await setup(t)
  await request('messages',message)
  const ticket=sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const rpc=(op,extra={})=>request('query',{op,ticket,...extra},config.toolKey)
  const base={mode:'open',night:true,size:[0,0],pose:'standing',action:'idle',activity:'idle',actor:'peer',
    otherPose:'standing',items:Array.from({length:9},()=>[0,0,0]),day:[0,0,0,0,0,0,0,0,0,0],
    space:[2,5,[11],[16],[0]],furniture:[[2,0,0,90]]}
  const phone=(scene=base,receipts=[])=>request('room',{scene,life:1,receipts})
  const next=async()=>{
    for(let i=0;i<100;i++){
      const a=await phone()
      if(a.actions.length)return a.actions[0]
      await new Promise(r=>setTimeout(r,5))
    }
    assert.fail('missing action')
  }
  const back=rpc('room_status',{waitReturnMs:2000})
  await phone()
  const status=await back
  assert.equal(status.wait.opened,true)
  assert.equal(status.scene.space,'厨房')
  assert.deepEqual(status.scene.lastEdit,{revision:5,added:['冰箱'],removed:['猫窝'],moved:['床']})
  for(const space of [[3,1,[7],[],[]],[0,4,[],[],['x']],[9,1,[],[],[]],[2,0,[16],[],[]],[2,0,[11],[],[11]]])
    assert.equal((await phone({...base,space})).status,400)
  const sleep=rpc('room_act',{action:'nap',receiptMs:2500})
  const {id,zone}=await next()
  assert.equal(zone,2)
  await phone({...base,activity:'nap',resting:true},[{id,result:'playing'}])
  const seen=await sleep
  assert.equal(seen.receipt.observed,'resting')
  assert.equal(seen.receipt.pose,'resting')
  assert.equal(seen.receipt.otherPose,'standing')
  await phone(base,[{id,result:'finished'}])
  const end=await rpc('room_status')
  assert.equal(end.scene.pose,'standing')
  assert.equal(end.recent[0].observed,'resting')
  await phone({...base,activity:'sleep',actor:'both',resting:true})
  assert.equal((await rpc('room_status')).scene.otherPose,'resting')
  const blocked=request('reply',{ticket,text:'来啦',roomAction:'wave',op:'chat_send'},config.toolKey)
  const greeting=await next()
  assert.equal((await request('events?latest=1')).cursor,2)
  await phone(base,[{id:greeting.id,result:'blocked'}])
  assert.equal((await blocked).receipt.result,'blocked')
  const leaving=rpc('room_act',{action:'tea',receiptMs:1000})
  await next()
  assert.equal((await phone({...base,space:[3,0,[],[],[]]})).actions.length,0)
  assert.equal((await leaving).receipt.result,'interrupted')
  await phone({mode:'hidden'})
  assert.equal((await rpc('room_status',{waitReturnMs:5})).wait.opened,false)
  assert.equal((await rpc('room_status',{waitReturnMs:600001})).status,400)
  assert.equal((await rpc('room_act',{action:'sit',receiptMs:60001})).status,400)
  assert.equal(sent.length,1)
})
test('outfit actions require foreground opt-in and expose no imported names',async t=>{
  const {request,config,sent}=await setup(t)
  await request('messages',message)
  const ticket=sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const rpc=(op,action)=>request('query',{op,ticket,action,receiptMs:0},config.toolKey)
  const base={mode:'open',night:false,size:[0,0],pose:'standing',action:'idle',items:Array.from({length:9},()=>[0,0,0]),
    day:[0,0,0,0,0,0,0,0,0,0],climate:[2,3],props:[[2,100,0,90]]}
  const phone=(scene,receipts=[])=>request('room',{scene,life:1,receipts})
  await phone(base)
  assert.equal((await rpc('room_act','wear_pine')).room,'unavailable')
  for(const malformed of [{wardrobe:4},{climate:[1,'rain']},{props:[[4,0,0,0]]},{wardrobe:'wear_original'}])
    assert.equal((await phone({...base,...malformed})).status,400)
  await phone({...base,wardrobe:0})
  const state=(await rpc('room_status')).scene
  assert.equal(state.wardrobe.current,'wear_original')
  assert.deepEqual(state.positions['导入宽桌'],[1,0,90])
  assert.equal(state.day.season,'autumn');assert.equal(state.day.virtualWeather,'mist')
  assert.equal((await rpc('room_act','wear_pine')).room,'queued')
  const [cmd]=(await phone({...base,wardrobe:0})).actions
  await phone({...base,wardrobe:3},[{id:cmd.id,result:'finished'}])
  assert.equal((await rpc('room_status')).scene.wardrobe.current,'wear_pine')
  assert.equal((await rpc('room_act','wear_berry')).room,'queued')
  assert.equal((await phone(base)).actions.length,0)
  assert.equal((await phone({...base,wardrobe:0})).actions.length,0)
  await phone({mode:'hidden'})
  assert.equal((await rpc('room_status')).scene.wardrobe,undefined)
  assert.equal(sent.length,1)
})

test('daily room validates the schedule, keeps old phones safe and never creates a wake or chat',async t=>{
  let now=Date.now()
  const {request,config,sent}=await setup(t,{},()=>now)
  await request('messages',message)
  const ticket=sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const run=(steps,minutes)=>request('query',{op:'room_routine',steps,minutes,ticket},config.toolKey)
  const act=action=>request('query',{op:'room_act',action,ticket},config.toolKey)
  const status=()=>request('query',{op:'room_status',ticket},config.toolKey)
  const base={mode:'open',night:true,size:[0,0],pose:'standing',action:'idle',items:Array.from({length:9},()=>[0,0,0])}
  const scene={...base,day:[0,1,0,0,0,0,0,0,0,0]}
  const phone=(snapshot=scene,receipts=[])=>request('room',{scene:snapshot,life:1,receipts})
  await phone(base)
  assert.equal((await run(['tea'])).room,'unavailable')
  assert.equal((await act('water')).room,'unavailable')
  await phone()
  for(const steps of [[],['bad'],['quiet','tea','read','nap','water'],null])assert.equal((await run(steps)).status,400)
  for(const min of [0,1.25,16,'1'])assert.equal((await run(['tea'],min)).status,400)
  for(const day of [[],[0,3,0,0,0,0,0,0,0,0],[1,1,1,'read',1,0,0,0,0,0]])assert.equal((await phone({...scene,day})).status,400)
  assert.equal((await run(['feed'])).room,'unavailable')
  assert.equal((await act('play_cat')).room,'unavailable')
  scene.day[0]=2
  await phone()
  assert.equal((await run(['tea'])).room,'paused')
  scene.furniture=[[4,0,0,0],[7,0,0,0],[6,0,0,0]]
  scene.day=[1,2,2,14,3,5,1,0,1,7]
  await phone()
  const state=(await status()).scene.day
  assert.deepEqual([state.source,state.current,state.virtualWeather,state.cat,state.minutes],['agent','vinyl','snow','visiting',7])
  const steps=['feed','play_cat','vinyl','quiet']
  assert.equal((await run(steps)).room,'queued')
  assert.equal((await run(steps,3)).room,'duplicate')
  assert.equal((await phone(base)).actions.length,0)
  const [order]=(await phone()).actions
  assert.equal(order.action,'routine')
  assert.deepEqual(order.routine,{steps,minutes:3})
  assert.equal((await phone(scene,[{id:order.id,result:'scheduled'}])).actions.length,0)
  await phone(scene,[{id:order.id,result:'playing'}])
  assert.equal((await status()).recent[0].result,'scheduled')
  assert.equal((await act('water')).room,'queued')
  assert.equal((await phone(base)).actions.length,0)
  assert.deepEqual((await phone()).actions.map(v=>v.action),['water'])
  now+=8001
  assert.equal((await run(['tea'])).room,'unavailable')
  now+=90000
  assert.equal((await phone()).actions.length,0)
  await phone({mode:'hidden'})
  assert.equal((await run(['tea'])).room,'unavailable')
  assert.equal((await request('events?latest=1')).cursor,1)
  assert.equal(sent.length,1)
})
test('life room invitations require a fresh capable phone and never synthesize a chat reply',async t=>{
  let now=Date.now()
  const {request,config,sent}=await setup(t,{},()=>now)
  const scene={mode:'open',night:false,size:[0,0],pose:'standing',action:'idle',activity:'walk',
    actor:'self',otherPose:'walking',items:Array.from({length:9},()=>[0,0,0])}
  const phone=(receipts=[])=>request('room',{scene,receipts,life:1})
  await request('messages',{...message,action:'小屋邀请·牵手散步'})
  assert.equal(sent.length,1)
  const prompt=sent[0].content[0].text
  assert.match(prompt,/invite_hand/)
  const ticket=prompt.match(/[a-f0-9]{48}/)[0]
  const act=action=>request('query',{op:'room_act',action,ticket},config.toolKey)
  const status=()=>request('query',{op:'room_status',ticket},config.toolKey)
  await request('room',{scene})
  assert.equal((await act('invite_hand')).room,'unavailable')
  assert.equal((await phone()).life,1)
  assert.equal((await status()).scene.otherPose,'walking')
  assert.equal((await act('invite_hand')).room,'queued')
  assert.equal((await act('invite_hand')).room,'duplicate')
  assert.equal((await request('room',{scene})).actions.length,0)
  const [hand]=(await phone()).actions
  assert.equal(hand.reply,message.requestId)
  await phone([{id:hand.id,result:'playing'}])
  await phone([{id:hand.id,result:'finished'}])
  assert.equal((await act('invite_lean')).room,'queued')
  const [offer]=(await phone()).actions
  assert.equal(offer.reply,undefined)
  await phone([{id:offer.id,result:'offered'}])
  assert.equal((await status()).recent[0].result,'offered')
  await phone([{id:offer.id,result:'declined'}])
  await phone([{id:offer.id,result:'playing'}])
  assert.equal((await status()).recent[0].result,'declined')
  assert.equal((await request('events?latest=1')).cursor,1)
  const reply={ticket,op:'chat_send',action:'抱抱',text:'来啦'}
  assert.equal((await request('reply',reply,config.toolKey)).room,'queued')
  assert.equal((await request('reply',reply,config.toolKey)).duplicate,true)
  assert.deepEqual((await phone()).actions.map(e=>e.action),['hug'])
  assert.equal((await request('events?latest=1')).cursor,2)
  assert.equal((await request('room',{scene:{...scene,activity:'free text'}})).status,400)
  await request('room',{scene:{mode:'hidden'},life:1})
  assert.equal((await act('desk')).room,'unavailable')
  await phone()
  assert.equal((await act('desk')).room,'queued')
  now+=8001
  assert.equal((await act('nap')).room,'unavailable')
  assert.equal(sent.length,1)
})
test('room motions are isolated, expiring, never duplicate chat or wake the session',async t=>{
  let now=Date.now()
  const {request,config,sent,restart}=await setup(t,{allowProactive:true},()=>now)
  await request('messages',message)
  const ticket=sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const silent=(action,receipt=ticket)=>request('query',{op:'room_act',ticket:receipt,action},config.toolKey)
  assert.equal((await request('room',undefined,config.toolKey)).status,401)
  assert.equal((await silent('sit','0'.repeat(48))).status,403)
  assert.equal((await silent('unexpected')).status,400)
  assert.equal((await silent('wave')).room,'queued')
  assert.equal((await silent('wave')).room,'duplicate')
  assert.equal((await request('events?latest=1')).cursor,1)
  const reply={ticket,op:'chat_send',text:'过来啦',roomAction:'approach',additional:['在这里']}
  assert.equal((await request('reply',reply,config.toolKey)).room,'queued')
  assert.equal((await request('reply',reply,config.toolKey)).duplicate,true)
  const more={ticket,op:'chat_send',text:'这句话要送达',roomAction:'bad',part:2}
  assert.equal((await request('reply',more,config.toolKey)).room,'skipped')
  const history=await request('events?latest=1')
  assert.equal(history.cursor,4)
  assert.equal(history.events.at(-1).text,more.text)
  assert.equal(sent.length,1)
  const first=(await request('room')).actions
  assert.equal(first.length,2)
  assert.equal(first[1].text,reply.text)
  assert.ok(!JSON.stringify(first).includes(ticket))
  assert.deepEqual((await request('room')).actions,first)
  await request('messages',{requestId:'new-client-12345678',text:'新一轮'})
  assert.equal((await silent('sit')).status,409)
  now+=90001
  assert.deepEqual((await request('room')).actions,[])
  const init={op:'chat_initiate',text:'窗边',roomAction:'sit',messageId:'window-room-123'}
  assert.equal((await request('reply',init,config.toolKey)).room,'queued')
  assert.equal((await request('reply',init,config.toolKey)).duplicate,true)
  assert.equal((await request('room')).actions.length,1)
  await restart()
  assert.deepEqual((await request('room')).actions,[])
})

test('paired room observations and receipts expire without chat, exposure or terminal reversal',async t=>{
  let now=Date.now()
  const {request,config,sent,restart}=await setup(t,{},()=>now)
  await request('messages',message)
  const ticket=sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
  const read=()=>request('query',{ticket,op:'room_status'},config.toolKey)
  const send=action=>request('query',{ticket,op:'room_act',action},config.toolKey)
  const scene={mode:'open',night:true,size:[4,9],pose:'seated',action:'idle',items:Array.from({length:9},(_,i)=>[100-i*20,-100,15*i])}
  assert.equal((await read()).scene.mode,'unknown')
  assert.equal((await request('query',{ticket,op:'room_status'})).status,401)
  assert.equal((await request('query',{ticket:'0'.repeat(48),op:'room_status'},config.toolKey)).status,403)
  assert.equal((await request('room',{scene},config.toolKey)).status,401)
  for(const bad of [{mode:'chat'},{size:[100,0]},{items:[]},{night:2},{action:ticket},{pose:'upload'},{items:Array(9).fill([800,2,8])}]){
    assert.equal((await request('room',{scene:{...scene,...bad}})).status,400)
  }
  for(const action of ['greet','together','face','hug'])assert.equal((await send(action)).room,'queued')
  assert.equal((await request('room')).actions.length,0) // legacy
  const first=await request('room',{scene:{...scene,note:ticket}})
  assert.equal(first.v,1)
  assert.equal(first.actions.length,4)
  const status=await read()
  assert.deepEqual(status.scene.positions['你'],[-.4,-1,105])
  assert.deepEqual(status.scene.positions['对方'],[-.6,-1,120])
  assert.equal(status.scene.distance,.2);assert.equal(status.scene.pose,'seated')
  assert.equal(status.scene.width,8);assert.equal(status.scene.depth,9)
  assert(!JSON.stringify(status).includes(ticket))
  const furniture=Array.from({length:8},(_,i)=>[i,100,i*30,90])
  assert.equal((await request('room',{scene:{...scene,furniture}})).v,1)
  const full=(await read()).scene
  assert.equal(Object.keys(full.positions).length,17)
  assert.deepEqual(full.positions['双人沙发'],[1,0,90])
  assert.deepEqual(full.positions['猫窝'],[1,2.1,90])
  assert.equal(full.distance,.2)
  for(const bad of [null,[[8,0,0,0]],[[0,0,0,0],[0,0,0,90]],[[0,501,0,0]],[[ticket,0,0,0]],[[1,0,0,-1]]])
    assert.equal((await request('room',{scene:{...scene,furniture:bad}})).status,400)
  await request('room',{scene:{...scene,furniture,mode:'editing'}})
  assert.equal((await read()).scene.positions,undefined)
  await request('room',{scene})
  assert.equal(Object.keys((await read()).scene.positions).length,9)
  const id=first.actions[0].id
  const report=(result,view=scene)=>request('room',{scene:view,receipts:[{id,result}]})
  assert.equal((await report('anything')).status,400)
  assert.equal((await report('playing')).actions.length,3)
  assert.equal((await read()).recent.at(-1).result,'playing')
  await report('finished');await report('playing');await report('blocked')
  assert.equal((await read()).recent.at(-1).result,'finished')
  assert.equal((await send('greet')).room,'duplicate')
  const receipts=first.actions.slice(1).map(({id},i)=>({id,result:['blocked','interrupted','reduced'][i]}))
  await request('room',{scene:{mode:'editing'},receipts})
  const editing=await read()
  assert.equal(editing.scene.mode,'editing');assert.equal(editing.scene.positions,undefined)
  assert.deepEqual(editing.recent.map(e=>e.result),['reduced','interrupted','blocked','finished'])
  await request('room',{scene:{mode:'hidden'}});assert.equal((await read()).scene.mode,'hidden')
  await request('room',{scene});now+=8001
  assert.deepEqual((await read()).scene,{mode:'unknown'})
  now+=90000
  assert.deepEqual((await read()).recent,[])
  assert.equal((await request('events?latest=1')).cursor,1);assert.equal(sent.length,1)
  await request('room',{scene});await restart()
  assert.deepEqual((await read()).scene,{mode:'unknown'})
})
