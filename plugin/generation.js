import {bailianKey} from './media-profile.js'
import fs from 'node:fs'
import path from 'node:path'
import {sniff} from './media.js'
import {spawn} from 'node:child_process'
import {randomUUID,createHash} from 'node:crypto'
import {setTimeout as delay} from 'node:timers/promises'

const max=12*1024*1024
const fail=(status,message)=>{throw Object.assign(Error(message),{status})}
const problem=hint=>{throw Object.assign(Error(hint),{hint})}
const asset=name=>typeof name==='string'&&!!name.trim()&&name.length<=256&&
  !/[:\x00-\x1f]/.test(name)&&name.split(/[\\/]/).every(part=>part.trim()&&!/^\.{1,2}$/.test(part.trim()))
export function providers(g){
  return {voice:g?.voice?.provider==='windows'||(g?.voice?.provider==='qwen'&&!!g.voice.voice),
    image:g?.image?.provider==='comfyui'&&!!g.image.checkpoint}
}

const script=String.raw`
$ErrorActionPreference='Stop'
Add-Type -AssemblyName System.Speech
[Console]::InputEncoding=[Text.Encoding]::UTF8
$s=New-Object System.Speech.Synthesis.SpeechSynthesizer
$m=New-Object IO.MemoryStream
try {
  $v=$s.GetInstalledVoices() | Where-Object {$_.Enabled -and $_.VoiceInfo.Culture.Name -eq 'zh-CN'} | Select-Object -First 1
  if(!$v){throw 'Missing zh-CN'}
  if($env:WN_INSPECT_ONLY -eq '1'){[Console]::Write('ok');return}
  $s.SelectVoice($v.VoiceInfo.Name)
  $s.SetOutputToWaveStream($m)
  $s.Speak([Console]::In.ReadToEnd())
  $s.SetOutputToNull()
  $m.Position=0
  $m.CopyTo([Console]::OpenStandardOutput())
} finally {$s.Dispose();$m.Dispose()}
`
function speak(text,signal,inspect=false){
  return new Promise((resolve,reject)=>{
    const child=spawn('powershell.exe',['-NoProfile','-NonInteractive','-Command',script],{
      windowsHide:true,signal,stdio:['pipe','pipe','ignore'],env:{...process.env,WN_INSPECT_ONLY:inspect?'1':'0'}})
    const chunks=[]
    let size=0
    child.on('error',reject)
    child.stdout.on('data',b=>{if((size+=b.length)>max)child.kill();else chunks.push(b)})
    child.on('close',code=>code===0&&size<=max?resolve(Buffer.concat(chunks)):reject(Error()))
    child.stdin.on('error',reject)
    child.stdin.end(text,'utf8')
  })
}

export function synthesize(socket,model,voice,text,signal){
  return new Promise((resolve,reject)=>{
    const task_id=randomUUID(),chunks=[]
    let started=false,size=0,done=false
    function finish(success=false){
      if(done)return
      done=true
      signal.removeEventListener('abort',abort)
      socket.terminate()
      if(success&&size)resolve(Buffer.concat(chunks))
      else reject(Error('语音生成失败'))
    }
    const abort=()=>finish()
    const send=(action,input,options={})=>socket.send(JSON.stringify({
      header:{action,task_id,streaming:'duplex'},payload:{...options,input}
    }))
    socket.on('error',abort).on('close',abort)
    signal.addEventListener('abort',abort,{once:true})
    if(signal.aborted)return abort()
    socket.on('open',()=>send('run-task',{},{
      task_group:'audio',task:'tts',function:'SpeechSynthesizer',model,parameters:{voice,text_type:'PlainText',format:'mp3',sample_rate:24000,bit_rate:64}
    }))
    socket.on('message',(buf,binary)=>{
      if(done)return
      try{
        if(binary){
          if(!started||(size+=buf.length)>max)return abort()
          chunks.push(buf)
          return
        }
        const {header}=JSON.parse(buf)
        if(header.task_id!==task_id)return abort()
        if(header.event==='task-started'&&!started){
          started=true
          send('continue-task',{text})
          send('finish-task',{})
        }else if(header.event==='task-finished')finish(true)
        else if(header.event==='task-failed')abort()
      }catch{abort()}
    })
  })
}
export async function qwen(cfg,text,signal){
  const key=bailianKey(cfg)
  if(!key)problem('未找到配置的百炼凭据')
  const {default:WS}=await import('ws').catch(()=>problem('千问需要在插件目录安装 ws 依赖'))
  signal.throwIfAborted()
  const socket=new WS('wss://cn-beijing.maas.qianwenaiapi.com/api-ws/v1/inference',{
    headers:{authorization:'bearer '+key,'X-DashScope-DataInspection':'enable'},maxPayload:max,handshakeTimeout:10000
  })
  return synthesize(socket,cfg.model||'qwen-audio-3.0-tts-flash',cfg.voice,text,signal)
}

