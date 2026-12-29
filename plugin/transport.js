import {lifeStore} from './life.js'
import {attachCare} from './care.js'
import {daily} from './daily.js'
import {manageLinks} from './links.js'
import {attachDesktopNetwork} from './network.js'
const basicMoves=['wave','approach','sit','stand','home']
const legacyMoves=[...basicMoves,'face','greet','together','hug']
const invitations=new Map(['牵手散步','依偎靠肩','背后抱','摸摸头','一起入睡','抱抱'].map((title,i)=>
  ['小屋邀请·'+title,'invite_'+['hand','lean','backhug','pat','sleep','hug'][i]]))
const soloMoves=['nap','read','tea','plant','sofa','desk','tank','mirror','cat']
const outfits=['wear_original','wear_berry','wear_midnight','wear_pine']
const chores=['water','feed','play_cat','vinyl']
export const roomActivities=Object.freeze(['sit','sofa','nap','read','tea','desk','plant','tank','mirror','cat',...chores,'quiet'])
export const roomActions=Object.freeze([...legacyMoves,...soloMoves,...invitations.values(),...chores,...outfits])
const needs={sofa:'双人沙发',desk:'写字桌',tank:'水族箱',feed:'水族箱',mirror:'穿衣镜',cat:'猫窝',play_cat:'猫窝',vinyl:'唱片柜'}
const stageItems=['床','书架','椅子','茶几','灯','绿植','鲸鱼抱枕','你','对方']
// Optional mobile furniture is addressed by catalog index, never by phone-supplied prose.
const furnishings=['双人沙发','写字桌','衣柜','床头柜','水族箱','穿衣镜','唱片柜','猫窝']
const zones=['窗边小屋','阳台','厨房','花园']
const objectNames=[...stageItems,...furnishings]
const outcomes=['scheduled','offered','playing','finished','blocked','interrupted','reduced','declined','expired']
// Only accept the numeric scene format. Never put phone-provided prose into a model context.
function readScene(scene){
  const invalid=()=>fail(400,'小屋状态无效')
  if(!scene||typeof scene!=='object')invalid()
  const {mode,night,size,items,pose,action,furniture=[]}=scene
  if(mode==='editing'||mode==='hidden')return {mode}
  if(mode!=='open'||typeof night!=='boolean'||!['standing','seated','walking','sitting','standing_up','resting'].includes(pose)||
    !(action==='idle'||roomActions.includes(action)))invalid()
  if(!Array.isArray(size)||size.length!==2||!size.every(v=>Number.isInteger(v)&&v>=0&&v<=10))invalid()
  const width=(64+4*size[0])/10,depth=(54+4*size[1])/10
  if(!Array.isArray(items)||items.length!==stageItems.length)invalid()
  const positions={}
  function put(name,p){
    if(!Array.isArray(p)||p.length!==3||!p.every(Number.isSafeInteger)||
       Math.abs(p[0])>width*50+.01||Math.abs(p[1])>depth*50+.01||p[2]<0||p[2]>359)invalid()
    positions[name]=[p[0]/100,p[1]/100,p[2]]
  }
  items.forEach((p,i)=>put(stageItems[i],p))
  if(!Array.isArray(furniture)||furniture.length>furnishings.length)invalid()
  for(const row of furniture){
    if(!Array.isArray(row)||row.length!==4)invalid()
    const [id,...p]=row
    if(!Number.isInteger(id)||id<0||id>=furnishings.length||positions[furnishings[id]])invalid()
    put(furnishings[id],p)
  }
  if(scene.props!==undefined){
    if(!Array.isArray(scene.props)||scene.props.length>4)invalid()
    for(const row of scene.props){
      if(!Array.isArray(row)||row.length!==4)invalid()
      const [i,...p]=row,name=['导入摆件','导入矮柜','导入宽桌','导入高柜'][i]
      if(!Number.isInteger(i)||!name||positions[name])invalid()
      put(name,p)
    }
  }
  const [a,b]=items.slice(-2)
  const extra={}
  if(scene.activity!==undefined){
    if(!['walk','sit','idle',...soloMoves,...legacyMoves,'lean','backhug','pat','sleep','hand'].includes(scene.activity)||
        !['self','peer','both'].includes(scene.actor)||!['standing','seated','walking','resting'].includes(scene.otherPose))invalid()
    extra.activity=scene.activity;extra.actor=scene.actor;extra.otherPose=scene.otherPose
    if(scene.resting===true)extra.resting=true
  }
  // Protocol 2.9 uses bounded numeric codes, including activity provenance. No private labels.
  if(scene.day!==undefined){
    const d=scene.day
    if(!Array.isArray(d)||d.length!==10||!d.every((v,i)=>Number.isInteger(v)&&v>=0&&v<=[2,2,2,15,3,5,1,1,1,60][i]))invalid()
    const [setting,sky,by,slot,pet,flowers,fed,watered,vinyl,minutes]=d
    extra.day={routine:['natural','agent','paused'][setting],virtualWeather:['clear','rain','snow'][sky],
      source:['idle','local','agent'][by],current:roomActivities[slot-1]??null,
      cat:['absent','nest','walking','visiting'][pet],flowers,fishFed:!!fed,watered:!!watered,spinning:!!vinyl,minutes}
  }
  if(scene.climate!==undefined){
    const c=scene.climate
    if(!extra.day||!Array.isArray(c)||c.length!==2||!c.every(n=>Number.isInteger(n)&&n>=0&&n<4))invalid()
    extra.day.season=['spring','summer','autumn','winter'][c[0]]
    extra.day.virtualWeather=['clear','rain','snow','mist'][c[1]]
  }
  if(scene.wardrobe!==undefined){
    if(!Number.isInteger(scene.wardrobe)||!outfits[scene.wardrobe])invalid()
    extra.wardrobe={current:outfits[scene.wardrobe],choices:outfits}
  }
  if(scene.decorate===true)extra.decorate=true
  if(scene.space!==undefined){
    const v=scene.space
    if(!Array.isArray(v)||v.length!==5||!Number.isInteger(v[0])||!zones[v[0]]||
       !Number.isSafeInteger(v[1])||v[1]<0||v[1]>2147483647)invalid()
    const ids=new Set()
    const names=(arr,removed=false)=>{
      if(!Array.isArray(arr)||arr.length>objectNames.length)invalid()
      return arr.map(i=>{
        if(!Number.isInteger(i)||i<0||i>=objectNames.length||i===7||i===8||ids.has(i)||
          removed===Object.hasOwn(positions,objectNames[i]))invalid()
        ids.add(i);return objectNames[i]
      })
    }
    extra.space=zones[v[0]]
    extra.lastEdit={revision:v[1],added:names(v[2]),removed:names(v[3],true),moved:names(v[4])}
    if(v[0]===2){
      for(const [key,value] of [['衣柜','冰箱'],['床头柜','烤箱']]){
        if(positions[key]){positions[value]=positions[key];delete positions[key]}
        for(const group of ['added','removed','moved'])extra.lastEdit[group]=extra.lastEdit[group].map(n=>n===key?value:n)
      }
    }
  }
  // Older Android builds also set resting but used standing as a compatibility pose.
  const lying=extra.resting===true
  const currentPose=lying&&extra.actor!=='self'?'resting':pose
  if(lying&&extra.actor!=='peer')extra.otherPose='resting'
  return {mode,night,width,depth,pose:currentPose,action,...extra,distance:Math.round(Math.hypot(a[0]-b[0],a[1]-b[1]))/100,positions}
}
export const MAX_CHAT_WAIT_MS=600000
export const DEFAULT_CHAT_WAIT_MS=30000
import {mediaProfile} from './media-profile.js'
import {acquire} from './ownership.js'
import {openLedger} from './ledger.js'
import {idle,wakeScheduler,promptTime} from './wake.js'
import {journal} from './journal.js'
import {generation,inspectGeneration} from './generation.js'
import {mediaStore} from './media.js'
import {favorites,matchStickers,tagsOf} from './collections.js'
import http from 'node:http'
import {randomUUID,randomBytes,createHash} from 'node:crypto'
import fs from 'node:fs'
import path from 'node:path'
import {EventEmitter} from 'node:events'

