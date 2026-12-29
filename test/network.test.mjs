import test from 'node:test'
import assert from 'node:assert/strict'
import {spawn} from 'node:child_process'
import {once} from 'node:events'
import https from 'node:https'
import {startLab} from './usb-lab.mjs'
import {routeType,openNetwork} from '../plugin/network.js'

test('network route selection excludes public and wildcard listeners',()=>{
  for(const ip of ['0.0.0.0','::','8.8.8.8','100.128.0.1','172.32.0.1','localhost','192.168.0.900'])
    assert.equal(routeType(ip),undefined)
  for(const ip of ['192.168.0.3','172.16.0.1','10.0.0.1'])assert.equal(routeType(ip),'lan')
  assert.equal(routeType('100.64.0.1'),'tail')
})

test('offline notification probe adds one agent message, observes rate limit and stays disabled in USB mode',async()=>{
  for(const allowed of [false,true]){
    const {server,phoneKey,ping}=await startLab(0,allowed)
    try{
      assert.equal(await ping(),allowed?200:403)
      assert.equal(await ping(),allowed?429:403)
      const {events}=await (await fetch('http://127.0.0.1:'+server.address().port+'/v1/events?after=0',
        {headers:{Authorization:'Bearer '+phoneKey}})).json()
      assert.deepEqual(events.map(e=>e.kind),allowed?['agent']:[])
    }finally{await new Promise(done=>server.close(done))}
  }
})

test('HTTPS pair, switch, reject another certificate and exclude MCP',{skip:!process.env.WN_JAVA_CP,timeout:40000},async()=>{
  const {server,phoneKey}=await startLab()
  let network
  try{
    network=await openNetwork(server,phoneKey,['127.0.0.1','127.0.0.1'],0)
    const child=spawn(process.env.WN_JAVA,['-cp',process.env.WN_JAVA_CP,'PhoneSmoke','network'],{windowsHide:true,stdio:['pipe','ignore','inherit']})
    child.stdin.end(network.pairing+'\n')
    assert.equal((await once(child,'close'))[0],0)
    const [,token,,route]=network.pairing.split('|')
    assert.notEqual(token,phoneKey)
    // Only synthetic loopback credentials. Pin verification is exercised above in Java.
    function status(key,path){
      return new Promise((resolve,reject)=>{
        const req=https.get({host:'127.0.0.1',port:Number(route.split(',')[2]),path:'/v1/'+path,
          agent:false,rejectUnauthorized:false,headers:{Authorization:'Bearer '+key}},res=>{
            res.resume();resolve(res.statusCode)
          })
        req.on('error',reject)
      })
    }
    assert.equal(await status(phoneKey,'ready'),401)
    assert.equal(await status(token,'query'),403)
    assert.equal(await status(token,'reply'),403)
    network.close()
    await assert.rejects(status(token,'ready'))
  }finally{
    network?.close()
    await new Promise(done=>server.close(done))
  }
})

