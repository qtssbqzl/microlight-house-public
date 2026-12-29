package home.channel;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Random;
import static home.channel.RoomPlan.*;
import static home.channel.RoomScene.*;

/** All deadlines use the phone clock. No background service, network timer or synthetic messages. */
final class RoomDay {
    static final String[] KEYS={"sit","sofa","nap","read","tea","desk","plant","tank","mirror","cat","water","feed","play_cat","vinyl","quiet"};
    static final int[] TARGET={CHAIR,SOFA,BED,SHELF,TABLE,DESK,PLANT,TANK,MIRROR,CAT,PLANT,TANK,CAT,RECORD,-1};
    static final String[] LABEL={"坐一会儿","坐沙发","小憩","看书","喝茶","翻笔记","看绿植","看小鱼","照镜子","陪猫咪","浇花","喂鱼","逗猫","转动唱片","安静待着"};
    static final String[] WEATHER={"晴朗","细雨","飘雪","薄雾"};
    static final String[] MODES={"自然","只听她的","暂停"};
    private final Random random;
    static final String[] SEASONS={"春","夏","秋","冬"};
    int season,seasonMode;
    int mode,sky,sun,weather,hour,minute,flowers;
    boolean animate=true;
    long fed,watered,recordUntil,petUntil;
    private long began,period,next,blockedUntil;
    private String[] list=new String[0];
    private int slot=-1,applied=-1;
    boolean needsEffect(){return planned&&slot>=0&&applied<slot;}
    void appliedEffect(){if(planned)applied=slot;}
    String last="",current="";
    boolean planned;
    final Cat cat=new Cat();
    RoomDay(){this(new Random());}
    RoomDay(Random r){random=r;}
    static int index(String name){return RoomMotion.index(KEYS,name);}
    static int target(String name){int i=index(name);return i<0?-1:TARGET[i];}
    static String title(String name){int i=index(name);return i<0?"":LABEL[i];}
    static boolean usable(String name,Place[] items){
        int id=target(name);
        return id==-1?"quiet".equals(name):items[id]!=null;
    }
    void clock(long now){
        Calendar c=Calendar.getInstance();c.setTimeInMillis(now);
        hour=c.get(Calendar.HOUR_OF_DAY);minute=c.get(Calendar.MINUTE);
        // A virtual forecast changes every three local hours. No location permission or internet.
        int seed=c.get(Calendar.YEAR)*367+c.get(Calendar.DAY_OF_YEAR);
        int n=Math.floorMod(seed*73+hour/3*31,10);
        int month=c.get(Calendar.MONTH);
        season=seasonMode>0?seasonMode-1:((month+10)%12)/3;
        weather=sky>0?sky-1:n==9&&hour<10?3:n<6?0:season==3?2:1;
        if(fed>now)fed=0;
        if(watered>now)watered=0;
        if(recordUntil>now+600000)recordUntil=0;
        if(petUntil>now+30000)petUntil=0;
        if(hasPlan()&&(began>now||now>=end()))clear();
    }
    boolean night(){return sun==2||sun==0&&(hour<6||hour>=19);}
    String phase(){return hour<6?"夜深":hour<10?"清晨":hour<13?"午间":hour<17?"午后":hour<19?"傍晚":"夜晚";}
    String skyLabel(){return WEATHER[weather];}
    String status(){
        String source=planned?"她的安排":mode==2?"已暂停":mode==1?"只听她的":"本机日常";
        return source+(current.isEmpty()?"":" · "+title(current));
    }
    private long end(){return began+period*list.length;}
    int remaining(long now){return (int)Math.max(0,(end()-now+59999)/60000);}
    boolean hasPlan(){return list.length>0;}
    boolean arrange(String[] actions,int minutes,long now,Place[] items){
        if(mode==2||actions==null||actions.length<1||actions.length>4||minutes<1||minutes>15)return false;
        for(String key:actions)if(!usable(key,items))return false;
        list=actions.clone();period=minutes*60000L;began=now;slot=applied=-1;
        blockedUntil=0;next=now;current="";planned=false;
        return true;
    }
    String itinerary(){
        StringBuilder s=new StringBuilder();
        for(String item:list){if(s.length()>0)s.append("  →  ");s.append(title(item));}
        return s.toString();
    }
    void clear(){list=new String[0];slot=applied=-1;period=began=0;}
    void pause(long now,long delay){
        blockedUntil=now+delay;
        if(planned)slot=-1;
        current="";planned=false;
    }
    void reset(long now){clear();pause(now,45000);next=0;}
    void resume(long now){
        clock(now);slot=-1;current="";planned=false;
        if(next==0||next>now+3600000)next=now+14000;
        if(blockedUntil>now+120000)blockedUntil=now+14000;
    }
    // A late return skips missed slots. The planner never "catches up" by replaying chores.
    String due(long now,Place[] items){
        if(mode==2||now<blockedUntil||!current.isEmpty())return null;
        if(hasPlan()&&now>=began&&now<end()){
            int i=(int)((now-began)/period);
            if(i==slot)return null;
            slot=i;planned=true;current=list[i];return current;
        }
        if(mode!=0||now<next)return null;
        String[] preferred=hour<6||hour>=23?new String[]{"nap","nap","sofa","quiet","read"}:
            hour<10?new String[]{"mirror","tea","plant","tank","sit","read","cat"}:
            hour<17?new String[]{"read","desk","tea","plant","tank","cat","sofa","sit"}:
            new String[]{"sofa","cat","read","tea","tank","desk","quiet"};
        ArrayList<String> options=new ArrayList<>();
        for(String key:preferred)if(!last.equals(key)&&usable(key,items))options.add(key);
        current=options.isEmpty()?"quiet":options.get(random.nextInt(options.size()));
        planned=false;last=current;return current;
    }
    long duration(long now){
        if(planned)return Math.max(1,began+(slot+1)*period-now);
        return "nap".equals(current)?90000:24000+random.nextInt(21000);
    }
    boolean expired(long now){
        return planned&&(!hasPlan()||now<began||now>=began+(slot+1)*period);
    }
    void complete(long now){current="";planned=false;next=now+35000+random.nextInt(40001);}
    boolean water(long now){
        if(watered>0&&now-watered<6*3600000L)return false;
        watered=now;flowers=Math.min(5,flowers+1);return true;
    }
    boolean feed(long now){
        if(fed>0&&now-fed<60000)return false;
        fed=now;return true;
    }
    String save(){
        return mode+"|"+sky+"|"+sun+"|"+flowers+"|"+watered+"|"+fed+"|"+recordUntil+"|"+began+"|"+period+"|"+
            String.join(",",list)+"|"+next+"|"+last+"|"+blockedUntil+"|"+(animate?1:0)+"|"+(applied+1);
    }
    boolean load(String state,long now){
        if(state==null||state.length()>380)return false;
        try{
            String[] f=state.split("\\|",-1);
            if(f.length!=15)return false;
            long[] a=new long[f.length];
            for(int i=0;i<f.length;i++)if(i!=9&&i!=11){
                a[i]=Long.parseLong(f[i]);if(a[i]<0||a[i]>now+86400000L)return false;
            }
            String[] queue=f[9].isEmpty()?new String[0]:f[9].split(",",-1);
            if(a[0]>2||a[1]>4||a[2]>2||a[3]>5||a[13]>1||a[14]>queue.length||queue.length>4||!f[11].isEmpty()&&index(f[11])<0)return false;
            if(queue.length>0&&(a[8]<60000||a[8]>900000||a[8]%60000!=0))return false;
            for(String key:queue)if(index(key)<0)return false;
            mode=(int)a[0];sky=(int)a[1];sun=(int)a[2];flowers=(int)a[3];
            watered=a[4];fed=a[5];recordUntil=a[6];began=a[7];period=a[8];list=queue;applied=(int)a[14]-1;
            next=a[10];last=f[11];blockedUntil=a[12];animate=a[13]==1;resume(now);return true;
        }catch(NumberFormatException invalid){return false;}
    }

