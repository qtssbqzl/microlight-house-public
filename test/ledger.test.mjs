import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import http from 'node:http'
import {once} from 'node:events'
import {spawn} from 'node:child_process'
import {randomBytes} from 'node:crypto'
import {openLedger} from '../plugin/ledger.js'
import {backup,restore} from '../plugin/snapshot.js'
import {seed,host,messageFor,responseFor,ticketFor,hash} from './history-bench.mjs'

import {daily} from '../plugin/daily.js'

test('deep restore folders support the ledger, usage and owner locks after reopening',async t=>{
  const tmp=path.resolve(os.tmpdir())
  const root=fs.mkdtempSync(path.join(tmp,'wn-path-'))
  assert.equal(path.dirname(root),tmp)
  t.after(()=>fs.rmSync(root,{recursive:true,force:true}))
  const deep=path.join(root,...Array(9).fill('long directory for restore'))
  const dir=path.join(deep,'restored')
  fs.mkdirSync(dir,{recursive:true})
  const {file}=seed(dir,2)
  assert.ok(file.length>260)
  const first=await host(dir,path.join(deep,'owners'))
  await first.close()
  const stats=daily(dir,'bench-session')
  try{stats.mark('waitMs',250)}finally{stats.close()}
  const again=await host(dir,path.join(deep,'owners'))
  try{assert.ok(fs.existsSync(file+'.sqlite'))}finally{await again.close()}
})

function fixture(t,pairs=1){
  const root=fs.mkdtempSync(path.join(os.tmpdir(),'wn-index-'))
  t.after(()=>fs.rmSync(root,{recursive:true,force:true}))
  const dir=path.join(root,'source')
  const {file}=seed(dir,pairs)
  return {root,dir,file}
}

test('Java reconnects across 1,201 events after lost acknowledgement, HTTP outage and sequence gap',{timeout:30000,skip:!process.env.WN_JAVA_CP},async t=>{
  const {dir,root}=fixture(t,600)
  const phoneKey=randomBytes(32).toString('hex')
  const h=await host(dir,root,{phoneKey})
  let writes=0,queries=0,outage=true,gap=true
  const proxy=http.createServer(async(req,res)=>{
    const chunks=[]
    for await(const chunk of req)chunks.push(chunk)
    const route=req.url.slice(4)
    const headers={authorization:req.headers.authorization,'content-type':'application/json'}
    if(route!=='ready')headers['x-channel-instance']=req.headers['x-channel-instance']||'missing'
    if(route==='events?after=200'&&outage){outage=false;res.writeHead(503);res.end();return}
    const r=await fetch(h.base+route,{method:req.method,headers,body:chunks.length?Buffer.concat(chunks):undefined})
    const body=await r.json()
    if(route==='messages'&&++writes===1){res.destroy();return}
    if(route==='receipt')queries++
    if(route==='events?after=450'&&gap){gap=false;body.events[0].seq++}
    res.writeHead(r.status,{'content-type':'application/json'})
    res.end(JSON.stringify(body))
  })
  proxy.listen(0,'127.0.0.1')
  await once(proxy,'listening')
  try{
    const child=spawn(process.env.WN_JAVA,['-cp',process.env.WN_JAVA_CP,'PhoneSmoke',String(proxy.address().port),'reconnect'],
      {windowsHide:true,stdio:['pipe','ignore','inherit']})
    child.stdin.end(phoneKey+'\n')
    assert.equal((await once(child,'close'))[0],0)
    assert.equal(writes,2)
    assert.equal(queries,2)
    assert.equal(h.tickets.length,1)
  }finally{proxy.close();proxy.closeAllConnections();await h.close()}
})

test('receipt exposes only delivery status and blocks other instances and tool keys',async t=>{
  const {dir,root}=fixture(t)
  const phoneKey=randomBytes(32).toString('hex'),toolKey=randomBytes(32).toString('hex')
  const h=await host(dir,root,{phoneKey,toolKey})
  try{
    const {requestId}=messageFor(0)
    const {instance}=await h.request('ready')
    const call=(key,instance)=>fetch(h.base+'receipt',{method:'POST',body:JSON.stringify({requestId}),
      headers:{authorization:'Bearer '+key,'content-type':'application/json','x-channel-instance':instance}})
    assert.equal((await call(toolKey,instance)).status,401)
    assert.equal((await call(phoneKey,'old')).status,409)
    assert.deepEqual(await (await call(phoneKey,instance)).json(),{requestId,status:'replied'})
    assert.equal((await h.request('receipt',{requestId:'short'})).code,400)
    assert.equal(h.tickets.length,0)
  }finally{await h.close()}
})

