package home.channel;

import static java.lang.Math.*;

/** Common bind-space rig. The importer samples these joint transforms once, on the worker. */
final class RoomRig {
    static final int IDLE=4,WAVE=5,WALK=10,SIT=4,HUG=4,EXTRA=IDLE+WAVE*2+WALK+SIT+HUG,FRAMES=EXTRA+21;
    static final int HIPS=0,CHEST=1,HEAD=2,ARM=3,ELBOW=4,HAND=5,THIGH=6,KNEE=7,FOOT=8,COUNT=15;
    final float[][] joint=new float[COUNT][];
    final float[][][] pose=new float[FRAMES][COUNT][];
    final float scale;
    RoomRig(float height){scale=height/1.8f;}
    static float[] identity(){return new float[]{1,0,0,0,0,1,0,0,0,0,1,0};}
    static float[] mul(float[] a,float[] b){
        float[] c=new float[12];
        for(int i=0;i<12;i+=4)for(int j=0;j<4;j++)
            c[i+j]=a[i]*b[j]+a[i+1]*b[j+4]+a[i+2]*b[j+8]+(j==3?a[i+3]:0);
        return c;
    }
    static float at(float[] a,int row,float x,float y,float z){
        int i=row*4;return a[i]*x+a[i+1]*y+a[i+2]*z+a[i+3];
    }
    private void pivot(int i,float x,float y,float z){
        if(joint[i]==null)joint[i]=new float[]{scale*x,scale*y,scale*z};
    }
    private void turn(float[][] m,int id,int parent,double x,double y,double z){
        float[] a=identity();
        for(int i=0;i<3;i++){
            double r=toRadians(i==0?x:i==1?y:z);
            if(r==0)continue;
            int u=(i+1)%3,v=(i+2)%3;
            float[] b=identity();
            b[5*u]=b[5*v]=(float)cos(r);b[u*4+v]=-(float)sin(r);b[v*4+u]=-b[u*4+v];
            a=mul(b,a);
        }
        float[] p=joint[id];
        for(int j=0;j<3;j++)a[j*4+3]=p[j]-at(a,j,p[0],p[1],p[2]);
        m[id]=parent<0?a:mul(m[parent],a);
    }
    void build(boolean self){
        pivot(HIPS,0,.955f,0);pivot(CHEST,0,1.09f,0);pivot(HEAD,0,1.49f,0);
        for(int i=0;i<2;i++){
            int d=i*6,s=1-2*i;
            pivot(ARM+d,s*.187f,1.39f,0);pivot(ELBOW+d,s*.247f,1.137f,0);
            pivot(HAND+d,s*.288f,.89f,0);
            pivot(THIGH+d,s*.104f,.925f,0);pivot(KNEE+d,s*.106f,.517f,0);
            pivot(FOOT+d,s*.104f,.122f,0);
        }
        for(int i=0;i<FRAMES;i++)frame(i,self);
    }
    static float[] point(float[] m,float[] p){
        return new float[]{at(m,0,p[0],p[1],p[2]),at(m,1,p[0],p[1],p[2]),at(m,2,p[0],p[1],p[2])};
    }
    private static float[] diff(float[] a,float[] b){return new float[]{a[0]-b[0],a[1]-b[1],a[2]-b[2]};}
    private static float dot(float[] a,float[] b){return a[0]*b[0]+a[1]*b[1]+a[2]*b[2];}
    private static float len(float[] a){return (float)sqrt(dot(a,a));}
    private static float[] unit(float[] a){
        float l=max(.00001f,len(a));return new float[]{a[0]/l,a[1]/l,a[2]/l};
    }
    // Shortest-arc world rotation around the animated joint. No scaling or bone stretch.
    private static float[] aim(float[] base,float[] pivot,float[] from,float[] to){
        float[] a=unit(from),b=unit(to);
        float[] q={a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]};
        float c=RoomPlan.clamp(dot(a,b),-1,1);
        if(c<-.9999f){
            q=unit(abs(a[0])<.8?new float[]{0,-a[2],a[1]}:new float[]{-a[1],a[0],0});
        }
        float[] r=identity();
        for(int i=0;i<3;i++)for(int j=0;j<3;j++){
            float cross=i==j?0:((i+1)%3==j?-1:1)*q[3-i-j];
            r[4*i+j]=c<-.9999f?2*q[i]*q[j]-(i==j?1:0):(i==j?c:0)+cross+q[i]*q[j]/(1+c);
        }
        for(int k=0;k<3;k++)r[4*k+3]=pivot[k]-at(r,k,pivot[0],pivot[1],pivot[2]);
        return mul(r,base);
    }
    private void reach(float[][] m,int d,int side,float x,float y,float z){
        int a=ARM+d,e=ELBOW+d,h=HAND+d;
        float[] p=point(m[CHEST],joint[a]),upper=diff(point(m[CHEST],joint[e]),p);
        float l=len(upper),r=len(diff(joint[h],joint[e]));
        if(min(l,r)<.01f)return;
        float[] v=diff(new float[]{x,y,z},p),axis=unit(v);
        if(len(v)<.001)return;
        float dist=RoomPlan.clamp(len(v),abs(l-r)+.001f,l+r-.001f);
        float along=(l*l-r*r+dist*dist)/(2*dist);
        float[] pole={side*.55f,-.82f,-1};
        float proj=dot(axis,pole);
        for(int i=0;i<3;i++)pole[i]-=axis[i]*proj;
        if(len(pole)<.001f)return;
        pole=unit(pole);
        float height=(float)sqrt(max(0,l*l-along*along));
        for(int i=0;i<3;i++){pole[i]=along*axis[i]+height*pole[i];axis[i]*=dist;}
        m[a]=aim(m[CHEST],p,upper,pole);
        float[] elbow=point(m[a],joint[e]);
        m[e]=aim(m[a],elbow,diff(point(m[a],joint[h]),elbow),diff(axis,pole));
        m[h]=m[e];
    }
    private void frame(int i,boolean self){
        float[][] m=pose[i];
        int clip=i-EXTRA;
        int walk=i-IDLE-WAVE,sit=walk-WALK,wave=i-IDLE;
        boolean walking=walk>=0&&walk<WALK||clip>=9;
        double stride=walking?sin(2*PI*(clip>=9?(clip-9)/12.:walk/(double)WALK)):0;
        double seat=sit>=0&&sit<SIT+WAVE?min(1,sit/(SIT-1.)):0;
        if(seat==1)wave=sit-SIT;
        double greeting=wave>=0&&wave<WAVE?sin(PI*wave/(WAVE-1.)):0;
        double hug=clip<0?max(0,1+(clip+1)/(HUG-1.)):0;
        double idle=i<IDLE?sin(2*PI*i/IDLE):0;
        double bend=clip==5?10:clip==2?(self?-4:8):clip==3||clip==4?9:hug>0?hug*10:self?greeting*24:0;
        turn(m,HIPS,-1,0,0,0);
        m[0][7]=(float)(seat*(.53-joint[THIGH][1])+.022*abs(stride)+.004*idle);
        turn(m,CHEST,HIPS,bend,4*stride,(clip==1?(self?8:-8):0)+idle*.6);
        turn(m,HEAD,CHEST,clip==5?14:-bend*.32,clip==7?-22:clip==8?22:0,-2*idle);
        for(int side=0;side<2;side++){
            int d=side*6,s=1-2*side;
            float[] a=joint[ARM+d],e=joint[ELBOW+d];
            double base=toDegrees(atan2(abs(e[0]-a[0]),max(0,a[1]-e[1])));
            double reach=clip==2?self?0:.9:clip==5?.52:hug;
            double raise=clip==3||clip==4?!self&&side==0?(clip==3?.86:1):0:0;
            double hello=self||side==0?0:greeting;
            double link=(clip==0||clip>=9)&&(self?side==1:side==0)?1:0;
            // Drop a T or A bind pose to neutral, then rotate around the shoulder.
            turn(m,ARM+d,CHEST,0,0,-s*(base-10));
            float[] neutral=m[ARM+d];
            turn(m,ARM+d,-1,-64*reach-82*raise-28*seat+15*stride*s-18*link-86*hello,
                -s*(reach*18+raise*23),s*(link*18+hello*39));
            m[ARM+d]=mul(neutral,m[ARM+d]);
            turn(m,ELBOW+d,ARM+d,-6-26*reach-34*seat-32*hello,0,-s*15*reach);
            turn(m,HAND+d,ELBOW+d,0,0,s*hello*28*cos(wave*PI));
            if(link>0)reach(m,d,s,s*.368f,1.105f,.115f);
            if(raise>0)reach(m,d,s,.606f,clip==3?1.81f:1.77f,clip==3?-.04f:.068f);
            if(clip==2&&!self)reach(m,d,s,s*.14f,1.14f,.51f);
            if(clip==1&&(self?side==1:side==0))reach(m,d,s,s*.18f,1.02f,.28f);
            turn(m,THIGH+d,HIPS,-88*seat-26*stride*s,0,0);
            turn(m,KNEE+d,THIGH+d,88*seat+32*max(0,-stride*s),0,0);
            turn(m,FOOT+d,KNEE+d,-12*max(0,-stride*s),0,0);
        }
    }
    /** Damped secondary joints in local space, independent of device frame rate. */
    static final class Springs {
        private float heading,speed,turn;
        private long previous;
        final float[] angle=new float[3],velocity=new float[3];
        final float[] lag=new float[3],drag=new float[3];
        private float lastX,lastZ,lastSeat,lastContact,forward;
        void step(long now,float direction,float stride,boolean enabled){step(now,direction,stride,enabled,0,0,0,0);}
        void step(long now,float direction,float stride,boolean enabled,float x,float z,float seat,float contact){
            float impulse=0;
            float gap=(now-previous)*.001f;
            if(previous==0||gap>.3f||gap<0||!enabled){
                java.util.Arrays.fill(velocity,0);java.util.Arrays.fill(angle,0);turn=speed=0;gap=0;
                java.util.Arrays.fill(lag,0);java.util.Arrays.fill(drag,0);forward=0;
            }else if(gap>0){
                float speedZ=RoomPlan.clamp((float)((x-lastX)*sin(toRadians(direction))+(z-lastZ)*cos(toRadians(direction)))/gap,-1.8f,1.8f);
                impulse=RoomPlan.clamp((forward-speedZ)*.13f+((lastSeat-seat)*.10f+(lastContact-contact)*.067f)/gap,-.32f,.32f);
                forward=speedZ;
                float delta=(direction-heading)%360;
                if(delta>180)delta-=360;if(delta< -180)delta+=360;
                turn=RoomPlan.clamp(delta/gap/200,-1,1);
                speed=stride>=0?(float)sin(stride*PI*2):0;
            }
            lastX=x;lastZ=z;lastSeat=seat;lastContact=contact;heading=direction;previous=now;
            int n=max(1,(int)ceil(gap*90));
            float dt=gap/n;
            for(int j=0;j<3;j++){
                float target=-turn*(j==2?.32f:.17f)+speed*(j==1?.09f:.145f);
                float k=j==0?88:j==1?142:48;
                for(int i=0;i<n;i++){
                    float follow=impulse-(j==1?.055f:.10f)*forward+(j==2?.18f*lag[0]:0);
                    drag[j]+=(k*(follow-lag[j])-1.22f*(float)sqrt(k)*drag[j])*dt;
                    lag[j]=RoomPlan.clamp(lag[j]+drag[j]*dt,-.32f,.32f);
                    velocity[j]+=(k*(target-angle[j])-1.39f*(float)sqrt(k)*velocity[j])*dt;
                    angle[j]=RoomPlan.clamp(angle[j]+velocity[j]*dt,-.37f,.37f);
                }
            }
        }
    }
}
