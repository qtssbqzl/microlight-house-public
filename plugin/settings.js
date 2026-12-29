import fs from 'node:fs'
import path from 'node:path'
import {createHash,randomUUID} from 'node:crypto'

export const defaults={memory:'',diary:'',notes:'',name:'',identity:'',personality:'',evolve:false,
  wake:false,minutes:120,limit:6,quiet:true,start:'23:00',end:'08:00'}
const directories=['memory','diary','notes']
export class Invalid extends Error {}
export function validate(input){
  const out={}
  for(const [key,value] of Object.entries(defaults)){
    const v=input?.[key]
    if(typeof v!==typeof value)throw new Invalid('缺少设置或格式错误')
    if(typeof v==='string'&& (v.includes('\0')||v.length>(key==='name'?80:directories.includes(key)?500:16000)))throw new Invalid('名称最多 80 字，路径 500 字，角色卡每栏 16000 字')
    out[key]=typeof v==='string'?v.trim():v
  }
  // Omit optional switches when off so older snapshots round-trip unchanged.
  for(const key of ['natural','skipNotes']){
    if(key in input&&typeof input[key]!=='boolean')throw new Invalid('节奏设置无效')
    if(input[key])out[key]=true
  }
  const seen=new Set()
  for(const key of directories){
    const value=out[key]
    if(!value)continue
    if(!path.isAbsolute(value)||value.startsWith('//')||value.startsWith('\\\\')||
      (process.platform==='win32'&&(!/^[a-z]:[\\/]/i.test(value)||/[<>:"|?*]/.test(value.slice(2)))))throw new Invalid('请填写本机绝对目录路径，或留空')
    let real
    try{
      if(!fs.statSync(value).isDirectory())throw Error()
      fs.accessSync(value,fs.constants.R_OK|fs.constants.W_OK)
      real=fs.realpathSync.native(value)
    }catch{throw new Invalid(key+' 目录不存在或无法访问，请先建立目录')}
    const canonical=process.platform==='win32'?real.toLowerCase():real
    if(seen.has(canonical))throw new Invalid('请为三类资料选择不同的目录')
    seen.add(canonical)
    out[key]=real
  }
  for(const [k,max] of [['minutes',10080],['limit',1440]]){
    if(!Number.isInteger(out[k])||out[k]<1||out[k]>max)throw new Invalid('间隔须为 1–10080 分钟，每日上限须为 1–1440 次')
  }
  if(![out.start,out.end].every(v=>/^([01]\d|2[0-3]):[0-5]\d$/.test(v))||out.quiet&&out.start===out.end)throw new Invalid('请检查免打扰起止时间')
  return out
}

export function profiles(dir){
  function file(id){
    const key=createHash('sha256').update(id).digest('hex')
    return path.join(dir,'profiles',key+'.json')
  }
  function read(id){
    const f=file(id)
    if(!fs.existsSync(f))return {version:0,values:{...defaults}}
    const data=JSON.parse(fs.readFileSync(f,'utf8'))
    if(!Number.isSafeInteger(data.version)||!data.values)throw Error('invalid profile')
    return data
  }
  // Provision only on an explicit selection. A pre-existing profile (even with
  // blank paths) or a legacy root-level book must remain exactly where it was.
  function initialize(id){
    const f=file(id)
    const owner=path.basename(f,'.json')
    if(fs.existsSync(f)||directories.some(k=>fs.existsSync(path.join(dir,'whalenest-'+owner+'-'+k+'.json'))))return
    const values={...defaults}
    const root=path.resolve(dir)
    for(const key of directories){
      const location=path.join(root,'books',owner.slice(0,16),key)
      fs.mkdirSync(location,{recursive:true,mode:0o700})
      if(path.relative(fs.realpathSync.native(root),fs.realpathSync.native(location))!==path.relative(root,location))
        throw new Invalid('默认目录指向了其他位置，请检查资料目录')
      values[key]=location
    }
    const data={version:0,values:validate(values)}
    fs.mkdirSync(path.dirname(f),{recursive:true,mode:0o700})
    // Exclusive creation also works on volumes without hard-link support.
    try{fs.writeFileSync(f,JSON.stringify(data),{flag:'wx',mode:0o600,flush:true})}
    catch(e){if(e.code!=='EEXIST')throw e}
  }
  function save(id,version,input){
    const old=read(id)
    if(old.version!==version)throw new Invalid('设置已被修改，请刷新后再试')
    const values=validate(input)
    const data={version:version+1,values,updated:Date.now(),previous:old.version?old.values:null}
    const f=file(id)
    fs.mkdirSync(path.dirname(f),{recursive:true,mode:0o700})
    const temp=f+'.'+randomUUID()
    fs.writeFileSync(temp,JSON.stringify(data),{flag:'wx',mode:0o600})
    fs.renameSync(temp,f)
    return data
  }
  return {read,save,initialize}
}
