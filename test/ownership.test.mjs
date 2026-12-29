import test from 'node:test'
import assert from 'node:assert/strict'
import {fork} from 'node:child_process'
import {once} from 'node:events'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import {createHash} from 'node:crypto'
import {bindings} from '../plugin/catalog.js'
import {profiles,defaults} from '../plugin/settings.js'
import {checkLegacy} from '../plugin/legacy.js'
import {mount} from '../plugin/index.js'
import {optionalTransport,startTransport} from '../plugin/transport.js'
import {backup,restore} from '../plugin/snapshot.js'

const start=new Date(2026,11,10,12).getTime(),minute=60000
const occupied={code:'WN_IN_USE'}
function fixture(t){
  const root=fs.mkdtempSync(path.join(os.tmpdir(),'wn-owners-'))
  const lockRoot=path.join(root,'locks')
  const workers=[]
  const make=(folder,id='test-owner')=>{
    const dir=path.join(root,folder)
    const store=bindings(dir)
    store.change([{id}],{id,revision:0})
    profiles(dir).save(id,0,{...defaults,quiet:false,wake:true,minutes:1,limit:3})
    return dir
  }
  const dir=make('primary')
  t.after(async()=>{
    for(const w of workers){
      if(w.exitCode!==null||w.signalCode!==null)continue
      const done=once(w,'exit')
      w.kill()
      await done
    }
    fs.rmSync(root,{recursive:true,force:true})
  })
  async function child(){
    const w=fork(new URL('owner-worker.mjs',import.meta.url),[root],{windowsHide:true})
    workers.push(w)
    assert.equal((await once(w,'message'))[0].ready,true)
    return {w,async ask(input){
      const response=once(w,'message')
      w.send({time:start,...input})
      return (await response)[0]
    }}
  }
  const trace=()=>fs.readFileSync(path.join(root,'delivery.log'),'utf8').trim().split('\n').map(Number)
  return {root,lockRoot,dir,make,child,trace}
}

test('concurrent processes elect one owner and survive exit inside DSH dispatch',{timeout:15000},async t=>{
  const {root,lockRoot,dir,child,trace}=fixture(t)
  const workers=await Promise.all([child(),child()])
  const replies=await Promise.all(workers.map(p=>p.ask({dir})))
  const win=replies.findIndex(r=>r.port>0)
  assert.notEqual(win,-1)
  assert.deepEqual(replies[1-win],occupied)
  assert.throws(()=>backup(dir,root,lockRoot),occupied)
  const a=workers[win],b=workers[1-win]
  const exit=once(a.w,'exit')
  const time=start+minute
  a.w.send({time,crash:true})
  assert.equal((await exit)[0],71)
  assert.deepEqual(trace(),[time])
  const resumed=await b.ask({dir,time})
  assert.equal(resumed.outcome,'reserved')
  assert.equal(resumed.used,1)
  assert.equal((await b.ask({time:time+minute-1})).reason,'interval')
  assert.deepEqual(trace(),[time])
  assert.equal((await b.ask({time:time+minute})).used,2)
  assert.deepEqual(trace(),[time,time+minute])
  assert.equal((await b.ask({stop:true})).stopped,true)
  assert.equal(backup(dir,root,lockRoot).messages,0)
})

test('process exit after phone delivery leaves a durable uncertain receipt, never a replay',{timeout:15000},async t=>{
  const {dir,child,trace}=fixture(t)
  const [a,b]=await Promise.all([child(),child()])
  const send=port=>fetch('http://127.0.0.1:'+port+'/v1/messages',{
    method:'POST',headers:{authorization:'Bearer '+'a'.repeat(64),'content-type':'application/json'},
    body:JSON.stringify({requestId:'crash-mid-dispatch',text:'模拟消息'})
  })
  const first=await a.ask({dir,crash:true})
  const exit=once(a.w,'exit')
  await assert.rejects(send(first.port))
  assert.equal((await exit)[0],71)
  const next=await b.ask({dir})
  const retry=await send(next.port)
  assert.equal(retry.status,200)
  assert.deepEqual(await retry.json(),{requestId:'crash-mid-dispatch',status:'uncertain',duplicate:true})
  assert.deepEqual(trace(),[start])
  await b.ask({stop:true})
})

