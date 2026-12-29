window.__ModuleLoader__.load({
  id:'dsh-whalenest',
  factory(require){
    const {createElement:h,useState,useEffect}=require('react')
    function NestIcon({size=18}={}){
      return h('svg',{width:size,height:size,viewBox:'0 0 24 24',fill:'none',stroke:'currentColor',strokeWidth:1.7,strokeLinecap:'round',strokeLinejoin:'round','aria-hidden':true},
        h('path',{d:'M3 10 12 3l9 7v8a3 3 0 0 1-3 3H6a3 3 0 0 1-3-3Z'}),
        h('path',{d:'M12 17s-4-2.4-4-4.6a2.2 2.2 0 0 1 4-1.3 2.2 2.2 0 0 1 4 1.3C16 14.6 12 17 12 17Z'}))
    }
    function scheduleSummary(wake){
      if(!wake)return '本通道未接入独立唤醒调度，设置仅保存到本机。'
      const reasons={
        stale:'这份资料的唤醒记录已过期。请换用最近一次运行的资料或其最新备份。',
        occupied:'另一通道正在使用该会话或资料。请检查旧实例和旧版唤醒锁。',
        legacy:'检测到旧服务端口 3100、3101 或 3102 正在监听，已暂停新通道。',
        unchecked:'无法核实旧服务端口状态，已暂停新通道。',
        startup:'启动失败，请检查配置、目录权限及 Node 运行环境。',
        port:'本机监听端口被占用，请检查连接配置。',
        disabled:'未开启自主唤醒',sleep:'正在休息',quiet:'免打扰时段',limit:'今天的唤醒次数已用完',
        interval:'等待下次检查',clock:'电脑时间发生回退，已暂停',busy:'会话正忙，稍后再检查',
        offline:'会话或服务未加载',due:'已到检查时间',error:'调度异常，请检查绑定或存档',unbound:'绑定已变更'}
      if(wake.paused)return reasons[wake.reason]+' 排除问题后重新加载插件。'
      const info=[reasons[wake.reason]||'等待状态更新']
      if(wake.used!==undefined)info.push('今日 '+wake.used+' / '+wake.limit+' 次')
      if(wake.sleepUntil)info.push('休息至 '+new Date(wake.sleepUntil).toLocaleString())
      else if(wake.reason==='interval')info.push('最早 '+new Date(wake.earliest).toLocaleString())
      if(wake.rhythm){
        const r=wake.rhythm
        if(r.pending)info.push('惦记着 '+r.pending+' 件事，其中 '+r.ready+' 件已到可聊时间')
        const results={selected:'已安排自主时刻',active:'刚收到来信',miss:'本次未抽中',rate:'触及频率上限'}
        info.push('主动检查 '+new Date(r.chat).toLocaleString())
        if(r.notes)info.push('静默整理 '+new Date(r.notes).toLocaleString())
        info.push(r.idleUntil>Date.now()?'来信后等待 30 分钟':'当前主动概率 '+Number((100*r.probability).toFixed(2))+'%')
        if(r.checked)info.push('上次检查 '+(results[r.decision]||reasons[r.decision]))
      }
      if(wake.outcome==='uncertain'||wake.outcome==='reserved')info.push('上轮投递未确认，不会补发')
      return info.join(' · ')
    }
    function logView(rows){
      if(!rows?.length)return null
      const reasons={selected:'已安排',active:'来信未满 30 分钟',miss:'未抽中',busy:'会话正忙',offline:'会话离线',quiet:'免打扰',sleep:'休息中',limit:'今日已达上限',rate:'近期唤醒过多'}
      const outcomes={sent:'已主动发送',rest:'选择休息',skipped:'选择安静',queued:'已投递，未发送',uncertain:'投递未确认'}
      return h('details',null,h('summary',null,'最近的唤醒记录 · '+rows.length),
        ...rows.map((e,i)=>h('p',{key:i},new Date(e.at).toLocaleString(),' · ',
          e.kind==='notes'?'静默整理':'主动检查 '+Number((100*e.probability).toFixed(2))+'%',
          ' · ',outcomes[e.outcome]||reasons[e.decision])))
    }
    function Care({state,request,locked}){
      const [page,show]=useState(0),[vault,view]=useState(null),[thoughts,remember]=useState(null)
      const [book,select]=useState('memory'),[records,list]=useState(null),[record,read]=useState(null)
      const [query,find]=useState(''),[date,day]=useState(''),[archived,archive]=useState(false)
      const [previous,compare]=useState(null),[index,choose]=useState(0),[confirm,ask]=useState(null)
      const [notice,note]=useState(''),[edited,change]=useState(false)
      const binding=state.binding,activity=state.activity
      const row=(...children)=>h('footer',null,...children)
      const button=(s,fn,strong=false,disabled=false)=>h('button',{type:'button',disabled:locked||disabled,onClick:fn,className:strong?'active':''},s)
      const small=text=>h('small',null,text)
      const time=at=>new Date(at).toLocaleString('zh-CN',{hour12:false})
      const num=v=>(v||0).toLocaleString()
      async function call(command,input={}){
        const result=await request({action:'care',command,input,id:binding.id,revision:binding.revision})
        return result?.care
      }
      async function run(command,key,offset=0){
        const result=await call(command,{key,offset})
        if(result)view(result)
      }
      useEffect(()=>{
        if(page!==3||!vault?.busy||locked)return
        const timer=setTimeout(()=>run('list',undefined,vault.offset),1400)
        return ()=>clearTimeout(timer)
      },[page,vault,locked])
      function summary(){
        if(!activity)return small('暂时无法读取统计。')
        const d=activity.days[index],tokens=d.input+d.written+d.cached
        const metric=(title,value,hint)=>h('div',{className:'wn-number'},small(title),h('b',null,value),small(hint))
        return h('div',null,
          h('header',null,h('strong',null,activity.waiting?'正在等你 · 还可等 '+Math.ceil(activity.remainingMs/1000)+' 秒':'当前没有同轮等待'),
            button('刷新',()=>request())),
          row(...activity.days.map((day,i)=>button(i===0?'今天':day.day.slice(5),()=>choose(i),index===i))),
          h('div',{className:'wn-grid'},
            metric('手机消息',num(d.incoming)+' / '+num(d.outgoing),'你的来信 / 对方消息'),
            metric('同轮接话',num(d.inline)+' 次','共等待 '+num(d.wait)+' 次 · 合并省去 '+num(d.merged)+' 轮'),
            metric('主动来信',num(d.proactive)+' 次','主动机会 '+num(d.opportunity)+' 次 · 唤醒 '+num(d.selected)+' 次'),
            metric('静默整理',num(d.notes)+' 次','选择沉默 '+num(d.silent)+' 次 · 自主休息 '+num(d.rest)+' 次')),
          small('等候 '+Math.round((d.waitMs||0)/1000)+' 秒 · 超时 '+num(d.timeout)+' · 中断 '+num(d.cancel)+' · 异常 '+num(d.waitFailed)+' · 未触发主动聊天 '+num(d.skipped)),
          h('h3',null,'会话用量'),
          h('div',{className:'wn-grid'},
            metric('模型调用',num(d.calls),'按会话轮次和步骤去重'),
            metric('新输入',num(d.input),'另有缓存写入 '+num(d.written)),
            metric('缓存读取',num(d.cached),tokens?'占输入 '+(100*d.cached/tokens).toFixed(1)+'%':'暂无输入'),
            metric('输出',num(d.output),'单位为 Token')),
          h('h3',null,'按调用用途查看'),
          h('div',{className:'wn-grid'},...(d.distribution||[]).map(p=>metric(
            ({room:'小屋动作',waiting:'等待工具',chat:'手机聊天',auto:'主动唤醒',other:'电脑及未分类'})[p.kind],
            num(p.input+p.output),'输入含缓存 '+num(p.input)+' · 输出 '+num(p.output)+' · '+p.calls+' 步'))),
          small('按整步归类，小屋工具优先于等待工具，其余按唤醒与轮次顺序估算。旧记录保留在未分类。等待耗时单列。'),
          h('details',null,h('summary',null,'唤醒与等候记录 · 最近 100 次事件'),
            ...(activity.timeline||[]).map((r,i)=>h('article',{key:i},time(r.at),h('b',null,({
                followup:'手机来信唤醒',notes:'静默整理',selected:'自主时刻',skipped:'本次未唤醒',inline:'等到新消息 · 同轮接话',
                cancel:'等待中断',timeout:'等待超时',waitFailed:'等待异常',uncertain:'投递待确认',silent:'保持沉默',rest:'自主休息',
                waitMs:'本次等待 '+(r.ms/1000).toFixed(1)+' 秒'
            })[r.kind])))),
          small('统计整个绑定会话，含电脑直接对话。仅统计 DSH 返回用量的步骤，不能据此推算实际扣费。互动与等待从安装时开始计数。'),
          activity.fault&&h('p',{role:'alert'},'部分统计未能写入，聊天不受影响。'))
      }
      async function loadThoughts(){
        const r=await call('thoughts')
        if(r)remember(r.thoughts)
      }
      function plans(){
        return h('div',null,h('header',null,h('strong',null,'她想留到以后聊的事'),button('刷新',loadThoughts)),
          small('时间到了只给她一次提示，是否提起、推迟或放下由她决定。'),
          thoughts?.length===0&&h('p',null,'暂时没有待聊事项。'),
          ...(thoughts||[]).map(t=>h('article',{key:t.key},h('div',null,h('b',null,t.text),small(time(t.ready)+' — '+time(t.until))),
            h('span',null,t.available?'可以聊了':'稍后再聊'))))
      }
      async function browse(offset=0,kind=book,hidden=archived,q=query,when=date){
        const r=await call('records',{kind,op:'record_search',offset,limit:8,query:q,date:when||undefined,archived:hidden})
        if(!r)return
        list({...r,offset});select(kind);archive(hidden);find(q);day(when);read(null);compare(null);change(false)
      }
      async function open(key,old=false){
        const r=await call('records',{kind:book,op:'record_read',key,versions:true,previous:old===true,readVersion:typeof old==='number'?old:undefined})
        if(!r)return
        if(old)compare(r.record)
        else{read(r.record);change(false);compare(null);note('')}
      }
      async function write(toggle){
        const {key,title,text,version,stateVersion}=record
        const r=await call('records',{kind:book,key,version,stateVersion,...(toggle?{op:'record_archive',archived:!record.archived}:
          {op:'record_write',title,text})})
        if(r){note(toggle?'已更新归档状态':'已保存');await browse(0)}
      }
      function books(){
        if(record){
          const update=part=>{read({...record,...part});change(true)}
          return h('div',null,
            h('header',null,h('strong',null,record.version?'第 '+record.version+' 版':'新增资料'),
              button(edited?'放弃更改':'返回列表',()=>{read(null);change(false);compare(null);ask(null)})),
            h('input',{placeholder:'标题',maxLength:100,readOnly:record.archived,value:record.title,onChange:e=>update({title:e.target.value})}),
            h('textarea',{rows:10,maxLength:8000,readOnly:record.archived,value:record.text,onChange:e=>update({text:e.target.value})}),
            row(!record.archived&&button('保存',()=>write(false),true,!edited||!record.text.trim()||!record.title.trim()),
              record.hasPrevious&&button(previous?'收起上一版':'查看上一版',()=>previous?compare(null):open(record.key,true)),
              !!record.version&&button(record.archived?'恢复资料':'归档',()=>ask({title:record.archived?'恢复到活跃资料库？':'归档后不再参与日常查找，仍可恢复。',go:()=>write(true)}),false,edited)),
            record.versions?.length>1&&h('details',null,h('summary',null,'修改历史 · 最近 20 版'),
              row(...record.versions.map(v=>button('第 '+v+' 版',()=>open(record.key,v),previous?.version===v)))),
            previous&&h('aside',null,h('b',null,'第 '+previous.version+' 版 · '+previous.title),h('p',{style:{whiteSpace:'pre-wrap',overflowWrap:'anywhere'}},previous.text),
              !record.archived&&button('载入为草稿',()=>update({text:previous.text,title:previous.title}))))
        }
        return h('div',null,row(...Object.entries({memory:'长期记忆',diary:'日记',notes:'小笔记'}).map(([key,name])=>
          button(name,()=>browse(0,key,false,'',''),book===key)),button(archived?'返回使用中':'已归档',()=>browse(0,book,!archived),archived)),
          h('div',{className:'wn-grid'},h('input',{placeholder:'查标题或正文',value:query,onChange:e=>find(e.target.value),
            onKeyDown:e=>{if(e.key==='Enter')browse()}}),h('input',{type:'date',value:date,onChange:e=>day(e.target.value)})),
          row(button('查找',()=>browse(),true),button('清空筛选',()=>browse(0,book,archived,'','')),
            !archived&&button('新增',()=>{read({title:'',text:'',version:0,stateVersion:0});note('')})),
          small(notice||('共 '+num(records?.total)+' 条 · 修改会保留上一版，归档不删除原文。')),
          ...(records?.items||[]).map(r=>h('article',{key:r.key},h('div',null,h('strong',null,r.title),small(r.date+' · '+r.preview)),button('查看',()=>open(r.key)))),
          records&&row(button('上一页',()=>browse(records.offset-8),false,!records.offset),
            button('下一页',()=>browse(records.offset+8),false,records.offset+8>=records.total)))
      }
      function safekeeping(){
        const task=vault?.task,auto=vault?.auto
        const title={export:'导出',restore:'隔离恢复',verify:'校验',backup:'增量备份'}
        const message=t=>t.busy?'进行中…':!t.ok?t.reason:t.data?.unchanged?'没有新的变化':t.data?.path||'已完成'
        return h('div',null,
          small('运行期间每 30 分钟检查一次，只存新增或改变的数据。导出含私人聊天、附件和资料，仅保存在本机。'),
          vault?.unclean&&small('上次服务未记录正常退出。已检查聊天数据库，不重发未确认消息。'),
          row(button('立即备份',()=>run('backup'),true,vault?.busy),button('导出聊天与资料',()=>run('export'),false,vault?.busy),
            button('刷新',()=>run('list'))),
          auto&&small('自动检查 · '+time(auto.started)+' · '+message(auto)),
          task&&h('aside',{role:'status'},h('b',null,title[task.action]),h('p',{style:{userSelect:'text',overflowWrap:'anywhere'}},message(task))),
          vault&&h('div',null,h('h3',null,'本机快照 · '+vault.total),
            h('small',{style:{userSelect:'text'}},vault.path),
            ...vault.items.map(s=>h('article',{key:s.key},h('div',null,h('strong',null,time(s.at)),small(s.damaged?'清单异常':
              s.messages+' 条消息 · '+s.media+' 个附件 · 增量 '+Math.ceil(s.size/1024)+' KiB')),
              row(button('校验',()=>run('verify',s.key),false,vault.busy||s.damaged),
                button('恢复副本',()=>ask({title:'在新目录恢复 '+time(s.at)+' 的快照？正式会话保持不变。',go:()=>run('restore',s.key)}),false,vault.busy||s.damaged)))),
            row(button('上一页',()=>run('list',undefined,vault.offset-6),false,!vault.offset),
              button('下一页',()=>run('list',undefined,vault.offset+6),false,vault.offset+6>=vault.total))))
      }
      function selectPage(n){
        show(n);ask(null);note('')
        if(n===1)loadThoughts()
        if(n===2&&!record)browse()
        if(n===3)run('list')
      }
      return h('fieldset',{className:'wn-care',disabled:locked},
        h('h3',null,'小屋日常'),
        row(...['运行统计','待聊事项','资料库','备份与导出'].map((s,i)=>button(s,()=>selectPage(i),i===page))),
        h('div',{className:'wn-pane'},[summary,plans,books,safekeeping][page]()),
        confirm&&h('aside',null,confirm.title,row(button('取消',()=>ask(null)),button('确认',()=>{ask(null);confirm.go()},true))))
    }
    function Console(){
      const [loaded,mark]=useState(false)
      const [state,set]=useState({rows:[],binding:{id:null,revision:0}})
      const [busy,wait]=useState(false)
      const [filter,search]=useState('')
      const [error,fail]=useState('')
      const [pending,choose]=useState(undefined)
      const [draft,update]=useState(null)
      const [tab,select]=useState(0)
      const [deviceName,nameDevice]=useState('')
      const [confirmation,confirmNetwork]=useState(null)
      const [notice,notify]=useState('')
      const profile=state.profile
      const dirty=draft&&JSON.stringify(draft)!==JSON.stringify(profile?.values)
      const current=state.rows.find(r=>r.id===state.binding.id)
      const options=state.rows.filter(r=>(r.title+r.id).toLowerCase().includes(filter.toLowerCase()))
      async function request(edit){
        if(dirty&&edit?.action!=='settings'){fail('请先保存设置或撤销更改');return}
        wait(true);fail('');notify('')
        try{
          const env=window.__WHALE_NEST__
          if(!env)throw Error('控制台尚未加载，请重新打开 DSH 设置')
          const base=new URL(document.baseURI)
          if(base.protocol!==location.protocol||base.host!==location.host)throw Error('控制台地址与桌面端不一致')
          base.search='';base.hash=''
          if(!base.pathname.endsWith('/'))base.pathname+='/'
          const url=new URL('whalenest/v1/binding',base)
          const response=await fetch(url,{method:edit?'POST':'GET',redirect:'error',
            headers:{'x-whalenest':env.token,'content-type':'application/json'},
            body:edit?JSON.stringify(edit):undefined,signal:AbortSignal.timeout(10000)})
          if(response.status===404)throw Error('插件接口尚未加载，请重启 DSH')
          if(response.status===403)throw Error('本机授权已过期，请重新加载 DSH 窗口')
          const data=await response.json()
          if(!response.ok)throw Error(data.error||'本机授权已更新，请重新加载控制台')
          set(data);mark(true);choose(undefined);update(data.profile?.values||null)
          if(edit?.action==='settings')notify('已保存到本机')
          return data
        }catch(e){fail(e.message==='Failed to fetch'?'无法连接桌面插件，请刷新或重启 DSH':e.message)}finally{wait(false)}
      }
      useEffect(()=>{request()},[])
      const btn=(text,fn,strong=false)=>h('button',{type:'button',disabled:busy,onClick:fn,className:strong?'active':''},text)
      function networkPanel(){
        const net=state.network
        if(!net)return null
        const run=(command,arg)=>{
          confirmNetwork(null)
          return request({action:'network',id:state.binding.id,revision:state.binding.revision,command,arg})
        }
        const names={ready:'可连接',starting:'识别中',waiting:'等待可信网络',failed:'检查网络'}
        const pending=net.expires&&net.expires>Date.now()
        const warn=(command,arg,title)=>confirmNetwork({command,arg,title})
        return h('fieldset',{disabled:busy||!!dirty||!!state.wake?.paused},
          h('header',null,h('h3',null,'手机连接 · '+names[net.state]),btn('刷新网络',()=>run('refresh'))),
          net.problem&&h('p',{role:'alert'},net.problem),
          h('small',null,'仅在选中的网络开放 HTTPS。可以先启动 DSH，再连接热点。'),
          ...net.trusted.map(t=>h('article',{key:t.key},h('div',null,h('strong',null,t.name),
            h('small',null,t.addresses.length?t.addresses.map(ip=>ip+':'+net.port).join('、'):'等待连接，接入后自动恢复')),
            btn('移除',()=>warn('forget',t.key,'停止在 '+t.name+' 上接受连接？')))),
          h('details',null,h('summary',null,'添加可信网络'),
            h('small',null,'请选择自己的热点或已配置的 Tailscale 网卡。请勿添加校园网或公共网络。'),
            ...net.adapters.filter(a=>!net.trusted.some(t=>t.key===a.key)).map(a=>
              h('article',{key:a.key+a.ip},h('span',null,a.name+' · '+a.ip),
                btn('添加',()=>warn('trust',a.key,'允许手机通过 '+a.name+'（'+a.ip+'）连接？'))))),
          h('h3',null,'已配对设备 · '+net.devices.length),
          ...net.devices.map(d=>h('article',{key:d.id},h('div',null,h('b',null,d.label),
            h('small',null,(d.compatible===false?'协议不兼容 · ':d.build?'Android 构建 '+d.build+' · ':d.lastSeen?'兼容连接 · ':'')+'配对于 '+new Date(d.added).toLocaleString()+(d.lastSeen?' · 最近连接 '+new Date(d.lastSeen).toLocaleTimeString():''))),
            btn('撤销',()=>warn('revoke',d.id,'撤销 '+d.label+' 的访问权？该设备需要重新配对。')))),
          confirmation&&h('aside',null,confirmation.title,h('footer',null,
            btn('取消',()=>confirmNetwork(null)),btn('确认',()=>run(confirmation.command,confirmation.arg),true))),
          net.state==='ready'&&h('div',null,
            h('input',{value:deviceName,maxLength:32,placeholder:'手机备注，例如 我的手机',onChange:e=>nameDevice(e.target.value)}),
            h('footer',null,btn(pending?'重新生成配对串':'配对新手机',()=>run('pair',deviceName),true),
              pending&&btn('取消配对串',()=>run('cancel')))),
          pending&&state.pairing&&h('aside',null,
            h('strong',null,'仅可使用一次 · '+new Date(net.expires).toLocaleTimeString()+' 前有效'),
            h('small',null,'请复制到手机「连接与通知 → 粘贴网络配对串」。不要分享给其他人。'),
            h('input',{type:'password',readOnly:true,value:state.pairing,onFocus:e=>e.target.select(),autoComplete:'off'}),
            btn('复制配对串',async e=>{
              const input=e.currentTarget.previousElementSibling
              try{await navigator.clipboard.writeText(state.pairing);input.value='';input.placeholder='已复制'}
              catch{input.type='text';input.select()}
            })))
      }
      function field(key,label,type='text',extra={}){
        const toggle=type==='checkbox'
        const control=h(type==='area'?'textarea':'input',{
          type:type==='area'?undefined:type,...extra,
          [toggle?'checked':'value']:toggle?!!draft[key]:draft[key],
          onChange:e=>{
            const el=e.target
            const value=toggle?el.checked:type==='number'&&el.value!==''?Number(el.value):el.value
            update({...draft,[key]:value});notify('');fail('')
          }
        })
        return h('label',null,toggle&&control,label,!toggle&&control)
      }
      function editor(){
        if(!draft||!profile)return null
        const pages=['资料目录','角色卡','自主唤醒']
        return h('fieldset',{disabled:busy||state.wake?.paused},
          h('header',null,h('h3',null,'会话设置'),h('small',null,profile.updated?'上次保存 '+new Date(profile.updated).toLocaleString():'已使用默认设置')),
          h('small',null,state.wake?.paused?'通道暂停 · 当前只读':state.wake?'仅作用于当前绑定的会话。':'预备模式 · 仅保存配置，未启动手机通道或主动唤醒。'),
          h('footer',null,...pages.map((title,i)=>btn(title,()=>select(i),tab===i))),
          tab===0?h('div',null,
            h('small',null,'下方是当前保存位置，无需手动建目录。自定义时请选择已存在的本机目录，改路径不会搬迁旧记录。'),
            ...[['memory','长期记忆'],['diary','日记'],['notes','小笔记']].map(([key,label])=>
              field(key,label,'text',{placeholder:state.libraryRoot,title:draft[key]||state.libraryRoot})),
            h('small',null,'留空使用原有资料根目录，文件按会话及类别分开保存。')):
          tab===1?h('div',null,
            field('name','角色名称','text',{maxLength:80,placeholder:'沿用会话中的称呼'}),
            field('identity','固定设定 · 身份与关系','area',{rows:5,maxLength:16000,placeholder:'可选，默认保留会话原有设定'}),
            field('personality','性格与说话习惯','area',{rows:7,maxLength:16000,placeholder:'可选，默认沿用原本的表达习惯'}),
            field('evolve','允许角色自行演化性格','checkbox'),
            h('small',null,'启用独立资料库并授权后，角色只能修改性格栏。固定设定由你维护，DSH 原角色卡保持不变。')):
          h('div',null,
            field('wake','启用定时自主唤醒','checkbox'),
            btn('套用自然节奏（夜间降频，关闭免打扰，每日上限 20 次）',()=>{update({...draft,natural:true,skipNotes:false,quiet:false,limit:20});notify('保存后生效，仍需单独启用自主唤醒')}),
            field('natural','自然节奏','checkbox'),
            draft.natural&&h('small',null,'每 2～3 小时检查一次，来信后 30 分钟内不主动联系。基础概率 35%，夜间和刚说过话时降低。资料库开启时每 3 小时可静默整理一次，计入每日上限。'),
            draft.natural&&field('skipNotes','停用静默整理','checkbox'),
            h('div',{className:'wn-grid'},!draft.natural&&field('minutes','最短间隔（分钟）','number',{min:1,max:10080}),field('limit','每日最多（次）','number',{min:1,max:1440})),
            field('quiet','免打扰时段','checkbox'),
            draft.quiet&&h('div',{className:'wn-grid'},field('start','开始','time'),field('end','结束','time')),
            h('small',null,'按电脑本地时间，支持跨午夜。唤醒后可以保持沉默。休息只暂停主动唤醒，收到消息仍可回复。'),
            h('aside',null,scheduleSummary(state.wake)),
            logView(state.wake?.rhythm?.history),
            state.wake&&h('footer',null,btn('刷新状态',()=>request()),
              state.wake.used!==undefined&&state.wake.reason!=='disabled'&&btn(state.wake.sleepUntil?'结束休息':'休息一小时',
                ()=>request({action:'rest',id:state.binding.id,revision:state.binding.revision,minutes:state.wake.sleepUntil?0:60})))),
          h('footer',null,
            btn('保存全部设置',()=>request({action:'settings',id:state.binding.id,revision:state.binding.revision,version:profile.version,values:draft}),true),
            dirty&&btn('撤销更改',()=>{update(profile.values);fail('');notify('')}),
            profile.previous&&btn('载入上一版',()=>{update(profile.previous);notify('已载入上一版，保存后生效')})),
          h('small',{role:'status'},notice||(dirty?'有未保存的更改':'')),
          error&&h('p',{role:'alert'},error))
      }
      return h('section',{className:'wn-console'},
        h('style',null,`
          .wn-console{max-width:790px;margin:auto;padding:18px 6px;font:14px/1.6 system-ui;color:inherit}
          .wn-console *{box-sizing:border-box}
          .wn-console header,.wn-console article{display:flex;gap:12px;align-items:center;justify-content:space-between}
          .wn-console h2,.wn-console h3{margin:0;font-weight:650}
          .wn-console small{display:block;opacity:.75;overflow-wrap:anywhere;font-size:12px}
          .wn-console button,.wn-console input{font:inherit;color:inherit;border:1px solid #899bb549;background:transparent;padding:7px 14px;border-radius:12px}
          .wn-console button{cursor:pointer;white-space:nowrap}
          .wn-console button:hover{background:#779cec26}
          .wn-console button.active{background:#3066be;color:white}
          .wn-console button:disabled{opacity:.55}
          .wn-console input{margin:14px 0;width:100%}
          .wn-console fieldset{border:1px solid #899bb549;border-radius:18px;padding:18px;margin:18px 0 26px;min-width:0}
          .wn-console label{display:block;margin-top:16px;font-weight:500}
          .wn-console textarea{display:block;resize:vertical;color:inherit;font:inherit;width:100%;padding:12px;background:transparent;border:1px solid #899bb549;border-radius:12px}
          .wn-console label input,.wn-console textarea{margin:6px 0;font-weight:400}
          .wn-console input[type=checkbox]{width:18px;height:18px;vertical-align:middle;margin-right:10px;accent-color:#427dd4}
          .wn-console .wn-care{background:linear-gradient(152deg,#739efa10,transparent);border-radius:22px}
          .wn-console .wn-pane{margin-top:18px}
          .wn-console .wn-number{background:#7894c116;border:1px solid #83a9df24;border-radius:16px;padding:13px}
          .wn-console .wn-number b{display:block;font-size:21px;font-weight:620;letter-spacing:-.5px}
          .wn-console .wn-care article{flex-wrap:wrap;gap:6px}
          .wn-console .wn-care article>div{flex:1;min-width:150px}
          .wn-console .wn-care .wn-grid{margin:12px 0}
          .wn-console .wn-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:12px}
          .wn-console [role=status]{margin-top:10px}
          .wn-console [role=alert]{color:#e37a51}
          .wn-console article{border-bottom:1px solid #899bb535;padding:14px 4px;overflow-wrap:anywhere}
          .wn-console aside{border-radius:20px;background:linear-gradient(116deg,#559cfe26,#52d3c719);padding:20px;margin:16px 0}
          .wn-console footer{display:flex;gap:8px;margin-top:12px;flex-wrap:wrap}
        `),
        h('header',null,h('div',null,h('h2',null,'微光小屋'),h('small',null,'0.32.2  ·  手机协议 2')),btn(busy?'读取中…':'刷新',()=>request())),
        loaded&&!current&&h('aside',null,h('h3',null,'首次连接'),h('p',null,'1  选择使用「微光小屋 · 私人陪伴」预设的主会话，点「绑定并启用」。'),
          h('p',null,'2  小屋会准备好资料目录并保留原有设定。从托盘重启 DSH，打开该会话，选择可信网络后点「配对新手机」。'),h('p',null,'3  在手机端粘贴一次性配对串。确认双方显示已连接。')),
        !loaded?h('aside',null,busy?'正在读取会话…':'尚未取得绑定状态'):h('aside',null,h('small',null,'目标会话 · '+(current?(current.live?'已加载':'已保存'):state.binding.id?'暂不可用':'未绑定')),
          h('h3',null,current?.title||(state.binding.id?'已选择的会话':'选择陪伴会话')),
          state.preset&&state.binding.id&&h('p',null,state.preset.state==='unavailable'?'暂时无法检查预设':
            (state.preset.state==='loaded'?'当前会话':'预设自检 · 会话未加载')+
            (state.preset.matched?' · 私人陪伴':' · 未使用私人陪伴')+
            ' · 小屋 MCP '+state.preset.channel+' · 其他 MCP '+state.preset.other),
          h('small',null,state.binding.id||'绑定只保存会话标识，不会触发对话。'),
          state.canSetup&&h('footer',null,btn('启用手机通道',()=>request({action:'firstSetup',id:state.binding.id,revision:state.binding.revision}),true)),
          state.firstSetup&&h('p',null,'通道已创建。请从托盘退出并重开 DSH，打开微光小屋陪伴会话，在手机连接中选择可信网络和配对新手机。'),
          !state.firstSetup&&!state.wake?.paused&&state.binding.id&&h('footer',null,btn('解除绑定',()=>choose(null)))),
        state.wake?.paused&&h('p',{role:'alert'},scheduleSummary(state.wake)),
        !draft&&error&&h('p',{role:'alert'},error),
        pending!==undefined&&h('aside',null,h('b',null,pending?'确认将目标设为 '+(pending.title||'此会话')+'？':'解除当前绑定？'),
          h('small',null,pending?.id||'原会话和历史记录都会保留。'),
          pending&&state.canQuickSetup&&h('p',null,'自动准备记忆、日记和小笔记，沿用现有人设。新会话默认关闭自主唤醒与性格演化。配对前需自行选择可信网络。'),
          h('footer',null,btn('取消',()=>choose(undefined)),
            btn(pending&&state.canQuickSetup?'仅绑定':'确认',()=>request({id:pending?.id??null,revision:state.binding.revision}),!state.canQuickSetup),
            pending&&state.canQuickSetup&&btn('绑定并启用',()=>request({action:'quickSetup',id:pending.id,revision:state.binding.revision}),true))),
        state.canCare&&h(Care,{key:state.binding.id+'-'+state.binding.revision,state,request,locked:!!(busy||dirty||state.wake?.paused)}),
        networkPanel(),
        state.canCheckMedia&&state.binding.id&&h('article',null,
          h('header',null,h('strong',null,'语音与绘图'),
            btn('检查本机服务',()=>request({action:'checkMedia',id:state.binding.id,revision:state.binding.revision}))),
          state.mediaCheck?h('div',{className:'wn-grid',role:'status'},
            h('aside',null,h('strong',null,'语音'),h('p',null,state.mediaCheck.voice)),
            h('aside',null,h('strong',null,'绘图'),h('p',null,state.mediaCheck.image))):
            h('small',null,'只检查本地配置、音色和模型列表，不生成内容，也不请求云端。')),
        editor(),
        h('header',null,h('h3',null,'可选会话'),loaded&&h('small',null,options.length+' 个匹配')),
        h('input',{placeholder:'按名称或会话 ID 筛选',value:filter,onChange:e=>search(e.target.value)}),
        ...options.map(r=>h('article',{key:r.id},h('div',null,h('b',null,r.title||r.id),
          h('small',null,(r.live?'已加载':'历史会话')+(r.created?' · '+new Date(r.created).toLocaleString():'')),
          h('small',null,r.id)),current?.id===r.id?h('strong',null,'当前'):!state.wake?.paused&&btn('选择',e=>{choose(r);e.target.closest('section').scrollIntoView({block:'start'})}))),
        loaded&&!busy&&!options.length&&h('p',null,'没有匹配的会话'),
        !state.wake?.paused&&h('aside',null,state.wake?scheduleSummary(state.wake):'预备模式 · 手机通道与主动唤醒尚未启动。'))
    }
    return {inject:['slots'],apply(ctx){
      const panel='whalenest'
      ctx.slots.inject('main',()=>ctx.slots.register({name:'main',key:panel},()=>
        h('div',{style:{height:'100%',width:'100%',minHeight:0,overflowY:'auto',padding:'10px 24px',boxSizing:'border-box'}},h(Console))))
      ctx.slots.inject('sidebar.panellist',()=>ctx.slots.register({
        name:'sidebar.panellist',id:panel,order:20,label:'微光小屋'
      },NestIcon))
      const tab='settings.plugins.tab'
      ctx.slots.inject(tab,()=>ctx.slots.register({name:tab,id:'whalenest',order:24,label:()=>'微光小屋'},Console))
      const bundle='plugins.bundle.config'
      ctx.slots.inject(bundle,()=>ctx.slots.register({name:bundle,key:'dsh-whalenest'},props=>props.view==='page'?h(Console):null))
    }}
  }
})
