import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import test from 'node:test'
import assert from 'node:assert/strict'
import {importBooks} from '../import-books.mjs'
import {backup,restore,verify} from '../plugin/snapshot.js'
import {journal} from '../plugin/journal.js'
import {profiles} from '../plugin/settings.js'
import {createHash} from 'node:crypto'
import {mediaStore} from '../plugin/media.js'
import {matchStickers} from '../plugin/collections.js'

function fixture(t){
  const root=fs.mkdtempSync(path.join(os.tmpdir(),'wn-books-'))
  t.after(()=>fs.rmSync(root,{recursive:true,force:true}))
  const source=path.join(root,'copy')
  function write(name,text){
    const file=path.join(source,name)
    fs.mkdirSync(path.dirname(file),{recursive:true})
    fs.writeFileSync(file,text)
    return file
  }
  const story='云'.repeat(7999)+'🌙海风\n第二段'
  const memory=write('memory/事实/2026-11.md',story)
  write('memory/锚点.md','虚构的港口')
  write('memory/_已丢弃.md','不带走')
  write('app-token','不带走')
  write('diary/2026-11-09.md','# 2026-11-09\r\n## 01:02 private:111\r\n晚安\r\n## 02:04 group:999\n不带走\n## 05:50 private:111\n看日出')
  write('agents/notes/group-999.md','不带走')
  write('agents/notes/private-111.md','# 备忘\n- 2026-11-10 03:07（private:111）约好看海')
  return {root,source,story,memory,write,run:()=>importBooks(source,root,'private:111')}
}
test('offline Markdown import preserves the diary day, private scope, long Unicode and later revisions',t=>{
  const {root,story,memory,run}=fixture(t)
  const snap=run()
  assert.equal(snap.skipped,2)
  assert.deepEqual(verify(snap.dir).records,{memory:3,diary:2,notes:1})
  assert.equal(snap.sha256,run().sha256)
  const raw=fs.readFileSync(path.join(snap.dir,'data.json'),'utf8')
  for(const s of ['不带走','private:111','group:999',root])assert.ok(!raw.includes(s))
  const copy=restore(snap.dir,root,'fictitious')
  const book=journal(copy.dir,'fictitious')
  assert.equal(profiles(copy.dir).read('fictitious').values.wake,false)
  assert.equal(fs.existsSync(path.join(copy.dir,'transport.json')),false)
  assert.equal(book({op:'record_search',kind:'diary',date:'2026-11-09'}).total,2)
  assert.equal(book({op:'record_search',kind:'notes',date:'2026-11-10'}).items[0].preview,'约好看海')
  const rows=book({op:'record_search',kind:'memory',query:'事实/'}).items
  assert.equal(rows.map(r=>book({op:'record_read',kind:'memory',key:r.key}).text).join(''),story)
  const key=rows[0].key
  book({op:'record_write',kind:'memory',key,title:'新版本',text:'修改测试',version:1})
  const after=restore(backup(copy.dir,root,root).dir,root,'another')
  assert.equal(journal(after.dir,'another')({op:'record_read',kind:'memory',key,previous:true}).text,story.slice(0,7999))
  assert.equal(fs.readFileSync(memory,'utf8'),story)
})
test('malformed, mixed, linked or over-limit input does not publish a partial backup',t=>{
  const {source,root,write,run,memory}=fixture(t)
  assert.throws(()=>importBooks(source,source,'private:111'))
  assert.throws(()=>importBooks(source,root,'group:999'))
  write('agents/notes/private-111.md','- 2026-11-10 03:07（private:222）混入')
  assert.throws(run)
  write('agents/notes/private-111.md','- 2026-11-10 03:07（private:111）正常')
  const bad=write('diary/2026-02-31.md','## 03:15 private:111\n坏日期')
  assert.throws(run)
  fs.unlinkSync(bad)
  fs.linkSync(memory,path.join(root,'linked'))
  assert.throws(run)
  fs.unlinkSync(path.join(root,'linked'))
  write('memory/bad.md',Buffer.from([0xff,0xff]))
  assert.throws(run)
  write('memory/bad.md',Buffer.alloc(8*1024*1024+1))
  assert.throws(run)
  assert.deepEqual(fs.readdirSync(root),['copy'])
})
import {importChat,auditChat} from '../import-chat.mjs'
import {host} from './history-bench.mjs'
const sample={t:1795100000000,dir:'in',ch:'app',isOwner:true,isSelf:false,uid:'111',text:'在吗',sender:'虚构昵称'}
const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=','base64')
const day='transcript/2026-11-19.jsonl'
const lines=rows=>rows.map(r=>JSON.stringify(r)).join('\r\n')
test('local sticker migration merges duplicates, keeps hints through restart and ignores remote fields',t=>{
  const {root,source,write}=fixture(t)
  const md5=createHash('md5').update(png).digest('hex')
  write(day,lines([{...sample,mediaIds:['chat.png']}]))
  write('app-media/chat.png',png)
  write('sticker-images/'+md5.toUpperCase()+'.png',png)
  write('stickers.json',JSON.stringify([
    {md5,desc:'月亮',localNote:'要睡啦',usage:'困了的时候',tags:['晚安'],url:'https://unused.invalid/private'},
    {md5,desc:'夜晚',tags:['月色','晚安'],lastContext:'不迁移这句话'}
  ]))
  const data=importChat(source,root,'private:111')
  assert.equal(data.stickers,1)
  assert.equal(data.transcript.duplicateStickers,1)
  assert.equal(data.media,1)
  assert.doesNotMatch(fs.readFileSync(path.join(data.dir,'data.json'),'utf8'),/unused.invalid|不迁移这句话/)
  const dst=restore(data.dir,root,'new')
  const file='channel-'+createHash('sha256').update(JSON.stringify(['new',1])).digest('hex')+'.json.media'
  const store=mediaStore(path.join(dst.dir,file))
  const item=store.stickers().items[0]
  assert.deepEqual(item.tags,['晚安','月色'])
  assert.equal(item.hints,undefined)
  store.stickers({id:item.id,label:'睡觉'})
  const restored=store.stickers(null,true).items
  for(const q of ['困了','月色','夜晚','要睡啦'])assert.equal(matchStickers(restored,{tags:[q]},[]).total,1)
})
test('unavailable sticker images need explicit opt-in, corrupt matches always stop',t=>{
  const {root,source,write}=fixture(t)
  const md5='a'.repeat(32)
  write(day,lines([sample]))
  write('stickers.json',JSON.stringify([{md5,url:'https://unused.invalid'}]))
  assert.equal(auditChat(source,'private:111').missingStickers,1)
  assert.throws(()=>importChat(source,root,'private:111'),/缺失/)
  assert.equal(importChat(source,root,'private:111',{allowMissing:true}).stickers,0)
  write('sticker-images/'+md5+'.png',png)
  assert.throws(()=>importChat(source,root,'private:111',{allowMissing:true}),/不符/)
})
test('old chat and books restore together with sender roles, tied timestamps, media and no replay',async t=>{
  const {root,source,write}=fixture(t)
  const wav=Buffer.alloc(1644)
  wav.write('RIFF');wav.writeUInt32LE(1636,4);wav.write('WAVEfmt ',8);wav.writeUInt32LE(16,16)
  wav.writeUInt16LE(1,20);wav.writeUInt16LE(1,22);wav.writeUInt32LE(8000,24);wav.writeUInt32LE(16000,28)
  wav.writeUInt16LE(2,32);wav.writeUInt16LE(16,34);wav.write('data',36);wav.writeUInt32LE(1600,40)
  write('app-media/a.png',png);write('app-media/b.png',png);write('app-media/test.wav',wav)
  write('app-media/unused.png','不带走')
  const first={...sample,mid:'old-message-id',mediaIds:['b.png','a.png'],mk:'image'}
  const reply={...sample,dir:'out',uid:null,isSelf:true,text:'语音',mediaIds:['test.wav'],mk:'voice'}
  const older=Array.from({length:620},(_,i)=>({...sample,t:sample.t+1+i,text:'第'+i+'条'}))
  const raw=lines([older[0],first,first,reply,sample,sample,...older.slice(1)])
  const file=write(day,raw)
  write('app-favorites.json',JSON.stringify([
    {by:'her',savedAt:sample.t,reason:'两张图',message:{time:sample.t,isSelf:false,text:sample.text,media:[{appMediaId:'b.png'},{appMediaId:'a.png'}]}},
    {by:'me',savedAt:sample.t,reason:'有歧义',message:{time:sample.t,isSelf:false,text:sample.text}}
  ]))
  const scope='private:111'
  const audit=auditChat(source,scope)
  assert.equal(audit.favorites,2)
  assert.equal(audit.unmatchedFavorites,1)
  assert.equal(audit.duplicates,1)
  assert.equal(audit.events,625)
  assert.equal(audit.references,3)
  assert.equal(audit.uniqueMedia,2)
  assert.equal(audit.agent,1)
  assert.deepEqual(fs.readdirSync(root),['copy'])
  const snap=importChat(source,root,scope,{books:true})
  assert.deepEqual(snap.transcript,audit)
  assert.equal(snap.messages,625)
  assert.equal(snap.records.diary,2)
  const copy=restore(snap.dir,root,'restored-chat')
  assert.equal(fs.readFileSync(file,'utf8'),raw)
  assert.equal(fs.existsSync(path.join(copy.dir,'transport.json')),false)
  const h=await host(copy.dir,root)
  try{
    const {events}=await h.request('history?before=7')
    const stars=await h.request('favorites',{action:'list'})
    assert.deepEqual(stars.items.map(i=>i.message.attachment.id),[events[0].attachment.id,events[1].attachment.id])
    assert.deepEqual(events.map(e=>e.kind),['user','user','agent','user','user','user'])
    assert.deepEqual(events.map(e=>e.text),['在吗',undefined,'语音','在吗','在吗','第0条'])
    assert.equal(events[0].attachment.id,events[1].attachment.id)
    assert.equal(events[2].attachment.kind,'voice')
    for(const token of ['虚构昵称','test.wav','old-message-id','a.png'])assert.ok(!JSON.stringify(events).includes(token))
    for(const [i,bytes] of [[0,png],[2,wav]]){
      const res=await fetch(h.base+'media/'+events[i].attachment.id,{headers:{authorization:'Bearer '+h.phoneKey}})
      assert.deepEqual(Buffer.from(await res.arrayBuffer()),bytes)
    }
    assert.equal(h.tickets.length,0)
    assert.equal((await h.request('messages',{requestId:'after-import-01',text:'新消息',replyTo:1})).status,'queued')
    assert.equal((await h.request('events?after=625')).events[0].quoted.text,'在吗')
    assert.equal(h.tickets.length,1)
  }finally{await h.close()}
  assert.equal(backup(copy.dir,root,root).messages,626)
})
test('missing attachments block publication unless explicit placeholders are requested',t=>{
  const {root,source,write}=fixture(t)
  write(day,lines([{...sample,uid:null,text:'字'.repeat(8000),media:2,mediaIds:['missing.png']},{...sample,media:1,text:''}]))
  const scope='private:111'
  const stats=auditChat(source,scope)
  assert.equal(stats.missing,3)
  assert.equal(stats.unidentifiedIncoming,1)
  assert.throws(()=>importChat(source,root,scope),/缺失附件/)
  assert.deepEqual(fs.readdirSync(root),['copy'])
  const snap=importChat(source,root,scope,{allowMissing:true})
  assert.equal(snap.messages,4)
  const {chat}=JSON.parse(fs.readFileSync(path.join(snap.dir,'data.json')))
  assert.equal(chat.events[0].text.length,8000)
  assert.ok(chat.events.slice(1).every(e=>e.text==='[旧附件缺失]'))
  assert.deepEqual(snap.records,{memory:0,diary:0,notes:0})
})
test('chat conversion refuses mixed accounts, malformed lines, traversal and incorrect media',t=>{
  const {root,source,write}=fixture(t)
  const run=()=>importChat(source,root,'private:111',{allowMissing:true})
  for(const change of [{isOwner:false},{uid:'222'},{dir:'out'},{key:'group:111'},{mediaIds:['../a.png']},
    {ch:'qq',uid:null},{t:-1},{text:'',media:0},{mediaIds:['a.png'],mk:'voice'}]){
    write('app-media/a.png',png)
    write(day,lines([sample,{...sample,...change}]))
    assert.throws(run)
  }
  write(day,'{"invalid":')
  assert.throws(run)
  write(day,lines([{...sample,mediaIds:['a.png']}]))
  const file=write('app-media/a.png','broken')
  assert.throws(run)
  fs.linkSync(file,path.join(source,'shared'))
  assert.throws(run)
  assert.deepEqual(fs.readdirSync(root),['copy'])
})

