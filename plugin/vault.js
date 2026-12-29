import fs from 'node:fs'
import path from 'node:path'
import {createHash,randomUUID} from 'node:crypto'
import {capture,restore,verify} from './snapshot.js'

const hash=b=>createHash('sha256').update(b).digest('hex')
const encode=value=>Buffer.from(JSON.stringify(value))
const valid=value=>typeof value==='string'&&/^[a-f0-9]{64}$/.test(value)
const assert=(ok,msg='快照校验失败')=>{if(!ok)throw Error(msg)}
const join=path.join
function folder(p){
  if(!fs.existsSync(p))fs.mkdirSync(p,{mode:0o700})
  assert(fs.lstatSync(p).isDirectory()&&path.relative(path.resolve(p),fs.realpathSync.native(p))==='','备份目录不可用')
  return p
}
function checked(file,max=67108864){
  const s=fs.lstatSync(file)
  assert(s.isFile()&&s.nlink===1&&s.size<=max)
  return fs.readFileSync(file)
}
function write(p,bytes){
  fs.writeFileSync(p,bytes,{mode:0o600,flag:'wx',flush:true})
}
function publish(file,bytes){
  const tmp=file+'.'+randomUUID()+'.tmp'
  write(tmp,bytes)
  fs.renameSync(tmp,file)
}
const format=1
const keyOK=k=>typeof k==='string'&&/^[0-9]{13}-[a-f0-9]{64}$/.test(k)
export function vault(dir,id,revision){
  const parent=folder(join(path.dirname(dir),'safekeeping'))
  const home=folder(join(parent,hash(JSON.stringify([id,revision]))))
  const objects=folder(join(home,'objects')),versions=folder(join(home,'versions'))
  function read(key){
    assert(valid(key))
    const bytes=checked(join(objects,key))
    assert(hash(bytes)===key)
    return bytes
  }
  function info(key){
    assert(keyOK(key))
    const bytes=checked(join(versions,key),4*1024*1024)
    assert(hash(bytes)===key.slice(14))
    const meta=JSON.parse(bytes)
    assert(meta.format===format&&meta.at===Number(key.slice(0,13))&&valid(meta.root))
    return meta
  }
  function list(offset=0){
    assert(Number.isSafeInteger(offset)&&offset>=0)
    const keys=fs.readdirSync(versions).filter(keyOK).sort().reverse()
    return {path:home,total:keys.length,offset,items:keys.slice(offset,offset+6).map(key=>{
      try{
        const {at,messages,records,media,added,size}=info(key)
        return {key,at,messages,records,media,added,size}
      }catch{return {key,damaged:true,at:Number(key.slice(0,13))}}
    })}
  }
  function save(){
    let added=0,size=0
    const put=bytes=>{
      const key=hash(bytes)
      const dest=join(objects,key)
      if(!fs.existsSync(dest)){
        publish(dest,bytes);added++;size+=bytes.length
      }
      read(key)
      return key
    }
    const result=capture(dir,id,revision,put)
    const previous=list().items[0]
    if(previous&&!previous.damaged){
      const last=info(previous.key)
      if(last.root===result.root&&JSON.stringify(last.attachments)===JSON.stringify(result.attachments)&&
        JSON.stringify(last.blocks)===JSON.stringify(result.blocks))return {...previous,unchanged:true,added:0,size:0}
    }
    const at=Date.now(),bytes=encode({format,at,added,size,...result}),key=at+'-'+hash(bytes)
    publish(join(versions,key),bytes)
    info(key)
    return {key,at,added,size,messages:result.messages}
  }
  function materialize(key,stage){
    const meta=info(key)
    const bytes=read(meta.root)
    const data=JSON.parse(bytes)
    assert(data.owner===hash(id)&&data.revision===revision)
    const blockKeys=data.chat.archive?.blocks??[]
    assert(JSON.stringify(meta.blocks)===JSON.stringify(blockKeys))
    const out=folder(join(stage,'可恢复备份'))
    write(join(out,'data.json'),bytes)
    write(join(out,'manifest.json'),encode({format:1,created:meta.at,sha256:meta.root}))
    const media=folder(join(out,'media'))
    for(const [name,object] of meta.attachments){
      assert(valid(name));write(join(media,name),read(object))
    }
    if(blockKeys.length){
      const history=folder(join(out,'history'))
      for(const name of blockKeys){
        assert(valid(name));write(join(history,name+'.json'),read(name))
      }
    }
    verify(out)
    return {data,out}
  }
  function readable(data,out,stage){
    const profile=data.profile.values
    const books=folder(join(stage,'个人资料'))
    write(join(books,'角色卡.txt'),[profile.name,profile.identity,profile.personality].join('\n\n'))
    for(const [kind,name] of [['memory','记忆'],['diary','日记'],['notes','小笔记']]){
      const rows=data.books[kind]
      write(join(books,name+'.md'),rows.map(r=>'## '+(r.stateVersion%2?'［归档］':'')+r.title+'\n\n'+
        new Date(r.created).toLocaleString('zh-CN')+'\n\n'+r.text).join('\n\n'))
    }
    write(join(books,'待聊事项.json'),encode(data.wake?.thoughts||[]))
    write(join(books,'收藏与表情.json'),encode({favorites:data.chat.favorites||[],stickers:data.chat.stickers}))
    if(data.chat.life)write(join(books,'生活册.json'),encode(data.chat.life))
    const assets=folder(join(stage,'附件'))
    function asset(item){
      assert(valid(item.id))
      const ext=({'image/jpeg':'jpg','image/png':'png','image/webp':'webp','image/gif':'gif',
        'audio/mpeg':'mp3','audio/mp4':'m4a','audio/ogg':'ogg','audio/wav':'wav','audio/aac':'aac'})[item.mime]||'bin'
      const file=item.id+'.'+ext
      if(!fs.existsSync(join(assets,file)))write(join(assets,file),checked(join(out,'media',item.id)))
      return '附件/'+file
    }
    for(const s of data.chat.stickers)asset(s)
    for(const x of data.chat.life?.items||[])if(x.image)asset(x.image)
    const transcript=join(stage,'聊天记录.txt')
    write(transcript,'\uFEFF微光小屋 · 聊天记录\r\n')
    function page(rows){
      const lines=rows.map(e=>[
        '#'+e.seq+'  '+new Date(e.time).toLocaleString('zh-CN')+'  '+(e.kind==='user'?'我':profile.name||'对方'),
        e.quoted?'↪ #'+e.quoted.seq:'',e.action?'【'+e.action+'】':'',e.text,e.images?e.images.map(asset).join('  '):e.attachment?asset(e.attachment):''
      ].filter(Boolean).join('  '))
      fs.appendFileSync(transcript,lines.join('\r\n')+'\r\n')
    }
    for(const name of data.chat.archive?.blocks??[])page(JSON.parse(read(name)))
    page(data.chat.events)
  }
  function run(action,which){
    if(action==='backup')return save()
    if(!['export','restore','verify'].includes(action))throw Error('未知操作')
    const key=action==='export'?save().key:which
    assert(keyOK(key))
    const stage=fs.mkdtempSync(join(home,'.partial-'))
    try{
      const {data,out}=materialize(key,stage)
      if(action==='verify')return {key,verified:true}
      if(action==='restore'){
        const result=restore(out,home,'recovery-'+randomUUID())
        return {key,path:result.dir,messages:result.messages}
      }
      readable(data,out,stage)
      const target=join(home,'export-'+new Date().toISOString().replace(/[:.]/g,'-'))
      fs.renameSync(stage,target)
      return {key,path:target}
    }finally{
      // Only remove the temporary directory allocated for this operation.
      if(path.dirname(stage)===home&&path.basename(stage).startsWith('.partial-')&&fs.lstatSync(stage,{throwIfNoEntry:false})?.isDirectory())
        fs.rmSync(stage,{recursive:true,force:true})
    }
  }
  return {list,run}
}
