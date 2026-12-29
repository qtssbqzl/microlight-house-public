package home.channel;

import java.util.ArrayList;
import static home.channel.RoomPlan.*;

/** Shared, density-independent room controls. The phone gives each button a native view. */
final class RoomPanel {
    static final int VIEW=0,ACT=1,DECOR=2,SPACE=3,OPTIONS=4;
    static final String[] TABS={"视角","动作","布置","扩建","设置"};
    static final String[] VERBS={"approach","wave","sit","stand","home","face","greet","together","hug"};
    static final int[] PRESETS={0,4,8};
    static final int[][] GROUPS={{BED,SHELF,CHAIR,TABLE},{SOFA,DESK,WARDROBE,NIGHTSTAND},
        {TANK,MIRROR,RECORD,CAT},{LAMP,PLANT,WHALE},{FIGURE,SELF},{CUSTOM,CUSTOM+1,CUSTOM+2,CUSTOM+3}};
    static final int BAR=70,HEIGHT=246;
    static int group(int id){return id>=CUSTOM?5:id<LAMP?0:id<FIGURE?3:id<SOFA?4:id<TANK?1:2;}
    static boolean edits(int tab){return tab==DECOR||tab==SPACE;}
    final ArrayList<Cell> cells=new ArrayList<>();
    final int ink,sub,paper,green,soft,well,rule,alert;
    final int w;
    final boolean night;
    boolean share=true,landscape;
    // Only move the dock to the side if both it and the scene have usable width.
    static int sideWidth(int width,boolean landscape){
        if(!landscape||width<520)return 0;
        return Math.min(352,Math.max(256,Math.round(width*.38f)));
    }
    int zone;
    String timeLabel="窗边日常  ›",activityLabel="小屋日常  ›";
    static final class Cell {
        final String key;
        final int x,y,w,h;
        String icon="",label="",detail="",description="";
        int bg,fg,accent,r=15,stroke,font=14,iconSize=23;
        boolean left,stack,selected,disabled,bold=true;
        Cell(String k,int x,int y,int w,int h,int text,int fill){
            key=k;this.x=x;this.y=y;this.w=w;this.h=h;fg=accent=text;bg=fill;
        }
        Cell icon(String name,int color,int size){icon=name;accent=color;iconSize=size;return this;}
        Cell label(String name,int size){label=name;font=size;return this;}
        Cell explain(String text){description=text;return this;}
        Cell radius(int rad){r=rad;return this;}
        Cell choose(boolean on){selected=on;return this;}
        Cell disable(boolean off){disabled=off;return this;}
        Cell stack(){stack=true;return this;}
        Cell left(){left=true;return this;}
        Cell light(){bold=false;return this;}
        boolean button(){return !key.isEmpty()&&key.charAt(0)!='_';}
        int iconLeft(){return x+(w-iconSize)/2;}
        int iconTop(){return y+(h-iconSize-(stack?font+7:0))/2;}
        int center(){return y+h/2+(stack?(iconSize+5)/2:detail.isEmpty()?0:-9);}
    }
    RoomPanel(int width,boolean dark){
        night=dark;w=width;
        ink=dark?0xfff1f5ff:0xff193e42;sub=dark?0xffb1c1d7:0xff59757a;
        paper=dark?0xff25324b:0xfffffefa;green=dark?0xff9de2cd:0xff126b61;
        soft=dark?0xff304f58:0xffdaf1e9;well=dark?0xff303f5a:0xffeef4f3;
        rule=dark?0xff3b4a62:0xffe5eeeb;alert=dark?0xffffb791:0xffa24427;
    }
    private Cell box(String key,int x,int y,int width,int height,int fg,int bg){
        Cell c=new Cell(key,x,y,width,height,fg,bg);cells.add(c);return c;
    }
    private Cell label(String key,int x,int y,int width,int height,String text,int sp,int color){
        return box(key,x,y,width,height,color,0).label(text,sp).left();
    }
    private Cell slot(String key,int i,int n,int edge,int gap,int top,int h,int fg,int bg){
        int span=w-2*edge+gap,x=span*i/n;
        return box(key,edge+x,top,span*(i+1)/n-x-gap,h,fg,bg);
    }
    private Cell option(String key,int i,int n,int y,int h,String name,boolean checked){
        Cell c=slot(key,i,n,n==6&&w<300?3:14,n==6&&w<300?2:6,y,h,checked?green:sub,checked?soft:well);
        c.label(name,13).choose(checked).radius(13);
        if(checked)c.stroke=green;
        return c;
    }
    void header(int tab,Size size,String status,boolean undo){
        boolean edit=edits(tab);
        box("back",0,12,46,46,ink,paper).radius(23).icon(edit?"x":"back",ink,22).explain(edit?"取消编辑":"返回主页");
        boolean compact=w<350;
        int end=w-(edit?121:compact?103:147);
        if(!edit||w>=304){
            end-=54;
            box("turnScreen",end+3,12,48,46,green,paper).radius(20)
                .label(landscape?"竖屏":"横屏",13).explain(landscape?"切换到竖屏":"切换到横屏");
        }
        label("",57,9,end-57,30,edit?"编辑小屋":RoomSpaces.NAMES[zone],19,ink);
        label("_status",57,38,end-55,21,edit?size.dimensions():status,12,edit?sub:green).light();
        if(edit){
            box("undo",w-114,12,46,46,green,paper).radius(23).icon("undo",green,22).explain("撤销").disable(!undo);
            box("save",w-62,12,62,46,paper,green).label("保存",15).radius(23);
        }else{
            if(compact){
                String target=night?"sun":"moon";
                box(target,w-98,12,46,46,green,paper).radius(23).icon(target,green,21).explain(night?"切换白天":"切换夜晚");
            }else{
                box("",w-142,12,90,46,sub,night?well:0xffd5e9e7).radius(23);
                for(int i=0;i<2;i++){
                    boolean on=(i==1)==night;
                    String key=i==0?"sun":"moon";
                    box(key,w-139+i*44,15,40,40,sub,on?paper:0).radius(20).choose(on)
                        .icon(key,on?(night?0xffffd891:0xffce721a):sub,21).explain(i==0?"白天":"夜晚");
                }
            }
            box("hide",w-46,12,46,46,green,paper).radius(23).icon("expand",green,20).explain("隐藏面板");
        }
    }
    private void tile(String key,int i,int count,String name,String icon,int color,boolean chosen,int y,int h){
        int[] light={0xffdcf2eb,0xfffce9df,0xffe4eafa,0xfff6e4ed,0xfff9edcf};
        int[] dark={0xff304f55,0xff503f43,0xff354669,0xff503e57,0xff514836};
        int[] dayInk={0xff167665,0xffb5512c,0xff465eac,0xff9d4877,0xff936211};
        int[] nightInk={0xff9de2cd,0xffffb991,0xffb9cbff,0xffffb3d6,0xfff5d58b};
        Cell c=slot(key,i,count,14,6,y,h,ink,(night?dark:light)[color]);
        c.label(name,13).icon(icon,(night?nightInk:dayInk)[color],h<80?23:29).stack().choose(chosen);
        if(chosen)c.stroke=green;
    }
    void body(int tab,RoomPlan plan,int selected,String[] names,boolean available,boolean full,boolean idle,int focus){
        Size size=plan.size();
        String[] icons={"camera","heart","sofa","size","settings"};
        for(int i=0;i<TABS.length;i++){
            boolean on=tab==i;
            slot("tab"+i,i,5,10,2,10,58,on?green:sub,on?soft:0).label(TABS[i],12)
                .icon(icons[i],on?green:sub,21).stack().choose(on);
        }
        box("",16,77,w-32,1,0,rule);
        if(tab==VIEW){
            slot("zones",0,3,12,6,83,40,paper,green).label("换房间  ›",13).radius(17);
            slot("daily",1,3,12,6,83,40,green,soft).label(timeLabel,12).radius(17);
            slot("tab3",2,3,12,6,83,40,green,soft).label(size.area()+"  ›",12).explain("扩建小屋，当前 "+size.area());
            String[] keys={"house","pair","peer","self"};
            String[] titles={"全景","双人",names[FIGURE],names[SELF]};
            for(int i=0;i<4;i++)tile("cam"+i,i,4,titles[i],keys[i],i,i==focus,128,80);
            label("_day",18,212,w-34,28,activityLabel,12,sub).light();
        }else if(tab==ACT){
            String[] titles={"走近","挥手","坐下","起身","归位","对视","问好","并肩","抱抱"};
            for(int i=0;i<5;i++)tile("act"+i,i,5,titles[i],VERBS[i],i,false,82,48);
            for(int i=5;i<9;i++)tile("act"+i,i-5,4,titles[i],VERBS[i],new int[]{2,4,0,3}[i-5],false,135,50);
            box("duo",14,191,w-28,45,green,soft).label("双人动作与邀请    ›",15).radius(16);
        }else if(tab==DECOR){
            int g=group(selected);
            String[] titles={"基础","起居","趣物","摆件","角色","导入"};
            String[] items={"bed","shelf","sit","table","lamp","plant","whale","peer","self",
                "sofa","desk","closet","drawer","tank","mirror","record","cat","plant","drawer","table","closet"};
            for(int i=0;i<titles.length;i++)option("grp"+i,i,titles.length,86,40,titles[i],g==i);
            for(int i=0;i<GROUPS[g].length;i++){
                int id=GROUPS[g][i];
                tile("obj"+id,i,GROUPS[g].length,names[id],items[id],(id+1)%5,id==selected,133,58);
                if(id>=BASE_COUNT){
                    Cell item=cells.get(cells.size()-1);
                    boolean placed=plan.get(id)!=null;
                    item.explain(names[id]+(placed?"，已放置":"，可放入"));
                    if(placed)box("",item.x+item.w-13,140,6,6,green,green).radius(3);
                }
            }
            boolean absent=plan.get(selected)==null,canStore=selected>=BASE_COUNT&&!absent;
            int left=canStore?w-176:w-130;
            label("_tip",14,195,left-16,44,absent?"点空地或自动放入":w<320?"拖动摆放":"拖动或点空地摆放",12,sub).light();
            if(g==5)box("props",left,195,50,44,sub,0).label("导入",13).explain("导入或替换本机家具");
            else box("preset",left,195,50,44,sub,0).label("方案",13).explain("整套布置或恢复初始布置");
            if(canStore)box("store",w-126,195,49,44,sub,well).label("收起",13).explain("收起"+names[selected]);
            box(absent?"add":"rotate",w-71,195,58,44,green,soft).label(absent?"放入":"旋转",13)
                .explain((absent?"自动放入":"旋转")+names[selected]);
        }else if(tab==SPACE){
            label("",17,82,w-128,29,"房间尺寸",15,ink);
            box("",w-116,82,100,29,green,0).label(size.area(),15);
            String[] preset={"初始","宽敞","开阔"};
            for(int i=0;i<3;i++){
                Size next=new Size(PRESETS[i],PRESETS[i]);
                option("size"+i,i,3,114,53,preset[i],next.same(size)).detail=next.dimensions().replace(" m","");
            }
            for(int i=0;i<2;i++){
                int start=i==0?14:w/2+4,width=w/2-18,step=i==0?size.across:size.along;
                String axis=i==0?"宽度":"进深";
                box("",start,176,width,58,ink,well).radius(18);
                Cell metric=box("",start+37,176,width-74,58,ink,0).label(axis,12);
                metric.detail=String.format(java.util.Locale.ROOT,"%.1f m",i==0?2*size.x:2*size.z);
                for(int j=0;j<2;j++){
                    box("step"+(2*i+j),start+(j==0?0:width-40),180,40,50,green,0)
                        .icon(j==0?"minus":"plus",green,17).explain((j==0?"减少":"增加")+axis+" 0.4 米")
                        .disable(j==0?step==0:step==Size.LIMIT);
                }
            }
        }else{
            option("lite",0,2,88,44,"轻量人偶",!full);
            option("full",1,2,88,44,available?"全身模型":"未装全身模型",full).disable(!available);
            option("idle",0,3,138,44,idle?"待机 · 开":"待机 · 关",idle).explain(idle?"待机动作已开启":"待机动作已暂停");
            option("share",1,3,138,44,w<300?"感知":"场景感知",share).explain(share?"场景感知已开启":"场景感知已关闭");
            slot("orientation",2,3,14,6,138,44,green,soft).label(w<300?"横竖屏":"屏幕方向",13);
            slot("dress",0,available?3:2,14,7,190,44,green,soft).label("衣橱与模型",13);
            slot("daily",1,available?3:2,14,7,190,44,green,well).label("小屋日常",13);
            if(available)slot("help",2,3,14,7,190,44,green,well).label("指南与署名",13);
        }
    }

