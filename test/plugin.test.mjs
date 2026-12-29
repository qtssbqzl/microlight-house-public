import {test} from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import http from 'node:http'
import vm from 'node:vm'
import {catalog} from '../plugin/catalog.js'
import {mount} from '../plugin/index.js'

test('catalog excludes children, merges live and persisted rows without message data',async()=>{
  const a={header:{id:'alpha',title:'A'},messages:['private']}
  const ctx={sessionQuery:{listSessions:()=>[a,{header:{id:'child',parentSession:'alpha'}}]},sessions:{list:()=>[a]}}
  assert.deepEqual(await catalog({get:k=>ctx[k]}),[{id:'alpha',title:'A',created:0,live:true}])
  await assert.rejects(catalog({get:()=>null}))
})
test('title projections, nested snapshots and live renames stay aligned by session id',async()=>{
  const row=id=>({header:{id},messages:['hidden']})
  const active=row('loaded')
  let title='初始名称'
  const ctx={
    sessions:{list:()=>[active]},
    sessionQuery:{listSessions:()=>[row('loaded'),row('cold'),row('history'),row('untitled'),{header:{id:'old',archived:true}}],
      async readTitleSnapshots(ids){
        assert.deepEqual(ids,['history','untitled'])
        return [{sessionId:'untitled',status:'rejected',reason:Error('unavailable')},
          {sessionId:'history',status:'fulfilled',value:{session:{id:'history'},title:{title:' 历史名称 '}}}]
      }},
    sessionProjections:{
      getProjections(s,keys){assert.equal(s,active);assert.deepEqual(keys,['title']);return {values:{title}}},
      getProjectionsFromCache(header){if(header.id==='cold')return {values:{title:'冷会话'}}}
    }}
  const host={get:k=>ctx[k]}
  const rows=await catalog(host)
  assert.deepEqual(rows.map(r=>r.title),['初始名称','冷会话','历史名称','会话 · untitled'])
  assert.ok(!JSON.stringify(rows).includes('hidden'))
  title='刚刚改名'
  assert.equal((await catalog(host))[0].title,title)
  const query={listSessions:()=>[row('x'),row('y')],readTitle:async id=>({title:'名称'+id})}
  assert.deepEqual((await catalog({get:k=>k==='sessionQuery'?query:null})).map(r=>r.title),['名称x','名称y'])
})

