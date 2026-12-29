import path from 'node:path'
import {execFileSync} from 'node:child_process'

// Desktop transition only. Look at the local TCP table without connecting to
// the previous service, probing credentials, or terminating other processes.
function readTable(){
  if(process.platform!=='win32')throw Error('不支持的桌面系统')
  return execFileSync(path.join(process.env.SystemRoot,'System32','netstat.exe'),['-an'],
    {windowsHide:true,encoding:'utf8',timeout:2000,maxBuffer:4*1024*1024})
}
export function checkLegacy(read=readTable){
  let ports
  try{
    ports=read().split(/\r?\n/).flatMap(line=>{
      const m=/^\s*TCP\s+\S+:(\d+)\s+(?:0\.0\.0\.0|\[::\]):0\s+\S+/.exec(line)
      return m?[Number(m[1])]:[]
    })
    if(!ports.length)throw Error()
  }catch{
    throw Object.assign(Error('无法确认旧服务状态，已暂停投递'),{code:'WN_CHECK',status:503})
  }
  if(ports.some(port=>[3100,3101,3102].includes(port)))
    throw Object.assign(Error('旧服务端口仍在监听，已暂停投递'),{code:'WN_LEGACY',status:503})
}
