import fs from 'node:fs'
import path from 'node:path'
import https from 'node:https'
import dgram from 'node:dgram'
import {execFile} from 'node:child_process'
import {promisify} from 'node:util'
import {createHash,createHmac,randomBytes,randomUUID} from 'node:crypto'
import {interfaces,identity,routeType} from './network.js'

const sha=s=>createHash('sha256').update(s).digest('hex')
const valid=s=>typeof s==='string'&&/^[a-f0-9]{64}$/.test(s)
const exec=promisify(execFile)
const profileScript=String.raw`[Console]::OutputEncoding=New-Object System.Text.UTF8Encoding($false)
$ErrorActionPreference='Stop'
$profiles=@{}
foreach($connection in Get-NetConnectionProfile){$profiles[$connection.InterfaceAlias]=$connection.Name}
foreach($adapter in [System.Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces()){
  if($adapter.OperationalStatus -ne 'Up'){continue}
  $ip=$adapter.GetIPProperties()
  $gateway=($ip.GatewayAddresses | Where-Object {$_.Address.AddressFamily -eq 'InterNetwork'} | Select-Object -First 1).Address
  $id=([guid]$adapter.Id).ToString('D')
  if($profiles[$adapter.Name]){
    [pscustomobject]@{name=$adapter.Name;id=$id;profile=$profiles[$adapter.Name];gateway=[string]$gateway}|ConvertTo-Json -Compress
  }
}`

// Only select a LAN when both the OS adapter and its connected network match.
// A changed DHCP address is allowed; a second private NIC isn't implicitly trusted.
export async function availableNetworks(){
  if(process.platform!=='win32')return []
  const bin=path.join(process.env.SystemRoot,'System32','WindowsPowerShell','v1.0','powershell.exe')
  const {stdout}=await exec(bin,['-NoLogo','-NoProfile','-NonInteractive','-Command',profileScript],
    {windowsHide:true,timeout:15000,maxBuffer:128*1024})
  const rows=stdout.trim().split(/\r?\n/).filter(Boolean).map(x=>JSON.parse(x))
  return interfaces().flatMap(({name,ip,type})=>{
    const match=rows.find(r=>r.name===name)
    if(!match?.profile||!match.id)return []
    const key=sha(JSON.stringify([match.id,match.profile,type]))
    const gateway=routeType(match.gateway)==='lan'&&type==='lan'?match.gateway:null
    return [{key,name,type,ip,gateway}]
  })
}

function openStore(dir,config){
  const file=path.join(dir,'device-network.json')
  const owner=sha(JSON.stringify([config.id,config.revision,config.phoneKey]))
  function write(state){
    const tmp=file+'.'+randomUUID()
    fs.writeFileSync(tmp,JSON.stringify(state),{mode:0o600,flag:'wx',flush:true})
    try{fs.renameSync(tmp,file)}catch(e){fs.unlinkSync(tmp);throw e}
  }
  if(!fs.existsSync(file)){
    const {pin,pfx,passphrase}=identity([],true)
    const trusted=config.trustedNetworks||[]
    if(!Array.isArray(trusted)||trusted.length>8||trusted.some(t=>!valid(t.key)||typeof t.name!=='string'))throw Error('无效的可信网络')
    write({version:1,owner,pin,passphrase,pfx:pfx.toString('base64'),trusted,devices:[]})
  }
  const st=fs.lstatSync(file)
  if(!st.isFile()||st.nlink!==1||st.size>128*1024)throw Error('无效的设备文件')
  const data=JSON.parse(fs.readFileSync(file,'utf8'))
  if(data.owner!==owner||data.version!==1||!valid(data.pin)||!Array.isArray(data.devices)||
    !Array.isArray(data.trusted))throw Error('配对归属或版本不匹配')
  return {data,write}
}

// Offline provisioning can prepare the desktop certificate while DSH is stopped.
export function prepareNetwork(dir,config){
  if(!valid(config.phoneKey)||config.managedNetwork!==true)throw Error('未配置持久配对')
  const {data}=openStore(dir,config)
  return {trusted:data.trusted.length,devices:data.devices.length}
}