test('20,000 events upgrade once, open without reading old bodies, page, deduplicate and restore',{timeout:60000},async t=>{
  const {dir,root,file}=fixture(t,10000)
  const original=fs.readFileSync(file)
  const upgraded=await host(dir,root)
  await upgraded.close()
  assert.deepEqual(fs.readFileSync(file+'.pre-sqlite'),original)
  assert.equal(JSON.parse(fs.readFileSync(file)).format,'whalenest-ledger-1')
  const read=fs.readFileSync
  let reads=0
  const watch=t.mock.method(fs,'readFileSync',function(fileName,...args){
    if(String(fileName).startsWith(file+'.history'+path.sep))reads++
    return read.call(this,fileName,...args)
  })
  const {request,tickets,close}=await host(dir,root)
  try{
    assert.equal(reads,0)
    const latest=await request('events?latest=1')
    assert.equal(latest.events.at(-1).seq,20000)
    assert.equal(reads,0)
    const page=await request('history?before=261&limit=20')
    assert.equal(reads,2)
    assert.deepEqual(page.events.map(e=>e.seq),Array.from({length:20},(_,i)=>i+241))
    watch.mock.restore()
    for(const i of [0,5000,9999]){
      const msg=messageFor(i),ticket=ticketFor(i)
      assert.equal((await request('messages',msg)).duplicate,true)
      assert.equal((await request('messages',{...msg,text:'更改内容'})).code,409)
      assert.equal((await request('reply',{ticket,text:responseFor(i)})).duplicate,true)
      assert.equal((await request('reply',{ticket,text:'其他回复'})).code,409)
      assert.equal((await request('query',{ticket,op:'chat_history',before:3,limit:2})).events[0].seq,1)
    }
    assert.equal(tickets.length,0)
    assert.equal((await request('messages',{...messageFor(10000),replyTo:1})).status,'queued')
    assert.equal((await request('reply',{ticket:tickets[0],text:'好'})).status,'replied')
    const end=await request('events?after=19999')
    assert.deepEqual(end.events.map(e=>e.seq),[20000,20001,20002])
    assert.equal(end.events[1].quoted.text,messageFor(0).text)
  }finally{await close()}
  const snap=backup(dir,root,root)
  assert.equal(snap.messages,20002)
  const raw=fs.readFileSync(path.join(snap.dir,'data.json'),'utf8')
  for(const sensitive of [ticketFor(0),hash(ticketFor(0)),hash(tickets[0]),messageFor(10000).requestId])
    assert.ok(!raw.includes(sensitive))
  const copy=restore(snap.dir,root,'next-id')
  const reopened=await host(copy.dir,root)
  try{
    for(const i of [0,5000,10000])assert.equal((await reopened.request('messages',messageFor(i))).code,409)
    assert.equal((await reopened.request('reply',{ticket:tickets[0],text:'好'})).code,403)
    assert.equal((await reopened.request('history?before=2')).events[0].text,messageFor(0).text)
    assert.equal(reopened.tickets.length,0)
  }finally{await reopened.close()}
})

