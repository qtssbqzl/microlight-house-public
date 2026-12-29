import {backup,restore} from './snapshot.js'

// One controller owns both independent channel lifetimes. Nothing here starts
// a desktop session, edits credentials or stops a service owned by another app.
export function changeover({initial,parent,open,lockRoot}){
  let current=initial,pending=false
  async function move(nextId){
    if(pending||!current)throw Error('另一项切换正在进行，或没有可用通道')
    pending=true
    const before=current
    try{
      await before.server.retire()
      current=null
      try{
        const checkpoint=backup(before.dir,parent,lockRoot)
        const staged=restore(checkpoint.dir,parent,nextId)
        // open must return a listening, ready channel or close it before rejecting.
        current=await open(staged.dir)
        return {checkpoint,staged}
      }catch(error){
        try{current=await open(before.dir)}
        catch(recovery){throw new AggregateError([error,recovery],'切换及恢复失败，已停止调度并保留原目录')}
        throw error
      }
    }finally{pending=false}
  }
  return {move,current:()=>current}
}
