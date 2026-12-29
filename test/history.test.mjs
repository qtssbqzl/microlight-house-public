import {test} from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import {once} from 'node:events'
import {randomBytes} from 'node:crypto'
import {spawn} from 'node:child_process'
import {bindings} from '../plugin/catalog.js'
import {startTransport} from '../plugin/transport.js'
import {historyStore} from '../plugin/history.js'
import {backup,restore,verify} from '../plugin/snapshot.js'

function temp(t){
  const root=fs.mkdtempSync(path.join(os.tmpdir(),'wn-history-'))
  t.after(()=>fs.rmSync(root,{force:true,recursive:true}))
  return root
}
const seq=(lo,n)=>Array.from({length:n},(_,i)=>lo+i)
const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=','base64')
async function channel(dir){
  const store=bindings(dir)
  const config={...store.read(),port:0,phoneKey:randomBytes(32).toString('hex'),toolKey:randomBytes(32).toString('hex')}
  let ticket
  const agent={session:{header:{id:config.id}},followup(m){ticket=m.content[0].text.match(/回执编号 ([a-f0-9]{48})/)[1]}}
  const ctx={get:k=>k==='agents'?{get:id=>id===config.id?agent:null}:null}
  const server=startTransport({dir,config,store,ctx,lockRoot:path.dirname(dir)})
  await once(server,'listening')
  const port=server.address().port
  const request=async(route,data,key=config.phoneKey)=>{
    const binary=Buffer.isBuffer(data)
    const res=await fetch('http://127.0.0.1:'+port+'/v1/'+route,{
      method:data?'POST':'GET',body:binary?data:JSON.stringify(data),
      headers:{authorization:'Bearer '+key,'content-type':binary?'image/png':'application/json'}
    })
    if(res.ok&&route.startsWith('media/'))return Buffer.from(await res.arrayBuffer())
    return {code:res.status,...await res.json()}
  }
  return {port,config,request,tool:(route,data)=>request(route,{ticket,...data},config.toolKey),
    close:()=>new Promise(done=>server.close(done))}
}

test('1,120 events survive restart, two-way paging, historical attachments, quotes and restored binding',{timeout:60000},async t=>{
  const root=temp(t)
  const source=path.join(root,'source')
  bindings(source).change([{id:'sim'}],{id:'sim',revision:0})
  let host=await channel(source)
  try{
    const {id}=await host.request('media',png)
    for(let i=0;i<160;i++){
      const msg={requestId:'phone-event-'+i,text:'你好 '+i,mediaId:i===0?id:undefined}
      assert.equal((await host.request('messages',msg)).status,'queued')
      assert.equal((await host.tool('reply',{text:'收到',action:'抱抱',additional:['一','二','三','四','五']})).count,6)
    }
    await host.close()
    host=await channel(source)
    const first=await host.request('history?before=51')
    assert.deepEqual(first.events.map(e=>e.seq),seq(1,50))
    assert.equal(first.more,false)
    assert.equal(first.events[0].attachment.id,id)
    assert.equal((await host.request('messages',{requestId:'older-quote-1',replyTo:1,text:'看这里'})).code,200)
    assert.equal((await host.request('events?latest=1')).events.at(-1).quoted.text,'你好 0')
    assert.equal((await host.tool('query',{op:'media_view',mediaId:id})).content.data,png.toString('base64'))
    const old=await host.tool('query',{op:'chat_history',before:260,limit:20})
    assert.deepEqual(old.events.map(e=>e.seq),seq(240,20))
    assert.equal(old.nextBefore,240)
    const archived=await host.request('history?before=763&limit=24')
    assert.deepEqual(archived.events.map(e=>e.seq),seq(739,24))
    assert.equal((await host.request('history',undefined,host.config.toolKey)).code,401)
    for(const query of ['before=0','before=1200','before=4.1','limit=51','limit=-1'])
      assert.equal((await host.request('history?'+query)).code,400)
    await host.close()
    const snap=backup(source,root,root)
    assert.equal(snap.media,1)
    assert.equal(snap.messages,1121)
    assert.equal(snap.earlierUnavailable,0)
    const restored=restore(snap.dir,root,'another')
    assert.equal(restored.messages,1121)
    host=await channel(restored.dir)
    assert.deepEqual(await host.request('media/'+id),png)
    assert.equal((await host.request('history?before=2')).events[0].attachment.id,id)
    assert.equal((await host.request('messages',{requestId:'phone-event-0',text:'retry'})).code,409)
    let after=0
    for(;;){
      const page=await host.request('events?after='+after)
      assert.deepEqual(page.events.map(e=>e.seq),seq(after+1,Math.min(50,1121-after)))
      after=page.cursor
      if(!page.more)break
    }
    assert.equal(after,1121)
    const top=await host.request('history')
    assert.equal((await host.request('messages',{requestId:'late-user-message',text:'new'})).code,200)
    assert.equal((await host.tool('reply',{mediaId:id,replyTo:1})).code,200)
    const previous=await host.request('history?before='+top.nextBefore)
    assert.equal(previous.events.at(-1).seq,top.events[0].seq-1)
    if(process.env.WN_JAVA_CP){
      const child=spawn(process.env.WN_JAVA,['-cp',process.env.WN_JAVA_CP,'PhoneSmoke',String(host.port),'archive'],{windowsHide:true,stdio:['pipe','ignore','inherit']})
      child.stdin.end(host.config.phoneKey+'\n')
      assert.equal((await once(child,'close'))[0],0)
    }
    const folder=path.join(snap.dir,'history')
    const file=path.join(folder,fs.readdirSync(folder)[0])
    fs.appendFileSync(file,'x')
    assert.throws(()=>verify(snap.dir),/历史分段/)
    assert.throws(()=>restore(snap.dir,root,'bad'),/历史分段/)
  }finally{await host.close()}
})