test('desktop host binding lifecycle',async t=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'whalenest-'))
  let handler,inject,rows=[{header:{id:'real'}}]
  const server=http.createServer((req,res)=>handler(req,res))
  await new Promise(done=>server.listen(0,'127.0.0.1',done))
  t.after(()=>{server.close();fs.rmSync(dir,{recursive:true,force:true})})
  const services={sessions:{list:()=>rows},webServer:{register(o){handler=o.handler;return ()=>{handler=null}}}}
  const ctx={get:k=>services[k],on(k,cb){inject=cb;return ()=>{inject=null}}}
  let off=mount(ctx,dir)
  const env=[]
  inject(env)
  const {route,token}=env[0].value
  const call=(body,auth=token)=>fetch('http://127.0.0.1:'+server.address().port+route,{
    headers:{'x-whalenest':auth,'content-type':'application/json'},method:body?'POST':'GET',body:JSON.stringify(body)})
  assert.equal((await call(null||undefined,'wrong')).status,403)
  assert.equal((await call({id:'missing',revision:0})).status,409)
  assert.equal((await call({id:'real',revision:0})).status,200)
  assert.equal((await call({id:null,revision:0})).status,409)
  const first=await (await call()).json()
  const edit={action:'settings',id:'real',revision:1,version:0,values:{...first.profile.values,personality:'微光'.repeat(1200),minutes:45}}
  assert.equal((await call({...edit,id:'other'})).status,409)
  assert.equal((await call({...edit,values:{...edit.values,minutes:0}})).status,422)
  assert.equal((await call(edit)).status,200)
  assert.equal((await call(edit)).status,422)
  assert.equal((await (await call()).json()).profile.values.personality,edit.values.personality)
  off();assert.equal(handler,null)
  off=mount(ctx,dir);inject(env)
  rows=[]
  const next=env[1].value.token
  assert.equal((await call()).status,403)
  const snapshot=await (await call(undefined,next)).json()
  assert.equal(snapshot.binding.id,'real')
  assert.equal(snapshot.rows.length,0)
  assert.equal((await call({id:null,revision:1},next)).status,200)
  off()
})
test('quick setup prepares writable private books without touching a previous installation',async t=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'wn-quick-'))
  let handler,inject
  const services={sessions:{list:()=>[{header:{id:'test'}}]},webServer:{register(o){handler=o.handler;return ()=>{}}}}
  const off=mount({get:k=>services[k],on(k,cb){inject=cb}},dir)
  t.after(()=>{off();fs.rmSync(dir,{recursive:true,force:true})})
  const env=[];inject(env)
  async function call(edit){
    const req={url:env[0].value.route,headers:{'x-whalenest':env[0].value.token,'content-type':'application/json'},
      socket:{remoteAddress:'127.0.0.1'},method:'POST',setEncoding(){},async *[Symbol.asyncIterator](){yield JSON.stringify(edit)}}
    let code,data
    await handler(req,{writeHead(n){code=n},end(raw){data=JSON.parse(raw)}})
    return {code,data}
  }
  const op={id:'test',revision:0,action:'quickSetup'}
  assert.equal((await call({...op,id:'unknown'})).code,409)
  assert.equal((await call({...op,revision:1})).code,409)
  assert.deepEqual(fs.readdirSync(dir),[])
  const {code,data}=await call(op)
  assert.equal(code,200,data.error)
  assert.equal(data.firstSetup,true)
  assert.equal(data.canQuickSetup,false)
  const v=data.profile.values
  assert.equal(v.wake,false);assert.equal(v.evolve,false);assert.equal(v.identity,'')
  const {journal}=await import('../plugin/journal.js')
  const run=journal(dir,'test')
  for(const kind of ['memory','diary','notes']){
    assert.equal(path.basename(v[kind]),kind)
    run({op:'record_write',kind,key:'a',title:'test',text:'stored',version:0})
    assert.equal(run({op:'record_search',kind}).total,1)
    assert.equal(fs.readdirSync(v[kind]).length,1)
  }
  const cfg=path.join(dir,'transport.json'),before=fs.readFileSync(cfg)
  assert.deepEqual(JSON.parse(before).trustedNetworks,[])
  assert.equal((await call(op)).code,409)
  assert.deepEqual(fs.readFileSync(cfg),before)
  const p=profiles(dir)
  p.initialize('other')
  assert.notEqual(p.read('other').values.memory,v.memory)
  const saved=p.save('other',0,{...defaults,identity:'existing',memory:dir})
  p.initialize('other')
  assert.deepEqual(p.read('other'),saved)
  journal(dir,'legacy')({op:'record_write',kind:'memory',key:'a',version:0,title:'test',text:'old'})
  p.initialize('legacy')
  assert.equal(journal(dir,'legacy')({op:'record_search',kind:'memory'}).total,1)
})
test('first setup requires a valid binding and never changes an existing phone secret',async t=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'wn-setup-'))
  let handler,inject
  const services={sessions:{list:()=>[{header:{id:'test'}}]},webServer:{register(o){handler=o.handler;return ()=>{}}}}
  const off=mount({get:k=>services[k],on(k,cb){inject=cb}},dir)
  t.after(()=>{off();fs.rmSync(dir,{recursive:true,force:true})})
  const env=[];inject(env)
  async function call(edit){
    const req={url:env[0].value.route,headers:{'x-whalenest':env[0].value.token,'content-type':'application/json'},
      socket:{remoteAddress:'127.0.0.1'},method:'POST',setEncoding(){},async *[Symbol.asyncIterator](){yield JSON.stringify(edit)}}
    let code,data
    await handler(req,{writeHead(n){code=n},end(raw){data=JSON.parse(raw)}})
    return {code,data}
  }
  const op={id:'test',revision:1,action:'firstSetup'}
  assert.equal((await call(op)).code,409)
  assert.ok((await call({id:'test',revision:0})).data.canSetup)
  const response=await call(op)
  assert.ok(response.data.firstSetup)
  const cfg=()=>JSON.parse(fs.readFileSync(path.join(dir,'transport.json')))
  const config=cfg()
  assert.deepEqual(config.trustedNetworks,[])
  assert.notEqual(config.phoneKey,config.toolKey)
  assert.equal(JSON.stringify(response).includes(config.toolKey),false)
  assert.equal((await call(op)).code,409)
  assert.deepEqual(config,cfg())
})
test('both desktop slots register',()=>{
  const slots=[]
  vm.runInNewContext(fs.readFileSync(new URL('../plugin/client.js',import.meta.url),'utf8'),{window:{__ModuleLoader__:{load(mod){
    mod.factory(()=>({})).apply({slots:{inject:(name,cb)=>cb(),register:({name})=>slots.push(name)}})
  }}}})
  assert.deepEqual(slots,['main','sidebar.panellist','settings.plugins.tab','plugins.bundle.config'])
})

