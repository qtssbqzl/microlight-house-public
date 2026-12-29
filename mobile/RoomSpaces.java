package home.channel;

import static home.channel.RoomPlan.*;

/** The original room keeps its keys. Other rooms own independent edits and activity clocks. */
final class RoomSpaces {
    static final String[] NAMES={"窗边小屋","阳台","厨房","花园"};
    static final String[] BLURBS={"窗景与书架","木露台和垂花","薄荷瓷砖与烤箱","草地、果树与围篱"};
    static int valid(int i){return i>=0&&i<NAMES.length?i:0;}
    static boolean outside(int i){return i==1||i==3;}
    static String key(int room,String base){return room==0?base:base+".zone"+room;}
    static String item(int room,int id){
        if(room==2&&id==WARDROBE)return "冰箱";
        if(room==2&&id==NIGHTSTAND)return "烤箱";
        return RoomPlan.NAMES[id];
    }
    static void load(RoomPlan plan,int id,String serialized){
        if(plan.load(serialized))return;
        RoomPlan defaults=new RoomPlan();
        if(id!=0){
            defaults.furnish();
            for(int i=BASE_COUNT;i<COUNT;i++){
                boolean include=id==1?i==SOFA||i==RECORD||i==CAT:id==2?i==NIGHTSTAND||i==WARDROBE||i==TANK||i==DESK:
                    i==SOFA||i==CAT||i==TANK;
                if(!include)defaults.store(i);
            }
            if(id==3)defaults.resize(new Size(10,10));
            if(id==2){
                defaults.place(TABLE,new Place(0,-1.7f,0));
                defaults.place(CHAIR,new Place(-1.5f,-1.7f,1));
            }
        }
        if(!plan.load(defaults.encode()))throw new IllegalStateException("Invalid preset");
    }
    // Optional furniture can be added/removed. Exclude both avatars even when they were moved.
    static int[] delta(RoomPlan prior,RoomPlan next){
        int[] mask=new int[3];
        for(int i=0;i<COUNT;i++){
            if(i==SELF||i==FIGURE)continue;
            Place a=prior.get(i),b=next.get(i);
            if(a==null&&b!=null)mask[0]|=1<<i;
            else if(a!=null&&b==null)mask[1]|=1<<i;
            else if(a!=null&&(a.turn!=b.turn||Math.abs(a.x-b.x)>.002f||Math.abs(a.z-b.z)>.002f))mask[2]|=1<<i;
        }
        return mask;
    }
}
