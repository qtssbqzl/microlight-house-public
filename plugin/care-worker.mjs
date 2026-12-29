import {parentPort,workerData} from 'node:worker_threads'
import {vault} from './vault.js'
const {dir,id,revision,action,key}=workerData
try{
  const data=vault(dir,id,revision).run(action,key)
  parentPort.postMessage({ok:true,data})
}catch(e){
  const retry=/正在更新|尚未投递|仍被占用|locked|busy/i.test(e.message)
  parentPort.postMessage({ok:false,retry,reason:retry?'资料仍在更新，请稍后重试':'未通过校验或无法写入，请检查存储空间、目录和快照完整性'})
}