test('sidebar opens the same console on the desktop origin',async()=>{
  const slots={},effects=[]
  let url
  const react={createElement:(type,props,...children)=>({type,props,children}),useState:v=>[v,()=>{}],useEffect:f=>effects.push(f)}
  const window={__WHALE_NEST__:{token:'test'},__ModuleLoader__:{load(mod){
    mod.factory(()=>react).apply({slots:{inject:(name,cb)=>cb(),register:(info,render)=>{slots[info.name]={info,render}}}})
  }}}
  vm.runInNewContext(fs.readFileSync(new URL('../plugin/client.js',import.meta.url),'utf8'),{
    window,URL,AbortSignal,document:{baseURI:'dsh://desktop/ui/'},location:new URL('dsh://desktop/ui/'),
    fetch:async u=>{url=u.href;return {ok:true,json:async()=>({rows:[]})}}
  })
  assert.equal(slots.main.info.key,slots['sidebar.panellist'].info.id)
  const view=slots.main.render().children[0].type
  assert.equal(view,slots['settings.plugins.tab'].render)
  view()
  effects[0]()
  assert.equal(url,'dsh://desktop/ui/whalenest/v1/binding')
})

test('paired-device panel issues short invitations only on explicit request and confirms revocation',async()=>{
  const slots={},effects=[],state=[],calls=[]
  let count=0
  const react={createElement:(type,props,...children)=>({type,props,children}),useEffect:f=>effects.push(f),
    useState(v){const n=count++;if(!(n in state))state[n]=v;return [state[n],value=>state[n]=value]}}
  const window={__WHALE_NEST__:{token:'test'},__ModuleLoader__:{load(mod){
    mod.factory(()=>react).apply({slots:{inject:(name,cb)=>cb(),register:(info,render)=>{slots[info.name]=render}}})
  }}}
  vm.runInNewContext(fs.readFileSync(new URL('../plugin/client.js',import.meta.url),'utf8'),{
    window,URL,AbortSignal,document:{baseURI:'dsh://desktop/ui/'},location:new URL('dsh://desktop/ui/'),
    fetch:async(u,init)=>{
      const edit=init.body&&JSON.parse(init.body)
      calls.push(edit?.command)
      return {ok:true,json:async()=>({rows:[],binding:{id:'demo',revision:1},
        pairing:edit?.command==='pair'?'synthetic':undefined,
        network:{state:'ready',expires:edit?.command==='pair'?Date.now()+300000:null,adapters:[],
          trusted:[{key:'test',addresses:['192.168.5.8'],name:'WLAN'}],devices:[{id:'device',label:'phone',added:1}]}})}
    }
  })
  const view=slots.main().children[0].type
  const render=()=>{
    count=0
    const nodes=[]
    function walk(v){if(v?.children){nodes.push(v);v.children.forEach(walk)}}
    walk(view());return nodes
  }
  const button=(nodes,name)=>nodes.find(t=>t.type==='button'&&t.children[0]===name)
  render();effects[0]();await new Promise(setImmediate)
  const initial=render()
  assert.equal(button(initial,'复制配对串'),undefined)
  button(initial,'配对新手机').props.onClick()
  await new Promise(setImmediate)
  const paired=render()
  assert.ok(button(paired,'复制配对串'))
  assert.ok(paired.some(t=>t.type==='input'&&t.props.type==='password'&&t.props.value==='synthetic'))
  button(paired,'撤销').props.onClick()
  assert.deepEqual(calls,[undefined,'pair'])
  button(render(),'确认').props.onClick()
  assert.deepEqual(calls,[undefined,'pair','revoke'])
})

test('care console loads private data on demand and restores only after confirmation',async()=>{
  const slots={},effects=[],calls=[],hooks=[[],[]]
  let root=0,index=0
  const react={createElement:(type,props,...children)=>({type,props,children}),useEffect:f=>effects.push(f),
    useState(v){const a=hooks[root],i=index++;if(!(i in a))a[i]=v;return [a[i],value=>a[i]=value]}}
  const window={__WHALE_NEST__:{token:'test'},__ModuleLoader__:{load(mod){
    mod.factory(()=>react).apply({slots:{inject:(name,cb)=>cb(),register:(info,render)=>{slots[info.name]=render}}})
  }}}
  vm.runInNewContext(fs.readFileSync(new URL('../plugin/client.js',import.meta.url),'utf8'),{
    window,URL,AbortSignal,document:{baseURI:'dsh://desktop/ui/'},location:new URL('dsh://desktop/ui/'),
    fetch:async(u,init)=>{
      const edit=init.body&&JSON.parse(init.body)
      if(edit)calls.push(edit)
      const care=edit?.command==='records'?{record:{items:[],total:0}}:edit?.command==='thoughts'?{thoughts:[]}:
        {items:[{key:'backup',at:1,size:123,messages:2,media:0}],total:1,offset:0}
      return {ok:true,json:async()=>({rows:[],binding:{id:'demo',revision:2},canCare:true,care,
        activity:{days:[{day:'2026-12-27',input:100,cached:900,written:0,output:20}]}})}
    }
  })
  const view=slots.main().children[0].type
  function render(){
    root=index=0
    const nodes=[]
    function walk(v){if(v?.children){nodes.push(v);v.children.forEach(walk)}}
    walk(view())
    const child=nodes.find(n=>n.props?.state?.canCare)
    if(child){root=1;index=0;walk(child.type(child.props))}
    return nodes
  }
  async function click(name){
    const b=render().find(v=>v.type==='button'&&v.children[0]===name)
    assert.ok(b&&!b.props.disabled,name)
    b.props.onClick()
    await new Promise(setImmediate)
  }
  render();effects[0]();await new Promise(setImmediate)
  assert.ok(render().some(v=>v.children.includes('占输入 90.0%')))
  assert.equal(calls.length,0)
  await click('待聊事项');await click('资料库');await click('日记')
  assert.equal(calls.at(-1).input.kind,'diary')
  await click('备份与导出');await click('恢复副本')
  assert.deepEqual(calls.map(c=>c.command),['thoughts','records','records','list'])
  await click('确认')
  assert.equal(calls.at(-1).command,'restore')
  assert.equal(calls.at(-1).input.key,'backup')
  assert.ok(calls.every(c=>c.id==='demo'&&c.revision===2))
})

