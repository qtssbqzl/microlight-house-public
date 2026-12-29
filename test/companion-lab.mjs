import {install} from '../plugin/companion.js'
import fs from 'node:fs'
import path from 'node:path'
export const name='microlight-lab-companion'
export const inject=['tools','systemPrompt']
export function apply(ctx){
  const dir=process.env.WN_LAB
  if(!dir||dir!==process.env.DSH_HOME||!fs.existsSync(path.join(dir,'sandbox.only')))throw Error('test only')
  install(ctx,dir)
}