import net from 'node:net'
import {createInterface} from 'node:readline'
test('Android auto route recovers after live TLS link loss and manual mode stays fixed',{skip:!process.env.WN_JAVA_CP,timeout:40000},async()=>{
  const {server,phoneKey}=await startLab()
  const sockets=new Set()
  let network,relay,backup,child
  try{
    network=await openNetwork(server,phoneKey,['127.0.0.1'],0)
    const fields=network.pairing.split('|')
    const port=Number(fields[3].split(',')[2])
    const makeRelay=()=>net.createServer(client=>{
      const upstream=net.connect(port,'127.0.0.1')
      for(const socket of [client,upstream]){
        sockets.add(socket)
        socket.on('error',()=>socket.destroy())
        socket.on('close',()=>sockets.delete(socket))
      }
      client.pipe(upstream).pipe(client)
    })
    relay=makeRelay()
    backup=makeRelay()
    backup.listen(0,'127.0.0.1')
    await once(backup,'listening')
    fields[3]='usb,127.0.0.1,'+backup.address().port
    relay.listen(0,'127.0.0.1')
    await once(relay,'listening')
    const preferred=relay.address().port
    fields.splice(3,0,'usb,127.0.0.1,'+preferred)
    child=spawn(process.env.WN_JAVA,['-cp',process.env.WN_JAVA_CP,'home.channel.InboxSmoke','handover'],{windowsHide:true,stdio:['pipe','pipe','inherit'],timeout:30000})
    const exit=once(child,'close')
    const lines=createInterface({input:child.stdout})[Symbol.asyncIterator]()
    child.stdin.write(fields.join('|')+'\n')
    assert.equal((await lines.next()).value,'disconnect')
    const closed=once(relay,'close')
    relay.close()
    for(const socket of sockets)socket.destroy()
    await closed
    child.stdin.write('offline\n')
    assert.equal((await lines.next()).value,'drop-backup')
    const down=once(backup,'close')
    backup.close()
    for(const socket of sockets)socket.destroy()
    await down
    child.stdin.write('both-offline\n')
    assert.equal((await lines.next()).value,'restore')
    relay.listen(preferred,'127.0.0.1')
    await once(relay,'listening')
    child.stdin.end('restored\n')
    assert.equal((await exit)[0],0)
  }finally{
    if(child?.exitCode===null)child.kill()
    if(relay?.listening)relay.close()
    if(backup?.listening)backup.close()
    for(const socket of sockets)socket.destroy()
    network?.close()
    await new Promise(done=>server.close(done))
  }
})

import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import {EventEmitter} from 'node:events'
import {attachDesktopNetwork} from '../plugin/network.js'

test('desktop opt-in listener publishes pairing only for selected private interface and cleans on close',async t=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'wn-net-desktop-'))
  t.after(()=>fs.rmSync(dir,{recursive:true,force:true}))
  const server=new EventEmitter()
  server.listening=false
  const ip='192.168.1.23',key='a'.repeat(64),pair='synthetic-pair',file=path.join(dir,'pairing.ready')
  let opened=0,closed=0
  const available=()=>[{ip}]
  const open=async(s,k,ips,port)=>{
    assert.equal(s,server);assert.equal(k,key);assert.deepEqual(ips,[ip]);assert.equal(port,18768)
    opened++;return {pairing:pair,close(){closed++}}
  }
  attachDesktopNetwork(server,dir,{phoneKey:key},{available,open})
  assert.equal(opened,0)
  for(const routes of [['0.0.0.0'],['192.168.1.24'],[ip,ip],['127.0.0.1']]){
    assert.throws(()=>attachDesktopNetwork(server,dir,{phoneKey:key,routes},{available,open}))
  }
  attachDesktopNetwork(server,dir,{phoneKey:key,routes:[ip]},{available,open})
  assert.equal(server.desktopNetwork.state,'starting')
  server.listening=true
  server.emit('listening')
  await new Promise(setImmediate)
  assert.equal(opened,1);assert.equal(server.desktopNetwork.state,'ready')
  assert.equal(fs.readFileSync(file,'utf8'),pair)
  server.listening=false;server.emit('close')
  assert.equal(closed,1);assert.equal(fs.existsSync(file),false)
})

test('desktop restart only replaces a matching pairing from the same routes',async t=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'wn-pair-'))
  t.after(()=>fs.rmSync(dir,{recursive:true,force:true}))
  const file=path.join(dir,'pairing.ready'),ip='192.168.1.10'
  async function start(pairing,networkPort=18768){
    const s=new EventEmitter()
    s.listening=true
    attachDesktopNetwork(s,dir,{routes:[ip],networkPort},{
      available:()=>[{ip}],open:async()=>({pairing,close(){}})
    })
    await new Promise(setImmediate)
    return s.desktopNetwork.state
  }
  assert.equal(await start('first'),'ready')
  assert.equal(await start('wrong-port',18769),'failed')
  assert.equal(fs.readFileSync(file,'utf8'),'first')
  assert.equal(await start('second'),'ready')
  assert.equal(fs.readFileSync(file,'utf8'),'second')
  fs.writeFileSync(file,'unknown')
  assert.equal(await start('third'),'failed')
  assert.equal(fs.readFileSync(file,'utf8'),'unknown')
})
