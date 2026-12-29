import assert from 'node:assert/strict'
import {once} from 'node:events'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import {randomBytes} from 'node:crypto'
import {bindings} from '../plugin/catalog.js'
import {profiles,defaults} from '../plugin/settings.js'
import {journal} from '../plugin/journal.js'
import {startTransport} from '../plugin/transport.js'
import {changeover} from '../plugin/changeover.js'
import {verify} from '../plugin/snapshot.js'

const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=','base64')
const key=()=>randomBytes(32).toString('hex')
const source='lab-before',destination='lab-after'

export async function rehearse(){
  const root=fs.mkdtempSync(path.join(os.tmpdir(),'wn-rehearsal-'))
  const original=path.join(root,'original')
  const servers=[],wakes=[],times=[]
  let time=new Date(2026,10,18,12).getTime(),rejectNext=false
  const liveCount=()=>servers.filter(s=>s.listening).length
  async function open(dir){
    assert.equal(liveCount(),0,'不能同时开启两个通道')
    const store=bindings(dir)
    const config={...store.read(),phoneKey:key(),toolKey:key(),port:0,journal:true,allowProactive:true,scheduler:true}
    const {id}=config
    const sent=[]
    const agent={session:{header:{id}},status:'idle',followup(message){
      const text=message.content[0].text
      sent.push(text)
      if(text.includes('【微光小屋 · 自主时刻】')){wakes.push(id);times.push(time)}
    }}
    const ctx={get:name=>name==='agents'?{get:k=>k===id?agent:null}:null}
    const server=startTransport({ctx,store,dir,config,lockRoot:root,now:()=>time})
    servers.push(server)
    try{
      await once(server,'listening')
      const request=async(route,body,auth=config.phoneKey)=>{
        const bytes=Buffer.isBuffer(body)
        const res=await fetch('http://127.0.0.1:'+server.address().port+'/v1/'+route,{
          method:body?'POST':'GET',redirect:'error',headers:{
            authorization:'Bearer '+auth,'content-type':bytes?'image/png':'application/json'
          },body:bytes?body:JSON.stringify(body)})
        if(route.startsWith('media/'))return Buffer.from(await res.arrayBuffer())
        return {status:res.status,...await res.json()}
      }
      assert.equal((await request('ready')).ready,true)
      if(rejectNext){rejectNext=false;throw Error('模拟新通道验收失败')}
      const ticket=()=>sent.at(-1).match(/[a-f0-9]{48}/)[0]
      const tool=(route,data)=>request(route,data,config.toolKey)
      return {server,dir,id,config,agent,request,ticket,tool}
    }catch(err){
      if(server.listening)await new Promise(done=>server.close(done))
      throw err
    }
  }
  function advance(minutes){
    time+=minutes*60000
    for(const s of servers)s.wake.tick()
    assert.equal(liveCount(),1)
  }
  function enable(slot){
    const p=profiles(slot.dir),state=p.read(slot.id)
    assert.equal(state.values.wake,false)
    assert.equal(state.values.evolve,false)
    p.save(slot.id,state.version,{...state.values,wake:true})
    slot.server.wake.tick()
  }
  try{
    fs.mkdirSync(original)
    bindings(original).change([{id:source}],{id:source,revision:0})
    profiles(original).save(source,0,{...defaults,name:'虚构角色',identity:'试验员',wake:true,evolve:true,minutes:5,limit:3})
    const first=await open(original)
    const control=changeover({initial:first,parent:root,open,lockRoot:root})
    advance(5)
    assert.deepEqual(wakes,[source])
    const ticket=first.ticket()
    for(const kind of ['memory','diary','notes']){
      const args={ticket,op:'record_write',kind,key:'sea',title:'海边',text:'虚构的灯塔',version:0}
      assert.equal((await first.tool('query',args)).version,1)
      assert.equal((await first.tool('query',{...args,text:'虚构的蓝色灯塔',version:1})).version,2)
    }
    assert.equal((await first.tool('query',{ticket,op:'wake_rest',minutes:10})).outcome,'rest')
    const image=await first.request('media',png)
    assert.equal((await first.request('stickers',{id:image.id,label:'试验图片'})).saved,true)
    const message={requestId:'demo-client-0001',text:'看海',mediaId:image.id}
    assert.equal((await first.request('messages',message)).status,'queued')
    const prior=first.ticket()
    assert.equal((await first.tool('reply',{ticket:prior,text:'好',replyTo:1,action:'抱抱',additional:['走吧']})).status,'replied')
    first.agent.status='running'
    await assert.rejects(control.move(destination),{status:409})
    assert.equal(control.current(),first)
    first.agent.status='idle'

    rejectNext=true
    const attempt=control.move(destination)
    await assert.rejects(control.move(destination),/另一项切换/)
    await assert.rejects(attempt,/模拟新通道验收失败/)
    assert.equal(control.current().dir,original)
    assert.equal(liveCount(),1)
    const recovered=control.current()
    assert.equal((await recovered.request('ready')).ready,true)
    assert.equal((await recovered.request('events')).cursor,3)
    assert.equal((await recovered.request('messages',message)).duplicate,true)
    assert.equal((await recovered.request('events')).cursor,3)
    const {checkpoint}=await control.move(destination)
    const next=control.current()
    assert.equal(verify(checkpoint.dir).media,1)
    assert.equal((await next.request('events',undefined,first.config.phoneKey)).status,401)
    assert.equal((await next.tool('query',{ticket:prior,op:'chat_history'})).status,403)
    assert.equal((await next.request('messages',message)).status,409)
    const history=(await next.request('events')).events
    assert.equal(history.length,3)
    assert.equal(history[1].quoted.seq,1)
    assert.equal(history[1].action,'抱抱')
    assert.equal((await next.request('stickers')).items[0].label,'试验图片')
    assert.deepEqual(await next.request('media/'+image.id),png)
    const records=journal(next.dir,destination)
    for(const kind of ['memory','diary','notes']){
      assert.equal(records({op:'record_read',kind,key:'sea',previous:true}).text,'虚构的灯塔')
      assert.equal(records({op:'record_read',kind,key:'sea'}).text,'虚构的蓝色灯塔')
    }
    enable(next)
    advance(6)
    assert.deepEqual(wakes,[source])
    advance(4)
    assert.deepEqual(wakes,[source,destination])
    const invitation={op:'chat_initiate',messageId:next.ticket(),text:'新的测试记录',action:'邀请五子棋',mediaId:image.id}
    assert.equal((await next.tool('reply',invitation)).status,'sent')
    assert.equal((await next.tool('reply',invitation)).duplicate,true)
    assert.equal((await next.request('stickers',{id:image.id,label:'一起玩',tags:['邀请','开心']})).saved,true)
    assert.equal((await next.request('favorites',{action:'save',seq:4,reason:'下回一起玩'})).status,200)
    records({op:'record_write',kind:'notes',key:'new',version:0,title:'新笔记',text:'回退后仍可读取'})
    const back=await control.move(source)
    const returned=control.current()
    assert.notEqual(returned.dir,original)
    assert.equal(returned.id,source)
    assert.equal(verify(back.checkpoint.dir).messages,4)
    const last=(await returned.request('events')).events.at(-1)
    assert.equal(last.text,'新的测试记录')
    assert.equal(last.proactive,true)
    assert.equal(last.action,'邀请五子棋')
    assert.equal(last.attachment.id,image.id)
    assert.deepEqual(await returned.request('media/'+image.id),png)
    assert.deepEqual((await returned.request('stickers')).items[0].tags,['邀请','开心'])
    const saved=(await returned.request('favorites',{action:'list'})).items[0]
    assert.equal(saved.reason,'下回一起玩')
    assert.equal(saved.message.seq,4)
    assert.equal((await returned.request('events',undefined,next.config.phoneKey)).status,401)
    assert.equal((await returned.tool('reply',invitation)).status,409)
    assert.equal((await returned.request('events')).cursor,4)
    assert.equal(journal(returned.dir,source)({op:'record_read',kind:'notes',key:'new'}).text,'回退后仍可读取')
    assert.equal(journal(original,source)({op:'record_search',kind:'notes'}).total,1)
    enable(returned)
    advance(5)
    advance(5)
    assert.deepEqual(wakes,[source,destination,source])
    assert.equal(new Set(times).size,3)
    assert.equal((await returned.request('wake')).reason,'limit')
    return {records:back.staged.records,messages:back.staged.messages,media:back.staged.media,
      stickers:back.staged.stickers,automaticRecovery:true,rollback:true,wakeCounts:[...new Set(times)].map(t=>times.filter(x=>x===t).length),activeChannels:liveCount()}
  }finally{
    for(const s of servers)if(s.listening)await new Promise(done=>s.close(done))
    fs.rmSync(root,{recursive:true,force:true})
  }
}
