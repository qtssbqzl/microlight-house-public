package home.channel;

import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.os.*;
import java.util.concurrent.*;
import org.json.JSONObject;

public final class InboxService extends Service {
    static final String ALERTS="incoming-v1";
    private static final String LINK="connection-v1";
    private static final int LIVE=101, MESSAGE=102;
    // The service runs in the activity process. Never put pairing credentials in intents.
    static HomeChannel current;
    static HomeChannel[] choices;
    private static Inbox inbox;
    private static boolean visible;
    private static int epoch;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Runnable tick=this::poll;
    private NotificationManager manager;
    private boolean closed,running;
    private String lastStatus;
    private int failures;

    static void channels(Context c){
        NotificationManager m=c.getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel(LINK,"后台连接",NotificationManager.IMPORTANCE_LOW));
        m.createNotificationChannel(new NotificationChannel(ALERTS,"新消息提醒",NotificationManager.IMPORTANCE_HIGH));
    }
    static boolean restore(Context c){
        if(current!=null)return true;
        if(!LinkStore.enabled(c))return false;
        try{
            HomeChannel saved=LinkStore.load(c);
            choices=HomeChannel.pair(saved.pairing());current=saved;inbox=LinkStore.progress(c);epoch++;
            return true;
        }catch(Exception bad){LinkStore.clear(c);return false;}
    }
    static void enable(Context c,HomeChannel channel,HomeChannel[] routes,long cursor){
        channels(c);
        try{
            LinkStore.save(c,channel,cursor,0);
            c.startForegroundService(new Intent(c,InboxService.class));
        }catch(Exception e){if(channel.managed())LinkStore.pause(c);else LinkStore.clear(c);throw new IllegalStateException();}
        current=channel;choices=routes;inbox=new Inbox(cursor);epoch++;
    }
    static void switchTo(Context c,HomeChannel channel,HomeChannel[] routes){
        if(current!=null&&current.instance().equals(channel.instance())){
            try{LinkStore.save(c,channel,inbox.cursor(),inbox.count());}
            catch(Exception bad){disable(c);android.widget.Toast.makeText(c,"无法保存新线路，后台收信已关闭",0).show();return;}
            current=channel;choices=routes;epoch++;
        }
    }
    static void disable(Context c){
        if(current!=null&&current.managed())LinkStore.pause(c);
        else if(LinkStore.enabled(c))LinkStore.clear(c);
        current=null;choices=null;inbox=null;epoch++;
        c.getSystemService(NotificationManager.class).cancel(MESSAGE);
        c.stopService(new Intent(c,InboxService.class));
    }
    static void visibility(Context c,boolean front,long cursor){
        visible=front;epoch++;
        if(front&&current!=null){
            inbox.seen(cursor);LinkStore.checkpoint(c,inbox);
            c.getSystemService(NotificationManager.class).cancel(MESSAGE);
        }
    }
    static void rendered(Context c,ChatSource source,long cursor){
        if(visible&&source==current&&inbox!=null&&cursor>inbox.cursor()){
            inbox.seen(cursor);LinkStore.checkpoint(c,inbox);
        }
    }
    @Override public IBinder onBind(Intent i){return null;}
    private final android.net.ConnectivityManager.NetworkCallback network=new android.net.ConnectivityManager.NetworkCallback(){
        public void onAvailable(android.net.Network n){refresh();}
        public void onLost(android.net.Network n){refresh();}
        private void refresh(){main.post(()->{
            if(!closed&&!running&&current!=null){failures=0;main.removeCallbacks(tick);main.postDelayed(tick,350);}
        });}
    };
    @Override public void onCreate(){
        super.onCreate();channels(this);manager=getSystemService(NotificationManager.class);
        try{getSystemService(android.net.ConnectivityManager.class).registerDefaultNetworkCallback(network);}catch(RuntimeException ignored){}
    }
    private Notification.Builder notification(String channel,String title,String body){
        Intent open=new Intent(this,ChatLab.class).setAction("home.channel.OPEN_CHAT").addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return new Notification.Builder(this,channel).setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title).setContentText(body).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(PendingIntent.getActivity(this,0,open,PendingIntent.FLAG_IMMUTABLE));
    }
    private void status(String message){
        if(message.equals(lastStatus))return;
        Intent stop=new Intent(this,InboxService.class).setAction("stop");
        PendingIntent action=PendingIntent.getService(this,1,stop,PendingIntent.FLAG_IMMUTABLE);
        Notification n=notification(LINK,"微光小屋 · 后台收信",message).setOnlyAlertOnce(true).setOngoing(true)
            .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,"停止收信",action).build()).build();
        startForeground(LIVE,n);lastStatus=message;
    }
    @Override public int onStartCommand(Intent intent,int flags,int startId){
        if((intent!=null&&"stop".equals(intent.getAction()))||!restore(this)){
            disable(this);stopSelf();return START_NOT_STICKY;
        }
        status("已开启 · 仅在离开聊天时提醒");
        main.removeCallbacks(tick);main.post(tick);
        return current.pairing()==null?START_NOT_STICKY:START_STICKY;
    }
    private void poll(){
        if(closed||running||current==null)return;
        if(visible){status("正在聊天 · 已暂停后台轮询");main.postDelayed(tick,2000);return;}
        final HomeChannel channel=current;
        final int generation=epoch;
        final long after=inbox.cursor();
        running=true;
        worker.execute(()->{
            try{
                try{
                    JSONObject page=channel.poll(after);
                    new LocalHistory(getFilesDir(),channel.instance()).save(page);
                    main.post(()->finish(generation,page,null));
                }catch(HomeChannel.Failure stale){
                    if(stale.status!=410)throw stale;
                    long first=channel.before(1).getLong("earlierUnavailable");
                    if(first<=after)throw stale;
                    JSONObject page=channel.poll(first);
                    new LocalHistory(getFilesDir(),channel.instance()).save(page);
                    main.post(()->{
                        if(!closed&&generation==epoch&&!visible&&inbox!=null)inbox.seen(first);
                        finish(generation,page,null);
                    });
                }
            }catch(Exception ex){main.post(()->finish(generation,null,ex));}
        });
    }
    private void finish(int generation,JSONObject page,Exception error){
        running=false;
        if(closed||current==null)return;
        if(generation!=epoch||visible){main.post(tick);return;}
        int delay=4000;
        try{
            if(error!=null)throw error;
            try{LinkStore.refreshAddress(this,current);}catch(Exception ignored){}
            long previous=inbox.cursor();
            int count=inbox.accept(page);
            if(inbox.cursor()!=previous)LinkStore.checkpoint(this,inbox);
            if(count>0){
                Notification n=notification(ALERTS,"微光小屋 · 新消息","收到 "+count+" 条消息，点按查看")
                    .setCategory(Notification.CATEGORY_MESSAGE).setAutoCancel(true)
                    .setTimeoutAfter(86400000L).build();
                manager.notify(MESSAGE,n);
            }
            String state=page.optString("presence","");
            failures=0;
            status(current.label()+("offline".equals(state)?" · DSH 会话未加载":"paused".equals(state)?" · 通道已暂停":" · 等待新消息"));
            if(page.getBoolean("more"))delay=100;
        }catch(Exception e){
            int code=e instanceof HomeChannel.Failure?((HomeChannel.Failure)e).status:0;
            if(code==426){status("版本不兼容 · 请更新手机和电脑插件");main.postDelayed(tick,60000);return;}
            if(code==401||code==409||code==400||code==410||e instanceof javax.net.ssl.SSLException){
                status("连接需要核对 · 请打开聊天重新连接");
                main.postDelayed(tick,30000);return;
            }
            delay=Math.min(30000,2000<<Math.min(failures++,4));
            status("连接中断 · "+delay/1000+" 秒后重试");
        }
        main.postDelayed(tick,delay);
    }
    @Override public void onDestroy(){
        try{getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(network);}catch(RuntimeException ignored){}
        closed=true;main.removeCallbacksAndMessages(null);worker.shutdownNow();
        if(current==null)manager.cancel(MESSAGE);stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();
    }
}