test('offline chat scopes pending thoughts, finite sleep and unread to one private conversation',t=>{
  const {root,source,write}=fixture(t)
  write(day,lines([sample,{...sample,t:sample.t+1,text:'未读'}]))
  const until=Date.now()+3600000
  const record={expiresAt:until,text:'明天看展',motivation:'好奇'}
  const stage=rows=>write('social-v2.json',JSON.stringify({conversations:{
    'private:222':{pendingThoughts:[{...record,text:'其他会话'}]},
    'private:111':{pendingThoughts:rows,agentToken:'private-token',unread:[{time:sample.t+1,text:'未读'}],
      wakeConfig:{sleepUntil:new Date(until).toISOString()}}
  }}))
  stage([record,record,{...record,text:'已经过期',expiresAt:1}])
  const snap=importChat(source,root,'private:111')
  assert.equal(snap.transcript.pendingThoughts,1)
  assert.equal(snap.transcript.expiredThoughts,1)
  assert.equal(snap.transcript.duplicateThoughts,1)
  assert.equal(snap.transcript.unmatchedUnread,0)
  const raw=fs.readFileSync(path.join(snap.dir,'data.json'),'utf8')
  assert.doesNotMatch(raw,/其他会话|private-token|已经过期/)
  const data=JSON.parse(raw)
  assert.equal(data.wake.sleepUntil,until)
  assert.equal(data.wake.thoughts[0].motivation,'好奇')
  assert.equal(data.wake.armed,false)
  assert.equal(data.chat.agentRead,1)
  const restored=restore(snap.dir,root,'isolated')
  const read=name=>JSON.parse(fs.readFileSync(path.join(restored.dir,fs.readdirSync(restored.dir).find(f=>f.startsWith(name))),'utf8'))
  assert.equal(read('channel-').agentRead,1)
  assert.equal(read('wake-').thoughts[0].until,until)
  stage([{...record,text:'sk-'+'a'.repeat(30)}])
  assert.throws(()=>auditChat(source,'private:111'))
})

test('personal archive accepts calendar entries and note prefaces only when explicitly selected',t=>{
  const {root,source,write}=fixture(t)
  write(day,lines([sample]))
  write('diary/2026-11-09.md','# 2026-11-09\n\n## 晚上\n虚构内容\n## 21:10 private:111\n还有一件事\n## 手记\n继续')
  write('agents/notes/private-111.md','# 备忘\n> 说明\n- 2026-11-10 03:07（private:111）约好看海')
  const run=personalDiary=>importChat(source,root,'private:111',{books:true,personalDiary})
  assert.throws(()=>run(false))
  const backup=run(true)
  const {books}=JSON.parse(fs.readFileSync(path.join(backup.dir,'data.json'),'utf8'))
  assert.equal(books.notes[0].text,'约好看海')
  assert.deepEqual(books.diary.map(x=>x.text.trim()),['还有一件事\n## 手记\n继续','## 晚上\n虚构内容'])
  write('diary/2026-11-10.md','# 2026-11-10\n## 11:00 private:1112\n其他人')
  assert.throws(()=>run(true),/其他会话/)
})