import {extras,games,parseBoard,incoming,response} from './play.js'
export const actions=[...extras,'摸头','戳戳','抱抱','亲亲','送礼物','揪呆毛','投喂','求抱抱','早安','晚安']
export function guardFor(store,id,revision){
  return exec=>{
    if(!exec.name.startsWith('mcp__whalenest__'))return
    try{
      const b=store.read(),h=exec.agent?.session?.header
      if(b.id===id&&b.revision===revision&&h?.id===id&&!h.parentSession&&!h.archived)return
    }catch{}
    return '微光小屋只允许绑定的主会话使用'
  }
}

const digest=s=>createHash('sha256').update(s).digest('hex')
const fail=(status,error)=>{throw Object.assign(Error(error),{status})}
const checkText=t=>typeof t==='string'&&t.trim().length>0&&t.length<=8000
export function startTransport(options){
  const {config,dir,lockRoot,legacyCheck}=options
  const {id,revision,phoneKey,toolKey,port}=config
  if(typeof id!=='string'||!id||!Number.isSafeInteger(revision)||!Number.isInteger(port)||port<0||port>65535||
    ![phoneKey,toolKey].every(k=>typeof k==='string'&&/^[a-f0-9]{64}$/.test(k))||phoneKey===toolKey)
    throw Error('无效的开发通道配置')
  const {release,attempts}=acquire(dir,id,lockRoot)
  let index
  function dispose(){
    try{index?.close()}finally{index=null;release()}
  }
  try{
    const bound=options.store.read()
    if(bound.id!==id||bound.revision!==revision)throw Object.assign(Error('绑定已变更'),{code:'WN_BINDING'})
    legacyCheck?.()
    const file=path.join(dir,'channel-'+digest(JSON.stringify([id,revision]))+'.json')
    index=openLedger(file)
    const server=openTransport(options,attempts,file,index)
    server.once('close',dispose)
    const failed=()=>{if(!server.listening)dispose()}
    server.once('error',failed)
    server.once('listening',()=>server.off('error',failed))
    return server
  }catch(error){dispose();throw error}
}
function openTransport({ctx,store,dir,config,now=Date.now,random,legacyCheck},attempts,file,index){
  const {id,revision,phoneKey,toolKey,port}=config
  // A conflict pauses this instance until deliberately reopened. A restarting
  // watchdog must not cause alternating deliveries from two services.
  let conflict
  function beforeDispatch(){
    if(conflict)throw conflict
    try{legacyCheck?.()}catch(e){conflict=e;throw e}
  }
  const records=journal(dir,id,now)
  const media=mediaStore(file+'.media')
  const settings=mediaProfile(config.generation)
  const jobs=generation(settings,media)
  const changes=new EventEmitter()
  let stats
  const mark=(key,n)=>stats?.mark(key,n)
  if(config.care===true)try{stats=daily(dir,id,now)}catch{console.warn('[微光小屋] 用量统计不可用，聊天继续')}
  const {history}=index
  let ledger=index.initial
  const shared=id=>history.shared(id)||ledger.events.some(e=>e.attachment?.id===id||e.images?.some(x=>x.id===id))
  const life=lifeStore(file+'.life',now,(id,by)=>{
    if(by==='agent'&&!shared(id)&&!life.shared(id)&&!jobs.owns(id))fail(404,'图片尚未分享')
    return media.get(id)
  },seq=>seq>history.missing&&seq<=ledger.seq&&history.range(ledger,seq,seq)[0])
  let noticed=0
  function notice(){
    try{
      const l=life.read().lastUser
      if(l&&noticed!==l.rev){noticed=l.rev;return '生活册有更新，可用 together 查看。'}
    }catch{}
    return ''
  }
  const draft=()=>({...ledger,events:ledger.events.slice()})
  function commit(next,change){
    const previous=ledger.seq
    index.commit(next,change)
    if(stats&&next.seq>previous)for(const row of next.events.slice(previous-next.seq)){
      mark(row.kind==='user'?'incoming':'outgoing')
      if(row.proactive&&!row.index)mark('proactive')
    }
    ledger=next
    changes.emit('update')
    if(ledger.seq>previous&&ledger.events.at(-1)?.kind==='user')roomUpdates.emit('message')
  }
  function push(next,event){
    next.events.push({...event,seq:++next.seq,time:now()})
  }
  let draining=false,inflight=0,batchTimer
  const windowMs=config.batchWindowMs??0
  if(!Number.isInteger(windowMs)||windowMs<0||windowMs>30000)throw Error('连续来信窗口必须为 0–30000 毫秒')
  function target(readOnly=false){
    if(conflict&&!readOnly)throw conflict
    if(draining)fail(503,'通道正在切换')
    const current=store.read()
    if(current.id!==id||current.revision!==revision)fail(409,'绑定已变更，通道已锁定')
  }
  function agent(){
    const a=ctx.get('agents')?.get(id)
    if(!a||a.session?.header?.id!==id||a.session.header.parentSession||a.session.header.archived||
      typeof a.followup!=='function')fail(503,'指定主会话未加载或不可用')
    return a
  }
  const wake=config.scheduler===true?wakeScheduler({
    dir,config,target,agent,beforeDispatch,attempts,observe:mark,wasSent:index.proactive,ledger:()=>ledger,waiting:()=>!!ledger.pendingBatch||changes.listenerCount('update')>0,now,random
  }):null
  function quote(seq){
    if(seq===undefined)return
    const event=Number.isSafeInteger(seq)&&seq>history.missing&&seq<=ledger.seq&&history.range(ledger,seq,seq)[0]
    if(!event)fail(409,'引用的消息不存在或已过期')
    return {seq,kind:event.kind,text:event.text?.slice(0,240),action:event.action}
  }
  // Ephemeral and scoped to this binding. Do not advance chat cursors, notify or wake for motion.
  const roomQueue=[]
  const roomUpdates=new EventEmitter()
  function observeRoom(res,ms,ready){
    if(!ms||ready()||res.destroyed||roomUpdates.listenerCount('snapshot')>=8)return Promise.resolve()
    return new Promise(resolve=>{
      const done=()=>{clearTimeout(timer);roomUpdates.off('snapshot',check);roomUpdates.off('message',done);res.off('close',done);resolve()}
      const check=()=>{if(ready())done()}
      const timer=setTimeout(done,ms)
      roomUpdates.on('snapshot',check);roomUpdates.once('message',done);res.once('close',done)
    })
  }
  function feedback(row){
    const scene=roomStatus().scene
    const result=now()-row.at>=roomTTL&&['playing','offered'].includes(row.outcome)?'unconfirmed':row.outcome??'queued'
    return {action:row.action,space:row.space,result:result==='queued'&&now()-row.at>=roomTTL?'expired':result,
      observed:row.observed,pose:scene.space===row.space?scene.pose:undefined,
      otherPose:scene.space===row.space?scene.otherPose:undefined,
      remainingMs:['queued','offered','playing'].includes(result)?Math.max(0,roomTTL-(now()-row.at)):undefined}
  }
  async function confirmRoom(data,row,res,ms=18000){
    if(!row?.space||data.room!=='queued')return data
    await observeRoom(res,ms,()=>!!row.outcome&&!['offered','playing'].includes(row.outcome)||row.observed==='resting')
    const receipt=feedback(row)
    return {...data,room:receipt.result,receipt}
  }
  const roomTTL=90000
  function pruneRoom(){
    const ms=now()
    while(roomQueue.length&&(ms-roomQueue[0].at>=roomTTL||ms<roomQueue[0].at))roomQueue.shift()
    return ms
  }
  function animate(action,source,text,requestId,routine){
    if(!roomActions.includes(action)&&!routine)return 'skipped'
    const ms=pruneRoom()
    if(!legacyMoves.includes(action)&&!liveRoom(ms))return 'unavailable'
    if(outfits.includes(action)&&!latest?.state.wardrobe)return 'unavailable'
    if((chores.includes(action)||routine)&&!latest?.state.day)return 'unavailable'
    if(routine&&!routine.movement&&latest.state.day.routine==='paused')return 'paused'
    if((routine||chores.includes(action))&&(routine?.steps??[action]).some(a=>Object.hasOwn(needs,a)&&!latest?.state.positions?.[needs[a]]))return 'unavailable'
    const space=liveRoom(ms)?latest.state.space:undefined
    const key=digest(source)
    if(roomQueue.some(row=>row.key===key))return 'duplicate'
    if(roomQueue.length>=12)roomQueue.shift()
    const reply=action.startsWith('invite_')&&requestId&&ledger.events.some(e=>e.requestId===requestId&&invitations.get(e.action)===action)?requestId:undefined
    roomQueue.push({key,id:randomUUID(),at:ms,action,space,routine,reply,text:text?.slice(0,240)})
    return 'queued'
  }
  let latest,forget
  function liveRoom(ms){
    return latest?.life&&latest.state.mode==='open'&&ms>=latest.at&&ms-latest.at<8000
  }
  function roomEvents(extended=false,life=false,day=false){
    const ms=pruneRoom()
    return {actions:roomQueue.filter(row=>!row.outcome&&(!row.space||day&&row.space===latest?.state.space)&&(day||!row.routine&&!chores.includes(row.action))&&(life||(extended?legacyMoves:basicMoves).includes(row.action)))
      .map(({id,at,action,text,reply,routine,space})=>({id,action,text,reply,routine,zone:space?zones.indexOf(space):undefined,remaining:roomTTL-(ms-at)}))}
  }
  function roomUpdate({scene,receipts=[],life}){
    const state=readScene(scene)
    if(!Array.isArray(receipts)||receipts.length>12||!receipts.every(r=>r&&typeof r.id==='string'&&
      /^[a-f0-9-]{36}$/.test(r.id)&&outcomes.includes(r.result)))fail(400,'动作回执无效')
    const ms=pruneRoom()
    // A final outcome is immutable, even if a response was lost and a phone retries.
    for(const {id,result} of receipts){
      const row=roomQueue.find(r=>r.id===id)
      if(!row||row.outcome&&!['playing','offered'].includes(row.outcome)||row.outcome===result)continue
      if(['offered','declined','expired'].includes(result)&&(!row.action.startsWith('invite_')||row.outcome==='playing'))continue
      if(result==='scheduled'&&!row.routine)continue
      row.outcome=result;row.changed=ms
      row.reply=undefined;row.text=undefined // Once acknowledged, only the enum and timing are needed.
    }
    for(const row of roomQueue){
      if(outfits.includes(row.action)&&!state.wardrobe&&!row.outcome){row.outcome='interrupted';row.changed=ms}
      if(row.space&&row.space!==state.space&&(!row.outcome||['playing','offered'].includes(row.outcome))){
        row.outcome='interrupted';row.changed=ms
      }
      if(row.outcome==='playing'&&row.space===state.space&&state.pose==='resting'&&['nap','invite_sleep'].includes(row.action))row.observed='resting'
    }
    latest={state,at:ms,life:life===1}
    roomUpdates.emit('snapshot')
    clearTimeout(forget)
    forget=setTimeout(()=>{latest=null},8500).unref()
    return {...roomEvents(true,life===1&&state.mode==='open',!!state.day&&life===1),v:1,life:1}
  }
  function roomStatus(){
    const ms=pruneRoom()
    const scene=latest&&ms>=latest.at&&ms-latest.at<8000
      ?{...latest.state,...(liveRoom(ms)?{life:true}:{}),ageMs:ms-latest.at}:{mode:'unknown'}
    const recent=roomQueue.slice(-4).reverse().map(row=>({
      action:row.action,space:row.space,observed:row.observed,result:['playing','offered'].includes(row.outcome)&&scene.mode==='unknown'?'unconfirmed':row.outcome||'queued',ageMs:ms-(row.changed??row.at)
    }))
    return {scene,recent}
  }
  let receiver=null
  const prefix=()=> '【微光小屋 · 手机私聊】'+promptTime(now())+'。chat_send / interaction_perform；继续聊可带 waitMs=180000，收尾省略。'
  function scheduleBatch(retry=false){
    clearTimeout(batchTimer)
    if(!ledger.pendingBatch||draining||conflict||!server.listening)return
    const delay=retry?3000:Math.min(30000,Math.max(0,ledger.pendingBatch.due-now()))
    batchTimer=setTimeout(()=>{
      try{flushBatch()}catch{
        // Only pending (not yet handed to DSH) messages can be retried.
        if(ledger.pendingBatch)scheduleBatch(true)
        else console.warn('[微光小屋] 合并投递未确认，已停止自动重试')
      }
    },delay)
    batchTimer.unref()
  }
  function transition(next,records,edit){
    const updates=records.map((before,i)=>({before,after:edit(before,i)}))
    commit(next,{key:digest(records.at(-1).requestId),updates})
    return updates.map(u=>u.after)
  }
  function flushBatch(){
    const batch=ledger.pendingBatch
    if(!batch)return
    target()
    const a=agent()
    beforeDispatch()
    const messages=[],records=[]
    for(const seq of batch.seqs){
      const e=history.range(ledger,seq,seq)[0]
      const r=e?.kind==='user'&&index.request(digest(e.requestId))
      if(!r||r.status!=='queued'||!r.buffered)fail(409,'待投递的消息记录不完整')
      records.push(r)
      messages.push({seq,time:e.time,text:e.text,quoted:e.quoted,action:e.action,attachment:e.attachment,images:e.images})
    }
    const last=messages.at(-1)
    if(batch.play)last.play=batch.play
    for(const m of messages)if(invitations.has(m.action))m.invite=invitations.get(m.action)
    const ticket=randomBytes(24).toString('hex')
    const reminder=(wake?.reminder()||'')+notice()
    const prompt=prefix()+reminder+(messages.length>1?'连续来信合并回应，引用用原 seq。':'')+
      '回执编号 '+ticket+'\n'+JSON.stringify(messages.length===1?last:{messages})
    const next=draft()
    delete next.pendingBatch
    // Claim the whole batch exactly once. A cancelled or expired wait falls
    // back to the original followup path, including after a server restart.
    const recipient=receiver?.canReceive(batch.seqs[0])?receiver:null
    const reserved=transition(next,records,({buffered,...r},i)=>({...r,status:recipient?'queued':'uncertain',at:now(),
      ...(i===records.length-1?{ticket:digest(ticket),group:records.map(x=>digest(x.requestId))}:{})}))
    clearTimeout(batchTimer)
    mark('batch');mark('merged',messages.length-1)
    if(recipient){
      mark('inline')
      recipient.finish({arrived:true,delivery:'inline',currentTime:promptTime(now()),...(reminder?{reminder}:{}),ticket,messages,cursor:ledger.seq})
      return
    }
    try{
      mark('followup');mark('chars',prompt.length)
      a.followup({id:randomUUID(),role:'user',content:[{type:'text',text:prompt}],source:{kind:'user'}})
    }catch{fail(502,'投递未确认，禁止自动重发')}
    transition(draft(),reserved,r=>({...r,status:'queued'}))
  }
  function submit({requestId,text,action,replyTo,mediaId,imageIds}){
    let images
    if(imageIds!==undefined){
      if(mediaId!==undefined||!Array.isArray(imageIds)||imageIds.length<2||imageIds.length>9)fail(400,'请选择 2–9 张图片')
      images=imageIds.map(id=>media.get(id))
      if(images.some(m=>!m.mime.startsWith('image/')))fail(400,'多选仅限图片')
      mediaId=imageIds[0]
    }
    const attachment=mediaId===undefined?undefined:media.get(mediaId)
    if(action!==undefined&&!actions.includes(action)&&!invitations.has(action)&&!parseBoard(action))fail(400,'未知动作')
    if((!checkText(text)&&(!action&&!attachment||text!==undefined))||typeof requestId!=='string'||!/^[-a-zA-Z0-9]{12,80}$/.test(requestId))fail(400,'消息或请求编号无效')
    const hash=digest(replyTo!==undefined||attachment?JSON.stringify({text,action,replyTo,mediaId,imageIds}):action?JSON.stringify([text,action]):text)
    const key=digest(requestId),prior=index.request(key)
    if(index.retired(key))fail(409,'该消息编号已归档，禁止重复投递')
    if(prior){
      if(prior.hash!==hash)fail(409,'请求编号已用于其他内容')
      return {requestId,status:prior.status,duplicate:true}
    }
    const pending=ledger.pendingBatch
    if(pending&&(now()>=pending.due||pending.length+(text?.length??0)>8000||!windowMs))flushBatch()
    const turn=incoming(ledger.events,ledger.seq+1,action)
    action=turn.action
    const quoted=quote(replyTo)
    beforeDispatch()
    const a=agent()
    const ticket=randomBytes(24).toString('hex')
    const next=draft()
    next.lastIncoming=key
    const request={requestId,hash,ticket:digest(ticket),status:'uncertain',at:now()}
    if(receiver||windowMs&&(ledger.pendingBatch||(!action&&!attachment))){
      const prior=ledger.pendingBatch
      const start=prior?.start??request.at
      push(next,{kind:'user',requestId,text,action,quoted,attachment,images})
      const seqs=[...(prior?.seqs??[]),next.seq]
      const length=(prior?.length??0)+(text?.length??0)
      // Flush before the wait ends even when the normal merge window would extend past it.
      const latest=receiver?Math.max(request.at,receiver.deadline-350):Infinity
      const due=action||attachment||seqs.length>=12||length>=8000?request.at:Math.min(prior?.due??start+windowMs,latest)
      next.pendingBatch={seqs,start,due,length,play:turn.play}
      commit(next,{key,reserve:true,request:{...request,status:'queued',buffered:true}})
      scheduleBatch()
      if(action||attachment||seqs.length>=12||due<=now())flushBatch()
      return {requestId,status:'queued'}
    }
    // Reserve before crossing the host boundary. Never replay an ambiguous delivery.
    commit(next,{key,request})
    const prompt=prefix()+(wake?.reminder()||'')+notice()+'回执编号 '+ticket+'\n'+JSON.stringify({seq:ledger.seq+1,action,text,quoted,attachment,images,play:turn.play,invite:invitations.get(action)})
    try{
      mark('followup');mark('chars',prompt.length)
      a.followup({id:randomUUID(),role:'user',content:[{type:'text',text:prompt}],source:{kind:'user'}})
    }catch{fail(502,'投递未确认，禁止自动重发')}
    const accepted=draft()
    push(accepted,{kind:'user',requestId,text,action,quoted,attachment,images})
    commit(accepted,{key,request:{...request,status:'queued'}})
    return {requestId,status:'queued'}
  }
  function reply({ticket,text,action,additional,replyTo,op,messageId,mediaId,completed,move,part=1,roomAction}){
    if(!Number.isInteger(part)||part<1||part>6||part>1&&!['chat_send','interaction_perform'].includes(op))fail(400,'发送序号无效')
    if(completed!==undefined&&(!wake||op!=='chat_initiate'))fail(400,'仅主动发送可同时完成待聊事项')
    if(mediaId!==undefined&&!shared(mediaId)&&!life.shared(mediaId)&&!jobs.owns(mediaId)&&!media.stickers().items.some(e=>e.id===mediaId))fail(404,'附件尚未分享')
    const attachment=mediaId===undefined?undefined:media.get(mediaId)
    if(additional!==undefined&&(!Array.isArray(additional)||additional.length>5||!additional.every(checkText)||
       !checkText(text)||additional.join('').length+text.length>8000))fail(400,'最多连续发送六条，合计不超过 8000 字')
    if(text!==undefined&&!checkText(text))fail(400,'正文无效')
    if(op==='chat_initiate'){
      if(action==='掷骰子')action='邀请掷骰子'
      if(typeof action==='string'&&action.startsWith('猜拳·'))action='邀请猜拳'
    }
    const board=games.includes(action)
    if((board||move!==undefined)&&op!=='interaction_perform')fail(400,'请使用互动工具落子')
    const supported=actions.includes(action)||board
    if(!supported&&!text&&!attachment)fail(400,'缺少文字或有效动作')
    const responseHash=digest(board?JSON.stringify([action,move,text,replyTo,additional,mediaId]):attachment?JSON.stringify({mediaId,text,action,additional,replyTo}):JSON.stringify(additional!==undefined||replyTo!==undefined?[text,action,additional,replyTo]:[text,action]))
    function deliver(next,change,requestId,proactive=false){
      const parts=[text,...(additional||[])]
      const quoted=quote(replyTo)
      parts.forEach((part,index)=>push(next,{kind:'agent',requestId,text:part,
        ...(proactive?{proactive:true}:{}),...(parts.length>1?{index,count:parts.length}:{}),
        ...(index===0?{quoted,attachment,action:supported?action:undefined}:{})}))
      commit(next,change)
      const result={status:proactive?'sent':'replied',count:parts.length,actionSkipped:!!action&&!supported}
      // Only a fresh, visible room can mirror a structured gesture. Never infer actions from prose.
      const gesture=roomAction??(liveRoom(now())?new Map([['抱抱','hug'],['摸头','invite_pat'],['求抱抱','invite_hug']]).get(action):undefined)
      if(gesture!==undefined){
        // A committed message remains successful even if preparing its motion fails.
        try{result.room=animate(gesture,'message:'+requestId+':'+part,text,requestId)}
        catch{result.room='skipped'}
      }
      return result
    }
    if(op==='chat_initiate'){
      if(config.allowProactive!==true)fail(403,'未启用主动发送')
      if(typeof messageId!=='string'||!/^[-a-zA-Z0-9]{12,80}$/.test(messageId))fail(400,'需要唯一消息编号')
      const key=digest(messageId)
      if(index.retired(key))fail(409,'该主动发送编号已归档')
      const old=index.proactive(key)
      if(old){
        if(old.hash!==responseHash)fail(409,'编号已用于其他内容')
        return {status:'sent',duplicate:true}
      }
      if(now()-(ledger.lastInitiated||0)<60000)fail(429,'主动发送需间隔一分钟')
      const next=draft()
      next.lastInitiated=now()
      beforeDispatch()
      const publish=()=>deliver(next,{key,proactive:responseHash},'agent:'+(wake?randomUUID():messageId),true)
      return wake?wake.send(key,publish,completed):publish()
    }
    if(typeof ticket!=='string'||!/^[a-f0-9]{48}$/.test(ticket))fail(400,'无效回执')
    const hash=digest(ticket)
    const record=index.ticket(hash)
    if(!record)fail(403,'回执不属于此会话')
    if(part>1){
      const parts=record.parts||[]
      if(parts[part-2]){
        if(parts[part-2]!==responseHash)fail(409,'该段已经发送')
        return {status:'replied',duplicate:true}
      }
      const key=digest(record.requestId)
      if(record.status!=='replied'||!record.firstReplyAt||part!==parts.length+2||
         ledger.lastIncoming!==key||now()-record.firstReplyAt>MAX_CHAT_WAIT_MS)
        fail(409,'只能顺序续发最近来信，收到新消息请使用新回执')
      const count=record.sentCount+1+(additional?.length||0)
      if(count>6||board)fail(409,'同一来信最多六条，棋局不可重复落子')
      beforeDispatch()
      if(supported)action=response(ledger.events,record.requestId,action,move)
      const request={...record,parts:[...parts,responseHash],sentCount:count}
      return deliver(draft(),{key,request},record.requestId)
    }
    if(record.status==='replied'){
      if(record.responseHash!==responseHash)fail(409,'此回执已使用')
      return {status:'replied',duplicate:true}
    }
    if(now()-record.at>86400000||record.status!=='queued')fail(409,'回执未确认或已失效')
    beforeDispatch()
    if(supported)action=response(ledger.events,record.requestId,action,move)
    const request={...record,status:'replied',responseHash,firstReplyAt:now(),sentCount:1+(additional?.length||0)}
    const updates=record.group?.map(key=>{
      const before=index.request(key)
      if(!before||before.status!=='queued')fail(409,'连续来信回执已变化')
      return {before,after:before.requestId===record.requestId?request:{...before,status:'replied',responseHash}}
    })
    return deliver(draft(),{key:digest(record.requestId),request,updates},record.requestId)
  }
  // Session-local receipts prevent an old turn from acknowledging newer messages.
  const readPages=new Map()
  async function query(data,res){
    const {ticket,op,limit=10,after,timeoutMs=DEFAULT_CHAT_WAIT_MS}=data
    const authorize=()=>{
      target()
      agent()
      if(typeof ticket!=='string'||!/^[a-f0-9]{48}$/.test(ticket))fail(403,'无效回执')
      const hash=digest(ticket)
      const record=index.ticket(hash)
      if(record&&record.status!=='uncertain'&&now()-record.at<=86400000)return
      if(!wake)fail(403,'回执无效或过期')
      wake.authorize(hash,op,data.kind)
    }
    authorize()
    if(!Number.isInteger(limit)||limit<1||limit>30)fail(400,'条数无效')
    const cursor=()=>ledger.seq
    if(['record_search','record_read','record_write','record_archive','character_read','character_evolve'].includes(op)){
      if(config.journal!==true)fail(403,'未启用独立资料库')
      if(op==='record_write'||op==='record_archive'||op==='character_evolve')beforeDispatch()
      return records(data)
    }
    if(op==='thought'){
      if(!wake)fail(403,'未启用定时唤醒')
      if(data.action!=='list')beforeDispatch()
      const result=wake.thought(data)
      if(data.action==='keep')mark('thought')
      return result
    }
    if(op==='wake_interest'){
      beforeDispatch()
      if(!wake)fail(403,'未启用定时唤醒')
      return wake.interest(data.minutes??120)
    }
    if(op==='wake_rest'){
      beforeDispatch()
      if(!wake)fail(403,'未启用定时唤醒')
      const key=digest(ticket)
      return wake.rest(data.minutes,key,index.ticket(key))
    }
    if(op==='together'){
      if(data.verb!=='list')beforeDispatch()
      return life.apply(data,'agent')
    }
    if(op==='room_status'){
      const wait=data.waitReturnMs??0
      if(!Number.isInteger(wait)||wait<0||wait>MAX_CHAT_WAIT_MS)fail(400,'等待进屋限 0 至 600000 毫秒')
      const start=now()
      const previous=ledger.lastIncoming
      if(wait)await observeRoom(res,wait,()=>liveRoom(now()))
      const status=roomStatus()
      if(wait)status.wait={limitMs:wait,elapsedMs:Math.max(0,now()-start),opened:status.scene.mode==='open',newMessage:previous!==ledger.lastIncoming}
      return status
    }
    if(op==='room_act'||op==='room_routine'||op==='room_decorate'){
      if(op==='room_act'&&!roomActions.includes(data.action))fail(400,'不支持的小屋动作')
      const record=index.ticket(digest(ticket))
      if(record&&(digest(record.requestId)!==ledger.lastIncoming||!['queued','replied'].includes(record.status)||
          now()-record.at>MAX_CHAT_WAIT_MS))fail(409,'仅当前来信可控制小屋')
      beforeDispatch()
      if(op==='room_decorate'){
        const {item,x,z,angle,revision}=data
        if(!liveRoom(now())||!latest.state.decorate||!latest.state.lastEdit||latest.state.lastEdit.revision!==revision)fail(409,'布置未授权或布局有变化，请重读 room_status')
        const i=objectNames.indexOf(item==='冰箱'?'衣柜':item==='烤箱'?'床头柜':item)
        if(i<0||i===7||i===8||!Object.hasOwn(latest.state.positions,item)||![x,z].every(v=>Number.isFinite(v)&&Math.abs(v)<=6)||![0,90,180,270].includes(angle))fail(400,'家具或坐标无效')
        const movement={i,x,z,angle,revision}
        const result=animate('decorate',ticket+JSON.stringify(movement),null,null,{movement})
        return {result,check:'排队后请以 room_status 的 recent 与最新位置为准'}
      }
      if(op==='room_routine'){
        const {steps,minutes=3}=data
        if(!Array.isArray(steps)||!steps.length||steps.length>4||!steps.every(key=>roomActivities.includes(key))||
          !Number.isInteger(minutes)||minutes<1||minutes>15)fail(400,'选择 1 至 4 个日常动作，每项 1 至 15 分钟')
        const room=animate('routine','routine:'+ticket+':'+JSON.stringify([steps,minutes]),undefined,undefined,{steps,minutes})
        return confirmRoom({room},roomQueue.at(-1),res,5000)
      }
      const receiptMs=data.receiptMs??(data.action.startsWith('invite_')?45000:18000)
      if(!Number.isInteger(receiptMs)||receiptMs<0||receiptMs>60000)fail(400,'等待动作限 0 至 60000 毫秒')
      const room=animate(data.action,'silent:'+ticket+':'+data.action,undefined,record?.requestId)
      return confirmRoom({room},roomQueue.at(-1),res,receiptMs)
    }
    if(op==='presence_status')return {loaded:true,cursor:cursor(),waiting:changes.listenerCount('update')>0,wake:server.wake?.status()}
    if(op==='voice_create'||op==='image_create')beforeDispatch()
    if(['voice_create','image_create','image_references','generation_status'].includes(op))return jobs.run(data,authorize)
    if(op==='favorite'){
      if(data.action!=='list')beforeDispatch()
      return favorites(file+'.favorites',ledger,history,'agent',data,now)
    }
    if(op==='sticker_list')return matchStickers(media.stickers(null,true).items,data,ledger.events,history.lastSent)
    if(op==='sticker_collect'){
      const id=data.mediaId
      if(typeof id!=='string'||!/^[a-f0-9]{64}$/.test(id))fail(404,'图片编号无效')
      const old=media.stickers(null,true).items.find(e=>e.id===id)
      if(!old&&!shared(id)&&!life.shared(id))fail(404,'只能收藏已分享的图片')
      const {usage=''}=data
      if(typeof usage!=='string'||usage.length>160||/[\x00-\x1f]|[a-f0-9]{48}/i.test(usage))fail(400,'心得限 160 字，请勿写入回执')
      const lines=old?.hints?.split('\n')||[]
      if(usage.trim()&&!lines.includes(usage.trim()))lines.push(usage.trim())
      const hints=lines.join('\n')
      const tags=tagsOf([...new Set([...(old?.tags||[]),...tagsOf(data.tags)])])
      if(old&&tags.length===old.tags.length&&hints===(old.hints||''))return {unchanged:true}
      beforeDispatch()
      return media.stickers({id,label:old?.label??data.label,tags,hints},true)
    }
    if(op==='media_view'){
      if(!shared(data.mediaId)&&!life.shared(data.mediaId)&&!jobs.owns(data.mediaId)&&!media.stickers().items.some(e=>e.id===data.mediaId))fail(404,'附件不可用')
      return {content:media.preview(data.mediaId)}
    }
    if(op==='chat_history')return history.before(ledger,data.before===undefined?ledger.seq+1:data.before,limit,data.kind)
    if(op==='chat_detail'){
      const seq=data.seq
      if(!Number.isSafeInteger(seq)||seq<1)fail(400,'消息编号无效')
      if(seq<=history.missing||seq>ledger.seq)fail(404,'找不到这条消息')
      return {event:history.range(ledger,seq,seq)[0]}
    }
    if(op==='chat_unread'){
      const last=Math.max(history.missing,ledger.agentRead??0)
      const end=Math.min(last+500,ledger.seq)
      const events=history.range(ledger,last+1,end).filter(e=>e.kind==='user').slice(0,limit)
      const throughSeq=events.length===limit?events.at(-1).seq:end
      const key=digest(ticket)
      if(throughSeq>last){
        readPages.delete(key)
        readPages.set(key,throughSeq)
        if(readPages.size>128)readPages.delete(readPages.keys().next().value)
      }
      return {events,throughSeq:throughSeq>last?throughSeq:null,more:throughSeq<ledger.seq,earlierUnavailable:history.missing}
    }
    if(op==='chat_mark_read'){
      beforeDispatch()
      const {throughSeq}=data,key=digest(ticket)
      if(!Number.isSafeInteger(throughSeq)||throughSeq<1||throughSeq>ledger.seq)fail(400,'已读位置无效')
      if(throughSeq>(ledger.agentRead??0)){
        if(readPages.get(key)!==throughSeq)fail(409,'请先用当前回执查询未读来信')
        index.markRead(throughSeq)
        readPages.delete(key)
      }
      return {throughSeq:ledger.agentRead}
    }
    if(op==='interaction_status'){
      const rows=history.range(ledger,ledger.seq-499,ledger.seq).filter(e=>e.action)
      return {events:rows.slice(-limit),cursor:cursor()}
    }
    if(op!=='chat_wait'||!Number.isSafeInteger(after)||after<0||after>cursor()||
      !Number.isInteger(timeoutMs)||timeoutMs<0||timeoutMs>MAX_CHAT_WAIT_MS)fail(400,'等待参数无效')
    if(after<Math.max(history.missing,cursor()-500))fail(410,'请重新读取历史')
    const arrived=()=>history.range(ledger,after+1,cursor()).some(e=>e.kind==='user')
    const record=index.ticket(digest(ticket))
    const direct=data.inline===true&&record&&digest(record.requestId)===ledger.lastIncoming
    if(!arrived()&&timeoutMs){
      if(changes.listenerCount('update'))fail(409,'已有等待请求')
      const started=now()
      mark('wait')
      const result=await new Promise(resolve=>{
        let done=false
        function finish(value,cause){
          if(done)return
          done=true
          mark('waitMs',Math.max(0,now()-started))
          if(cause)mark(cause)
          clearTimeout(timer);changes.off('update',check);res.off('close',close)
          if(receiver?.finish===finish)receiver=null
          resolve(value)
        }
        function close(){finish(null,'cancel')}
        function check(){if(receiver?.finish!==finish&&arrived())finish()}
        const timer=setTimeout(()=>finish(null,'timeout'),timeoutMs)
        if(direct){
          const deadline=now()+timeoutMs
          receiver={deadline,finish,canReceive:first=>!res.destroyed&&first>after&&now()<deadline}
        }
        changes.on('update',check)
        res.once('close',close)
        if(res.destroyed)close()
      })
      if(result)return result
      authorize()
    }
    // Incoming events already have a queued turn or a durable batch pending.
    return {arrived:arrived(),cursor:cursor(),delivery:'followup'}
  }
  // Only publish coarse activity. Never expose tools, prompts, tickets or wake plans.
  function presence(){
    if(conflict)return 'paused'
    try{
      const a=agent()
      const active=jobs.activeKinds()
      if(active.length>1)return 'creating'
      if(active.length)return active[0]
      if(changes.listenerCount('update'))return 'waiting'
      if(ledger.pendingBatch||a.inbox?.hasPending)return 'queued'
      if(a.status==='running'||a.status==='idle'&&!idle(a))return 'busy'
      if(!idle(a))return 'available'
      const reason=wake?.status().reason
      if(reason==='sleep'||reason==='quiet')return reason
      return 'idle'
    }catch{return 'offline'}
  }
  function events(url){
    if(url.searchParams.get('latest')==='1')return {events:ledger.events.slice(-50),cursor:ledger.seq,more:false}
    const cursor=Number(url.searchParams.get('after')||0)
    if(!Number.isSafeInteger(cursor)||cursor<0||cursor>ledger.seq)fail(400,'游标无效')
    if(cursor<history.missing)fail(410,'游标已过期，请重新同步')
    const page=history.range(ledger,cursor+1,Math.min(ledger.seq,cursor+50))
    return {events:page,cursor:page.at(-1)?.seq??cursor,more:ledger.seq>(page.at(-1)?.seq??cursor)}
  }
  const server=http.createServer(async(req,res)=>{
    inflight++
    res.once('close',()=>{inflight--})
    function send(status,data){
      res.writeHead(status,{'Content-Type':'application/json;charset=utf-8','Cache-Control':'no-store'})
      res.end(JSON.stringify(data))
    }
    try{
      const url=new URL(req.url,'http://localhost')
      const tool=['/v1/reply','/v1/query'].includes(url.pathname)
      if(tool&&req.socket.encrypted)fail(403,'此接口仅限本机')
      if(req.headers.origin||req.headers.authorization!=='Bearer '+(tool?toolKey:phoneKey))fail(401,'未授权')
      if(req.headers['x-wn-protocol']!==undefined&&req.headers['x-wn-protocol']!=='2')
        fail(426,'通道版本不兼容，请同步更新手机和电脑插件')
      if(req.headers['x-channel-instance']!==undefined&&req.headers['x-channel-instance']!==index.instance)
        fail(409,'通道已更换，请重新连接')
      target(req.method==='GET')
      if(req.method==='POST'&&url.pathname==='/v1/media')return send(200,await media.upload(req,target))
      if(req.method==='GET'&&url.pathname.startsWith('/v1/media/'))return media.download(req,res,url.pathname.slice(10))
      if(req.method==='GET'&&url.pathname==='/v1/room')return send(200,roomEvents(Number(req.headers['x-wn-build'])>=25))
      if(req.method==='GET'&&url.pathname==='/v1/stickers')return send(200,media.stickers())
      if(req.method==='GET'&&url.pathname==='/v1/history'){
        const before=Number(url.searchParams.get('before')??ledger.seq+1)
        const limit=Number(url.searchParams.get('limit')??50)
        return send(200,history.before(ledger,before,limit))
      }
      if(req.method==='GET'&&url.pathname==='/v1/events'){
        const page=events(url)
        if(Number(req.headers['x-wn-build'])>=32){
          page.buffered=ledger.pendingBatch?.seqs??[]
          try{page.lifeRev=life.read().rev}catch{}
        }
        return send(200,{...page,presence:presence()})
      }
      if(req.method==='GET'&&url.pathname==='/v1/wake')return send(200,server.wake?.status()??{reason:'disabled'})
      // A paired phone can resume offline history before the agent is loaded.
      if(req.method==='GET'&&url.pathname==='/v1/link')return send(200,{ready:true,instance:index.instance,protocol:2,minBuild:20,build:32})
      if(req.method==='GET'&&url.pathname==='/v1/ready'){beforeDispatch();agent();return send(200,{ready:true,instance:index.instance})}
      if(req.method!=='POST'||(!tool&&!['/v1/life','/v1/gallery','/v1/room','/v1/messages','/v1/stickers','/v1/receipt','/v1/favorites'].includes(url.pathname)))fail(404,'路径错误')
      if(req.headers['content-type']?.split(';')[0]!=='application/json')fail(415,'需要 JSON')
      req.setEncoding('utf8')
      let body=''
      for await(const part of req){body+=part;if(body.length>65536)fail(413,'内容过长')}
      let data
      try{data=JSON.parse(body)}catch{fail(400,'无效 JSON')}
      if(!data||typeof data!=='object'||Array.isArray(data))fail(400,'格式错误')
      if(url.pathname==='/v1/receipt'){
        target(true)
        const {requestId}=data
        if(typeof requestId!=='string'||!/^[-a-zA-Z0-9]{12,80}$/.test(requestId))fail(400,'消息编号无效')
        const key=digest(requestId)
        const status=index.retired(key)?'archived':index.request(key)?.status??'unknown'
        return send(200,{requestId,status})
      }
      target()
      if(url.pathname==='/v1/life')return send(200,life.apply(data,'user'))
      if(url.pathname==='/v1/gallery'&&!Array.isArray(data.imageIds))fail(400,'缺少图片列表')
      if(url.pathname==='/v1/room')return send(200,roomUpdate(data))
      if(url.pathname==='/v1/stickers')return send(200,media.stickers(data))
      if(url.pathname==='/v1/favorites')return send(200,favorites(file+'.favorites',ledger,history,'user',data,now))
      if(url.pathname==='/v1/query')return send(200,await query(data,res))
      if(tool)agent()
      if(!tool)return send(200,submit(data))
      const ms=data.waitMs??0
      if(!Number.isInteger(ms)||ms<0||ms>MAX_CHAT_WAIT_MS||
        ms&&!['chat_send','interaction_perform'].includes(data.op))fail(400,'等待参数无效')
      const result=reply(data)
      const motion=result.room==='queued'?roomQueue.at(-1):null
      if(ms&&!result.duplicate){
        if(digest(index.ticket(digest(data.ticket)).requestId)!==ledger.lastIncoming)
          return send(200,{...result,delivery:'followup'})
        // Sending has committed. A wait error must never imply a failed send.
        try{
          const arrival=await query({ticket:data.ticket,op:'chat_wait',inline:true,after:ledger.seq,timeoutMs:ms},res)
          return send(200,await confirmRoom({...result,...arrival},motion,res,0))
        }catch{mark('waitFailed');return send(200,{...result,waitFailed:true})}
      }
      send(200,await confirmRoom(result,motion,res))
    }catch(err){send(err.status||500,{error:err.status?err.message:'本机通道不可用'})}
  })
  if(stats){
    const unsubscribe=ctx.on?.('session/event',stats.onEvent,{global:true})
    server.activity=()=>({...stats.report(),waiting:!!receiver,remainingMs:receiver?Math.max(0,receiver.deadline-now()):0})
    server.once('close',()=>{if(typeof unsubscribe==='function')unsubscribe();stats.close()})
  }
  server.conflict=()=>conflict?.code
  server.inspectGeneration=async()=>{
    target()
    const result=await inspectGeneration(settings)
    target()
    return result
  }
  server.retire=()=>{
    target(true)
    if(ledger.pendingBatch||!server.listening||!idle(agent())||jobs.busy()||inflight||changes.listenerCount('update'))
      fail(409,'会话、请求或生成任务尚未空闲')
    draining=true
    return new Promise((resolve,reject)=>server.close(err=>err?reject(err):resolve()))
  }
  server.on('error',()=>console.warn('[微光小屋] 本机测试端口不可用'))
  if(wake){
    let fault=false
    const check=()=>{
      if(!server.listening||conflict)return
      try{wake.tick();fault=false}
      catch{
        if(conflict)return
        if(!fault)console.warn('[微光小屋] 定时唤醒暂停，请检查绑定和存档')
        fault=true
      }
    }
    server.wake={
      tick:check,
      status:()=>{
        if(!server.listening)return {reason:'offline'}
        if(conflict)return {reason:conflict.code==='WN_LEGACY'?'legacy':'unchecked'}
        const status=wake.status()
        return fault&&status.reason!=='unbound'?{reason:'error'}:status
      },
      thoughts:()=>wake.thought({action:'list'}),
      rest:minutes=>{if(!server.listening)fail(503,'通道未运行');return wake.rest(minutes)}
    }
    server.once('listening',()=>{
      check()
      const timer=setInterval(check,15000)
      timer.unref()
      server.once('close',()=>clearInterval(timer))
    })
  }
  server.once('close',()=>{clearTimeout(forget);latest=null;roomQueue.length=0})
  server.once('listening',()=>scheduleBatch())
  server.listen(port,'127.0.0.1')
  server.once('close',()=>{draining=true;clearTimeout(batchTimer);jobs.close()})
  return server
}
export function optionalTransport(ctx,store,dir,now=Date.now,{lockRoot,legacyCheck,random,batchWindowMs}={}){
  const file=path.join(dir,'transport.json')
  if(!fs.existsSync(file))return
  const config={batchWindowMs,...JSON.parse(fs.readFileSync(file,'utf8'))}
  if(config.enabled===true){
    const unregister=ctx.get('tools').guard(guardFor(store,config.id,config.revision))
    let active=true
    const release=()=>{if(active){active=false;unregister()}}
    try{
      const server=startTransport({ctx,store,dir,config,now,lockRoot,legacyCheck,random})
      if(config.care===true)try{attachCare(server,dir,config)}catch{console.warn('[微光小屋] 自动备份未启动，请检查本地目录')}
      try{
        if(config.managedNetwork===true)manageLinks(server,dir,config)
        else attachDesktopNetwork(server,dir,config)
      }catch{server.desktopNetwork={state:'failed'};console.warn('[微光小屋] 手机网卡配置无效')}
      server.once('close',release)
      server.once('error',()=>{if(!server.listening)release()})
      return server
    }catch(error){release();throw error}
  }
}