test('a legacy gap is explicit and does not grow when new events roll over',()=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'wn-legacy-'))
  try{
    const chat={seq:570,events:seq(71,500).map(seq=>({seq}))}
    const archive=historyStore(dir,chat)
    for(let n=0;n<750;n++){
      chat.events.push({seq:++chat.seq})
      const older=archive.prepare(chat)
      if(older)archive.remember(older)
    }
    const reopened=historyStore(dir,chat)
    assert.equal(reopened.missing,70)
    const oldest=reopened.before(chat,74,50)
    assert.deepEqual(oldest.events.map(e=>e.seq),[71,72,73])
    assert.equal(oldest.more,false)
    assert.equal(oldest.earlierUnavailable,70)
    assert.deepEqual(reopened.range(chat,70,1320).map(e=>e.seq),seq(71,1250))
  }finally{fs.rmSync(dir,{recursive:true,force:true})}
})

test('a block becomes visible only through a committed index, missing or reordered blocks fail closed',t=>{
  const folder=temp(t)
  const chat={seq:500,events:seq(1,500).map(seq=>({seq}))}
  const store=historyStore(folder,chat)
  const draft=structuredClone(chat)
  draft.events.push({seq:++draft.seq})
  store.prepare(draft)
  assert.equal(historyStore(folder,chat).before(chat,501,1).events[0].seq,500)
  draft.events.push(...seq(502,250).map(seq=>({seq})))
  draft.seq=751
  store.prepare(draft)
  const swapped=structuredClone(draft)
  swapped.archive.blocks.reverse()
  assert.throws(()=>historyStore(folder,swapped),/历史分段/)
  fs.unlinkSync(path.join(folder,draft.archive.blocks[0]+'.json'))
  assert.throws(()=>historyStore(folder,draft),/历史分段/)
})

test('filtered history advances across sparse archived blocks and keeps chronological order',t=>{
  const dir=path.join(temp(t),'blocks')
  const chat={events:[],seq:0}
  const h=historyStore(dir,chat)
  for(let i=1;i<=1002;i++){
    chat.events.push({seq:++chat.seq,kind:[1,250,251,502].includes(i)?'agent':'user'})
    h.prepare(chat)
  }
  const page=h.before(chat,1003,2,'agent')
  assert.equal(page.events.length,0)
  assert.equal(page.more,true)
  const next=h.before(chat,page.nextBefore,2,'agent')
  assert.deepEqual(next.events.map(e=>e.seq),[251,502])
  const end=h.before(chat,next.nextBefore,2,'agent')
  assert.deepEqual(end.events.map(e=>e.seq),[1,250])
  assert.equal(end.more,false)
})
