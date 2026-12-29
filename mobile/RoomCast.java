package home.channel;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.opengl.GLUtils;
import static android.opengl.GLES20.*;
import java.io.IOException;
import java.io.InputStream;
import java.io.FileInputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;

/** GL-thread-only resources. The two adjacent pose streams share one immutable VBO. */
final class RoomCast {
    private static final String VS=
        "attribute vec3 poseA,poseB,eyelids,restA,restB; attribute vec2 uv; attribute vec4 shade;\n"+
        "attribute vec2 rig; uniform vec3 springs, dye, lag;\n"+
        "uniform mat4 vp; uniform vec4 base; uniform vec3 motion; uniform vec2 fade,resting;\n"+
        "varying mediump vec2 st; varying mediump vec3 tint;\n"+
        "void main(){ vec3 q=mix(poseA,poseB,motion.x); if(fade.y<1.0)q=mix(mix(restA,restB,fade.x),q,fade.y); vec3 p=(q+eyelids*motion.y)/8192.0;\n"+
        "float a=rig.y<1.5?springs.x:rig.y<2.5?springs.y:springs.z; float r=a*(rig.x/255.0);"+
        "float cs=cos(r),sn=sin(r);vec2 q2=p.xy-vec2(0.,rig.y<1.5?1.54:1.0);"+
        "p.xy+=vec2(dot(q2,vec2(cs-1.,-sn)),dot(q2,vec2(sn,cs-1.)));float drag=rig.y<1.5?lag.x:rig.y<2.5?lag.y:lag.z;"+
        "float drape=drag*rig.x/255.; p.z+=drape*(rig.y<1.5?.39:.26);p.y+=abs(drape)*.07;"+
        "if(rig.y>.5&&rig.y<1.5&&drape>0.0&&p.z<0.0&&p.y>0.91){float b=clamp(1.-abs(p.x)/.235,0.,1.);p.z-=min(.39*drape,max(0.,p.z+.16*b));}"+
        "if(rig.y>2.5)p.y+=.09*abs(r);"+
        "p.yz=vec2(1.175,0.)+vec2(dot(p.yz-vec2(1.175,0.),resting),dot(p.zy-vec2(0.,1.175),vec2(resting.x,-resting.y)))-vec2(0.,.225*resting.y);"+
        "vec2 xz=base.xy+vec2(dot(p.xz,base.zw),dot(p.zx,vec2(base.z,-base.w)));\n"+
        "gl_Position=vp*vec4(xz.x,p.y,xz.y,1.0); st=uv;\n"+
        "tint=shade.rgb*(abs(rig.y-2.)<.1?dye:vec3(1.))*mix(vec3(1.0),vec3(.75,.81,.98),motion.z); }";
    private static final String FS=
        "precision mediump float; uniform sampler2D atlas; varying mediump vec2 st; varying mediump vec3 tint;\n"+
        "void main(){ vec4 color=texture2D(atlas,st); if(color.a<.375)discard;\n"+
        "gl_FragColor=vec4(tint*color.rgb,1.0); }";
    private static final class Part {
        final int[] buffers=new int[2];
        int texture,n,k;
    }
    private static final class Model implements RoomActor.Sink {
        final ArrayList<Part> parts=new ArrayList<>();
        final int[] textures=new int[17];
        RoomActor actor;
        final RoomRig.Springs swings=new RoomRig.Springs();
        RoomStyle style;
        boolean dressed;
        int pixels;
        void upload(int id,Bitmap bitmap)throws IOException{
            try{
                int w=bitmap.getWidth(),h=bitmap.getHeight();
                pixels+=w*h;
                if(pixels>8*1024*1024)throw new IOException("Texture budget exceeded");
                glGenTextures(1,textures,id);
                glBindTexture(GL_TEXTURE_2D,textures[id]);
                int wrap=((w&(w-1))|(h&(h-1)))==0?GL_REPEAT:GL_CLAMP_TO_EDGE;
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,wrap);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,wrap);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
                GLUtils.texImage2D(GL_TEXTURE_2D,0,bitmap,0);
                check();
            }finally{bitmap.recycle();}
        }
        public void texture(int id,byte[] png)throws IOException{
            BitmapFactory.Options opt=new BitmapFactory.Options();
            opt.inJustDecodeBounds=true;
            BitmapFactory.decodeByteArray(png,0,png.length,opt);
            int size=Math.max(opt.outWidth,opt.outHeight);
            if(size>8192||Math.min(opt.outWidth,opt.outHeight)<1)throw new IOException("Bad dimensions");
            opt.inJustDecodeBounds=false;opt.inSampleSize=1;opt.inPremultiplied=false;
            while(size>1024*opt.inSampleSize)opt.inSampleSize*=2;
            Bitmap bitmap=BitmapFactory.decodeByteArray(png,0,png.length,opt);
            if(bitmap==null)throw new IOException("Image decode failed");
            upload(id,bitmap);
        }
        public void mesh(RoomActor actor,int texture,int n,ByteBuffer geometry,ByteBuffer indices)throws IOException{
            if(!dressed)style.fit(actor,texture,n,geometry);
            if(texture==0&&textures[0]==0){
                Bitmap white=Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888);
                white.eraseColor(0xffffffff);upload(0,white);
            }
            Part p=new Part();parts.add(p);p.n=n;p.k=indices.remaining()/2;p.texture=textures[texture];
            glGenBuffers(2,p.buffers,0);
            buffer(GL_ARRAY_BUFFER,p.buffers[0],geometry);
            buffer(GL_ELEMENT_ARRAY_BUFFER,p.buffers[1],indices);
        }
        private void buffer(int target,int id,ByteBuffer bytes)throws IOException{
            ByteBuffer direct=ByteBuffer.allocateDirect(bytes.remaining());
            direct.put(bytes);direct.flip();
            glBindBuffer(target,id);glBufferData(target,direct.remaining(),direct,GL_STATIC_DRAW);
            check();
        }
        void release(){
            for(Part p:parts)glDeleteBuffers(2,p.buffers,0);
            glDeleteTextures(textures.length,textures,0);
        }
    }
    private static void check()throws IOException{
        if(glGetError()!=GL_NO_ERROR)throw new IOException("Model upload failed");
    }
    private final Model[] models={new Model(),new Model(),new Model(),new Model(),new Model(),new Model()};
    private int program,vp,base,motion,fade;
    private int springs,dye,lag;
    boolean has(int who){return models[who].actor!=null;}
    void load(AssetManager assets,RoomModels selection,boolean full)throws IOException{
        program=RoomGL.link(VS,FS,"poseA","poseB","eyelids","uv","shade","restA","restB","rig");
        lag=glGetUniformLocation(program,"lag");springs=glGetUniformLocation(program,"springs");dye=glGetUniformLocation(program,"dye");
        vp=glGetUniformLocation(program,"vp");base=glGetUniformLocation(program,"base");
        motion=glGetUniformLocation(program,"motion");fade=glGetUniformLocation(program,"fade");
        glUseProgram(program);glUniform1i(glGetUniformLocation(program,"atlas"),0);
        for(int i=0;i<models.length;i++){
            if(i>=2){
                java.io.File prop=selection.props[i-2];
                if(prop!=null){
                    Model m=models[i];
                    m.dressed=true;
                    try(InputStream source=new FileInputStream(prop)){
                        m.actor=RoomActor.read(source,m,true);
                    }catch(IOException|RuntimeException bad){
                        m.release();models[i]=new Model();
                        android.util.Log.w("RoomCast","Furniture unavailable",bad);
                    }
                }
                continue;
            }
            if(!full)continue;
            boolean custom=selection.override[i]!=null;
            if(!custom&&!selection.hasBundled(i))continue;
            Model m=models[i];m.style=new RoomStyle(i==1,custom);
            try(InputStream file=custom?new FileInputStream(selection.override[i]):assets.open(RoomActor.PEER_MODEL,AssetManager.ACCESS_STREAMING)){
                m.actor=RoomActor.read(file,m);
                m.dressed=true;
                m.style.dress(m.actor,selection.outfit[i],m);
            }
        }
        check();
    }
    void release(){
        for(Model m:models)m.release();
        if(program!=0)glDeleteProgram(program);
    }
    void draw(RoomGL.Frame state,float[] matrix){
        glUseProgram(program);glUniformMatrix4fv(vp,1,false,matrix,0);
        glEnableVertexAttribArray(4);glEnableVertexAttribArray(7);
        int recline=glGetUniformLocation(program,"resting");
        for(int i=0;i<models.length;i++){
            Model model=models[i];if(model.actor==null)continue;
            int id=i>=2?RoomPlan.CUSTOM+i-2:i==0?RoomPlan.FIGURE:RoomPlan.SELF;
            if(state.items[id]==null)continue;
            RoomPlan.Place p=state.items[id];double angle=Math.toRadians(p.angle(id));
            glUniform4f(base,p.x,p.z,(float)Math.cos(angle),(float)Math.sin(angle));
            if(i>=2){
                glUniform3f(lag,0,0,0);glUniform3f(springs,0,0,0);glUniform3f(dye,1,1,1);
                glUniform2f(recline,1,0);glUniform2f(fade,0,1);glUniform3f(motion,0,0,state.light);
                drawParts(model,new RoomActor.Sample(0,0,0),null,1);
                continue;
            }
            float elapsed=i==0?state.greeting:state.curtsy;
            float stride=i==0?state.stride:state.myStride;
            model.swings.step(android.os.SystemClock.uptimeMillis(),p.angle(id),stride,state.models.physics&&state.animate,
                p.x,p.z,i==0?state.seat:state.mySeat,Math.max(state.hug,state.amount));
            glUniform3fv(lag,1,model.swings.lag,0);
            glUniform3fv(springs,1,model.swings.angle,0);
            switch(state.models.outfit[i]){
                case 1:glUniform3f(dye,1.27f,.71f,.76f);break;
                case 2:glUniform3f(dye,.81f,.86f,1.31f);break;
                case 3:glUniform3f(dye,.67f,1.23f,1.05f);break;
                default:glUniform3f(dye,1,1,1);
            }
            boolean moving=stride>=0||state.mySeat>0;
            RoomActor.Sample f=i==0?model.actor.posture(state.time,stride,state.seat,elapsed):moving?
                model.actor.posture(state.time,stride,state.mySeat,-1):model.actor.sample(true,state.time,elapsed);
            RoomActor.Sample rest=i==0?model.actor.posture(state.time,-1,state.seat,-1):model.actor.sample(true,state.time,-1);
            float t=elapsed<0?1:RoomPlan.clamp(Math.min(elapsed,RoomActor.duration(i==1)-elapsed)/.22f,0,1);
            if(state.hug>0&&model.actor.hug>0){
                f=model.actor.embrace(state.hug,state.contactTime);
                t=RoomPlan.clamp(state.hug/.16f,0,1);
            }
            int kind=state.clip;
            float weight=state.amount;
            if(kind==RoomMotion.STUDY||kind>=7||kind==RoomMotion.REST&&!state.bothRest){
                if(state.soloMine!=(i==1))kind=-1;
            }
            if(kind<0&&elapsed<0&&state.hug==0&&!moving&&(i!=0||state.seat==0)){
                float look=i==0?state.peerGaze:state.selfGaze;
                if(Math.abs(look)>.01f){kind=look<0?7:8;weight=Math.abs(look);}
            }
            RoomActor.Sample extra=model.actor.gesture(kind,stride,state.contactTime);
            if(extra!=null){f=extra;t=weight;}
            double theta=kind==RoomMotion.REST?weight*Math.PI*.5:0;
            glUniform2f(recline,(float)Math.cos(theta),(float)Math.sin(theta));
            glUniform2f(fade,rest.blend,t*t*(3-2*t));
            if(t<1){glEnableVertexAttribArray(5);glEnableVertexAttribArray(6);}
            float phase=(state.time+(i==0?0:1.4f))%(i==0?4.3f:3.8f);
            float blink=Math.max(0,1-Math.abs(phase-3.1f)/.125f);
            if(kind==RoomMotion.REST||kind==RoomMotion.LEAN||kind==RoomMotion.PAT&&i==1)
                blink=Math.max(blink,RoomPlan.clamp((weight-.64f)*3,0,1));
            float eyelids=Math.max(blink,RoomPlan.clamp((state.hug-.68f)*3.125f,0,1));
            if(state.expression!=0)eyelids=state.expression==2||state.expression==i+3?1:0;
            glUniform3f(motion,f.blend,eyelids,state.light);
            drawParts(model,f,rest,t);
            if(t<1){glDisableVertexAttribArray(5);glDisableVertexAttribArray(6);}
        }
        glDisableVertexAttribArray(4);glDisableVertexAttribArray(7);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,0);
    }
    private void drawParts(Model model,RoomActor.Sample f,RoomActor.Sample rest,float t){
            for(Part part:model.parts){
                glBindTexture(GL_TEXTURE_2D,part.texture);
                glBindBuffer(GL_ARRAY_BUFFER,part.buffers[0]);
                glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,part.buffers[1]);
                glVertexAttribPointer(7,2,GL_UNSIGNED_BYTE,false,RoomActor.STRIDE,18);
                glVertexAttribPointer(0,3,GL_SHORT,false,6,f.offset(part.n,false));
                glVertexAttribPointer(1,3,GL_SHORT,false,6,f.offset(part.n,true));
                glVertexAttribPointer(2,3,GL_SHORT,false,RoomActor.STRIDE,12);
                glVertexAttribPointer(3,2,GL_FLOAT,false,RoomActor.STRIDE,0);
                glVertexAttribPointer(4,4,GL_UNSIGNED_BYTE,true,RoomActor.STRIDE,8);
                if(t<1){
                    glVertexAttribPointer(5,3,GL_SHORT,false,6,rest.offset(part.n,false));
                    glVertexAttribPointer(6,3,GL_SHORT,false,6,rest.offset(part.n,true));
                }
                glDrawElements(GL_TRIANGLES,part.k,GL_UNSIGNED_SHORT,0);
            }
    }
}
