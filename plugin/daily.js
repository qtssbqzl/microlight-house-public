import {createHash} from 'node:crypto'
import {createRequire} from 'node:module'
import fs from 'node:fs'
import path from 'node:path'
import {zstdDecompressSync} from 'node:zlib'
import {homedir} from 'node:os'

const require=createRequire(import.meta.url)
const date=ms=>{
  const d=new Date(ms)
  return [d.getFullYear(),String(d.getMonth()+1).padStart(2,'0'),String(d.getDate()).padStart(2,'0')].join('-')
}
const count=n=>Number.isSafeInteger(n)&&n>=0?n:0
const counters=new Set(['incoming','outgoing','proactive','batch','merged','followup','wait','waitMs','inline','timeout',
  'cancel','waitFailed','renew','thought','sleep','silent','opportunity','notes','selected','uncertain','rest','skipped','chars'])
export function daily(dir,id,clock=Date.now){
  const {DatabaseSync}=require('node:sqlite')
  const file=path.join(dir,'activity-'+createHash('sha256').update(id).digest('hex')+'.sqlite')
  const stat=fs.lstatSync(file,{throwIfNoEntry:false})
  if(stat&&(!stat.isFile()||stat.nlink!==1))throw Error('统计文件不可用')
  const db=new DatabaseSync(path.toNamespacedPath(file))
  db.exec(`PRAGMA trusted_schema=OFF;
    CREATE TABLE IF NOT EXISTS days(day TEXT,metric TEXT,n INTEGER,PRIMARY KEY(day,metric));
    CREATE TABLE IF NOT EXISTS steps(k TEXT PRIMARY KEY,day TEXT,input INTEGER,cached INTEGER,written INTEGER,output INTEGER,final INTEGER);
    CREATE INDEX IF NOT EXISTS byDay ON steps(day);
    CREATE TABLE IF NOT EXISTS purpose(k TEXT PRIMARY KEY,kind TEXT);
    CREATE TABLE IF NOT EXISTS timeline(at INTEGER,kind TEXT,ms INTEGER);
    CREATE INDEX IF NOT EXISTS byTime ON timeline(at);`)
  const add=db.prepare('INSERT INTO days VALUES(?,?,?) ON CONFLICT(day,metric) DO UPDATE SET n=n+excluded.n')
  const save=db.prepare(`INSERT INTO steps VALUES(?,?,?,?,?,?,?) ON CONFLICT(k) DO UPDATE SET
    input=excluded.input,cached=excluded.cached,written=excluded.written,output=excluded.output,final=excluded.final
    WHERE excluded.final>=steps.final AND (excluded.final>steps.final OR
       steps.input!=excluded.input OR steps.cached!=excluded.cached OR steps.written!=excluded.written OR steps.output!=excluded.output)`)
  let fault=false,closed=false
  const purpose=db.prepare('INSERT INTO purpose VALUES(?,?) ON CONFLICT(k) DO UPDATE SET kind=excluded.kind')
  const trace=db.prepare('INSERT INTO timeline VALUES(?,?,?)')
  let cues=[],turns=new Map()
  function mark(metric,n=1){
    if(!closed&&['followup','selected','notes','skipped','inline','cancel','timeout','uncertain','waitFailed','silent','rest','waitMs'].includes(metric))try{
      const at=clock()
      if(['followup','selected','notes'].includes(metric)){
        cues.push({at,kind:metric==='followup'?'chat':'auto'});if(cues.length>50)cues.shift()
      }
      trace.run(at,metric,metric==='waitMs'?count(n):0)
      db.exec('DELETE FROM timeline WHERE rowid <= (SELECT max(rowid)-600 FROM timeline)')
    }catch{fault=true}
    if(!closed&&counters.has(metric)&&count(n))try{add.run(date(clock()),metric,n)}catch{fault=true}
  }
  function usage(event){
    if(closed)return
    const data=event?.data,final=event?.type==='assistant/message'
    const u=final?data?.usage:event?.type==='assistant/chunk'&&data?.chunk?.type==='usage'?data.chunk.usage:null
    if(!u||!Number.isSafeInteger(data.turn)||!Number.isSafeInteger(data.step))return
    try{
      const time=count(event.time)||clock()
      if(time<clock()-35*86400000||time>clock()+60000)return
      if(final){
        if(!turns.has(data.turn)){
          cues=cues.filter(c=>time>=c.at-1000&&time-c.at<10*60000)
          turns.set(data.turn,cues.shift()?.kind||'other')
          if(turns.size>100)turns.delete(turns.keys().next().value)
        }
        const tools=Array.isArray(data.message?.content)?data.message.content.filter(x=>x?.type==='tool-call'&&typeof x.name==='string'):[]
        const room=tools.some(x=>x.name.includes('room_')||x.arguments?.roomAction)
        const waiting=tools.some(x=>x.name.endsWith('chat_wait')||x.arguments?.waitMs>0)
        const bucket=room?'room':waiting?'waiting':turns.get(data.turn)
        if(bucket!=='other')purpose.run(data.turn+'/'+data.step,bucket)
      }
      save.run(data.turn+'/'+data.step,date(time),count(u.inputTokens),count(u.cacheReadTokens),
        count(u.cacheWriteTokens),count(u.outputTokens),final?1:0)
    }catch{fault=true}
  }
  function onEvent(session,event){
    if(session?.header?.id===id&&!session.header.archived&&!session.header.parentSession)usage(event)
  }
  function report(){
    const days=[]
    for(let i=0;i<7;i++){
      const d=new Date(clock());d.setDate(d.getDate()-i)
      const day=date(d)
      const metrics=Object.fromEntries(db.prepare('SELECT metric,n FROM days WHERE day=?').all(day).map(r=>[r.metric,r.n]))
      const totals=db.prepare('SELECT count(*) calls,coalesce(sum(input),0) input,coalesce(sum(output),0) output,coalesce(sum(cached),0) cached,coalesce(sum(written),0) written FROM steps WHERE day=?').get(day)
      const distribution=db.prepare("SELECT coalesce(p.kind,'other') kind,count(*) calls,sum(s.input+s.cached+s.written) input,sum(s.output) output FROM steps s LEFT JOIN purpose p USING(k) WHERE s.day=? GROUP BY 1").all(day)
      days.push({day,...metrics,...totals,distribution})
    }
    const timeline=db.prepare('SELECT at,kind,ms FROM timeline ORDER BY rowid DESC LIMIT 100').all()
    return {days,fault,timeline}
  }
  const cutoff=date(clock()-35*86400000)
  db.prepare('DELETE FROM steps WHERE day<?').run(cutoff)
  db.prepare('DELETE FROM days WHERE day<?').run(cutoff)
  db.exec('DELETE FROM purpose WHERE k NOT IN (SELECT k FROM steps)')
  return {mark,onEvent,report,close(){closed=true;db.close()}}
}

