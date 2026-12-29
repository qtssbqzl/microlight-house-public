import assert from 'node:assert/strict'
import {once} from 'node:events'
import {createHash,randomBytes} from 'node:crypto'
import fs from 'node:fs'
import path from 'node:path'
import os from 'node:os'
import {pathToFileURL} from 'node:url'
import {bindings} from '../plugin/catalog.js'
import {historyStore} from '../plugin/history.js'
import {startTransport} from '../plugin/transport.js'

export const hash=value=>createHash('sha256').update(value).digest('hex')
export const ticketFor=i=>hash('ticket-'+i).slice(0,48)
const text=i=>'模拟消息 '+i+' · 这段文字只用于本机历史记录测试。'
export const messageFor=i=>({requestId:'sample-phone-'+i,text:text(i)})
export const responseFor=i=>'模拟回复 '+i
export function seed(dir,pairs){
  const id='bench-session'
  const store=bindings(dir)
  store.change([{id}],{id,revision:0})
  const file=path.join(dir,'channel-'+hash(JSON.stringify([id,1]))+'.json')
  const ledger={seq:0,events:[],requests:{}}
  const history=historyStore(file+'.history',ledger)
  const start=Date.now()-pairs*1000
  for(let i=0;i<pairs;i++){
    const {requestId,text}=messageFor(i),time=start+1000*i
    const key=hash(requestId)
    ledger.lastIncoming=key
    ledger.requests[key]={requestId,hash:hash(text),ticket:hash(ticketFor(i)),status:'replied',at:time,
      responseHash:hash(JSON.stringify([responseFor(i),null]))}
    ledger.events.push({seq:++ledger.seq,kind:'user',requestId,text,time},
      {seq:++ledger.seq,kind:'agent',requestId,text:responseFor(i),time:time+1})
    const old=history.prepare(ledger)
    if(old)history.remember(old)
  }
  fs.writeFileSync(file,JSON.stringify(ledger))
  return {file,store}
}

export async function host(dir,lockRoot,extra={}){
  const store=bindings(dir)
  const config={...store.read(),port:0,phoneKey:randomBytes(32).toString('hex'),toolKey:randomBytes(32).toString('hex'),...extra}
  const tickets=[]
  const agent={session:{header:{id:config.id}},status:'idle',followup(m){
    tickets.push(m.content[0].text.match(/[a-f0-9]{48}/)[0])
  }}
  const ctx={get:()=>({get:()=>agent})}
  const server=startTransport({dir,store,ctx,config,lockRoot})
  await once(server,'listening')
  const base='http://127.0.0.1:'+server.address().port+'/v1/'
  async function request(route,data){
    const key=['query','reply'].includes(route)?config.toolKey:config.phoneKey
    const r=await fetch(base+route,{method:data?'POST':'GET',headers:{authorization:'Bearer '+key,
      'content-type':'application/json'},body:JSON.stringify(data)})
    return {code:r.status,...await r.json()}
  }
  return {request,tickets,base,phoneKey:config.phoneKey,close:()=>new Promise(done=>server.close(done))}
}

const median=values=>Number(values.slice().sort((a,b)=>a-b)[Math.floor(values.length/2)].toFixed(2))
async function benchmark(pairs){
  const root=fs.mkdtempSync(path.join(os.tmpdir(),'wn-benchmark-'))
  const dir=path.join(root,'data')
  let server
  try{
    const {file}=seed(dir,pairs)
    const originalBytes=fs.statSync(file).size
    const launches=[],roundTrips=[]
    for(let n=0;n<6;n++){
      const before=performance.now()
      server=await host(dir,root)
      launches.push(performance.now()-before)
      if(n!==5){await server.close();server=null}
    }
    const {request,tickets}=server
    const page=await request('history?before=261&limit=20')
    assert.equal(page.events[0].seq,241)
    assert.equal(page.events.at(-1).seq,260)
    assert.equal((await request('messages',messageFor(0))).duplicate,true)
    assert.equal(tickets.length,0)
    for(let i=pairs;i<pairs+9;i++){
      const before=performance.now()
      assert.equal((await request('messages',messageFor(i))).status,'queued')
      assert.equal((await request('reply',{ticket:tickets.at(-1),text:responseFor(i)})).status,'replied')
      roundTrips.push(performance.now()-before)
    }
    console.log(JSON.stringify({events:pairs*2,originalBytes,firstOpenMs:+launches[0].toFixed(2),
      restartMedianMs:median(launches.slice(1)),sendAndReplyMedianMs:median(roundTrips)}))
  }finally{
    if(server)await server.close()
    fs.rmSync(root,{recursive:true,force:true})
  }
}
if(process.argv[1]&&pathToFileURL(process.argv[1]).href===import.meta.url)
  for(const pairs of [1000,10000])await benchmark(pairs)
