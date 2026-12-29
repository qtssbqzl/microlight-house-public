package home.channel;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Collections;
import org.json.JSONException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Only the visible room receives short-lived motion. Never acknowledge chat messages here. */
final class RoomLink {
    interface Screen {
        boolean ready();
        int zone();
        void play(String action,String reply,long validMs);
        void routine(JSONObject schedule);
        JSONObject scene()throws JSONException;
        void status(String text);
        void life(boolean ready);
    }
    private final String instance;
    private final Screen screen;
    private final Context context;
    private final SharedPreferences prefs;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Runnable tick=this::poll;
    private volatile int generation;
    private HomeChannel channel;
    private boolean active,busy,soon;
    private final RoomFeed feed;
    private final String key;
    private String playing;
    private long legacyUntil;
    RoomLink(Context context,String instance,Screen screen){
        this.context=context.getApplicationContext();this.instance=instance;this.screen=screen;
        prefs=context.getSharedPreferences("window-room",Context.MODE_PRIVATE);
        key="room.feed."+instance;
        String previous=prefs.getString(key,"");
        feed=new RoomFeed(previous.isEmpty()?prefs.getStringSet("motion."+instance,Collections.emptySet()):Collections.emptySet(),previous);
    }
    void resume(){
        active=true;generation++;
        if(instance==null)screen.status("本机预览");
        else{screen.status("正在连接");poll();}
    }
    void pause(){
        if(!active)return;
        active=false;generation++;ui.removeCallbacks(tick);soon=false;busy=false;
        finished("interrupted");
        // Best effort: withdraw the scene immediately, and send any last receipt.
        // Do not start a new connection on pause. A delayed close must not clear a newer view.
        if(instance!=null)try{
            JSONObject last=feed.request(new JSONObject().put("mode","hidden"));
            int token=generation;
            io.execute(()->{
                if(channel==null||generation!=token||SystemClock.elapsedRealtime()<legacyUntil)return;
                try{channel.room(last);}catch(Exception ignored){}
            });
        }catch(JSONException ignored){}
    }
    void close(){pause();io.shutdown();}
    void changed(){
        if(!active||instance==null)return;
        if(busy){soon=true;return;}
        schedule(60);
    }
    void stage(String result){
        if(playing==null)return;
        feed.record(playing,result);
        prefs.edit().putString(key,feed.save()).apply();changed();
    }
    void finished(String result){
        if(playing==null)return;
        feed.record(playing,result);playing=null;
        prefs.edit().putString(key,feed.save()).apply();
        changed();
    }
    private void schedule(long delay){
        ui.removeCallbacks(tick);
        if(active)ui.postDelayed(tick,soon?60:delay);
        soon=false;
    }
    private void poll(){
        if(!active||instance==null||busy)return;
        final JSONObject request;
        try{request=feed.request(screen.scene());}
        catch(JSONException malformed){schedule(3000);return;}
        int token=generation;
        busy=true;
        io.execute(()->{
            try{
                if(generation!=token)return;
                if(channel==null)channel=LinkStore.load(context);
                if(!instance.equals(channel.instance())){channel=null;throw new IllegalStateException();}
                long sent=SystemClock.elapsedRealtime();
                JSONObject response=null;
                if(sent>=legacyUntil){
                    try{response=channel.room(request);}
                    catch(HomeChannel.Failure failure){
                        if(failure.status!=404)throw failure;
                        legacyUntil=sent+30000;
                    }
                }
                final boolean modern=response!=null&&response.optInt("v")==1;
                boolean capable=modern&&response.optInt("life")==1;
                JSONArray actions=(modern?response:channel.room()).getJSONArray("actions");
                ui.post(()->{
                    if(!active||generation!=token)return;
                    if(modern)feed.accepted(request);
                    screen.life(capable);
                    screen.status(modern?"动作已连接":"仅接收动作 · 电脑端待更新");
                    if(screen.ready()&&playing==null){
                        JSONObject next=feed.select(actions,SystemClock.elapsedRealtime()-sent);
                        if(next!=null){
                            playing=next.optString("id");
                            prefs.edit().putString(key,feed.save()).apply();
                            soon=true;
                            if(next.optInt("zone",screen.zone())!=screen.zone())finished("interrupted");
                            else if("routine".equals(next.optString("action"))||"decorate".equals(next.optString("action")))screen.routine(next.optJSONObject("routine"));
                            else screen.play(next.optString("action"),next.optString("reply"),
                                next.optLong("remaining")-(SystemClock.elapsedRealtime()-sent));
                        }
                    }
                    busy=false;schedule(1800);
                });
            }catch(Exception e){
                channel=null;
                boolean old=e instanceof HomeChannel.Failure&&((HomeChannel.Failure)e).status==404;
                ui.post(()->{
                    if(!active||generation!=token)return;
                    screen.life(false);screen.status(old?"电脑端待更新":"离线预览");
                    busy=false;schedule(old?30000:6000);
                });
            }
        });
    }
}