// Explicit local import of numeric usage only. No model text, tool arguments or credentials are persisted.
export async function importUsage(dir,id,sessions=path.join(homedir(),'.dsh','sessions')){
  if(!/^session-[a-f0-9-]{36}$/.test(id))throw Error('会话标识无效')
  const found=fs.readdirSync(sessions).map(key=>path.join(sessions,key,id,'session.v4.jsonl.zstd')).filter(f=>fs.existsSync(f))
  if(found.length!==1||!fs.lstatSync(found[0]).isFile())throw Error('未找到唯一会话文件')
  const stats=daily(dir,id)
  try{
    // DSH v4 appends independent Zstandard frames. Some bundled Node builds
    // stop at the first frame when streaming. Decode one complete frame at a time.
    if(fs.statSync(found[0]).size>512*1024*1024)throw Error('会话过大，请使用实时统计')
    const b=fs.readFileSync(found[0])
    let offset=0
    while(offset<b.length){
      const start=offset
      if(b.readUInt32LE(offset)!==0xfd2fb528)throw Error('会话帧无效')
      offset+=4
      const flags=b[offset++],single=!!(flags&32)
      offset+=(single?0:1)+[0,1,2,4][flags&3]+[single?1:0,2,4,8][flags>>6]
      let block
      do{
        block=b.readUIntLE(offset,3)
        offset+=3+(((block>>1)&3)===1?1:block>>3)
      }while(!(block&1))
      if(flags&4)offset+=4
      if(offset>b.length)throw Error('未完成的会话帧')
      const frame=zstdDecompressSync(b.subarray(start,offset),{maxOutputLength:32*1024*1024}).toString('utf8')
      if(!frame.includes('Tokens'))continue
      for(const line of frame.split('\n')){
        if(!line.includes('assistant/message')||!line.includes('Tokens'))continue
        const e=JSON.parse(line)
        if(e.type==='assistant/message')stats.onEvent({header:{id}},e)
      }
    }
    return stats.report()
  }finally{stats.close()}
}
