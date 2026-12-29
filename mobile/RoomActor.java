package home.channel;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Bounded, streaming reader for the in-APK pose cache. All coordinates use 1/8192 metre. */
final class RoomActor {
    static final int STRIDE=20;
    static final float UNIT=1f/8192;
    static final String[] FILES={"peer.mha","self.mha"};
    interface Sink {
        void texture(int id,byte[] png)throws IOException;
        void mesh(RoomActor actor,int texture,int vertices,ByteBuffer geometry,ByteBuffer indices)throws IOException;
    }
    final int idle,action,walk,sit,hug;
    private final boolean life,expressive;
    private RoomActor(int idle,int action,int walk,int sit,int hug,boolean life,boolean expressive){
        this.expressive=expressive;
        this.life=life;
        this.idle=idle;this.action=action;this.walk=walk;this.sit=sit;this.hug=hug;
    }
    int frames(){return baseFrames()+(expressive?26:life?21:0);}
    Sample gesture(int clip,float stride,float time){
        if(!life||clip<0||clip>8)return null;
        int start=baseFrames();
        if(clip==0&&stride>=0){
            float f=(stride%1)*12;
            return new Sample(start+9+(int)f,start+9+((int)f+1)%12,f-(int)f);
        }
        if(expressive){
            // Both rigs use the same clock, including when idle breathing is disabled.
            if(clip==3){
                float f=(time%1.52f)/1.52f*4;
                int a=Math.min(3,(int)f);float t=f-a;
                int[] stroke={25,3,4,3,25};
                return new Sample(start+stroke[a],start+stroke[a+1],t*t*(3-2*t));
            }
            int hold=clip==1?21:clip==2?22:clip==6?23:-1;
            if(hold>=0)return new Sample(start+clip,start+hold,.5f-.5f*(float)Math.cos(time*(clip==6?1.52f:2.2f)));
        }
        if(clip==3)return new Sample(start+3,start+4,.5f+.5f*(float)Math.sin(time*6));
        return new Sample(start+clip,start+clip,0);
    }
    private int baseFrames(){return idle+action+walk+sit+(sit>0?action:0)+hug;}
    Sample embrace(float progress,float time){
        if(expressive&&progress>=.999f)return new Sample(baseFrames()-1,baseFrames()+24,.5f-.5f*(float)Math.cos(time*3.39f));
        return embrace(progress);
    }
    Sample embrace(float progress){
        if(hug<2)return new Sample(0,0,0);
        float f=RoomPlan.clamp(progress,0,1)*(hug-1);
        int lo=Math.min((int)f,hug-2),a=baseFrames()-hug+lo;
        return new Sample(a,a+1,f-lo);
    }
    Sample posture(float time,float stride,float seat,float greeting){
        if(walk==0)return sample(false,time,greeting);
        int start=idle+action;
        if(stride>=0){
            float f=(stride%1)*walk;
            int i=(int)f;
            return new Sample(start+i,start+(i+1)%walk,f-i);
        }
        start+=walk;
        if(seat>=1&&greeting>=0&&greeting<duration(false)){
            Sample wave=sample(false,time,greeting);
            return new Sample(start+sit+wave.a-idle,start+sit+wave.b-idle,wave.blend);
        }
        if(seat>0){
            float f=seat*(sit-1);
            int i=Math.min((int)f,sit-2);
            return new Sample(start+i,start+i+1,f-i);
        }
        return sample(false,time,greeting);
    }
    static final class Sample {
        final int a,b;
        final float blend;
        Sample(int a,int b,float t){this.a=a;this.b=b;blend=t;}
        int offset(int n,boolean second){return n*(STRIDE+6*(second?b:a));}
    }
    static float duration(boolean mine){return mine?4:2;}
    Sample sample(boolean mine,float time,float elapsed){
        if(elapsed>=0&&elapsed<duration(mine)){
            float f=elapsed/duration(mine)*(action-1);
            int i=Math.min((int)f,action-2);
            return new Sample(idle+i,idle+i+1,f-i);
        }
        float f=time%(mine?16:6)/(mine?16:6)*idle;
        int i=(int)f%idle;
        return new Sample(i,(i+1)%idle,f-(int)f);
    }
    private static int number(DataInputStream in,int low,int high)throws IOException{
        int i=Integer.reverseBytes(in.readInt());
        if(i<low||i>high)throw new IOException("Invalid model field");
        return i;
    }
    private static ByteBuffer block(DataInputStream in,int size)throws IOException{
        byte[] bytes=new byte[size];in.readFully(bytes);
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }
    static RoomActor read(InputStream input,Sink sink)throws IOException{
        return read(input,sink,false);
    }
    static RoomActor read(InputStream input,Sink sink,boolean furniture)throws IOException{
        DataInputStream in=new DataInputStream(new BufferedInputStream(input,65536));
        int magic=in.readInt();
        boolean expressive=magic==0x4d484135,life=expressive||magic==0x4d484134;
        boolean pair=life||magic==0x4d484133,extended=pair||magic==0x4d484132;
        if(furniture?magic!=0x4d484631:!extended&&magic!=0x4d484131)throw new IOException("Unknown pose cache");
        int idle=furniture?1:number(in,2,48),action=furniture?0:number(in,2,48);
        int textures=number(in,0,16),parts=number(in,1,128),left=64*1024*1024;
        int walk=extended?number(in,pair?0:2,24):0,sit=extended?number(in,pair?0:2,16):0;
        if((walk==0)!=(sit==0)||walk==1||sit==1)throw new IOException("Invalid movement");
        RoomActor actor=new RoomActor(idle,action,walk,sit,pair?number(in,2,16):0,life,expressive);
        for(int i=1;i<=textures;i++){
            int size=number(in,24,Math.min(left,24*1024*1024));left-=size;
            byte[] png=new byte[size];in.readFully(png);
            if(png[0]!=(byte)137||png[1]!=80||png[2]!=78||png[3]!=71)throw new IOException("Expected PNG");
            sink.texture(i,png);
        }
        for(int i=0;i<parts;i++){
            int texture=number(in,0,textures),n=number(in,3,65535),k=number(in,3,600000);
            int size=n*(STRIDE+6*actor.frames());
            left-=size+k*2;
            if(left<0||k%3!=0)throw new IOException("Invalid mesh size");
            ByteBuffer vertices=block(in,size),indices=block(in,k*2);
            for(int j=0;j<n;j++)if(!Float.isFinite(vertices.getFloat(j*STRIDE))||
                !Float.isFinite(vertices.getFloat(j*STRIDE+4)))throw new IOException("Invalid UV");
            for(int j=0;j<k;j++)if((indices.getShort(2*j)&65535)>=n)throw new IOException("Invalid triangle");
            sink.mesh(actor,texture,n,vertices,indices);
        }
        if(in.read()!=-1)throw new IOException("Trailing model data");
        return actor;
    }
}
