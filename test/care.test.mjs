import test from 'node:test'
import assert from 'node:assert/strict'
import {once,EventEmitter} from 'node:events'
import {randomBytes} from 'node:crypto'
import fs from 'node:fs'
import path from 'node:path'
import os from 'node:os'
import {setTimeout as pause} from 'node:timers/promises'
import {daily,importUsage} from '../plugin/daily.js'
import {zstdCompressSync} from 'node:zlib'
import {vault} from '../plugin/vault.js'
import {journal} from '../plugin/journal.js'
import {optionalTransport} from '../plugin/transport.js'
import {bindings} from '../plugin/catalog.js'
import {matchStickers} from '../plugin/collections.js'
const join=path.join

test('0.32 tool categories do not double count usage and preserve numeric waiting history',t=>{
  const {dir}=fixture(t),id='test'
  const d=daily(dir,id)
  try{
    d.mark('selected')
    for(const [step,name] of ['','chat_wait','room_status'].entries()){
      const data={turn:1,step,message:{content:[{type:'tool-call',name}]},usage:{inputTokens:100,outputTokens:20}}
      d.onEvent({header:{id}},{type:'assistant/message',data})
    }
    d.mark('waitMs',65000)
    const r=d.report()
    assert.deepEqual(r.days[0].distribution.map(x=>x.kind).sort(),['auto','room','waiting'])
    assert.equal(r.days[0].distribution.reduce((sum,x)=>sum+x.output,0),60)
    assert.equal(r.timeline[0].ms,65000)
  }finally{d.close()}
})
test('0.32 library retains bounded revisions and restores the chosen version as a new edit',t=>{
  const {dir}=fixture(t),records=journal(dir,'test')
  const args={kind:'memory',key:'update'}
  for(let i=0;i<22;i++)records({...args,op:'record_write',title:'t',text:'v'+(i+1),version:i})
  const latest=records({...args,op:'record_read',versions:true})
  assert.equal(latest.versions.length,19)
  assert.equal(records({...args,op:'record_read',readVersion:3}).text,'v3')
  assert.throws(()=>records({...args,op:'record_read',readVersion:2}))
  records({...args,op:'record_write',title:'t',text:'v3',version:22})
  assert.equal(records({...args,op:'record_read',previous:true}).text,'v22')
})
function fixture(t){
  const folder=fs.mkdtempSync(join(os.tmpdir(),'wn-care-'))
  t.after(()=>fs.rmSync(folder,{recursive:true,force:true}))
  const dir=join(folder,'desktop')
  fs.mkdirSync(dir)
  const store=bindings(dir)
  const config={...store.change([{id:'test'}],{id:'test',revision:0}),care:true,enabled:true,journal:true,port:0,
    toolKey:randomBytes(32).toString('hex'),phoneKey:randomBytes(32).toString('hex')}
  fs.writeFileSync(join(dir,'transport.json'),JSON.stringify(config))
  return {folder,dir,store,config}
}
test('usage is scoped, final usage replaces streaming, duplicate receipts do not count twice',async t=>{
  const {folder,dir}=fixture(t)
  const id='session-'+('a'.repeat(36))
  const session={header:{id}}
  const usage={inputTokens:123,cacheReadTokens:1200,outputTokens:3}
  const event={time:Date.now(),type:'assistant/message',data:{turn:1,step:1,usage,message:'do-not-store'}}
  const d=daily(dir,id)
  d.onEvent({header:{id:'other'}},{...event,data:{...event.data,turn:2}})
  const update={type:'assistant/chunk',data:{turn:1,step:1,chunk:{type:'usage',usage:{inputTokens:120}}}}
  d.onEvent(session,update);d.onEvent(session,event);d.onEvent(session,event);d.onEvent(session,update)
  d.mark('wait');d.mark('unexpected')
  const summary=d.report().days[0]
  assert.equal(summary.calls,1);assert.equal(summary.cached,1200);assert.equal(summary.input,123)
  assert.equal(summary.wait,1);assert.equal(summary.unexpected,undefined)
  d.close()
  const logs=join(folder,'sessions','only',id)
  fs.mkdirSync(logs,{recursive:true})
  const a=zstdCompressSync(JSON.stringify(event)+'\n')
  event.data.step++
  fs.writeFileSync(join(logs,'session.v4.jsonl.zstd'),Buffer.concat([a,zstdCompressSync(JSON.stringify(event)+'\n')]))
  const stats=await importUsage(dir,id,join(folder,'sessions'))
  assert.equal(stats.days[0].calls,2)
  assert.equal(stats.days[0].input,246)
  assert.ok(!fs.readFileSync(join(dir,fs.readdirSync(dir).find(k=>k.endsWith('sqlite')))).includes('do-not-store'))
})

