package home.channel;

import java.util.Arrays;
import static java.lang.Math.*;

/** Procedural meshes shared by the Android renderer and the offline reference renderer. */
final class RoomScene {
    static final int STRIDE=10, SHELL=RoomPlan.COUNT, MARK=SHELL+1, BAD=SHELL+2, BLINK=SHELL+3,
        EYES=SHELL+4, SHADOW=SHELL+5, RED_EYES=SHELL+6, BOOK=SHELL+7, CUP=SHELL+8, GINGER=SHELL+9,
        CORAL=SHELL+10,PEARL=SHELL+11,FLAKE=SHELL+12,DROP=SHELL+13,SHOWER=SHELL+14,CLOUD=SHELL+15,
        HAND_H=SHELL+16,HAND_M=SHELL+17,DISC=SHELL+18,FLOWER=SHELL+19,KIT_BODY=SHELL+20,KIT_FACE=SHELL+21,
        KIT_DOZE=SHELL+22,KIT_FOOT=SHELL+23,TAIL=SHELL+24,HEART=SHELL+25,KSHADOW=SHELL+26,CRUMB=SHELL+27,FRIDGE=SHELL+28,OVEN=SHELL+29,BERET=SHELL+30,KITCAP=SHELL+31,WINTER=SHELL+32,PETAL=SHELL+33,PARTS=SHELL+37;
    private boolean moving;
    RoomScene dynamic(){moving=true;return this;}
    static final int DAY_BG=0xffe6f3f1, NIGHT_BG=0xff192339;
    static final int LIT=1<<24, SKY=2<<24;
    static final int WOOD=0xb06e4e,OAK=0xe6ac79,PINE=0xffda9e,IVORY=0xfff4d9,
        BLUE=0x637bc9,INK=0x383952,MINT=0x70b7ac,PINK=0xf69791,GOLD=0xf6ae42;
    private final RoomPlan.Size size;
    RoomScene(){this(RoomPlan.Size.BASE);}
    RoomScene(RoomPlan.Size size){this.size=size;}
    private float[] out=new float[8192];
    private int len;
    private static float co(double r){return (float)cos(r);}
    private static float si(double r){return (float)sin(r);}
    private final float[][] ring=new float[2][26*STRIDE];
    private void vertex(float[] dest,int at,float x,float y,float z,float nx,float ny,float nz,int rgb,float alpha){
        dest[at]=x;dest[at+1]=y;dest[at+2]=z;
        dest[at+3]=nx;dest[at+4]=ny;dest[at+5]=nz;
        dest[at+6]=(rgb>>16&255)/255f;dest[at+7]=(rgb>>8&255)/255f;dest[at+8]=(rgb&255)/255f;
        dest[at+9]=(rgb>>>24)>0?-(rgb>>>24):alpha;
    }
    private void add(int r,int i){
        if(len+STRIDE>out.length)out=Arrays.copyOf(out,out.length*2);
        System.arraycopy(ring[r],i*STRIDE,out,len,STRIDE);len+=STRIDE;
    }
    private void strip(int n,int j){
        int a=j&1,b=1-a;
        for(int i=0;i<n;i++){
            int k=(i+1)%n;
            add(a,i);add(b,i);add(b,k);add(a,i);add(b,k);add(a,k);
        }
    }
    private void lid(int n,int j,float nx,float ny,float nz){
        float[] row=ring[j&1];
        for(int i=0;i<n;i++){
            row[i*STRIDE+3]=nx;row[i*STRIDE+4]=ny;row[i*STRIDE+5]=nz;
        }
        for(int i=1;i<n-1;i++){add(j&1,0);add(j&1,i);add(j&1,i+1);}
    }
    // Rounded rectangular solids. Radius controls both horizontal corners and bevels.
    private void box(double x,double y,double z,double w,double h,double d,int c,double radius){
        double r=min(radius,min(w,d)*.48),v=min(h*.46,r);
        int side=r==0?1:4,n=side*4;
        for(int j=0;j<(r==0?2:4);j++){
            boolean cap=r!=0&&(j==0||j==3);
            double sign=j<(r==0?1:2)?-1:1;
            for(int i=0;i<n;i++){
                int k=i/side;
                float nx=co((k+(i%side)/(double)max(1,side-1))*PI/2);
                float nz=si((k+(i%side)/(double)max(1,side-1))*PI/2);
                double t=r-(cap?v*.65:0);
                vertex(ring[j&1],i*STRIDE,
                    (float)(x+(k==0||k==3?1:-1)*(w*.5-r)+nx*t),
                    (float)(y+sign*(h*.5-(cap?0:v))),
                    (float)(z+(k<2?1:-1)*(d*.5-r)+nz*t),
                    cap?nx*.4f:nx,cap?(float)sign*.92f:0,cap?nz*.4f:nz,c,1);
            }
            if(j>0)strip(n,j);
            if(j==1)lid(n,0,0,-1,0);
        }
        lid(n,r==0?1:3,0,1,0);
    }
    private void box(double x,double y,double z,double w,double h,double d,int c){box(x,y,z,w,h,d,c,.016);}
    private void ball(double x,double y,double z,double a,double b,double d,int c){
        int n=max(a,max(b,d))>.26?20:max(a,max(b,d))>.083?12:8;
        for(int j=0;j<=n/2;j++){
            float h=si(2*PI*j/n-PI/2),r=co(2*PI*j/n-PI/2);
            for(int i=0;i<n;i++){
                float dx=r*co(i*PI*2/n),dz=r*si(i*PI*2/n);
                double nx=dx/a,ny=h/b,nz=dz/d,l=sqrt(nx*nx+ny*ny+nz*nz);
                vertex(ring[j&1],i*STRIDE,(float)(x+a*dx),(float)(y+b*h),(float)(z+d*dz),
                    (float)(nx/l),(float)(ny/l),(float)(nz/l),c,1);
            }
            if(j>0)strip(n,j);
        }
    }
    // Frustum around an arbitrary axis, with flat end caps.
    private void tube(double x,double y,double z,double X,double Y,double Z,double r,double R,int c){
        double dx=X-x,dy=Y-y,dz=Z-z,length=sqrt(dx*dx+dy*dy+dz*dz);
        if(length<1e-6)return;
        dx/=length;dy/=length;dz/=length;
        double u=abs(dy)>.98?1:0,v=1-u;
        double ax=-dz*v,ay=dz*u,az=dx*v-dy*u,L=sqrt(ax*ax+ay*ay+az*az);
        ax/=L;ay/=L;az/=L;
        double bx=dy*az-dz*ay,by=dz*ax-dx*az,bz=dx*ay-dy*ax;
        double slope=(r-R)/length,k=1/sqrt(1+slope*slope);
        int n=max(r,R)>.23?24:max(r,R)>.06?14:8;
        for(int i=0;i<n;i++){
            double a=cos(i*2*PI/n),b=sin(i*2*PI/n),p=a*ax+b*bx,q=a*ay+b*by,s=a*az+b*bz;
            for(int j=0;j<2;j++){
                double size=j==0?r:R;
                vertex(ring[j],i*STRIDE,(float)((j==0?x:X)+size*p),(float)((j==0?y:Y)+size*q),
                    (float)((j==0?z:Z)+size*s),(float)((p+slope*dx)*k),(float)((q+slope*dy)*k),
                    (float)((s+slope*dz)*k),c,1);
            }
        }
        strip(n,1);lid(n,0,(float)-dx,(float)-dy,(float)-dz);lid(n,1,(float)dx,(float)dy,(float)dz);
    }
    private void rod(double x,double y,double z,double X,double Y,double Z,double r,int c){
        tube(x,y,z,X,Y,Z,r,r,c);
    }
    private void disk(double x,double y,double z,double rx,double rz,int c,float alpha,boolean soft){
        for(int i=0;i<24;i++){
            float a=co(i*PI/12),b=si(i*PI/12);
            for(int j=0;j<2;j++)vertex(ring[j],i*STRIDE,(float)(x+rx*a*j),(float)y,(float)(z+rz*b*j),
                0,1,0,c,soft&&j==1?0:alpha);
        }
        strip(24,1);
    }
    private void shadow(double x,double y,double z,double a,double b){
        disk(x,y,z,a,b,0x321b40,.34f,true);
    }
    private void star(double x,double y,double z,double s,int c){
        for(int k=0;k<4;k++){
            double a=k*PI/2;
            tube(x,y,z,x+cos(a)*s,y+sin(a)*s,z,.29*s,0,c);
        }
    }
    private void pot(double x,double y,double z,double scale,int color){
        tube(x,y,z,x,y+.43*scale,z,.222*scale,.30*scale,color);
        rod(x,y+.37*scale,z,x,y+.46*scale,z,.32*scale,color);
        rod(x,y+.46*scale,z,x,y+.47*scale,z,.27*scale,0x855441);
        int[] leaves={0x438e74,0x75b477,0x9bc775,0x458874,0x67ad82};
        for(int i=0;i<9;i++){
            double t=i*2.4,a=x+cos(t)*scale*(.13+.13*(i%2)),b=z+sin(t)*scale*(.13+.13*(i%2)),
              h=y+(.74+.105*(i%5))*scale;
            rod(x,y+.42*scale,z,a,h,b,.016*scale,0x518268);
            ball(a,h,b,.144*scale,(.16+.04*(i%2))*scale,.135*scale,leaves[i%5]);
        }
    }
    // Screen-space sky behind the room. Its colours fade with the same day/night control.
    static final class Sky {
        private final float sx,sy;
        private final float[] data=new float[STRIDE*1800];
        private int n;
        Sky(int width,int height){
            float unit=min(width,height)*.005f;
            sx=unit/width;sy=unit/height;
        }
        private void point(double x,double y,float depth,int light,int dark){
            data[n++]=(float)x;data[n++]=(float)y;data[n++]=depth;
            for(int shift=16;shift>=0;shift-=8)data[n++]=((light>>shift)&255)/255f;
            for(int shift=16;shift>=0;shift-=8)data[n++]=((dark>>shift)&255)/255f;
            data[n++]=1;
        }
        private void shape(double x,double y,double rx,double ry,boolean star,int light,int dark){
            int count=star?32:24;
            for(int i=0;i<count;i++){
                point(x,y,star?.93f:.95f,light,dark);
                for(int j=i;j<=i+1;j++){
                    double a=j*2*PI/count,u=cos(a),v=sin(a);
                    if(star){u=u*u*u;v=v*v*v;}
                    point(x+rx*u*sx,y+ry*v*sy,star?.93f:.95f,light,dark);
                }
            }
        }
        private void cloud(double x,double y,double k){
            int light=0xf8fcf8,dark=0x273652;
            shape(x,y,34*k,4*k,false,light,dark);
            shape(x-10*sx*k,y+3*sy*k,11*k,6*k,false,light,dark);
            shape(x+4*sx*k,y+6*sy*k,12*k,10*k,false,light,dark);
        }
        float[] mesh(){
            n=0;
            for(int s:new int[]{1,-1}){
                int mid=0xc8e9e4,midNight=0x2c4064;
                point(-1,s,.99f,DAY_BG,NIGHT_BG);point(1,s,.99f,DAY_BG,NIGHT_BG);point(1,0,.99f,mid,midNight);
                point(-1,s,.99f,DAY_BG,NIGHT_BG);point(1,0,.99f,mid,midNight);point(-1,0,.99f,mid,midNight);
            }
            cloud(-.87,.55,1.14);cloud(.74,.70,.82);
            double[][] stars={{-.55,.75,7},{-.48,.80,2.5},{.48,.58,5},{.59,.85,2.2},{-.8,-.57,5.4},
                {-.72,-.64,2.4},{.66,-.68,6},{.78,-.59,2.5},{-.08,.84,2.3},{.92,.34,4}};
            for(double[] star:stars){
                double r=star[2];
                shape(star[0],star[1],r,r*1.15,r>3,0xfffef2,r>3?0xffda9c:0x97b0d1);
            }
            return Arrays.copyOf(data,n);
        }
    }
    private void shift(int start,double x,double z){
        for(int i=start;i<len;i+=STRIDE){out[i]+=x;out[i+2]+=z;}
    }
    private int zone;
    RoomScene zone(int id){zone=RoomSpaces.valid(id);return this;}
    private void terrace(double w,double d){
        boolean garden=zone==3;
        shadow(0,-.62,.05,w+1.55,d+1.3);
        box(0,-.22,0,w*2+.29,.4,d*2+.29,garden?0x917049:WOOD,.08);
        if(garden){
            box(0,-.018,0,w*2+.22,.074,d*2+.22,0x93c779,.033);
            for(int i=0;i<72;i++){
                double x=(w-.17)*(2*((i*31)%73)/72.-1),z=(d-.17)*(2*((i*11)%73)/72.-1);
                ball(x,.018,z,.09,.009,.066,i%3==0?0x7ab465:0xb1d680);
            }
            for(int i=-2;i<=2;i++){
                double x=i*w*.47;
                rod(x,0,-d-.62,x,1.66,-d-.62,.109,WOOD);
                for(int n=-1;n<=1;n++)ball(x+n*.44,1.84+.38*(1-n*n),-d-.64,.75,.89,.69,n==0?0x66ad69:0x489568);
                for(int n=0;n<6;n++)ball(x+.78*sin(n*2.36),1.67+n*.145,-d-.08,.094,.1,.096,n%2==0?0xff9164:GOLD);
            }
        }else{
            int rows=(int)ceil(2*d/.28);
            for(int n=0;n<rows;n++)box(0,-.022,-d+(n+.5)*d*2/rows,w*2+.22,.072,2*d/rows-.008,n%2==0?0xd7976b:0xe4ac80,.008);
            for(double x:new double[]{-w-.05,w+.05})rod(x,0,-d,x,3.14,-d,.066,WOOD);
            rod(-w,3.14,-d,w,3.14,-d,.073,WOOD);
            for(int i=-3;i<=3;i++){
                double x=i*w*.28,h=2.53-.16*cos(i*1.72);
                rod(x,3.13,-d,x,h,-d,.014,WOOD);
                pot(x,h-.2,-d,.42,0xe89164);
                for(int n=0;n<4;n++)ball(x+.115*sin(n*1.5),h-.036*n,-d+.168,.065,.064,.067,n%2==0?PINK:IVORY);
            }
        }
        for(int axis=0;axis<2;axis++){
            double span=axis==0?w:d;
            int n=(int)ceil(span*(garden?4:5));
            for(int j=0;j<=n;j++){
                double a=span*(2.*j/n-1);
                box(axis==0?a:-w,.49,axis==0?-d:a,garden?.13:.055,.98,garden?.13:.055,garden?IVORY:INK,.01);
            }
            for(double y:new double[]{.16,.95})box(axis==0?0:-w,y,axis==0?-d:0,axis==0?2*w+.18:.12,.1,axis==0?.12:2*d+.18,garden?PINE:WOOD);
        }
        for(int i=0;i<13;i++){
            double z=d*(2*i/12.-1);
            ball(-w-.2,garden?.49:1.09,z,.26,.21,.28,0x4b9a64);
            ball(-w-.14,garden?.68:1.25,z+.045,.116,.08,.11,i%3==0?IVORY:i%2==0?GOLD:PINK);
        }
    }
    // Wearables use local offsets from the sampled head and collar joints.
    private void outfit(int id){
        int cloth=id==BERET?0x974956:id==KITCAP?0x3d4774:0x548f88;
        if(id==BERET){
            ball(.028,.138,-.013,.222,.076,.222,cloth);
            rod(.05,.17,0,.057,.227,.017,.019,cloth);
            tube(0,.104,0,0,.131,0,.185,.19,0x663749);
            ball(.092,.142,.178,.024,.023,.019,GOLD);
        }else if(id==KITCAP){
            ball(0,.124,-.021,.203,.069,.186,cloth);
            for(int s:new int[]{-1,1}){
                tube(s*.12,.134,.022,s*.154,.299,.008,.079,.008,cloth);
                tube(s*.12,.153,.06,s*.15,.26,.028,.051,.004,PINK);
            }
        }else{
            ball(0,.13,0,.197,.125,.187,cloth);
            tube(0,.086,0,0,.135,0,.209,.205,IVORY);
            ball(.037,.262,0,.051,.054,.051,IVORY);
        }
        // The neck origin is encoded one metre below the hat for a second attachment.
        if(id==BERET||id==KITCAP){
            tube(0,-1.116,0,0,-.991,0,.265,.107,cloth);
            tube(0,-1.13,0,0,-1.115,0,.27,.266,id==BERET?GOLD:IVORY);
            ball(0,-1.079,.224,.026,.028,.019,GOLD);
        }else{
            ball(0,-1,.012,.174,.051,.155,IVORY);
            ball(0,-1.046,.026,.19,.051,.147,cloth);
            box(.075,-1.166,.167,.085,.248,.056,cloth,.022);
            box(.075,-1.259,.17,.087,.029,.06,IVORY,.008);
        }
    }
    private void appliance(boolean oven){
        if(oven){
            box(0,.51,0,.74,.96,.65,0x597178,.055);
            box(0,.48,.335,.65,.61,.05,0x283542,.048);
            box(0,.45,.367,.52,.35,.03,0x9c6954,.05);
            for(int i=-1;i<=1;i++)ball(.149*i,.426,.385,.071,.066,.025,LIT|0xf1bb6d);
            box(0,.75,.38,.56,.055,.08,IVORY);
            for(int i=-1;i<=1;i++)rod(i*.195,.889,.29,i*.195,.889,.37,.055,OAK);
            box(0,1,0,.75,.056,.67,IVORY);
            for(int i:new int[]{-1,1})rod(i*.18,1.03,0,i*.18,1.048,0,.153,INK);
        }else{
            box(0,1.12,0,1.36,2.15,.65,0x4d8684,.074);
            box(0,.775,.236,1.38,1.42,.29,0x9ed9ca,.07);
            box(0,1.855,.236,1.38,.69,.29,0xbbe8cf,.065);
            for(double h:new double[]{1.29,1.69})box(-.37,h,.39,.45,.068,.054,IVORY,.02);
            box(.22,1.1,.394,.37,.43,.026,0xfff5c6);
            for(int i=0;i<3;i++)box(.22,1.16-i*.085,.411,.219,.02,.016,0xc28a76);
            ball(.22,1.3,.423,.054,.055,.018,PINK);
        }
    }
    private void shell(){
        double w=size.x,d=size.z;
        if(RoomSpaces.outside(zone)){terrace(w,d);return;}
        shadow(.03,-.53,.05,w+1.55,d+1.30);
        box(0,-.245,0,2*w+.38,.43,2*d+.37,WOOD,.12);
        box(0,-.095,0,2*w+.42,.19,2*d+.41,OAK,.065);
        int rows=(int)round((2*d+.19)/.43),columns=(int)ceil(2*w/2.48);
        int[] boards={0xebb887,0xf6c895,0xf0be8c,0xf8ce9e,0xeebf94};
        double pitch=(2*d+.19)/rows,plank=(2*w+.24)/columns;
        for(int j=0;j<rows;j++){
            double z=(j+.5-rows*.5)*pitch;
            double edge=-w-.12;
            for(int k=0;k<columns;k++){
                double end=k==columns-1?w+.12:-w-.12+(k+1)*plank+.38*((j%3)-1);
                box((edge+end)/2,.004,z,end-edge-.012,.023,pitch-.01,boards[(j*2+k)%5],.007);
                edge=end;
            }
        }
        if(zone==2){
            int nx=(int)ceil(2*w/.73),nz=(int)ceil(2*d/.73);
            for(int i=0;i<nx;i++)for(int j=0;j<nz;j++)
                box(-w+(i+.5)*2*w/nx,.018,-d+(j+.5)*2*d/nz,2*w/nx-.009,.016,2*d/nz-.009,(i+j)%2==0?0xeef2dd:0x99cfbf,0);
            box(1.35,2.78,-d+.136,2.25,.084,.09,WOOD);
            for(int i=0;i<6;i++){
                double x=.52+i*.34;
                rod(x,2.8,-d+.16,x,2.54,-d+.16,.027,INK);
                if(i%2==0)rod(x,2.42,-d+.12,x,2.42,-d+.19,.151,i==2?PINK:INK);
                else ball(x,2.48,-d+.16,.075,.116,.03,0xb49369);
            }
        }
        box(0,1.67,-d-.10,2*w+.38,3.65,.2,0xffebcf);
        box(-w-.10,1.67,0,.2,3.65,2*d+.24,0xfff1cf);
        for(int j=0;j<2;j++){
            double h=j==0?.47:.96;
            int c=j==0?0x83bfb8:0x519c99;
            box(0,h,-d+.035,2*w+.06,j==0?.97:.09,j==0?.073:.145,c);
            box(-w+.035,h,0,j==0?.073:.145,j==0?.97:.09,2*d+.08,c);
        }
        int front=(int)round(w*2/.44),sideCount=(int)round(d*2/.45);
        for(int i=0;i<front;i++)box(w*((2*i+1.0)/front-1),.47,-d+.086,.043,.89,.03,0xa1d2c1);
        for(int i=0;i<sideCount;i++)box(-w+.083,.47,d*((2*i+1.0)/sideCount-1),.03,.89,.043,0xa1d2c1);
        for(double h:new double[]{.08,3.47}){
            box(0,h,-d-.07,2*w+.45,.15,.33,h>1?OAK:IVORY,.035);
            box(-w-.07,h,0,.33,.15,2*d+.38,h>1?OAK:IVORY,.035);
        }
        for(double x:new double[]{-w+.05,w+.03})box(x,1.71,-d+.03,.16,3.43,.16,OAK,.035);
        box(-w-.05,1.68,d+.01,.26,3.57,.19,OAK,.035);
        // Translate wall decorations as rigid groups to preserve their proportions.
        int window=len;
        // Seaside window, muntins, horizon and tied drapes.
        box(-3.13,2.10,.44,.155,2.17,2.72,WOOD,.06);
        box(-3.036,2.10,.44,.06,1.95,2.48,SKY|0x8ee0fc);
        box(-2.996,1.40,.44,.025,.49,2.45,SKY|0x53bacc);
        for(int i=0;i<3;i++){
            double z=.08+i*.21;
            ball(-2.99,2.53+(i==1?.06:0),z,.019,i==1?.16:.105,.18,SKY|0xfffcf1);
        }
        ball(-2.988,2.78,-.36,.026,.19,.19,LIT|0xffec99);
        for(int i=0;i<3;i++){
            box(-2.96,1.11+i*.99,.44,.092,.078,2.58,IVORY);
            box(-2.96,2.1,-.8+i*1.24,.092,2.04,.074,IVORY);
        }
        box(-2.987,1.06,.44,.43,.105,2.95,PINE,.04);
        pot(-2.87,1.117,1.34,.39,0xffa88c);
        rod(-2.86,3.24,-1.09,-2.86,3.24,1.97,.036,WOOD);
        for(int side:new int[]{-1,1}){
            double z=.44+side*1.31;
            ball(-2.86,3.24,z+.22*side,.07,.07,.07,GOLD);
            for(int i=-1;i<=1;i++){
                int c=i==0?0x7dbac0:0xa3dad5;
                tube(-2.83,1.75,z+i*.066,-2.83,3.225,z+i*.16,.088,.143,c);
                tube(-2.83,1.13,z+i*.13,-2.83,1.76,z+i*.066,.123,.085,c);
            }
            ball(-2.82,1.74,z,.16,.071,.27,0xffc05f);
        }
        shift(window,3.2-w,0);
        int clock=len;
        // Wall clock, framed mountain print, string of lights.
        rod(-1.77,2.75,-2.68,-1.77,2.75,-2.53,.403,WOOD);
        rod(-1.77,2.75,-2.53,-1.77,2.75,-2.50,.343,IVORY);
        for(int i=0;i<12;i++)ball(-1.77+.285*cos(i*PI/6),2.75+.285*sin(i*PI/6),-2.486,.014,.014,.017,WOOD);
        if(!moving)rod(-1.77,2.75,-2.47,-1.89,2.85,-2.47,.026,INK);
        if(!moving)rod(-1.77,2.75,-2.473,-1.60,2.91,-2.473,.018,INK);
        ball(-1.77,2.75,-2.45,.041,.041,.036,PINK);
        shift(clock,-(w-3.2)*.69,2.7-d);
        int frame=len;
        box(1.81,2.1,-2.63,1.41,1.1,.11,WOOD,.047);
        box(1.81,2.1,-2.563,1.30,.99,.035,IVORY);
        box(1.81,2.1,-2.535,1.13,.81,.02,0x85cada);
        ball(2.07,2.25,-2.51,.16,.16,.025,0xffdc86);
        for(int i=0;i<2;i++)tube(1.58+i*.43,1.72,-2.49,1.58+i*.43,2.24-i*.13,-2.49,.33,0,i==0?0x528783:0x72a697);
        shift(frame,(w-3.2)*.67,2.7-d);
        double first=-.97-(w-3.2)*.69;
        int count=(int)round((w-first)/.35);
        double step=(w-first-.012)/count;
        for(int i=0;i<count;i++){
            double a=first+i*step,y=3.34-.47*sin(i*PI/count);
            rod(a,y,.21-d,a+step,3.34-.47*sin((i+1)*PI/count),.21-d,.014,WOOD);
            if(i>0)ball(a,y-.052,.22-d,.061,.075,.061,LIT|(i%2==0?0xffdd80:0xffaf75));
        }
        disk(-.08,.021,.51,2.03,1.54,0xab6565,1,false);
        disk(-.08,.023,.51,1.985,1.5,IVORY,1,false);
        disk(-.08,.025,.51,1.91,1.41,0xe28e80,1,false);
        disk(-.08,.027,.51,1.72,1.25,0xffd9ae,1,false);
        disk(-.08,.029,.51,1.67,1.20,0xf6ad94,1,false);
        for(int i=0;i<32;i++)disk(-.08+1.817*cos(i*PI/16),.03,.51+1.332*sin(i*PI/16),.038,.038,IVORY,1,false);
    }
    private void bed(){
        box(0,.275,0,1.79,.38,2.81,WOOD,.08);
        box(0,.46,0,1.83,.14,2.85,OAK,.045);
        box(0,.62,-1.327,1.83,1.14,.16,PINE,.1);
        for(double x:new double[]{-.835,.835}){
            box(x,.68,-1.33,.16,1.24,.188,WOOD,.04);
            ball(x,1.30,-1.33,.104,.10,.104,GOLD);
        }
        box(0,.62,.015,1.72,.267,2.62,IVORY,.12);
        for(int i=-1;i<=1;i+=2){
            box(i*.395,.84,-.85,.728,.25,.575,0xfffff6,.14);
            ball(i*.395,.955,-.85,.25,.036,.195,0xfffff6);
        }
        box(0,.768,.467,1.79,.273,1.88,0x768cdf,.127);
        box(0,.88,-.32,1.82,.172,.36,0xb3d1ff,.068);
        for(int i=0;i<2;i++)box(0,.91,.94+i*.13,1.61,.014,.059,0xb8e0ff);
        for(int i=0;i<4;i++)for(int j=0;j<3;j++){
            double x=-.586+i*.39,z=.046+j*.32;
            disk(x,.91,z,.076,.024,0xffe0a0,1,false);
            disk(x,.913,z,.024,.073,0xffe0a0,1,false);
        }
    }
    private void shelf(){
        box(0,1, -.25,1.80,1.87,.08,0x85523c);
        for(double x:new double[]{-.86,.86})box(x,.999,0,.113,1.93,.59,OAK,.03);
        for(int j=0;j<4;j++)box(0,.155+.59*j,0,1.847,.105,.609,PINE,.03);
        int[] spines={0x66b0ab,0xf1976c,0x586ca3,0xf3cc74,0x95ba82,0xf0dfca};
        for(int j=0;j<3;j++){
            for(int i=0;i<6;i++){
                if(j==0&&i>2)break;
                double x=(j==1?-.154:-.716)+i*.146,h=.316+.042*((i+2*j)%4),y=.211+.59*j;
                box(x,y+h*.5,.061,.126,h,.39,spines[(j*3+i)%6]);
                box(x,y+.105,.262,.089,.018,.014,IVORY);
            }
            if(j==0){
                box(.36,.406,.01,.76,.38,.51,0xcb8971,.04);
                box(.36,.44,.277,.26,.089,.03,IVORY);
            }
            if(j==1)for(int i=0;i<3;i++)box(-.51,.852+i*.092,.06,.5,.084,.411,spines[i+1]);
        }
        pot(.54,1.388,0,.36,0xf3c48c);
        star(.46,2.176,0,.201,LIT|0xffce6b);
        rod(.46,1.94,0,.46,2.10,0,.031,WOOD);
        box(-.45,2.058,0,.44,.16,.36,MINT,.035);
        box(-.45,2.153,0,.47,.06,.38,PINE);
    }
    private void chair(){
        for(int i:new int[]{-1,1})for(int j:new int[]{-1,1})
            tube(i*.54,.042,j*.46,i*.46,.27,j*.4,.052,.077,WOOD);
        box(0,.29,0,1.39,.25,1.225,0xd48942,.14);
        box(0,.84,-.477,1.405,1.03,.34,0xffbf56,.164);
        box(0,.485,.118,1.16,.21,1,0xffd680,.129);
        for(int i:new int[]{-1,1}){
            box(i*.605,.58,.05,.26,.495,1.145,0xffc867,.122);
            ball(i*.32,1.11,-.307,.039,.039,.026,0xe09d44);
        }
        box(-.076,.91,-.296,.68,.50,.19,0xfff4c6,.088);
        star(-.076,.93,-.19,.154,0xff9f69);
    }
    private void table(){
        for(int i:new int[]{-1,1})for(int j:new int[]{-1,1})
            tube(i*.515,.04,j*.316,i*.444,.481,j*.245,.044,.062,WOOD);
        box(0,.481,0,1.32,.11,.90,WOOD,.18);
        box(0,.548,0,1.38,.095,.946,PINE,.19);
        box(-.2,.62,.076,.61,.047,.413,BLUE,.015);
        for(int i:new int[]{-1,1}){
            box(-.2+i*.145,.654,.076,.274,.035,.381,IVORY);
            for(int j=0;j<4;j++)box(-.2+i*.145,.674,.003+.055*j,.171,.004,.009,0xb78e69);
        }
        rod(.361,.597,-.121,.361,.62,-.121,.171,IVORY);
        tube(.361,.62,-.121,.361,.829,-.121,.103,.128,0xd66c5b);
        rod(.361,.828,-.121,.361,.832,-.121,.107,0x704b39);
        ball(.492,.726,-.121,.066,.076,.034,0xd66c5b);
    }
    private void feet(double x,double z,double height,int color){
        for(int a:new int[]{-1,1})for(int b:new int[]{-1,1})
            tube(a*x,.04,b*z,a*x*.92,height,b*z*.92,.043,.065,color);
    }
    private void sofa(){
        feet(.84,.37,.23,WOOD);
        box(0,.26,0,2.02,.24,.94,0x398784,.085);
        box(0,.64,-.366,2.02,.91,.23,0x50a39b,.1);
        for(int i:new int[]{-1,1}){
            box(i*.442,.841,-.274,.864,.60,.328,0x89d4c0,.141);
            box(i*.422,.44,.111,.826,.227,.757,0xa4e3cf,.10);
            box(i*.926,.538,.025,.226,.46,.947,0x69b8ab,.103);
            for(int j:new int[]{-1,1})ball(i*.436+j*.205,.927,-.112,.031,.031,.012,0x55a396);
            box(i*.607,.731,.014,.354,.369,.221,i<0?0xffcf84:0xffaaa3,.092);
            star(i*.607,.731,.133,.10,IVORY);
        }
        box(0,.286,.477,1.74,.034,.02,0x76bdac);
    }
    private void desk(){
        feet(.702,.308,.787,WOOD);
        box(0,.714,-.03,1.53,.149,.689,WOOD,.032);
        box(0,.807,0,1.623,.112,.805,PINE,.055);
        for(int i:new int[]{-1,1}){
            box(i*.377,.705,.329,.723,.132,.038,OAK);
            rod(i*.377,.702,.35,i*.377,.702,.389,.034,GOLD);
        }
        // Open notebook, pencil and a small lit task lamp.
        box(.04,.883,.13,.535,.036,.363,BLUE,.012);
        for(int i:new int[]{-1,1}){
            box(.04+.126*i,.908,.129,.238,.020,.331,IVORY);
            for(int j=0;j<4;j++)box(.04+.126*i,.92,.059+.046*j,.155,.005,.011,0xca9d84,0);
        }
        rod(.335,.891,.29,.409,.891,.029,.016,PINK);
        rod(-.548,.86,-.138,-.548,.897,-.138,.148,MINT);
        rod(-.548,.896,-.138,-.658,1.257,-.18,.029,0x336c70);
        rod(-.658,1.257,-.18,-.41,1.433,-.09,.027,GOLD);
        tube(-.41,1.269,-.09,-.41,1.474,-.09,.177,.085,0x4aaba7);
        ball(-.41,1.268,-.09,.101,.051,.101,LIT|0xffebad);
        for(int i=0;i<3;i++)box(.554,.907+i*.086,-.131,.372,.081,.345,new int[]{PINK,BLUE,OAK}[i]);
        pot(.562,1.126,-.127,.235,IVORY);
    }
    private void wardrobe(){
        feet(.565,.282,.193,WOOD);
        box(0,1.166,-.023,1.359,2.04,.679,WOOD,.068);
        box(0,2.217,0,1.44,.113,.784,PINE,.045);
        box(0,2.291,0,1.299,.053,.685,OAK);
        for(int i:new int[]{-1,1}){
            double x=i*.326;
            box(x,1.391,.329,.62,1.49,.063,0xf5c395,.028);
            box(x,1.391,.366,.521,1.356,.024,0xffdfab,.07);
            box(x,.398,.325,.62,.416,.062,OAK,.02);
            ball(x,.398,.369,.047,.047,.03,GOLD);
            rod(.124*i,1.156,.39,.124*i,1.43,.39,.024,0xbd714b);
            star(x,1.846,.388,.103,0xf2aa5b);
        }
    }
    private void nightstand(){
        feet(.276,.221,.18,WOOD);
        box(0,.388,-.021,.678,.54,.585,OAK,.044);
        for(int i=0;i<2;i++){
            double y=.265+i*.245;
            box(0,y,.28,.603,.22,.05,i==1?IVORY:0xf8ce91,.028);
            ball(0,y,.308,.044,.044,.031,WOOD);
        }
        box(0,.686,0,.743,.099,.662,PINE,.035);
        // Bunny night-light.
        rod(0,.726,0,0,.777,0,.177,0xf2a871);
        ball(0,.902,0,.167,.159,.147,LIT|0xffe9ac);
        for(int i:new int[]{-1,1}){
            ball(i*.068,1.063,0,.048,.101,.041,LIT|0xffedc6);
            ball(i*.063,.918,.137,.014,.018,.01,INK);
            ball(i*.104,.876,.116,.023,.011,.013,PINK);
        }
        ball(0,.897,.149,.014,.01,.007,0xb47759);
    }
    private void tank(){
        feet(.609,.273,.18,0x725344);
        box(0,.412,0,1.382,.564,.641,0x386869,.057);
        for(int i:new int[]{-1,1}){
            box(i*.329,.406,.316,.62,.49,.046,MINT,.032);
            ball(i*.084,.48,.338,.029,.029,.019,GOLD);
        }
        box(0,.694,0,1.462,.083,.693,WOOD,.024);
        box(0,1.066,-.147,1.356,.69,.352,0x3289ae,.026);
        box(0,1.309,.04,1.36,.193,.032,0x55c8d0);
        box(0,.782,.091,1.36,.111,.445,0xf4d8a6,.032);
        for(int i:new int[]{-1,1}){
            box(i*.693,1.093,0,.049,.73,.663,0x316475,.019);
            for(int j=0;j<3;j++){
                double x=i*(.591-.082*j);
                rod(x,.816,.139,x+i*.062,1.16-.094*j,.113,.03,j==1?0x75c785:0x2dae96);
                ball(x,.845,.225,.071,.052,.074,j==0?0xb08772:0xe2b99a);
            }
            if(moving)continue;
            double x=i*.222,y=i<0?1.19:1.013;
            int fish=i<0?0xffb344:0xff7959;
            ball(x,y,.157,.162,.087,.066,fish);
            tube(x+i*.11,y,.157,x+i*.219,y,.157,.009,.087,fish);
            ball(x-i*.032,y,.167,.023,.089,.062,IVORY);
            ball(x-i*.088,y+.022,.214,.018,.02,.012,INK);
            for(int j=0;j<3;j++)ball(x-i*.18-.028*j,y+.044+.055*j,.21,.017,.017,.017,LIT|0xb7fff6);
        }
        box(0,1.433,0,1.46,.091,.696,0x31536c,.038);
        box(0,1.391,.313,1.316,.043,.029,LIT|0x94fff6);
        rod(-.611,.964,.328,-.519,1.094,.328,.01,LIT|0xbdeefa);
        rod(-.596,1.041,.329,-.54,1.119,.329,.009,LIT|0xbdeefa);
    }
    private void mirror(){
        box(0,.103,0,.898,.119,.602,OAK,.061);
        for(int i:new int[]{-1,1}){
            rod(i*.399,.113,0,i*.399,1.243,0,.045,WOOD);
            ball(i*.399,1.22,0,.069,.069,.069,GOLD);
        }
        box(0,1.011,0,.71,1.368,.094,PINE,.03);
        rod(0,1.69,-.046,0,1.69,.046,.356,PINE);
        box(0,1.035,.056,.616,1.298,.027,0xa9d0e6,.012);
        rod(0,1.679,.047,0,1.679,.069,.308,0xa9d0e6);
        for(int i=0;i<2;i++)rod(-.224,1.203+i*.145,.078,.202,1.619+i*.145,.078,.018,0xe4f8ff);
        star(.17,.627,.081,.055,IVORY);
    }
    private void record(){
        feet(.544,.254,.265,WOOD);
        box(0,.493,0,1.244,.544,.637,0x97533b,.041);
        box(0,.776,0,1.296,.074,.704,PINE,.033);
        for(int i:new int[]{-1,1}){
            box(i*.392,.492,.308,.411,.44,.047,0x643f46,.025);
            rod(i*.392,.478,.337,i*.392,.478,.358,.164,INK);
            rod(i*.392,.478,.359,i*.392,.478,.365,.115,0x514f6a);
            ball(i*.392,.478,.363,.055,.055,.011,GOLD);
            ball(i*.092,.421,.338,.034,.034,.026,OAK);
        }
        box(0,.603,.321,.287,.083,.038,LIT|0xffb974);
        box(-.169,.857,.005,.769,.093,.628,WOOD,.035);
        rod(-.211,.907,0,-.211,.94,0,.276,INK);
        rod(-.211,.94,0,-.211,.954,0,.081,PINK);
        rod(-.211,.952,0,-.211,.973,0,.019,GOLD);
        rod(.103,.904,-.204,.103,1.039,-.204,.04,GOLD);
        rod(.103,1.033,-.204,-.043,.98,.083,.023,PINE);
        for(int i=0;i<3;i++)box(.422,.853+.08*i,0,.291,.072,.428,new int[]{MINT,IVORY,PINK}[i]);
    }
    private void cat(){
        disk(0,.093,0,.529,.43,0xcb775b,1,false);
        ball(0,.201,0,.546,.175,.464,0xf0887b);
        ball(0,.269,0,.514,.133,.436,0xffd4b3);
        if(moving)return;
        ball(.044,.419,-.035,.35,.223,.249,0xf3a04a);
        ball(-.19,.535,.111,.192,.174,.162,0xffc576);
        for(int i:new int[]{-1,1}){
            double x=-.19+i*.104;
            tube(x,.632,.1,x+i*.04,.776,.082,.078,.01,0xdf8328);
            ball(x,.642,.143,.042,.066,.029,PINK);
            ball(x,.396,.232,.078,.047,.082,IVORY);
            rod(-.19+i*.057,.55,.266,-.19+i*.091,.538,.255,.01,INK);
            rod(-.19+i*.091,.538,.255,-.19+i*.113,.555,.243,.01,INK);
        }
        ball(-.19,.493,.26,.098,.055,.024,IVORY);
        ball(-.19,.509,.284,.023,.014,.012,0xb7635a);
        for(int i=0;i<8;i++){
            double a=-.32+i*.299;
            ball(.138+.255*cos(a),.421,.203*sin(a),.079,.077,.081,
                i==7?IVORY:i%3==0?0xd67a2a:0xffbf63);
        }
    }
    private void lamp(){
        rod(0,.034,0,0,.119,0,.274,WOOD);
        rod(0,.107,0,0,1.781,0,.045,0x986240);
        ball(0,1.642,0,.147,.162,.147,LIT|0xffe79f);
        tube(0,1.61,0,0,2.052,0,.368,.211,LIT|0xffdb87);
        rod(0,1.606,0,0,1.644,0,.373,0xffaf59);
        rod(0,2.028,0,0,2.06,0,.215,0xd79244);
        rod(.18,1.385,0,.18,1.635,0,.011,WOOD);
        ball(.18,1.38,0,.036,.043,.036,GOLD);
    }
    private void whale(){
        ball(0,.351,.06,.427,.34,.371,0x5f96db);
        ball(0,.20,.116,.369,.158,.308,0xc1edfa);
        for(int i:new int[]{-1,1}){
            ball(i*.416,.25,.065,.115,.08,.116,0x70addb);
            ball(i*.173,.368,.393,.036,.044,.031,INK);
            ball(i*.163,.382,.419,.011,.012,.009,IVORY);
            ball(i*.24,.318,.364,.049,.025,.019,PINK);
            ball(i*.133,.444,-.36,.173,.063,.103,0x5f96db);
        }
        rod(0,.275,-.17,0,.441,-.36,.072,0x5f96db);
        ball(0,.31,.432,.035,.012,.009,INK);
    }
    // A local collectible figure. It never infers or advertises the agent's current activity.
    private void figure(boolean self){
        int hair=0x415295,tip=0x639ce3,skin=0xffdcc9,lace=0xfff6f0,skirt=0x293571;
        if(self){hair=0xd9dce7;tip=0xffcbd7;skirt=0x43354f;}
        ball(0,.933,-.179,.453,.561,.293,hair);
        for(int i:new int[]{-1,1}){
            ball(i*.34,.765,-.115,.152,.436,.168,self?0xb5bcd2:0x5267b9);
            ball(i*.383,.47,-.13,.143,.155,.144,tip);
            rod(i*.107,.135,.02,i*.107,.373,.02,.068,lace);
            ball(i*.107,.123,.047,.095,.077,.127,skirt);
            rod(i*.193,.772,0,i*.295,.518,.105,.083,skirt);
            ball(i*.29,.535,.102,.092,.061,.091,lace);
            ball(i*.308,.47,.127,.067,.072,.067,skin);
        }
        tube(0,.316,0,0,.84,0,.332,.127,skirt);
        for(int i=0;i<16;i++)ball(.302*sin(i*.3927),.315,.302*cos(i*.3927),.07,.044,.069,lace);
        ball(0,.50,.205,.186,.18,.097,lace);
        ball(0,.54,.302,.064,.04,.018,tip);
        for(int i:new int[]{-1,1})ball(i*.059,.698,.194,.076,.043,.035,BLUE);
        ball(0,.696,.226,.031,.034,.034,GOLD);
        // Head, swept fringe, lace crown and ahoge.
        ball(0,1.171,-.03,.464,.446,.409,hair);
        ball(0,1.104,.089,.394,.347,.359,skin);
        for(int i:new int[]{-1,1}){
            ball(i*.355,1.131,.235,.117,.303,.147,self?0xeeeeff:0x4c61ad);
            ball(i*.317,.912,.248,.078,.14,.077,tip);
            ball(i*.221,1.382,.284,.165,.164,.127,self?0xeeeeff:0x4c61ad);
            ball(i*.234,1.033,.383,.062,.026,.022,0xff9e99);
        }
        ball(-.015,1.394,.332,.147,.209,.117,self?0xe0e1ed:0x5065b1);
        ball(-.028,.970,.429,.03,.011,.012,0x9d5858);
        for(int i=0;i<11;i++){
            double a=.37+i*.24;
            ball(.432*cos(a),1.179+.405*sin(a),.098,.078,.068,.083,lace);
        }
        for(int j=0;j<8;j++){
            double a=PI*j/8,b=PI*(j+1)/8;
            rod(-.105+.103*cos(a),1.605+.096*sin(a),.009,-.105+.103*cos(b),1.605+.096*sin(b),.009,.016,hair);
        }
        for(int i:new int[]{-1,1})ball(.37+i*.06,1.339,.343,.062,.076,.036,0x60d6ec);
        ball(.37,1.339,.379,.033,.041,.029,GOLD);
    }
    private void eyes(boolean blink,boolean red){
        for(int i:new int[]{-1,1}){
            double x=i*.149;
            if(blink){ball(x,1.103,.435,.082,.014,.018,INK);continue;}
            ball(x,1.11,.425,.086,.117,.038,0x232954);
            ball(x,1.099,.442,.073,.099,.039,red?0xaa3156:0x5b54af);
            ball(x,1.065,.46,.062,.06,.027,red?0xff8f94:0x829dff);
            ball(x-.022,1.146,.478,.025,.026,.012,0xffffff);
            ball(x+.029,1.073,.488,.013,.014,.008,0xffffff);
        }
    }
    private void marker(boolean blocked){
        int c=blocked?0xff5257:0x24c2ad;
        for(int i:new int[]{-1,1}){
            box(.483*i,.046,0,.034,.014,1,c|LIT);
            box(0,.046,.483*i,.96,.014,.034,c|LIT);
        }
    }
    private void fish(int color){
        ball(0,0,0,.132,.076,.054,color);
        tube(-.096,0,0,-.187,0,0,.012,.068,color);
        ball(.021,0,0,.019,.077,.056,IVORY);
        for(int sign:new int[]{-1,1}){
            ball(.074,.019,sign*.044,.016,.017,.011,INK);
            ball(-.024,-.028,sign*.05,.049,.022,.014,0xffc879);
        }
    }
    private void kitten(boolean eyesClosed){
        ball(0,0,0,.173,.153,.154,0xfab45d);
        for(int i:new int[]{-1,1}){
            tube(i*.095,.092,0,i*.132,.228,-.019,.069,.008,0xed8730);
            ball(i*.104,.137,.043,.03,.056,.019,0xff9d9e);
            ball(i*.053,-.041,.126,.068,.049,.042,IVORY);
            ball(i*.119,-.031,.109,.027,.013,.012,PINK);
            if(eyesClosed){
                rod(i*.048,.014,.148,i*.075,.002,.14,.008,INK);
                rod(i*.075,.002,.14,i*.095,.016,.135,.008,INK);
            }else{
                ball(i*.073,.018,.138,.024,.034,.018,INK);
                ball(i*.071,.03,.155,.008,.009,.006,IVORY);
            }
            for(int j=0;j<2;j++)
                rod(i*.092,-.043-.02*j,.139,i*.196,-.042-.038*j,.135,.004,0x915948);
        }
        for(int i=-1;i<=1;i++)ball(i*.047,.105,.096,.012,.038,.017,0xd97e32);
        ball(0,-.023,.168,.02,.014,.01,0xad5f56);
    }
    private void shapedPart(int id){
        switch(id){
            case GINGER:fish(0xffb344);break;
            case CORAL:fish(0xff7959);break;
            case PEARL:ball(0,0,0,.018,.018,.018,LIT|0xb8fff6);break;
            case FLAKE:ball(0,0,0,.026,.026,.026,LIT|0xfffaff);break;
            case DROP:rod(0,-.06,.012,0,.06,-.012,.009,LIT|0xd5f7ff);break;
            case SHOWER:rod(0,-.031,0,0,.031,0,.013,LIT|0x76e8fc);break;
            case CLOUD:
                for(int j=-1;j<=1;j++)ball(0,j==0?.112:0,j*.28,.012,j==0?.227:.136,.309,SKY|0xb5cee4);
                break;
            case HAND_H:case HAND_M:rod(0,-.028,0,0,id==HAND_H?.163:.247,0,id==HAND_H?.026:.016,INK);break;
            case DISC:
                rod(0,0,0,0,.008,0,.269,0x343253);
                for(int i=1;i<=3;i++)rod(0,.009,0,0,.009+i*.001,0,.262-i*.048,i==2?0x454461:0x383953);
                rod(0,.012,0,0,.016,0,.086,PINK);
                rod(.11,.016,0,.232,.016,0,.007,0xfee1a2);break;
            case FLOWER:
                rod(0,-.24,0,0,0,0,.012,0x38916b);
                for(int j=0;j<5;j++){
                    double t=2*PI*j/5;
                    ball(.062*cos(t),.062*sin(t),0,.056,.052,.026,0xff95b0);
                }
                ball(0,0,.026,.047,.048,.029,LIT|0xffdf70);break;
            case KIT_BODY:
                ball(0,0,0,.15,.161,.25,0xf49d46);
                ball(0,-.043,.099,.128,.119,.159,IVORY);
                for(int i=-1;i<=1;i++)ball(0,.113,i*.079,.103,.048,.02,0xdb7b26);
                break;
            case KIT_FACE:case KIT_DOZE:kitten(id==KIT_DOZE);break;
            case KIT_FOOT:
                tube(0,-.111,0,0,.024,0,.044,.058,0xe79142);
                ball(0,-.134,.023,.053,.044,.066,IVORY);break;
            case TAIL:
                for(int i=0;i<8;i++){
                    double t=i*.20;
                    ball(0,.231*sin(t),-.181*cos(t)-.065,.049,.052,.059,i==7?IVORY:i%3==1?0xcc7125:0xf1a44f);
                }break;
            case HEART:
                for(int i:new int[]{-1,1}){
                    ball(i*.045,.03,0,.057,.06,.044,LIT|0xff7291);
                    tube(i*.044,.018,0,0,-.078,0,.056,.01,LIT|0xff7291);
                }break;
            case KSHADOW:shadow(0,.035,0,.225,.282);break;
            case CRUMB:ball(0,0,0,.024,.02,.024,0xf4be4f);break;
            default:throw new IllegalArgumentException();
        }
    }
    private void book(){
        for(int sign:new int[]{-1,1}){
            double x=.104*sign;
            box(x,0,0,.208,.244,.031,0xfce8be,.012);
            box(x,0,.023,.219,.255,.016,0x407f91,.008);
            box(x,-.088,.034,.162,.009,.005,GOLD,.002);
            box(x,.088,.034,.162,.009,.005,GOLD,.002);
            star(x,.012,.038,.045,0xffd484);
        }
        box(0,0,.026,.021,.26,.024,0x305767,.006);
        box(-.024,-.112,.009,.014,.086,.008,0xde6963,.004);
    }
    private void cup(){
        tube(0,-.082,0,0,.083,0,.077,.096,IVORY);
        tube(0,.08,0,0,.086,0,.079,.079,0xad5934);
        tube(0,.038,0,0,.058,0,.093,.095,0x5bb7b6);
        for(int i=0;i<9;i++){
            double a=-1.72+i*3.44/9,b=a+3.44/9;
            tube(.085+.069*Math.cos(a),.059*Math.sin(a),0,.085+.069*Math.cos(b),.059*Math.sin(b),0,.014,.014,IVORY);
        }
    }
    float[] mesh(int id){
        len=0;
        if(id<RoomPlan.COUNT){
            float[] d=RoomPlan.SPEC[id];
            shadow(0,.036,0,d[0]*.693,d[1]*.68);
        }
        switch(id){
            case PETAL:
                ball(0,0,0,.028,.012,.018,0xff9fb7);
                ball(.018,.012,0,.015,.009,.012,0xffd3d9);break;
            case PETAL+1:ball(0,0,0,.019,.019,.019,LIT|0xffec79);break;
            case PETAL+2:
                ball(0,0,0,.043,.015,.028,0xd67832);
                tube(-.05,0,0,.022,.011,0,.004,.002,0xffc754);break;
            case PETAL+3:ball(0,0,0,.016,.016,.016,LIT|0xd8f0ff);break;
            case BERET:case KITCAP:case WINTER:outfit(id);break;
            case FRIDGE:appliance(false);break;
            case OVEN:appliance(true);break;
            case SHELL:shell();break;
            case RoomPlan.BED:bed();break;
            case RoomPlan.SHELF:shelf();break;
            case RoomPlan.CHAIR:chair();break;
            case RoomPlan.TABLE:table();break;
            case RoomPlan.LAMP:lamp();break;
            case RoomPlan.PLANT:pot(0,.04,0,.96,0xd67459);break;
            case RoomPlan.WHALE:whale();break;
            case RoomPlan.SOFA:sofa();break;
            case RoomPlan.DESK:desk();break;
            case RoomPlan.WARDROBE:wardrobe();break;
            case RoomPlan.NIGHTSTAND:nightstand();break;
            case RoomPlan.TANK:tank();break;
            case RoomPlan.MIRROR:mirror();break;
            case RoomPlan.RECORD:record();break;
            case RoomPlan.CAT:cat();break;
            case RoomPlan.CUSTOM:case RoomPlan.CUSTOM+1:case RoomPlan.CUSTOM+2:case RoomPlan.CUSTOM+3:
                // A wrapped parcel is used when an import is absent on this device.
                box(0,.24,0,.47,.40,.47,0xf4d5a5);
                box(0,.24,0,.085,.41,.48,0xb87660);box(0,.24,0,.48,.41,.085,0xb87660);
                break;
            case RoomPlan.FIGURE:case RoomPlan.SELF:figure(id==RoomPlan.SELF);break;
            case BOOK:book();break;
            case CUP:cup();break;
            case SHADOW:shadow(0,.036,0,.51,.32);break;
            case RED_EYES:case BLINK:case EYES:eyes(id==BLINK,id==RED_EYES);break;
            case MARK:case BAD:marker(id==BAD);break;
            default:shapedPart(id);break;
        }
        // Store both sets of vertex colours once. The GPU fades between them and adds
        // the movable lamp in world coordinates. These meshes need no textures.
        for(int i=0;i<len;i+=STRIDE){
            float nx=out[i+3],ny=out[i+4],nz=out[i+5],r=out[i+6],g=out[i+7],b=out[i+8],a=out[i+9];
            float sunlight=.78f+.26f*ny+.145f*nz-.095f*nx;
            float glow=a<0?1:sunlight;
            out[i+3]=r*glow;out[i+4]=g*glow;out[i+5]=b*glow;
            out[i+6]=a==-1?r:a==-2?r*.26f:r*sunlight*.56f+.025f;
            out[i+7]=a==-1?g:a==-2?g*.38f:g*sunlight*.63f+.035f;
            out[i+8]=a==-1?b:a==-2?b*.64f:b*sunlight*.82f+.07f;
            out[i+9]=a<0?1:a;
        }
        return Arrays.copyOf(out,len);
    }
}
