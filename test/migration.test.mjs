import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import {createHash} from 'node:crypto'
import {bindings} from '../plugin/catalog.js'
import {defaults,profiles} from '../plugin/settings.js'
import {journal} from '../plugin/journal.js'
import {backup,restore,verify} from '../plugin/snapshot.js'
import {mediaStore} from '../plugin/media.js'
import {rehearse} from './migration-lab.mjs'

const hash=s=>createHash('sha256').update(s).digest('hex')
const id='fictional-private-id',other='fictional-second'
function fixture(t){
  const root=fs.mkdtempSync(path.join(os.tmpdir(),'wn-snapshot-'))
  t.after(()=>fs.rmSync(root,{recursive:true,force:true}))
  const src=path.join(root,'source'),memory=path.join(root,'fake-private-memory-root')
  fs.mkdirSync(src);fs.mkdirSync(memory)
  bindings(src).change([{id}],{id,revision:0})
  const config={...defaults,memory,wake:true,evolve:true,identity:'测试身份',name:'测试',minutes:90}
  const p=profiles(src)
  p.save(id,0,config)
  p.save(id,1,{...config,personality:'后来的性格'})
  p.save(other,0,{...config,name:'其他角色'})
  fs.writeFileSync(path.join(memory,'private.md'),'无关文件')
  fs.writeFileSync(path.join(src,'transport.json'),JSON.stringify({phoneKey:'old-device-key',toolKey:'old-tool-key'}))
  for(const owner of [id,other])journal(src,owner)({op:'record_write',kind:'memory',key:'sky',title:'夜空',version:0,text:owner===id?'星光':'其他人的记忆'})
  const channel=path.join(src,'channel-'+hash(JSON.stringify([id,1]))+'.json')
  fs.writeFileSync(channel,JSON.stringify({seq:0,events:[],requests:{[hash('client-no-replay')]:{ticket:'old-ticket',requestId:'client-no-replay'}}}))
  return {src,root,memory,channel}
}
function alter(dir,patch){
  const file=path.join(dir,'data.json')
  const data=JSON.parse(fs.readFileSync(file))
  patch(data)
  const raw=JSON.stringify(data)
  fs.writeFileSync(file,raw)
  fs.writeFileSync(path.join(dir,'manifest.json'),JSON.stringify({format:1,created:1,sha256:hash(raw)}))
}
test('archiving and restoring across migration retains both content versions and rejects stale writes',t=>{
  const {src,root}=fixture(t)
  const old=journal(src,id)
  const key={kind:'memory',key:'sky'}
  const edit={...key,op:'record_write',title:'夜空',text:'星月',version:1}
  old(edit)
  const archive={...key,op:'record_archive',archived:true,version:2,stateVersion:0}
  old(archive)
  assert.equal(old(archive).unchanged,true)
  assert.equal(old({op:'record_search',kind:'memory'}).total,0)
  assert.throws(()=>old({...edit,version:2}),{status:409})
  const copy=restore(backup(src,root,root).dir,root,'new')
  const next=journal(copy.dir,'new')
  assert.equal(next({op:'record_search',kind:'memory',archived:true}).items[0].stateVersion,1)
  assert.equal(next({...key,op:'record_read',previous:true}).text,'星光')
  assert.equal(next({...archive,stateVersion:1,archived:false}).stateVersion,2)
  assert.equal(next({...key,op:'record_read'}).text,'星月')
  assert.throws(()=>next(archive),{status:409})
  assert.throws(()=>next({...edit,version:2,text:'旧回执'}),{status:409})
  assert.equal(next({...edit,version:2,stateVersion:2,text:'银河'}).version,3)
  assert.equal(next({...key,op:'record_read',previous:true}).text,'星月')
})

test('backup preserves future topics without transferring wake history, tickets or active scheduling',t=>{
  const {src,root}=fixture(t)
  const now=Date.now(),d=new Date(now)
  const entry={key:'exam',version:1,text:'虚构考试',ready:now+60000,until:now+3600000}
  const wake={format:1,since:now,armedAt:now,armed:true,last:0,sleepUntil:0,used:0,outcome:'waiting',
    day:d.getFullYear()*10000+(d.getMonth()+1)*100+d.getDate(),thoughts:[entry],
    history:[{at:now,kind:'chat',decision:'miss',probability:.35}]}
  fs.writeFileSync(path.join(src,'wake-'+hash(id)+'.json'),JSON.stringify(wake))
  const copy=restore(backup(src,root,root).dir,root,'new')
  const data=JSON.parse(fs.readFileSync(path.join(copy.dir,'wake-'+hash('new')+'.json'),'utf8'))
  assert.deepEqual(data.thoughts,[entry])
  assert.equal(data.armed,false)
  assert.equal(data.turn,null)
  assert.equal(data.history,undefined)
})