test('other folders, revisions and twice-restored session IDs cannot bypass a live owner',{timeout:15000},async t=>{
  const {dir,root,lockRoot,make,child}=fixture(t)
  const second=make('other')
  const store=bindings(second)
  store.change([],{revision:1,id:null})
  store.change([{id:'test-owner'}],{revision:2,id:'test-owner'})
  const first=restore(backup(dir,root,lockRoot).dir,root,'later')
  const next=restore(backup(first.dir,root,lockRoot).dir,root,'newest')
  const [a,b]=await Promise.all([child(),child()])
  assert.ok((await a.ask({dir})).port)
  for(const candidate of [second,first.dir,next.dir])
    assert.deepEqual(await b.ask({dir:candidate}),occupied)
  assert.ok((await b.ask({dir:make('third','independent')})).port)
  await b.ask({stop:true})
  await a.ask({stop:true})
  assert.ok((await b.ask({dir:next.dir})).port)
  assert.deepEqual(await a.ask({dir}),occupied)
  await b.ask({stop:true})
  assert.ok((await a.ask({dir})).port)
  await a.ask({stop:true})
})

test('an older restore cannot repeat a wake after the current process exits',{timeout:15000},async t=>{
  const {dir,root,lockRoot,child,trace}=fixture(t)
  const [a,b]=await Promise.all([child(),child()])
  const old=restore(backup(dir,root,lockRoot).dir,root,'old-copy')
  assert.ok((await a.ask({dir})).port)
  const time=start+minute
  assert.equal((await a.ask({time})).used,1)
  const exit=once(a.w,'exit')
  a.w.kill()
  await exit
  assert.deepEqual(await b.ask({dir:old.dir,time}),{code:'WN_STALE'})
  const current=restore(backup(dir,root,lockRoot).dir,root,'current-copy')
  const resumed=await b.ask({dir:current.dir,time})
  assert.equal(resumed.reason,'disabled')
  assert.equal(resumed.used,1)
  assert.deepEqual(trace(),[time])
  await b.ask({stop:true})
})

function channel(dir,lockRoot){
  const store=bindings(dir)
  const config={...store.read(),port:0,enabled:true,scheduler:true,allowProactive:true,
    phoneKey:'a'.repeat(64),toolKey:'b'.repeat(64)}
  const sent=[]
  const agent={status:'idle',session:{header:{id:config.id}},followup:m=>sent.push(m)}
  let count=0
  const services={agents:{get:()=>agent},tools:{guard(){count++;return ()=>{count--}}}}
  const ctx={get:k=>services[k]}
  const save=()=>fs.writeFileSync(path.join(dir,'transport.json'),JSON.stringify(config))
  const launch=()=>optionalTransport(ctx,store,dir,()=>start,{lockRoot})
  return {options:{ctx,store,dir,lockRoot,config},sent,guards:()=>count,launch,save,services}
}

test('port and configuration errors release ownership and unregister the DSH guard',async t=>{
  const {dir,lockRoot,make}=fixture(t)
  const a=channel(dir,lockRoot),b=channel(make('second','other'),lockRoot)
  a.save()
  const first=a.launch()
  await once(first,'listening')
  try{
    assert.throws(a.launch,occupied)
    assert.equal(a.guards(),1)
    b.options.config.port=first.address().port
    b.save()
    const failed=b.launch()
    assert.equal((await once(failed,'error'))[0].code,'EADDRINUSE')
    assert.equal(b.guards(),0)
    b.options.config.port=0
    b.save()
    const reopened=b.launch()
    await once(reopened,'listening')
    await reopened.retire()
    assert.equal(b.guards(),0)
  }finally{await first.retire()}
  assert.equal(a.guards(),0)
  const old=path.join(dir,'wake-'+createHash('sha256').update(a.options.config.id).digest('hex')+'.json.lock')
  fs.writeFileSync(old,'legacy')
  assert.throws(a.launch,occupied)
  assert.equal(a.guards(),0)
  assert.equal(fs.readFileSync(old,'utf8'),'legacy')
})

