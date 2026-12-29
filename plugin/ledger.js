import fs from 'node:fs'
import path from 'node:path'
import {createRequire} from 'node:module'
import {createHash,randomUUID} from 'node:crypto'
import {blockSize,historyIndex,historyStore,segmentSummary} from './history.js'

const require=createRequire(import.meta.url)
const format='whalenest-ledger-1'
const hash=bytes=>createHash('sha256').update(bytes).digest('hex')
const validKey=value=>typeof value==='string'&&/^[0-9a-f]{64}$/.test(value)
function check(ok){
  if(!ok)throw Error('聊天索引缺失、损坏或不匹配，请保留资料并检查备份')
}
function present(file){
  const s=fs.lstatSync(file,{throwIfNoEntry:false})
  if(!s)return false
  check(s.isFile()&&s.nlink===1)
  return true
}
function checkFresh(file){
  check(!present(file+'.pre-sqlite')&&!present(file+'.sqlite-wal')&&!present(file+'.sqlite-shm'))
}
function transaction(db,write){
  db.exec('BEGIN IMMEDIATE')
  try{
    write()
    db.exec('COMMIT')
  }catch(error){
    if(db.isTransaction)db.exec('ROLLBACK')
    throw error
  }
}
function database(file,readOnly=false){
  const {DatabaseSync}=require('node:sqlite')
  // A restore path, a channel digest and SQLite journal suffix can exceed MAX_PATH.
  const db=new DatabaseSync(path.toNamespacedPath(file),{readOnly,timeout:0})
  try{
    db.exec('PRAGMA trusted_schema=OFF')
    if(!readOnly)db.exec('PRAGMA synchronous=FULL')
    return db
  }catch(error){db.close();throw error}
}

function header(chat){
  const {seq,lastIncoming,lastInitiated}=chat
  return JSON.stringify({seq,agentRead:chat.agentRead,lastIncoming,lastInitiated,pendingBatch:chat.pendingBatch,missing:chat.archive?.missing??seq-chat.events.length})
}
function load(db,file){
  const state=db.prepare('SELECT * FROM state WHERE id=1').get()
  check(state?.format===format&&state.channel===path.basename(file))
  const {missing,...chat}=JSON.parse(state.head)
  const segments=db.prepare('SELECT pos,key,summary FROM segments ORDER BY pos').all()
  const blocks=segments.map((row,i)=>{
    check(row.pos===i&&validKey(row.key))
    return row.key
  })
  chat.archive={missing,blocks}
  chat.events=db.prepare('SELECT seq,body FROM recent ORDER BY seq').all().map(row=>{
    const e=JSON.parse(row.body)
    check(row.seq===e.seq)
    return e
  })
  historyIndex(chat)
  return {state,chat,segments}
}