    interface Parts{
        void shape(int id,float x,float y,float z,float heading,float roll);
    }
    /** Frozen on the UI thread. The GL renderer and desktop preview use identical transforms. */
    static final class Details {
        final int hour,minute,sky,blooms,zone,season;
        final float time,meal,rain;
        final boolean turn,pat;
        final Place kitten;
        final float paw,lift;
        Details(RoomDay d,float time,long now,boolean draft){this(d,time,now,draft,0);}
        Details(RoomDay d,float time,long now,boolean draft,int zone){
            this.zone=zone;season=d.season;
            this.time=time;hour=d.hour;minute=d.minute;sky=d.weather;blooms=d.flowers;
            meal=d.fed<=0?100:(now-d.fed)*.001f;
            rain=d.watered<=0?100:(now-d.watered)*.001f;
            turn=d.recordUntil>now;pat=d.petUntil>now;
            kitten=draft?null:d.cat.pos;paw=d.cat.walk;lift=d.cat.lift;
        }
        private static void part(Parts out,int id,Place p,float x,float y,float z,float angle){
            double yaw=Math.toRadians(p.angle(CAT));
            float c=(float)Math.cos(yaw),s=(float)Math.sin(yaw);
            out.shape(id,p.x+c*x+s*z,y,p.z+c*z-s*x,p.angle(CAT)+angle,0);
        }
        void render(Parts out,Place[] items,Size size){
            if(RoomSpaces.outside(zone)){
                if(sky==1||sky==2)for(int i=0;i<64;i++){
                    float x=size.x*((i*19)%65/32f-1),z=size.z*((i*27)%65/32f-1);
                    float phase=(i*.618f+time*(sky==1?.83f:.17f))%1;
                    if(sky==2)x+=.14f*(float)Math.sin(time+i);
                    out.shape(sky==1?DROP:FLAKE,x,3.6f*(1-phase),z,0,0);
                }
            }else window(out,size);
            // Seeded paths keep the same particles on screen when animation is paused.
            boolean outdoors=RoomSpaces.outside(zone);
            if(sky==0||sky==3){
                int count=outdoors?28:10;
                for(int i=0;i<count;i++){
                    double t=time*(.12+.013*(i%4))+i*1.618;
                    float f=(float)(t-Math.floor(t)),s=(float)Math.sin(t*6.28),u=(i*13%count+.5f)/count;
                    float x=outdoors?size.x*(2*u-1):.264f-size.x;
                    float z=outdoors?size.z*(2*((i*17+.5f)%count)/count-1)+s*.18f:-.61f+u*2.03f+s*.09f;
                    float y=season==1?.42f+.28f*s+u*.92f:3.55f*(1-f);
                    if(!outdoors)y=1.24f+1.72f*y/3.55f;
                    out.shape(PETAL+season,x,y,z,360*f,s*44);
                }
            }
            furniture(out,items);
        }
        private void window(Parts out,Size size){
            float x=-1.77f-(size.x-3.2f)*.69f;
            out.shape(HAND_H,x,2.75f,.23f-size.z,0,-30*(hour%12)-minute*.5f);
            out.shape(HAND_M,x,2.75f,.226f-size.z,0,-6f*minute);
            if(sky!=0){
                out.shape(CLOUD,.244f-size.x,2.78f,-.24f,0,0);
                if(sky==3)return;
                for(int i=0;i<34;i++){
                    float progress=(i*.618f+time*(sky==1?1.22f:.245f)*(1+.07f*(i%5)))%1;
                    float z=-.674f+2.23f*((i*13)%34)/33f;
                    if(sky==2)z+=.071f*(float)Math.sin(i+time*1.6);
                    out.shape(sky==2?FLAKE:DROP,.259f-size.x,3.003f-1.83f*progress,z,0,0);
                }
            }
        }
        private void furniture(Parts out,Place[] items){
            Place p=items[RECORD];
            if(p!=null)part(out,DISC,p,-.211f,.941f,0,turn?time*200%360:0);
            p=items[PLANT];
            if(p!=null)for(int j=0;j<blooms;j++){
                float t=j*2.4f;
                part(out,FLOWER,p,.303f*(float)Math.cos(t),1.18f+.15f*(j%3),.303f*(float)Math.sin(t),24);
            }
            if(p!=null&&rain<4)for(int j=0;j<12;j++)
                part(out,SHOWER,p,.24f*(float)Math.sin(j),1.8f-(rain*1.5f+.109f*j)%1,.22f*(float)Math.cos(j),0);
            p=items[TANK];
            if(p!=null){
                float feed=meal<10?1f:0;
                for(int i=0;i<2;i++){
                    double t=time*(1.1+.34*i)+Math.PI*i;
                    float px=(float)Math.sin(t)*(.378f-.18f*feed);
                    float py=1.19f-.185f*i+.041f*(float)Math.sin(2*t)+.085f*feed;
                    part(out,i==0?GINGER:CORAL,p,px,py,.16f,(float)(90-90*Math.tanh(Math.cos(t)*6)));
                    for(int n=0;n<3;n++)
                        part(out,PEARL,p,(i==0?-.423f:.423f)+.025f*(float)Math.cos(t+n),.918f+.417f*((.34f*n+time*.617f)%1),.26f,0);
                }
                if(meal<6)for(int j=0;j<7;j++)part(out,CRUMB,p,.236f*(float)Math.cos(j*2.4),1.351f-.40f*((.16f*j+.73f*meal)%1),.24f,0);
            }
            p=items[CAT];if(p==null)return;
            if(kitten==null){
                float breath=.012f*(float)Math.sin(time*2.75f);
                part(out,KIT_BODY,p,.039f,.504f+breath,-.04f,-90);
                part(out,pat?KIT_FACE:KIT_DOZE,p,-.175f,(pat?.67f:.56f)+breath,.105f,pat?20:6);
                part(out,TAIL,p,.138f,.45f,.172f,-65+15*(float)Math.sin(3*time));
                for(int i:new int[]{-1,1})part(out,KIT_FOOT,p,-.16f+i*.077f,.55f,.22f,0);
                if(pat)part(out,HEART,p,-.165f,1.04f+.05f*(float)Math.sin(time*4),.11f,26);
            }else{
                p=kitten;
                float h=lift+.23f+(paw<0?.009f*(float)Math.sin(3*time):.025f*Math.abs((float)Math.sin(paw*6.28)));
                part(out,KSHADOW,p,0,0,0,0);part(out,KIT_BODY,p,0,h,0,0);
                part(out,pat||time%4>.17?KIT_FACE:KIT_DOZE,p,0,h+.165f,.196f,paw<0?16*(float)Math.sin(time*2):0);
                part(out,TAIL,p,0,h,-.141f,18*(float)Math.sin(time*3));
                for(int i:new int[]{-1,1})for(int k:new int[]{-1,1}){
                    float drive=paw<0?0:i*k*(float)Math.sin(paw*2*Math.PI);
                    float up=paw<0?0:Math.max(0,i*k*(float)Math.cos(paw*2*Math.PI));
                    part(out,KIT_FOOT,p,i*.081f,.192f+lift+.067f*up,k*.13f+.064f*drive,0);
                }
                if(pat)part(out,HEART,p,0,h+.58f,.177f,0);
            }
        }
    }
    /** A short-lived route for the ginger cat. It never moves either avatar. */
    static final class Cat {
        Place pos;
        float phase,lift,walk=-1;
        private long start,stay,next;
        private ArrayList<Place> trail;
        private int leg;
        private boolean back;
        boolean away(){return pos!=null;}
        void reset(){pos=null;trail=null;walk=-1;next=start=stay=0;lift=0;}
        private static Place bed(Place home){return new Place(home.x,home.z,0,home.angle(CAT));}
        boolean call(Place[] items,Size size,long now,int who){
            if(items[CAT]==null||away())return false;
            trail=RoomMotion.catRoute(items,size,who);
            if(trail==null)return false;
            pos=bed(items[CAT]);start=now;leg=0;back=false;lift=.32f;return true;
        }
        private static float dist(Place a,Place b){return (float)Math.hypot(a.x-b.x,a.z-b.z);}
        void tick(Place[] items,Size bounds,long now,boolean roam){
            if(items[CAT]==null){reset();return;}
            if(pos==null){
                if(next==0)next=now+25000;
                if(roam&&now>=next){next=now+95000;call(items,bounds,now,SELF);}
                return;
            }
            if(stay>now){walk=-1;return;}
            if(stay!=0){start=now;stay=0;back=true;leg=trail.size()-1;}
            while(true){
                Place a=trail.get(leg),b=trail.get(leg+(back?-1:1));
                float length=dist(a,b);
                long ms=Math.max(90,Math.round(length*1000));
                float f=clamp((now-start)/(float)ms,0,1);
                float x=a.x+(b.x-a.x)*f,z=a.z+(b.z-a.z)*f;
                float yaw=(float)Math.toDegrees(Math.atan2(b.x-a.x,b.z-a.z));
                pos=new Place(x,z,0,yaw);
                walk=phase+length*f/.49f;
                float h=clamp(1-dist(pos,items[CAT])/.8f,0,1);
                lift=.32f*h+.14f*(float)Math.sin(Math.PI*h);
                if(f<1)return;
                phase+=length/.49f;start+=ms;leg+=back?-1:1;
                if(back&&leg==0){reset();next=now+95000;return;}
                if(!back&&leg==trail.size()-1){stay=now+11000;walk=-1;return;}
            }
        }
    }
}
