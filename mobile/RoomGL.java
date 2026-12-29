package home.channel;

import android.opengl.GLSurfaceView;
import android.content.res.AssetManager;
import static android.opengl.GLES20.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.egl.EGLDisplay;
import javax.microedition.khronos.egl.EGL10;
import javax.microedition.khronos.opengles.GL10;

/** On-demand ES 2 renderer. Only immutable snapshots cross the GL thread boundary. */
final class RoomGL implements GLSurfaceView.Renderer {
    static final class Frame {
        final RoomPlan.Camera camera;
        final RoomPlan.Place[] items;
        final int selected,animated;
        final boolean blocked,blink;
        final float light,lift,time,greeting,curtsy,stride,seat,hug;
        final boolean full,animate;
        final RoomModels models;
        final RoomDay.Details details;
        final int clip,held,expression;
        final boolean soloMine,bothRest;
        final float contactTime,myStride,mySeat,amount,peerGaze,selfGaze;
        Frame(RoomPlan.Camera c,RoomPlan.Place[] p,int selected,boolean blocked,float light,boolean blink,int animated,float lift,
              boolean full,float time,float greeting,float curtsy,float stride,float seat,float hug,RoomMotion motion,RoomDay.Details details,RoomModels models,boolean animate,int expression){
            this.expression=expression;
            this.models=models;this.animate=animate;contactTime=motion.contactTime;
            this.details=details;
            held="tea".equals(motion.action)?RoomScene.CUP:
                "read".equals(motion.action)||"desk".equals(motion.action)?RoomScene.BOOK:-1;
            this.myStride=motion.myStride;this.mySeat=motion.mySeat;clip=motion.clip;amount=motion.amount;
            soloMine=motion.soloMine;bothRest="sleep".equals(motion.action);peerGaze=motion.gaze(p,false,time);selfGaze=motion.gaze(p,true,time);
            this.hug=hug;
            this.stride=stride;this.seat=seat;
            this.full=full;this.time=time;this.greeting=greeting;this.curtsy=curtsy;
            this.camera=c;items=p;this.selected=selected;this.blocked=blocked;
            this.light=light;this.blink=blink;this.animated=animated;this.lift=lift;
        }
    }
    static final class Config implements GLSurfaceView.EGLConfigChooser {
        public EGLConfig chooseConfig(EGL10 egl,EGLDisplay display){
            for(int samples:new int[]{4,2,0})for(int bits:new int[]{24,16}){
                int[] attrs={EGL10.EGL_RENDERABLE_TYPE,4,EGL10.EGL_SURFACE_TYPE,EGL10.EGL_WINDOW_BIT,
                    EGL10.EGL_DEPTH_SIZE,bits,EGL10.EGL_RED_SIZE,8,EGL10.EGL_GREEN_SIZE,8,EGL10.EGL_BLUE_SIZE,8,
                    EGL10.EGL_SAMPLE_BUFFERS,samples==0?0:1,EGL10.EGL_SAMPLES,samples,EGL10.EGL_NONE};
                int[] count=new int[1];EGLConfig[] result=new EGLConfig[1];
                if(egl.eglChooseConfig(display,attrs,result,1,count)&&count[0]>0)return result[0];
            }
            int[] spec={EGL10.EGL_RENDERABLE_TYPE,4,EGL10.EGL_SURFACE_TYPE,EGL10.EGL_WINDOW_BIT,
                EGL10.EGL_DEPTH_SIZE,16,EGL10.EGL_NONE};
            EGLConfig[] configs=new EGLConfig[1];
            egl.eglChooseConfig(display,spec,configs,1,new int[1]);
            return configs[0];
        }
    }
    private static final String VS=
        "attribute vec3 p,dayColor,nightColor; attribute float opacity;\n"+
        "uniform mat4 vp; uniform vec3 base,lamp; uniform vec4 axes; uniform float night; uniform vec2 dial; uniform float clouds; uniform vec4 season;\n"+
        "varying mediump vec4 tint; varying mediump vec3 delta;\n"+
        "void main(){ vec3 q=vec3(p.x*dial.x-p.y*dial.y,p.x*dial.y+p.y*dial.x,p.z); vec3 world=base+vec3(dot(axes.xy,q.xz),q.y,dot(axes.zw,q.xz));\n"+
        "gl_Position=vp*vec4(world,1.0); delta=world-lamp;\n"+
        "tint=vec4(mix(dayColor,nightColor,night)*mix(vec3(1.),vec3(.82,.89,.97),clouds)*season.rgb,opacity);"+
        "tint.rgb=mix(tint.rgb, mix(vec3(.82,.88,.92),vec3(.23,.30,.42),night),season.w*clamp(.54-.08*(world.x+world.z),.08,1.)); }";
    private static final String FS=
        "precision mediump float; varying mediump vec4 tint; varying mediump vec3 delta; uniform float glow;\n"+
        "void main(){ float f=glow/(1.0+dot(delta,delta));\n"+
        "gl_FragColor=vec4(tint.rgb+vec3(1.,.46,.12)*f,tint.a); }";
    private static final int STEP=RoomScene.STRIDE*4;
    private static final int SKY=RoomScene.PARTS;
    private static final float[] IDENTITY={1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
    private final int[] buffers=new int[SKY+1],counts=new int[SKY+1];
    volatile android.graphics.Bitmap[] photos;
    private android.graphics.Bitmap[] uploaded;
    private final int[] frames=new int[3];
    private final FloatBuffer corners=ByteBuffer.allocateDirect(80).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private int pictureProgram;
    private void pictures(float[] matrix,Frame state){
        android.graphics.Bitmap[] images=photos;
        if(images==null||state.details.zone!=0)return;
        if(images!=uploaded){
            if(uploaded!=null)glDeleteTextures(3,frames,0);
            glGenTextures(3,frames,0);
            glActiveTexture(GL_TEXTURE0);
            for(int j=0;j<3;j++)if(images[j]!=null){
                glBindTexture(GL_TEXTURE_2D,frames[j]);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
                android.opengl.GLUtils.texImage2D(GL_TEXTURE_2D,0,images[j],0);
            }
            uploaded=images;
        }
        if(images[0]==null&&images[1]==null&&images[2]==null)return;
        if(pictureProgram==0)pictureProgram=link(
            "attribute vec3 pos;attribute vec2 coord;uniform mat4 view;varying mediump vec2 uv;void main(){uv=coord;gl_Position=view*vec4(pos,1.0);}",
            "precision mediump float;varying mediump vec2 uv;uniform sampler2D pic;uniform float light;void main(){vec2 d=min(uv,1.0-uv);float b=min(d.x,d.y);vec3 c=b<0.032?vec3(.51,.30,.20):b<0.084?vec3(.98,.93,.84):texture2D(pic,(uv-.084)/.832).rgb;gl_FragColor=vec4(c*light,1.0);}","pos","coord");
        glUseProgram(pictureProgram);glActiveTexture(GL_TEXTURE0);
        glUniformMatrix4fv(glGetUniformLocation(pictureProgram,"view"),1,false,matrix,0);
        glUniform1f(glGetUniformLocation(pictureProgram,"light"),1f-state.light*.36f);
        glBindBuffer(GL_ARRAY_BUFFER,0);
        for(int i=0;i<3;i++)if(images[i]!=null){
            glBindTexture(GL_TEXTURE_2D,frames[i]);float ratio=(float)images[i].getWidth()/images[i].getHeight();
            float cx=(i-1)*.79f,cy=i==1?2.22f:2.09f,z=.134f-state.camera.size.z;
            float w=Math.min(.346f,.445f*ratio),h=w/ratio;
            corners.clear();
            for(int k=0;k<4;k++)corners.put(cx+((k&1)==0?-w:w)).put(cy+(k<2?h:-h)).put(z).put(k&1).put(k/2);
            corners.position(0);glVertexAttribPointer(0,3,GL_FLOAT,false,20,corners);
            corners.position(3);glVertexAttribPointer(1,2,GL_FLOAT,false,20,corners);
            glDrawArrays(GL_TRIANGLE_STRIP,0,4);
        }
    }
    private int program,vp,base,axes,lamp,night,glow,dial,clouds;
    private boolean ready,shown;
    private RoomPlan.Size geometry;
    private FloatBuffer shellData;
    private int zone;
    private void updateRoom(RoomPlan.Size size,int room){
        if(size.same(geometry)&&room==zone)return;
        zone=room;
        float[] raw=new RoomScene(size).zone(room).dynamic().mesh(RoomScene.SHELL);
        if(shellData==null||shellData.capacity()<raw.length)
            shellData=ByteBuffer.allocateDirect(raw.length*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        shellData.clear();shellData.put(raw);shellData.flip();
        glBindBuffer(GL_ARRAY_BUFFER,buffers[RoomScene.SHELL]);
        glBufferData(GL_ARRAY_BUFFER,raw.length*4,shellData,GL_DYNAMIC_DRAW);
        counts[RoomScene.SHELL]=raw.length/RoomScene.STRIDE;
        geometry=size;
    }
    volatile Frame frame;
    private final Runnable failure,fallback;
    private final java.util.function.Consumer<RoomModels> loaded;
    private final AssetManager assets;
    private RoomCast cast;
    private RoomModels selection;
    private boolean tried,castFull;
    RoomGL(AssetManager assets,Runnable failure,Runnable fallback,java.util.function.Consumer<RoomModels> loaded){
        this.loaded=loaded;
        this.assets=assets;this.failure=failure;this.fallback=fallback;
    }
    private static int shader(int kind,String code){
        int shader=glCreateShader(kind);
        glShaderSource(shader,code);glCompileShader(shader);
        int[] result=new int[1];glGetShaderiv(shader,GL_COMPILE_STATUS,result,0);
        if(result[0]==0)throw new IllegalStateException(glGetShaderInfoLog(shader));
        return shader;
    }
    static int link(String vs,String fs,String... attr){
        int program=glCreateProgram();
        int v=shader(GL_VERTEX_SHADER,vs),f=shader(GL_FRAGMENT_SHADER,fs);
        glAttachShader(program,v);glAttachShader(program,f);
        for(int i=0;i<attr.length;i++)glBindAttribLocation(program,i,attr[i]);
        glLinkProgram(program);glDeleteShader(v);glDeleteShader(f);
        int[] linked=new int[1];glGetProgramiv(program,GL_LINK_STATUS,linked,0);
        if(linked[0]==0)throw new IllegalStateException(glGetProgramInfoLog(program));
        return program;
    }
    public void onSurfaceCreated(GL10 gl,EGLConfig config){
        pictureProgram=0;uploaded=null;ready=false;geometry=null;cast=null;tried=false;shown=false;
        try{
            program=link(VS,FS,"p","dayColor","nightColor","opacity");
            glUseProgram(program);
            vp=glGetUniformLocation(program,"vp");base=glGetUniformLocation(program,"base");
            axes=glGetUniformLocation(program,"axes");lamp=glGetUniformLocation(program,"lamp");
            night=glGetUniformLocation(program,"night");glow=glGetUniformLocation(program,"glow");
            glEnable(GL_DEPTH_TEST);glEnable(GL_BLEND);glBlendFunc(GL_SRC_ALPHA,GL_ONE_MINUS_SRC_ALPHA);
            glGenBuffers(buffers.length,buffers,0);
            dial=glGetUniformLocation(program,"dial");clouds=glGetUniformLocation(program,"clouds");
            RoomScene scene=new RoomScene().dynamic();
            FloatBuffer data=null;
            for(int i=0;i<RoomScene.PARTS;i++){
                if(i==RoomScene.SHELL)continue;
                float[] raw=scene.mesh(i);
                if(data==null||data.capacity()<raw.length)
                    data=ByteBuffer.allocateDirect(raw.length*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
                data.clear();data.put(raw);data.flip();counts[i]=raw.length/RoomScene.STRIDE;
                glBindBuffer(GL_ARRAY_BUFFER,buffers[i]);
                glBufferData(GL_ARRAY_BUFFER,raw.length*4,data,GL_STATIC_DRAW);
            }
            for(int i=0;i<4;i++)glEnableVertexAttribArray(i);
            if(glGetError()!=GL_NO_ERROR)throw new IllegalStateException("room upload");
            ready=true;
        }catch(RuntimeException error){
            android.util.Log.e("RoomGL","Cannot prepare room",error);failure.run();
        }
    }
    public void onSurfaceChanged(GL10 gl,int w,int h){
        glViewport(0,0,w,h);
        if(!ready||w<=0||h<=0)return;
        float[] sky=new RoomScene.Sky(w,h).mesh();
        FloatBuffer data=ByteBuffer.allocateDirect(sky.length*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        data.put(sky);data.flip();
        glBindBuffer(GL_ARRAY_BUFFER,buffers[SKY]);
        glBufferData(GL_ARRAY_BUFFER,sky.length*4,data,GL_STATIC_DRAW);
        counts[SKY]=sky.length/RoomScene.STRIDE;
    }
    private void draw(int id,float x,float y,float z,float angle,float w,float d){
        double rad=Math.toRadians(angle);
        float c=(float)Math.cos(rad),s=(float)Math.sin(rad);
        glUniform3f(base,x,y,z);
        glUniform4f(axes,c*w,s*d,-s*w,c*d);
        glBindBuffer(GL_ARRAY_BUFFER,buffers[id]);
        for(int i=0;i<4;i++)glVertexAttribPointer(i,i==3?1:3,GL_FLOAT,false,STEP,i*12);
        glDrawArrays(GL_TRIANGLES,0,counts[id]);
    }
    public void onDrawFrame(GL10 gl){
        Frame state=frame;
        float t=state==null?0:state.light;
        glClearColor((230-205*t)/255f,(243-208*t)/255f,(241-184*t)/255f,1);
        glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
        if(!ready||state==null)return;
        if(selection!=state.models||state.full!=castFull){
            castFull=state.full;
            if(cast!=null)cast.release();
            selection=state.models;cast=null;tried=false;
        }
        if(!tried){
            tried=true;shown=false;
            RoomCast pair=new RoomCast();
            try{pair.load(assets,selection,state.full);cast=pair;}
            catch(java.io.IOException|RuntimeException|OutOfMemoryError error){
                android.util.Log.w("RoomGL","Using built-in figures",error);
                pair.release();fallback.run();
            }
        }
        boolean loadedPair=state.full&&cast!=null;

        updateRoom(state.camera.size,state.details.zone);
        float[] matrix=state.camera.matrix();
        glUseProgram(program);
        glUniform2f(dial,1,0);
        int season=state.details.season;
        glUniform4f(glGetUniformLocation(program,"season"),season==2?1.09f:season==3?.91f:1f,
            season==1?1.04f:season==2?.94f:.985f,season==3?1.08f:season==2?.81f:season==0?1.04f:1f,state.details.sky==3?.57f:0);
        glUniform1f(clouds,state.details.sky==1?1:state.details.sky==2?.54f:0);
        glUniform1f(night,t);glUniform1f(glow,0);
        glUniformMatrix4fv(vp,1,false,IDENTITY,0);
        draw(SKY,0,0,0,0,1,1);
        glUniformMatrix4fv(vp,1,false,matrix,0);
        glUniform1f(glow,.08f+t*.50f);
        RoomPlan.Place light=state.items[RoomPlan.LAMP];
        glUniform3f(lamp,light.x,1.65f,light.z);
        draw(RoomScene.SHELL,0,0,0,0,1,1);
        for(int i=0;i<RoomPlan.COUNT;i++){
            RoomPlan.Place p=state.items[i];
            if(p==null)continue;
            boolean full=loadedPair&&cast.has(i==RoomPlan.SELF?1:0);
            float y=state.animated==i?state.lift:0;
            if(i==RoomPlan.SELF&&!full&&state.curtsy>=0)y+=.1f*Math.abs((float)Math.sin(state.curtsy*Math.PI*.5));
            if(i==RoomPlan.SELF&&!full){
                y+=state.mySeat*.56f;
                if(state.myStride>=0)y+=.045f*Math.abs((float)Math.sin(state.myStride*Math.PI*2));
            }
            if(i==RoomPlan.FIGURE&&!full){
                y+=state.seat*.56f;
                if(state.stride>=0)y+=.045f*Math.abs((float)Math.sin(state.stride*Math.PI*2));
                if(state.greeting>=0)y+=.12f*Math.abs((float)Math.sin(state.greeting*Math.PI));
            }
            boolean character=i==RoomPlan.FIGURE||i==RoomPlan.SELF;
            if(character&&!full&&state.hug>0){
                // The round fallback figures have wider heads than the paired rig.
                double a=Math.toRadians(p.angle(i));
                float back=.27f*state.hug;
                p=new RoomPlan.Place(p.x-(float)Math.sin(a)*back,p.z-(float)Math.cos(a)*back,0,p.angle(i));
            }
            boolean resting=character&&state.clip==RoomMotion.REST&&state.amount>0&&
                (state.bothRest||state.soloMine==(i==RoomPlan.SELF));
            if(resting&&!full)y+=state.amount*.93f;
            boolean prop=i>=RoomPlan.CUSTOM&&cast!=null&&cast.has(2+i-RoomPlan.CUSTOM);
            if(prop)draw(RoomScene.SHADOW,p.x,0,p.z,p.angle(i),RoomPlan.SPEC[i][0],RoomPlan.SPEC[i][1]);
            else if(!full||!character||!resting&&(i==RoomPlan.FIGURE?state.seat:state.mySeat)<.5f)
                draw(character&&full?RoomScene.SHADOW:zone==2&&i==RoomPlan.WARDROBE?RoomScene.FRIDGE:zone==2&&i==RoomPlan.NIGHTSTAND?RoomScene.OVEN:i,p.x,y,p.z,p.angle(i),1,1);
            if(character&&!full){
                int eyes=i==RoomPlan.SELF?RoomScene.RED_EYES:RoomScene.EYES;
                boolean close=state.expression==0?resting||state.blink||state.hug>.7f:state.expression==2||state.expression==3&&i==RoomPlan.FIGURE||state.expression==4&&i==RoomPlan.SELF;
                draw(close?RoomScene.BLINK:eyes,p.x,y,p.z,p.angle(i),1,1);
            }
            if(character&&full&&state.held>=0&&state.amount>.5f&&state.soloMine==(i==RoomPlan.SELF)){
                double angle=Math.toRadians(p.angle(i));
                float forward=i==RoomPlan.FIGURE?.39f:.34f;
                float height=(i==RoomPlan.FIGURE?1.32f:1.20f)-.26f*(1-state.amount);
                draw(state.held,p.x+(float)Math.sin(angle)*forward,height,p.z+(float)Math.cos(angle)*forward,p.angle(i),1,1);
            }
            if(i==state.selected)
                draw(state.blocked?RoomScene.BAD:RoomScene.MARK,p.x,0,p.z,0,p.width(i),p.depth(i));
        }
        state.details.render((id,x,y,z,heading,roll)->{
            if(roll!=0)glUniform2f(dial,(float)Math.cos(Math.toRadians(roll)),(float)Math.sin(Math.toRadians(roll)));
            draw(id,x,y,z,heading,1,1);
            if(roll!=0)glUniform2f(dial,1,0);
        },state.items,state.camera.size);
        pictures(matrix,state);
        if(cast!=null)cast.draw(state,matrix);
        if(!shown){shown=true;loaded.accept(cast==null?null:state.models);}
    }
}
