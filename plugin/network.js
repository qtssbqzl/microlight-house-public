import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import {isIPv4} from 'node:net'
import https from 'node:https'
import {once} from 'node:events'
import {randomBytes,createHash} from 'node:crypto'
import {execFileSync} from 'node:child_process'

export function routeType(ip){
  if(!isIPv4(ip))return
  const [a,b]=ip.split('.').map(Number)
  if(a===100&&b>=64&&b<=127)return 'tail'
  if(a===10||a===192&&b===168||a===172&&b>=16&&b<=31)return 'lan'
  if(ip==='127.0.0.1')return 'usb'
}
export function interfaces(){
  return Object.entries(os.networkInterfaces()).flatMap(([name,list])=>list
    .filter(n=>!n.internal&&routeType(n.address)&&routeType(n.address)!=='usb')
    .map(n=>({name,ip:n.address,type:routeType(n.address)})))
}

export function identity(ips,stable=false){
  const home=process.env.WN_JAVA?path.dirname(process.env.WN_JAVA):process.env.JAVA_HOME?path.join(process.env.JAVA_HOME,'bin'):''
  const tool=path.join(home,process.platform==='win32'?'keytool.exe':'keytool')
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'wn-test-tls-'))
  const passphrase=randomBytes(32).toString('hex')
  const file=path.join(dir,'temporary.p12')
  const run=args=>execFileSync(tool,[...args,'-alias','chat','-keystore',file,'-storetype','PKCS12','-storepass:env','WN_P12'],
    {windowsHide:true,timeout:20000,env:{...process.env,WN_P12:passphrase},stdio:['ignore','pipe','pipe']})
  try{
    run(['-genkeypair','-keyalg','EC','-groupname','secp256r1','-validity',stable?'3650':'2','-dname',stable?'CN=MicroLight Home':'CN=MicroLight Lab',
      '-ext',stable?'SAN=dns:microlight.invalid':'SAN='+[...new Set(ips)].map(ip=>'ip:'+ip).join(','),'-ext','EKU=serverAuth'])
    const pin=createHash('sha256').update(run(['-exportcert'])).digest('hex')
    return {pin,pfx:fs.readFileSync(file),passphrase}
  }finally{fs.rmSync(dir,{recursive:true,force:true})}
}

// All HTTPS listeners share the existing channel's request handler and ledger.
// No proxy to other local services and no network access to MCP methods.
export async function openNetwork(server,phoneKey,ips,port=18768){
  if(!server.listening||!Array.isArray(ips)||!ips.length||ips.length>8||ips.some(ip=>!routeType(ip))||
    !/^[a-f0-9]{64}$/.test(phoneKey))throw Error('无效的通道或网卡')
  const {pin,pfx,passphrase}=identity(ips)
  const secret=randomBytes(32).toString('hex')
  const listeners=[],routes=[]
  function close(){
    server.off('close',close)
    for(const s of listeners.splice(0)){s.close();s.closeAllConnections()}
  }
  server.once('close',close)
  try{
    for(const ip of ips){
      const s=https.createServer({pfx,passphrase,minVersion:'TLSv1.2',requestTimeout:30000,headersTimeout:10000},(req,res)=>{
        if(!server.listening){res.writeHead(503);res.end();return}
        if(req.headers.authorization!=='Bearer '+secret){res.writeHead(401);res.end();return}
        req.headers.authorization='Bearer '+phoneKey
        server.emit('request',req,res)
      })
      listeners.push(s)
      s.listen({host:ip,port,exclusive:true})
      await once(s,'listening')
      routes.push([routeType(ip),ip,s.address().port].join(','))
    }
    return {pairing:['wn1',secret,pin,...routes].join('|'),close}
  }catch(error){close();throw error}
}

// Opt-in desktop listener. Never creates a channel or exposes MCP on the network.
// The pairing file is private, temporary and specific to this running listener.
export function attachDesktopNetwork(server,dir,config,{available=interfaces,open=openNetwork}={}){
  const ips=config.routes
  if(ips===undefined)return
  const permitted=new Set(available().map(row=>row.ip))
  const port=config.networkPort??18768
  if(!Array.isArray(ips)||!ips.length||ips.length>8||new Set(ips).size!==ips.length||
     ips.some(ip=>!permitted.has(ip)||!['lan','tail'].includes(routeType(ip)))||
     !Number.isInteger(port)||port<1||port>65535)throw Error('请选择已连接的可信私有网卡和有效端口')
  const file=path.join(dir,'pairing.ready')
  const marker=file+'.owner'
  const proof=value=>createHash('sha256').update(JSON.stringify([ips,port,value])).digest('hex')
  let network,closed=false,published
  function close(){
    closed=true
    network?.close()
    if(published){
      try{
        if(fs.readFileSync(file,'utf8')===published)fs.unlinkSync(file)
        if(fs.readFileSync(marker,'utf8')===proof(published))fs.unlinkSync(marker)
      }catch{}
    }
  }
  server.once('close',close)
  async function start(){
    try{
      network=await open(server,config.phoneKey,ips,port)
      if(closed||!server.listening){network.close();return}
      // All selected sockets are exclusively bound. Recover only our own
      // pairing left by a desktop exit that skipped the server close event.
      if(fs.existsSync(marker)){
        const st=fs.lstatSync(marker)
        if(!st.isFile()||st.nlink!==1||st.size!==64)throw Error('配对标记异常')
        if(fs.existsSync(file)){
          const saved=fs.lstatSync(file)
          if(!saved.isFile()||saved.nlink!==1||saved.size>4096||
             proof(fs.readFileSync(file,'utf8'))!==fs.readFileSync(marker,'utf8'))throw Error('配对文件来源不明')
          fs.unlinkSync(file)
        }
        fs.unlinkSync(marker)
      }
      fs.writeFileSync(file,network.pairing,{mode:0o600,flag:'wx'})
      published=network.pairing
      fs.writeFileSync(marker,proof(published),{mode:0o600,flag:'wx'})
      server.desktopNetwork={state:'ready',routes:ips.length}
    }catch{
      network?.close()
      server.desktopNetwork={state:'failed'}
      console.warn('[微光小屋] 手机网络配对未启动；请检查网卡、端口或旧配对文件')
    }
  }
  server.desktopNetwork={state:'starting'}
  if(server.listening)void start()
  else server.once('listening',start)
}