function localClient(cfg,signal){
  const port=cfg.port??8188
  if(!Number.isInteger(port)||port<1||port>65535)problem('ComfyUI 端口无效')
  if(!asset(cfg.checkpoint))problem('请检查绘图模型名称')
  const strength=cfg.strength??0.75
  if(cfg.lora!==undefined&&(!asset(cfg.lora)||!Number.isFinite(strength)||strength<0||strength>1.5))
    problem('请检查 LoRA 名称及强度（0–1.5）')
  async function request(route,body){
    const r=await fetch('http://127.0.0.1:'+port+route,{signal,redirect:'error',
      ...(body instanceof FormData?{method:'POST',body}:body?{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify(body)}:{})})
      .catch(()=>problem('无法连接本机 ComfyUI，请检查服务和端口'))
    if(!r.ok){
      await r.body?.cancel()
      problem(route==='/prompt'?'ComfyUI 拒绝任务，请检查模型、LoRA 和工作流':'无法读取 ComfyUI 任务或临时图片')
    }
    const parts=[]
    let size=0
    for await(const b of r.body){
      if((size+=b.length)>max)problem('ComfyUI 返回内容超过 12 MiB')
      parts.push(b)
    }
    const data=Buffer.concat(parts)
    return route.startsWith('/view?')?data:JSON.parse(data)
  }
  return request
}
// Explicit desktop check. Never submit an image or transmit text to a cloud service.
export async function inspectGeneration(g){
  const signal=AbortSignal.timeout(5500)
  async function voice(){
    if(!g?.voice)return '未配置语音'
    if(g.voice.provider==='windows'){
      try{
        if((await speak('',signal,true)).toString()==='ok')return '已检测到 Windows 中文音色'
      }catch{}
      return '未检测到可用的 Windows 中文音色'
    }
    if(g.voice.provider!=='qwen'||!g.voice.voice)return '请检查语音服务和音色编号'
    const missing=[]
    if(!bailianKey(g.voice))missing.push('WN_QWEN_API_KEY')
    try{await import('ws')}catch{missing.push('ws 依赖')}
    return missing.length?'千问缺少 '+missing.join('、'):'千问本地配置齐全，未验证云端授权'
  }
  async function image(){
    if(!g?.image)return '未配置绘图'
    if(!providers(g).image)return '请检查绘图服务和模型名称'
    try{
      const request=localClient(g.image,signal)
      const loaded=async(type,param,name)=>{
        const spec=(await request('/object_info/'+type))[type]?.input?.required?.[param]
        const names=spec?.[0]==='COMBO'?spec[1]?.options:spec?.[0]
        return Array.isArray(names)&&names.includes(name)
      }
      if(!await loaded('CheckpointLoaderSimple','ckpt_name',g.image.checkpoint))return 'ComfyUI 未列出指定绘图模型'
      if(g.image.lora&&!await loaded('LoraLoader','lora_name',g.image.lora))return 'ComfyUI 未列出指定 LoRA'
      return g.image.lora?'ComfyUI 在线，已找到模型和 LoRA':'ComfyUI 在线，已找到模型'
    }catch(e){return signal.aborted?'ComfyUI 检查超时':e?.hint||'无法读取 ComfyUI 模型列表'}
  }
  const [v,i]=await Promise.all([voice(),image()])
  return {voice:v,image:i}
}
function imageText(cfg,prompt,reference,changeOutfit){
  if(changeOutfit!==undefined&&typeof changeOutfit!=='boolean')fail(400,'换装参数无效')
  let tags
  if(reference!==undefined){
    const ref=typeof reference==='string'&&cfg.references?.find(r=>r.name===reference)
    tags=changeOutfit?ref?.identity:ref?.tags
    if(typeof tags!=='string'||!tags.trim())fail(400,'未找到指定参考形象或换装标签')
  }else if(changeOutfit)fail(400,'换装需要指定参考形象')
  return [cfg.prefix,tags,prompt].filter(Boolean).join(', ')
}
function pairReference(cfg,name,outfit){
  if(outfit!==undefined&&typeof outfit!=='boolean')fail(400,'换装参数无效')
  const ref=typeof name==='string'&&cfg.references?.find(r=>r.name===name)
  const tags=outfit?ref?.identity:ref?.tags
  if(typeof tags!=='string'||!tags.trim())fail(400,'双人绘图需要两个有效的形象和对应标签')
  if(!cfg.referenceDir||!asset(ref.file)||/[\\/]/.test(ref.file))fail(400,'参考图未配置')
  const file=path.join(cfg.referenceDir,ref.file)
  const st=fs.lstatSync(file,{throwIfNoEntry:false})
  if(!st?.isFile()||st.nlink!==1||st.size>max)fail(400,'参考图不可用或过大')
  const bytes=fs.readFileSync(file),mime=sniff(bytes)
  const ext={'image/png':'png','image/jpeg':'jpg','image/webp':'webp'}[mime]
  if(!ext)fail(400,'双人参考图格式不支持')
  const key=createHash('sha256').update(bytes).digest('hex')
  const clean=tags.split(',').map(t=>t.trim()).filter(t=>t&&!/^(solo|1girl|1boy|single person)$/i.test(t))
  let front
  if(ref.front!==undefined){
    if(!Array.isArray(ref.front)||ref.front.length!==4||
      !ref.front.every((n,i)=>Number.isInteger(n)&&n>=(i<2?0:1)&&n<=16384))fail(400,'参考图正面范围无效')
    const [x,y,width,height]=ref.front
    front={x,y,width,height}
  }
  return {bytes,mime,filename:'ml-'+key+'.'+ext,tags:clean.join(', '),front}
}
async function pairGraph(graph,pair,request,node){
  // Keep the reference images on the loopback ComfyUI instance, in its temporary area.
  for(const [i,ref] of pair.entries()){
    const form=new FormData()
    form.append('image',new Blob([ref.bytes],{type:ref.mime}),ref.filename)
    form.append('type','temp')
    form.append('overwrite','true')
    const result=await request('/upload/image',form)
    if(result.name!==ref.filename||result.type!=='temp'||result.subfolder)problem('本机未接收临时参考图')
    const key=10+i*2
    graph[key]=node('LoadImage',{image:ref.filename+' [temp]'})
    if(ref.front)graph[20+i]=node('ImageCrop',{image:[String(key),0],...ref.front})
    const source=ref.front?20+i:key
    graph[key+1]=node('ImageScale',{image:[String(source),0],upscale_method:'lanczos',width:512,height:768,crop:'center'})
  }
  graph[14]=node('EmptyImage',{width:1024,height:768,batch_size:1,color:0xffffff})
  for(const i of [0,1])graph[15+i]=node('ImageCompositeMasked',{destination:[String(14+i),0],
    source:[String(11+i*2),0],x:512*i,y:0,resize_source:false})
  graph[4]=node('VAEEncode',{pixels:['16',0],vae:['1',2]})
  graph[5].inputs.denoise=.82
}
async function draw(cfg,text,signal,pair){
  const request=localClient(cfg,signal)
  const strength=cfg.strength??0.75
  const node=(class_type,inputs)=>({class_type,inputs})
  const prompt={
    1:node('CheckpointLoaderSimple',{ckpt_name:cfg.checkpoint}),
    2:node('CLIPTextEncode',{text,clip:['1',1]}),
    3:node('CLIPTextEncode',{text:cfg.negative||'',clip:['1',1]}),
    4:node('EmptyLatentImage',{width:1024,height:1024,batch_size:1}),
    5:node('KSampler',{model:['1',0],positive:['2',0],negative:['3',0],latent_image:['4',0],
      seed:Math.floor(Math.random()*2**32),steps:cfg.steps??24,cfg:cfg.cfg??6,sampler_name:cfg.sampler??'euler',scheduler:'normal',denoise:1}),
    6:node('VAEDecode',{samples:['5',0],vae:['1',2]}),
    7:node('PreviewImage',{images:['6',0]})
  }
  if(cfg.lora){
    prompt[8]=node('LoraLoader',{model:['1',0],clip:['1',1],lora_name:cfg.lora,
      strength_model:strength,strength_clip:strength})
    prompt[2].inputs.clip=prompt[3].inputs.clip=['8',1]
    prompt[5].inputs.model=['8',0]
  }
  if(pair)await pairGraph(prompt,pair,request,node)
  const {prompt_id:id}=await request('/prompt',{prompt})
  if(typeof id!=='string'||!/^[-\w]{1,100}$/.test(id))throw Error()
  for(;;){
    const job=(await request('/history/'+id))[id]
    if(job?.status?.status_str==='error')problem('ComfyUI 执行失败，请检查显存和模型兼容性')
    const img=job?.outputs?.['7']?.images?.[0]
    if(img){
      if(img.type!=='temp'||!/^[-\w.]+\.png$/.test(img.filename)||img.subfolder)throw Error()
      return request('/view?'+new URLSearchParams({filename:img.filename,type:'temp'}))
    }
    if(job?.status?.completed)throw Error()
    await delay(1000,null,{signal})
  }
}