import {profiles,defaults,validate} from '../plugin/settings.js'
test('per-session drafts, revision recovery and folder checks',t=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'wn-profile-'))
  t.after(()=>fs.rmSync(dir,{recursive:true,force:true}))
  const p=profiles(dir)
  const memory=path.join(dir,'memory')
  fs.mkdirSync(memory)
  const a={...defaults,memory,evolve:true,identity:'固定',wake:true}
  p.save('A',0,a)
  p.save('A',1,{...a,evolve:false})
  assert.equal(profiles(dir).read('A').previous.evolve,true)
  assert.equal(p.read('B').values.identity,'')
  assert.throws(()=>validate({...a,diary:memory}))
  assert.throws(()=>validate({...a,notes:'relative'}))
  assert.throws(()=>validate({...a,notes:path.join(dir,'missing')}))
  assert.deepEqual(fs.readdirSync(memory),[])
})
test('wake policy validates times and limits',()=>{
  for(const change of [{limit:0},{minutes:1.5},{start:'25:00'},{start:defaults.end},{evolve:'true'}])
    assert.throws(()=>validate({...defaults,...change}))
  assert.equal(validate(defaults).start,'23:00')
})

test('desktop schedule controls pause and resume only the current binding',async t=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),'wn-wake-ui-'))
  const rows=[{header:{id:'demo'}}]
  fs.writeFileSync(path.join(dir,'binding.json'),JSON.stringify({id:'demo',revision:1}))
  fs.writeFileSync(path.join(dir,'transport.json'),JSON.stringify({id:'demo',revision:1,port:0,
    enabled:true,scheduler:true,allowProactive:true,phoneKey:'a'.repeat(64),toolKey:'b'.repeat(64)}))
  let handler,inject
  const services={sessions:{list:()=>rows},tools:{guard:()=>()=>{}},
    webServer:{register(o){handler=o.handler;return ()=>{}}}}
  const off=mount({get:k=>services[k],on(k,fn){inject=fn}},dir,{lockRoot:dir})
  t.after(async()=>{off();await new Promise(done=>setImmediate(done));fs.rmSync(dir,{recursive:true,force:true})})
  const env=[]
  inject(env)
  const call=async edit=>{
    const req={method:'POST',headers:{'x-whalenest':env[0].value.token,'content-type':'application/json'},
      url:env[0].value.route,socket:{remoteAddress:'127.0.0.1'},setEncoding(){},async *[Symbol.asyncIterator](){yield JSON.stringify(edit)}}
    let status,data
    await handler(req,{writeHead(code){status=code},end(raw){data=JSON.parse(raw)}})
    return {status,...data}
  }
  await new Promise(done=>setImmediate(done))
  const body={id:'demo',revision:1}
  const inspected=await call({...body,action:'checkMedia'})
  assert.equal(inspected.status,200)
  assert.deepEqual(inspected.mediaCheck,{voice:'未配置语音',image:'未配置绘图'})
  assert.equal((await call({...body,revision:0,action:'checkMedia'})).status,409)
  const first=await call({...body,action:'settings',version:0,values:{...defaults,quiet:false,wake:true}})
  assert.equal(first.status,200)
  assert.equal(first.wake.reason,'interval')
  const pause={...body,action:'rest',minutes:60}
  assert.equal((await call({...pause,revision:0})).status,409)
  assert.equal((await call(pause)).wake.reason,'sleep')
  assert.equal((await call({...pause,minutes:0})).wake.reason,'interval')
})
