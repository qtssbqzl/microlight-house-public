import fs from 'node:fs'
import path from 'node:path'
import {fileURLToPath} from 'node:url'
import http from 'node:http'
import {randomBytes} from 'node:crypto'
import {spawn,spawnSync} from 'node:child_process'
import {once} from 'node:events'
import assert from 'node:assert/strict'
import {createRequire} from 'node:module'
import {homedir} from 'node:os'

import {interactive} from './interactive.mjs'
import {interfaces} from '../plugin/network.js'
import {createInterface} from 'node:readline/promises'
const longCheck=process.argv.includes('--check-long-wait')
const careCheck=process.argv.includes('--check-care')
const chainCheck=careCheck||process.argv.includes('--check-continuity')
let chainTicket,chainAccepted=false,chainSent=false
let waitStart=0,waitVerified=false
const presetCheck=process.argv.includes('--check-preset')
const wakeCheck=presetCheck||process.argv.includes('--check-wake')
const networkCheck=process.argv.includes('--check-network')
const network=process.argv.includes('--network')||networkCheck
const check=networkCheck||process.argv.includes('--check-live')
const live=check||network||process.argv.includes('--usb')
let routes
if(networkCheck){
  if(!process.env.WN_JAVA_CP)throw Error('请运行 test-all.ps1 -WithDsh')
  routes=['127.0.0.1','127.0.0.1']
}else if(network){
  const rows=interfaces()
  console.log('独立 DSH 测试 · 只选自己的可信网卡，使用模拟模型。')
  rows.forEach(({name,ip},i)=>console.log(i+1,name,ip))
  const ui=createInterface({input:process.stdin,output:process.stdout})
  try{
    const answer=(await ui.question('输入网卡编号，多个用空格分隔，回车取消：')).trim()
    if(!answer)process.exit(0)
    routes=[...new Set(answer.split(/\s+/).map(n=>rows[Number(n)-1]?.ip))]
    if(routes.includes(undefined)||routes.length>8)throw Error('请选择 1–8 个列表内的地址')
  }finally{ui.close()}
}
const root=fileURLToPath(new URL('..',import.meta.url))
fs.mkdirSync(path.join(root,'.lab'),{recursive:true})
const lab=fs.mkdtempSync(path.join(root,'.lab/run-'))
const cli=process.env.WN_CLI
if(!cli||!path.isAbsolute(cli)||!fs.existsSync(cli))throw Error('Set WN_CLI to the full path of the installed DSH runtime CLI (dsh.cmd)')
const env={...process.env,WN_LAB:lab,DSH_HOME:lab,WN_MOCK_KEY:'local-test',NO_PROXY:'localhost,127.0.0.1'}
if(presetCheck)env.WN_TEST_PRESET='microlight-private'
const registered=new Set()
const config={care:careCheck,scheduler:wakeCheck,enabled:true,allowProactive:true,journal:true,generation:{image:{provider:'comfyui',checkpoint:'lab'},voice:{provider:'windows'}},phoneKey:randomBytes(32).toString('hex'),toolKey:randomBytes(32).toString('hex')}
const probe=http.createServer()
if(network)Object.assign(config,{routes,networkPort:networkCheck?0:18769})
probe.listen(live&&!check&&!network?18767:0,'127.0.0.1')
await once(probe,'listening')
config.port=probe.address().port
probe.close()
const configFile=path.join(lab,'transport.json')
fs.writeFileSync(configFile,JSON.stringify(config))
fs.writeFileSync(path.join(lab,'sandbox.only'),'test')
const api=async(route,body)=>{
  const res=await fetch('http://127.0.0.1:'+config.port+'/v1/'+route,{method:body?'POST':'GET',redirect:'error',headers:{authorization:'Bearer '+config.phoneKey,'content-type':'application/json'},body:body?JSON.stringify(body):undefined})
  const data=await res.json()
  if(!res.ok)throw Error('HTTP '+res.status+' '+data.error)
  return data
}
const session=live?interactive({api,config,check,lab}):null
const wakeTurns=new Set()
let sent=false,replied=false,turn=0,done=false,phoneExit,presetSeen=0,controlSeen=false
const model=http.createServer(async(req,res)=>{
  try{
    let s=''
    for await(const buf of req)s+=buf
    const body=JSON.parse(s)
    if(live)return await session.handle(body,res)
    if(++turn>8)throw Error('turn limit')
    for(const entry of body.tools??[])registered.add(entry.function?.name)
    const wakeId=wakeCheck&&[...JSON.stringify(body.messages).matchAll(/本轮编号 ([a-f0-9]{48})/g)].at(-1)?.[1]
    if(presetCheck&&body.tools?.length){
      const visible=body.tools.map(t=>t.function.name)
      const card=JSON.stringify(body.messages).includes('WN-PRIVATE-ROLE-TEST')
      const guide=JSON.stringify(body.messages).includes('微光小屋 MCP 使用速查')
      if(wakeId){
        assert.ok(card);assert.ok(guide)
        for(const op of ['room_status','room_routine','room_act','chat_send','chat_initiate','thought','wake_rest','wake_interest'])
          assert.ok(visible.includes('mcp__whalenest__'+op),op)
        assert.ok(!visible.some(n=>n.startsWith('mcp__controlserver__')))
        for(const tool of ['pwsh','bash','edit','write','read','read_image','grep','glob','bili_reply'])assert.ok(!visible.includes(tool),tool)
        presetSeen++
        console.log('preset evidence', {card,tools:visible.length,old:visible.filter(n=>n.startsWith('mcp__controlserver__')).length})
      }else{
        assert.equal(card,false);assert.equal(guide,false)
        if(process.argv.includes('--scoped-mcp'))assert.ok(!visible.some(n=>n.startsWith('mcp__whalenest__')))
        if(visible.includes('mcp__controlserver__chat_send'))controlSeen=true
      }
    }
    const initiating=!!body.tools?.length&&(wakeCheck?!!wakeId&&!wakeTurns.has(wakeId):turn===1)
    if(wakeCheck&&initiating)wakeTurns.add(wakeId)
    const resting=initiating&&wakeTurns.size===2
    const waiting=longCheck&&replied&&!waitStart
    const tool=body.tools?.find(t=>t.function?.name?.endsWith(waiting?'chat_wait':resting?'wake_rest':initiating?'chat_initiate':'chat_send'))
    if(body.tools?.length)console.log('DSH tools:',tool?.function.name||'missing')
    const ticket=JSON.stringify(body.messages).match(/回执编号 ([a-f0-9]{48})/)?.[1]
    if(!wakeCheck&&!initiating&&!sent&&body.tools?.length){
      sent=true
      if(process.env.WN_JAVA_CP&&!chainCheck){
        const phone=spawn(process.env.WN_JAVA,['-cp',process.env.WN_JAVA_CP,'PhoneSmoke',String(config.port),'actions'],{windowsHide:true,stdio:['pipe','pipe','inherit']})
        phoneExit=once(phone,'close').then(([code])=>code)
        phone.stdin.end(config.phoneKey+'\n')
        const queued=await Promise.race([once(phone.stdout,'data').then(([v])=>v.toString().trim()),phoneExit])
        assert.equal(queued,'QUEUED')
      }else await api('messages',{requestId:'integration-test',text:'晨光测试',replyTo:1})
      console.log('real Agent accepted followup')
    }
    const continuing=chainCheck&&replied&&!chainSent&&!!body.tools?.length
    if(continuing){
      const last=JSON.stringify(body.messages.at(-1))
      assert.ok(last.includes('inline')&&last.includes('接着聊'))
      chainTicket=last.match(/[a-f0-9]{48}/)?.[0]
      assert.ok(chainTicket&&chainTicket!==ticket)
      chainSent=true
    }
    const sendTool=continuing||!!ticket&&!replied&&!!body.tools?.length
    if(sendTool&&chainCheck&&!continuing){
      assert.ok(tool.function.parameters.properties.waitMs)
      void (async()=>{
        for(let i=0;i<200;i++){
          await new Promise(resolve=>setTimeout(resolve,25))
          if((await api('events')).presence==='waiting'){
            await api('messages',{requestId:'inline-test-02',text:'接着聊'})
            chainAccepted=true
            return
          }
        }
      })()
    }
    if(sendTool&&!tool){res.writeHead(200,{'content-type':'text/event-stream'});res.end('data: [DONE]\n\n');return}
    const mediaId=sendTool?(await api('events')).events[1]?.attachment?.id:undefined
    if(wakeCheck&&wakeId&&wakeTurns.size===2&&!initiating&&body.tools?.length){
      const {events}=await api('events')
      const status=await api('wake')
      done=events.length===1&&events[0].proactive&&events[0].text==='在吗'&&status.used===2&&status.outcome==='rest'&&status.reason==='sleep'
    }
    if(sendTool)replied=true
    else if(waiting)waitStart=Date.now()
    else if(replied&&body.tools?.length){
      if(longCheck){
        const elapsed=Date.now()-waitStart
        assert.ok(elapsed>=65000&&elapsed<80000)
        assert.match(JSON.stringify(body.messages.at(-1)),/arrived.*false/)
        waitVerified=true
        console.log("PASS DSH chat_wait elapsed",elapsed)
      }
      const batch=await api('events')
      done=batch.events.length===4&&batch.events[0].proactive&&batch.events[1].quoted.seq===1&&batch.events[2].text==='晚安'&&batch.events[2].action==='抱抱'&&batch.events[3].text==='明天见'
      if(phoneExit){
        assert.equal(await phoneExit,0)
        assert.deepEqual((await api('room')).actions,[])
        const result=await fetch('http://127.0.0.1:'+config.port+'/v1/query',{method:'POST',headers:{authorization:'Bearer '+config.toolKey,'content-type':'application/json'},body:JSON.stringify({ticket,op:'room_status'})})
        const status=await result.json()
        assert.equal(status.recent[0].action,'sit')
        assert.equal(status.recent[0].result,'finished')
        console.log('PASS Java phone receipt, completed motion removed and visible to bound session')
      }else assert.deepEqual((await api('room')).actions.map(({action,text})=>[action,text]),[['sit','晚安']])
      if(chainCheck)done=chainAccepted&&chainSent&&batch.events.length===6&&batch.events[5].text==='同轮回复'
    }
    res.writeHead(200,{'content-type':'text/event-stream'})
    function chunk(delta,finish_reason=null){
      res.write('data: '+JSON.stringify({id:'chatcmpl-lab'+turn,object:'chat.completion.chunk',created:1700000000,model:'lab-model',choices:[{index:0,delta,finish_reason}]})+'\n\n')
    }
    chunk({role:'assistant'})
    if(waiting||sendTool||initiating)chunk({tool_calls:[{index:0,id:'call_lab'+turn,type:'function',function:{name:tool.function.name,arguments:JSON.stringify(continuing?{ticket:chainTicket,text:'同轮回复'}:waiting?{ticket,after:4,timeoutMs:65000}:resting?{ticket:wakeId,minutes:60}:initiating?{messageId:wakeId||'lab-proactive-01',text:'在吗'}:{ticket,mediaId,text:'晚安',action:'抱抱',roomAction:'sit',replyTo:2,additional:['明天见'],waitMs:chainCheck?7000:undefined})}}]})
    else chunk({content:'OK'})
    chunk({},waiting||sendTool||initiating?'tool_calls':'stop')
    if(careCheck)res.write('data: '+JSON.stringify({id:'chatcmpl-lab'+turn,object:'chat.completion.chunk',model:'lab-model',choices:[],usage:{prompt_tokens:110,completion_tokens:8,total_tokens:118}})+'\n\n')
    res.end('data: [DONE]\n\n')
  }catch(e){console.error(live?'隔离会话请求失败':e.message);if(!res.headersSent)res.writeHead(400);res.end('{}')}
})
model.listen(0,'127.0.0.1')
await once(model,'listening')
const patch=path.join(lab,'lab.yml')
const patchRows=[{id:'agent-default-model',config:{provider:'wn-lab',model:'lab-model'}},{insert:[
  {id:'wn-model',name:'@deepseek-ai/dsh-llm-pi-ai/provider',config:{provider:'wn-lab',displayName:'Lab',apiKeyEnv:'WN_MOCK_KEY',api:'openai-completions',baseURL:'http://127.0.0.1:'+model.address().port+'/v1',models:[{id:'lab-model'}]}},
  {id:'wn-host',name:path.join(root,'test/lab-host.mjs')},
  {id:'wn-mcp',name:'@deepseek-ai/dsh-mcp-client',config:{transport:'stdio',serverName:'whalenest',toolCallTimeoutMs:620000,command:process.execPath,args:[path.join(root,'plugin/mcp.mjs'),configFile]}}
]}]
if(presetCheck){
  const yaml=createRequire(path.join(homedir(),'.dsh/profiles/desktop/package.json'))('yaml')
  const preset=yaml.parse(fs.readFileSync(path.join(root,'plugin/cordis.patch.yml'),'utf8'))[0].insert[1]
  preset.config.plugins[0].name=path.join(root,'test/companion-lab.mjs')
  patchRows[1].insert.push(preset)
  const mock=structuredClone(patchRows[1].insert.find(row=>row.id==='wn-mcp'))
  mock.id='wn-disabled-test';mock.config.serverName='controlserver'
  patchRows[1].insert.push(mock)
  if(process.argv.includes('--scoped-mcp')){
    const index=patchRows[1].insert.findIndex(row=>row.id==='wn-mcp')
    preset.config.plugins.push(patchRows[1].insert.splice(index,1)[0])
  }
}
fs.writeFileSync(patch,JSON.stringify(patchRows))
const opts={cwd:lab,env,windowsHide:true,timeout:26000}
const args=['/d','/c',cli,'headless','--patch','lab.yml']
try{
  const composed=spawnSync('cmd.exe',[...args,'--dump-config'],{...opts,encoding:'utf8'})
  if(composed.status!==0)throw Error(composed.stderr.slice(0,400))
  assert.match(composed.stdout,/id: agent-default-model[\s\S]{0,140}provider: wn-lab/)
  const app=path.resolve(path.dirname(cli),'../../../..')
  const child=spawn(path.join(app,'DeepSeek Harness.exe'),['--expose-internals',path.join(app,'resources/app.asar/dsh/node_modules/@deepseek-ai/dsh-desktop-host/lib/cli.js'),'headless','--patch','lab.yml','local-check'],{...opts,timeout:live&&!check?0:longCheck?95000:26000,env:{...env,ELECTRON_RUN_AS_NODE:'1'}})
  if(live)process.once('SIGINT',()=>{session.stop();child.kill()})
  let log=''
  for(const stream of [child.stderr,child.stdout])stream.on('data',v=>{log+=v})
  const [code]=await once(child,'close')
  if(wakeCheck){
    if(presetCheck&&fs.existsSync(path.join(lab,'titles.verified')))console.log('PASS DSH renamed session title via catalog')
    if(presetCheck&&(presetSeen<4||!controlSeen))throw Error('Preset not verified '+log.slice(-1400))
    assert.equal(fs.readFileSync(path.join(lab,'guard.pass'),'utf8'),'26')
    assert.ok(registered.has('mcp__whalenest__thought'))
    assert.ok(registered.has('mcp__whalenest__wake_interest'))
    assert.ok(registered.has('mcp__whalenest__wake_rest'))
    const evidence=fs.readFileSync(path.join(lab,'wake.pass'),'utf8')
    if(!done||code!==0)throw Error('DSH wake verification failed '+evidence+' code='+code)
    console.log('PASS natural DSH rhythm, one miss, one proactive message and one silent sleep')
  }else if(live){
    assert.equal(fs.readFileSync(path.join(lab,'guard.pass'),'utf8'),'23')
    if(code!==0&&code!==null)throw Error('DSH 测试进程异常退出 '+code)
    session.verify()
  }else{
  if(process.env.WN_JAVA_CP&&!chainCheck)assert.ok(phoneExit,'Phone adapter was not launched')
  if(longCheck)assert.ok(waitVerified)
  if(!done||code!==0)throw Error('DSH '+code+' '+log.replace(/[a-f0-9]{32,}/g,'***').slice(-850))
  for(const name of ['room_status','room_routine','room_act','image_create','voice_create','generation_status','record_search','record_read','record_write','character_read','character_evolve'])assert.ok(registered.has('mcp__whalenest__'+name),name)
  assert.equal(fs.readFileSync(path.join(lab,'guard.pass'),'utf8'),'23')
  console.log('PASS two DSH agent scopes, MCP and phone loopback')
  if(careCheck){
    const {daily}=await import('../plugin/daily.js')
    const stats=daily(lab,JSON.parse(fs.readFileSync(configFile)).id)
    const day=stats.report().days[0]
    stats.close()
    console.log('DSH care',day)
    assert.equal(day.inline,1)
    assert.ok(day.calls>0)
    assert.equal(day.input,110*day.calls)
    assert.equal(day.output,8*day.calls)
  }
  }
}finally{
  session?.stop()
  model.close()
  model.closeAllConnections()
  if((live||wakeCheck)&&path.dirname(lab)===path.join(root,'.lab')&&fs.existsSync(path.join(lab,'sandbox.only')))
    fs.rmSync(lab,{recursive:true,force:true,maxRetries:4})
}
