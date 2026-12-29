import {backup,restore,verify} from './plugin/snapshot.js'

const [cmd,...args]=process.argv.slice(2)
try{
  let result
  if(cmd==='rehearse'&&!args.length){
    const {rehearse}=await import('./test/migration-lab.mjs')
    result=await rehearse()
  }else if(cmd==='import-books'&&args.length===3){
    const {importBooks}=await import('./import-books.mjs')
    result=importBooks(...args)
  }else if(cmd==='audit-chat'&&args.length===2){
    const {auditChat}=await import('./import-chat.mjs')
    result=auditChat(...args)
  }else if(['import-chat','import-all'].includes(cmd)&&(args.length===3||args.length===4&&args[3]==='--allow-missing')){
    const {importChat}=await import('./import-chat.mjs')
    result=importChat(args[0],args[1],args[2],{books:cmd==='import-all',allowMissing:args.length===4})
  }else if(cmd==='backup'&&args.length===2)result=backup(...args)
  else if(cmd==='verify'&&args.length===1)result=verify(...args)
  else if(cmd==='restore'&&args.length===3)result=restore(...args)
  else throw Error('用法见 迁移演练.md')
  console.log(JSON.stringify(result,null,2))
}catch(e){
  const reason=e instanceof SyntaxError?'JSON 解析失败':e.code||e.message
  console.error('未完成，请检查输入或存档。'+reason)
  process.exitCode=1
}
