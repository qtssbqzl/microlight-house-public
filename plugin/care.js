import {Worker} from 'node:worker_threads'
import {randomUUID} from 'node:crypto'
import fs from 'node:fs'
import path from 'node:path'
import {vault} from './vault.js'
import {journal} from './journal.js'

const fail=message=>{throw Object.assign(Error(message),{status:409})}
export function attachCare(server,dir,config){
  const {id,revision}=config
  const store=vault(dir,id,revision)
  const records=journal(dir,id)
  const flag=path.join(dir,'service-running.json')
  const marker=randomUUID()
  const unclean=fs.existsSync(flag)
  const temp=flag+'.'+marker
  fs.writeFileSync(temp,marker,{flag:'wx',mode:0o600,flush:true})
  fs.renameSync(temp,flag)
  let stopped=false,worker,task,auto,timer
  function schedule(delay){
    clearTimeout(timer)
    if(!stopped)timer=setTimeout(()=>{
      if(worker||!server.listening||server.conflict())return schedule(60000)
      try{start('backup',undefined,true)}catch{schedule(60000)}
    },delay).unref()
  }
  function start(action,key,scheduled=false){
    if(worker)fail('已有备份任务运行中，请稍候')
    if(!['export','restore','verify','backup'].includes(action))fail('操作无效')
    if((action==='verify'||action==='restore')&&!/^[0-9]{13}-[a-f0-9]{64}$/.test(key))fail('请选择有效快照')
    const w=new Worker(new URL('./care-worker.mjs',import.meta.url),{workerData:{dir,id,revision,action,key}})
    worker=w
    const current={action,key,started:Date.now(),busy:true}
    if(scheduled)auto=current
    else task=current
    function finish(result){
      if(worker!==w)return
      worker=null
      Object.assign(current,result,{busy:false,finished:Date.now()})
      if(scheduled||action==='backup'||action==='export')schedule(result.ok?1800000:result.retry?60000:300000)
    }
    w.once('message',finish)
    w.once('error',()=>finish({ok:false,reason:'备份进程未能完成，保留上次快照'}))
    w.once('exit',()=>finish({ok:false,reason:'备份进程已停止'}))
  }
  function status(offset){
    return {...store.list(offset),unclean,auto,task,busy:!!worker}
  }
  function operate(command,input={}){
    if(!server.listening||stopped||server.conflict())fail('通道不可用')
    if(command==='list')return status(input.offset??0)
    if(command==='thoughts')return {thoughts:server.wake?.thoughts()?.items||[]}
    if(command==='records'){
      if(!config.journal||!['record_search','record_read','record_archive','record_write'].includes(input.op))
        fail('资料操作不可用')
      const args={...input}
      if(args.op==='record_write'&&args.version===0)args.key='manual-'+randomUUID()
      return {record:records(args)}
    }
    start(command,input.key)
    return status(0)
  }
  server.care={operate,status}
  server.once('listening',()=>schedule(unclean?12000:30000))
  server.once('close',()=>{
    stopped=true;clearTimeout(timer)
    try{if(fs.readFileSync(flag,'utf8')===marker)fs.unlinkSync(flag)}catch{}
  })
}
