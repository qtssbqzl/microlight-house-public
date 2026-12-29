import test from 'node:test'
import assert from 'node:assert/strict'
import {spawn} from 'node:child_process'
import {once} from 'node:events'
import {createInterface} from 'node:readline'
import {randomBytes} from 'node:crypto'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import https from 'node:https'
import net from 'node:net'
import {setTimeout as delay} from 'node:timers/promises'
import {manageLinks,beacon} from '../plugin/links.js'
import {startLab} from './usb-lab.mjs'

test('trusted hotspot arrives late, changes address and disappears; new invite, Java activation, restart and revoke',
  {timeout:50000,skip:!process.env.WN_JAVA_CP},async t=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'wn-devices-'))
  t.after(()=>fs.rmSync(dir,{recursive:true,force:true}))
  const free=net.createServer()
  free.listen(0,'127.0.0.1');await once(free,'listening')
  const port=free.address().port
  await new Promise(done=>free.close(done))
  const selected={name:'WiFi',ip:'192.168.43.7',type:'lan',key:'a'.repeat(64)}
  const other={name:'Ethernet',ip:'10.10.10.10',type:'lan',key:'b'.repeat(64)}
  let clock=Date.now()
  let available=[other]
  const {server,phoneKey}=await startLab()
  const options={available:async()=>available,interval:0,now:()=>clock}
  const config={id:'demo',revision:1,phoneKey,networkPort:port,trustedNetworks:[{name:selected.name,key:selected.key}]}
  const create=https.createServer
  t.mock.method(https,'createServer',(...args)=>{
    const result=create(...args),listen=result.listen
    result.listen=function(opts,cb){
      assert.notEqual(opts.host,other.ip)
      return listen.call(this,{...opts,host:'127.0.0.1'},cb)
    }
    return result
  })
  async function ready(control){
    await control.refresh()
    for(let i=0;i<100&&control.status().state!=='ready';i++)await delay(10)
    assert.equal(control.status().state,'ready')
  }
  let child,proxy
  try{
    let control=manageLinks(server,dir,config,options)
    await control.refresh()
    assert.equal(control.status().state,'waiting')
    assert.throws(()=>control.edit('pair'))
    available.push(selected)
    await ready(control)
    assert.deepEqual(control.status().trusted[0].addresses,[selected.ip])
    available=[other,{...selected,key:'c'.repeat(64)}]
    await control.refresh()
    assert.equal(control.status().state,'waiting')
    available=[other,{...selected,ip:'192.168.43.8'}]
    await ready(control)
    assert.deepEqual(control.status().trusted[0].addresses,['192.168.43.8'])
    const expired=control.edit('pair','Expired')
    clock+=300001
    const expiredCode=await new Promise((resolve,reject)=>{
      const req=https.request({host:'127.0.0.1',port,path:'/v1/device',method:'POST',rejectUnauthorized:false,
        headers:{authorization:'Bearer '+expired.split('|')[1],'x-device-key':'e'.repeat(64)}},res=>{
        res.resume();resolve(res.statusCode)
      })
      req.on('error',reject);req.end()
    })
    assert.equal(expiredCode,401)
    assert.equal(control.status().devices.length,0)
    const invitation=control.edit('pair','test-phone').replace('lan,192.168.43.8,','usb,127.0.0.1,')
    assert.ok(!JSON.stringify(control.status()).includes(invitation.split('|')[1]))
    child=spawn(process.env.WN_JAVA,['-cp',process.env.WN_JAVA_CP,'home.channel.InboxSmoke','managed'],
      {windowsHide:true,stdio:['pipe','pipe','inherit'],timeout:32000})
    const exit=once(child,'close')
    const lines=createInterface({input:child.stdout})[Symbol.asyncIterator]()
    child.stdin.write(invitation+'\n')
    assert.equal((await lines.next()).value,'paired')
    const id=control.status().devices[0].id
    assert.ok(!JSON.stringify(control.status()).includes('discovery'))
    assert.equal(control.status().expires,undefined)
    control.edit('forget',selected.key)
    await control.refresh()
    assert.equal(control.status().state,'waiting')
    control.edit('trust',selected.key)
    await ready(control)
    // Restart the network manager without restarting the test ledger.
    const {EventEmitter}=await import('node:events')
    proxy=new EventEmitter()
    proxy.listening=true;proxy.on('request',(...args)=>server.emit('request',...args))
    control.edit('forget',selected.key)
    await control.refresh()
    control=manageLinks(proxy,dir,config,options)
    await control.refresh()
    control.edit('trust',selected.key)
    await ready(control)
    const state=JSON.parse(fs.readFileSync(path.join(dir,'device-network.json')))
    assert.equal(state.pin,invitation.split('|')[2])
    assert.equal(control.status().devices[0].id,id)
    assert.throws(()=>manageLinks(proxy,dir,{...config,phoneKey:randomBytes(32).toString('hex')},options))
    child.stdin.write(beacon(state.devices[0],'192.168.43.8',18768,Date.now())+'\n')
    assert.equal((await lines.next()).value,'restored')
    control.edit('revoke',id)
    assert.equal(control.status().devices.length,0)
    child.stdin.end('revoke\n')
    assert.equal((await exit)[0],0)
  }finally{
    proxy?.emit('close')
    if(child?.exitCode===null)child.kill()
    await new Promise(done=>server.close(done))
  }
})