test('desktop records, online dedup, verified offline restore, portable export, revocation safety',async t=>{
  const {folder,dir,store,config}=fixture(t)
  const events=new EventEmitter()
  const sent=[]
  const agent={session:{header:{id:'test'}},status:'idle',followup:m=>sent.push(m)}
  const ctx={get:k=>k==='agents'?{get:()=>agent}:{guard:()=>()=>{}},on(k,f){events.on(k,f);return ()=>events.off(k,f)}}
  fs.writeFileSync(join(dir,'service-running.json'),'interrupted')
  const server=optionalTransport(ctx,store,dir,Date.now,{lockRoot:folder})
  try{
    await once(server,'listening')
    const care=server.care
    assert.equal(care.status().unclean,true)
    const endpoint='http://127.0.0.1:'+server.address().port+'/v1/'
    const post=(route,p,key=config.phoneKey)=>fetch(endpoint+route,{method:'POST',headers:{authorization:'Bearer '+key,'content-type':'application/json'},body:JSON.stringify(p)}).then(r=>r.json())
    const link=await fetch(endpoint+'link',{headers:{authorization:'Bearer '+config.phoneKey}}).then(r=>r.json())
    assert.equal(link.protocol,2);assert.equal(link.minBuild,20)
    assert.equal((await fetch(endpoint+'events',{headers:{authorization:'Bearer '+config.phoneKey,'x-wn-protocol':'7'}})).status,426)
    const event={requestId:'request-123456',text:'测试消息'}
    await post('messages',event);await post('messages',event)
    assert.equal(sent.length,1)
    const ticket=sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
    await post('reply',{ticket,op:'chat_send',text:'回复',additional:['继续']},config.toolKey)
    const day=server.activity().days[0]
    assert.equal(day.incoming,1);assert.equal(day.outgoing,2)
    const write={op:'record_write',kind:'diary',title:'测试日记',version:0,text:'第一版'}
    const saved=care.operate('records',write).record
    assert.equal(saved.version,1)
    assert.throws(()=>care.operate('records',{op:'character_evolve'}))
    const v=vault(dir,config.id,config.revision)
    const first=v.run('backup')
    assert.equal(v.run('backup').unchanged,true)
    assert.throws(()=>v.run('restore','../out'))
    const edit={...write,key:saved.key,version:1,text:'第二版'}
    assert.equal(care.operate('records',edit).record.version,2)
    assert.throws(()=>care.operate('records',{...edit,text:'冲突'}))
    assert.equal(care.operate('records',{kind:'diary',op:'record_read',key:saved.key,previous:true}).record.text,write.text)
    assert.equal(v.run('backup').added,1)
    assert.equal(v.list().total,2)
    assert.ok(v.run('verify',first.key).verified)
    const isolated=v.run('restore',first.key).path
    const newId=JSON.parse(fs.readFileSync(join(isolated,'binding.json'))).id
    assert.notEqual(newId,config.id)
    assert.equal(journal(isolated,newId)({kind:'diary',op:'record_read',key:saved.key}).text,write.text)
    assert.equal(journal(dir,config.id)({kind:'diary',op:'record_read',key:saved.key}).text,edit.text)
    assert.equal(fs.existsSync(join(isolated,'transport.json')),false)
    care.operate('export')
    assert.throws(()=>care.operate('backup'))
    for(let i=0;i<120&&care.status().busy;i++)await pause(50)
    assert.equal(care.status().task.ok,true)
    const out=care.status().task.data.path
    assert.ok(fs.readFileSync(join(out,'聊天记录.txt'),'utf8').includes(event.text))
    assert.ok(fs.readFileSync(join(out,'个人资料','日记.md'),'utf8').includes(edit.text))
    const json=fs.readFileSync(join(out,'可恢复备份','data.json'),'utf8')
    for(const k of [config.phoneKey,config.toolKey,ticket,event.requestId])assert.ok(!json.includes(k))
    const versions=v.list()
    const info=JSON.parse(fs.readFileSync(join(versions.path,'versions',first.key)))
    fs.writeFileSync(join(versions.path,'objects',info.root),'bad')
    assert.throws(()=>v.run('restore',first.key))
    assert.equal(sent.length,1)
  }finally{await new Promise(done=>server.close(done))}
  assert.equal(fs.existsSync(join(dir,'service-running.json')),false)
  assert.equal(events.listenerCount('session/event'),0)
})

test('sticker matching can page without disclosing all tags at once',()=>{
  const stickers=Array.from({length:15},(_,i)=>({id:String(i),label:'开心'}))
  const a=matchStickers(stickers,{limit:6},[])
  const b=matchStickers(stickers,{limit:6,offset:a.nextOffset},[])
  assert.equal(b.items[0].id,'6')
  assert.equal(b.nextOffset,12)
  assert.throws(()=>matchStickers(stickers,{offset:-1},[]))
})
