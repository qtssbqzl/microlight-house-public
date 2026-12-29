import fs from 'node:fs'
import {tagsOf,stickerHints} from './collections.js'
import path from 'node:path'
import {createHash,randomUUID} from 'node:crypto'
const types=['image/png','image/jpeg','image/gif','image/webp','audio/wav','audio/mpeg','audio/mp4','audio/ogg']
const limit=12*1024*1024
function fail(status,message){throw Object.assign(Error(message),{status})}
export function sniff(b){
  const tag=(i,s)=>b.toString('latin1',i,i+s.length)===s
  if(b.length<24)return
  if(tag(0,'\x89PNG\r\n\x1a\n')&&tag(12,'IHDR'))return types[0]
  if(tag(0,'\xff\xd8\xff'))return types[1]
  if(tag(0,'GIF89a')||tag(0,'GIF87a'))return types[2]
  if(tag(0,'RIFF')&&tag(8,'WEBP'))return types[3]
  if(tag(0,'RIFF')&&tag(8,'WAVE')&&b.length>=44)return types[4]
  if(tag(0,'ID3')||b[0]===255&&(b[1]&0xe0)===0xe0)return types[5]
  if(tag(4,'ftyp')&&['M4A ','isom','mp42'].includes(b.toString('latin1',8,12)))return types[6]
  if(tag(0,'OggS'))return types[7]
}
export function mediaStore(dir){
  const file=id=>path.join(dir,id)
  function get(id){
    if(typeof id!=='string'||!/^[a-f0-9]{64}$/.test(id))fail(400,'附件编号无效')
    const meta=file(id)+'.json'
    if(!fs.existsSync(meta)||!fs.existsSync(file(id)))fail(404,'本会话中没有该附件')
    return JSON.parse(fs.readFileSync(meta,'utf8'))
  }
  async function upload(req,target){
    const mime=req.headers['content-type']?.split(';')[0]
    const sticker=req.headers['x-sticker']==='1'
    if(!types.includes(mime)||sticker&&!mime.startsWith('image/'))fail(415,'不支持的媒体类型')
    const chunks=[]
    let size=0
    for await(const chunk of req){
      size+=chunk.length
      if(size>limit)fail(413,'附件超过 12 MiB')
      chunks.push(chunk)
    }
    target()
    const data=Buffer.concat(chunks)
    if(sniff(data)!==mime)fail(415,'附件格式与声明不一致')
    const kind=sticker?'sticker':mime.startsWith('image/')?'image':'voice'
    const id=createHash('sha256').update(kind).update(data).digest('hex')
    fs.mkdirSync(dir,{recursive:true,mode:0o700})
    if(fs.existsSync(file(id)+'.json'))return get(id)
    if(fs.readdirSync(dir).filter(n=>n.endsWith('.json')).length>=500)fail(409,'测试附件库已满')
    const meta={id,mime,kind,size,created:Date.now()}
    for(const [name,content] of [[file(id),data],[file(id)+'.json',JSON.stringify(meta)]]){
      const tmp=file(id)+'.'+randomUUID()
      fs.writeFileSync(tmp,content,{flag:'wx',mode:0o600})
      fs.renameSync(tmp,name)
    }
    return meta
  }
  function download(req,res,id){
    const {mime,size}=get(id)
    const headers={'Content-Type':mime,'X-Content-Type-Options':'nosniff','Cache-Control':'no-store','Accept-Ranges':'bytes'}
    let start=0,end=size-1
    const range=req.headers.range
    if(range){
      const match=/^bytes=(\d+)-(\d*)$/.exec(range)
      if(!match)fail(416,'无效范围')
      start=Number(match[1]);if(match[2])end=Math.min(end,Number(match[2]))
      if(start>end)fail(416,'无效范围')
      headers['Content-Range']='bytes '+start+'-'+end+'/'+size
    }
    res.writeHead(range?206:200,{...headers,'Content-Length':end-start+1})
    const stream=fs.createReadStream(file(id),{start,end})
    res.on('close',()=>stream.destroy())
    stream.on('error',()=>res.destroy()).pipe(res)
  }
  function preview(id){
    const m=get(id)
    if(m.size>4*1024*1024)fail(413,'预览上限为 4 MiB')
    return {type:m.kind==='voice'?'audio':'image',mimeType:m.mime,data:fs.readFileSync(file(id)).toString('base64')}
  }
  const shelf=dir+'.stickers'
  function stickers(edit,includeHints=false){
    const list=fs.existsSync(shelf)?JSON.parse(fs.readFileSync(shelf,'utf8')):[]
    if(!edit)return {items:list.map(item=>({...get(item.id),label:item.label,tags:tagsOf(item.tags),
      ...(includeHints?stickerHints(item.hints):{})}))}
    const {id,label,remove}=edit
    if(get(id).kind==='voice')fail(400,'语音不能用作表情')
    const next=list.filter(item=>item.id!==id)
    if(remove!==true){
      if(typeof label!=='string'||!label.trim()||label.length>36)fail(400,'表情名称须为 1–36 字')
      if(next.length>=100)fail(409,'最多收藏 100 个表情')
      const old=list.find(item=>item.id===id)
      const tags=tagsOf(edit.tags===undefined?old?.tags:edit.tags)
      next.unshift({id,label:label.trim(),...(tags.length?{tags}:{}),...stickerHints(includeHints?edit.hints??old?.hints:old?.hints)})
    }
    const tmp=shelf+'.'+randomUUID()
    fs.writeFileSync(tmp,JSON.stringify(next),{flag:'wx',mode:0o600})
    fs.renameSync(tmp,shelf)
    return {saved:true}
  }
  return {get,upload,download,preview,stickers}
}