const clear='  TCP    0.0.0.0:135       0.0.0.0:0       LISTENING\n'
const occupiedPort='  TCP    [::]:3102         [::]:0          LISTENING\n'
test('desktop preflight blocks old ports, ignores remote endpoints and fails closed when unavailable',()=>{
  checkLegacy(()=>clear+' TCP  127.0.0.1:34102  127.0.0.1:3102  ESTABLISHED')
  for(const p of [3100,3101,3102])
    assert.throws(()=>checkLegacy(()=>clear+' TCP  127.0.0.1:'+p+'  0.0.0.0:0  LISTENING'),{code:'WN_LEGACY'})
  assert.throws(()=>checkLegacy(()=>occupiedPort),{code:'WN_LEGACY'})
  assert.throws(()=>checkLegacy(()=>''),{code:'WN_CHECK'})
  assert.throws(()=>checkLegacy(()=>{throw Error()}),{code:'WN_CHECK'})
})
test('a returning old service stops wake and phone delivery without spending an attempt',async t=>{
  const {dir,lockRoot}=fixture(t)
  const {options,sent}=channel(dir,lockRoot)
  let time=start,table=occupiedPort
  const open=()=>startTransport({...options,now:()=>time,legacyCheck:()=>checkLegacy(()=>table)})
  assert.throws(open,{code:'WN_LEGACY'})
  table=clear
  const server=open()
  await once(server,'listening')
  const post=async()=>fetch('http://127.0.0.1:'+server.address().port+'/v1/messages',{
    method:'POST',headers:{authorization:'Bearer '+options.config.phoneKey,'content-type':'application/json'},
    body:JSON.stringify({requestId:'msg-20261210',text:'test'})})
  try{
    table=occupiedPort
    time+=minute
    server.wake.tick()
    assert.equal(server.wake.status().reason,'legacy')
    table=clear
    assert.equal((await post()).status,503)
    const url='http://127.0.0.1:'+server.address().port+'/v1/'
    const headers={authorization:'Bearer '+options.config.phoneKey}
    assert.equal((await fetch(url+'ready',{headers})).status,503)
    assert.equal((await fetch(url+'wake',{headers}).then(r=>r.json())).reason,'legacy')
    assert.equal((await fetch(url+'media',{method:'POST',headers,body:'test'})).status,503)
    assert.equal(sent.length,0)
    const file=fs.readdirSync(dir).find(f=>f.startsWith('wake-'))
    assert.equal(JSON.parse(fs.readFileSync(path.join(dir,file))).used,0)
  }finally{await server.retire()}
})

test('old service appearing at phone submission or during a reply blocks the write',async t=>{
  const {dir,lockRoot}=fixture(t)
  const {options,sent}=channel(dir,lockRoot)
  let table=clear
  const open=async()=>{
    const server=startTransport({...options,now:()=>start,legacyCheck:()=>checkLegacy(()=>table)})
    await once(server,'listening')
    return server
  }
  let server=await open()
  const request=(route,key,data)=>fetch('http://127.0.0.1:'+server.address().port+'/v1/'+route,{
    method:data?'POST':'GET',headers:{authorization:'Bearer '+key,'content-type':'application/json'},
    body:JSON.stringify(data)})
  const {phoneKey,toolKey}=options.config
  const incoming={requestId:'mock-request-111',text:'ping'}
  try{
    table=occupiedPort
    assert.equal((await request('messages',phoneKey,incoming)).status,503)
    assert.equal(sent.length,0)
    await server.retire()
    table=clear
    server=await open()
    assert.equal((await request('messages',phoneKey,incoming)).status,200)
    assert.equal(sent.length,1)
    const ticket=sent[0].content[0].text.match(/[a-f0-9]{48}/)[0]
    table=occupiedPort
    assert.equal((await request('reply',toolKey,{text:'pong',ticket})).status,503)
    const {events}=await request('events',phoneKey).then(r=>r.json())
    assert.deepEqual(events.map(e=>e.kind),['user'])
  }finally{await server.retire()}
})

test('desktop displays a conflict, refuses changes and does not retain a second tool guard',async t=>{
  const {dir,lockRoot}=fixture(t)
  const {options,services,guards,save,launch}=channel(dir,lockRoot)
  save()
  const server=launch()
  await once(server,'listening')
  let handler,inject
  services.sessions={list:()=>[{header:{id:options.config.id}}]}
  services.webServer={register(o){handler=o.handler}}
  const off=mount({...options.ctx,on(k,fn){inject=fn}},dir,{lockRoot})
  try{
    const env=[]
    inject(env)
    const call=async method=>{
      const req={method,headers:{'x-whalenest':env[0].value.token,'content-type':'application/json'},
        url:env[0].value.route,socket:{remoteAddress:'127.0.0.1'},setEncoding(){},
        async *[Symbol.asyncIterator](){yield JSON.stringify({revision:1,id:null})}}
      let status,data
      await handler(req,{writeHead(code){status=code},end(raw){data=JSON.parse(raw)}})
      return {status,...data}
    }
    assert.deepEqual((await call('GET')).wake,{reason:'occupied',paused:true})
    assert.equal((await call('POST')).status,409)
    assert.equal(guards(),1)
    assert.equal(options.store.read().revision,1)
  }finally{off();await server.retire()}
})
