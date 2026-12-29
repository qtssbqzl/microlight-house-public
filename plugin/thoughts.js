const minute=60000
const fail=(status,message)=>{throw Object.assign(Error(message),{status})}
const keyOK=k=>typeof k==='string'&&/^[a-zA-Z0-9_-]{1,40}$/.test(k)
const textOK=t=>typeof t==='string'&&t.trim()&&t.length<=200&&!/[\x00-\x1f]|(?:sk-[a-z0-9_-]{12,}|bearer\s+\S+|[a-f0-9]{48})/i.test(t)
const duration=(m,min)=>Number.isInteger(m)&&m>=min&&m<=43200

export function checkThoughts(rows){
  if(!Array.isArray(rows)||rows.length>20||new Set(rows.map(t=>t?.key)).size!==rows.length||
    rows.some(t=>!t||!keyOK(t.key)||!textOK(t.text)||
      (t.motivation!==undefined&&(!textOK(t.motivation)||t.motivation.length>50))||!Number.isSafeInteger(t.version)||t.version<1||
      !Number.isSafeInteger(t.ready)||t.ready<0||!Number.isSafeInteger(t.until)||t.until<=t.ready||
      t.until>8640000000000000||t.until-t.ready>43200*minute||
      Object.keys(t).some(k=>!['key','version','text','ready','until','motivation'].includes(k))))
    fail(409,'待聊事项存档异常')
}

export function activeThoughts(s,ms){
  return (s.thoughts||[]).filter(t=>t.until>ms)
}

export function thoughtRequest(s,ms,data,save){
  const {action,key,text,version,delay=0,durationMinutes=210}=data
  const items=activeThoughts(s,ms)
  if(data.readyOnly!==undefined&&typeof data.readyOnly!=='boolean')fail(400,'筛选条件无效')
  if(action==='list')return {now:new Date(ms).toISOString(),items:items
    .filter(t=>!data.readyOnly||t.ready<=ms).sort((a,b)=>a.until-b.until).map(t=>({
    ...t,available:t.ready<=ms,ready:new Date(t.ready).toISOString(),until:new Date(t.until).toISOString()
  }))}
  if(!keyOK(key)||!Number.isSafeInteger(version)||version<0)fail(400,'请提供事项编号和版本')
  const old=items.find(t=>t.key===key)
  const rest=items.filter(t=>t!==old)
  if(action==='drop'&&!old)return {removed:false}
  if(version!==(old?.version??0))fail(409,'事项已变化，请重新查看')
  if(action==='defer'){
    if(!old||!duration(delay,1)||text!==undefined||data.durationMinutes!==undefined)fail(400,'推迟时只需现有事项编号、版本和延迟分钟数')
    const ready=ms+delay*minute
    if(ready<=old.ready||ready>=old.until)fail(409,'推迟时间须晚于原时间并早于截止时间')
    const item={...old,version:version+1,ready}
    const thoughts=[...rest,item]
    checkThoughts(thoughts)
    save({...s,thoughts})
    return {key,version:item.version,ready:new Date(ready).toISOString(),until:new Date(old.until).toISOString()}
  }
  if(action==='drop'){
    save({...s,thoughts:rest})
    return {removed:true}
  }
  if(action!=='keep'||!textOK(text)||!duration(delay,0)||!duration(durationMinutes,1))
    fail(400,'请填写简短事项和有效时间，不要写入回执或凭据')
  if(rest.length>=20)fail(409,'已有 20 件待聊事项，请先整理')
  const ready=ms+delay*minute
  const item={...old,key,text:text.trim(),version:version+1,ready,until:ready+durationMinutes*minute}
  const thoughts=[...rest,item]
  checkThoughts(thoughts)
  save({...s,thoughts})
  return {key,version:item.version,ready:new Date(ready).toISOString(),until:new Date(item.until).toISOString()}
}
