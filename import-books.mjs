import fs from 'node:fs'
import path from 'node:path'
import {createHash} from 'node:crypto'
import {TextDecoder} from 'node:util'
import {isDeepStrictEqual} from 'node:util'
import {backup} from './plugin/snapshot.js'
import {validateRows} from './plugin/journal.js'

const hash=s=>createHash('sha256').update(s).digest('hex')
const max=8*1024*1024
function check(ok,reason='旧资料结构不符，已停止转换'){
  if(!ok)throw Error(reason)
}
function directory(dir){
  const abs=path.resolve(dir)
  check(fs.lstatSync(abs).isDirectory()&&path.relative(abs,fs.realpathSync.native(abs))==='')
  return abs
}
function stamp(date,time='12:00'){
  const d=new Date(date+'T'+time+':00')
  const pad=n=>String(n).padStart(2,'0')
  check([d.getFullYear(),pad(d.getMonth()+1),pad(d.getDate())].join('-')===date&&
    pad(d.getHours())+':'+pad(d.getMinutes())===time,'日期或时间无效')
  return d.getTime()
}
function split(text){
  const pieces=[]
  while(text.length>8000){
    let end=text.lastIndexOf('\n',7999)+1
    if(end<4000)end=8000
    if(/[\uD800-\uDBFF]/.test(text[end-1]))end--
    pieces.push(text.slice(0,end))
    text=text.slice(end)
  }
  pieces.push(text)
  return pieces
}
function collect(root,account,personalDiary=false){
  const books={memory:[],diary:[],notes:[]}
  const stats={skipped:0,files:0}
  const used={memory:0,diary:0,notes:0}
  function read(kind,file){
    const s=fs.lstatSync(file)
    check(s.isFile()&&s.nlink===1&&s.size<=max)
    used[kind]+=s.size
    check(used[kind]<=max&&++stats.files<=5000,'资料超过容量限制')
    const text=new TextDecoder('utf-8',{fatal:true}).decode(fs.readFileSync(file))
    check(!text.includes('\0'))
    return {text,mtime:Math.trunc(s.mtimeMs)}
  }
  function add(kind,source,title,text,created,updated=created){
    const parts=split(text)
    for(const [i,part] of parts.entries()){
      const suffix=parts.length===1?'':' · '+(i+1)+'/'+parts.length
      const key='old_'+hash(JSON.stringify([kind,source,i]))
      books[kind].push({key,title:Array.from(title).slice(0,42).join('')+suffix,
        text:part,created,updated,version:1})
    }
  }
  function entries(dir){
    return fs.readdirSync(directory(dir),{withFileTypes:true}).sort((a,b)=>a.name<b.name?-1:a.name>b.name?1:0)
  }
  function memories(dir,prefix=''){
    check(prefix.split('/').length<=12)
    for(const item of entries(dir)){
      check(!item.isSymbolicLink())
      const file=path.join(dir,item.name)
      if(/^[_.]/.test(item.name)){stats.skipped++;continue}
      if(item.isDirectory()){memories(file,prefix+item.name+'/');continue}
      if(!item.name.endsWith('.md')){stats.skipped++;continue}
      const {text,mtime}=read('memory',file)
      if(!text.trim()){stats.skipped++;continue}
      const title=prefix+item.name.slice(0,-3)
      add('memory',title,title,text,mtime)
    }
  }
  memories(path.join(root,'memory'))
  const diary=path.join(root,'diary')
  for(const item of entries(diary)){
    check(!item.isSymbolicLink())
    if(!/^\d{4}-\d{2}-\d{2}\.md$/.test(item.name)){stats.skipped++;continue}
    const label=item.name.slice(0,-3)
    const {text}=read('diary',path.join(diary,item.name))
    if(personalDiary){
      // Explicitly scoped single-person archive. Free-form entries often contain Markdown subheadings.
      check([...text.matchAll(/(?:private|group):\d+/gi)].every(m=>m[0]===account),'个人日记中存在其他会话标记')
      check(text.includes(account)||text.trimStart().startsWith('# '+label),'无署名日记缺少对应日期')
      const entries=text.split(/(?=^##[ \t]+\d\d:\d\d[ \t]+private:\d+[ \t]*\r?$)/m)
      let index=0
      for(const entry of entries){
        const m=/^##[ \t]+(\d\d:\d\d)[ \t]+(private:\d+)[ \t]*\r?\n/.exec(entry)
        if(m)check(m[2]===account)
        const content=m?entry.slice(m[0].length):entry.replace(/^(?:(?:# [^\r\n]*|> [^\r\n]*)?\r?\n)+/,'')
        if(!content.trim())continue
        const title=m?label+' '+m[1]:label
        add('diary',[label,index++],title,content,stamp(label,m?.[1]||'12:00'))
      }
      continue
    }
    const blocks=text.split(/(?=^##[ \t])/m)
    let index=0
    for(const block of blocks){
      if(!block.trim()||/^# [^\r\n]*\s*$/.test(block))continue
      const m=/^##[ \t]+(\d\d:\d\d)[ \t]+((?:private|group):\d+)[ \t]*\r?\n/.exec(block)
      check(m,'日记中存在无法识别的会话标记')
      if(m[2]!==account){stats.skipped++;continue}
      const body=block.slice(m[0].length)
      add('diary',[label,index++],label+' '+m[1],body,stamp(label,m[1]))
    }
  }
  const agents=directory(path.join(root,'agents'))
  const notes=directory(path.join(agents,'notes'))
  const selected=path.join(notes,account.replace(':','-')+'.md')
  const {text}=read('notes',selected)
  let index=0
  for(const line of text.split(/\r?\n/)){
    if(!line.trim()||!index&&(line.startsWith('# ')||personalDiary&&line.startsWith('> ')))continue
    const m=/^- (\d{4}-\d{2}-\d{2}) (\d\d:\d\d)[ \t]*（([^）]+)）[ \t]*(.+)$/.exec(line)
    check(m&&m[3]===account,'小笔记缺少有效时间或混入其他会话')
    add('notes',index++,m[1]+' '+m[2],m[4],stamp(m[1],m[2]))
  }
  for(const rows of Object.values(books)){
    check(rows.length>0,'有资料类别为空，未发布不完整备份')
    rows.sort((a,b)=>b.created-a.created)
    validateRows(rows)
  }
  return {books,stats}
}

// Only explicit offline copies. Never change a running profile, reuse old
// access tokens, or write directly into an existing journal.
export function importBooks(source,parent,account){
  return importOffline(source,parent,account,{books:true})
}
export function importOffline(source,parent,account,{books:includeBooks,chat,personalDiary=false}){
  check(/^private:\d{1,20}$/.test(account),'需明确指定私聊编号')
  const root=directory(source),out=directory(parent)
  const rel=path.relative(root,out)
  check(rel==='..'||rel.startsWith('..'+path.sep)||path.isAbsolute(rel),'输出目录必须在源目录之外')
  check(includeBooks||chat)
  const {books,stats}=includeBooks?collect(root,account,personalDiary):{books:{},stats:{}}
  const tmp=fs.mkdtempSync(path.join(out,'.wn-partial-'))
  try{
    const id='offline-'+hash(account),owner=hash(id)
    const write=(name,data)=>fs.writeFileSync(path.join(tmp,name),JSON.stringify(data),{flag:'wx',mode:0o600,flush:true})
    write('binding.json',{id,revision:1})
    for(const [kind,rows] of Object.entries(books))write('whalenest-'+owner+'-'+kind+'.json',{format:1,owner,kind,rows})
    const transcript=chat?.(root,tmp,id,account)
    if(includeBooks)check(isDeepStrictEqual({books,stats},collect(root,account,personalDiary)),'转换期间源文件变化，请使用静止副本')
    return {...backup(tmp,out,tmp),...stats,transcript}
  }finally{
    if(path.dirname(tmp)===out&&path.basename(tmp).startsWith('.wn-partial-'))
      fs.rmSync(tmp,{recursive:true,force:true})
  }
}
