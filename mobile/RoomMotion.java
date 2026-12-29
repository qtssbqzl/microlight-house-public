package home.channel;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import static home.channel.RoomPlan.*;

/** Transient movements never change the user's saved furniture or spawn points. */
final class RoomMotion {
    private static final float STEP=.1f, RADIUS=.265f;
    private Size room;
    private int halfX,halfZ,width,cells;
    private static final class Step {
        final Place to;
        int millis;
        final float seat;
        final boolean walking,wave;
        float partner=Float.NaN;
        boolean greeting,embrace;
        float contact,mySit,weight;
        int kind=-1;
        Place me;
        boolean myWalk;
        Step(Place p,int duration,float sit,boolean walk,boolean wave){
            to=p;millis=duration;seat=sit;walking=walk;this.wave=wave;
        }
    }
    private final ArrayDeque<Step> steps=new ArrayDeque<>();
    private Place origin,position;
    private float seated,cycle;
    private long start;
    float stride=-1,seat,wave=-1,hug,bow=-1;
    private float partner=Float.NaN,priorFacing;
    String action="idle";
    // Extra clips share the same two-actor timeline. Nothing here sends chat or mutates the plan.
    static final int LINK=0,LEAN=1,BEHIND=2,PAT=3,STUDY=5,REST=6;
    static final String[] DUOS={"hand","lean","backhug","pat","sleep","hug"};
    static final String[] TITLES={"牵手散步","依偎靠肩","背后抱","摸摸头","一起入睡","抱抱"};
    static final String[] USE={"nap","read","sit","tea",null,"plant",null,null,null,
        "sofa","desk",null,null,"tank","mirror","vinyl","cat",null,null,null,null};
    static final String[] PURPOSE={"躺下小憩","翻看绘本","坐下","喝茶",null,"欣赏绿植",null,null,null,
        "坐沙发","看笔记",null,null,"看小鱼","照镜子","转动唱片","陪猫咪",null,null,null,null};
    static int index(String[] keys,String key){
        for(int i=0;i<keys.length;i++)if(keys[i]!=null&&keys[i].equals(key))return i;
        return -1;
    }
    private Place mine,priorMine;
    private float hadMySeat,priorAmount;
    private int chairId=CHAIR;
    int clip=-1;
    boolean soloMine;
    float myStride=-1,mySeat,amount;
    private void prepare(Size size){
        room=size;halfX=Math.round(size.x/STEP);halfZ=Math.round(size.z/STEP);
        width=2*halfX+1;cells=width*(2*halfZ+1);
    }
    private Place[] live(Place[] plan){
        Place[] s=plan.clone();
        s[SELF]=partner(plan[SELF]);s[FIGURE]=current(plan[FIGURE]);return s;
    }
    private static Place[] switched(Place[] scene){
        Place[] s=scene.clone();s[SELF]=scene[FIGURE];s[FIGURE]=scene[SELF];return s;
    }
    private static Place relative(Place anchor,float across,float ahead){
        double theta=Math.toRadians(anchor.angle(CHAIR));
        float c=(float)Math.cos(theta),s=(float)Math.sin(theta);
        return pose(anchor.x+across*c+ahead*s,anchor.z-across*s+ahead*c,anchor.angle(CHAIR));
    }
    private void init(Place[] s,long now,String name){
        origin=s[FIGURE];priorMine=s[SELF];priorFacing=priorMine.angle(SELF);
        start=now;seated=seat;contactBase=contactTime=cycle=amount=priorAmount=hadMySeat=0;clip=-1;
        action=name;
    }
    private void both(Place a,Place b,int ms,boolean herWalk,boolean myWalk,float herSit,float mySit,int kind,float weight){
        Step step=new Step(a,ms,herSit,herWalk,false);
        step.me=b;step.myWalk=myWalk;step.mySit=mySit;step.kind=kind;step.weight=weight;
        step.partner=b.angle(SELF);steps.add(step);
    }
    private Place travel(boolean self,Place a,Place other,ArrayList<Place> route,float endAngle,float resting){
        for(Place b:route){
            float d=length(a,b);if(d<.01f)continue;
            float yaw=face(a,b);
            Place aligned=pose(a.x,a.z,yaw);
            if(Math.abs(turn(yaw-a.angle(FIGURE)))>4)
                both(self?other:aligned,self?aligned:other,260,false,false,resting,0,-1,0);
            a=pose(b.x,b.z,yaw);
            both(self?other:a,self?a:other,Math.round(1020*d),!self,self,resting,0,-1,0);
        }
        if(Float.isFinite(endAngle)){
            a=pose(a.x,a.z,endAngle);
            both(self?other:a,self?a:other,380,false,false,resting,0,-1,0);
        }
        return a;
    }
    boolean walkTo(Place[] plan,Size bounds,float x,float z,long now){
        if(active()||!Float.isFinite(x)||!Float.isFinite(z)||Math.abs(x)>bounds.x||Math.abs(z)>bounds.z)return false;
        prepare(bounds);
        Place[] s=live(plan),obstacles=switched(s);
        Place b=s[SELF],a=s[FIGURE],goal=snap(x,z,0);
        if(!free(obstacles,goal.x,goal.z)||length(b,goal)<.05f)return false;
        ArrayList<Place> route=path(obstacles,b,goal,false,"walk");
        if(route==null)return false;
        init(s,now,"walk");soloMine=true;
        boolean close=length(goal,a)<1.65f;
        Place end=travel(true,pose(b.x,b.z,b.angle(SELF)),a,route,close?face(goal,a):Float.NaN,seat);
        if(close&&seat==0)both(pose(a.x,a.z,face(a,goal)),end,510,false,false,0,0,-1,0);
        return true;
    }
    private Place standUp(Place[] scene,boolean self){
        return !self&&seat==1?offset(scene[chairId],1):scene[self?SELF:FIGURE];
    }
    private void rise(Place[] s,Place from){
        if(seat==1)both(from,s[SELF],880,false,false,0,0,-1,0);
    }
    // Try the front first, then another clear viewing point. Never approach a seat through its back.
    private ArrayList<Place> reach(Place[] scene,Place from,int id,boolean sit){
        Place obj=scene[id];
        float front=sit?1:SPEC[id][1]*.5f+.54f;
        for(float[] entry:new float[][]{{0,front},{-.46f,front},{.46f,front},{-SPEC[id][0]*.5f-.52f,front-.72f},{-.83f,front-.20f},{.83f,front-.2f},{-SPEC[id][0]*.5f-.46f,0},{SPEC[id][0]*.5f+.46f,0},{0,-front},{.65f,-front},{-.65f,-front},{SPEC[id][0]*.5f+.4f,-.6f},{-SPEC[id][0]*.5f-.4f,-.6f}}){
            Place p=relative(obj,entry[0],entry[1]);
            if(free(scene,p.x,p.z)){
                ArrayList<Place> r=path(scene,from,p,false,"use");
                if(r!=null)return r;
            }
            if(sit)break;
        }
        return null;
    }
    // An independent path grid lets the cat navigate the same layout, including narrow gaps.
    private Place avoid;
    static ArrayList<Place> catRoute(Place[] items,Size size,int who){
        Place nest=items[CAT];
        if(nest==null)return null;
        RoomMotion map=new RoomMotion();map.prepare(size);
        Place[] scene=items.clone();scene[CAT]=null;scene[SELF]=items[who];
        map.avoid=items[who==SELF?FIGURE:SELF];
        Place goal=items[who];
        ArrayList<Place> out=map.path(scene,nest,goal,true,"kitten");
        if(out==null||out.isEmpty())return null;
        out.add(0,nest);return out;
    }
    // Extend just the stable part of a single-person gesture, never a walk or a pair action.
    boolean linger(String name,Place[] items,Size bounds,long now,long length,boolean resume){
        if(active()||!RoomDay.usable(name,items))return false;
        if("quiet".equals(name))return true;
        int id=RoomDay.target(name);
        if(!use(id,false,items,bounds,now))return false;
        int travel=0;
        for(Step step:steps){
            if(step.weight==1&&step.millis>=3000){
                step.millis=(int)Math.min(900000,Math.max(3000,length-(resume?0:travel)));break;
            }
            travel+=step.millis;
        }
        if(resume&&active()){start-=travel;update(now);}
        return true;
    }
    void endIdle(long now){
        if(!active())return;
        if(seat==0&&amount==0){
            steps.clear();stride=wave=bow=-1;action="idle";clip=-1;amount=0;
        }else update(now+1200000);
    }
    boolean use(int id,boolean self,Place[] plan,Size size,long now){
        if(active()||id<0||id>=COUNT||USE[id]==null||plan[id]==null)return false;
        if(!self&&id==CHAIR)return begin("sit",plan,size,now);
        if(!self&&id==chairId&&seat==1)return true;
        prepare(size);
        Place[] s=live(plan);
        Place obj=s[id],from=standUp(s,self),other=s[self?FIGURE:SELF];
        boolean sit=id==SOFA||id==CHAIR,bed=id==BED;
        if((sit||bed)&&length(other,obj)<.81f)return false;
        ArrayList<Place> route=reach(self?switched(s):s,from,id,sit);
        if(route==null)return false;
        init(s,now,USE[id]);soloMine=self;
        if(!self)rise(s,from);
        Place end=route.get(route.size()-1);
        float yaw=sit||bed?obj.angle(id):face(end,obj);
        end=travel(self,pose(from.x,from.z,from.angle(self?SELF:FIGURE)),other,route,yaw,self?seat:0);
        if(sit){
            Place on=offset(obj,.25f);
            if(!self){chairId=id;both(on,other,920,false,false,1,0,-1,0);}
            else{
                both(other,on,920,false,false,seat,1,-1,0);
                both(other,on,5000,false,false,seat,1,-1,0);
                both(other,end,920,false,false,seat,0,-1,0);
            }
        }else{
            Place target=bed?relative(obj,self?.38f:-.38f,0):end;
            int mode=bed?REST:id==MIRROR?7:id==TANK||id==PLANT?8:STUDY;
            int ease=bed?1500:620;
            both(self?other:target,self?target:other,ease,false,false,self?seat:0,0,mode,1);
            both(self?other:target,self?target:other,bed?7500:3500,false,false,self?seat:0,0,mode,1);
            both(self?other:end,self?end:other,ease,false,false,self?seat:0,0,mode,0);
        }
        return true;
    }
    private boolean sleep(Place[] s,long now){
        Place bed=s[BED],from=standUp(s,false);
        for(int side:new int[]{-1,1}){
            Place a=relative(bed,.47f*side,1.76f),b=relative(bed,-.47f*side,1.76f);
            ArrayList<Place> first=path(s,from,a,false,"nap");
            if(first==null)continue;
            Place[] second=switched(s);second[SELF]=a;
            ArrayList<Place> next=path(second,s[SELF],b,false,"nap");
            if(next==null)continue;
            init(s,now,"sleep");rise(s,from);soloMine=false;
            travel(false,from,s[SELF],first,bed.angle(BED),0);
            travel(true,s[SELF],a,next,bed.angle(BED),0);
            Place la=relative(bed,.38f*side,0),lb=relative(bed,-.38f*side,0);
            both(la,lb,1850,false,false,0,0,REST,1);
            both(la,lb,9800,false,false,0,0,REST,1);
            both(a,b,1850,false,false,0,0,REST,0);
            return true;
        }
        return false;
    }
    private boolean paired(String name,Place[] s,long now){
        if("sleep".equals(name))return sleep(s,now);
        int mode=index(DUOS,name);
        if(mode<0||mode>PAT)return false;
        Place b=s[SELF],from=standUp(s,false);
        float best=-1e6f;
        Place a=null,c=null,d=null,e=null;
        ArrayList<Place> route=null;
        // A partner against a wall can take a few steps back before joining hands.
        for(int k0=0;k0<=(mode==LINK?4:0);k0++)for(int i=0;i<24;i++){
            float yaw=15*i;
            Place base=offset(pose(b.x,b.z,yaw),-.4f*k0);
            if(k0>0){
                Place[] other=switched(s);other[SELF]=from;
                if(!clear(other,b,base))continue;
            }
            Place[] world=s.clone();world[SELF]=base;
            boolean behind=mode==BEHIND;
            Place near=behind?relative(base,0,-.98f):relative(base,-.96f,0);
            Place target=behind?relative(base,0,-.365f):relative(base,mode==LEAN?-.52f:mode==PAT?-.64f:-.736f,0);
            if(!free(world,near.x,near.z)||!clearEmbrace(s,target,base)||!clearEmbrace(s,near,target)||!free(s,target.x,target.z,true))continue;
            float dist=0;
            if(mode==LINK){
                for(int k=1;k<=44;k++){
                    float r=k*.05f;
                    Place x=offset(target,r),y=offset(base,r);
                    if(!free(s,x.x,x.z,true)||!free(s,y.x,y.z,true)||
                       !free(s,(x.x+y.x)*.5f,(x.z+y.z)*.5f,true))break;
                    dist=r;
                }
                if(dist<.6f)continue;
            }
            float score=dist*1.8f-length(near,from)-Math.abs(turn(yaw-25))*.033f-.12f*k0;
            if(score<=best)continue;
            ArrayList<Place> r=path(world,from,near,false,name);
            if(r==null)continue;
            best=score;route=r;a=near;c=target;d=base;e=offset(base,dist);
        }
        if(route==null)return false;
        init(s,now,name);rise(s,from);soloMine=false;
        if(length(d,b)>.01f){
            ArrayList<Place> before=new ArrayList<>();before.add(d);
            travel(true,pose(b.x,b.z,b.angle(SELF)),from,before,d.angle(SELF),0);
            b=d;
        }
        travel(false,from,b,route,Float.NaN,0);
        both(a,d,540,false,false,0,0,-1,0);
        both(c,d,840,false,false,0,0,mode,1);
        both(c,d,mode==LINK?640:3400,false,false,0,0,mode,1);
        if(mode==LINK){
            float distance=length(d,e);
            c=offset(c,distance);
            both(c,e,(int)(distance*1370),true,true,0,0,mode,1);
            both(c,e,680,false,false,0,0,mode,1);
            a=relative(e,-.96f,0);
            if(!free(s,a.x,a.z,true))a=relative(e,-.82f,0);
            if(!free(s,a.x,a.z,true))a=c;
        }
        both(a,e,840,false,false,0,0,mode,0);
        return true;
    }
    // Head aim is visual only. It never changes the saved heading or starts a new turn.
    float gaze(Place[] scene,boolean self,float time){
        if(active()||time<=0)return 0;
        Place a=scene[self?SELF:FIGURE],b=scene[self?FIGURE:SELF];
        float yaw=turn(face(a,b)-a.angle(self?SELF:FIGURE));
        float interest=clamp((2.35f-length(a,b))*1.6f,0,1)*clamp((120-Math.abs(yaw))/36f,0,1);
        double phase=time*.93+(self?2.6:0);
        return clamp((float)(interest*clamp(yaw/32,-1,1)*(.68-.26*Math.cos(phase))+.12*Math.sin(.53*phase)),-1,1);
    }
    Place partner(Place home){if(mine!=null)home=mine;return Float.isNaN(partner)?home:pose(home.x,home.z,partner);}
    String posture(){
        if(clip==REST&&amount>.98f&&(!soloMine||action.equals("sleep")))return "resting";
        if(stride>=0)return "walking";
        if(seat==1)return "seated";
        if(seat>0)return "sit".equals(action)?"sitting":"standing_up";
        return "standing";
    }
    // A stable pose may survive leaving the room, but only within the same saved layout.
    String stable(Place[] items){
        if(active())return null;
        Place a=current(items[FIGURE]),b=partner(items[SELF]);
        return a.x+","+a.z+","+a.angle(FIGURE)+","+partner(items[SELF]).angle(SELF)+","+seat+","+b.x+","+b.z+","+chairId;
    }
    boolean restore(Place[] items,Size bounds,String encoded){
        if(encoded==null||encoded.length()>125||active())return false;
        String[] f=encoded.split(",",-1);
        if(f.length!=5&&f.length!=8)return false;
        float[] p=new float[f.length];
        try{for(int i=0;i<f.length;i++){
            p[i]=Float.parseFloat(f[i]);if(!Float.isFinite(p[i])||Math.abs(p[i])>1080)return false;
        }}catch(NumberFormatException ignored){return false;}
        room=bounds;
        Place a=pose(p[0],p[1],p[2]);
        Place[] scene=items.clone();
        Place b=f.length==8?pose(p[5],p[6],p[3]):items[SELF];
        int id=f.length==8?(int)p[7]:CHAIR;
        if((id!=CHAIR&&id!=SOFA)||items[id]==null||!free(items,b.x,b.z,true)||length(a,b)<.70f)return false;
        scene[SELF]=b;
        if(p[4]==1){
            if(length(a,offset(items[id],.25f))>.002f)return false;
        }else if(p[4]!=0||!free(scene,a.x,a.z,true))return false;
        reset();mine=b;chairId=id;position=a;seat=p[4];partner=p[3];return true;
    }
    boolean active(){return !steps.isEmpty();}
    Place current(Place home){return position==null?home:position;}
    void reset(){steps.clear();mine=priorMine=null;soloMine=false;clip=-1;amount=mySeat=0;myStride=-1;chairId=CHAIR;origin=position=null;seated=seat=cycle=hug=0;stride=wave=bow=-1;action="idle";partner=Float.NaN;}
    private static float length(Place a,Place b){return (float)Math.hypot(a.x-b.x,a.z-b.z);}
    private static float face(Place a,Place b){return (float)Math.toDegrees(Math.atan2(b.x-a.x,b.z-a.z));}
    private static float turn(float angle){return (angle%360+540)%360-180;}
    private static Place pose(float x,float z,float angle){return new Place(x,z,0,angle);}
    private static Place offset(Place chair,float distance){
        double angle=Math.toRadians(chair.angle(CHAIR));
        return pose(chair.x+distance*(float)Math.sin(angle),chair.z+distance*(float)Math.cos(angle),chair.angle(CHAIR));
    }
    private boolean free(Place[] scene,float x,float z){return free(scene,x,z,false);}
    private boolean free(Place[] scene,float x,float z,boolean contact){
        if(avoid!=null&&Math.hypot(x-avoid.x,z-avoid.z)<.52)return false;
        if(Math.abs(x)>room.x-RADIUS||Math.abs(z)>room.z-RADIUS)return false;
        for(int i=0;i<COUNT;i++){
            if(scene[i]==null||i==FIGURE||contact&&i==SELF)continue;
            Place q=scene[i];
            if(i==SELF){if(Math.hypot(x-q.x,z-q.z)<.715f)return false;continue;}
            float dx=Math.max(0,Math.abs(x-q.x)-q.width(i)*.5f);
            float dz=Math.max(0,Math.abs(z-q.z)-q.depth(i)*.5f);
            if(dx*dx+dz*dz<RADIUS*RADIUS-.0001f)return false;
        }
        return true;
    }
    private boolean clear(Place[] scene,Place a,Place b){
        int n=Math.max(1,(int)Math.ceil(length(a,b)/.04));
        for(int j=0;j<=n;j++){
            float t=j/(float)n;
            if(!free(scene,a.x+t*(b.x-a.x),a.z+t*(b.z-a.z)))return false;
        }
        return true;
    }
    private Place point(int k){return pose((k%width-halfX)*STEP,(k/width-halfZ)*STEP,0);}
    private int cell(Place p){return Math.round(p.x/STEP)+halfX+width*(Math.round(p.z/STEP)+halfZ);}
    // Search only on a new command. Smooth the path by testing straight lines through free cells.
    private ArrayList<Place> path(Place[] scene,Place a,Place goal,boolean approach,String command){
        int[] prev=new int[cells],queue=new int[cells];
        Arrays.fill(prev,-1);
        int head=0,tail=0,first=cell(a),end=-1,fallback=-1;
        boolean side="together".equals(command),close="hug".equals(command);
        if(first<0||first>=cells||!free(scene,a.x,a.z))return null;
        queue[tail++]=first;prev[first]=first;
        while(head<tail){
            int at=queue[head++];Place here=point(at);
            if(!approach&&at==cell(goal)){end=at;break;}
            if(approach&&length(here,goal)<=("kitten".equals(command)?.89f:1.04f)){
                float forward=Math.abs((here.x-goal.x)*.574f+(here.z-goal.z)*.819f);
                if(close&&!clearEmbrace(scene,here,goal))continue;
                if((!side&&!close)||forward<.16f){end=at;break;}
                if(!side&&fallback<0)fallback=at;
            }
            for(int k:new int[]{at-1,at+1,at-width,at+width}){
                if(k<0||k>=cells||prev[k]!=-1||Math.abs(k%width-at%width)>1)continue;
                Place p=point(k);
                if(!free(scene,p.x,p.z))continue;
                prev[k]=at;queue[tail++]=k;
            }
        }
        if(end<0)end=fallback;
        if(end<0)return null;
        ArrayList<Place> reverse=new ArrayList<>(),out=new ArrayList<>();
        if(!approach)reverse.add(goal);
        for(int k=end;k!=first;k=prev[k])reverse.add(point(k));
        int last=reverse.size()-1;
        while(last>=0){
            int k=0;while(k<=last&&!clear(scene,a,reverse.get(k)))k++;
            if(k>last)return null;
            a=reverse.get(k);out.add(a);last=k-1;
        }
        return out;
    }
    private boolean clearEmbrace(Place[] scene,Place start,Place goal){
        for(int i=1;i<12;i++){
            float f=i/12f;
            if(!free(scene,start.x+(goal.x-start.x)*f,start.z+(goal.z-start.z)*f,true))return false;
        }
        return true;
    }
    private void pairStep(Place destination,int duration,float facing,boolean greet,float contact){
        Step step=new Step(destination,duration,0,false,false);
        step.partner=facing;step.greeting=greet;
        if(contact>=0){step.embrace=true;step.contact=contact;}
        steps.add(step);
    }
    private Place rotate(Place a,float heading){
        float degrees=turn(heading-a.angle(FIGURE));
        Place to=pose(a.x,a.z,heading);
        if(Math.abs(degrees)>1)steps.add(new Step(to,(int)(95+Math.abs(degrees)*2.8f),0,false,false));
        return to;
    }
    boolean begin(String action,Place[] scene,long now){return begin(action,scene,Size.BASE,now);}
    boolean begin(String action,Place[] scene,Size bounds,long now){
        if(active())return false;
        prepare(bounds);
        int furniture=index(USE,action);
        if(furniture>=0&&furniture!=CHAIR)return use(furniture,false,scene,bounds,now);
        if(index(DUOS,action)>=0&&!"hug".equals(action))return paired(action,live(scene),now);
        float spawnAngle=scene[SELF].angle(SELF);
        scene=scene.clone();scene[SELF]=partner(scene[SELF]);
        priorMine=scene[SELF];soloMine=false;
        Place a=current(scene[FIGURE]),chair=scene[CHAIR];
        boolean sit="sit".equals(action),home="home".equals(action);
        boolean close="hug".equals(action),side="together".equals(action),welcome="greet".equals(action);
        boolean look="face".equals(action),near="approach".equals(action)||close||side||welcome;
        origin=a;start=now;seated=seat;cycle=0;
        priorFacing=partner(scene[SELF]).angle(SELF);
        this.action="idle";
        if("wave".equals(action)){
            this.action=action;steps.add(new Step(a,2000,seat,false,true));return true;
        }
        if(!sit&&!near&&!home&&!look&&!"stand".equals(action))return false;
        if(sit&&seat==1&&chairId==CHAIR)return true;
        Place front=offset(chair,1.0f);
        Place from=seat==1?offset(scene[chairId],1f):a;
        Place goal=near?scene[SELF]:sit?front:home?scene[FIGURE]:from;
        ArrayList<Place> route=path(scene,from,goal,near,action);
        if(route==null)return false;
        if(sit)chairId=CHAIR;
        if(seat==1)steps.add(new Step(from,880,0,false,false));
        a=from;
        for(Place b:route){
            float d=length(a,b);if(d<.01f)continue;
            float heading=face(a,b);
            rotate(a,heading);
            a=pose(b.x,b.z,heading);
            steps.add(new Step(a,(int)(d*1060),0,true,false));
        }
        if(near||look){
            Place other=scene[SELF];
            float heading=side?35:face(a,other),opposite=side?35:face(other,a);
            Place aligned=pose(a.x,a.z,heading);
            if(welcome||look||side||close){
                float travel=Math.max(Math.abs(turn(heading-a.angle(FIGURE))),Math.abs(turn(opposite-priorFacing)));
                pairStep(aligned,Math.round(260+travel*2.6f),opposite,false,-1);
                if(welcome)pairStep(aligned,4500,opposite,true,-1);
                if(close){
                    Place meet=offset(aligned,length(a,other)-.38f);
                    pairStep(meet,970,opposite,false,1);
                    pairStep(meet,1850,opposite,false,1);
                    pairStep(aligned,950,opposite,false,0);
                }
            }else rotate(a,heading);
        }else{
            a=rotate(a,goal.angle(FIGURE));
            if(home&&!Float.isNaN(partner))pairStep(a,550,spawnAngle,false,-1);
            if(sit)steps.add(new Step(offset(chair,.25f),880,1,false,false));
        }
        if(active())this.action=action;
        return true;
    }
    float contactTime;
    private float contactBase;
    void update(long now){
        wave=stride=myStride=bow=-1;
        while(active()){
            Step step=steps.peek();
            float raw=clamp((now-start)/(float)step.millis,0,1);
            float t=step.walking?raw:raw*raw*(3-2*raw);
            float yaw=origin.angle(FIGURE);
            position=pose(origin.x+t*(step.to.x-origin.x),origin.z+t*(step.to.z-origin.z),
                    yaw+t*turn(step.to.angle(FIGURE)-yaw));
            seat=seated+t*(step.seat-seated);
            clip=step.kind;amount=priorAmount+t*(step.weight-priorAmount);
            mySeat=hadMySeat+t*(step.mySit-hadMySeat);
            if(step.me!=null)mine=pose(priorMine.x+t*(step.me.x-priorMine.x),priorMine.z+t*(step.me.z-priorMine.z),priorFacing);
            float walked=step.walking?length(step.to,origin)/.98f:step.myWalk?length(step.me,priorMine)/.98f:0;
            if(!Float.isNaN(step.partner))partner=priorFacing+t*turn(step.partner-priorFacing);
            if(step.embrace)hug=step.contact==0?1-t:step.to==origin?1:t;
            if(step.kind>=0||step.embrace){
                boolean hold=step.embrace?step.to==origin:step.weight==1&&priorAmount==1;
                contactTime=hold?contactBase+raw*step.millis*.001f:contactBase;
                if(raw>=1)contactBase=contactTime;
            }else contactTime=contactBase=0;
            if(raw<1){
                if(step.greeting){
                    float sec=(now-start)*.001f;
                    if(sec<2)wave=sec;
                    if(sec>=.5f)bow=sec-.5f;
                }
                if(step.walking)stride=cycle+walked*t;
                if(step.myWalk)myStride=cycle+walked*t;
                if(step.wave)wave=(now-start)*.001f;
                return;
            }
            if(!Float.isNaN(step.partner))priorFacing=partner=step.partner;
            if(step.me!=null)priorMine=mine=step.me;
            hadMySeat=mySeat=step.mySit;priorAmount=amount=step.weight;
            cycle+=walked;start+=step.millis;origin=position=step.to;seated=seat=step.seat;steps.remove();
        }
        clip=-1;amount=hug=0;action="idle";
    }
}
