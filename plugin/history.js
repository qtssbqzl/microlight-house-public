import fs from 'node:fs'
import path from 'node:path'
import {createHash,randomUUID} from 'node:crypto'

export const blockSize=250
const digest=b=>createHash('sha256').update(b).digest('hex')
function check(ok){
  if(!ok)throw Object.assign(Error('历史分段缺失或损坏，已停止读取'),{status:503})
}
function sequence(rows,offset){
  check(Array.isArray(rows)&&rows.every((row,i)=>row?.seq===offset+i+1))
}
export function historyIndex(chat){
  const n=chat.events?.length
  check(Number.isSafeInteger(chat.seq)&&chat.seq>=0&&n<=500)
  check(chat.agentRead===undefined||Number.isSafeInteger(chat.agentRead)&&chat.agentRead>=0&&chat.agentRead<=chat.seq)
  const index=chat.archive===undefined?{missing:chat.seq-n,blocks:[]}:chat.archive
  check(index&&Array.isArray(index.blocks)&&Number.isSafeInteger(index.missing)&&index.missing>=0)
  check(index.missing+blockSize*index.blocks.length+n===chat.seq)
  check(index.blocks.length?n>blockSize:n===Math.min(500,chat.seq))
  sequence(chat.events,chat.seq-n)
  return index
}
function safeDir(dir){
  check(fs.lstatSync(dir).isDirectory()&&path.relative(path.resolve(dir),fs.realpathSync.native(dir))==='')
}
export function readBlock(dir,key,offset){
  try{
    check(typeof key==='string'&&/^[a-f0-9]{64}$/.test(key))
    safeDir(dir)
    const file=path.join(dir,key+'.json')
    const stat=fs.lstatSync(file)
    check(stat.isFile()&&stat.nlink===1&&stat.size<=16*1024*1024)
    const bytes=fs.readFileSync(file)
    check(digest(bytes)===key)
    const rows=JSON.parse(bytes)
    sequence(rows,offset)
    check(rows.length===blockSize)
    return rows
  }catch{check(false)}
}
export function blockKey(rows){
  return digest(JSON.stringify(rows))
}
export function writeBlock(dir,rows){
  check(rows.length===blockSize)
  sequence(rows,rows[0].seq-1)
  const key=blockKey(rows)
  if(!fs.existsSync(dir))fs.mkdirSync(dir,{mode:0o700})
  safeDir(dir)
  const file=path.join(dir,key+'.json')
  if(!fs.existsSync(file)){
    const tmp=path.join(dir,randomUUID()+'.tmp')
    fs.writeFileSync(tmp,JSON.stringify(rows),{flag:'wx',mode:0o600,flush:true})
    fs.renameSync(tmp,file)
  }
  readBlock(dir,key,rows[0].seq-1)
  return key
}

// Check every segment's identity at open. Only unchanged files can reuse the
// attachment list produced by a full read. Paging and exports always verify bytes.
function signature(dir,key){
  try{
    check(typeof key==='string'&&/^[a-f0-9]{64}$/.test(key))
    const s=fs.lstatSync(path.join(dir,key+'.json'),{bigint:true})
    check(s.isFile()&&s.nlink===1n&&s.size<=16777216n)
    return [s.dev,s.ino,s.size,s.mtimeNs,s.ctimeNs].join(':')
  }catch{check(false)}
}
function trackSent(sent,rows){
  for(const e of rows)if(e.kind==='agent'&&e.attachment?.id)sent.set(e.attachment.id,e.seq)
}
function summarize(key,offset,stamp,rows){
  const media=[...new Set(rows.flatMap(e=>(e.images||[e.attachment]).map(m=>m?.id)).filter(Boolean))]
  const latest=new Map()
  trackSent(latest,rows)
  const sent=[...latest]
  return {media,sent,proof:digest(JSON.stringify([key,offset,stamp,media,sent]))}
}
export function segmentSummary(dir,key,offset,rows){
  return summarize(key,offset,signature(dir,key),rows)
}

// Publish immutable blocks before committing their index with the ledger.
// A crash can leave an unreferenced file, never an index pointing at a partial block.
export function historyStore(dir,initial,cache=[]){
  const shared=new Set()
  const sent=new Map()
  function remember(rows){
    for(const e of rows)for(const m of e.images||[e.attachment])if(m?.id)shared.add(m.id)
    trackSent(sent,rows)
  }
  const {missing,blocks}=historyIndex(initial)
  if(blocks.length)safeDir(dir)
  const refreshed=[]
  blocks.forEach((key,i)=>{
    const offset=missing+i*blockSize
    const stamp=signature(dir,key)
    let entry=cache[i]
    if(!Array.isArray(entry?.media)||!Array.isArray(entry.sent)||
      entry.proof!==digest(JSON.stringify([key,offset,stamp,entry.media,entry.sent]))){
      entry=summarize(key,offset,stamp,readBlock(dir,key,offset))
      refreshed.push({i,entry})
    }
    for(const id of entry.media)shared.add(id)
    for(const [id,seq] of entry.sent)sent.set(id,seq)
  })
  function prepare(next){
    if(next.events.length<=500)return
    next.archive={missing,blocks:next.archive?.blocks.slice()??[]}
    const rows=next.events.splice(0,blockSize)
    next.archive.blocks.push(writeBlock(dir,rows))
    return rows
  }
  function range(chat,start,end){
    const rows=[]
    let at=Math.max(missing,start-1)
    const tail=chat.seq-chat.events.length
    while(at<end&&at<tail){
      const index=Math.floor((at-missing)/blockSize)
      const offset=missing+index*blockSize
      const batch=readBlock(dir,chat.archive.blocks[index],offset)
      rows.push(...batch.slice(at-offset,end-offset))
      at=offset+blockSize
    }
    if(at<end)rows.push(...chat.events.slice(at-tail,end-tail))
    return rows
  }
  function before(chat,bound,limit,kind){
    if(!Number.isSafeInteger(bound)||bound<1||bound>chat.seq+1||!Number.isSafeInteger(limit)||limit<1||limit>50)
      throw Object.assign(Error('历史分页参数无效'),{status:400})
    if(kind!==undefined&&!['agent','user'].includes(kind))throw Object.assign(Error('消息来源无效'),{status:400})
    // Bound work for sparse filters. Even an empty page advances nextBefore.
    const floor=Math.max(missing+1,bound-(kind?500:limit))
    const batch=range(chat,floor,bound-1)
    const events=kind?batch.filter(e=>e.kind===kind).slice(-limit):batch
    const nextBefore=kind&&events.length<limit?floor:events[0]?.seq??bound
    return {events,nextBefore,more:nextBefore>missing+1,earlierUnavailable:missing,cursor:chat.seq}
  }
  return {prepare,remember,missing,before,range,refreshed,shared:id=>shared.has(id),lastSent:id=>sent.get(id)}
}
