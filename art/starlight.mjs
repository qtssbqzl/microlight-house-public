// A small lantern for the pack tutorial, made from rings and an extruded star.
import {writeFileSync,mkdirSync} from 'node:fs'
import path from 'node:path'
const folder=process.argv[2]??'dist/starlight'
mkdirSync(folder,{recursive:true})
const sets=[[],[],[],[],[]]
const add=(k,a,b,c)=>sets[k].push(...a,...b,...c)
const ring=(x,z,y0,y1,r0,r1,k,n=12)=>{
  const pt=(i,r,y)=>[x+r*Math.sin(i*2*Math.PI/n),y,z+r*Math.cos(i*2*Math.PI/n)]
  for(let i=0;i<n;i++){
    const a=pt(i,r0,y0),b=pt(i+1,r0,y0),c=pt(i+1,r1,y1),d=pt(i,r1,y1)
    add(k,a,b,c);add(k,a,c,d);add(k,a,[x,y0,z],b);add(k,d,c,[x,y1,z])
  }
}
ring(0,0,0,.08,.38,.37,0)
ring(0,0,.08,.12,.37,.31,1)
ring(0,0,.12,.17,.33,.31,2)
ring(0,0,.17,.69,.29,.29,3)
ring(0,0,.69,.74,.36,.36,1)
ring(0,0,.74,.98,.37,.065,0)
ring(0,0,.98,1.06,.09,.04,2)
for(let i=0;i<6;i++){
  const a=(i+.5)*Math.PI/3
  ring(.312*Math.sin(a),.312*Math.cos(a),.17,.69,.027,.021,0,8)
}
for(let j=0;j<6;j++){
  const theta=j*Math.PI/3
  const world=(x,y,z)=>[Math.cos(theta)*x+Math.sin(theta)*z,y,Math.cos(theta)*z-Math.sin(theta)*x]
  const point=(i,z)=>{
    const r=i%2===0?.147:.069
    return world(Math.sin(i*Math.PI/5)*r,.434+Math.cos(i*Math.PI/5)*r,z)
  }
  for(let i=0;i<10;i++){
    add(4,point(i,.31),world(0,.434,.352),point(i+1,.31))
    add(1,point(i,.31),point(i+1,.31),point(i+1,.29))
    add(1,point(i,.31),point(i+1,.29),point(i,.29))
  }
}
const colors=['413564','d1975a','8d739e','ffeca2','ffaf42']
const materials=colors.map(hex=>({doubleSided:true,pbrMetallicRoughness:{
  baseColorFactor:[...hex.match(/../g).map(t=>(parseInt(t,16)/255)**2.2),1],metallicFactor:0}}))
const buffers=[],accessors=[],bufferViews=[]
let length=0
const primitives=sets.map((list,i)=>{
  const bytes=Buffer.from(new Float32Array(list).buffer)
  buffers.push(bytes)
  bufferViews.push({buffer:0,byteOffset:length,byteLength:bytes.length})
  length+=bytes.length
  const min=[10,10,10],max=[-10,-10,-10]
  list.forEach((x,k)=>{min[k%3]=Math.min(x,min[k%3]);max[k%3]=Math.max(x,max[k%3])})
  accessors.push({componentType:5126,bufferView:i,type:'VEC3',count:list.length/3,min,max})
  return {attributes:{POSITION:i},material:i}
})
const gltf={asset:{version:'2.0'},scene:0,scenes:[{nodes:[0]}],nodes:[{mesh:0}],
  meshes:[{primitives}],materials,accessors,bufferViews,buffers:[{byteLength:length}]}
const json=JSON.stringify(gltf)
const body=Buffer.from(json.padEnd(Math.ceil(json.length/4)*4))
const header=Buffer.alloc(20),bin=Buffer.alloc(8)
;[0x46546c67,2,28+body.length+length,body.length,0x4e4f534a].forEach((n,i)=>header.writeUInt32LE(n,i*4))
bin.writeUInt32LE(length);bin.writeUInt32LE(0x004e4942,4)
writeFileSync(path.join(folder,'furniture.glb'),Buffer.concat([header,body,bin,...buffers]))
writeFileSync(path.join(folder,'pack.json'),JSON.stringify({
  version:1,name:'星夜灯亭',author:'MicroLight House contributors',license:'PolyForm-Noncommercial-1.0.0, see project LICENSE',slot:0,
  theme:['#644386','#F5F1FC','#E8DBFF','#F4DEEF','#302047','#645077'],
  bubble:{start:'#FFF8DE',end:'#F2E4FF',border:'#A989C0',ink:'#482860',radius:21}
},null,2))