    /** 24 unit line drawings shared by the native buttons and the desktop proof. */
    interface Pen {
        void move(float x,float y);
        void line(float x,float y);
        void curve(float a,float b,float x,float y);
        void ring(float x,float y,float r);
    }
    static void trace(String icon,Pen pen){
        String[] a=path(icon).split(" ");
        int i=0;
        while(i<a.length){
            String op=a[i];
            if(op.equals("M")||op.equals("Q")||op.equals("O"))i++;
            float x=Float.parseFloat(a[i++]),y=Float.parseFloat(a[i++]);
            if(op.equals("M"))pen.move(x,y);
            else if(op.equals("Q"))pen.curve(x,y,Float.parseFloat(a[i++]),Float.parseFloat(a[i++]));
            else if(op.equals("O"))pen.ring(x,y,Float.parseFloat(a[i++]));
            else pen.line(x,y);
        }
    }
    private static String path(String name){
        switch(name){
        case "desk":return "M 2 12 22 12 M 4 12 4 21 M 20 12 20 21 M 12 12 12 17 20 17 M 15 14.5 17 14.5 M 6 12 8 4 13 4 14 7 9 7";
        case "closet":return "M 4 20 4 5 Q 4 3 6 3 18 3 Q 20 3 20 5 20 20 4 20 M 12 3 12 16 M 4 16 20 16 M 9 9 9 11 M 15 9 15 11 M 6 20 6 22 M 18 20 18 22";
        case "drawer":return "M 4 11 20 11 20 20 4 20 4 11 M 10 15 14 15 M 12 11 12 7 M 7 7 9 2 15 2 17 7 7 7";
        case "tank":return "M 2 5 22 5 M 3 5 3 19 21 19 21 5 M 3 9 Q 7 7 12 9 Q 17 11 21 9 M 8 13 Q 12 9 15 13 Q 12 17 8 13 6 15 6 11 8 13 O 17 12 0.8";
        case "mirror":return "M 6 19 6 9 Q 6 2 12 2 Q 18 2 18 9 18 19 6 19 M 12 19 12 22 M 8 22 16 22 M 10 12 14 8 M 12 15 14 13";
        case "record":return "M 3 4 21 4 21 20 3 20 3 4 O 10 12 5 O 10 12 1 M 18 8 18 13 16 15";
        case "cat":return "M 4 14 4 4 9 7 Q 12 6 15 7 20 4 20 14 M 3 14 21 14 21 17 Q 21 21 17 21 7 21 Q 3 21 3 17 3 14 M 8 10 9 11 10 10 M 14 10 15 11 16 10";
        case "x":return "M 6 6 18 18 M 6 18 18 6";
        case "back":return "M 15 5 8 12 15 19";
        case "undo":return "M 8 4 3 9 8 14 M 4 9 15 9 Q 21 9 21 14 Q 21 19 15 19 10 19";
        case "sun":return "O 12 12 4.5 M 12 2 12 4 M 12 20 12 22 M 2 12 4 12 M 20 12 22 12 M 5 5 6 6 M 18 18 19 19 M 5 19 6 18 M 18 6 19 5";
        case "moon":return "M 10 3 Q 6 13 20 15 Q 18 22 10 21 Q 2 19 3 11 Q 4 5 10 3 M 17 3 17 9 M 14 6 20 6";
        case "expand":return "M 3 9 3 3 9 3 M 15 3 21 3 21 9 M 3 15 3 21 9 21 M 15 21 21 21 21 15";
        case "camera":return "M 5 7 8 7 10 4 14 4 16 7 19 7 Q 22 7 22 10 22 17 Q 22 20 19 20 5 20 Q 2 20 2 17 2 10 Q 2 7 5 7 O 12 13 3.5";
        case "face":return "M 2 12 Q 12 0 22 12 Q 12 24 2 12 O 12 12 3";
        case "greet":return "M 5 17 Q 2 16 2 11 Q 2 4 11 4 Q 20 4 20 11 Q 20 18 11 18 6 21 7 17 M 7 10 7 11 M 14 10 14 11 M 9 14 Q 11 15 13 14";
        case "together":return "O 7 7 3 O 17 7 3 M 2 20 2 16 Q 2 13 7 13 Q 12 13 12 16 12 20 M 12 16 Q 12 13 17 13 Q 22 13 22 16 22 20";
        case "hug":
        case "heart":return "M 12 21 Q 2 14 2 9 Q 2 4 7 4 Q 10 4 12 7 Q 14 4 17 4 Q 22 4 22 9 Q 22 14 12 21";
        case "sofa":return "M 5 10 5 7 Q 5 4 9 4 15 4 Q 19 4 19 7 19 10 M 7 14 7 12 Q 7 8 3 10 Q 2 11 2 13 2 16 Q 2 19 5 19 19 19 Q 22 19 22 16 22 12 Q 22 9 19 10 Q 17 10 17 13 17 14 7 14 M 5 19 5 21 M 19 19 19 21";
        case "size":return "M 12 4 4 4 4 20 20 20 20 12 M 10 14 21 3 M 15 3 21 3 21 9";
        case "settings":return "M 3 7 6 7 M 12 7 21 7 M 3 17 12 17 M 18 17 21 17 O 9 7 3 O 15 17 3";
        case "plus":return "M 3 12 21 12 M 12 3 12 21";
        case "minus":return "M 3 12 21 12";
        case "house":return "M 2 10 12 2 22 10 M 5 8 5 19 Q 5 21 7 21 17 21 Q 19 21 19 19 19 8 M 9 21 9 14 Q 9 11 12 11 Q 15 11 15 14 15 21";
        case "pair":return "O 9 8 3.5 M 2 20 Q 2 14 9 14 Q 16 14 16 20 M 16 5 Q 21 8 16 11 M 18 14 Q 22 15 22 20";
        case "peer":return "M 4 12 Q 4 4 12 4 Q 20 4 20 12 22 16 19 16 Q 17 21 12 21 Q 7 21 5 16 2 16 4 12 M 12 4 Q 10 1 7 2 M 5 12 Q 10 12 12 8 Q 15 12 19 12 M 9 14 9 15 M 15 14 15 15";
        case "self":return "M 5 9 3 3 9 5 Q 12 4 15 5 21 3 19 9 Q 23 20 12 21 Q 1 20 5 9 M 9 12 9 13 M 15 12 15 13 M 11 16 13 16";
        case "approach":return "M 3 8 Q 3 3 6 3 Q 10 3 9 11 3 11 3 8 M 4 14 9 14 Q 9 18 6 18 Q 4 18 4 14 M 15 12 Q 14 6 18 6 Q 22 6 21 14 15 14 15 12 M 16 17 21 17 Q 21 21 18 21 Q 16 21 16 17";
        case "wave":return "M 7 14 4 9 Q 3 6 6 7 10 12 6 5 Q 6 2 9 4 13 10 11 4 Q 12 2 14 4 17 10 16 6 Q 17 4 19 7 Q 25 20 14 22 Q 9 22 3 16 Q 1 12 7 14 M 2 5 3 3 M 21 3 22 5";
        case "sit":return "M 6 12 6 5 Q 6 3 8 3 16 3 Q 18 3 18 5 18 12 M 5 12 19 12 Q 22 14 19 16 5 16 Q 2 14 5 12 M 7 16 6 21 M 17 16 18 21";
        case "stand":return "M 12 16 12 3 M 6 9 12 3 18 9 M 4 17 Q 5 22 12 21 Q 19 22 20 17";
        case "home":return "M 12 21 Q 4 13 4 10 Q 4 3 12 3 Q 20 3 20 10 Q 20 13 12 21 O 12 10 3";
        case "bed":return "M 3 5 3 20 M 3 15 21 15 21 20 M 3 12 21 12 21 15 M 6 12 6 9 Q 6 7 9 7 Q 12 7 12 9 12 12 M 13 9 19 9 Q 21 9 21 12";
        case "shelf":return "M 3 3 21 3 21 21 3 21 3 3 M 3 12 21 12 M 7 7 7 12 M 11 6 11 12 M 15 7 17 12 M 7 17 13 17";
        case "table":return "M 3 9 21 9 21 13 3 13 3 9 M 7 13 5 20 M 17 13 19 20 M 8 9 8 4 14 4 14 9";
        case "lamp":return "M 8 3 16 3 20 12 4 12 8 3 M 12 12 12 21 M 7 21 17 21 M 17 12 17 15";
        case "plant":return "M 6 14 18 14 16 21 8 21 6 14 M 12 14 Q 12 3 3 4 Q 3 11 11 11 M 12 12 Q 12 3 21 3 Q 21 11 12 12";
        case "whale":return "M 3 13 Q 3 6 10 7 Q 15 8 16 13 Q 20 12 21 8 Q 24 19 10 19 Q 3 19 3 13 M 7 12 7 13 M 11 4 9 2 M 13 4 15 2";
        default:throw new IllegalArgumentException(name);
        }
    }
}
