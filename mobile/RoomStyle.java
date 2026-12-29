package home.channel;

import java.io.IOException;
import java.nio.*;
import static java.lang.Math.*;

/** Rest-space masks and per-pose attachment sockets. No source character names or paths. */
final class RoomStyle {
    static final String[] WEAR={"wear_original","wear_berry","wear_midnight","wear_pine"};
    static final String[] LOOKS={"原装","莓果披肩","星夜猫耳","松雪围巾"};
    private final float[] best={Float.MAX_VALUE,Float.MAX_VALUE};
    private final float[][] joints=new float[2][];
    final boolean self,custom;
    RoomStyle(boolean self,boolean custom){this.self=self;this.custom=custom;}
    void fit(RoomActor actor,int texture,int n,ByteBuffer mesh){
        final float h=self?1.76f:1.84f;
        int[] bestIndex={-1,-1};
        for(int i=0;i<n;i++){
            int o=20*n+6*i;
            float x=mesh.getShort(o)/8192f,y=mesh.getShort(o+2)/8192f,z=mesh.getShort(o+4)/8192f;
            for(int j=0;j<2;j++){
                float f=y-h*(j==0?.914f:.825f);
                float d=x*x+f*f+z*z;
                if(d<best[j]){best[j]=d;bestIndex[j]=i;}
            }
            boolean hair=custom?y>h*.45f&&z<-.105f:!self?texture==3:self&&texture==0&&y>h*.41f&&
                (abs(x)>.245f&&z<.1f||z<-.188f);
            boolean tail=!self&&!custom&&texture==3&&z<-.31f;
            boolean cloth=!hair&&y>h*.315f&&y<h*.804f&&(custom||!self&&texture==2||self&&texture==0);
            float weight=tail?(-z-.31f)*2:hair?(h*.883f-y)*1.6f:cloth?(h*.56f-y)*2.9f:0;
            mesh.put(i*20+18,(byte)round(RoomPlan.clamp(weight,0,1)*255));
            mesh.put(i*20+19,(byte)(tail?3:hair?1:cloth?2:0));
        }
        for(int a=0;a<2;a++)if(bestIndex[a]>=0){
            float[] p=new float[actor.frames()*3];
            for(int i=0;i<actor.frames();i++)for(int c=0;c<3;c++){
                int first=20*n+bestIndex[a]*6+2*c;
                float original=c==1?h*(a==0?.914f:.825f):0;
                p[3*i+c]=original+(mesh.getShort(first+n*i*6)-mesh.getShort(first))/8192f;
            }
            joints[a]=p;
        }
    }
    void dress(RoomActor actor,int id,RoomActor.Sink sink)throws IOException{
        if(id==0)return;
        float[] geom=new RoomScene().mesh(RoomScene.BERET+id-1);
        int n=geom.length/10;
        ByteBuffer data=ByteBuffer.allocate(n*(20+6*actor.frames())).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer elements=ByteBuffer.allocate(n*2).order(ByteOrder.LITTLE_ENDIAN);
        for(int i=0;i<n;i++){
            elements.putShort((short)i);
            int k=i*10;
            for(int a=0;a<3;a++)data.put(20*i+8+a,(byte)min(255,round(geom[k+3+a]*255)));
            data.put(20*i+11,(byte)255);
            int j=geom[k+1]<-.5f?1:0;
            for(int f=0;f<actor.frames();f++)for(int a=0;a<3;a++){
                float pos=geom[k+a]+joints[j][f*3+a]+(a==1?j:0);
                data.putShort(n*20+6*(f*n+i)+2*a,(short)round(8192*pos));
            }
        }
        elements.flip();sink.mesh(actor,0,n,data,elements);
    }
}
