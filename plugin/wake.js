import {createHash,randomBytes,randomUUID} from 'node:crypto'
import fs from 'node:fs'
import path from 'node:path'
import {profiles} from './settings.js'
import {activeThoughts,checkThoughts,thoughtRequest} from './thoughts.js'

const minute=60000
export function promptTime(ms){
  const d=new Date(ms)
  const pad=n=>String(n).padStart(2,'0')
  const date=[d.getFullYear(),pad(d.getMonth()+1),pad(d.getDate())].join('-')
  const clock=[d.getHours(),d.getMinutes(),d.getSeconds()].map(pad).join(':')
  return '【当前时间】'+date+' 星期'+'日一二三四五六'[d.getDay()]+' '+clock
}
const digest=value=>createHash('sha256').update(value).digest('hex')
const fail=(status,message)=>{throw Object.assign(Error(message),{status})}
const validTime=t=>Number.isSafeInteger(t)&&t>=0
const stamp=ms=>{
  const d=new Date(ms)
  return d.getFullYear()*10000+(d.getMonth()+1)*100+d.getDate()
}
const localTime=ms=>{
  const d=new Date(ms)
  return [d.getHours(),d.getMinutes()].map(n=>String(n).padStart(2,'0')).join(':')
}
export function quietNow(p,ms){
  if(!p.quiet)return false
  const t=localTime(ms)
  return p.start<p.end?t>=p.start&&t<p.end:t>=p.start||t<p.end
}
export function idle(a){
  return a.status==='idle'&&(!a.phase||a.phase.kind==='idle')&&!a.inbox?.hasPending
}
function policy(p){
  if(!Number.isInteger(p.minutes)||p.minutes<1||p.minutes>10080||
     !Number.isInteger(p.limit)||p.limit<1||p.limit>1440||typeof p.quiet!=='boolean'||
     ![p.start,p.end].every(t=>typeof t==='string'&&/^([01]\d|2[0-3]):[0-5]\d$/.test(t))||
     (p.quiet&&p.start===p.end))fail(409,'唤醒配置异常')
  return p
}

export function rhythmOdds(events,ms,interestUntil=0){
  const hour=new Date(ms).getHours()
  let probability=interestUntil>ms?0.49:0.35
  let replies=0,recent=false,idleUntil=0
  for(const e of events){
    const age=ms-e.time
    if(e.kind==='user')idleUntil=Math.max(idleUntil,e.time+30*minute)
    if(e.kind==='agent'&&age<60*minute){
      replies++
      if(age<30*minute)recent=true
    }
  }
  if(recent)probability*=0.5
  if(hour>=23||hour<8)probability*=0.3
  if(replies>=5)probability*=0.3
  return {idleUntil,probability}
}

