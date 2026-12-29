package home.channel;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.pm.ActivityInfo;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.os.SystemClock;
import java.io.*;
import java.util.Arrays;
import android.view.*;
import android.widget.*;
import static home.channel.RoomPlan.*;
import static home.channel.RoomPanel.*;

/** A screen inside ChatLab so the live conversation keeps its only receiver and outbox. */
final class RoomPage {
    private final ChatLab host;
    final RoomChat chat;
    private boolean closed,keyboard,wide;
    private final int outsideOrientation;
    private static final String[] ORIENTATION_NAMES={"跟随系统","随手机转动","横屏","竖屏"};
    private boolean landscape(){
        return host.getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;
    }
    void applyOrientation(){
        if(closed)return;
        int mode=prefs.getInt("roomOrientation",0);
        int requested=mode==1?ActivityInfo.SCREEN_ORIENTATION_SENSOR:
            mode==2?ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE:
            mode==3?ActivityInfo.SCREEN_ORIENTATION_PORTRAIT:outsideOrientation;
        if(host.getRequestedOrientation()!=requested)host.setRequestedOrientation(requested);
    }
    void restoreOrientation(){
        if(host.getRequestedOrientation()!=outsideOrientation)host.setRequestedOrientation(outsideOrientation);
    }
    private void setRoomOrientation(int mode){
        prefs.edit().putInt("roomOrientation",mode).apply();
        applyOrientation();
        if(host.isInMultiWindowMode())toast("已记住方向，分屏时由系统决定窗口大小");
    }
    private String screenChoice(int mode){
        return (prefs.getInt("roomOrientation",0)==mode?"✓  ":"")+ORIENTATION_NAMES[mode];
    }
    private void orientationMenu(){
        menu("屏幕方向","只在小屋生效。横屏时可向左或向右握持手机，离开后恢复原方向。");
        row(screenChoice(0),()->setRoomOrientation(0),screenChoice(1),()->setRoomOrientation(1));
        row(screenChoice(2),()->setRoomOrientation(2),screenChoice(3),()->setRoomOrientation(3));
    }
    void configurationChanged(){
        if(closed)return;
        clearDrag();
        root.requestLayout();
        paint();
        if(sheet!=null&&sheet.isShowing())root.post(()->{
            if(!closed&&sheet!=null&&sheet.isShowing())
                sheet.getWindow().setLayout(Math.min(dp(488),Math.max(dp(230),root.getWidth()-dp(20))),-2);
        });
    }
    View view(){return root;}
    private boolean isDestroyed(){return closed||host.isDestroyed();}
    private void finish(){host.closeRoom();}
    private void trayVisibility(){tray.setVisibility(hidden||keyboard?View.GONE:View.VISIBLE);}
    private void keyboard(boolean up){
        if(closed||keyboard==up)return;
        keyboard=up;trayVisibility();chat.keyboard(up);
    }
    private RoomDay day=new RoomDay();
    private String dayKey,sideEffect;
    private long dailyUntil,firstEligible;
    private boolean restoring;
    private String clockTitle(){return RoomDay.SEASONS[day.season]+"·"+day.skyLabel()+"  ›";}
    private String activity(){
        if(!day.current.isEmpty())return day.status();
        if(day.hasPlan())return "她的安排 · 还剩 "+day.remaining(System.currentTimeMillis())+" 分钟";
        return day.mode==0?"点空地走动 · 点人物互动 · 点家具使用":day.status()+"  ·  轻点时段查看设置";
    }
    private void saveDay(){
        prefs.edit().putString(dayKey,day.save()).putInt("season",day.seasonMode).putInt("weather",day.sky).putInt("lightMode",day.sun)
            .putInt("dayMode",day.mode).putBoolean("furnitureMotion",day.animate).apply();
        if(dock!=null&&!editing){dock.update("_day",activity(),false);dock.update("daily",clockTitle(),false);}
    }
    private void refreshDay(){
        saveDay();sound();roomLink.changed();paint();
    }
    private void section(String label){
        space(sheetBody,0,14);sheetBody.addView(text(label,13,new RoomPanel(0,night).sub,true),-1,-2);
    }
    private void options(String[] labels,int selected,java.util.function.IntConsumer callback){
        options(labels,selected,callback,()->{refreshDay();dailyMenu();});
    }
    private void options(String[] labels,int selected,java.util.function.IntConsumer callback,Runnable reopen){
        LinearLayout row=line(true);space(sheetBody,0,6);sheetBody.addView(row,-1,-2);
        for(int i=0;i<labels.length;i++){
            final int id=i;
            if(i>0)space(row,5,0);
            TextView chip=choice(labels[i],i==selected,()->{closeSheet();callback.accept(id);reopen.run();});
            chip.setTextSize(13);chip.setSelected(i==selected);
            row.addView(chip,new LinearLayout.LayoutParams(0,-2,1));
        }
    }
    private void dailyMenu(){
        long now=System.currentTimeMillis();day.clock(now);
        menu("小屋日常",clockTitle().replace("  ›","")+"   /   "+day.status());
        row("合照与照片墙",this::cameraMenu,"布置与环境音",this::lifeSettings);
        if(day.hasPlan()){
            section("她的安排 · 还剩 "+day.remaining(now)+" 分钟");
            sheetBody.addView(text(day.itinerary(),15,new RoomPanel(0,night).ink,true),-1,-2);
            row("结束这次安排",()->{interruptDay(45000);day.reset(System.currentTimeMillis());refreshDay();},null,null);
        }
        section("日常活动");
        options(RoomDay.MODES,day.mode,id->{
            if(day.mode==id)return;
            interruptDay(2500);
            day.mode=id;
            if(id==2)clearPlans();else day.resume(System.currentTimeMillis());
        });
        TextView note=text(day.mode==0?"空闲时播放本机日常动画。她在会话里安排的活动优先，不自动发消息。":
            day.mode==1?"只执行她自己安排的活动。需要开启场景感知，小屋不额外唤醒会话。":"会清除当前安排。仍可以聊天和手动互动。",
            12,new RoomPanel(0,night).sub,false);
        note.setPadding(0,dp(8),0,0);sheetBody.addView(note,-1,-2);
        section("光线");
        options(new String[]{"随时间","白天","夜晚"},day.sun,id->{day.sun=id;setLight(day.night());});
        section("四季   ·   自动跟随本机月份");
        options(new String[]{"自动","春","夏","秋","冬"},day.seasonMode,id->{day.seasonMode=id;day.clock(System.currentTimeMillis());});
        section("窗外 · 模拟天气");
        options(new String[]{"自动","晴天","细雨","飘雪","薄雾"},day.sky,id->{day.sky=id;day.clock(System.currentTimeMillis());});
        section("家具与猫咪");
        options(new String[]{"动起来","静态"},day.animate?0:1,id->{day.animate=id==0;if(!day.animate)day.cat.reset();});
        String plant="花开 "+day.flowers+" / 5";
        String pet=plan.get(CAT)==null?"可在布置中放入猫窝":day.cat.away()?"猫咪在外面玩":"猫咪在窝里";
        section(plant+"   ·   "+pet);
        row("给花浇水",()->chore("water",false),plan.get(CAT)==null?"去布置":"叫猫过来",()->{
            if(plan.get(CAT)==null)navigate(DECOR);else chore("play_cat",false);
        });
    }
    private void interruptDay(long gap){
        if(!day.current.isEmpty()){
            motion.endIdle(SystemClock.uptimeMillis());sideEffect=null;
            if(!editing)keepPose();
        }
        day.pause(System.currentTimeMillis(),gap);dailyUntil=0;
        saveDay();
    }
    private void order(org.json.JSONObject data){
        if(data!=null&&data.has("movement")){rearrange(data.optJSONObject("movement"));return;}
        org.json.JSONArray list=data==null?null:data.optJSONArray("steps");
        if(list==null||list.length()<1||list.length()>4||!share||day.mode==2||!ValueAnimator.areAnimatorsEnabled()){
            roomLink.finished("blocked");return;
        }
        String[] keys=new String[list.length()];
        for(int i=0;i<keys.length;i++)keys[i]=list.optString(i);
        long now=System.currentTimeMillis();
        int minutes=data.optInt("minutes");
        for(String k:keys)if(!RoomDay.usable(k,plan.snapshot())){roomLink.finished("blocked");return;}
        if(minutes<1||minutes>15){roomLink.finished("blocked");return;}
        interruptDay(0);
        if(!day.arrange(keys,minutes,now,plan.snapshot())){roomLink.finished("blocked");return;}
        saveDay();restoring=false;firstEligible=now;roomLink.finished("scheduled");
        toast(names[FIGURE]+"安排了小屋日常");dayTick();
    }
    private void dayTick(){
        if(!resumed||closed)return;
        surface.removeCallbacks(nextDay);
        long now=System.currentTimeMillis();
        String old=clockTitle();day.clock(now);
        sound();
        if(day.night()!=night)setLight(day.night());
        if(!old.equals(clockTitle()))saveDay();
        if(!day.current.isEmpty()&&(now>=dailyUntil||day.expired(now)||!ValueAnimator.areAnimatorsEnabled())){
            motion.endIdle(SystemClock.uptimeMillis());sideEffect=null;
            keepPose();day.complete(now);saveDay();roomLink.changed();
        }
        if(!editing&&offer==null&&!motion.active()&&!keyboard&&(sheet==null||!sheet.isShowing())
            &&loading.getVisibility()==View.GONE&&ValueAnimator.areAnimatorsEnabled()&&now>=firstEligible){
            String key=day.due(now,plan.snapshot());
            if(key!=null){
                long duration=day.duration(now);dailyUntil=now+duration;
                if(duration<2500){
                    day.complete(now);
                }else if(!motion.linger(key,plan.snapshot(),plan.size(),SystemClock.uptimeMillis(),duration,restoring&&day.planned)){
                    if(day.planned)toast("暂时够不到"+RoomDay.title(key)+"需要的家具，跳过这项");
                    day.complete(now);
                }else{
                    if(isChore(key)&&day.needsEffect())sideEffect=key;
                    if(!motion.active())keepPose();
                }
                restoring=false;saveDay();roomLink.changed();
            }
        }
        if(!editing&&tab==VIEW)dock.update("_day",activity(),false);
        if(!scheduled)draw();
        surface.postDelayed(nextDay,1000);
    }
    private final Runnable nextDay=this::dayTick;
    private static boolean isChore(String key){
        return "water".equals(key)||"feed".equals(key)||"play_cat".equals(key)||"vinyl".equals(key);
    }
    private boolean chore(String key,boolean agent){
        long now=System.currentTimeMillis();
        if(!RoomDay.usable(key,plan.snapshot()))return false;
        boolean ok=true;
        if("water".equals(key)){
            ok=day.water(now);
            if(!agent)toast(ok?"浇好啦，花开了 "+day.flowers+" 朵":"土还是湿的，距上次浇水满六小时再来吧");
        }else if("feed".equals(key)){
            ok=day.feed(now);if(!agent)toast(ok?"小鱼来吃饭了":"小鱼刚吃过，稍等一会儿吧");
        }else if("vinyl".equals(key)){
            day.recordUntil=!agent&&day.recordUntil>now?0:now+600000;
            if(!agent)toast(day.recordUntil==0?"已停转":"唱片开始转动 · 无声");
        }else if("play_cat".equals(key)){
            if(!day.animate||!ValueAnimator.areAnimatorsEnabled()){if(!agent)toast("请先开启家具动画");return false;}
            Place[] here=viewScene();
            boolean beside=agent&&Math.hypot(here[FIGURE].x-here[CAT].x,here[FIGURE].z-here[CAT].z)<1.36;
            if(!beside&&!day.cat.away())ok=day.cat.call(here,plan.size(),SystemClock.uptimeMillis(),agent?FIGURE:SELF);
            day.petUntil=now+6000;
            if(!ok&&!agent)toast("猫咪在窝里蹭了蹭，试着留一条路");
        }
        saveDay();roomLink.changed();if(!agent)draw();
        return ok;
    }
    private void pet(){
        day.petUntil=System.currentTimeMillis()+4000;draw();
    }
    private final RoomPlan plan=new RoomPlan();
    private SharedPreferences prefs;
    private String saved;
    private int zone,revision;
    private String binding,layoutKey;
    private int[] edits=new int[3];
    private void zones(){
        if(editing){toast("请先保存布置");return;}
        menu("去哪里？","每间房都能独立布置和扩建，切换时保留聊天和草稿。");
        for(int i=0;i<RoomSpaces.NAMES.length;i++){
            final int target=i;
            RoomPlan r=new RoomPlan();RoomSpaces.load(r,i,prefs.getString(RoomSpaces.key(i,"layout"),null));
            section(RoomSpaces.BLURBS[i]+"   ·   "+r.size().area());
            row(RoomSpaces.NAMES[i]+(i==zone?"   ·   当前":"   ›"),()->moveTo(target),null,null);
        }
    }
    private void readSpace(int target){
        zone=RoomSpaces.valid(target);
        layoutKey=RoomSpaces.key(zone,"layout");
        poseKey=RoomSpaces.key(zone,"pose."+binding);
        dayKey=RoomSpaces.key(zone,"daily.1."+binding);
        RoomSpaces.load(plan,zone,prefs.getString(layoutKey,null));saved=plan.encode();
        revision=prefs.getInt(layoutKey+".revision",0);
        for(int j=0;j<3;j++)edits[j]=prefs.getInt(layoutKey+".changes"+j,0);
        for(int i=0;i<COUNT;i++)if(i!=FIGURE&&i!=SELF)names[i]=RoomSpaces.item(zone,i);
        day=new RoomDay();
        long now=System.currentTimeMillis();
        if(!day.load(prefs.getString(dayKey,""),now)){
            day.clock(now);
            if(prefs.contains("night"))day.sun=prefs.getBoolean("night",false)?2:1;
        }
        day.seasonMode=prefs.getInt("season",0);day.sky=prefs.getInt("weather",day.sky);day.clock(now);day.sun=prefs.getInt("lightMode",day.sun);
        day.animate=prefs.getBoolean("furnitureMotion",day.animate);
        day.mode=prefs.getInt("dayMode",day.mode);
        if(!share||day.mode==2)day.clear();
        day.resume(now);restoring=day.hasPlan();night=day.night();darkness=night?1:0;
    }
    private void moveTo(int target){
        if(target==zone||editing)return;
        dismissOffer("interrupted");invited=null;roomLink.finished("interrupted");
        saveDay();keepPose();sideEffect=null;followPair=false;curtsy=-1;blink=false;
        if(flight!=null)flight.cancel();if(lampFade!=null)lampFade.cancel();if(hop!=null)hop.cancel();
        animated=-1;dailyUntil=0;motion.reset();
        readSpace(target);restorePose();prefs.edit().putInt("zone",zone).apply();
        tab=VIEW;firstEligible=System.currentTimeMillis()+1800;
        fit();paint(true);roomLink.changed();
    }
    private void clearPlans(){
        day.clear();
        SharedPreferences.Editor tx=prefs.edit();
        for(int i=0;i<RoomSpaces.NAMES.length;i++)if(i!=zone){
            String key=RoomSpaces.key(i,"daily.1."+binding);
            RoomDay other=new RoomDay();
            if(other.load(prefs.getString(key,""),System.currentTimeMillis())){
                other.clear();tx.putString(key,other.save());
            }
        }
        tx.apply();
    }
    private void persistLayout(){
        String next=plan.encode();
        if(saved.equals(next))return;
        RoomPlan before=new RoomPlan();before.load(saved);
        edits=RoomSpaces.delta(before,plan);revision=revision==Integer.MAX_VALUE?1:revision+1;
        SharedPreferences.Editor tx=prefs.edit().putInt(layoutKey+".revision",revision);
        for(int j=0;j<3;j++)tx.putInt(layoutKey+".changes"+j,edits[j]);
        saved=next;tx.putString(layoutKey,saved).apply();
    }
    private boolean editing,night,blink,resumed,available,full,idle;
    private final String[] names=NAMES.clone();
    private long started,curtsy=-1;
    private final RoomMotion motion=new RoomMotion();
    private RoomLink roomLink;
    private String connection="本机预览";
    private boolean scheduled;
    private int selected=-1,obstruction=-1,animated=-1;
    private float darkness,lift;
    private Place candidate;
    private Camera camera=Camera.initial(1,1);
    private GLSurfaceView surface;
    private RoomGL renderer;
    private LinearLayout root;
    private ScrollView tray;
    private LinearLayout loading;
    private ValueAnimator lampFade,hop,flight;
    private int dp(int n){return Math.round(n*host.getResources().getDisplayMetrics().density);}
    private LinearLayout line(boolean horizontal){
        LinearLayout v=new LinearLayout(host);
        v.setOrientation(horizontal?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        v.setGravity(horizontal?Gravity.CENTER_VERTICAL:Gravity.START);
        return v;
    }
    private void space(LinearLayout row,int w,int h){row.addView(new View(host),dp(w),dp(h));}
    private void fill(View v,int color,int r){
        GradientDrawable shape=new GradientDrawable();shape.setColor(color);shape.setCornerRadius(dp(r));
        v.setBackground(shape);
    }
    private TextView text(String title,int size,int color,boolean bold){
        TextView t=new TextView(host);t.setText(title);t.setTextSize(size);t.setTextColor(color);
        t.setGravity(Gravity.CENTER_VERTICAL);t.setIncludeFontPadding(false);
        if(bold)t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    private int tab=VIEW,focus=0;
    private boolean hidden,share,followPair;
    private String poseKey;
    private void restorePose(){
        motion.reset();
        if(saved.equals(prefs.getString(poseKey+".layout",null)))
            motion.restore(plan.snapshot(),plan.size(),prefs.getString(poseKey,null));
    }
    private void keepPose(){
        String stable=motion.stable(plan.snapshot());
        if(stable!=null&&!editing)prefs.edit().putString(poseKey,stable).putString(poseKey+".layout",saved).apply();
    }
    private RoomControls header,dock;
    private TextView restore;
    private void paint(){paint(false);}
    private void paint(boolean animate){
        int background=night?RoomScene.NIGHT_BG:RoomScene.DAY_BG;
        RoomPanel colors=new RoomPanel(0,night);
        root.setBackgroundColor(background);
        host.getWindow().setStatusBarColor(background);host.getWindow().setNavigationBarColor(background);
        host.getWindow().getDecorView().setSystemUiVisibility(night?0:
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        header.show(night,p->{p.zone=zone;p.landscape=landscape();p.header(tab,plan.size(),connection,plan.canUndo());},false);
        fill(tray,colors.paper,26);
        tray.setClipToOutline(true);
        dock.show(night,p->{p.share=share;p.timeLabel=clockTitle();p.activityLabel=activity();p.body(tab,plan,selected,names,available,full,idle,focus);},animate);
        fill(restore,colors.paper,22);restore.setTextColor(colors.green);
        header.setVisibility(hidden?View.GONE:View.VISIBLE);
        trayVisibility();
        chat.display(night,hidden,editing);
        restore.setVisibility(hidden?View.VISIBLE:View.GONE);
        if(animate)tray.scrollTo(0,0);
        draw();
    }
    private Camera overview(){return Camera.initial(plan.size(),camera.w,camera.h);}
    private void fit(){
        if(flight!=null)flight.cancel();
        camera=overview();focus=0;
    }
    private void tap(String key){
        int i=key.charAt(key.length()-1)-'0';
        if(key.startsWith("tab")){navigate(i);return;}
        if(key.startsWith("cam")){
            focus=i;
            fly(i==0?overview():camera.portrait(viewScene(),i==1?-1:i==2?FIGURE:SELF));
            paint();return;
        }
        if(key.equals("duo")){duoMenu();return;}
        if(key.startsWith("act")){perform(VERBS[i]);return;}
        if(key.startsWith("grp")){if(group(selected)!=i)select(GROUPS[i][0]);return;}
        if(key.startsWith("obj")){select(Integer.parseInt(key.substring(3)));return;}
        if(key.startsWith("size")){resizeRoom(PRESETS[i],PRESETS[i]);return;}
        if(key.startsWith("step")){
            int delta=i%2==0?-1:1;
            Size s=plan.size();
            resizeRoom(s.across+(i<2?delta:0),s.along+(i>=2?delta:0));return;
        }
        switch(key){
        case "props":propMenu(selected-CUSTOM);break;
        case "zones":zones();break;
        case "turnScreen":setRoomOrientation(landscape()?3:2);break;
        case "orientation":orientationMenu();break;
        case "dress":wardrobe();break;
        case "daily":dailyMenu();break;
        case "back":onBackPressed();break;
        case "save":finishEdit(true,VIEW);break;
        case "sun":case "moon":if(night!=key.equals("moon"))toggleLight();break;
        case "hide":hidden=true;paint();break;
        case "undo":
            Size before=plan.size();plan.undo();
            if(!before.same(plan.size()))fit();
            paint();break;
        case "preset":
            new AlertDialog.Builder(host).setTitle("布置方案")
                .setMessage("「暖居」放入全部八件新家具，重新安排人物和物件，空间不足会扩建至至少 9.6 × 8.6 米。\n\n「初始」恢复当前房间的默认物件和站位，空间不足时自动扩建。两种方案都能撤销，点保存后生效。")
                .setNegativeButton("取消",null)
                .setNeutralButton("恢复初始",(d,w)->{plan.restoreSpace(zone);fit();select(TABLE);})
                .setPositiveButton("试摆暖居",(d,w)->{plan.furnish();fit();select(SOFA);}).show();break;
        case "store":plan.store(selected);paint();break;
        case "add":{
            Place free=plan.suggest(selected);
            if(free!=null){commit(free);fit();draw();}
            else new AlertDialog.Builder(host).setTitle("暂时放不下"+names[selected])
                .setMessage("可以挪动其他家具，或先把小屋扩建一些。")
                .setNegativeButton("再看看",null).setPositiveButton("去扩建",(d,w)->navigate(SPACE)).show();
            break;
        }
        case "rotate":
            Place p=plan.get(selected);commit(new Place(p.x,p.z,(p.turn+1)%4));break;
        case "share":
            if(share){
                dismissOffer("interrupted");invited=null;
                if(day.hasPlan())interruptDay(15000);
                clearPlans();saveDay();
            }
            share=!share;prefs.edit().putBoolean("roomShare",share).apply();paint();roomLink.changed();
            Toast.makeText(host,share?"小屋打开时共享虚拟场景":"已关闭场景感知，仍可接收基础动作",Toast.LENGTH_SHORT).show();break;
        case "help":
            new AlertDialog.Builder(host).setTitle("小屋操作指南")
                .setMessage("点顶部的横屏或竖屏切换方向，设置中还可选择随手机转动。左上角可以收起聊天或查看新消息。小屋与平时共用同一个聊天记录和草稿。\n\n单指拖动旋转视角，双指缩放或平移。点灯切换日夜。点空地走动，点家具选择谁来用，点角色打开动作与邀请。点视角页的时段名称，或设置里的「小屋日常」，选择日常模式、昼夜、虚拟天气和家具动画。\n\n在布置的「起居」和「趣物」里选一件，点空地或「放入」。圆点表示已放置，可以拖动、旋转和收起。点「方案」可试摆整套暖居。\n\n扩建时每次调整 0.4 米。布置和扩建可以一起撤销，点右上角保存后生效。\n\n布置页的「导入」支持四个尺寸的静态 GLB。主页「外观 → 资源包」可以导入社区主题、渐变气泡与家具。聊天栏点 ＋ 可以开一局双人小游戏。\n\n动作页的预览不会发消息。在「双人动作与邀请」选择邀请后，确认发送才会进入聊天。收到对方的邀请时可接受或婉拒。\n\n视角页点时段可以切换日常模式、光线和模拟天气。点绿植浇水，点水族箱喂鱼，点猫窝叫猫，轻点走出窝的小猫摸摸它。\n\n开启场景感知后，小屋在前台时会将虚拟位置、姿态、光线、季节、天气和日常进度同步到已配对的电脑，编辑草稿不会同步。动作结果单独报告，不发送聊天消息。")
                .setNeutralButton("模型署名",(d,w)->credits()).setPositiveButton("知道了",null).show();break;
        case "credits":credits();break;
        case "lite":case "full":case "idle":
            if(key.equals("idle"))idle=!idle;
            else{
                boolean next=key.equals("full")&&available;
                if(full==next)return;
                full=next;
                if(!full)loading.setVisibility(View.GONE);
                else Toast.makeText(host,"正在载入两个人的模型",Toast.LENGTH_SHORT).show();
            }
            prefs.edit().putBoolean("full",full).putBoolean("idle",idle).apply();
            curtsy=-1;blink=false;surface.removeCallbacks(eyes);
            if(!full&&idle&&resumed)surface.postDelayed(eyes,3100);
            paint();break;
        }
    }
    private void navigate(int next){
        if(tab==next)return;
        if(editing&&!edits(next)){cancelLayout(next);return;}
        if(!editing&&edits(next)){
            dismissOffer("interrupted");invited=null;interruptDay(25000);day.cat.reset();
            if(motion.active())roomLink.finished("interrupted");
            followPair=false;curtsy=-1;motion.reset();editing=true;selected=TABLE;plan.load(saved);
            roomLink.changed();
            fit();
        }
        candidate=null;obstruction=-1;
        if(next==SPACE)fit();
        tab=next;paint(true);
    }
    private void resizeRoom(int x,int z){
        if(x<0||z<0||x>Size.LIMIT||z>Size.LIMIT)return;
        Size next=new Size(x,z);
        if(next.same(plan.size()))return;
        int conflict=plan.resize(next);
        if(conflict>=0){
            selected=conflict;
            Toast.makeText(host,names[conflict]+" 会超出边界，请先到布置里向内移",Toast.LENGTH_LONG).show();
            return;
        }
        fit();paint();
    }
    private void select(int i){
        candidate=null;obstruction=-1;
        boolean changed=group(selected)!=group(i);
        selected=i;paint(changed);
    }
    private String warning(int result){return result==-2?"超出地板边缘了":"这里放着"+names[result]+"，换个位置吧";}
    private void refresh(){
        boolean bad=candidate!=null&&obstruction!=-1;
        dock.update("_tip",bad?obstruction==-2?"超出地板边缘":"与"+names[obstruction]+"重叠":"拖动或点空地摆放",bad);
        draw();
    }
    private void commit(Place p){
        int hit=plan.place(selected,p);candidate=null;obstruction=-1;
        if(hit!=-1)Toast.makeText(host,warning(hit),Toast.LENGTH_SHORT).show();
        paint();
    }
    private void cancelLayout(int next){
        if(!saved.equals(plan.encode())){
            new AlertDialog.Builder(host).setTitle("保存小屋的改动？").setMessage("房间尺寸和物件位置会一起保存。")
                .setNegativeButton("放弃修改",(d,w)->finishEdit(false,next))
                .setNeutralButton("继续编辑",null).setPositiveButton("保存",(d,w)->finishEdit(true,next)).show();
        }else finishEdit(false,next);
    }
    private void finishEdit(boolean save,int next){
        if(save){
            persistLayout();
            Toast.makeText(host,"小屋已保存  ·  "+plan.size().dimensions(),Toast.LENGTH_SHORT).show();
        }
        plan.load(saved);candidate=null;editing=false;selected=-1;obstruction=-1;tab=next;
        restorePose();roomLink.changed();fit();paint(true);
    }
    void onBackPressed(){
        if(offer!=null){dismissOffer("declined");return;}
        if(keyboard){chat.dismissKeyboard();return;}
        if(hidden){hidden=false;paint();}
        else if(editing)cancelLayout(VIEW);
        else finish();
    }
    private RoomModels models,pendingOutfit;
    private void outfitResult(RoomModels shown){
        if(isDestroyed())return;
        loading.setVisibility(View.GONE);
        if(pendingOutfit==null)return;
        if(shown!=null&&shown!=models)return;
        boolean ready=shown==pendingOutfit&&canDress();
        pendingOutfit=null;
        roomLink.finished(ready?"finished":"blocked");
    }
    private boolean bundled,importing;
    private boolean autoDress(){return prefs.getBoolean("autoDress."+binding,false);}
    private boolean canDress(){return autoDress()&&share&&full&&(models.hasBundled(0)||models.override[0]!=null)&&!editing;}
    private void propMenu(int slot){
        if(importing){toast("请等当前导入完成");return;}
        int id=CUSTOM+slot;
        float[] d=SPEC[id];
        menu(names[id]+"   ·   本机家具","按比例装入 "+d[0]+" × "+d[1]+" × "+d[2]+" 米区域。未导入时显示礼盒，可提前布置。");
        section(prefs.getString("propInfo"+slot,"选择静态 GLB 2，贴图需内嵌，最大 24 MiB。"));
        row(models.props[slot]==null?"选择 GLB":"更换所有房间的同款家具",()->{
            android.content.Intent intent=new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("*/*");
            host.startActivityForResult(intent,930+slot);
        },null,null);
        section("替换会在导入成功后立即生效。位置与旋转仍需点保存。社区 ZIP 从主页「外观」导入。");
    }
    void importProp(int slot,android.net.Uri uri){
        if(importing)return;
        importing=true;toast("正在适配家具尺寸和贴图");
        new Thread(()->{
            try(java.io.InputStream in=host.getContentResolver().openInputStream(uri)){
                RoomModels.installProp(host,RoomPack.read(in,RoomPack.LIMIT),slot,"本机 GLB   ·   "+NAMES[CUSTOM+slot]);
                host.runOnUiThread(()->{
                    importing=false;if(isDestroyed())return;
                    models=new RoomModels(host,prefs,bundled);
                    int id=CUSTOM+slot;
                    if(editing&&tab==DECOR){
                        select(id);
                        if(plan.get(id)==null)tap("add");
                    }
                    paint();toast("家具已导入，布置完成后点保存");
                });
            }catch(Exception|OutOfMemoryError|StackOverflowError bad){
                host.runOnUiThread(()->{importing=false;if(!isDestroyed())toast("导入失败，请检查 GLB 文件和贴图，原家具已保留");});
            }
        },"furniture-import").start();
    }
    private void wardrobe(){
        menu("两个人的衣橱","模型文件只留在本机。允许自主换装后会共享她的搭配编号，不会改变你的衣服。");
        for(int i=0;i<2;i++){
            final int who=i;
            section(names[i==0?FIGURE:SELF]+"   ·   "+(models.override[i]!=null?"导入模型":models.hasBundled(i)?"大肥鱼 · 精模":"轻量人偶"));
            row(RoomStyle.LOOKS[models.outfit[i]]+"   ›",()->looks(who),"更换模型   ›",()->modelMenu(who));
        }
        section("只允许她换自己的搭配   ·   场景感知开启时生效");
        row(autoDress()?"自主换装   ·   已允许":"自主换装   ·   关闭",()->{
            prefs.edit().putBoolean("autoDress."+binding,!autoDress()).apply();
            roomLink.changed();wardrobe();
        },null,null);
        section("头发、裙摆与尾部摆动");
        row(models.physics?"物理摆动   ·   开":"物理摆动   ·   关",()->{
            prefs.edit().putBoolean("sway",!models.physics).apply();
            models=new RoomModels(host,prefs,bundled);paint();wardrobe();
        },null,null);
        if(bundled)row("大肥鱼 · 星玄Sivan · 模型署名与规约",this::credits,null,null);
    }
    private void looks(int who){
        if(!models.hasBundled(who)&&models.override[who]==null){modelMenu(who);return;}
        menu("给"+names[who==0?FIGURE:SELF]+"换装","服饰会跟随当前动作。自定义模型的头围和肩宽可能有差异。");
        String[] details={"保留模型原有服饰","莓红贝雷帽和金边披肩","深蓝猫耳帽和短斗篷","松绿软帽和奶白围巾"};
        for(int j=0;j<details.length;j++){
            final int id=j;
            section(details[j]);
            row((models.outfit[who]==id?"✓   ":"")+RoomStyle.LOOKS[j],()->{
                prefs.edit().putInt("look"+who,id).apply();applyLook(who);
            },null,null);
        }
    }
    private void applyLook(int who){
        models=new RoomModels(host,prefs,bundled);available=models.available();full=available;
        prefs.edit().putBoolean("full",full).apply();
        if(!editing){tab=VIEW;tap(who==0?"cam2":"cam3");}
        paint();
    }
    private void modelMenu(int who){
        if(importing){toast("正在转换模型，请稍等");return;}
        menu(names[who==0?FIGURE:SELF]+"的模型","仅导入本地 GLB 2.0 或 VRM，需内嵌贴图，建议人形骨架，最大 48 MiB。原模型始终保留。");
        row(models.hasBundled(who)?"使用大肥鱼精模":"使用轻量人偶",()->{
            prefs.edit().putInt("wear"+who,0).apply();applyLook(who);
        },null,null);
        for(int j=1;j<=2;j++){
            final int slot=j;
            boolean exists=RoomModels.file(host,who,slot).isFile();
            section("本机模型 "+j+(exists?(models.override[who]!=null&&models.override[who].equals(RoomModels.file(host,who,j))?"   ·   当前":"   ·   已保存"):"   ·   空"));
            Runnable pick=()->{
                android.content.Intent intent=new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("*/*");
                host.startActivityForResult(intent,920+who*2+slot-1);
            };
            if(exists)row("穿上",()->{prefs.edit().putInt("wear"+who,slot).apply();applyLook(who);},
                "替换…",()->new AlertDialog.Builder(host).setMessage("导入成功后替换这套本机模型？")
                    .setPositiveButton("选择文件",(dialog,w)->pick.run()).setNegativeButton("取消",null).show());
            else row("从文件导入",pick,null,null);
        }
    }
    void importModel(int who,int slot,android.net.Uri uri){
        if(importing)return;
        importing=true;toast("正在本机检查骨骼与贴图，完成后自动切换");
        new Thread(()->{
            try{
                RoomModels.install(host.getApplicationContext(),uri,who,slot);
                host.runOnUiThread(()->{
                    importing=false;
                    if(isDestroyed())return;
                    prefs.edit().putInt("wear"+who,slot).apply();
                    applyLook(who);toast("模型已保存，可在衣橱切回原模型");
                    String k="modelInfo"+who+slot;prefs.edit().remove(k).apply();
                    android.widget.EditText credit=new android.widget.EditText(host);credit.setHint("作者、来源、许可（选填）");
                    credit.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(256)});
                    new AlertDialog.Builder(host).setTitle("保存模型出处").setView(credit).setNegativeButton("跳过",null)
                        .setPositiveButton("保存",(d,n)->prefs.edit().putString(k,credit.getText().toString()).apply()).show();
                });
            }catch(Exception|OutOfMemoryError|StackOverflowError error){
                host.runOnUiThread(()->{
                    importing=false;
                    if(!isDestroyed())toast("未导入，原模型已保留。请使用内嵌贴图、未压缩网格的轻量 GLB 或 VRM");
                });
            }
        },"room-model").start();
    }
    private void credits(){
        StringBuilder body=new StringBuilder();
        try(Reader in=new InputStreamReader(host.getAssets().open("credits.txt"),"UTF-8")){
            char[] chars=new char[1024];
            for(int n;(n=in.read(chars))>0&&body.length()<32768;)body.append(chars,0,n);
        }catch(IOException e){body.append("本机未找到署名文件");}
        new AlertDialog.Builder(host).setTitle("模型署名与使用规约").setMessage(body.toString())
            .setPositiveButton("知道了",null).show();
    }
    private final Runnable tick=()->{scheduled=false;if(resumed)draw();};
    private float elapsed(long now,long start,boolean mine){
        return start<0||now-start>=RoomActor.duration(mine)*1000?-1:(now-start)*.001f;
    }
    private Place[] viewScene(){
        Place[] items=plan.snapshot();
        if(!editing){
            items[FIGURE]=motion.current(items[FIGURE]);
            items[SELF]=motion.partner(items[SELF]);
        }
        return items;
    }
    private android.app.Dialog sheet;
    private LinearLayout sheetBody,offer;
    private FrameLayout viewport;
    private boolean capable;
    private String invited,invitedId;
    private long invitedUntil;
    private final Runnable expiry=()->dismissOffer("expired");
    private void toast(String s){Toast.makeText(host,s,Toast.LENGTH_SHORT).show();}
    private TextView choice(String label,boolean primary,Runnable action){
        RoomPanel c=new RoomPanel(0,night);
        TextView button=text(label,14,primary?c.paper:c.green,true);
        fill(button,primary?c.green:c.soft,17);
        button.setGravity(Gravity.CENTER);button.setMinHeight(dp(46));
        button.setPadding(dp(7),dp(8),dp(7),dp(8));
        button.setOnClickListener(v->action.run());
        return button;
    }
    private void closeSheet(){if(sheet!=null)sheet.dismiss();sheet=null;}
    private void menu(String title,String subtitle){
        closeSheet();
        RoomPanel c=new RoomPanel(0,night);
        sheet=new android.app.Dialog(host);
        sheet.requestWindowFeature(Window.FEATURE_NO_TITLE);
        sheet.setCanceledOnTouchOutside(true);
        sheetBody=line(false);sheetBody.setPadding(dp(17),dp(14),dp(17),dp(18));
        LinearLayout row=line(true);
        row.addView(text(title,19,c.ink,true),new LinearLayout.LayoutParams(0,-2,1));
        TextView close=choice("×",false,this::closeSheet);close.setContentDescription("关闭");
        row.addView(close,dp(46),dp(46));sheetBody.addView(row,-1,-2);
        if(subtitle!=null)sheetBody.addView(text(subtitle,12,c.sub,false),-1,-2);
        ScrollView scroll=new ScrollView(host);scroll.addView(sheetBody,-1,-2);
        fill(scroll,c.paper,25);scroll.setClipToOutline(true);
        sheet.setContentView(scroll);sheet.show();
        Window w=sheet.getWindow();
        w.setGravity(Gravity.BOTTOM);
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        w.setLayout(Math.min(dp(488),Math.max(dp(230),root.getWidth()-dp(20))),-2);
        WindowManager.LayoutParams a=w.getAttributes();a.y=dp(10);a.dimAmount=.28f;w.setAttributes(a);
        sheetBody.setTranslationY(dp(12));sheetBody.animate().translationY(0).setDuration(165).start();
    }
    private void row(String first,Runnable one,String second,Runnable two){
        space(sheetBody,0,9);
        LinearLayout band=line(true);sheetBody.addView(band,-1,-2);
        band.addView(choice(first,second==null,()->{closeSheet();one.run();}),new LinearLayout.LayoutParams(0,-2,1));
        if(second==null)return;
        space(band,9,0);
        band.addView(choice(second,true,()->{closeSheet();two.run();}),new LinearLayout.LayoutParams(0,-2,1));
    }
    void refreshWall(){host.wall(renderer,surface);}
    private boolean mayMove(){return share&&!editing&&binding!=null&&prefs.getBoolean("move."+binding,false);}
    private void rearrange(org.json.JSONObject m){
        int i=m==null?-1:m.optInt("i",-1);
        if(!mayMove()||i<0||i>=CUSTOM||i==FIGURE||i==SELF||plan.get(i)==null||m.optInt("revision",-1)!=revision||
           motion.active()||!plan.encode().equals(saved)){roomLink.finished("blocked");return;}
        float x=(float)m.optDouble("x"),z=(float)m.optDouble("z");int angle=m.optInt("angle",-1);
        if(!Float.isFinite(x)||!Float.isFinite(z)||angle<0||angle>270||angle%90!=0||
            plan.place(i,snap(x,z,angle/90))!=-1){roomLink.finished("blocked");return;}
        String before=saved;persistLayout();
        if(!before.equals(saved))prefs.edit().putString(layoutKey+".beforeMove",before).putString(layoutKey+".afterMove",saved).apply();
        roomLink.finished("finished");paint();draw();toast("她挪动了"+names[i]+" · 小屋日常可撤销");
    }
    private void lifeSettings(){
        menu("一起布置","开启后，她可以挪动当前房间内已有的标准家具。编辑时暂停，保留最近一次撤销。");
        row((mayMove()?"关闭":"允许")+"她布置家具",()->{
            if(editing){toast("请先完成当前布置");return;}
            if(!share||binding==null){toast("请先连接并打开场景感知");return;}
            prefs.edit().putBoolean("move."+binding,!mayMove()).apply();roomLink.changed();lifeSettings();
        },"撤销她的改动",()->{
            if(editing||motion.active()||!saved.equals(prefs.getString(layoutKey+".afterMove",""))||
                !plan.load(prefs.getString(layoutKey+".beforeMove",""))){toast("暂无可撤销的布置");return;}
            persistLayout();prefs.edit().remove(layoutKey+".afterMove").apply();restorePose();paint();draw();roomLink.changed();
        });
        section("环境音  ·  只在小屋前台播放");
        options(new String[]{"关闭","随天气","细雨","风声","炉火"},prefs.getInt("sound",0),i->{
            prefs.edit().putInt("sound",i).apply();sound();
        },this::lifeSettings);
        row((prefs.getBoolean("stepsSound",true)?"关闭":"开启")+"脚步声",()->{
            prefs.edit().putBoolean("stepsSound",!prefs.getBoolean("stepsSound",true)).apply();sound();lifeSettings();
        },null,null);
        section("音量");
        options(new String[]{"轻","适中","明显"},prefs.getInt("volume",1),i->{prefs.edit().putInt("volume",i).apply();sound();},this::lifeSettings);
    }
    private final RoomAmbience ambience=new RoomAmbience();
    private void sound(){
        int s=prefs.getInt("sound",0);
        ambience.steps=prefs.getBoolean("stepsSound",true);
        ambience.set(resumed?(s==1?(day.weather==1?2:3):s):0,prefs.getInt("volume",1));
    }
    private int photoEyes;
    private void cameraMenu(){
        menu("双人合照","双指缩放、拖动取景。仅保存 3D 画面。照片墙在主屋，照片从共同相册选择。");
        row("双人取景",()->{fly(camera.portrait(viewScene(),-1));},"现在拍摄",this::snapPhoto);
        row("3 秒后拍摄",()->{toast("3 秒后拍摄");surface.removeCallbacks(shutter);surface.postDelayed(shutter,3000);},"清空照片墙",()->{host.clearWall();refreshWall();});
        row("共同相册",host::roomAlbum,"本机合照",host::portraits);
        section("合照时的眼神");
        String[] eyes={"自然","都睁眼","都闭眼","她闭眼","我闭眼"};
        for(int i=0;i<eyes.length;i+=2){
            int k=i;row((k==photoEyes?"✓ ":"")+eyes[k],()->{photoEyes=k;draw();cameraMenu();},
                k+1<eyes.length?((k+1==photoEyes?"✓ ":"")+eyes[k+1]):null,()->{photoEyes=k+1;draw();cameraMenu();});
        }
        section("摆姿势并拍照");
        for(int i=0;i<RoomMotion.DUOS.length;i++){
            int n=i;
            row(RoomMotion.TITLES[i],()->{
                perform(RoomMotion.DUOS[n]);
                if(motion.active()&&RoomMotion.DUOS[n].equals(motion.action)){
                    surface.removeCallbacks(shutter);surface.postDelayed(shutter,2800);
                }
            },null,null);
        }
    }
    private final Runnable shutter=this::snapPhoto;
    private void snapPhoto(){
        if(!resumed||closed||surface.getWidth()<1||surface.getHeight()<1)return;
        android.graphics.Bitmap photo=android.graphics.Bitmap.createBitmap(surface.getWidth(),surface.getHeight(),android.graphics.Bitmap.Config.ARGB_8888);
        draw();try{android.view.PixelCopy.request(surface,photo,result->{
            if(!resumed||closed)return;
            photoEyes=0;draw();
            if(result==android.view.PixelCopy.SUCCESS)host.savePortrait(photo);else toast("画面还没准备好，请重试");
        },new android.os.Handler(android.os.Looper.getMainLooper()));}catch(RuntimeException bad){toast("拍照失败，请重试");}
    }
    void duoMenu(){
        if(editing){toast("请先保存或退出布置");return;}
        menu("两个人的动作","左边只在本机预览。邀请可以附上想说的话，点发送才会送达。");
        row("双人合照  ·  照片墙",this::cameraMenu,null,null);
        for(int k=0;k<RoomMotion.DUOS.length;k++){
            final int i=k;
            row("▷  "+RoomMotion.TITLES[i],()->perform(RoomMotion.DUOS[i]),"邀请"+names[FIGURE]+"  ›",()->{
                if(!capable||!share){toast("要发邀请，请先连接新版小屋并开启场景感知");return;}
                if(hidden){hidden=false;paint();}
                host.roomInvitation(RoomMotion.TITLES[i]);
            });
        }
    }
    private void context(int id){
        if(id==SELF||id==FIGURE){
            boolean self=id==SELF;
            menu(names[id],"轻点空地让自己走过去，点家具可以选择谁来用。");
            row("双人动作与邀请  ›",this::duoMenu,null,null);
            row("拉近看看",()->tap(self?"cam3":"cam2"),self?"行个礼":"挥挥手",()->{
                if(!self)perform("wave");
                else if(!motion.active()||!day.current.isEmpty()){
                    interruptDay(12000);
                    if(full){curtsy=SystemClock.uptimeMillis();draw();}else bounce(SELF);
                }
            });
            row("回到初始站位",()->{
                interruptDay(60000);
                if(motion.active()){toast("等当前动作结束再归位");return;}
                motion.reset();keepPose();fit();draw();roomLink.changed();
            },null,null);
            return;
        }
        if(id>=CUSTOM){propMenu(id-CUSTOM);return;}
        if(id==WARDROBE&&zone!=2){wardrobe();return;}
        if(RoomMotion.USE[id]==null){focus(id);return;}
        menu(names[id],RoomMotion.PURPOSE[id]+"  ·  本机预览，不会发送消息");
        row("我来",()->use(id,true),names[FIGURE]+"来",()->use(id,false));
        if(id==MIRROR)row("试穿与更换模型",this::wardrobe,null,null);
        if(id==CAT)row("摸摸猫",this::pet,"叫它过来",()->chore("play_cat",false));
        if(id==TANK)row("喂小鱼",()->chore("feed",false),null,null);
        if(id==PLANT)row("给花浇水  ·  已开 "+day.flowers+" 朵",()->chore("water",false),null,null);
        if(id==RECORD)row(day.recordUntil>System.currentTimeMillis()?"停止转动":"转动唱片  ·  无声",()->chore("vinyl",false),null,null);
        if(id==BED)row("双人小憩与邀请  ›",this::duoMenu,null,null);
        row("拉近看看",()->focus(id),null,null);
    }
    private void use(int id,boolean mine){
        interruptDay(45000);
        if(!mine){perform(RoomMotion.USE[id]);return;}
        if(motion.active()){toast("请稍等，动作还没结束");return;}
        if(!motion.use(id,true,plan.snapshot(),plan.size(),SystemClock.uptimeMillis())){
            toast("这里暂时过不去，试试腾出一条路");return;
        }
        if(id==RECORD)sideEffect="vinyl";
        curtsy=-1;followPair=false;roomLink.changed();
        if(camera.zoom>1.15f)fit();
        draw();
    }
    private void walk(float x,float y){
        interruptDay(25000);
        if(motion.active()){toast("请稍等，动作还没结束");return;}
        float[] target=camera.floor(x,y);
        if(Math.abs(target[0])>plan.size().x||Math.abs(target[1])>plan.size().z)return;
        if(!motion.walkTo(plan.snapshot(),plan.size(),target[0],target[1],SystemClock.uptimeMillis())){
            toast("这里有点挤，换一块空地试试");return;
        }
        curtsy=-1;followPair=false;focus=-1;
        if(tab==VIEW)paint();roomLink.changed();draw();
    }
    void sentInvite(String value,String id){
        invited=value;invitedId=id;invitedUntil=SystemClock.elapsedRealtime()+60000;
    }
    private void dismissOffer(String state){
        if(offer==null)return;
        viewport.removeView(offer);offer=null;surface.removeCallbacks(expiry);
        if(state!=null)roomLink.finished(state);
    }
    private void receive(String action,String reply,long valid){
        if(action.startsWith("wear_")){
            int look=RoomMotion.index(RoomStyle.WEAR,action);
            if(!canDress()||look<0){roomLink.finished("blocked");return;}
            if(look!=models.outfit[0]){
                prefs.edit().putInt("look0",look).apply();
                pendingOutfit=models=new RoomModels(host,prefs,bundled);draw();return;
            }
            roomLink.finished("finished");return;
        }
        interruptDay(45000);
        if(!action.startsWith("invite_")){perform(action);return;}
        String key=action.substring(7);
        int i=RoomMotion.index(RoomMotion.DUOS,key);
        if(i<0||!share){roomLink.finished("blocked");return;}
        if(valid<500){roomLink.finished("expired");return;}
        String title=RoomMotion.TITLES[i];
        if(reply.equals(invitedId)&&("小屋邀请·"+title).equals(invited)&&SystemClock.elapsedRealtime()<invitedUntil){
            invited=null;invitedId=null;perform(key);return;
        }
        RoomPanel c=new RoomPanel(0,night);
        roomLink.stage("offered");
        offer=line(false);fill(offer,c.paper,21);offer.setElevation(dp(5));
        offer.setPadding(dp(12),dp(11),dp(12),dp(11));
        offer.addView(text(names[FIGURE]+" 邀你一起",12,c.sub,false),-1,-2);
        offer.addView(text(title,18,c.ink,true),-1,-2);space(offer,0,9);
        LinearLayout buttons=line(true);offer.addView(buttons,-1,-2);
        long until=SystemClock.elapsedRealtime()+Math.min(35000,valid);
        buttons.addView(choice("下次",false,()->dismissOffer("declined")),new LinearLayout.LayoutParams(0,-2,1));
        space(buttons,8,0);
        buttons.addView(choice("好呀",true,()->{
            if(SystemClock.elapsedRealtime()>=until){dismissOffer("expired");return;}
            if(motion.active()){toast("等当前动作结束再接受");return;}
            dismissOffer(null);roomLink.stage("playing");perform(key);
        }),new LinearLayout.LayoutParams(0,-2,1));
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(198),-2,Gravity.END|Gravity.CENTER_VERTICAL);
        lp.rightMargin=dp(10);
        viewport.addView(offer,lp);offer.setAlpha(.3f);offer.animate().alpha(1).setDuration(190).start();
        surface.postDelayed(expiry,Math.min(35000,valid));
    }
    private void perform(String action){
        interruptDay(45000);
        if(motion.active()){
            Toast.makeText(host,"等当前动作结束再试",Toast.LENGTH_SHORT).show();return;
        }
        curtsy=-1;
        boolean order=isChore(action);
        String command=order?RoomMotion.USE[RoomDay.target(action)]:action;
        if(!motion.begin(command,plan.snapshot(),plan.size(),SystemClock.uptimeMillis())){
            if(offer==null)roomLink.finished("blocked");
            Toast.makeText(host,"路被挡住了，试着挪开家具",Toast.LENGTH_SHORT).show();return;
        }
        if(order)sideEffect=action;
        followPair=RoomMotion.index(RoomMotion.DUOS,action)>=0||"greet".equals(action)||"together".equals(action)||"face".equals(action);
        if(!motion.active()&&offer==null)roomLink.finished("finished");
        roomLink.changed();
        if(!"wave".equals(action)&&camera.zoom>1.15f){focus=0;fly(overview());if(tab==VIEW)paint();}
        draw();
    }
    private void draw(){
        long now=SystemClock.uptimeMillis();
        boolean animations=ValueAnimator.areAnimatorsEnabled();
        if(motion.active()&&resumed){
            boolean slept=motion.clip==RoomMotion.REST&&motion.amount>.98f;
            motion.update(animations?now:now+1200000);
            if(slept!=(motion.clip==RoomMotion.REST&&motion.amount>.98f))roomLink.changed();
            if(sideEffect!=null&&(motion.amount>.93f||!motion.active())){
                String key=sideEffect;sideEffect=null;
                day.appliedEffect();
                if(!chore(key,true)&&day.current.isEmpty()&&offer==null)roomLink.finished("blocked");
            }
            if(!motion.active()){
                keepPose();if(offer==null&&day.current.isEmpty()&&pendingOutfit==null)roomLink.finished(animations?"finished":"reduced");
                roomLink.changed();
            }
            if(followPair&&(!motion.active()||motion.amount>.55f||motion.hug>0||motion.bow>=0||motion.wave>=0)){
                followPair=false;focus=1;
                Place[] seen=viewScene();
                if(motion.clip==RoomMotion.REST){
                    Place bed=seen[BED];
                    fly(new Camera(plan.size(),camera.w,camera.h,30,58,1,0,0).centered(bed.x,1,bed.z,camera.maxZoom*.52f));
                }else if(motion.clip==RoomMotion.LINK){
                    // Frame the walk with space in front of both characters.
                    Place a=seen[FIGURE],b=seen[SELF];
                    double theta=Math.toRadians(b.angle(SELF));
                    fly(new Camera(plan.size(),camera.w,camera.h,Camera.pairView(b.angle(SELF),0),17,1,0,0).centered(
                        (a.x+b.x)/2+.75f*(float)Math.sin(theta),1,(a.z+b.z)/2+.75f*(float)Math.cos(theta),camera.maxZoom*.43f));
                }else if(motion.clip>=RoomMotion.LEAN&&motion.clip<=RoomMotion.PAT){
                    Place a=seen[FIGURE],b=seen[SELF];
                    float yaw=Camera.pairView(b.angle(SELF),motion.clip==RoomMotion.BEHIND?25:7);
                    Camera framed=new Camera(plan.size(),camera.w,camera.h,yaw,12,1,0,0);
                    float zoom=Math.min(camera.w/2.22f,camera.h/2.58f)/framed.scale;
                    fly(framed.centered((a.x+b.x)/2,.96f,(a.z+b.z)/2,zoom));
                }else fly(camera.portrait(seen,-1));
                if(tab==VIEW)paint();
            }
        }
        Place[] scene=viewScene();
        if(candidate!=null&&selected>=0)scene[selected]=candidate;
        boolean playing=resumed&&!editing&&animations;
        float wave=playing?motion.wave:-1,bow=playing?Math.max(motion.bow,elapsed(now,curtsy,true)):-1;
        float time=playing&&idle?(now-started)*.001f:0;
        boolean alive=day.animate&&playing;
        if(alive)day.cat.tick(scene,plan.size(),now,day.mode==0&&!motion.active()&&!day.hasPlan());
        RoomDay.Details details=new RoomDay.Details(day,alive?(now-started)*.001f:0,System.currentTimeMillis(),editing||!alive,zone);
        renderer.frame=new RoomGL.Frame(camera,scene,tab==DECOR?selected:-1,candidate!=null&&obstruction!=-1,
                darkness,blink,animated,lift,full,time,wave,bow,motion.stride,motion.seat,motion.hug,motion,details,models,playing,photoEyes);
        ambience.walking=resumed&&playing&&(motion.stride>=0||motion.myStride>=0);
        boolean acting=motion.active()&&(day.current.isEmpty()||motion.amount<.99f)||bow>=0||alive&&day.cat.walk>=0;
        if(playing&&(acting||full&&idle||alive)&&!scheduled){
            scheduled=true;surface.postDelayed(tick,acting?40:80);
        }
        surface.requestRender();
    }
    private void toggleLight(){
        day.sun=night?1:2;saveDay();setLight(!night);
    }
    private void setLight(boolean dark){
        if(night==dark)return;
        night=dark;roomLink.changed();prefs.edit().putBoolean("night",night).apply();
        if(lampFade!=null)lampFade.cancel();
        lampFade=ValueAnimator.ofFloat(darkness,night?1:0);
        lampFade.setDuration(380);lampFade.addUpdateListener(a->{darkness=(float)a.getAnimatedValue();draw();});
        paint();lampFade.start();
    }
    private void bounce(int id){
        if(hop!=null)hop.cancel();
        animated=id;hop=ValueAnimator.ofFloat(0,1);hop.setDuration(530);
        hop.setInterpolator(new android.view.animation.LinearInterpolator());
        hop.addUpdateListener(a->{
            float t=(float)a.getAnimatedValue();
            float u=t<.72f?t/.72f:(t-.72f)/.28f;
            lift=4*u*(1-u)*(t<.72f?.245f:.037f);draw();
        });hop.start();
    }
    private void focus(int i){
        Place p=plan.get(i);
        float yaw=camera.yaw,pitch=camera.pitch;
        focus=-1;if(tab==VIEW)paint();
        Camera c=new Camera(plan.size(),camera.w,camera.h,yaw,pitch,1,0,0);
        fly(c.centered(p.x,SPEC[i][2]*.5f,p.z,1.66f*c.maxZoom/5.5f));
    }
    private static float lerp(float a,float b,float t){return a+t*(b-a);}
    private void fly(Camera goal){
        if(flight!=null)flight.cancel();
        Camera start=camera;
        flight=ValueAnimator.ofFloat(0,1);flight.setDuration(330);
        flight.addUpdateListener(a->{
            float t=(float)a.getAnimatedValue();
            camera=new Camera(goal.size,goal.w,goal.h,lerp(start.yaw,goal.yaw,t),lerp(start.pitch,goal.pitch,t),
                lerp(start.zoom,goal.zoom,t),lerp(start.panX,goal.panX,t),lerp(start.panY,goal.panY,t));
            draw();
        });flight.start();
    }
    private final Runnable eyes=new Runnable(){
        public void run(){
            if(full||!idle||!resumed||!ValueAnimator.areAnimatorsEnabled())return;
            blink=!blink;draw();
            surface.postDelayed(this,blink?125:3850);
        }
    };
    private float x0,y0,span0;
    private boolean moved,pinch;
    private int hit;
    private Camera start;
    private void clearDrag(){
        if(candidate!=null){candidate=null;obstruction=-1;refresh();}
    }
    private boolean touch(View view,MotionEvent e){
        int action=e.getActionMasked();
        float x=e.getX(),y=e.getY();
        if(action==MotionEvent.ACTION_DOWN){
            if(flight!=null)flight.cancel();
            followPair=false;pinch=moved=false;start=camera;x0=x;y0=y;clearDrag();
            hit=start.pick(viewScene(),x,y);
            Place pet=day.cat.pos;
            if(!editing&&pet!=null&&Math.hypot(x-start.px(pet.x,pet.z),y-start.py(pet.x,.32f,pet.z))<Math.max(dp(17),start.scale*.29f))hit=-2;
        }else if(action==MotionEvent.ACTION_CANCEL){
            clearDrag();
        }else if(e.getPointerCount()>=2){
            x=(x+e.getX(1))*.5f;y=(y+e.getY(1))*.5f;
            float span=(float)Math.hypot(e.getX()-e.getX(1),e.getY()-e.getY(1));
            if(action==MotionEvent.ACTION_POINTER_DOWN||!pinch){
                if(focus!=-1){focus=-1;if(tab==VIEW)paint();}
                clearDrag();pinch=true;start=camera;span0=Math.max(span,1);x0=x;y0=y;
            }else if(action==MotionEvent.ACTION_MOVE){
                float zoom=clamp(start.zoom*span/span0,.78f,start.maxZoom),scale=start.scale*zoom/start.zoom;
                float px=start.panX+(x-start.w*.5f)/scale-(x0-start.w*.5f)/start.scale;
                float py=start.panY-(y-start.h*.5f)/scale+(y0-start.h*.5f)/start.scale;
                camera=new Camera(plan.size(),start.w,start.h,start.yaw,start.pitch,zoom,px,py);draw();
            }
        }else if(!pinch&&start!=null){
            float dx=x-x0,dy=y-y0;
            if(action==MotionEvent.ACTION_MOVE){
                if(!moved&&Math.hypot(dx,dy)<ViewConfiguration.get(host).getScaledTouchSlop())return true;
                if(!moved&&tab==DECOR&&hit>=0)select(hit);
                moved=true;
                if(tab==DECOR&&hit>=0){
                    Place old=plan.get(hit);
                    float[] p=start.floor(x0,y0),q=start.floor(x,y);
                    candidate=snap(old.x+q[0]-p[0],old.z+q[1]-p[1],old.turn);
                    int next=plan.blocked(hit,candidate);
                    if(obstruction!=next){obstruction=next;refresh();}else draw();
                }else{
                    if(focus!=-1){focus=-1;if(tab==VIEW)paint();}
                    camera=new Camera(plan.size(),start.w,start.h,start.yaw-dx*105/start.w,start.pitch+dy*90/start.h,
                        start.zoom,start.panX,start.panY);draw();
                }
            }else if(action==MotionEvent.ACTION_UP){
                if(candidate!=null)commit(candidate);
                else if(!moved){
                    view.performClick();
                    if(tab==SPACE)return true;
                    if(tab==DECOR){
                        if(hit>=0)select(hit);
                        else{
                            float[] p=start.floor(x,y);
                            Place current=plan.get(selected);
                            commit(snap(p[0],p[1],current==null?0:current.turn));
                        }
                    }else if(hit==-2)pet();
                    else if(hit==LAMP)toggleLight();
                    else if(hit==WHALE)bounce(hit);
                    else if(hit>=0)context(hit);
                    else walk(x,y);
                }
            }
        }
        return true;
    }
    RoomPage(ChatLab host,Bundle state,String instance,ChatLook look,RoomChat chat){
        this.host=host;this.chat=chat;
        outsideOrientation=state==null?host.getRequestedOrientation():
            state.getInt("outsideOrientation",host.getRequestedOrientation());
        prefs=host.getSharedPreferences("window-room",ChatLab.MODE_PRIVATE);
        binding=instance;
        share=prefs.getBoolean("roomShare",true);

        names[FIGURE]=look.peer;names[SELF]=look.self;
        try{
            String[] files=host.getAssets().list("");
            available=files!=null&&Arrays.asList(files).contains(RoomActor.PEER_MODEL);
        }catch(IOException ignored){}
        bundled=available;
        models=new RoomModels(host,prefs,bundled);available=models.available();
        full=available&&prefs.getBoolean("full",true);idle=prefs.getBoolean("idle",true);
        readSpace(state==null?prefs.getInt("zone",0):state.getInt("zone",0));
        camera=overview();
        if(state!=null){
            editing=state.getBoolean("edit")&&plan.load(state.getString("draft"));
            if(editing)plan.restoreUndo(state.getStringArray("undo"));
            selected=editing?Math.max(0,Math.min(COUNT-1,state.getInt("selected"))):-1;
            tab=state.getInt("tab",VIEW);
            if(tab<0||tab>=TABS.length||edits(tab)!=editing)tab=editing?DECOR:VIEW;
            focus=state.getInt("focus",0);hidden=!editing&&state.getBoolean("hidden");
            float[] a=state.getFloatArray("camera");
            if(a!=null&&a.length==5)camera=new Camera(plan.size(),1,1,a[0],a[1],a[2],a[3],a[4]);
        }
        if(!editing)restorePose();
        root=line(false);header=new RoomControls(host,true,this::tap);
        LinearLayout.LayoutParams bar=new LinearLayout.LayoutParams(-1,dp(BAR));
        bar.setMargins(dp(12),0,dp(12),0);root.addView(header,bar);
        // Keep the same GL surface, room link, editor and chat composer during rotation.
        LinearLayout content=new LinearLayout(host){
            @Override protected void onMeasure(int width,int height){
                float density=getResources().getDisplayMetrics().density;
                int side=RoomPanel.sideWidth(Math.round(MeasureSpec.getSize(width)/density),landscape());
                wide=side!=0;
                setOrientation(wide?HORIZONTAL:VERTICAL);
                setGravity(Gravity.START|(wide?Gravity.CENTER_VERTICAL:Gravity.TOP));
                LinearLayout.LayoutParams scene=(LinearLayout.LayoutParams)viewport.getLayoutParams();
                scene.width=wide?0:-1;scene.height=wide?-1:0;
                tray.getLayoutParams().width=wide?dp(side):-1;
                super.onMeasure(width,height);
            }
        };
        root.setMotionEventSplittingEnabled(false);content.setMotionEventSplittingEnabled(false);
        root.addView(content,new LinearLayout.LayoutParams(-1,0,1));
        surface=new GLSurfaceView(host);
        renderer=new RoomGL(host.getAssets(),()->host.runOnUiThread(()->{
            if(!isDestroyed()&&!host.isFinishing()){
                Toast.makeText(host,"设备未能加载 3D 画面，已保留原布置",Toast.LENGTH_LONG).show();finish();
            }
        }),()->host.runOnUiThread(()->{
            if(isDestroyed()||host.isFinishing())return;
            full=false;paint();
            Toast.makeText(host,"全身模型加载失败，已使用轻量人偶",Toast.LENGTH_LONG).show();
            if(resumed&&idle)surface.postDelayed(eyes,3100);
        }),shown->host.runOnUiThread(()->outfitResult(shown)));
        viewport=new FrameLayout(host);
        viewport.addView(surface,-1,-1);
        viewport.addView(chat,-1,-1);
        loading=line(false);loading.setGravity(Gravity.CENTER);
        loading.setBackgroundColor(night?RoomScene.NIGHT_BG:RoomScene.DAY_BG);
        loading.addView(new ProgressBar(host),dp(32),dp(32));space(loading,0,12);
        loading.addView(text("正在布置小屋…",15,night?0xffade4d6:0xff176b65,true));
        loading.setClickable(true);viewport.addView(loading,-1,-1);
        restore=text("显示面板",13,0xff176b65,true);restore.setGravity(Gravity.CENTER);
        restore.setOnClickListener(v->{hidden=false;paint();});
        FrameLayout.LayoutParams show=new FrameLayout.LayoutParams(dp(86),dp(44),Gravity.BOTTOM|Gravity.END);
        show.setMargins(0,0,dp(14),dp(14));viewport.addView(restore,show);
        roomLink=new RoomLink(host,instance,new RoomLink.Screen(){
            public int zone(){return zone;}
            public boolean ready(){return resumed&&!editing&&offer==null&&(sheet==null||!sheet.isShowing())&&(!motion.active()||!day.current.isEmpty())&&loading.getVisibility()==View.GONE;}
            public void play(String action,String reply,long valid){receive(action,reply,valid);}
            public void routine(org.json.JSONObject data){order(data);}
            public void life(boolean ready){capable=ready;}
            public org.json.JSONObject scene()throws org.json.JSONException{
                org.json.JSONObject scene=RoomFeed.space(RoomFeed.scene(plan,motion,night,editing,share&&loading.getVisibility()==View.GONE,day,System.currentTimeMillis()),zone,revision,edits);
                if(mayMove()&&"open".equals(scene.optString("mode")))scene.put("decorate",true);
                if(canDress()&&"open".equals(scene.optString("mode")))scene.put("wardrobe",models.outfit[0]);
                return scene;
            }
            public void status(String status){
                connection=status;if(!editing)header.update("_status",status,false);
            }
        });
        surface.setPreserveEGLContextOnPause(true);
        surface.setEGLContextClientVersion(2);surface.setEGLConfigChooser(new RoomGL.Config());
        surface.setRenderer(renderer);surface.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        surface.setContentDescription("三维小屋，拖动旋转视角，双指缩放和平移，点空地走路，点角色或家具互动");
        surface.setOnTouchListener(this::touch);
        surface.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(r-l>0&&b-t>0&&(r-l!=camera.w||b-t!=camera.h)){
                if(flight!=null)flight.cancel();
                camera=new Camera(plan.size(),r-l,b-t,camera.yaw,camera.pitch,camera.zoom,camera.panX,camera.panY);
                if(!editing&&focus>0)camera=camera.portrait(viewScene(),focus==1?-1:focus==2?FIGURE:SELF);
                draw();
            }
        });
        content.addView(viewport,new LinearLayout.LayoutParams(-1,0,1));
        dock=new RoomControls(host,false,this::tap);dock.setMinimumHeight(dp(HEIGHT));
        tray=new ScrollView(host){
            protected void onMeasure(int width,int height){
                if(!wide)height=MeasureSpec.makeMeasureSpec(Math.min(dp(HEIGHT),MeasureSpec.getSize(height)/2),MeasureSpec.AT_MOST);
                super.onMeasure(width,height);
            }
        };
        tray.setVerticalScrollBarEnabled(false);tray.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        tray.addView(dock,-1,dp(HEIGHT));tray.setElevation(dp(3));
        LinearLayout.LayoutParams layout=new LinearLayout.LayoutParams(-1,-2);
        layout.setMargins(dp(12),dp(3),dp(12),dp(12));content.addView(tray,layout);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            if(android.os.Build.VERSION.SDK_INT>=30){
                boolean ime=insets.isVisible(WindowInsets.Type.ime());
                v.post(()->keyboard(ime));
            }
            return v.onApplyWindowInsets(insets);
        });
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            if(android.os.Build.VERSION.SDK_INT>=30&&v.getRootWindowInsets()!=null)
                keyboard(v.getRootWindowInsets().isVisible(WindowInsets.Type.ime()));
            else keyboard(b-t<host.getResources().getDisplayMetrics().heightPixels*.74f&&chat.typing());
        });
        paint();
    }
    void save(Bundle out){
        out.putInt("outsideOrientation",outsideOrientation);
        out.putInt("zone",zone);
        if(editing)out.putStringArray("undo",plan.undoStates());
        out.putInt("tab",tab);out.putInt("focus",focus);out.putBoolean("hidden",hidden);
        out.putBoolean("edit",editing);out.putString("draft",plan.encode());out.putInt("selected",selected);
        out.putFloatArray("camera",new float[]{camera.yaw,camera.pitch,camera.zoom,camera.panX,camera.panY});

    }
    void resume(){
        if(resumed||closed)return;
        long now=System.currentTimeMillis();
        day.resume(now);restoring=day.hasPlan();firstEligible=now+2200;
        resumed=true;started=SystemClock.uptimeMillis();surface.onResume();refreshWall();draw();roomLink.resume();dayTick();
        if(!full&&idle)surface.postDelayed(eyes,3100);
    }
    void close(){
        if(closed)return;
        pause();closed=true;
        if(lampFade!=null)lampFade.cancel();
        closeSheet();roomLink.close();chat.detach();
    }
    void pause(){
        if(!resumed)return;
        surface.removeCallbacks(shutter);ambience.set(0,0);photoEyes=0;
        surface.removeCallbacks(nextDay);day.cat.reset();saveDay();sideEffect=null;
        resumed=false;surface.removeCallbacks(eyes);blink=false;
        surface.removeCallbacks(tick);scheduled=false;curtsy=-1;
        dismissOffer("interrupted");invited=null;capable=false;
        pendingOutfit=null;roomLink.pause();
        if(motion.active()){
            roomLink.finished("interrupted");followPair=false;restorePose();
        }
        if(hop!=null)hop.end();
        if(flight!=null)flight.end();
        if(lampFade!=null)lampFade.end();
        clearDrag();surface.onPause();
    }
}