// Migrate once into an unpublished database. The old ledger stays intact
// until every segment and all request IDs have been validated and committed.
function build(file,raw,legacy){
  const chat=legacy??{seq:0,events:[],requests:{}}
  const history=historyStore(file+'.history',chat)
  const tmp=file+'.'+randomUUID()+'.tmp'
  const db=database(tmp)
  try{
    try{
      transaction(db,()=>{
        db.exec('CREATE TABLE state(id INTEGER PRIMARY KEY CHECK(id=1),format TEXT,channel TEXT,instance TEXT,source TEXT,head TEXT);'+
          'CREATE TABLE recent(seq INTEGER PRIMARY KEY,body TEXT NOT NULL);'+
          'CREATE TABLE segments(pos INTEGER PRIMARY KEY,key TEXT NOT NULL UNIQUE,summary TEXT NOT NULL);'+
          'CREATE TABLE requests(key TEXT PRIMARY KEY,ticket TEXT NOT NULL UNIQUE,body TEXT NOT NULL);'+
          'CREATE TABLE proactive(key TEXT PRIMARY KEY,hash TEXT NOT NULL) WITHOUT ROWID;'+
          'CREATE TABLE retired(key TEXT PRIMARY KEY) WITHOUT ROWID')
        db.prepare('INSERT INTO state VALUES(1,?,?,?,?,?)').run(format,path.basename(file),randomUUID(),hash(raw),header(chat))
        const row=db.prepare('INSERT INTO recent VALUES(?,?)')
        for(const e of chat.events)row.run(e.seq,JSON.stringify(e))
        const segment=db.prepare('INSERT INTO segments VALUES(?,?,?)')
        for(const {i,entry} of history.refreshed)segment.run(i,chat.archive.blocks[i],JSON.stringify(entry))
        const request=db.prepare('INSERT INTO requests VALUES(?,?,?)')
        check(chat.requests&&typeof chat.requests==='object'&&!Array.isArray(chat.requests))
        for(const [key,r] of Object.entries(chat.requests)){
          check(validKey(key)&&typeof r.requestId==='string'&&hash(r.requestId)===key&&validKey(r.hash)&&validKey(r.ticket)&&
            ['uncertain','queued','replied'].includes(r.status)&&Number.isSafeInteger(r.at)&&
            (r.status!=='replied'||validKey(r.responseHash)))
          request.run(key,r.ticket,JSON.stringify(r))
        }
        const proactive=db.prepare('INSERT INTO proactive VALUES(?,?)')
        for(const [key,m] of Object.entries(chat.proactive??{})){
          check(validKey(key)&&validKey(m.hash))
          proactive.run(key,m.hash)
        }
        const retired=db.prepare('INSERT OR IGNORE INTO retired VALUES(?)')
        for(const key of chat.retired??[]){check(validKey(key));retired.run(key)}
      })
      check(db.prepare('PRAGMA quick_check').get().quick_check==='ok')
    }finally{db.close()}
    fs.renameSync(tmp,file+'.sqlite')
  }catch(error){
    try{fs.unlinkSync(tmp)}catch{}
    throw error
  }
}
function publish(file,raw,state){
  // Recover a crash after the DB rename but before the manifest rename.
  // A different legacy file is never merged or silently rolled back.
  check(state.source===hash(raw))
  if(raw.length){
    const original=file+'.pre-sqlite'
    if(present(original))check(hash(fs.readFileSync(original))===state.source)
    else fs.copyFileSync(file,original,fs.constants.COPYFILE_EXCL)
  }
  const tmp=file+'.'+randomUUID()+'.tmp'
  try{
    fs.writeFileSync(tmp,JSON.stringify({format,instance:state.instance}),{flag:'wx',flush:true,mode:0o600})
    fs.renameSync(tmp,file)
  }catch(error){try{fs.unlinkSync(tmp)}catch{};throw error}
}

// Offline export needs only retired hashes, never ticket or response contents.
export function ledgerForBackup(file,manifest){
  const exists=present(file+'.sqlite')
  if(!exists&&manifest.format!==format){
    checkFresh(file)
    check(!manifest.format)
    return manifest
  }
  check(exists&&manifest.format===format)
  const db=database(file+'.sqlite',true)
  try{
    const {state,chat}=load(db,file)
    check(state.instance===manifest.instance)
    if(chat.pendingBatch)throw Error('有尚未投递的连续来信，请完成投递再导出')
    const retired=db.prepare('SELECT key FROM retired UNION SELECT key FROM requests UNION SELECT key FROM proactive').all().map(r=>r.key)
    return {...chat,retired,requests:{}}
  }finally{db.close()}
}

