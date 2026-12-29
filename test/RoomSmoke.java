package home.channel;

import static home.channel.RoomPlan.*;
import java.util.Random;
import java.io.*;
import java.nio.*;

/** All tests run offline on plain Java, with the same dimensions and camera as Android. */
public final class RoomSmoke {
    private static void check(boolean value,String text){if(!value)throw new AssertionError(text);}
    private static void near(float a,float b){check(Math.abs(a-b)<.002f,"expected "+a+" got "+b);}
    private static void checkScene(RoomPlan plan){
        for(int i=0;i<COUNT;i++)if(plan.get(i)!=null)
            check(plan.blocked(i,plan.get(i))==-1,"bad placement "+i+" "+NAMES[i]);
    }
    private static void plan(){
        RoomPlan p=new RoomPlan();checkScene(p);
        String initial=p.encode();
        check(p.place(TABLE,snap(4,4,1))==-2,"outside");
        check(p.place(TABLE,p.get(CHAIR))==CHAIR,"overlap");
        check(!p.canUndo()&&initial.equals(p.encode()),"refused moves mutate layout");
        check(p.place(PLANT,snap(-1.7f,1.95f,1))==-1,"valid move");
        String moved=p.encode();
        check(!initial.equals(moved),"move not recorded");
        RoomPlan reopened=new RoomPlan();check(reopened.load(moved),"load");
        check(moved.equals(reopened.encode()),"round trip");
        check(!reopened.load("garbage")&&!reopened.load(moved+",")&&!reopened.load(moved.replaceFirst("^2,","3,")),"bad schema");
        check(!reopened.load(moved.replaceFirst("^2,0,0,18,-10,0","2,0,0,18,-10,9")),"bad orientation");
        check(!reopened.load(moved.replaceFirst("^2,0,0,18,-10,0","2,0,0,-18,-22,0")),"bad overlap");
        check(moved.equals(reopened.encode()),"failed load clobbered data");
        p.reset();check(initial.equals(p.encode()),"reset");
        p.undo();check(moved.equals(p.encode()),"undo reset");
        p.undo();check(!p.canUndo()&&initial.equals(p.encode()),"undo");
        near(p.get(BED).width(BED),new Place(0,0,1).depth(BED));
        Random random=new Random(8841);
        int success=0;
        for(int k=0;k<1600;k++){
            int id=random.nextInt(BASE_COUNT);
            String before=p.encode();
            int result=p.place(id,snap(random.nextFloat()*6-3,random.nextFloat()*5-2.5f,random.nextInt(4)));
            if(result==-1)success++;
            else check(before.equals(p.encode()),"invalid move");
            checkScene(p);
            check(reopened.load(p.encode()),"invalid saved layout");
        }
        check(success>40,"not enough edits");
        int count=0;while(p.canUndo()){count++;p.undo();checkScene(p);}
        check(count==40,"history cap");
    }
    private static void expansion(){
        RoomPlan p=new RoomPlan();
        String v1="1,18,-10,0,-18,-22,0,-20,0,0,0,-9,0,1,-21,0,-17,20,1,23,16,0,9,13,0,-5,19,0";
        check(p.load(v1)&&p.size().same(Size.BASE),"0.23 upgrade");
        near(p.get(PLANT).x,-1.7f);
        String before=p.encode();
        for(int a=0;a<=Size.LIMIT;a++)for(int b=0;b<=Size.LIMIT;b++){
            Size size=new Size(a,b);
            check(p.resize(size)==-1&&p.size().same(size),"resize");
            check(p.encode().equals("2,"+a+","+b+v1.substring(1)),"resize moved furniture");
            RoomPlan other=new RoomPlan();
            check(other.load(p.encode())&&other.encode().equals(p.encode()),"restore size");
            for(int[] dim:new int[][]{{864,912},{1350,584},{320,214}}){
                Camera c=Camera.initial(size,dim[0],dim[1]);
                for(float x:new float[]{-size.x,size.x})for(float z:new float[]{-size.z,size.z}){
                    float u=c.px(x,z),v=c.py(x,0,z);
                    check(u>0&&v>0&&u<c.w&&v<c.h,"new floor outside frame");
                    float[] point=c.floor(u,v);near(point[0],x);near(point[1],z);
                    float[] m=c.matrix();
                    near(u,(1+m[0]*x+m[8]*z+m[12])*c.w*.5f);
                    near(v,(1-m[1]*x-m[9]*z-m[13])*c.h*.5f);
                }
            }
        }
        Size max=p.size();
        check(p.place(PLANT,snap(4.7f,4,0))==-1,"use new corner");
        check(p.place(PLANT,snap(4.8f,4,0))==-2,"maximum boundary");
        String large=p.encode();
        RoomPlan rotated=new RoomPlan();
        check(rotated.load(large),"draft lost on rotation");
        rotated.restoreUndo(p.undoStates());rotated.undo();
        near(rotated.get(PLANT).x,-1.7f);check(rotated.size().same(max),"rotated undo placement");
        rotated.undo();check(rotated.size().same(new Size(10,9)),"rotated undo size");
        check(p.resize(Size.BASE)==PLANT&&large.equals(p.encode()),"reject destructive shrink");
        for(String bad:new String[]{"2,11,3","2,0,-1","2,3.0,4","2,0,0","2,10,0","2,x,1"})
            check(!p.load(large.replaceFirst("^2,10,10",bad))&&p.encode().equals(large),"invalid size "+bad);
        p.reset();check(p.size().same(max),"reset lost size");
        p.undo();check(p.encode().equals(large),"undo reset");
        p.undo();near(p.get(PLANT).x,-1.7f);
        check(p.resize(Size.BASE)==-1&&p.encode().equals(before),"shrink after move");
        p.undo();check(p.size().same(max),"undo shrink");
        check(p.place(SELF,snap(4,3.9f,0))==-1&&p.place(FIGURE,snap(-4,3.9f,0))==-1,"move both");
        RoomMotion motion=new RoomMotion();
        check(motion.begin("approach",p.snapshot(),max,0),"expanded walk");
        motion.update(25000);
        Place end=motion.current(p.get(FIGURE));check(end.x>2.9f&&end.z>3,"walked outside original footprint");
        check(motion.begin("home",p.snapshot(),max,30000),"walk back");
        motion.update(60000);near(motion.current(p.get(FIGURE)).x,-4);
        float[] shell=new RoomScene(max).mesh(RoomScene.SHELL);
        float mx=0,mz=0;
        for(int j=0;j<shell.length;j+=RoomScene.STRIDE){
            if(shell[j+1]>-.5f){mx=Math.max(mx,shell[j]);mz=Math.max(mz,shell[j+2]);}
        }
        check(mx>max.x&&mz>max.z&&mx<max.x+.4f&&mz<max.z+.4f,"walls and floor");
        System.out.println("PASS 121 room sizes, 0.23 upgrade, shrink guard, expanded camera, geometry and walking");
    }
    private static void panels(){
        RoomPanel.Pen pen=new RoomPanel.Pen(){
            public void move(float x,float y){}
            public void line(float x,float y){}
            public void curve(float a,float b,float x,float y){}
            public void ring(float x,float y,float r){}
        };
        for(int w=240;w<=1440;w++){
            check(RoomPanel.sideWidth(w,false)==0,"portrait drawer should stay at bottom");
            int side=RoomPanel.sideWidth(w,true);
            check(w<520?side==0:side>=256&&side<=352&&w-24-side>=240,"landscape drawer width");
        }
        for(int width:new int[]{256,276,296,303,304,336,349,350,370,460,720})for(int tab=0;tab<=4;tab++)
            for(boolean night:new boolean[]{true,false})for(int id=0;id<COUNT;id++){
                RoomPlan plan=new RoomPlan();
                RoomPanel bar=new RoomPanel(width,night),content=new RoomPanel(width,night);
                bar.landscape=width>=460;
                bar.header(tab,plan.size(),"本机预览",night);
                if(!RoomPanel.edits(tab)||width>=304)
                    check(bar.cells.stream().anyMatch(c->c.key.equals("turnScreen")&&c.label.equals(bar.landscape?"竖屏":"横屏")),"orientation toggle");

                content.body(tab,plan,id,NAMES,night,night,true,1);
                if(tab==RoomPanel.OPTIONS)
                    check(content.cells.stream().anyMatch(c->c.key.equals("orientation")),"orientation settings");
                for(RoomPanel ui:new RoomPanel[]{bar,content}){
                    for(RoomPanel.Cell c:ui.cells){
                        check(c.x>=0&&c.w>0&&c.x+c.w<=width&&c.y+c.h<=(ui==bar?RoomPanel.BAR:RoomPanel.HEIGHT),"panel bounds "+c.key);
                        if(!c.icon.isEmpty())RoomPanel.trace(c.icon,pen);
                        if(!c.button())continue;
                        check(c.w>=40&&c.h>=40&&!c.description.concat(c.label).isEmpty(),"tap target "+c.key);
                        for(RoomPanel.Cell q:ui.cells)if(q!=c&&q.button())
                            check(c.x+c.w<=q.x||q.x+q.w<=c.x||c.y+c.h<=q.y||q.y+q.h<=c.y,"overlap "+c.key+" and "+q.key);
                    }
                }
            }
        System.out.println("PASS five room panels, layout bounds, icon paths and distinct tap regions");
    }
    private static void camera(){
        RoomPlan p=new RoomPlan();
        Camera first=Camera.initial(864,1170);
        for(int i=0;i<COUNT;i++){
            Place a=p.get(i);if(a==null)continue;
            int hit=first.pick(p.snapshot(),first.px(a.x,a.z),first.py(a.x,SPEC[i][2]*.54f,a.z));
            check(hit==i,"first view tap mismatch "+i+" "+hit);
        }
        check(first.pick(p.snapshot(),1,1)==-1,"background");
        for(int[] size:new int[][]{{864,1170},{320,286},{1188,630},{2120,884}}){
            for(float angle:new float[]{6,35,51,84})for(float pitch:new float[]{6,16,28,72})for(float zoom:new float[]{.78f,1f,2.6f,5.5f}){
                Camera c=new Camera(size[0],size[1],angle,pitch,zoom,zoom==1?0:.45f,zoom==1?0:-.2f);
                float[] m=c.matrix();
                for(float x:new float[]{-X,0,X})for(float z:new float[]{-Z,0,Z}){
                    float[] ground=c.floor(c.px(x,z),c.py(x,0,z));near(x,ground[0]);near(z,ground[1]);
                    for(float y:new float[]{-.49f,0,3.55f}){
                        near(c.px(x,z),(1+m[0]*x+m[4]*y+m[8]*z+m[12])*c.w*.5f);
                        near(c.py(x,y,z),(1-m[1]*x-m[5]*y-m[9]*z-m[13])*c.h*.5f);
                        near(c.depth(x,y,z),-12*(m[2]*x+m[6]*y+m[10]*z));
                    }
                }
            }
        }
    }
    private static void meshes(){
        for(int[] dim:new int[][]{{864,1120},{1920,800}}){
            float[] sky=new RoomScene.Sky(dim[0],dim[1]).mesh();
            check(sky.length>0&&sky.length%(3*RoomScene.STRIDE)==0,"sky triangles");
            for(int i=2;i<sky.length;i+=RoomScene.STRIDE)
                check(sky[i]>.91f&&sky[i]<1,"sky clips room");
        }
        RoomScene scene=new RoomScene();
        int total=0;
        for(int i=0;i<RoomScene.PARTS;i++){
            float[] mesh=scene.mesh(i);
            check(mesh.length>0&&mesh.length%(3*RoomScene.STRIDE)==0,"incomplete triangles");
            total+=mesh.length/30;
            for(int j=0;j<mesh.length;j++){
                check(Float.isFinite(mesh[j]),"bad vertex");
                if(j%10==9)check(mesh[j]>=0&&mesh[j]<=1,"opacity");
            }
        }
        check(total<150000,"unexpected geometry growth");
        System.out.println("PASS 3D room: collisions, undo, persistence, picking, projections, "+total+" triangles");
    }
    private static byte[] fixture(){
        ByteBuffer bytes=ByteBuffer.allocate(20+12+3*44+6).order(ByteOrder.LITTLE_ENDIAN);
        bytes.putInt(0x3141484d).putInt(2).putInt(2).putInt(0).putInt(1);
        bytes.putInt(0).putInt(3).putInt(3);
        bytes.position(bytes.capacity()-6);
        return bytes.putShort((short)0).putShort((short)1).putShort((short)2).array();
    }
    private static void poses()throws Exception{
        RoomActor.Sink sink=new RoomActor.Sink(){
            public void texture(int id,byte[] png){}
            public void mesh(RoomActor actor,int texture,int n,ByteBuffer data,ByteBuffer indices){
                check(indices.remaining()==6&&n==3&&data.capacity()==132,"mesh block");
                for(boolean mine:new boolean[]{true,false}){
                    RoomActor.Sample last=actor.sample(mine,0,RoomActor.duration(mine)-.01f);
                    check(last.a==2&&last.b==3&&last.blend>.98f&&last.offset(n,true)+6*n==132,"pose stride");
                    check(actor.sample(mine,0,RoomActor.duration(mine)).a==0,"finish");
                    RoomActor.Sample end=actor.sample(mine,mine?15:5,-1);
                    check(end.a==1&&end.b==0&&end.blend>0&&end.blend<1,"idle wrap");
                }
            }
        };
        byte[] bytes=fixture();
        RoomActor.read(new ByteArrayInputStream(bytes),sink);
        for(int pos:new int[]{0,4,8,12,16,20,24,28,bytes.length-1,-1,-2}){
            byte[] broken=java.util.Arrays.copyOf(bytes,bytes.length+(pos==-1?-1:pos==-2?1:0));
            if(pos>=0)broken[pos]=(byte)255;
            try{RoomActor.read(new ByteArrayInputStream(broken),sink);throw new AssertionError("accepted malformed cache "+pos);}
            catch(IOException expected){}
        }
        RoomPlan p=new RoomPlan();
        for(int[] size:new int[][]{{864,1170},{320,286},{1188,630},{2120,884}}){
            Camera c=Camera.initial(size[0],size[1]).portrait(p.snapshot(),-1);
            for(int id:new int[]{FIGURE,SELF}){
                Place a=p.get(id);
                check(c.px(a.x,a.z)>0&&c.px(a.x,a.z)<c.w&&c.py(a.x,0,a.z)<c.h&&
                    c.py(a.x,SPEC[id][2],a.z)>0,"cropped portrait");
                check(c.pick(p.snapshot(),c.px(a.x,a.z),c.py(a.x,.98f,a.z))==id,"portrait tap");
            }
        }
        System.out.println("PASS room model stream, corrupt data, action timing and two-person framing");
    }
    private static void movements(){
        RoomPlan plan=new RoomPlan();
        String original=plan.encode();
        Place[] items=plan.snapshot();
        RoomMotion body=new RoomMotion();
        Place home=items[FIGURE],me=items[SELF];
        boolean moved=false,sat=false;
        for(String command:new String[]{"approach","wave","sit","wave","stand","home"}){
            check(body.begin(command,items,0),"unreachable "+command);
            for(long time=0;body.active();time+=20){
                check(time<20000,"action timed out");
                body.update(time);
                check(body.seat>=0&&body.seat<=1,"seat range");
                Place p=body.current(home);
                if(body.stride>=0){
                    moved=true;
                    for(int i=0;i<COUNT;i++)if(i!=FIGURE&&items[i]!=null){
                        Place q=items[i];
                        check(Math.abs(q.x-p.x)>q.width(i)*.5f||Math.abs(q.z-p.z)>q.depth(i)*.5f,"crossed furniture");
                    }
                }
                if(body.wave>=0&&body.seat==1)sat=true;
            }
            if(command.equals("approach"))check(Math.hypot(body.current(home).x-me.x,body.current(home).z-me.z)<1.05,"near");
            if(command.equals("sit"))near(body.seat,1);
            if(command.equals("stand"))near(body.seat,0);
        }
        check(sat&&moved,"missing gesture");
        near(body.current(home).x,home.x);near(body.current(home).z,home.z);
        check(original.equals(plan.encode()),"action changed saved layout");
        body.reset();
        items[CHAIR]=new Place(0,1.9f,0);
        check(!body.begin("sit",items,0)&&!body.active(),"chair facing a wall");
        check(!body.begin("unknown",items,0),"unknown action");
        System.out.println("PASS approach, waving, sitting, standing, return and blocked paths");
    }
    private static void duo()throws Exception{
        for(int n:new int[]{0,4,10}){
            RoomPlan p=new RoomPlan();
            p.resize(new Size(n,n));
            String saved=p.encode();
            RoomMotion body=new RoomMotion();
            Place self=p.get(SELF),peer=p.get(FIGURE);
            for(String name:new String[]{"sit","face","greet","together","hug","home"}){
                check(body.begin(name,p.snapshot(),p.size(),0),"begin "+name);
                boolean held=false,greeting=false;
                int time=0;
                while(body.active()&&time<=45000){
                    body.update(time);time+=25;
                    Place a=body.current(peer),b=body.partner(self);
                    check(Float.isFinite(a.x)&&Math.abs(a.x)<p.size().x&&Math.abs(a.z)<p.size().z,"body out of bounds");
                    check(body.hug>=0&&body.hug<=1,"pose range");
                    if(body.hug>.999f){
                        near((float)Math.hypot(a.x-b.x,a.z-b.z),.38f);
                        near((float)Math.cos(Math.toRadians(a.angle(FIGURE)-b.angle(SELF))),-1);held=true;
                    }
                    if(body.bow>=0&&body.wave>=0)greeting=true;
                }
                check(!body.active()&&body.action.equals("idle"),"not stopped "+name);
                if(name.equals("hug"))check(held,"no embrace hold");
                if(name.equals("greet"))check(greeting,"no coordinated greeting");
                if(name.equals("together")){near(body.partner(self).angle(SELF),35);near(body.current(peer).angle(FIGURE),35);}
                if(name.equals("home")){near(body.partner(self).angle(SELF),self.angle(SELF));near(body.current(peer).x,peer.x);}
                String pose=body.stable(p.snapshot());
                RoomMotion copy=new RoomMotion();
                check(copy.restore(p.snapshot(),p.size(),pose),"reopen "+name);
                near(copy.current(peer).x,body.current(peer).x);near(copy.seat,body.seat);
                check(saved.equals(p.encode()),"motion moved saved items");
            }
            check(!body.restore(p.snapshot(),p.size(),"NaN,0,0,0,0"),"bad local pose");
            check(!body.restore(p.snapshot(),p.size(),"1,-1,0,0,1"),"floating seat");
        }
        RoomPlan p=new RoomPlan();RoomMotion m=new RoomMotion();
        org.json.JSONObject scene=RoomFeed.scene(p,m,true,false,true);
        check(scene.getJSONArray("items").length()==9&&scene.getBoolean("night"),"missing room");
        check(RoomFeed.scene(p,m,false,true,true).length()==1&&RoomFeed.scene(p,m,false,false,false).length()==1,"private draft");
        RoomFeed feed=new RoomFeed(java.util.Collections.emptySet(),"");
        String id=java.util.UUID.randomUUID().toString();
        org.json.JSONArray events=new org.json.JSONArray().put(new org.json.JSONObject().put("id",id).put("remaining",800));
        check(feed.select(events,800)==null&&feed.select(events,60)!=null&&feed.select(events,30)==null,"expiry or replay");
        org.json.JSONObject flight=feed.request(scene);
        check(new RoomFeed(java.util.Collections.emptySet(),feed.save()).request(scene).getJSONArray("receipts").getJSONObject(0).getString("result").equals("interrupted"),"crash mid motion");
        feed.record(id,"offered");feed.accepted(flight);
        check(feed.request(scene).getJSONArray("receipts").getJSONObject(0).getString("result").equals("offered"),"offer ack");
        check(new RoomFeed(java.util.Collections.emptySet(),feed.save()).request(scene).getJSONArray("receipts").getJSONObject(0).getString("result").equals("interrupted"),"crash mid invitation");
        feed.record(id,"playing");feed.record(id,"finished");feed.accepted(flight);
        org.json.JSONObject done=feed.request(scene);
        check(done.getJSONArray("receipts").getJSONObject(0).getString("result").equals("finished"),"late ack ate latest state");
        feed.accepted(done);
        check(feed.request(scene).getJSONArray("receipts").length()==0,"receipt not removed");
        check(new RoomFeed(java.util.Collections.emptySet(),feed.save()).select(events,0)==null,"replayed after restart");
        System.out.println("PASS paired trajectories, aligned embrace, greeting, posture restore, privacy and motion receipts");
    }
    private static void furniture()throws Exception{
        check(SPEC.length==COUNT&&NAMES.length==COUNT,"catalog");
        RoomPlan room=new RoomPlan();String original=room.encode();
        check(original.startsWith("2,"),"keep the original layout when all extras are stored");
        for(int id=BASE_COUNT;id<COUNT;id++){
            check(room.get(id)==null,"new item should be stored");
            room.resize(new Size(4,4));
            Place suggested=room.suggest(id);
            check(suggested!=null&&room.place(id,suggested)==-1,"add "+NAMES[id]);
            checkScene(room);
            String withItem=room.encode();
            check(withItem.startsWith("3,"),"new furniture format");
            check(!room.load(withItem+","+id+",0,0,0")&&room.encode().equals(withItem),"duplicate item");
            check(!room.load(withItem+",2,0,0,0")&&!room.load(withItem+",99,0,0,0"),"foreign id");
            check(!room.load(withItem.substring(0,withItem.length()-1)+"5"),"bad orientation");
            check(room.place(id,room.get(TABLE))>=0&&room.encode().equals(withItem),"collision "+NAMES[id]);
            room.store(id);check(room.get(id)==null,"store "+NAMES[id]);
            room.undo();check(room.encode().equals(withItem),"undo store");
            room.undo();room.undo();check(original.equals(room.encode()),"undo auto place");
        }
        room.furnish();checkScene(room);
        String filled=room.encode();
        check(room.load(filled)&&room.encode().equals(filled),"all furniture persisted");
        RoomMotion m=new RoomMotion();
        org.json.JSONObject scene=RoomFeed.scene(room,m,true,false,true);
        check(scene.getJSONArray("items").length()==9&&scene.getJSONArray("furniture").length()==8,"scene slots");
        check(RoomFeed.scene(room,m,true,true,true).length()==1&&RoomFeed.scene(room,m,true,false,false).length()==1,"private furniture");
        for(int i=BASE_COUNT;i<CUSTOM;i++){
            Place p=room.get(i);
            org.json.JSONArray row=scene.getJSONArray("furniture").getJSONArray(i-BASE_COUNT);
            check(row.length()==4&&row.getInt(0)==i-BASE_COUNT&&row.getInt(1)==Math.round(p.x*100)&&row.getInt(3)==p.turn*90,"wire mapping");
            Camera c=new Camera(room.size(),864,1100,46,72,1,0,0);
            check(c.pick(room.snapshot(),c.px(p.x,p.z),c.py(p.x,SPEC[i][2]*.55f,p.z))==i,"picking "+NAMES[i]);
        }
        check(room.resize(Size.BASE)>=0&&room.encode().equals(filled),"prevent clipping");
        long t=0;
        for(String action:new String[]{"approach","hug","home","sit","stand","home"}){
            check(m.begin(action,room.snapshot(),room.size(),t),"furnished path "+action);
            m.update(t+=30000);
        }
        check(filled.equals(room.encode()),"moves must not rearrange items");
        room.reset();room.undo();check(filled.equals(room.encode()),"undo reset");
        RoomPlan undo=new RoomPlan();undo.furnish();undo.undo();check(undo.encode().equals(original),"undo whole preset");
        Random random=new Random(275);
        int moved=0;
        for(int k=0;k<1600;k++){
            int id=BASE_COUNT+random.nextInt(COUNT-BASE_COUNT);
            String before=room.encode();
            if(k%11==0)room.store(id);
            else if(room.place(id,snap(random.nextFloat()*9-4.5f,random.nextFloat()*8-4,random.nextInt(4)))==-1)moved++;
            else check(before.equals(room.encode()),"refused placement mutated state");
            checkScene(room);
            RoomPlan reopened=new RoomPlan();
            check(reopened.load(room.encode())&&reopened.encode().equals(room.encode()),"corrupt furniture layout");
        }
        check(moved>100,"too few edits with new catalog");
        System.out.println("PASS 8 new furniture slots, storage, undo, collision, picking, pose paths and scene privacy");
    }
    private static void chatBounds(){
        for(int width:new int[]{240,276,320,360,393,400,432,520,640,780}){
            for(int height:new int[]{135,198,250,340,420,510,600,850}){
                int lane=RoomTimeline.laneWidth(width);
                check(lane<=width-20&&lane>=186,"room chat overflow");
                for(boolean keyboard:new boolean[]{false,true}){
                    int limit=RoomTimeline.laneHeight(height,keyboard);
                    int bar=RoomTimeline.barWidth(width,keyboard);
                    check(bar+24<=width&&bar>=200,"room editor overflow");
                    check(limit>0&&limit<=height,"message pane height");
                    if(height>=390&&!keyboard)check(limit+38<=height*.51,"chat occludes center");
                }
            }
        }
        System.out.println("PASS room chat bounds, 10 widths, 8 heights, keyboard shown and hidden");
    }
    private static void life()throws Exception{
        near(Camera.pairView(330,0),6);near(Camera.pairView(-30,0),6);near(Camera.pairView(30,8),38);
        for(boolean big:new boolean[]{false,true}){
            RoomPlan p=new RoomPlan();
            if(big)p.furnish();
            Place[] items=p.snapshot();
            String original=p.encode();
            RoomMotion m=new RoomMotion();
            check(!m.walkTo(items,p.size(),100,1,0)&&!m.walkTo(items,p.size(),0,-.9f,0),"no walking into furniture");
            check(m.walkTo(items,p.size(),0,.8f,0),"walk on floor");
            check(!m.begin("hug",items,p.size(),10),"overlap");
            m.update(100000);
            RoomMotion copy=new RoomMotion();
            check(copy.restore(items,p.size(),m.stable(items)),"restore walk");
            near(copy.partner(items[SELF]).z,.8f);
            check(m.restore(items,p.size(),".9,1.3,28,42,0"),"legacy");
            for(String name:RoomMotion.DUOS){
                m.reset();check(m.begin(name,items,p.size(),0),"pair "+name+" big="+big);
                boolean contact=false,linked=false;
                for(int t=0;m.active()&&t<70000;t+=20){
                    m.update(t);
                    Place a=m.current(items[FIGURE]),b=m.partner(items[SELF]);
                    if(name.equals("hand")&&m.clip==RoomMotion.LINK&&m.myStride>=0){
                        linked=true;check(m.stride>=0,"one-sided walk");
                        near((float)Math.hypot(b.x-a.x,b.z-a.z),.736f);near(m.stride,m.myStride);
                    }
                    if(m.amount>.99f||m.hug>.99f)contact=true;
                }
                if(name.equals("hand"))check(linked,"no synchronized walking phase");
                check(!m.active()&&contact&&copy.restore(items,p.size(),m.stable(items)),"end "+name);
            }
            for(int id=0;id<COUNT;id++)if(items[id]!=null&&RoomMotion.USE[id]!=null){
                for(boolean self:new boolean[]{true,false}){
                    m.reset();check(m.use(id,self,items,p.size(),0),"use "+id+" mine="+self+" big="+big);
                    m.update(70000);check(!m.active()&&copy.restore(items,p.size(),m.stable(items)),"restore "+id);
                    if(m.seat>0){check(copy.begin("stand",items,p.size(),0),"rise "+id);copy.update(70000);near(copy.seat,0);}
                }
            }
            check(p.encode().equals(original),"life changed furniture");
        }
        System.out.println("PASS walking, furniture, paired motions, restoration and original layout");
    }
    private static void daily()throws Exception{
        RoomPlan p=new RoomPlan();
        RoomDay d=new RoomDay(new Random(7));
        long t=1800000000000L;
        d.resume(t);
        check(!d.arrange(new String[]{"feed"},1,t,p.snapshot()),"missing tank");
        check(!d.arrange(new String[]{"bogus"},1,t,p.snapshot()),"unknown step");
        check(d.due(t,p.snapshot())==null&&d.due(t+15000,p.snapshot())!=null&&!d.planned,"automatic idle");
        d.reset(t);d.mode=1;
        check(d.due(t+120000,p.snapshot())==null,"agent only");
        p.furnish();Place[] furniture=p.snapshot();
        check(d.arrange(new String[]{"water","feed","quiet"},1,t,furniture),"schedule");
        check("water".equals(d.due(t,furniture))&&d.needsEffect()&&d.duration(t)==60000,"first step");
        d.appliedEffect();
        check(d.water(t)&&!d.water(t+1000)&&d.flowers==1,"one bloom");
        d.sky=3;d.sun=2;d.clock(t);
        check(d.night()&&d.weather==2,"manual weather");
        d.pause(t,5000);
        check(d.due(t+4000,furniture)==null&&"water".equals(d.due(t+5000,furniture))&&!d.needsEffect(),"resume interrupted slot");
        String saved=d.save();
        RoomDay returned=new RoomDay();
        check(returned.load(saved,t+6000)&&"water".equals(returned.due(t+6000,furniture))&&!returned.needsEffect(),"no replay");
        check(returned.load(saved,t+65000)&&"feed".equals(returned.due(t+65000,furniture))&&returned.needsEffect(),"skip to current");
        check(returned.remaining(t+65000)==2&&returned.duration(t+65000)==55000&&returned.expired(t+120000),"wall time");
        check(returned.feed(t+65000)&&!returned.feed(t+65001)&&returned.feed(t+125000),"feeding cooldown");
        RoomMotion m=new RoomMotion();
        check(RoomFeed.scene(p,m,false,false,true,returned,t+125001).getJSONArray("day").getInt(3)==12,"wire day");
        check(!RoomFeed.scene(p,m,false,true,true,d,t).has("day")&&!RoomFeed.scene(p,m,false,false,false,d,t).has("day"),"private scene");
        check(returned.load(saved,t+180000)&&!returned.hasPlan()&&returned.due(t+180000,furniture)==null,"skip expired");
        check(!returned.load(saved+"|0",t),"bad data");
        returned.mode=2;
        check(!returned.arrange(new String[]{"tea"},2,t,furniture),"paused");
        for(String action:RoomDay.KEYS){
            m.reset();
            check(m.linger(action,furniture,p.size(),0,60000,true),"restore activity "+action);
            m.update(34000);
            check("quiet".equals(action)||m.seat==1||m.active()&&m.amount>.99f,"hold "+action);
            m.endIdle(35000);
            check(!m.active(),"release "+action);
        }
        check(d.cat.call(furniture,p.size(),0,SELF),"cat path");
        boolean visited=false;
        for(int i=0;i<=55000;i+=50){
            d.cat.tick(furniture,p.size(),i,false);
            if(d.cat.away()&&d.cat.walk<0)visited=true;
        }
        check(visited&&!d.cat.away(),"visit and return");
        RoomScene mesh=new RoomScene(p.size()).dynamic();
        int[] count={0};
        d.petUntil=t+6000;d.feed(t);d.recordUntil=t+600000;
        new RoomDay.Details(d,1.5f,t+1500,false).render((id,x,y,z,yaw,roll)->{
            check(Float.isFinite(x+y+z+yaw+roll)&&mesh.mesh(id).length>0,"geometry "+id);
            count[0]++;
        },furniture,p.size());
        check(count[0]>60,"missing furniture details");
        for(int i=1;i<=8;i++)d.water(t+21600000L*i);
        check(d.flowers==5,"bloom cap");
        System.out.println("PASS daily schedule, departure, chores, privacy, idle interruption, kitten and weather");
    }
    private static void rooms()throws Exception{
        java.util.Set<String> keys=new java.util.HashSet<>(),presets=new java.util.HashSet<>();
        for(int zone=0;zone<4;zone++){
            RoomPlan plan=new RoomPlan();RoomSpaces.load(plan,zone,null);
            checkScene(plan);check(!plan.canUndo(),"new room undo");
            String layout=plan.encode();check(presets.add(layout),"unique room");
            check(keys.add(RoomSpaces.key(zone,"layout")),"isolated key");
            RoomPlan replay=new RoomPlan();RoomSpaces.load(replay,zone,layout);
            check(layout.equals(replay.encode()),"restore space");
            for(int dim:new int[]{0,10}){
                float[] shell=new RoomScene(new Size(dim,dim)).zone(zone).dynamic().mesh(RoomScene.SHELL);
                for(float v:shell)check(Float.isFinite(v),"room shell");
            }
            RoomMotion m=new RoomMotion();
            check(m.linger("nap",plan.snapshot(),plan.size(),0,60000,true),"bed route "+zone);
            org.json.JSONObject pose=RoomFeed.space(RoomFeed.scene(plan,m,false,false,true),zone,0,new int[3]);
            check("resting".equals(pose.getString("pose"))&&"standing".equals(pose.getString("otherPose")),"correct sleeping actor");
            check(!RoomFeed.space(RoomFeed.scene(plan,m,false,true,true),zone,1,new int[3]).has("space"),"no draft");
            plan.reset();String cleared=plan.encode();plan.restoreSpace(zone);plan.undo();
            check(cleared.equals(plan.encode()),"undo reset space");
        }
        check(RoomSpaces.key(0,"layout").equals("layout"),"original key");
        RoomPlan a=new RoomPlan(),b=new RoomPlan();b.furnish();
        int[] diff=RoomSpaces.delta(a,b);
        check(Integer.bitCount(diff[0])==8&&diff[1]==0&&diff[2]!=0,"room additions");
        check(RoomSpaces.delta(b,a)[1]==diff[0],"room removals");
        check(RoomFeed.space(RoomFeed.scene(b,new RoomMotion(),true,false,true),3,1,diff)
            .getJSONArray("space").getJSONArray(2).length()==8,"catalog delta");
        RoomRig.Springs spring=new RoomRig.Springs();
        spring.step(1,359,0,true);spring.step(41,2,.25f,true);
        check(Math.abs(spring.angle[0])>0,"sway");
        for(int i=2;i<160;i++)spring.step(40*i,2,-1,true);
        near(spring.angle[0],0);
        spring.step(10000,20,0,false);near(spring.angle[2],0);
        System.out.println("PASS four room layouts, room edits, rest, privacy, springs");
    }
    private static byte[] glb(boolean vrm,boolean bad){
        String body="{asset:{version:'2.0'},buffers:[{byteLength:36}],bufferViews:[{buffer:0,byteLength:"+(bad?40:36)+"}],"+
            "accessors:[{bufferView:0,count:3,type:'VEC3',componentType:5126}],scenes:[{nodes:[0]}],nodes:[{mesh:0}],"+
            "meshes:[{primitives:[{attributes:{POSITION:0}}]}]"+(vrm?",extensions:{VRMC_vrm:{humanoid:{humanBones:{}}}}":"")+"}";
        byte[] json=new org.json.JSONObject(body).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int n=(json.length+3)/4*4;
        ByteBuffer data=ByteBuffer.allocate(28+n+36).order(ByteOrder.LITTLE_ENDIAN);
        data.putInt(0x46546c67).putInt(2).putInt(data.capacity()).putInt(n).putInt(0x4e4f534a).put(json);
        while(data.position()<20+n)data.put((byte)32);
        data.putInt(36).putInt(0x004e4942);
        for(float v:new float[]{0,0,0,.25f,1,0,-.25f,2,0})data.putFloat(v);
        return data.array();
    }
    private static void costumes()throws Exception{
        for(boolean vrm:new boolean[]{false,true}){
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            RoomGlb.convert(glb(vrm,false),vrm,out,bytes->bytes);
            RoomStyle style=new RoomStyle(vrm,true);
            RoomActor model=RoomActor.read(new ByteArrayInputStream(out.toByteArray()),new RoomActor.Sink(){
                public void texture(int id,byte[] bytes){throw new AssertionError();}
                public void mesh(RoomActor actor,int tex,int n,ByteBuffer geom,ByteBuffer faces){
                    style.fit(actor,tex,n,geom);check(n==3&&actor.frames()==RoomRig.FRAMES,"model cache");
                }
            });
            for(int i=1;i<RoomStyle.LOOKS.length;i++)style.dress(model,i,new RoomActor.Sink(){
                public void texture(int id,byte[] bytes){}
                public void mesh(RoomActor actor,int tex,int n,ByteBuffer geom,ByteBuffer faces){
                    check(n>10&&n<65536&&faces.remaining()==2*n&&geom.remaining()==n*(20+actor.frames()*6),"wearable");
                }
            });
            for(byte[] broken:new byte[][]{glb(vrm,true),new byte[100]}){
                try{RoomGlb.convert(broken,vrm,out,bytes->bytes);throw new AssertionError("accepted invalid file");}
                catch(IOException ok){}
            }
        }
        System.out.println("PASS GLB / VRM cache, 3 wearable sets and malformed model rejection");
    }
    static void extended()throws Exception{
        RoomRig a=new RoomRig(1.84f),b=new RoomRig(1.76f);a.build(false);b.build(true);
        for(int k=0;k<=12;k++){
            int f=RoomRig.EXTRA+(k==0?0:k+8);
            float[] left=RoomRig.point(a.pose[f][RoomRig.HAND],a.joint[RoomRig.HAND]);
            float[] right=RoomRig.point(b.pose[f][RoomRig.HAND+6],b.joint[RoomRig.HAND+6]);
            check(Math.abs(left[0]-.736f-right[0])<.006f&&Math.abs(left[1]-right[1])<.006f&&Math.abs(left[2]-right[2])<.006f,"linked wrists");
        }
        RoomRig.Springs s=new RoomRig.Springs();
        s.step(5,0,-1,true,0,0,0,0);s.step(55,0,-1,true,0,.06f,0,0);
        check(s.lag[0]<0&&Math.abs(s.lag[0])<=.32f,"hair lag");
        s.step(75,0,-1,false);near(s.lag[0],0);
        RoomDay day=new RoomDay();
        java.util.Calendar c=java.util.Calendar.getInstance();c.set(java.util.Calendar.DAY_OF_MONTH,15);
        RoomPlan plan=new RoomPlan();
        for(int month=0;month<12;month++){
            c.set(java.util.Calendar.MONTH,month);day.clock(c.getTimeInMillis());
            check(day.season==(month+10)%12/3,"automatic seasons");
        }
        for(int season=0;season<4;season++)for(int sky=1;sky<=4;sky++){
            day.seasonMode=season+1;day.sky=sky;day.clock(1234567);
            check(day.season==season&&day.weather==sky-1,"manual climate");
            for(int zone=0;zone<4;zone++){
                RoomDay.Details scenery=new RoomDay.Details(day,4,1234567,false,zone);
                scenery.render((id,x,y,z,r,roll)->check(id>=0&&id<RoomScene.PARTS&&Float.isFinite(x+y+z+r+roll),"climate geometry"),plan.snapshot(),plan.size());
            }
        }
        for(int slot=0;slot<4;slot++){
            ByteArrayOutputStream cache=new ByteArrayOutputStream();
            RoomGlb.furniture(glb(false,false),slot,cache,png->png);
            final int id=CUSTOM+slot;
            RoomActor.read(new ByteArrayInputStream(cache.toByteArray()),new RoomActor.Sink(){
                public void texture(int index,byte[] data){throw new AssertionError();}
                public void mesh(RoomActor actor,int t,int n,ByteBuffer bytes,ByteBuffer faces){
                    check(actor.frames()==1&&bytes.remaining()==n*26,"static cache");
                    for(int i=0;i<n;i++){
                        int off=20*n+6*i;
                        float x=bytes.getShort(off)/8192f,y=bytes.getShort(off+2)/8192f,z=bytes.getShort(off+4)/8192f;
                        check(Math.abs(x)<=SPEC[id][0]*.5f+.001f&&Math.abs(z)<=SPEC[id][1]*.5f+.001f&&y>=0&&y<=SPEC[id][2],"furniture bounds");
                    }
                }
            },true);
            check(plan.place(id,plan.suggest(id))==-1,"prop place");
            check(RoomFeed.scene(plan,new RoomMotion(),false,false,true).getJSONArray("props").length()==1,"prop sync");
            check(RoomFeed.scene(plan,new RoomMotion(),false,false,false).length()==1,"prop privacy");
            RoomPlan copy=new RoomPlan();check(copy.load(plan.encode())&&copy.get(id)!=null,"prop layout reload");
            plan.undo();
        }
        int[] colors={0xff153050,-1,-1,-1,0xff121212,0xff353535},bubble={-1,-1,0xff224466,0xff091233,14};
        ByteArrayOutputStream zip=new ByteArrayOutputStream();
        RoomPack.save(zip,"Test","Studio","test",colors,bubble,1,glb(false,false));
        RoomPack pack=RoomPack.parse(new ByteArrayInputStream(zip.toByteArray()));
        check(pack.slot==1&&java.util.Arrays.equals(pack.bubble,bubble)&&java.util.Arrays.equals(pack.palette,colors),"pack roundtrip");
        for(String name:new String[]{"../pack.json","extra.js","pack.json"}){
            zip.reset();
            try(java.util.zip.ZipOutputStream out=new java.util.zip.ZipOutputStream(zip)){
                out.putNextEntry(new java.util.zip.ZipEntry(name));out.write(new byte[8300]);
            }
            try{RoomPack.parse(new ByteArrayInputStream(zip.toByteArray()));throw new AssertionError("invalid resource");}catch(IOException expected){}
        }
        System.out.println("PASS 13 wrist contacts, secondary motion, four seasons, custom furniture, resource packs");
    }
    private static void bundledModel()throws Exception{
        int[] count=new int[3];
        try(InputStream file=new FileInputStream("assets/"+RoomActor.PEER_MODEL)){
            RoomActor model=RoomActor.read(file,new RoomActor.Sink(){
                public void texture(int id,byte[] png)throws IOException{
                    check(javax.imageio.ImageIO.read(new ByteArrayInputStream(png))!=null,"texture");
                    count[0]++;
                }
                public void mesh(RoomActor actor,int tex,int n,ByteBuffer geom,ByteBuffer faces){
                    count[1]+=n;count[2]+=faces.remaining()/6;
                    check(tex<=count[0]&&geom.remaining()==n*(RoomActor.STRIDE+6*actor.frames()),"pose geometry");
                }
            });
            check(count[0]>0&&count[1]>0&&count[2]>0&&model.walk>0&&model.sit>0&&model.hug>0,"bundled model");
            check(model.gesture(0,.5f,.1f)!=null,"animated poses");
            System.out.println("PASS peer model · textures "+count[0]+" · triangles "+count[2]+" · frames "+model.frames());
        }
    }
    public static void main(String[] args)throws Exception{bundledModel();extended();costumes();rooms();daily();life();furniture();chatBounds();duo();plan();expansion();panels();camera();meshes();poses();movements();}
}