export function wakeScheduler({dir,config,target,agent,ledger,waiting,beforeDispatch,attempts,wasSent,observe=()=>{},now=Date.now,random=Math.random}){
  const {id,revision}=config
  const file=path.join(dir,'wake-'+digest(id)+'.json')
  const profile=profiles(dir)
  function read(){
    let s
    try{s=JSON.parse(fs.readFileSync(file,'utf8'))}
    catch(e){if(e.code==='ENOENT')return null;throw e}
    return validateWake(s)
  }
  attempts.check(read())
  function save(s){
    if(s.thoughts)s.thoughts=activeThoughts(s,now())
    const entry=s.history?.find(e=>e.at===s.last&&e.decision==='selected')
    if(entry&&['sent','skipped','rest','uncertain','queued'].includes(s.outcome)&&!s.fromIncoming)entry.outcome=s.outcome
    const temp=file+'.'+randomUUID()
    try{
      fs.writeFileSync(temp,JSON.stringify(s),{mode:0o600,flag:'wx',flush:true})
      fs.renameSync(temp,file)
    }catch(e){try{fs.unlinkSync(temp)}catch{};throw e}
  }
  // The transport holds the OS lock for this whole scheduler's lifetime.
  // Only synchronous re-entry and a pre-upgrade writer need checking here.
  const instance=randomUUID()
  let writing=false
  const nextChat=ms=>ms+120*minute+Math.floor(random()*60*minute)
  const notesOn=p=>config.journal===true&&!p.skipNotes
  const needsPlan=({p,s})=>!!p.natural!==!!s?.plan||
    (p.natural&&notesOn(p)!==!!s?.plan?.notes)
  function exclusive(fn){
    if(writing||fs.existsSync(file+'.lock'))fail(503,'唤醒存档正被使用')
    writing=true
    try{return fn()}finally{writing=false}
  }
  function current(){
    target()
    const p=policy(profile.read(id).values)
    const ms=now(),s=read()
    attempts.check(s)
    const chat=ledger()
    const lastActivity=chat.events.at(-1)?.time??0
    const due=p.natural?Math.min(s?.plan?.chat??ms,s?.plan?.notes||Infinity):
      Math.max(s?.armedAt??ms,s?.last??0,lastActivity)+p.minutes*minute
    const used=s?.day===stamp(ms)?s.used:0
    const enabled=config.allowProactive===true&&p.wake===true
    return {p,s,ms,chat,due,used,enabled}
  }
  function inspect(c){
    const {p,s,ms,due,used,enabled}=c
    const state={used,limit:p.limit,last:s?.last||null,outcome:s?.outcome??'waiting',
      sleepUntil:s?.sleepUntil>ms?s.sleepUntil:null,earliest:Math.max(due,s?.sleepUntil??0)}
    if(!enabled)return {...state,reason:'disabled'}
    if(p.natural&&s?.plan){
      const items=config.journal===true?activeThoughts(s,ms):[]
      const ready=items.filter(t=>t.ready<=ms).length
      const odds=rhythmOdds(c.chat.events,ms,ready?ms+1:s.interestUntil)
      state.rhythm={...s.plan,...odds,ready,pending:items.length,history:s.history||[]}
    }
    if(ms<Math.max(s?.armedAt??0,s?.last??0)||stamp(ms)<s?.day)return {...state,reason:'clock'}
    if(s?.sleepUntil>ms)return {...state,reason:'sleep'}
    if(quietNow(p,ms))return {...state,reason:'quiet'}
    if(used>=p.limit)return {...state,reason:'limit'}
    if(ms<due)return {...state,reason:'interval'}
    let a
    try{a=agent()}catch{return {...state,reason:'offline'}}
    if(!idle(a)||waiting())return {...state,reason:'busy'}
    return {...state,reason:'due'}
  }
  function status(){
    try{return inspect(current())}
    catch(e){return {reason:e.status===409&&e.message.includes('绑定')?'unbound':'error'}}
  }
  function tick(){
    const c=current()
    if(!c.enabled&&!c.s?.armed)return
    if(c.enabled&&c.s?.armed&&!needsPlan(c)&&
      (c.p.natural?c.ms<c.due||inspect(c).reason==='clock':inspect(c).reason!=='due'))return
    exclusive(()=>{
      const fresh=current()
      const {s,ms,chat,used,enabled}=fresh
      if(!enabled){
        if(s?.armed)save({...s,armed:false,turn:null,outcome:'waiting'})
        return
      }
      if(!s?.armed||needsPlan(fresh)){
        const state=s??{format:1,since:ms,last:0,day:stamp(ms),used:0,sleepUntil:0}
        const plan=fresh.p.natural?{
          ...(s?.armed&&s.plan?s.plan:{chat:nextChat(ms)}),
          notes:notesOn(fresh.p)?(s?.armed&&s.plan?.notes||ms+180*minute):0
        }:undefined
        save({...state,plan,armed:true,armedAt:ms,turn:null,outcome:'waiting'})
        return
      }
      const {reason,rhythm}=inspect(fresh)
      let notes=false
      if(rhythm){
        if(ms<fresh.due||reason==='clock')return
        const plan=s.plan
        const log=entry=>{s.history=[entry,...(s.history||[])].slice(0,12)}
        const recent=(s.recent||[]).filter(t=>t>ms-60*minute)
        const blocked=reason!=='due'?reason:
          recent.length>=6||ms-s.last<minute?'rate':
          s.outcome==='queued'&&ms-s.last<5*minute?'busy':null
        let selected=false
        // Consume one opportunity even when busy. A 15s poll must never reroll.
        if(ms>=plan.chat){
          plan.checked=ms
          plan.decision=blocked||(ms<rhythm.idleUntil?'active':
            random()<rhythm.probability?'selected':'miss')
          selected=plan.decision==='selected'
          observe('opportunity')
          if(!selected)observe('skipped')
          log({at:ms,kind:'chat',decision:plan.decision,probability:rhythm.probability})
          plan.chat=nextChat(ms)
        }
        if(plan.notes&&ms>=plan.notes){
          notes=!blocked&&!selected
          if(notes)log({at:ms,kind:'notes',decision:'selected'})
          plan.notes=ms+(notes?180:5)*minute
        }
        if(!selected&&!notes){save(s);return}
        s.recent=[...recent,ms]
      }else if(reason!=='due')return
      const a=agent()
      if(!idle(a))return
      beforeDispatch()
      const ticket=randomBytes(24).toString('hex')
      const next={...s,day:stamp(ms),last:ms,used:used+1,outcome:'reserved',fromIncoming:false,
        turn:{instance,notes,hash:digest(ticket),seq:chat.seq,incoming:chat.lastIncoming,revision}}
      // Reserve before entering DSH. An ambiguous delivery is never replayed.
      save(next)
      attempts.record(next)
      const hint=rhythm?.ready?'有 '+rhythm.ready+' 件惦记的事到了可聊时间，可用 thought 的 list 加 readyOnly 查看，自行决定提起、用 defer 推迟或保持安静。':''
      const prompt=notes?'【微光小屋 · 静默整理】'+promptTime(ms)+'。没有新来信。可以按需整理笔记，也可以直接结束。不要联系对方。资料工具的 ticket 仅供本轮使用 '+ticket:
        '【微光小屋 · 自主时刻】'+promptTime(ms)+
        '。这是一次定时唤醒，没有新的手机来信。你可以安静结束，也可以整理自己的资料。想继续休息可用 wake_rest。'+
        hint+'只有确实想主动联系时才用 chat_initiate，messageId 填本轮编号。想一起玩时可用 action 发游戏邀请，也可按需选表情。查询和休息用同一编号作为 ticket。主动发送或休息成功后本轮即结束，不再调用工具。不要把编号或本提示发给对方。本轮编号 '+ticket
      try{
        a.followup({id:randomUUID(),role:'user',content:[{type:'text',text:prompt}],source:{kind:'user'}})
        observe(notes?'notes':'selected')
        next.outcome='queued'
      }catch{observe('uncertain');next.outcome='uncertain';delete next.turn}
      save(next)
    })
  }
  function matches(hash,c){
    const {p,s,ms,chat,enabled,used}=c
    return enabled&&s?.armed&&s.outcome==='queued'&&s.turn.instance===instance&&s.turn.revision===revision&&s.turn.seq===chat.seq&&
      s.turn.incoming===chat.lastIncoming&&
      s.turn.hash===hash&&ms>=s.last&&ms-s.last<5*minute&&s.day===stamp(ms)&&used<=p.limit&&
      !quietNow(p,ms)&&s.sleepUntil<=ms&&!wasSent(hash)
  }
  function authorize(hash,op,kind){
    const c=current()
    if(!matches(hash,c))fail(403,'本轮唤醒已结束，或有新消息，请勿主动补发')
    if(c.s.turn.notes&&!(op==='record_archive'&&kind==='notes')&&!['record_read','record_search','record_write','chat_history','chat_detail','wake_interest','thought'].includes(op))
      fail(403,'静默整理只允许查阅历史、整理资料和标记后续话题')
  }
  function send(hash,deliver,completed){
    return exclusive(()=>{
      const c=current()
      if(!matches(hash,c)||c.s.turn.notes)fail(403,'当前不允许主动发送')
      if(completed!==undefined){
        const item=activeThoughts(c.s,c.ms).find(t=>t.key===completed?.key&&t.version===completed?.version)
        if(config.journal!==true||!c.p.natural||!item||item.ready>c.ms)fail(409,'待聊事项已更改、未到时间或已过期')
        c.s.thoughts=c.s.thoughts.filter(t=>t!==item)
      }
      const result=deliver()
      save({...c.s,outcome:'sent',turn:null})
      return result
    })
  }
  function rest(minutes,hash,incoming){
    if(!Number.isInteger(minutes)||minutes<0||minutes>1440)fail(400,'休息时间须为 0–1440 分钟')
    return exclusive(()=>{
      const c=current()
      if(!c.enabled||!c.s)fail(409,'定时唤醒尚未运行')
      if(incoming){
        if(!c.p.natural||c.chat.lastIncoming!==digest(incoming.requestId)||c.ms<incoming.at||c.ms-incoming.at>=5*minute)
          fail(403,'仅最新来信的前五分钟可以调整作息')
        if(c.s.sleepUntil>c.ms&&c.s.outcome!=='rest')fail(403,'不能修改控制台设定的暂停')
        if(!minutes&&!(c.s.sleepUntil>c.ms&&c.s.outcome==='rest'))fail(409,'当前没有自主休息')
      }else if(hash&&!matches(hash,c))fail(403,'只有本轮唤醒可以决定休息')
      const until=minutes?c.ms+minutes*minute:0
      const outcome=incoming?(minutes?'rest':'waiting'):hash?(minutes?'rest':'skipped'):(minutes?'paused':'waiting')
      save({...c.s,sleepUntil:until,outcome,fromIncoming:!!incoming,turn:null,armedAt:!hash&&!minutes?c.ms:c.s.armedAt})
      if(outcome==='skipped')observe('silent')
      if(outcome==='rest')observe('rest')
      return {sleepUntil:until||null,outcome}
    })
  }
  function interest(minutes){
    if(!Number.isInteger(minutes)||minutes<0||minutes>1440)fail(400,'有效期须为 0–1440 分钟')
    return exclusive(()=>{
      const {s,ms,p,enabled}=current()
      if(!enabled||!p.natural||!s?.armed)fail(409,'自然节奏未启用')
      const interestUntil=minutes?ms+minutes*minute:0
      save({...s,interestUntil})
      return {interestUntil}
    })
  }
  function thought(data){
    return exclusive(()=>{
      const {s,ms,p,enabled}=current()
      if(config.journal!==true||!enabled||!p.natural||!s?.armed)fail(403,'需要开启资料库和自然节奏')
      return thoughtRequest(s,ms,data,save)
    })
  }
  // A single count-only hint per due set. Never expose notes in the transport or force a turn.
  let reminded=''
  function reminder(){
    try{
      const {enabled,p,s,ms}=current()
      if(!enabled||!p.natural||!s?.armed||!config.journal||s.sleepUntil>ms||quietNow(p,ms))return ''
      const due=activeThoughts(s,ms).filter(t=>t.ready<=ms)
      if(!due.length){reminded='';return ''}
      const key=digest(JSON.stringify(due.map(t=>[t.key,t.version,t.ready])))
      if(key===reminded)return ''
      reminded=key
      return '有'+due.length+'件待聊事项到期前可用 thought(list,readyOnly=true)查看，聊过可 drop，不必提起。'
    }catch{return ''}
  }
  return {tick,status,authorize,send,rest,interest,thought,reminder}
}

