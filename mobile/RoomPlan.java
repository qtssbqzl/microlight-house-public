package home.channel;

import java.util.ArrayDeque;

/** All placements are in metres. The camera, picker, renderer and desktop checks use the same basis. */
final class RoomPlan {
    static final float X=3.2f, Z=2.7f, GRID=.1f;
    /** Half extents grow by two grid cells on each side. A saved layout uses integer steps. */
    static final class Size {
        static final int LIMIT=10;
        static final Size BASE=new Size(0,0);
        final int across,along;
        final float x,z;
        Size(int across,int along){
            if(across<0||along<0||across>LIMIT||along>LIMIT)throw new IllegalArgumentException("room size");
            this.across=across;this.along=along;
            x=(32+2*across)*GRID;z=(27+2*along)*GRID;
        }
        boolean same(Size other){return other!=null&&other.across==across&&other.along==along;}
        String dimensions(){return String.format(java.util.Locale.ROOT,"%.1f × %.1f m",2*x,2*z);}
        String area(){return String.format(java.util.Locale.ROOT,"%.1f m²",4*x*z);}
    }
    static final int BED=0, SHELF=1, CHAIR=2, TABLE=3, LAMP=4, PLANT=5, WHALE=6, FIGURE=7, SELF=8;
    // The first nine indices are stable for legacy layouts and phones. Other slots can be empty.
    static final int BASE_COUNT=9,SOFA=9,DESK=10,WARDROBE=11,NIGHTSTAND=12,TANK=13,MIRROR=14,RECORD=15,CAT=16;
    static final String[] NAMES={"云朵床","绘本架","柠檬椅","小茶几","落地灯","绿植","鲸鱼抱枕","她","我",
        "双人沙发","写字桌","衣柜","床头柜","水族箱","穿衣镜","唱片柜","猫窝","小摆件","矮柜位","宽桌位","高柜位"};
    // width, depth, height, x, z, quarter turns
    static final float[][] SPEC={
        {1.84f,2.88f,1.28f,1.8f,-1.0f,0},
        {1.86f,.62f,2.25f,-1.8f,-2.2f,0},
        {1.46f,1.32f,1.42f,-2.0f,0,0},
        {1.38f,.98f,.86f,.0f,-.9f,0},
        {.74f,.74f,2.14f,.1f,-2.1f,0},
        {.84f,.84f,1.44f,-2.6f,2.0f,0},
        {1.04f,.92f,.69f,2.3f,1.6f,0},
        {1.08f,1.02f,1.90f,.9f,1.3f,0},
        {1.0f,1.0f,1.81f,-.5f,1.9f,0},
        {2.10f,1.02f,1.20f,-4.0f,.4f,1},
        {1.64f,.84f,1.55f,-4.1f,-1.9f,1},
        {1.46f,.80f,2.35f,-1.5f,-3.7f,0},
        {.76f,.68f,1.17f,1.8f,-3.7f,0},
        {1.48f,.72f,1.51f,.3f,-3.7f,0},
        {.94f,.64f,2.08f,-4.1f,2.2f,1},
        {1.32f,.74f,1.12f,-2.5f,3.6f,0},
        {1.12f,.96f,.80f,2.7f,.1f,0},
        {.72f,.72f,1.05f,0,0,0},{1.16f,.86f,1.36f,0,0,0},
        {1.96f,1.02f,1.48f,0,0,0},{1.14f,.84f,2.32f,0,0,0}
    };
    static final int CUSTOM=CAT+1,COUNT=CUSTOM+4;
    static final class Place {
        final float x,z;
        final int turn;
        private final float facing;
        Place(float x,float z,int turn){this(x,z,turn,Float.NaN);}
        Place(float x,float z,int turn,float facing){this.x=x;this.z=z;this.turn=turn;this.facing=facing;}
        float width(int i){return SPEC[i][turn&1];}
        float depth(int i){return SPEC[i][1-(turn&1)];}
        float angle(int i){return Float.isNaN(facing)?turn*90f+(i==FIGURE?28:i==SELF?42:i==WHALE?18:0):facing;}
    }
    private static Place[] defaults(){
        Place[] p=new Place[COUNT];
        for(int i=0;i<BASE_COUNT;i++)p[i]=new Place(SPEC[i][3],SPEC[i][4],(int)SPEC[i][5]);
        return p;
    }
    private Place[] items=defaults();
    private Size size=Size.BASE;
    Size size(){return size;}
    private static final class Layout {
        final Size size;
        final Place[] items;
        Layout(Size size,Place[] items){this.size=size;this.items=items;}
    }
    private final ArrayDeque<Layout> history=new ArrayDeque<>();
    Place[] snapshot(){return items.clone();}
    Place get(int i){return items[i];}
    boolean canUndo(){return !history.isEmpty();}
    static float clamp(float v,float min,float max){return Math.max(min,Math.min(max,v));}
    static Place snap(float x,float z,int turn){
        return new Place(Math.round(x/GRID)*GRID,Math.round(z/GRID)*GRID,turn);
    }
    // -2 outside, -1 available, or the item occupying this floor area.
    int blocked(int i,Place p){return blocked(size,items,i,p);}
    private static int blocked(Size size,Place[] scene,int i,Place p){
        if(p.turn<0||p.turn>3)return -2;
        float w=p.width(i),d=p.depth(i);
        if(!Float.isFinite(p.x)||!Float.isFinite(p.z)||
           Math.abs(p.x)+w*.5f>size.x-.08f||Math.abs(p.z)+d*.5f>size.z-.08f)return -2;
        for(int k=0;k<scene.length;k++)if(k!=i&&scene[k]!=null){
            Place b=scene[k];
            if(Math.abs(b.x-p.x)<(w+b.width(k))*.5f+.009f&&
               Math.abs(b.z-p.z)<(d+b.depth(k))*.5f+.009f)return k;
        }
        return -1;
    }
    private void remember(){
        if(history.size()>=40)history.removeFirst();
        history.addLast(new Layout(size,snapshot()));
    }
    int place(int i,Place p){
        int hit=blocked(i,p);
        if(hit==-1){
            Place a=items[i];
            if(a==null||a.turn!=p.turn||Math.abs(a.x-p.x)>.001f||Math.abs(a.z-p.z)>.001f){
                remember();items[i]=p;
            }
        }
        return hit;
    }
    void store(int i){
        if(i>=BASE_COUNT&&items[i]!=null){remember();items[i]=null;}
    }
    // Try both footprints, keeping the back of the furniture close to a wall and the rug free.
    Place suggest(int i){
        float best=Float.POSITIVE_INFINITY;
        Place result=null;
        int nx=Math.round(size.x/GRID),nz=Math.round(size.z/GRID);
        for(int axis=0;axis<2;axis++){
            float w=SPEC[i][axis]*.5f,d=SPEC[i][1-axis]*.5f;
            for(int x=-nx;x<=nx;x++)for(int z=-nz;z<=nz;z++){
                float px=x*GRID,pz=z*GRID;
                float gap=axis==0?size.z-Math.abs(pz)-d:size.x-Math.abs(px)-w;
                if(gap<.079f)continue;
                float score=gap*3+.25f*(px>0?1:0)+.36f*(pz>0?1:0)-.07f*(Math.abs(px)+Math.abs(pz));
                if(score>=best)continue;
                int turn=axis==0?(z<=0?0:2):(x<=0?1:3);
                Place p=new Place(px,pz,turn);
                if(blocked(i,p)==-1){best=score;result=p;}
            }
        }
        return result;
    }
    void furnish(){
        Size next=new Size(Math.max(8,size.across),Math.max(8,size.along));
        Place[] layout=defaults();
        for(int i=BASE_COUNT;i<CUSTOM;i++)layout[i]=snap(SPEC[i][3],SPEC[i][4],(int)SPEC[i][5]);
        layout[BED]=snap(3.4f,-2.6f,0);
        layout[SHELF]=snap(-3.4f,-3.7f,0);
        layout[CHAIR]=snap(-1.8f,-1.4f,0);
        layout[LAMP]=snap(-3f,-1.8f,0);
        layout[PLANT]=snap(-4f,3.5f,0);
        layout[WHALE]=snap(2.7f,2f,0);
        for(int i=0;i<CUSTOM;i++)if(blocked(next,layout,i,layout[i])!=-1)throw new IllegalStateException(NAMES[i]);
        remember();items=layout;size=next;
    }
    // Keep world coordinates and sizes unchanged. Reject the entire resize if anything would clip.
    int resize(Size next){
        if(size.same(next))return -1;
        for(int i=0;i<COUNT;i++)if(items[i]!=null&&blocked(next,items,i,items[i])!=-1)return i;
        remember();size=next;return -1;
    }
    void reset(){remember();items=defaults();}
    void restoreSpace(int zone){
        if(zone==0){reset();return;}
        RoomPlan original=new RoomPlan();RoomSpaces.load(original,zone,null);
        remember();items=original.snapshot();size=new Size(Math.max(size.across,original.size.across),Math.max(size.along,original.size.along));
    }
    void undo(){
        if(!canUndo())return;
        Layout state=history.removeLast();items=state.items;size=state.size;
    }
    String encode(){return encode(size,items);}
    private static String encode(Size size,Place[] items){
        StringBuilder s=new StringBuilder("2,").append(size.across).append(',').append(size.along);
        for(int i=0;i<COUNT;i++){
            Place p=items[i];if(p==null)continue;
            if(i>=BASE_COUNT){s.setCharAt(0,'3');s.append(',').append(i);}
            s.append(',').append(Math.round(p.x/GRID)).append(',').append(Math.round(p.z/GRID)).append(',').append(p.turn);
        }
        return s.toString();
    }
    // Keep edit history only in the activity's instance state, never in permanent preferences.
    String[] undoStates(){
        String[] saved=new String[history.size()];
        int i=0;
        for(Layout layout:history)saved[i++]=encode(layout.size,layout.items);
        return saved;
    }
    void restoreUndo(String[] states){
        if(states==null||states.length>40)return;
        RoomPlan scratch=new RoomPlan();
        ArrayDeque<Layout> checked=new ArrayDeque<>();
        for(String state:states){
            if(!scratch.load(state))return;
            checked.addLast(new Layout(scratch.size,scratch.items));
        }
        history.clear();history.addAll(checked);
    }
    boolean load(String state){
        if(state==null||state.length()>384)return false;
        String[] s=state.split(",",-1);
        boolean old="1".equals(s[0]);
        int base=(old?1:3)+BASE_COUNT*3;
        if("3".equals(s[0])){
            if(s.length<=base||s.length>base+4*(COUNT-BASE_COUNT)||(s.length-base)%4!=0)return false;
        }else if((!old&&!"2".equals(s[0]))||s.length!=base)return false;
        Place[] next=new Place[COUNT];
        Size room;
        try{
            room=old?Size.BASE:new Size(Integer.parseInt(s[1]),Integer.parseInt(s[2]));
            int j=old?1:3;
            for(int i=0;i<BASE_COUNT;i++)
                next[i]=new Place(Integer.parseInt(s[j++])*GRID,Integer.parseInt(s[j++])*GRID,Integer.parseInt(s[j++]));
            while(j<s.length){
                int id=Integer.parseInt(s[j++]);
                if(id<BASE_COUNT||id>=COUNT||next[id]!=null)return false;
                next[id]=new Place(Integer.parseInt(s[j++])*GRID,Integer.parseInt(s[j++])*GRID,Integer.parseInt(s[j++]));
            }
        }catch(IllegalArgumentException ignored){return false;}
        for(int i=0;i<COUNT;i++)if(next[i]!=null&&blocked(room,next,i,next[i])!=-1)return false;
        history.clear();items=next;size=room;return true;
    }
    static final class Camera {
        final int w,h;
        final Size size;
        final float maxZoom;
        final float yaw,pitch,zoom,panX,panY,scale,s,c,up,front;
        Camera(int width,int height,float angle,float elevation,float magnify,float dx,float dy){
            this(Size.BASE,width,height,angle,elevation,magnify,dx,dy);
        }
        Camera(Size size,int width,int height,float angle,float elevation,float magnify,float dx,float dy){
            this.size=size;
            w=Math.max(1,width);h=Math.max(1,height);
            yaw=clamp(angle,6,84);pitch=clamp(elevation,6,72);
            float radius=(float)Math.hypot(size.x,size.z);
            maxZoom=5.5f*radius/(float)Math.hypot(X,Z);
            zoom=clamp(magnify,.78f,maxZoom);
            panX=clamp(dx,-radius,radius);panY=clamp(dy,-radius-1,radius+1);
            s=(float)Math.sin(Math.toRadians(yaw));c=(float)Math.cos(Math.toRadians(yaw));
            up=(float)Math.sin(Math.toRadians(pitch));front=(float)Math.cos(Math.toRadians(pitch));
            float span=2*((size.x+.24f)*s+(size.z+.24f)*c)*up+4.28f*front;
            scale=Math.min(w/(2*radius+1.08f),h/(span+.68f))*zoom;
        }
        static Camera initial(int w,int h){return initial(Size.BASE,w,h);}
        static Camera initial(Size size,int w,int h){return new Camera(size,w,h,35,28,1,0,0);}
        Camera centered(float x,float y,float z,float magnify){
            return new Camera(size,w,h,yaw,pitch,magnify,z*s-x*c,(1.52f-y)*front+(x*s+z*c)*up);
        }
        static float pairView(float facing,float offset){
            // Convert 330° to -30° first. Clamping it directly frames two faces from behind.
            float target=(facing+offset)%360f;
            if(target<0)target+=360;
            if(target>225)target-=360;
            return clamp(target,6,84);
        }
        Camera portrait(Place[] items,int which){
            Place a=items[which<0?FIGURE:which],b=items[which<0?SELF:which];
            Camera c=new Camera(size,w,h,35,10,1,0,0);
            float distance=Math.abs((a.x-b.x)*c.c-(a.z-b.z)*c.s);
            float zoom=Math.min(w/(distance+1.23f),h/(2.24f+Math.abs(c.up*((a.x-b.x)*c.s+(a.z-b.z)*c.c))))/c.scale;
            return c.centered((a.x+b.x)/2,.96f,(a.z+b.z)/2,zoom);
        }
        float px(float x,float z){return w*.5f+(x*c-z*s+panX)*scale;}
        float py(float x,float y,float z){return h*.5f-((y-1.52f)*front-(x*s+z*c)*up+panY)*scale;}
        float depth(float x,float y,float z){return (x*s+z*c)*front+y*up;}
        float[] floor(float px,float py){
            float right=(px-w*.5f)/scale-panX;
            float toEye=((py-h*.5f)/scale+panY-1.52f*front)/up;
            return new float[]{right*c+toEye*s,-right*s+toEye*c};
        }
        // Orthographic GL projection with the near half-space towards the viewer.
        float[] matrix(){
            float a=2*scale/w,b=2*scale/h;
            return new float[]{a*c,-b*s*up,-s*front/12,0, 0,b*front,-up/12,0,
                -a*s,-b*c*up,-c*front/12,0, a*panX,b*(panY-1.52f*front),0,1};
        }
        int pick(Place[] items,float x,float y){
            float[] ground=floor(x,y);
            float nearest=-Float.MAX_VALUE;
            int index=-1;
            for(int i=0;i<COUNT;i++){
                Place p=items[i];if(p==null)continue;
                float ax=(p.x-ground[0])/(s*front),az=(p.z-ground[1])/(c*front);
                float radius=i==FIGURE||i==SELF?.31f:.5f;
                float rx=p.width(i)*radius/(s*front),rz=p.depth(i)*radius/(c*front);
                float enter=Math.max(0,Math.max(ax-rx,az-rz));
                float exit=Math.min(SPEC[i][2]/up,Math.min(ax+rx,az+rz));
                if(exit>=enter&&exit>nearest){nearest=exit;index=i;}
            }
            return index;
        }
    }
}