test('snapshot reads only the bound session and restores disabled settings without paths or grants',t=>{
  const {src,root}=fixture(t)
  const snap=backup(src,root,root)
  assert.deepEqual(verify(snap.dir).records,{memory:1,diary:0,notes:0})
  const raw=fs.readFileSync(path.join(snap.dir,'data.json'),'utf8')
  for(const entry of [id,other,'其他角色','其他人的记忆','fake-private-memory-root','无关文件','old-device-key','old-tool-key','old-ticket','client-no-replay']){
    assert.ok(!raw.includes(entry))
  }
  assert.throws(()=>restore(snap.dir,root,id))
  const copy=restore(snap.dir,root,'new')
  const p=profiles(copy.dir).read('new')
  assert.equal(p.version,2)
  assert.equal(p.values.personality,'后来的性格')
  assert.equal(p.previous.personality,'')
  for(const v of [p.values,p.previous]){
    assert.equal(v.identity,'测试身份')
    assert.equal(v.minutes,90)
    assert.equal(v.memory,'')
    assert.equal(v.wake,false)
    assert.equal(v.evolve,false)
  }
  assert.equal(fs.existsSync(path.join(copy.dir,'transport.json')),false)
  assert.equal(journal(copy.dir,'new')({op:'record_read',kind:'memory',key:'sky'}).text,'星光')
  const again=restore(snap.dir,root,'new')
  assert.notEqual(again.dir,copy.dir)
  assert.equal(backup(src,root,root).sha256,snap.sha256)
})
test('truncated backups and conflicting record versions never publish a restored directory',t=>{
  const {src,root}=fixture(t)
  const broken=backup(src,root,root)
  fs.appendFileSync(path.join(broken.dir,'data.json'),'x')
  assert.throws(()=>verify(broken.dir),/摘要/)
  assert.throws(()=>restore(broken.dir,root,'new'))
  const bad=backup(src,root,root)
  alter(bad.dir,d=>{d.books.memory[0].version=2})
  assert.throws(()=>restore(bad.dir,root,'new'))
  assert.ok(fs.readdirSync(root).every(s=>!s.startsWith('wn-restored-')&&!s.startsWith('.wn-partial-')))
})
test('checksums cannot authorize injected paths, extra settings or invalid event sequences',t=>{
  const {src,root}=fixture(t)
  for(const patch of [
    d=>{d.profile.values.notes='../outside'},
    d=>{d.profile.previous.memory='/absolute'},
    d=>{d.chat.seq=1},
    d=>{d.chat.stickers=[{id:'../outside',label:'test',kind:'image'}]},
    d=>{d.toolKey='injected'}
  ]){
    const snap=backup(src,root,root)
    alter(snap.dir,patch)
    assert.throws(()=>restore(snap.dir,root,'new'))
  }
})
test('missing and damaged sticker media are rejected and unshared files stay behind',async t=>{
  const {src,root,channel}=fixture(t)
  const media=mediaStore(channel+'.media')
  const png=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=','base64')
  const upload=b=>media.upload(Object.assign([b],{headers:{'content-type':'image/png'}}),()=>{})
  const item=await upload(png)
  await upload(Buffer.concat([png,Buffer.from('not shared')]))
  media.stickers({id:item.id,label:'表情',tags:['开心','晚安']})
  const snap=backup(src,root,root)
  assert.equal(snap.stickers,1)
  const restored=restore(snap.dir,root,'restored-tags')
  const shelf=mediaStore(path.join(restored.dir,'channel-'+hash(JSON.stringify(['restored-tags',1]))+'.json.media'))
  assert.deepEqual(shelf.stickers().items[0].tags,['开心','晚安'])
  assert.equal(snap.media,1)
  const file=path.join(snap.dir,'media',item.id)
  fs.writeFileSync(file,Buffer.alloc(png.length))
  assert.throws(()=>verify(snap.dir),/媒体/)
  fs.unlinkSync(file)
  assert.throws(()=>restore(snap.dir,root,'new'))
  fs.unlinkSync(path.join(channel+'.media',item.id))
  assert.throws(()=>backup(src,root,root))
  assert.ok(!fs.readdirSync(root).some(s=>s.startsWith('.wn-partial-')))
})
test('active wake lock and linked records stop export without affecting original files',t=>{
  const {src,root,memory}=fixture(t)
  const lock=path.join(src,'wake-'+hash(id)+'.json.lock')
  fs.writeFileSync(lock,'busy')
  assert.throws(()=>backup(src,root,root),/占用/)
  fs.unlinkSync(lock)
  const file=path.join(memory,'whalenest-'+hash(id)+'-memory.json')
  const original=fs.readFileSync(file,'utf8')
  fs.linkSync(file,path.join(root,'duplicate'))
  assert.throws(()=>backup(src,root,root))
  assert.equal(fs.readFileSync(file,'utf8'),original)
})
test('single owner rehearsal preserves new writes on rollback and resumes the prior channel on failure',{timeout:20000},async()=>{
  const result=await rehearse()
  assert.equal(result.activeChannels,1)
  assert.equal(result.automaticRecovery,true)
  assert.deepEqual(result.wakeCounts,[1,1,1])
})

test('history window reports unavailable events and backups cannot be nested inside the source',t=>{
  const {src,root,channel}=fixture(t)
  const events=Array.from({length:500},(_,n)=>({kind:'agent',seq:n+71,text:'测试',time:n+1,requestId:'sample-'+n}))
  fs.writeFileSync(channel,JSON.stringify({seq:570,events,requests:{}}))
  assert.throws(()=>backup(src,src,root),/备份之外/)
  const snap=backup(src,root,root)
  assert.equal(snap.messages,500)
  assert.equal(snap.earlierUnavailable,70)
  assert.throws(()=>restore(snap.dir,snap.dir,'test'),/备份之外/)
  assert.equal(restore(snap.dir,root,'test').earlierUnavailable,70)
  fs.writeFileSync(path.join(snap.dir,'transport.json'),'{}')
  assert.throws(()=>verify(snap.dir),/额外文件/)
})