export function generation(g,media){
  const enabled=providers(g),jobs=new Map(),stop=new AbortController()
  function prune(){
    for(const [id,j] of jobs)if(Date.now()-j.at>3600000)jobs.delete(id)
  }
  function run({ticket,op,jobId,text,prompt,reference,reference2,changeOutfit,changeOutfit2},authorize){
    prune()
    if(op==='image_references'){
      if(!enabled.image)fail(403,'未启用绘图')
      return {items:(g.image.references??[]).map(r=>({name:r.name,canChangeOutfit:!!r.identity}))}
    }
    if(op==='generation_status'){
      const j=jobs.get(jobId)
      if(!j||j.ticket!==ticket)fail(404,'任务不存在或已过期')
      return j.result
    }
    const image=op==='image_create',kind=image?'image':'voice',input=image?prompt:text
    if(!enabled[kind])fail(403,'未启用此生成服务')
    if(typeof input!=='string'||!input.trim()||input.length>(image?1500:300))fail(400,'无效生成内容')
    let source=input,pair
    if(image&&g.image.singleOnly&&(reference2!==undefined||changeOutfit2!==undefined))fail(400,'当前绘图仅支持单个参考形象')
    if(image&&reference2!==undefined){
      if(!reference||reference===reference2)fail(400,'请选择两个不同的参考形象')
      pair=[pairReference(g.image,reference,changeOutfit),pairReference(g.image,reference2,changeOutfit2)]
      if(pair[0].filename===pair[1].filename)fail(400,'两张参考图内容相同')
      source=[g.image.prefix,'two people','left person: '+pair[0].tags,'right person: '+pair[1].tags,input].filter(Boolean).join(', ')
    }else if(image){
      if(changeOutfit2!==undefined)fail(400,'请先指定第二个形象')
      source=imageText(g.image,input,reference,changeOutfit)
    }
    const id=createHash('sha256').update(JSON.stringify([ticket,op,source,pair?.map(r=>[r.filename,r.front])])).digest('hex')
    if(jobs.has(id))return jobs.get(id).result
    const all=[...jobs.values()]
    if(jobs.size>=100||all.some(j=>j.kind===kind&&j.result.state==='running')||
       all.filter(j=>j.ticket===ticket&&j.kind===kind).length>=3)fail(429,'生成服务忙或已达次数限制')
    const j={ticket,kind,at:Date.now(),result:{jobId:id,state:'running'}}
    jobs.set(id,j)
    const controller=new AbortController()
    const signal=AbortSignal.any([stop.signal,controller.signal,AbortSignal.timeout(image?180000:45000)])
    const check=()=>{signal.throwIfAborted();authorize()}
    const timer=setInterval(()=>{try{check()}catch{controller.abort()}},1000)
    async function generate(){
      try{
        check()
        const local=g.voice?.provider==='windows'
        const bytes=await (image?draw(g.image,source,signal,pair):local?speak(input,signal):qwen(g.voice,input,signal))
        const mime=image?'image/png':local?'audio/wav':'audio/mpeg'
        const meta=await media.upload(Object.assign([bytes],{headers:{'content-type':mime}}),check)
        j.result={jobId:id,state:'ready',mediaId:meta.id,kind,mime,size:meta.size}
      }catch(e){
        j.result={jobId:id,state:'failed',error:signal.aborted?'生成已中止或超时':e?.hint||(image?'请检查 ComfyUI 服务及模型':'请检查语音服务、依赖及音色配置')}
      }finally{clearInterval(timer)}
    }
    void generate()
    return j.result
  }
  return {run,activeKinds:()=>[...jobs.values()].filter(j=>j.result.state==='running').map(j=>j.kind),busy:()=>[...jobs.values()].some(j=>j.result.state==='running'),close:()=>stop.abort(),owns:id=>{prune();return !!id&&[...jobs.values()].some(j=>j.result.mediaId===id)}}
}
