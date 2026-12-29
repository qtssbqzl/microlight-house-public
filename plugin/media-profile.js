import {readFileSync} from 'node:fs'
import {join} from 'node:path'
import {homedir} from 'node:os'

export function mediaProfile(config){
  if(config?.privateProfile!==true)return config
  const referenceDir=join(homedir(),'.whalenest','media')
  const data=JSON.parse(readFileSync(join(referenceDir,'profile.json'),'utf8'))
  if(config.voiceOnly===true)return {voice:data.voice}
  return {voice:data.voice,image:data.image&&{...data.image,referenceDir,singleOnly:config.singleOnly===true}}
}
export function bailianKey(){
  return process.env.WN_QWEN_API_KEY?.trim()
}