// No secrets, usernames or permanent device identifiers travel in the beacon.
// The phone will still verify the pinned TLS certificate and ledger instance.
export function beacon(device,ip,port,now){
  const prefix=['wn2',ip,port,Math.floor(now/1000)].join('|')
  return prefix+'|'+createHmac('sha256',Buffer.from(device.discovery,'hex')).update(prefix).digest('hex')
}
function advertise(ip,gateway,port,devices){
  if(!gateway)return ()=>{}
  const udp=dgram.createSocket('udp4')
  let timer,stopped=false
  const close=()=>{stopped=true;clearInterval(timer);try{udp.close()}catch{}}
  udp.on('error',close)
  udp.bind(0,ip,()=>{
    if(stopped)return
    timer=setInterval(()=>{
      for(const d of devices())udp.send(beacon(d,ip,port,Date.now()),18769,gateway,()=>{})
    },1800)
    timer.unref()
  })
  return close
}

export function manageLinks(server,dir,config,options={}){
  const {available=availableNetworks,now=Date.now,announce=advertise,interval=30000}=options
  const port=config.networkPort??18768
  if(!Number.isInteger(port)||port<1||port>65535||!valid(config.phoneKey))throw Error('无效的网络配置')
  const {data,write}=openStore(dir,config)
  const tls={pfx:Buffer.from(data.pfx,'base64'),passphrase:data.passphrase,minVersion:'TLSv1.2',
    requestTimeout:30000,headersTimeout:10000,maxHeaderSize:16384}
  const sockets=new Map(),seen=new Map()
  let pending,closed=false,choices=[],scanning,problem='',generation=0,timer,watch
  function commit(change){
    const next={...data,...change}
    write(next)
    Object.assign(data,change)
  }
  function handle(req,res){
    function respond(code){
      res.writeHead(code,{'Content-Type':'application/json','Cache-Control':'no-store','Connection':'close'})
      res.end('{}')
    }
    if(!server.listening||closed)return respond(503)
    const token=req.headers.authorization?.match(/^Bearer ([a-f0-9]{64})$/)?.[1]
    if(!token||req.headers.origin)return respond(401)
    if(req.url==='/v1/device'&&req.method==='POST'){
      const key=req.headers['x-device-key']
      if(!pending||pending.expires<=now()||pending.hash!==sha(token)||!valid(key)||key===token)return respond(401)
      if(data.devices.length>=12||data.devices.some(d=>d.hash===sha(key)))return respond(409)
      const device={id:randomUUID(),hash:sha(key),discovery:sha('discover:'+key),added:now(),label:pending.label}
      try{commit({devices:[...data.devices,device]})}catch{return respond(503)}
      pending=null
      return respond(200)
    }
    const hash=sha(token)
    const device=data.devices.find(d=>d.hash===hash)
    if(!device)return respond(401)
    const build=Number(req.headers['x-wn-build'])
    seen.set(device.id,{lastSeen:now(),build:Number.isSafeInteger(build)&&build>0&&build<100000?build:null,
      compatible:!req.headers['x-wn-protocol']||req.headers['x-wn-protocol']==='2'})
    req.headers.authorization='Bearer '+config.phoneKey
    server.emit('request',req,res)
  }
  function remove(ip){
    const row=sockets.get(ip)
    if(!row)return
    sockets.delete(ip)
    row.stop?.()
    row.listener.close()
    row.listener.closeAllConnections()
  }
  function bind(route){
    const {ip,gateway}=route
    const listener=https.createServer(tls,handle)
    const row={...route,listener}
    sockets.set(ip,row)
    listener.on('error',()=>{
      if(sockets.get(ip)!==row)return
      remove(ip);problem='端口被占用或网络已断开，将自动重试'
    })
    listener.listen({host:ip,port,exclusive:true},()=>{
      if(closed||sockets.get(ip)!==row)return
      if(gateway)row.stop=announce(ip,gateway,port,()=>data.devices)
    })
  }
  function refresh(){
    if(scanning||closed)return scanning
    const epoch=generation
    scanning=Promise.resolve().then(available).then(rows=>{
      if(closed||epoch!==generation)return
      problem=''
      choices=rows.filter(r=>valid(r.key)&&['lan','tail'].includes(r.type)&&routeType(r.ip)===r.type)
      const targets=choices.filter(r=>data.trusted.some(t=>t.key===r.key)).slice(0,8)
      for(const [ip,s] of sockets){
        if(!targets.some(t=>t.ip===ip&&s.key===t.key&&t.gateway===s.gateway))remove(ip)
      }
      for(const target of targets)if(!sockets.has(target.ip))bind(target)
    }).catch(()=>{
      if(closed)return
      choices=[];for(const ip of sockets.keys())remove(ip)
      problem='暂时无法读取网络配置，将自动重试'
    }).finally(()=>{scanning=null;if(!closed&&epoch!==generation)void refresh()})
    return scanning
  }
  function active(){
    return [...sockets.values()].filter(r=>r.listener.listening)
  }
  function status(){
    const rows=active()
    return {state:rows.length?'ready':problem?'failed':scanning?'starting':'waiting',
      port,problem,adapters:choices.map(({key,name,ip,type})=>({key,name,ip,type})),
      trusted:data.trusted.map(({key,name})=>({key,name,addresses:rows.filter(r=>r.key===key).map(r=>r.ip)})),
      devices:data.devices.map(({id,label,added})=>({id,label,added,...seen.get(id)})),
      expires:pending&&pending.expires>now()?pending.expires:undefined}
  }
  function edit(command,arg){
    if(closed||!server.listening)throw Error()
    if(command==='pair'){
      const rows=active()
      if(!rows.length||data.devices.length>=12)throw Error()
      const secret=randomBytes(32).toString('hex')
      const label=typeof arg==='string'&&arg.trim()?arg.trim().slice(0,32):'Android 手机'
      pending={hash:sha(secret),label,expires:now()+300000}
      return ['wn2',secret,data.pin,...rows.map(r=>[r.type,r.ip,port].join(','))].join('|')
    }
    if(command==='cancel'){pending=null;return}
    if(command==='revoke'){
      if(!data.devices.some(d=>d.id===arg))throw Error()
      commit({devices:data.devices.filter(d=>d.id!==arg)})
      seen.delete(arg);pending=null
      for(const row of sockets.values())row.listener.closeAllConnections()
      return
    }
    if(command==='trust'){
      const row=choices.find(r=>r.key===arg)
      if(!row||data.trusted.length>=8||data.trusted.some(t=>t.key===arg))throw Error()
      commit({trusted:[...data.trusted,{key:arg,name:row.name}]})
    }else if(command==='forget'){
      if(!data.trusted.some(t=>t.key===arg))throw Error()
      commit({trusted:data.trusted.filter(t=>t.key!==arg)})
      for(const [ip,s] of sockets)if(s.key===arg)remove(ip)
    }else throw Error()
    pending=null;generation++;void refresh()
  }
  function start(){
    void refresh()
    if(!interval)return
    timer=setInterval(refresh,interval);timer.unref()
    let previous=JSON.stringify(interfaces())
    watch=setInterval(()=>{
      const online=interfaces()
      const current=JSON.stringify(online)
      if(current===previous)return
      previous=current
      for(const [ip,s] of sockets)if(!online.some(r=>r.name===s.name&&ip===r.ip))remove(ip)
      generation++;void refresh()
    },2000)
    watch.unref()
  }
  server.links={status,edit,refresh}
  server.once('close',()=>{
    closed=true;clearInterval(timer);clearInterval(watch);pending=null
    for(const ip of sockets.keys())remove(ip)
  })
  if(server.listening)start()
  else server.once('listening',start)
  return server.links
}