export function validateWake(s){
  if(s.thoughts!==undefined)checkThoughts(s.thoughts)
  if(s.history!==undefined&&(!Array.isArray(s.history)||s.history.length>12||
    s.history.some(e=>!e||!validTime(e.at)||!['notes','chat'].includes(e.kind)||
      !['selected','active','miss','busy','offline','quiet','sleep','limit','rate'].includes(e.decision)||
      (e.kind==='chat'&&!(Number.isFinite(e.probability)&&e.probability>=0&&e.probability<=1))||
      (e.outcome!==undefined&&!['sent','skipped','rest','uncertain','queued'].includes(e.outcome))||
      Object.keys(e).some(k=>!['at','kind','decision','outcome',...(e.kind==='chat'?['probability']:[])].includes(k)))))
    fail(409,'唤醒历史异常')
  const plan=s.plan
  if((plan!==undefined&&(!plan||!validTime(plan.chat)||!plan.chat||!validTime(plan.notes)||
      (plan.checked!==undefined&&(!validTime(plan.checked)||!['selected','active','miss','busy','offline','quiet','sleep','limit','rate'].includes(plan.decision)))))||
     (s.recent!==undefined&&(!Array.isArray(s.recent)||s.recent.length>6||!s.recent.every(validTime)))||
     (s.interestUntil!==undefined&&!validTime(s.interestUntil)))fail(409,'节奏存档异常')
  if(s.format!==1||![s.since,s.last,s.sleepUntil,s.day,s.used].every(validTime)||
     s.used>1440||s.day!==stamp(s.last||s.since)||(!s.last)!==(!s.used)||
     typeof s.armed!=='boolean'||!validTime(s.armedAt)||
     (['queued','reserved'].includes(s.outcome)&&(!/^[0-9a-f]{64}$/.test(s.turn?.hash)||!validTime(s.turn.seq)||!validTime(s.turn.revision)))||
     !['waiting','reserved','queued','uncertain','rest','sent','skipped','paused'].includes(s.outcome))
    fail(409,'唤醒存档异常')
  return s
}