test('upgrade retains unresolved requests, usable tickets, proactive IDs and retired keys',async t=>{
  const {file,dir,root}=fixture(t,3)
  const legacy=JSON.parse(fs.readFileSync(file))
  const request=i=>legacy.requests[hash(messageFor(i).requestId)]
  request(0).status='uncertain'
  request(1).status='queued'
  request(2).at=Date.now()-86400001
  for(const i of [0,1,2])delete request(i).responseHash
  request(2).status='queued'
  legacy.retired=[hash('old-retired-id')]
  legacy.proactive={[hash('proactive-demo')]:{hash:hash(JSON.stringify(['模拟',null]))}}
  fs.writeFileSync(file,JSON.stringify(legacy))
  for(let round=0;round<2;round++){
    const h=await host(dir,root,{allowProactive:true})
    try{
      assert.equal((await h.request('messages',messageFor(0))).status,'uncertain')
      assert.equal((await h.request('reply',{ticket:ticketFor(0),text:'模拟'})).code,409)
      assert.equal((await h.request('query',{ticket:ticketFor(0),op:'presence_status'})).code,403)
      const reply=await h.request('reply',{ticket:ticketFor(1),text:'收到'})
      assert.equal(reply.status,'replied')
      assert.equal(!!reply.duplicate,!!round)
      assert.equal((await h.request('reply',{ticket:ticketFor(2),text:'过期'})).code,409)
      assert.equal((await h.request('messages',{requestId:'old-retired-id',text:'模拟'})).code,409)
      const active={op:'chat_initiate',messageId:'proactive-demo',text:'模拟'}
      assert.equal((await h.request('reply',active)).duplicate,true)
      assert.equal((await h.request('reply',{...active,text:'其他'})).code,409)
      assert.equal(h.tickets.length,0)
    }finally{await h.close()}
  }
})

test('a failed commit cannot publish a half-written request or block',t=>{
  const {file}=fixture(t,250)
  const db=openLedger(file)
  const key=hash('new-message-001')
  const e={seq:501,time:Date.now(),kind:'agent',requestId:'agent:new-message-001',text:'模拟'}
  const next=()=>({...db.initial,seq:501,events:[...db.initial.events,e]})
  try{
    e.invalid=1n
    assert.throws(()=>db.commit(next(),{key,proactive:hash(e.text)}),/BigInt/)
    assert.equal(db.proactive(key),undefined)
    assert.equal(db.initial.events.length,500)
    assert.equal(db.initial.archive.blocks.length,0)
    delete e.invalid
    db.commit(next(),{key,proactive:hash(e.text)})
  }finally{db.close()}
  const copy=openLedger(file)
  try{
    assert.equal(copy.initial.seq,501)
    assert.equal(copy.initial.archive.blocks.length,1)
    assert.equal(copy.proactive(key).hash,hash(e.text))
    assert.equal(copy.history.before(copy.initial,502,1).events[0].text,'模拟')
  }finally{copy.close()}
})

test('partial migration retries safely, missing database or a mismatched manifest blocks opening and backup',t=>{
  const {file,root,dir}=fixture(t)
  const original=fs.readFileSync(file)
  fs.writeFileSync(file,'')
  assert.throws(()=>openLedger(file))
  assert.ok(!fs.existsSync(file+'.sqlite'))
  fs.writeFileSync(file,original)
  openLedger(file).close()
  const marker=fs.readFileSync(file,'utf8')
  fs.writeFileSync(file,original)
  openLedger(file).close()
  assert.equal(fs.readFileSync(file,'utf8'),marker)
  fs.writeFileSync(file,JSON.stringify({...JSON.parse(marker),instance:'unrelated'}))
  assert.throws(()=>openLedger(file),/不匹配/)
  assert.throws(()=>backup(dir,root,root),/不匹配/)
  fs.writeFileSync(file,marker)
  fs.unlinkSync(file+'.sqlite')
  assert.throws(()=>openLedger(file),/缺失/)
  assert.throws(()=>backup(dir,root,root),/缺失/)
  assert.deepEqual(fs.readFileSync(file+'.pre-sqlite'),original)
})

test('a changed archive is rechecked and corruption cannot be hidden by cached metadata',t=>{
  const {file,dir,root}=fixture(t,500)
  const db=openLedger(file)
  const block=path.join(file+'.history',db.initial.archive.blocks[0]+'.json')
  db.close()
  fs.utimesSync(block,new Date(0),new Date(0))
  openLedger(file).close()
  const active=openLedger(file)
  try{
    fs.appendFileSync(block,'!')
    assert.throws(()=>active.history.before(active.initial,5,3),/历史分段/)
  }finally{active.close()}
  assert.throws(()=>openLedger(file),/历史分段/)
  assert.throws(()=>backup(dir,root,root),/历史分段/)
})
