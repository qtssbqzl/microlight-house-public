package home.channel;

import org.json.*;
import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static home.channel.RoomRig.*;

/** Bounded GLB 2 reader. Never dereference external URLs, run scripts or extract archives. */
final class RoomGlb {
    static final int MAX=48*1024*1024;
    interface Images {byte[] png(byte[] data)throws IOException;}
    private final ByteBuffer data;
    private final JSONObject root,vrm;
    private final JSONArray nodes;
    private final int offset,length;
    private final float[][] world;
    private final int[] parent,bones;
    private final boolean[] seen;
    private final String[] roles;
    private final RoomRig rig;
    private final boolean self;
    private final int slot;
    private final ArrayList<Piece> pieces=new ArrayList<>();
    private final ArrayList<Integer> pictures=new ArrayList<>();
    private float bottom=Float.MAX_VALUE,top=-Float.MAX_VALUE,left=Float.MAX_VALUE,right=-Float.MAX_VALUE,
        back=Float.MAX_VALUE,front=-Float.MAX_VALUE,cx,cz,scale,flip=1;
    private int vertices,indices;
    private static void require(boolean ok)throws IOException{if(!ok)throw new IOException("不支持的模型结构");}
    private static int size(JSONArray a){return a==null?0:a.length();}
    private static float val(JSONArray a,int i,int fallback)throws Exception{
        if(a==null)return fallback;
        float v=(float)a.getDouble(i);require(Float.isFinite(v));return v;
    }
    private static float[] local(JSONObject n)throws Exception{
        JSONArray m=n.optJSONArray("matrix");
        float[] a=identity();
        if(m!=null){
            require(m.length()==16);
            for(int j=0;j<12;j++)a[j]=val(m,(j%4)*4+j/4,0);
            return a;
        }
        JSONArray t=n.optJSONArray("translation"),s=n.optJSONArray("scale"),r=n.optJSONArray("rotation");
        float x=val(r,0,0),y=val(r,1,0),z=val(r,2,0),w=val(r,3,1);
        a[0]=1-2*(y*y+z*z);a[1]=2*(x*y-w*z);a[2]=2*(x*z+w*y);
        a[4]=2*(x*y+w*z);a[5]=1-2*(x*x+z*z);a[6]=2*(y*z-w*x);
        a[8]=2*(x*z-w*y);a[9]=2*(y*z+w*x);a[10]=1-2*(x*x+y*y);
        for(int j=0;j<12;j++)if(j%4==3)a[j]=val(t,j/4,0);else a[j]*=val(s,j%4,1);
        return a;
    }
    private void traverse(int i,int p,int level)throws Exception{
        require(i>=0&&i<nodes.length()&&!seen[i]&&level<80);seen[i]=true;parent[i]=p;
        JSONObject node=nodes.getJSONObject(i);
        float[] a=local(node);world[i]=p<0?a:mul(world[p],a);
        JSONArray kids=node.optJSONArray("children");
        for(int k=0;k<size(kids);k++)traverse(kids.getInt(k),i,level+1);
    }
    private JSONObject view(int i)throws Exception{
        JSONObject v=root.getJSONArray("bufferViews").getJSONObject(i);
        int start=v.optInt("byteOffset",0),bytes=v.getInt("byteLength");
        require(v.optInt("buffer",0)==0&&bytes>0&&start>=0&&start<=length-bytes&&!v.has("extensions"));
        return v;
    }
    private final class Access {
        final int n,type,stride,start,width,components;
        final boolean normalized;
        Access(int id,int count)throws Exception{
            JSONObject a=root.getJSONArray("accessors").getJSONObject(id);
            require(!a.has("sparse"));
            JSONObject v=view(a.getInt("bufferView"));
            n=a.getInt("count");type=a.getInt("componentType");normalized=a.optBoolean("normalized",false);
            String form=a.getString("type");
            components=form.equals("SCALAR")?1:form.equals("MAT4")?16:form.equals("VEC2")?2:form.equals("VEC3")?3:form.equals("VEC4")?4:0;
            width=type==5121?1:type==5123?2:type==5125||type==5126?4:0;
            int b=a.optInt("byteOffset",0);
            stride=v.optInt("byteStride",width*components);
            require(n>=1&&n<=650000&&components==count&&width>0&&b>=0&&stride>=width*components&&stride<=252&&
                b+(long)(n-1)*stride+width*components<=v.getInt("byteLength"));
            start=offset+v.optInt("byteOffset",0)+b;
        }
        int integer(int i,int k)throws IOException{
            require(i>=0&&i<n&&k>=0&&k<components&&type!=5126);
            int p=start+i*stride+k*width;
            return width==1?data.get(p)&255:width==2?data.getShort(p)&65535:data.getInt(p);
        }
        float read(int i,int k)throws IOException{
            require(i>=0&&i<n&&k>=0&&k<components);
            float v=type==5126?data.getFloat(start+i*stride+k*4):integer(i,k)/(normalized?(width==1?255f:65535f):1f);
            require(Float.isFinite(v));return v;
        }
    }
    private Access attr(JSONObject attrs,String key,int cnt)throws Exception{
        return attrs.has(key)?new Access(attrs.getInt(key),cnt):null;
    }
    private final class Piece {
        Access pos,uv,norm,joint,weight,idx;
        int n,k,texture;
        int[] refs;
        float[][] skin;
        float[] transform;
        float[] colors={1,1,1};
        float[] xyz;
        Piece(int node,JSONObject p)throws Exception{
            require(p.optInt("mode",4)==4&&!p.optBoolean("draco",false));
            JSONObject attributes=p.getJSONObject("attributes");
            pos=attr(attributes,"POSITION",3);
            require(pos!=null&&pos.type==5126);
            idx=attr(p,"indices",1);uv=attr(attributes,"TEXCOORD_0",2);norm=attr(attributes,"NORMAL",3);
            joint=attr(attributes,"JOINTS_0",4);weight=attr(attributes,"WEIGHTS_0",4);
            n=pos.n;k=idx==null?n:idx.n;
            vertices+=n;indices+=k;
            require(n>=3&&n<=65535&&k%3==0&&k>=3&&k<=600000&&vertices<=155000&&indices<=1350000);
            for(Access a:new Access[]{uv,norm,joint,weight})if(a!=null)require(a.n==n);
            transform=world[node];
            if(joint!=null&&nodes.getJSONObject(node).has("skin")){
                require(weight!=null);
                JSONObject sk=root.getJSONArray("skins").getJSONObject(nodes.getJSONObject(node).getInt("skin"));
                JSONArray joints=sk.getJSONArray("joints");
                require(joints.length()<=512);
                refs=new int[joints.length()];
                skin=new float[refs.length][];
                Access ib=attr(sk,"inverseBindMatrices",16);
                for(int j=0;j<refs.length;j++){
                    int ref=joints.getInt(j);require(ref>=0&&ref<seen.length&&seen[ref]);refs[j]=ref;
                    float[] inv=identity();
                    if(ib!=null)for(int c=0;c<12;c++)inv[c]=ib.read(j,c%4*4+c/4);
                    skin[j]=mul(world[ref],inv);
                }
            }
            JSONObject mat=p.has("material")?root.getJSONArray("materials").getJSONObject(p.getInt("material")):new JSONObject();
            JSONObject style=mat.optJSONObject("pbrMetallicRoughness");
            if(style!=null){
                JSONArray base=style.optJSONArray("baseColorFactor");
                for(int j=0;j<3;j++)colors[j]=(float)Math.pow(RoomPlan.clamp(val(base,j,1),0,1),1/2.2);
                JSONObject info=style.optJSONObject("baseColorTexture");
                if(info!=null){
                    int src=root.getJSONArray("textures").getJSONObject(info.getInt("index")).getInt("source");
                    require(uv!=null&&info.optInt("texCoord",0)==0);
                    if(!pictures.contains(src))pictures.add(src);
                    texture=pictures.indexOf(src)+1;require(texture<=16);
                }
            }
            xyz=new float[n*3];
            for(int i=0;i<n;i++){
                float x=pos.read(i,0),y=pos.read(i,1),z=pos.read(i,2);
                if(skin==null)for(int c=0;c<3;c++)xyz[i*3+c]=at(transform,c,x,y,z);
                else{
                    float total=0;
                    for(int l=0;l<4;l++){
                        int j=joint.integer(i,l);float amount=weight.read(i,l);
                        require(j>=0&&j<skin.length&&amount>=0&&amount<=1.01f);total+=amount;
                        for(int c=0;c<3;c++)xyz[i*3+c]+=at(skin[j],c,x,y,z)*amount;
                    }
                    require(total>.01f);
                    for(int c=0;c<3;c++)xyz[i*3+c]/=total;
                }
                x=xyz[3*i];y=xyz[3*i+1];z=xyz[3*i+2];
                left=Math.min(left,x);right=Math.max(right,x);bottom=Math.min(bottom,y);top=Math.max(top,y);
                back=Math.min(back,z);front=Math.max(front,z);
            }
        }
        void write(DataOutputStream out)throws Exception{
            num(out,texture,n,k);
            ByteBuffer row=ByteBuffer.allocate(n*20).order(ByteOrder.LITTLE_ENDIAN);
            int[] b=new int[4*n];float[] w=new float[4*n];
            for(int i=0;i<n;i++){
                float x=xyz[3*i]=(xyz[3*i]-cx)*scale*flip;
                float y=xyz[3*i+1]=(xyz[3*i+1]-bottom)*scale+.043f;
                float z=xyz[3*i+2]=(xyz[3*i+2]-cz)*scale*flip;
                row.putFloat(uv==null?0:uv.read(i,0));row.putFloat(uv==null?0:uv.read(i,1));
                float light=norm==null?1:RoomPlan.clamp(.91f+norm.read(i,1)*.18f+norm.read(i,2)*flip*.09f,.68f,1.05f);
                for(float v:colors)row.put((byte)Math.min(255,Math.round(v*light*255)));
                row.put((byte)255).putLong(0);
                if(slot>=0)continue;
                int fallback=estimate(x,y,z);
                float sum=0;
                if(refs!=null)for(int l=0;l<4;l++){
                    int j=refs[joint.integer(i,l)],key=bones[j];
                    b[i*4+l]=key<0?fallback:key;
                    w[i*4+l]=weight.read(i,l);sum+=w[i*4+l];
                }
                if(sum<.01f){b[i*4]=fallback;w[i*4]=1;}
                else for(int l=0;l<4;l++)w[i*4+l]/=sum;
            }
            out.write(row.array());
            if(slot>=0){
                row.clear();
                for(float v:xyz){
                    require(Float.isFinite(v)&&Math.abs(v)<3.99f);
                    row.putShort((short)Math.round(v*8192));
                }
                out.write(row.array(),0,row.position());
            }else for(float[][] frame:rig.pose){
                row.clear();
                for(int i=0;i<n;i++){
                    float x=xyz[3*i],y=xyz[3*i+1],z=xyz[3*i+2];
                    for(int axis=0;axis<3;axis++){
                        float a=0;
                        for(int l=i*4;l<i*4+4;l++)if(w[l]>0)a+=at(frame[b[l]],axis,x,y,z)*w[l];
                        require(Float.isFinite(a)&&Math.abs(a)<3.99f);
                        row.putShort((short)Math.round(a*8192));
                    }
                }
                out.write(row.array(),0,row.position());
            }
            for(int i=0;i<k;i++){
                int index=idx==null?i:idx.integer(i,0);
                require(index>=0&&index<n);
                out.writeShort(Short.reverseBytes((short)index));
            }
        }
    }
    private RoomGlb(byte[] bytes,boolean self,int slot)throws Exception{
        this.slot=slot;
        this.self=self;rig=new RoomRig(self?1.76f:1.84f);
        require(bytes.length>=32&&bytes.length<=MAX);
        data=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        require(data.getInt()==0x46546c67&&data.getInt()==2&&data.getInt()==bytes.length);
        int json=data.getInt();require(json>0&&json<4*1024*1024&&json<=bytes.length-28&&data.getInt()==0x4e4f534a);
        root=new JSONObject(new String(bytes,20,json,StandardCharsets.UTF_8));
        offset=28+json;length=data.getInt(20+json);
        require(length==bytes.length-offset&&data.getInt(24+json)==0x004e4942&&root.getJSONArray("buffers").length()==1&&
            !root.getJSONArray("buffers").getJSONObject(0).has("uri"));
        nodes=root.getJSONArray("nodes");int count=nodes.length();require(count>0&&count<=2048);
        parent=new int[count];world=new float[count][];seen=new boolean[count];
        roles=new String[count];bones=new int[count];Arrays.fill(bones,-1);
        JSONArray roots=root.getJSONArray("scenes").getJSONObject(root.optInt("scene",0)).getJSONArray("nodes");
        for(int i=0;i<roots.length();i++)traverse(roots.getInt(i),-1,0);
        JSONObject ex=root.optJSONObject("extensions");
        vrm=ex==null?null:ex.optJSONObject("VRM");
        if(vrm!=null){
            flip=-1;
            JSONArray map=vrm.getJSONObject("humanoid").getJSONArray("humanBones");
            for(int i=0;i<map.length();i++){JSONObject a=map.getJSONObject(i);roles[a.getInt("node")]=a.getString("bone");}
        }else if(ex!=null&&ex.has("VRMC_vrm")){
            JSONObject map=ex.getJSONObject("VRMC_vrm").getJSONObject("humanoid").getJSONObject("humanBones");
            for(Iterator<String> it=map.keys();it.hasNext();){
                String key=it.next();roles[map.getJSONObject(key).getInt("node")]=key;
            }
        }
        for(int i=0;i<count;i++)if(seen[i]&&nodes.getJSONObject(i).has("mesh")){
            JSONArray ps=root.getJSONArray("meshes").getJSONObject(nodes.getJSONObject(i).getInt("mesh")).getJSONArray("primitives");
            for(int j=0;j<ps.length();j++){
                require(pieces.size()<128);pieces.add(new Piece(i,ps.getJSONObject(j)));
            }
        }
        float h=top-bottom;
        if(slot>=0){
            float[] bounds=RoomPlan.SPEC[RoomPlan.CUSTOM+slot];
            float w=right-left,d=front-back;
            require(!pieces.isEmpty()&&Float.isFinite(w+h+d)&&Math.max(w,Math.max(h,d))>.001f);
            scale=Math.min(bounds[0]/Math.max(w,.0001f),Math.min((bounds[2]-.05f)/Math.max(h,.0001f),bounds[1]/Math.max(d,.0001f)));
            cx=(left+right)*.5f;cz=(back+front)*.5f;
            return;
        }
        require(!pieces.isEmpty()&&Float.isFinite(h)&&h>.001f&&right-left<=h*2&&front-back<=h*2);
        scale=rig.scale*1.8f/h;cx=(left+right)*.5f;cz=(back+front)*.5f;
        for(int i=0;i<count;i++)if(seen[i]){
            if(roles[i]==null)roles[i]=nodes.getJSONObject(i).optString("name","");
            roles[i]=roles[i].toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]","");
            if(roles[i].endsWith("hips")){cx=world[i][3];cz=world[i][11];}
        }
        for(int i=0;i<count;i++)if(seen[i]){
            float[] m=world[i];
            float[] pivot={(m[3]-cx)*scale*flip,(m[7]-bottom)*scale+.043f,(m[11]-cz)*scale*flip};
            String r=roles[i].replace("left","").replace("right","").replace("mixamorig","");
            int d=pivot[0]<0?6:0;
            int key=r.equals("hips")?HIPS:r.equals("spine")||r.equals("chest")?CHEST:r.equals("head")||r.equals("neck")?HEAD:
                r.matches("(arm|upperarm)[lr]?")?ARM+d:r.matches("(forearm|lowerarm)[lr]?")?ELBOW+d:
                r.matches("hand[lr]?")?HAND+d:r.matches("(thigh|upperleg|upleg)[lr]?")?THIGH+d:
                r.matches("(lowerleg|leg|shin)[lr]?")?KNEE+d:r.matches("foot[lr]?")?FOOT+d:-1;
            bones[i]=key;
            if(key>=0&&(rig.joint[key]==null||r.equals("neck")||r.equals("spine")))rig.joint[key]=pivot;
        }
        for(int i=0;i<count;i++)if(seen[i]&&bones[i]<0){
            int j=parent[i];while(j>=0&&bones[j]<0)j=parent[j];
            if(j>=0)bones[i]=bones[j];
        }
        rig.build(self);
    }
    private int estimate(float x,float y,float z){
        int d=x<0?6:0;
        y/=rig.scale;x=Math.abs(x)/rig.scale;
        return y>1.48f?HEAD:y>.82f&&x>.245f?(y>1.14f?ARM:ELBOW)+d:y>1.05f?CHEST:
            y>.85f?HIPS:(y>.52f?THIGH:y>.17f?KNEE:FOOT)+d;
    }
    private static void num(DataOutputStream out,int... args)throws IOException{
        for(int v:args)out.writeInt(Integer.reverseBytes(v));
    }
    private void write(OutputStream file,Images images)throws Exception{
        DataOutputStream out=new DataOutputStream(new BufferedOutputStream(file,65536));
        if(slot>=0){out.writeBytes("MHF1");num(out,pictures.size(),pieces.size());}
        else {out.writeBytes("MHA4");num(out,IDLE,WAVE,pictures.size(),pieces.size(),WALK,SIT,HUG);}
        int budget=(slot>=0?16:64)*1024*1024-vertices*(20+(slot>=0?1:FRAMES)*6)-indices*2;
        require(budget>=0);
        for(int id:pictures){
            JSONObject image=root.getJSONArray("images").getJSONObject(id);
            require(!image.has("uri"));
            JSONObject view=view(image.getInt("bufferView"));
            int start=offset+view.optInt("byteOffset",0),len=view.getInt("byteLength");
            require(len<=20*1024*1024);
            byte[] png=images.png(Arrays.copyOfRange(data.array(),start,start+len));budget-=png.length;
            require(budget>=0&&png.length>=24&&png.length<=24*1024*1024&&png[0]==(byte)137);
            num(out,png.length);out.write(png);
        }
        for(Piece p:pieces)p.write(out);
        out.flush();
    }
    static void convert(byte[] source,boolean self,OutputStream target,Images images)throws Exception{
        new RoomGlb(source,self,-1).write(target,images);
    }
    static void inspectFurniture(byte[] source,int slot)throws Exception{
        new RoomGlb(source,false,slot);
    }
    static void furniture(byte[] source,int slot,OutputStream target,Images images)throws Exception{
        require(slot>=0&&slot<4&&source.length<=24*1024*1024);
        new RoomGlb(source,false,slot).write(target,images);
    }
}
