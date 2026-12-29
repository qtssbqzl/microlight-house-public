import {randomInt} from 'node:crypto'

const cells='ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_'+Array.from({length:161},(_,i)=>String.fromCharCode(0x3440+i)).join('')
const invalid=()=>{throw Object.assign(Error('棋局已更新、已结束或落子无效，请查看最新卡片'),{status:409})}
export const games=['五子棋','井字棋','重力四连','反井棋']
export const invitations=[...games,'猜拳','掷骰子'].map(name=>'邀请'+name)
export const extras=[...invitations,'偷看','草莓','奶茶','蛋糕','小鱼干','鲜花','玩偶','小纸条','惊喜卡','点歌','心情','签名',
  '真心话','大冒险','默契挑战','你画我猜','故事接龙','谁更了解谁','猜拳·石头','猜拳·剪刀','猜拳·布','掷骰子']
export function parseBoard(action){
  if(typeof action!=='string')return
  const [game,id,moves,...rest]=action.split(':')
  if(!games.includes(game))return
  const big=game==='五子棋'&&id?.startsWith('v')
  const width=big?15:game==='五子棋'?8:game==='重力四连'?7:game==='反井棋'?4:3,goal=width>=8?5:width===7?4:3
  if(rest.length||!/^\d{1,10}$/.test(big?id.slice(1):id)||!moves||moves.length>width*width)invalid()
  const board=Array(width*width).fill(0)
  let end=false
  for(let i=0;i<moves.length;i++){
    const n=cells.indexOf(moves[i]),who=i%2+1
    if(end||board[n]!==0||width===7&&board[n+7]===0)invalid()
    board[n]=who
    for(const [x,y] of [[1,0],[0,1],[1,1],[1,-1]]){
      let line=1
      for(const sign of [-1,1]){
        let col=n%width,row=Math.floor(n/width)
        for(;;){
          col+=sign*x;row+=sign*y
          if(col<0||col>=width||row<0||row>=width||board[row*width+col]!==who)break
          line++
        }
      }
      if(line>=goal)end=true
    }
  }
  end ||= moves.length===board.length
  const legal=board.flatMap((v,i)=>v||end||width===7&&board[i+7]===0?[]:[i+1])
  return {game,id,moves,width,board,end,legal}
}
function last(events,game){return events.findLast(e=>e.action?.startsWith(game+':'))}
export function incoming(events,seq,action){
  const b=parseBoard(action)
  if(!b)return {action:action==='掷骰子'?'掷骰子·'+randomInt(1,7):action}
  const {game,id,moves,board,width,end,legal}=b
  if(moves.length===1){
    if(id!=='0'&&id!=='v0')invalid()
  }else{
    const prior=last(events,game)
    if(prior?.kind!=='agent'||prior.action!==game+':'+id+':'+moves.slice(0,-1))invalid()
  }
  const rule=width===7?'选列后自然落底，连四胜，直接选 legal 中的落点。':width===4?'先连三子的一方输。':width>=8?'先连五子胜。':'先连三子胜。'
  const grid=width===15?Array.from({length:width},(_,i)=>board.slice(width*i,width*i+width).join('')):board
  return {action:game+':'+(id==='v0'?'v'+seq:id==='0'?seq:id)+':'+moves,play:{game,width,board:grid,legal,end,
    rule:rule+'从左上角按行编号，1 开始。0 空位，1 对方，2 你。未结束可用 interaction_perform，action 填游戏名，move 填 legal 中的位置，可附正文。'}}
}
export function response(events,requestId,action,move){
  const original=events.findLast(e=>e.kind==='user'&&e.requestId===requestId)
  if(games.includes(action)){
    const b=parseBoard(original?.action)
    if(!b||b.game!==action||b.end||last(events,action)!==original||!Number.isInteger(move)||!b.legal.includes(move))invalid()
    return original.action+cells[move-1]
  }
  if(move!==undefined)invalid()
  if(action==='掷骰子')return (original?.action?.startsWith('掷骰子·')?original.action:'掷骰子')+'·'+randomInt(1,7)
  if(action?.startsWith('猜拳·')&&original?.action?.startsWith('猜拳·'))return original.action+'·'+action.slice(3)
  return action
}
