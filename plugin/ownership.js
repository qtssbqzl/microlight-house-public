import {createHash,randomUUID} from 'node:crypto'
import fs from 'node:fs'
import {createRequire} from 'node:module'
import {homedir} from 'node:os'
import path from 'node:path'

const require=createRequire(import.meta.url)
const digest=value=>createHash('sha256').update(value).digest('hex')
const defaultRoot=path.join(homedir(),'.whalenest','owners')

// Keep a write transaction open without storing any messages. The OS releases
// SQLite's locks even on a forced process exit. Never unlink a live lock file.
function hold(file){
  const st=fs.lstatSync(file,{throwIfNoEntry:false})
  if(st&&(!st.isFile()||st.nlink!==1))throw Error('通道锁文件无效')
  const {DatabaseSync}=require('node:sqlite')
  const db=new DatabaseSync(path.toNamespacedPath(file),{timeout:0})
  try{
    db.exec('BEGIN IMMEDIATE')
    return ()=>db.close()
  }catch(error){
    db.close()
    if([5,6].includes(error.errcode&255))
      throw Object.assign(Error('该资料目录或会话已被另一个通道占用'),{code:'WN_IN_USE'})
    throw error
  }
}

// Restores can change session ID several times. Preserve the first source
// digest separately from settings, which may be edited or rebound at any time.
export function originOf(dir,owner){
  const file=path.join(dir,'origin-'+owner+'.json')
  const st=fs.lstatSync(file,{throwIfNoEntry:false})
  if(!st)return owner
  if(!st.isFile()||st.nlink!==1||st.size>128)throw Error('迁移来源文件无效')
  const origin=JSON.parse(fs.readFileSync(file,'utf8'))
  if(typeof origin!=='string'||!/^[0-9a-f]{64}$/.test(origin))throw Error('迁移来源标识无效')
  return origin
}

// The session lock serializes these writes. A stale copy must not wake just
// because the newer writer exited. Keep only attempt time and daily count.
function reservations(root,origin){
  const file=path.join(root,'attempt-'+origin+'.json')
  const st=fs.lstatSync(file,{throwIfNoEntry:false})
  let latest
  if(st){
    if(!st.isFile()||st.nlink!==1||st.size>128)throw Error('唤醒记录无效')
    latest=JSON.parse(fs.readFileSync(file,'utf8'))
    if(!Number.isSafeInteger(latest?.last)||latest.last<=0||
       !Number.isSafeInteger(latest.used)||latest.used<1||latest.used>1440)throw Error('唤醒记录无效')
  }
  function check(state){
    if(latest&&(!state||state.last<latest.last||state.last===latest.last&&state.used<latest.used))
      throw Object.assign(Error('唤醒记录落后于本机最近一次投递，请使用最新副本'),{code:'WN_STALE'})
  }
  function record({last,used}){
    const temp=file+'.'+randomUUID()
    try{
      fs.writeFileSync(temp,JSON.stringify({last,used}),{mode:0o600,flag:'wx',flush:true})
      fs.renameSync(temp,file)
      latest={last,used}
    }catch(error){try{fs.unlinkSync(temp)}catch{};throw error}
  }
  return {check,record}
}

export function acquire(dir,id,root=defaultRoot){
  const real=fs.realpathSync.native(dir)
  const directory=digest(process.platform==='win32'?real.toLowerCase():real)
  fs.mkdirSync(root,{recursive:true,mode:0o700})
  const locks=[]
  const release=()=>{while(locks.length)locks.pop()()}
  try{
    locks.push(hold(path.join(root,'dir-'+directory+'.sqlite')))
    if(id!==undefined){
      const owner=digest(id)
      const origin=originOf(real,owner)
      for(const key of [...new Set([owner,origin])].sort())
        locks.push(hold(path.join(root,'session-'+key+'.sqlite')))
      if(fs.existsSync(path.join(real,'wake-'+owner+'.json.lock')))
        throw Object.assign(Error('旧版唤醒存档仍被占用'),{code:'WN_IN_USE'})
      return {release,attempts:reservations(root,origin)}
    }
    return {release}
  }catch(error){release();throw error}
}