export function openLedger(file){
  const existing=present(file)
  const raw=existing?fs.readFileSync(file):Buffer.alloc(0)
  const manifest=existing?JSON.parse(raw):undefined
  if(existing)check(manifest&&typeof manifest==='object'&&!Array.isArray(manifest))
  if(!present(file+'.sqlite')){
    checkFresh(file)
    check(!manifest?.format)
    if(!existing)check(!fs.existsSync(file+'.history'))
    build(file,raw,manifest)
  }
  const db=database(file+'.sqlite')
  try{
    check(db.prepare('PRAGMA quick_check').get().quick_check==='ok')
    const {state,chat,segments}=load(db,file)
    if(manifest?.format===format)check(state.instance===manifest.instance)
    else publish(file,raw,state)
    const dir=file+'.history'
    const history=historyStore(dir,chat,segments.map(s=>JSON.parse(s.summary)))
    if(history.refreshed.length){
      const update=db.prepare('UPDATE segments SET summary=? WHERE pos=?')
      transaction(db,()=>{
        for(const {i,entry} of history.refreshed)update.run(JSON.stringify(entry),i)
      })
      history.refreshed.length=0
    }
    // Commit each state transition together with its events. The first
    // transaction reserves the request before followup can enter DSH.
    db.exec('PRAGMA journal_mode=WAL')
    const statements={
      request:db.prepare('SELECT body FROM requests WHERE key=?'),
      ticket:db.prepare('SELECT body FROM requests WHERE ticket=?'),
      proactive:db.prepare('SELECT hash FROM proactive WHERE key=?'),
      retired:db.prepare('SELECT 1 FROM retired WHERE key=?'),
      reserve:db.prepare('INSERT INTO requests VALUES(?,?,?)'),
      update:db.prepare('UPDATE requests SET body=? WHERE key=? AND ticket=?'),
      transition:db.prepare('UPDATE requests SET ticket=?,body=? WHERE key=? AND ticket=?'),
      initiate:db.prepare('INSERT INTO proactive VALUES(?,?)'),
      head:db.prepare('UPDATE state SET head=? WHERE id=1'),
      event:db.prepare('INSERT INTO recent VALUES(?,?)'),
      prune:db.prepare('DELETE FROM recent WHERE seq<=?'),
      segment:db.prepare('INSERT INTO segments VALUES(?,?,?)')
    }
    let current=chat
    function commit(next,{key,request,proactive,reserve=false,updates}){
      const count=next.seq-current.seq
      check(Number.isSafeInteger(count)&&count>=0&&count<=6&&validKey(key))
      const archived=history.prepare(next)
      transaction(db,()=>{
        if(updates){
          check(updates.length>0&&updates.length<=12)
          for(const {before,after} of updates){
            check(before.requestId===after.requestId&&validKey(after.ticket))
            check(statements.transition.run(after.ticket,JSON.stringify(after),hash(before.requestId),before.ticket).changes===1)
          }
        }else if(proactive)statements.initiate.run(key,proactive)
        else if(reserve||request.status==='uncertain')statements.reserve.run(key,request.ticket,JSON.stringify(request))
        else check(statements.update.run(JSON.stringify(request),key,request.ticket).changes===1)
        if(archived){
          const pos=next.archive.blocks.length-1
          const id=next.archive.blocks[pos]
          const offset=history.missing+pos*blockSize
          const summary=segmentSummary(dir,id,offset,archived)
          statements.segment.run(pos,id,JSON.stringify(summary))
          check(statements.prune.run(offset+blockSize).changes===blockSize)
        }
        for(let i=next.events.length-count;i<next.events.length;i++){
          const e=next.events[i]
          statements.event.run(e.seq,JSON.stringify(e))
        }
        statements.head.run(header(next))
      })
      current=next
      if(archived)history.remember(archived)
    }
    function record(row,value,byTicket=false){
      if(!row)return
      const entry=JSON.parse(row.body)
      check((byTicket?entry.ticket:hash(entry.requestId))===value)
      return entry
    }
    return {
      instance:state.instance,initial:chat,history,commit,
      markRead(seq){
        check(Number.isSafeInteger(seq)&&seq>=(current.agentRead??0)&&seq<=current.seq)
        statements.head.run(header({...current,agentRead:seq}))
        current.agentRead=seq
      },
      request:key=>record(statements.request.get(key),key),
      ticket:key=>record(statements.ticket.get(key),key,true),
      proactive:key=>statements.proactive.get(key),
      retired:key=>!!statements.retired.get(key),
      close:()=>db.close()
    }
  }catch(error){db.close();throw error}
}
