package home.channel;

import android.app.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import android.graphics.*;
import android.content.Intent;
import android.net.Uri;
import org.json.*;
import java.io.*;
import java.util.concurrent.*;

public final class ChatLab extends Activity {
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final ExecutorService thumbnails=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private int ink,green,muted;
    private ChatLook look;
    private LinearLayout feed,root,pages;
    private LinearLayout gestures;
    private TextView older,newer,backToLive;
    private boolean browsing;
    private long missing,liveAtEntry;
    private ScrollView scroll;
    private EditText draft;
    private TextView status,chip,send,mode;
    private ChatSource source;
    private LocalHistory history;
    private boolean loading;
    private final ExecutorService localReader=Executors.newSingleThreadExecutor();
    private final ExecutorService olderPages=Executors.newSingleThreadExecutor();
    private volatile int generation;
    private boolean filling;
    private long scan;
    private LocalHistory archive(ChatSource c){
        if(c instanceof LocalHistory)return (LocalHistory)c;
        return new LocalHistory(getFilesDir(),c instanceof DemoChat?"demo":((HomeChannel)c).instance());
    }
    private String lastChannel(){
        return getSharedPreferences("local-history",MODE_PRIVATE).getString("network",null);
    }
    private void restorePage(ChatSource c){
        loading=true;setBusy(true);
        LocalHistory store=history;
        io.execute(()->{
            try{
                JSONObject page=store.latest();
                JSONArray rows=page.getJSONArray("events");
                if(c instanceof DemoChat)((DemoChat)c).restore(store,page);
                ui.post(()->{
                    if(isDestroyed()||c!=source)return;
                    loading=false;setBusy(false);
                    archiveStatus.setText(rows.length()>0?"手机记录已载入 · 最新第 "+page.optLong("cursor")+" 条":"暂无手机记录");
                    if(rows.length()>0){
                        cursor=page.optLong("cursor");
                        roomBatch(rows);
                        for(int i=0;i<rows.length();i++)bubble(rows.optJSONObject(i));
                        glance(rows.optJSONObject(rows.length()-1));
                        seen=cursor;controls();if(inChat)down();
                        if(c instanceof HomeChannel)updateStatus("已载入手机记录 · 正在连接");
                    }else if(c instanceof LocalHistory)previewText.setText(lastPreview="手机还没有保存消息");
                    if(active)poll();
                });
            }catch(Exception failure){
                ui.post(()->{
                    if(isDestroyed()||c!=source)return;
                    archiveStatus.setText("手机记录读取失败");loading=false;setBusy(false);toast("读取手机记录失败，请检查存储空间");
                    if(c instanceof HomeChannel&&active)poll();
                });
            }
        });
    }
    // Walk backward from the live window, including gaps left by interrupted sync.
    private void backfill(HomeChannel c){
        if(filling||scan<0||cursor<1||!active||isDestroyed())return;
        filling=true;
        int version=generation;
        LocalHistory store=history;
        long start=scan==0?cursor+1:scan;
        olderPages.execute(()->{
            try{
                long next=store.fill(c,start);
                ui.post(()->{
                    if(generation!=version||isDestroyed())return;
                    scan=next;filling=false;
                    if(next<0){
                        archiveStatus.setText(next==-1?"聊天记录已存到手机 · 共 "+cursor+" 条":
                            "手机已保存第 "+(-next)+" 条以后的可用记录");
                    }else{
                        archiveStatus.setText("正在补存旧记录 · 已存 "+Math.max(0,cursor-next+1)+" 条");
                        ui.postDelayed(()->{if(generation==version&&source==c&&failures==0)backfill(c);},350);
                    }
                });
            }catch(Exception ex){
                ui.post(()->{if(generation==version){filling=false;archiveStatus.setText("旧记录补存暂停 · 连接恢复后重试");}});
            }
        });
    }
    private long cursor=-1;
    private int failures;
    private android.content.SharedPreferences sync;
    private boolean active,polling,busy,capturing;
    private Uri selected;
    private byte[] drawing;
    private JSONObject sticker;
    private String action;
    private JSONObject quoting;
    private TextView quoteBar;
    private void showQuote(){
        quoteBar.setVisibility(quoting==null?View.GONE:View.VISIBLE);
        quoteBar.setText(quoting==null?"":"×  引用 "+sender(quoting)+"  ·  "+LocalHistory.body(quoting));roomControls();
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private AlertDialog.Builder prompt(){
        return new AlertDialog.Builder(this){
            @Override public AlertDialog create(){
                AlertDialog dialog=super.create();
                android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
                bg.setCornerRadius(dp(24));bg.setColor(look.surface);
                dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.InsetDrawable(bg,dp(9)));
                dialog.getWindow().setDimAmount(.46f);
                dialog.setOnShowListener(d->{
                    for(int id:new int[]{-1,-2,-3}){
                        Button b=dialog.getButton(id);
                        if(b!=null)b.setTextColor(green);
                    }
                    enter(dialog.getWindow().getDecorView(),0,12);
                });
                return dialog;
            }
        };
    }
    private void enter(View view,int x,int y){
        view.animate().cancel();
        view.setTranslationX(0);view.setTranslationY(0);view.setAlpha(1);
        if(capturing||!android.animation.ValueAnimator.areAnimatorsEnabled())return;
        view.setAlpha(.25f);view.setTranslationX(dp(x));view.setTranslationY(dp(y));
        view.animate().alpha(1).translationX(0).translationY(0).setDuration(225)
            .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
    }
    private void wash(View view,int a,int b,int radius){
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,new int[]{a,b});
        bg.setCornerRadius(dp(radius));view.setBackground(bg);
    }
    private void feedback(View v){
        v.setForeground(new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf((green&0xffffff)|0x33000000),null,v.getBackground().getConstantState().newDrawable()));
    }
    private View glyph(int i){
        View icon=new View(this){
            final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            protected void onDraw(Canvas c){
                float scale=getWidth()/40f;c.scale(scale,scale);
                p.setColor(green);p.setStyle(Paint.Style.STROKE);p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);p.setStrokeWidth(1.8f);
                if(i==0){
                    c.drawRoundRect(9,10,31,30,4,4,p);c.drawCircle(16,16,2,p);
                    c.drawLines(new float[]{10,26,16,21,16,21,20,25,20,25,26,18,26,18,31,24},p);
                }else if(i==1){
                    c.drawLines(new float[]{16,26,16,13,16,13,29,10,29,10,29,23},p);
                    p.setStyle(Paint.Style.FILL);c.drawOval(9,23,17,30,p);c.drawOval(22,20,30,27,p);
                }else if(i==2){
                    c.drawCircle(20,20,11,p);c.drawPoint(16,17,p);c.drawPoint(24,17,p);
                    c.drawArc(15,18,25,25,15,150,false,p);
                }else if(i==3){
                    c.drawRoundRect(12,8,28,32,3,3,p);c.drawLine(8,20,32,20,p);
                    c.drawLine(18,27,22,27,p);
                }else if(i==4){
                    for(int j=0;j<3;j++){
                        float y=13+7*j,x=j==1?24:16;
                        c.drawLine(10,y,x-3,y,p);c.drawLine(x+3,y,30,y,p);c.drawCircle(x,y,2.6f,p);
                    }
                }else if(i==6){
                    for(int r=5;r<=15;r+=5)c.drawArc(20-r,28-r,20+r,28+r,225,90,false,p);
                    c.drawPoint(20,28,p);
                }else if(i==7){
                    c.drawCircle(20,14,5,p);c.drawArc(10,22,30,38,180,180,false,p);
                }else if(i==8){
                    c.drawCircle(18,18,8,p);c.drawLine(24,24,31,31,p);
                }else{
                    c.drawRoundRect(9,9,31,31,6,6,p);p.setStrokeWidth(3.4f);
                    c.drawPoint(15,15,p);c.drawPoint(25,25,p);c.drawPoint(20,20,p);
                }
            }
        };
        round(icon,look.tint,14);return icon;
    }
    private Dialog sheet(String title,LinearLayout body){
        Dialog dialog=new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel=box(false);panel.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        panel.setPadding(dp(14),dp(10),dp(14),dp(16));round(panel,look.surface,26);
        View grip=new View(this);round(grip,look.muted,3);grip.setAlpha(.4f);panel.addView(grip,dp(38),dp(4));
        LinearLayout header=box(true);
        TextView heading=label(title,19,ink);heading.setTypeface(Typeface.DEFAULT_BOLD);flex(header,heading);
        TextView close=button("×",false,v->dialog.dismiss());close.setContentDescription("关闭");close.setTextSize(22);
        close.setMinWidth(0);close.setMinHeight(0);close.setPadding(0,0,0,0);header.addView(close,dp(38),dp(38));
        gap(panel,12);panel.addView(header);gap(panel,10);
        ScrollView sc=new ScrollView(this){
            protected void onMeasure(int w,int h){
                int cap=(int)(getResources().getDisplayMetrics().heightPixels*.65f);
                if(MeasureSpec.getMode(h)==MeasureSpec.UNSPECIFIED)h=MeasureSpec.makeMeasureSpec(cap,MeasureSpec.AT_MOST);
                super.onMeasure(w,MeasureSpec.makeMeasureSpec(Math.min(cap,MeasureSpec.getSize(h)),MeasureSpec.AT_MOST));
            }
        };
        sc.addView(body,-1,-2);panel.addView(sc,-1,-2);
        dialog.setContentView(panel);dialog.setCanceledOnTouchOutside(true);
        Window window=dialog.getWindow();
        window.setGravity(Gravity.BOTTOM);window.setDimAmount(.46f);
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        WindowManager.LayoutParams params=window.getAttributes();params.y=dp(9);
        params.width=Math.min(dp(520),getResources().getDisplayMetrics().widthPixels-dp(18));
        params.height=-2;window.setAttributes(params);
        dialog.setOnShowListener(d->enter(panel,0,28));return dialog;
    }
    private void menu(String title,String[] items,android.content.DialogInterface.OnClickListener callback){
        LinearLayout body=box(false);Dialog dialog=sheet(title,body);
        boolean tools=title.equals("聊天工具");
        if(tools)recentStrip(body,dialog);
        LinearLayout row=null;
        for(int j=0;j<items.length;j++){
            final int index=j;
            boolean tile=tools&&j<3;
            if(!tile||j==0){row=box(true);body.addView(row,-1,-2);}
            LinearLayout item=box(!tile);
            item.setGravity(tile?Gravity.CENTER:Gravity.CENTER_VERTICAL);
            item.setPadding(dp(tile?2:10),dp(tile?12:7),dp(tile?2:8),dp(tile?10:7));
            round(item,look.paper,18);feedback(item);
            if(tools&&j<5)item.addView(glyph(j),dp(40),dp(40));
            TextView text=label(items[j],tile?14:15,ink);
            if(tile){text.setPadding(0,dp(7),0,0);item.addView(text,-2,-2);}
            else {flex(item,text);item.addView(label("›",19,green));}
            item.setOnClickListener(v->{dialog.dismiss();callback.onClick(dialog,index);});
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
            lp.setMargins(dp(3),dp(4),dp(3),dp(4));row.addView(item,lp);
        }
        dialog.show();
    }
    private LinearLayout box(boolean row){
        LinearLayout v=new LinearLayout(this);v.setOrientation(row?0:1);v.setGravity(Gravity.CENTER_VERTICAL);return v;
    }
    private void round(View v,int color,int radius){
        android.graphics.drawable.GradientDrawable d=new android.graphics.drawable.GradientDrawable();
        d.setColor(color);d.setCornerRadius(dp(radius));v.setBackground(d);
    }
    private TextView label(String s,int size,int color){
        TextView v=new TextView(this);v.setText(s);v.setTextColor(color);v.setTextSize(size);
        v.setPadding(dp(8),dp(5),dp(8),dp(5));return v;
    }
    private TextView button(String s,boolean fill,View.OnClickListener click){
        TextView v=label(s,15,fill?look.onAccent:green);v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(46));v.setMinWidth(dp(54));round(v,fill?green:look.tint,22);feedback(v);v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        v.setOnClickListener(click);return v;
    }
    private void flex(LinearLayout row,View v){row.addView(v,new LinearLayout.LayoutParams(0,-2,1));}
    private void toast(String msg){Toast.makeText(this,msg,Toast.LENGTH_SHORT).show();}
    private HomeChannel[] routes;
    public Object onRetainNonConfigurationInstance(){return new Object[]{source,routes,drawing};}
    private FrameLayout home;
    private final ExecutorService mediaSync=Executors.newSingleThreadExecutor();
    private TextView saveMedia;
    private volatile int batch;
    private boolean saving;
    private void mediaIdle(){
        saving=false;saveMedia.setText("保存全部附件");
    }
    private void saveAttachments(){
        if(saving){batch++;mediaIdle();toast("已停止，已保存的附件会保留");return;}
        if(loading)return;
        if(!(source instanceof HomeChannel)){toast("请先连接电脑");return;}
        if(scan>=0&&cursor>0){toast("请等旧记录补存完成再保存附件");return;}
        final LocalHistory store=history;
        final ChatSource channel=source;
        int token=++batch;saving=true;saveMedia.setText("正在检查附件 · 停止");
        mediaSync.execute(()->{
            try{
                try{store.saveStickers(channel.stickers());}catch(Exception ignored){/* Retain the last local list. */}
                java.util.Map<String,Long> items=store.missingMedia();
                long size=0;
                for(long bytes:items.values())size+=bytes;
                String amount=android.text.format.Formatter.formatFileSize(this,size);
                ui.post(()->{
                    if(token!=batch||isDestroyed())return;
                    mediaIdle();
                    if(items.isEmpty()){toast("手机记录里的附件都已保存");return;}
                    prompt().setTitle("保存全部附件")
                        .setMessage("本次还需下载 "+items.size()+" 个附件，约 "+amount+"。将使用当前网络，保存在应用内。可随时停止，下次只补缺少的。")
                        .setNegativeButton("取消",null).setPositiveButton("开始保存",(d,w)->{
                            if(token!=batch||isDestroyed())return;
                            saving=true;saveMedia.setText("正在保存 · 停止");
                            mediaSync.execute(()->{
                                int done=0,failed=0;
                                for(String id:items.keySet()){
                                    if(batch!=token)return;
                                    try{store.pin(channel,id);}catch(Exception failure){failed++;}
                                    int step=++done;
                                    ui.post(()->{if(batch==token)saveMedia.setText("已处理 "+step+" / "+items.size()+" · 停止");});
                                    if(failed>=3)break;
                                }
                                int remaining=items.size()-done+failed;
                                ui.post(()->{
                                    if(batch!=token)return;
                                    mediaIdle();toast(remaining==0?"附件已保存，可离线查看":"还有 "+remaining+" 个附件未保存，请检查网络和空间后重试");
                                });
                            });
                        }).show();
                });
            }catch(Exception failure){ui.post(()->{if(batch==token){mediaIdle();toast("无法读取附件列表");}});}
        });
    }
    private TextView archiveStatus,shortStatus,previewText,homeState,badge;
    private boolean inChat,opened;
    private String lastPreview;
    private long seen=-1;
    private int waiting;
    private void gap(LinearLayout parent,int h){parent.addView(new View(this),-1,dp(h));}
    private TextView line(String s,int size,int color){
        TextView v=label(s,size,color);v.setSingleLine();v.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return v;
    }
    private LinearLayout shortcut(String symbol,String name,String sub,View.OnClickListener click){
        LinearLayout card=box(false);card.setPadding(dp(10),dp(9),dp(10),dp(12));
        wash(card,look.surface,look.tint,23);feedback(card);card.setOnClickListener(click);
        View icon=glyph(symbol.equals("♡")?3:2);
        LinearLayout.LayoutParams spec=new LinearLayout.LayoutParams(dp(42),dp(42));
        spec.setMargins(dp(7),dp(6),0,dp(5));card.addView(icon,spec);
        TextView title=line(name,17,ink);title.setTypeface(Typeface.DEFAULT_BOLD);card.addView(title);
        card.addView(line(sub,12,muted));
        return card;
    }
    private LinearLayout roomEntry(){
        LinearLayout card=box(true),info=box(false);
        wash(card,look.surface,look.tint,22);card.setPadding(dp(14),dp(9),dp(14),dp(9));
        View cabin=new View(this){
            final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c){
                c.scale(getWidth()/64f,getHeight()/64f);
                p.setColor(look.dark?0xff485777:0xffbadddf);c.drawCircle(32,32,31,p);
                p.setColor(0xffffedc7);c.drawRoundRect(13,26,50,51,4,4,p);
                p.setColor(0xff996651);c.drawRoundRect(20,35,30,51,3,3,p);
                p.setColor(0xff6997a6);c.drawRoundRect(35,34,45,44,2,2,p);
                p.setColor(0xffffefcf);c.drawRect(39,34,41,44,p);c.drawRect(35,38,45,40,p);
                p.setColor(0xffcd775d);Path roof=new Path();roof.moveTo(8,29);roof.lineTo(31,10);
                roof.lineTo(55,29);roof.close();c.drawPath(roof,p);
                p.setColor(0xffffdc80);c.drawCircle(49,14,4.5f,p);
                p.setColor(0xff4f9785);c.drawCircle(49,46,7,p);c.drawCircle(55,49,4,p);
            }
        };
        card.addView(cabin,dp(58),dp(58));card.addView(new View(this),dp(5),1);
        TextView title=line("窗边小屋",17,ink);title.setTypeface(Typeface.DEFAULT_BOLD);info.addView(title);
        info.addView(line("双人 3D  ·  边玩边聊",13,muted));flex(card,info);
        card.addView(label("›",24,muted));feedback(card);
        card.setOnClickListener(v->openRoom(null));
        return card;
    }
    private FrameLayout screens;
    private RoomPage room;
    private final RoomTimeline liveMessages=new RoomTimeline();
    private void openRoom(Bundle restored){
        if(room!=null||capturing)return;
        String instance=source instanceof HomeChannel?((HomeChannel)source).instance():null;
        RoomChat chat=new RoomChat(this,look,liveMessages,draft);
        room=new RoomPage(this,restored,instance,look,chat);
        home.setVisibility(View.GONE);root.setVisibility(View.GONE);
        screens.addView(room.view(),-1,-1);
        roomControls();roomRead();roomState();
        room.applyOrientation();
        if(active)room.resume();
    }
    void closeRoom(){
        if(room==null)return;
        RoomPage old=room;room=null;
        old.close();screens.removeView(old.view());
        getWindow().setStatusBarColor(look.paper);getWindow().setNavigationBarColor(look.paper);
        getWindow().getDecorView().setSystemUiVisibility(look.dark?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        opened=false;navigate(false);
        old.restoreOrientation();
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration config){
        super.onConfigurationChanged(config);
        if(room!=null)room.configurationChanged();
        if(playGrid!=null&&playGrid.getParent() instanceof ScrollView){
            ScrollView scroller=(ScrollView)playGrid.getParent();
            scroller.getLayoutParams().height=Math.min(dp(280),getResources().getDisplayMetrics().heightPixels/3);
            scroller.requestLayout();
        }
    }
    void roomRead(){
        if(room==null||!room.chat.reading())return;
        seen=Math.max(seen,cursor);
        if(waiting!=0){waiting=0;countBadge();roomState();}
    }
    private void roomState(){
        if(room!=null)room.chat.state(shortStatus.getText().toString(),waiting);
    }
    private void roomControls(){
        if(room!=null)room.chat.controls(busy,source instanceof LocalHistory,
            quoting==null?"":quoteBar.getText().toString(),
            chip.getVisibility()==View.VISIBLE?chip.getText().toString():"");
    }
    private void roomBatch(JSONArray events){
        if(events.length()==0)return;
        liveMessages.accept(events);
        if(room!=null)room.chat.sync(false);
    }
    void roomCancel(boolean reply){
        if(!busy)(reply?quoteBar:chip).performClick();
    }
    void roomInvitation(String title){
        if(room==null||busy)return;
        if(action!=null||selected!=null||sticker!=null||drawing!=null){toast("先发出或取消已选内容");return;}
        chooseGesture("小屋邀请·"+title);room.chat.openComposer();
        toast("邀请已放入聊天，点发送后才会送达");
    }
    void roomSend(){
        if(busy||room==null)return;
        if(source instanceof LocalHistory){closeRoom();settings();return;}
        send();
    }
    void roomReply(JSONObject e){
        if(busy||room==null)return;
        quoting=e;showQuote();draft.requestFocus();
        draft.post(()->{if(room!=null&&draft.hasFocus())getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(draft,0);});
    }
    void roomTools(){
        if(room==null||busy)return;
        menu("聊天工具",new String[]{"选择图片","选择音频","收藏的表情","双人动作与邀请","双人小游戏"},(d,i)->{
            if(i<3)attachmentTool(i);
            else if(i==4&&room!=null){
                String[] games={"五子棋","重力四连","反井棋","井字棋","猜拳","掷骰子"};
                menu("双人小游戏",games,(dialog,k)->{if(room!=null){room.chat.openComposer();startPlay(games[k]);}});
            }else if(room!=null)room.duoMenu();
        });
    }
    private void attachmentTool(int i){
        if(i==2)shelf();
        else if(i<2)startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE,i==0).setType(i==0?"image/*":"audio/*"),10);
    }
    void roomText(JSONObject event,String caption){
        if(room==null)return;
        String game=event.optString("action","");
        if(Play.board(Play.name(game))){room.chat.openComposer();
            if(Play.invitation(game))startPlay(Play.name(game));else board(game,"user".equals(event.optString("kind")));
            return;
        }
        TextView t=label(caption,look.font,ink);t.setTextIsSelectable(true);
        LinearLayout container=box(false);container.addView(t);
        Dialog dialog=sheet(sender(event),container);
        container.addView(button("引用回复",false,v->{dialog.dismiss();roomReply(event);}),-1,-2);
        dialog.show();
    }
    void roomImage(ImageView view,TextView hint,JSONObject attachment){
        if(isDestroyed()||room==null||!view.isAttachedToWindow())return;
        ChatSource current=source;LocalHistory store=history;
        (current instanceof HomeChannel?thumbnails:io).execute(()->{
            if(!view.isAttachedToWindow())return;
            try{
                Bitmap b=thumbnail(store.fetch(current,attachment.getString("id")),192);
                ui.post(()->{
                    if(view.isAttachedToWindow()&&current==source){view.setImageBitmap(b);hint.setVisibility(View.GONE);}
                });
            }catch(Exception ignored){} // The tappable label stays available for manual retry.
        });
    }
    void roomMedia(JSONObject a){
        if(room==null||busy)return;
        if(!"voice".equals(a.optString("kind"))){preview(a);return;}
        LinearLayout body=box(false);new VoiceRow(body,a,null);
        sheet("语音",body).show();
    }
    private View onlineDot;
    private TextView homeLink(LinearLayout list,int icon,String title,String summary,View.OnClickListener click){
        if(list.getChildCount()>0){
            View divider=new View(this);divider.setBackgroundColor(look.tint);
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,1);p.leftMargin=dp(56);list.addView(divider,p);
        }
        LinearLayout row=box(true),text=box(false);row.setPadding(dp(8),dp(8),0,dp(8));
        row.addView(glyph(icon),dp(38),dp(38));text.addView(line(title,16,ink));
        TextView caption=line(summary,12,muted);caption.setPadding(dp(8),0,0,dp(3));text.addView(caption);
        flex(row,text);row.addView(label("›",22,muted));round(row,look.surface,18);
        feedback(row);row.setOnClickListener(click);list.addView(row,-1,-2);return caption;
    }
    private void makeHome(){
        home=new FrameLayout(this);wash(home,look.mine,look.paper,0);
        ImageView wall=new ImageView(this);look.applyWall(wall,ChatLook.HOME);home.addView(wall,-1,-1);
        ScrollView pane=new ScrollView(this);pane.setVerticalScrollBarEnabled(false);home.addView(pane,-1,-1);
        LinearLayout stack=box(false);stack.setGravity(Gravity.TOP);pane.addView(stack);
        stack.setPadding(dp(18),dp(18),dp(18),dp(26));
        FrameLayout hero=new FrameLayout(this);wash(hero,look.surface&0xeaffffff,look.paper&0xdfffffff,30);hero.setElevation(dp(2));hero.setClipToOutline(true);
        hero.addView(new View(this){
            protected void onDraw(Canvas c){
                float w=getWidth(),h=getHeight();
                Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
                for(int layer=0;look.prefs.getBoolean("waves",true)&&layer<2;layer++){
                    p.setColor(layer==0?look.tint:look.mine);p.setAlpha(layer==0?155:180);
                    Path wave=new Path();float y=h*(layer==0?.64f:.79f);
                    wave.moveTo(0,y);wave.cubicTo(w*.33f,y+(layer==0?1:-1)*h*.34f,w*.66f,y-(layer==0?1:-1)*h*.34f,w,y);
                    wave.lineTo(w,h);wave.lineTo(0,h);wave.close();c.drawPath(wave,p);
                }
                p.setColor(green);p.setAlpha(75);
                for(float[] star:new float[][]{{.19f,.27f,6},{.78f,.19f,4},{.83f,.42f,8},{.23f,.53f,3}}){
                    float x=w*star[0],y=h*star[1],r=dp((int)star[2]);
                    Path s=new Path();s.moveTo(x,y-r);s.quadTo(x,y,x+r,y);s.quadTo(x,y,x,y+r);
                    s.quadTo(x,y,x-r,y);s.quadTo(x,y,x,y-r);c.drawPath(s,p);
                }
            }
        },-1,-1);
        LinearLayout profile=box(false);profile.setGravity(Gravity.CENTER);profile.setPadding(dp(12),dp(24),dp(12),dp(19));
        FrameLayout frame=new FrameLayout(this);round(frame,look.surface,56);frame.setElevation(dp(3));
        View avatar=look.avatar(false);if(avatar instanceof TextView)((TextView)avatar).setTextSize(36);
        frame.addView(avatar,new FrameLayout.LayoutParams(dp(90),dp(90),Gravity.CENTER));
        onlineDot=new View(this);onlineDot.setElevation(dp(3));round(onlineDot,muted,10);
        FrameLayout.LayoutParams dot=new FrameLayout.LayoutParams(dp(14),dp(14),Gravity.BOTTOM|Gravity.RIGHT);
        dot.setMargins(0,0,dp(13),dp(10));frame.addView(onlineDot,dot);
        frame.setOnClickListener(v->profiles());profile.addView(frame,dp(100),dp(100));
        gap(profile,8);
        TextView peer=line(look.peer,25,ink);peer.setTypeface(Typeface.DEFAULT_BOLD);profile.addView(peer);
        homeState=line("",14,green);profile.addView(homeState);
        signature=line("",13,muted);signature.setMaxLines(2);profile.addView(signature);
        hero.addView(profile,-1,-2);
        View find=glyph(8);find.setContentDescription("搜索聊天记录");find.setOnClickListener(v->search());
        FrameLayout.LayoutParams fp=new FrameLayout.LayoutParams(dp(42),dp(42),Gravity.TOP|Gravity.RIGHT);
        fp.setMargins(0,dp(12),dp(12),0);hero.addView(find,fp);stack.addView(hero,-1,-2);gap(stack,14);
        LinearLayout entry=box(true),description=box(false);
        entry.setPadding(dp(12),dp(14),dp(14),dp(14));wash(entry,green,look.blend(green,look.dark?Color.WHITE:Color.BLACK,.10f),25);feedback(entry);entry.setElevation(dp(3));
        TextView title=line("和"+look.peer+"聊天",19,look.onAccent);title.setTypeface(Typeface.DEFAULT_BOLD);
        description.addView(title);previewText=line("",14,look.onAccent);description.addView(previewText);
        flex(entry,description);badge=label("",13,green);round(badge,look.surface,16);entry.addView(badge);
        entry.addView(label("›",29,look.onAccent));entry.setOnClickListener(v->navigate(true));
        stack.addView(entry);gap(stack,14);
        stack.addView(roomEntry(),-1,-2);gap(stack,12);
        LinearLayout tools=box(true);
        flex(tools,shortcut("♡","收藏夹","两个人的珍藏",v->favorites(0)));
        tools.addView(new View(this),dp(12),1);
        flex(tools,shortcut("☺","表情册","查看和整理表情",v->shelf()));
        stack.addView(tools);gap(stack,14);
        LinearLayout links=box(false);links.setPadding(dp(8),dp(5),dp(8),dp(8));round(links,look.surface,24);
        homeLink(links,7,"两个人的生活册","动态  ·  相册  ·  纪念日",v->showLife("post",0));
        homeLink(links,4,"外观",ChatLook.themes[look.theme]+"  ·  "+ChatLook.bubbles[look.shape],v->appearance());
        mode=homeLink(links,6,"连接与通知","连接电脑",v->settings());
        homeLink(links,6,"数据与设备","备份恢复  ·  诊断  ·  版本",v->maintenance());
        homeLink(links,7,"双方资料",look.peer+"  ·  "+look.self,v->profiles());
        stack.addView(links);gap(stack,12);
        LinearLayout extra=box(false);round(extra,look.surface,20);extra.setPadding(dp(12),dp(10),dp(12),dp(12));
        TextView toggle=button("同步详情与离线工具  ﹀",false,v->{
            boolean open=extra.getVisibility()!=View.VISIBLE;
            extra.setVisibility(open?View.VISIBLE:View.GONE);
            ((TextView)v).setText(open?"收起详情  ︿":"同步详情与离线工具  ﹀");
            if(open){enter(extra,0,8);pane.post(()->pane.smoothScrollTo(0,stack.getHeight()));}
        });
        stack.addView(toggle,-1,-2);gap(stack,6);stack.addView(extra);extra.setVisibility(View.GONE);
        status=label("",13,muted);status.setOnClickListener(v->{if(!busy&&source instanceof HomeChannel)poll();});
        extra.addView(status);archiveStatus=label("",13,muted);extra.addView(archiveStatus);
        saveMedia=button("保存全部附件",false,v->saveAttachments());extra.addView(saveMedia,-1,-2);gap(extra,6);

        extra.addView(button("通知与后台自检",false,v->checkAlerts()),-1,-2);gap(extra,6);
        extra.addView(button("离线媒体工具",false,v->startActivity(new Intent(this,MediaLab.class))),-1,-2);
    }
    private void updateStatus(String detail){
        round(onlineDot,source instanceof HomeChannel&&detail.endsWith("已同步")?0xff52c995:0xffefb561,10);
        status.setText(detail);
        if(source instanceof LocalHistory){
            homeState.setText("离线浏览 · 手机记录");shortStatus.setText("离线浏览");roomState();return;
        }
        boolean demo=source instanceof DemoChat;
        String brief=demo?"本机演示":detail.endsWith("已同步")?"已同步":detail.contains("正在补收")?"正在补收":
            detail.contains("正在连接")||detail.contains("正在同步")?"正在连接":detail.contains("重试")?"正在重连":"请检查连接";
        homeState.setText(demo?"本机演示 · 未连接电脑":brief);
        shortStatus.setText(demo?"本机演示":brief);roomState();
    }
    private void presence(String state){
        String label;
        switch(state){
            case "voice":label="正在准备语音";break;
            case "image":label="正在画图";break;
            case "creating":label="正在准备语音和图片";break;
            case "busy":label="正在忙";break;
            case "waiting":case "idle":label="安静等你";break;
            case "sleep":label="正在休息";break;
            case "quiet":label="静默时段";break;
            case "queued":label="有消息待处理";break;
            case "offline":label="DSH 会话未加载";break;
            case "paused":label="通道已暂停";break;
            case "available":label="会话已连接";break;
            default:return;
        }
        homeState.setText(label);
        shortStatus.setText(label);roomState();
    }
    private void glance(JSONObject e){
        String text=e.optString("text","").trim();
        if("惊喜卡".equals(Play.name(e.optString("action",""))))text="[惊喜卡]";
        if(text.isEmpty())text=Play.invitation(e.optString("action",""))?"[游戏邀请] "+Play.name(e.optString("action")):Play.name(e.optString("action",""));
        if(text.isEmpty()&&e.has("attachment")){
            String kind=e.optJSONObject("attachment").optString("kind");
            text="voice".equals(kind)?"[语音]":"sticker".equals(kind)?"[表情]":"[图片]";
        }
        lastPreview=("user".equals(e.optString("kind"))?look.self:look.peer)+"  ·  "+text;
        if(!hasDraft())previewText.setText(lastPreview);
    }
    private void countBadge(){
        badge.setText(waiting>99?"99+":String.valueOf(waiting));badge.setVisibility(waiting>0?View.VISIBLE:View.GONE);
    }
    private boolean hasDraft(){return quoting!=null||draft.length()>0||action!=null||selected!=null||sticker!=null;}
    private void navigate(boolean chat){
        if(capturing)return;
        if(room!=null)closeRoom();
        inChat=chat;
        if(!chat){
            stopVoice();gestures.setVisibility(View.GONE);draft.clearFocus();
            getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(draft.getWindowToken(),0);
            previewText.setText(hasDraft()?"[草稿]  "+(draft.length()>0?draft.getText():quoting!=null?quoteBar.getText():chip.getText()):lastPreview);
        }
        home.setVisibility(chat?View.GONE:View.VISIBLE);root.setVisibility(chat?View.VISIBLE:View.GONE);
        enter(chat?root:home,chat?22:-16,0);
        if(chat){
            if(!opened||waiting>0&&!browsing)down();
            opened=true;waiting=0;seen=cursor;countBadge();
        }
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);receiveShare(intent);
        if("home.channel.OPEN_CHAT".equals(intent.getAction()))navigate(true);
    }
    protected void onCreate(Bundle saved){
        look=new ChatLook(this);
        if(look.dark)setTheme(android.R.style.Theme_Material_NoActionBar);
        super.onCreate(saved);ink=look.ink;green=look.accent;muted=look.muted;
        getWindow().setStatusBarColor(look.paper);getWindow().setNavigationBarColor(look.paper);
        getWindow().getDecorView().setSystemUiVisibility(look.dark?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        Object[] retained=(Object[])getLastNonConfigurationInstance();
        if(retained!=null){source=(ChatSource)retained[0];routes=(HomeChannel[])retained[1];}
        if(source==null&&InboxService.current==null&&LinkStore.enabled(this)){
            if(InboxService.restore(this)){
                try{startForegroundService(new Intent(this,InboxService.class));}
                catch(RuntimeException bad){InboxService.disable(this);toast("请重新开启后台收信");}
            }else toast("无法恢复上次配对，请重新连接");
        }
        if(source==null&&InboxService.current==null&&LinkStore.saved(this)&&!getSharedPreferences("local-history",MODE_PRIVATE).getBoolean("demo",false)){
            try{
                HomeChannel stored=LinkStore.load(this);
                routes=HomeChannel.pair(stored.pairing());source=stored;
            }catch(Exception ex){toast("请重新配对手机");}
        }
        if(source==null&&InboxService.current!=null){source=InboxService.current;routes=InboxService.choices;}
        if(source==null){
            String id=lastChannel();
            source=id==null||getSharedPreferences("local-history",MODE_PRIVATE).getBoolean("demo",false)
                ?new DemoChat():new LocalHistory(getFilesDir(),id);
        }
        root=box(false);root.setPadding(dp(10),dp(8),dp(10),dp(10));wash(root,look.paper,look.tint,0);
        LinearLayout top=box(true),head=box(false);
        TextView back=button("‹",false,v->navigate(false));back.setTextSize(27);back.setContentDescription("返回小屋");
        back.setMinWidth(dp(42));back.setBackground(null);top.addView(back);
        View profile=look.avatar(false);profile.setOnClickListener(v->profiles());
        top.addView(profile,dp(42),dp(42));
        TextView title=line(look.peer,18,ink);title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(10),0,dp(6),0);head.addView(title);
        shortStatus=line("",12,muted);shortStatus.setPadding(dp(10),dp(2),dp(4),0);
        head.addView(shortStatus);head.setOnClickListener(v->navigate(false));flex(top,head);
        TextView more=button("•••",false,v->menu("聊天设置",
            new String[]{"两个人的收藏夹","外观","连接与通知","返回小屋","搜索聊天记录","双方资料"},(d,i)->{
                if(i==0)favorites(0);if(i==1)appearance();if(i==2)settings();if(i==3)navigate(false);if(i==4)search();if(i==5)profiles();
            }));
        top.setPadding(0,0,0,dp(7));more.setBackground(null);more.setContentDescription("聊天设置");top.addView(more);root.addView(top);
        pages=box(true);
        older=button("‹ 更早",false,v->page(-1));
        newer=button("之后 ›",false,v->page(1));
        backToLive=button("回到最新",true,v->page(0));
        flex(pages,older);
        LinearLayout.LayoutParams center=new LinearLayout.LayoutParams(0,-2,1.4f);
        center.setMargins(dp(6),0,dp(6),0);pages.addView(backToLive,center);
        flex(pages,newer);root.addView(pages);
        scroll=new ScrollView(this);scroll.setVerticalScrollBarEnabled(false);feed=box(false);scroll.addView(feed,-1,-2);
        configureCapture();
        FrameLayout conversation=new FrameLayout(this);
        ImageView wallpaper=new ImageView(this);conversation.addView(wallpaper,-1,-1);
        conversation.addView(scroll,-1,-1);root.addView(conversation,new LinearLayout.LayoutParams(-1,0,1));
        look.applyWall(wallpaper);
        gestures=box(false);round(gestures,look.surface,24);gestures.setPadding(dp(6),dp(6),dp(6),dp(6));gestures.setVisibility(View.GONE);
        tabRow=box(true);gestures.addView(tabRow,-1,-2);
        String[] tabNames={"碰一碰","礼物","留一张","游戏"};
        for(int i=0;i<4;i++){
            final int t=i;TextView b=button(tabNames[i],false,v->showTab(t));
            b.setTextSize(14);b.setMinHeight(dp(40));flex(tabRow,b);
        }
        ScrollView tray=new ScrollView(this);
        playGrid=box(false);tray.addView(playGrid);
        gestures.addView(tray,-1,Math.min(dp(280),getResources().getDisplayMetrics().heightPixels/3));
        showTab(0);root.addView(gestures,-1,-2);gap(root,5);
        sending=line("",13,green);sending.setVisibility(View.GONE);sending.setOnClickListener(v->sendList());root.addView(sending);
        quoteBar=line("",14,green);round(quoteBar,look.tint,12);
        quoteBar.setOnClickListener(v->{if(!busy){quoting=null;showQuote();}});
        root.addView(quoteBar,-1,dp(42));
        chip=label("",14,green);chip.setOnClickListener(v->{if(!busy)clearSelection();});root.addView(chip);
        LinearLayout bar=box(true);bar.setPadding(dp(4),dp(5),dp(4),dp(5));round(bar,look.surface,28);bar.setElevation(dp(3));
        TextView plus=button("＋",false,v->options());plus.setTextSize(21);plus.setMinWidth(dp(44));plus.setContentDescription("聊天工具");bar.addView(plus);
        TextView interact=button("♡",false,v->toggleGestures());
        interact.setTextSize(22);interact.setBackground(null);interact.setContentDescription("互动动作");interact.setMinWidth(dp(44));
        bar.addView(new View(this),dp(4),1);bar.addView(interact);
        draft=new EditText(this){
            public boolean onTextContextMenuItem(int id){
                if(id==android.R.id.paste&&pasteImages())return true;
                return super.onTextContextMenuItem(id);
            }
        };draft.setHint("写点什么…");draft.setTextColor(ink);draft.setHintTextColor(muted);
        draft.setTextSize(16);draft.setMaxLines(4);draft.setBackground(null);draft.setPadding(dp(10),0,dp(8),0);
        flex(bar,draft);send=button("发送",true,v->send());bar.addView(send);root.addView(bar);
        makeHome();
        screens=new FrameLayout(this);screens.addView(home,-1,-1);screens.addView(root,-1,-1);
        setContentView(screens);reset(source);
        if(saved!=null)importKey=saved.getString("importKey");
        if(saved!=null&&getLastNonConfigurationInstance()!=null){
            drawing=(byte[])retained[2];
            draft.setText(saved.getString("draft",""));selected=saved.getParcelable("selected");if(saved.containsKey("picks"))picks.addAll(saved.getParcelableArrayList("picks"));action=saved.getString("action");

            try{if(saved.containsKey("quote"))quoting=new JSONObject(saved.getString("quote"));showQuote();}catch(JSONException ignored){}
            try{if(saved.containsKey("sticker"))sticker=new JSONObject(saved.getString("sticker"));}catch(JSONException ignored){}
            selection();
        }
        navigate(saved!=null?saved.getBoolean("chat"):"home.channel.OPEN_CHAT".equals(getIntent().getAction()));
        if(saved==null&&source instanceof DemoChat&&lastChannel()==null&&!getSharedPreferences("welcome",0).getBoolean("seen",false)&&Intent.ACTION_MAIN.equals(getIntent().getAction()))welcome();
        if(saved==null)receiveShare(getIntent());
        if(saved!=null&&saved.containsKey("room")&&history.key.equals(saved.getString("roomChannel")))openRoom(saved.getBundle("room"));
    }
    protected void onSaveInstanceState(Bundle b){
        super.onSaveInstanceState(b);b.putBoolean("chat",inChat);
        if(room!=null){
            Bundle savedRoom=new Bundle();room.save(savedRoom);
            b.putBundle("room",savedRoom);b.putString("roomChannel",history.key);
        }
        b.putString("draft",draft.getText().toString());b.putParcelable("selected",selected);b.putParcelableArrayList("picks",picks);b.putString("action",action);

        b.putString("importKey",importKey);
        if(quoting!=null)b.putString("quote",quoting.toString());
        if(sticker!=null)b.putString("sticker",sticker.toString());
    }
    private void saveDraft(){
        if(history==null)return;
        String text=draft.getText().toString();
        android.content.SharedPreferences.Editor editor=getSharedPreferences("drafts",MODE_PRIVATE).edit();
        if(text.isEmpty())editor.remove(history.key);else editor.putString(history.key,text);
        editor.apply();
    }
    private void reset(ChatSource next){
        if(room!=null)closeRoom();
        liveMessages.clear();saveDraft();
        gestures.setVisibility(View.GONE);
        if(InboxService.current!=null&&InboxService.current!=next)InboxService.disable(this);
        boolean same=history!=null&&history.key.equals(archive(next).key);
        String unsent=getSharedPreferences("drafts",MODE_PRIVATE).getString(archive(next).key,"");
        stopVoice();source=next;cursor=-1;failures=0;browsing=false;missing=0;pages.setVisibility(View.GONE);feed.removeAllViews();draft.setText(unsent);draft.setSelection(draft.length());clearSelection();if(!same)quoting=null;showQuote();
        boolean demo=next instanceof DemoChat;
        waiting=0;seen=-1;opened=false;countBadge();lastPreview="从一句你好开始";previewText.setText(lastPreview);
        batch++;mediaIdle();saveMedia.setVisibility(next instanceof HomeChannel?View.VISIBLE:View.GONE);
        generation++;scan=0;filling=false;history=archive(next);bufferedSeq.clear();lifeFilter="";loadLife();refreshOutbox();
        archiveStatus.setText("正在读取手机记录…");
        android.content.SharedPreferences.Editor local=getSharedPreferences("local-history",MODE_PRIVATE).edit().putBoolean("demo",demo);
        if(!demo)local.putString("network",history.key);
        local.apply();
        sync=next instanceof HomeChannel?getSharedPreferences("sync-"+history.key,MODE_PRIVATE):null;
        updateStatus(demo?"本机演示 · 模拟回传":next instanceof LocalHistory?"已保留聊天记录 · 配对后继续收发":((HomeChannel)next).label()+" · 正在连接");
        mode.setText(next instanceof HomeChannel?((HomeChannel)next).label():"连接电脑");
        View note=new View(this);
        note.setVisibility(View.GONE);feed.addView(note);
        restorePage(next);
    }
    private void appearance(){
        if(!busy&&!capturing)startActivityForResult(new Intent(this,LookPage.class),82);
    }
    private void profiles(){
        if(busy||capturing)return;
        menu("双方资料",new String[]{"双方昵称",look.peer+"的头像",look.self+"的头像"},(d,i)->{
            if(i==0){names();return;}
            int code=i==1?ChatLook.PEER:ChatLook.SELF;
            menu("更换头像",new String[]{"从手机选择图片","恢复默认"},(dlg,n)->{
                if(n==0)startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),code);
                else{look.clear(code);recreate();}
            });
        });
    }
    private void names(){
        LinearLayout col=box(false);col.setPadding(dp(18),dp(6),dp(18),0);
        EditText peer=new EditText(this),me=new EditText(this);
        peer.setSingleLine();peer.setText(look.peer);me.setSingleLine();me.setText(look.self);
        col.addView(label("对方昵称",13,muted));col.addView(peer,-1,-2);
        col.addView(label("我的昵称",13,muted));col.addView(me,-1,-2);

        col.addView(label("只在这台手机上显示，不改动角色资料。",13,muted));
        prompt().setTitle("聊天资料").setView(col).setNegativeButton("取消",null)
            .setPositiveButton("保存",(d,i)->{
                String a=peer.getText().toString().trim(),b=me.getText().toString().trim();
                if(a.isEmpty()||b.isEmpty()||a.length()>24||b.length()>24){toast("昵称需为 1–24 字");return;}
                look.prefs.edit().putString("peer",a).putString("self",b).apply();
                recreate();
            }).show();
    }
    private void welcome(){
        LinearLayout page=box(false);Dialog dlg=sheet("欢迎来到微光小屋",page);
        String[] topics={"01   选择一个陪伴会话","02   让手机和电脑连在一起","03   绑定新手机"};
        String[] notes={"在 DSH 侧栏打开微光小屋，选择使用「私人陪伴」预设的主会话，点「绑定并启用」。资料目录自动准备。",
            "首次启用后，从托盘退出并重开 DSH，打开该会话。在插件的手机连接页添加自己的热点或其他可信网络。",
            "电脑点配对新手机，复制一次性配对串，到这里粘贴。已有聊天和资料由原会话继续提供。"};
        for(int i=0;i<3;i++){page.addView(label(topics[i],17,green));page.addView(label(notes[i],14,muted));gap(page,10);}
        page.addView(button("粘贴配对串",true,v->{dlg.dismiss();pair();}));
        page.addView(button("从手机备份恢复",false,v->{dlg.dismiss();backupPicker(true);}));
        page.addView(button("稍后连接",false,v->dlg.dismiss()));
        dlg.setOnDismissListener(v->getSharedPreferences("welcome",0).edit().putBoolean("seen",true).apply());dlg.show();
    }
    private void notices(){
        LinearLayout list=box(false);
        Dialog dlg=sheet("模型署名与软件许可",list);
        for(String file:new String[]{"credits.txt","LICENSE.txt"}){
            try(Reader in=new InputStreamReader(getAssets().open(file),"UTF-8")){
                StringBuilder body=new StringBuilder();
                char[] buffer=new char[2048];
                for(int n;(n=in.read(buffer))>0;)body.append(buffer,0,n);
                TextView text=label(body.toString(),14,ink);
                text.setTextIsSelectable(true);
                android.text.util.Linkify.addLinks(text,android.text.util.Linkify.WEB_URLS);
                text.setLinkTextColor(green);
                list.addView(text);gap(list,14);
            }catch(IOException e){list.addView(label("未能读取 "+file,14,muted));}
        }
        dlg.show();
    }
    private void maintenance(){
        LinearLayout list=box(false);Dialog dlg=sheet("数据与设备",list);
        list.addView(label("本机 0.32.2  ·  通信协议 "+HomeChannel.PROTOCOL,17,ink));
        TextView check=label("连接后可检查电脑版本",14,muted);list.addView(check);
        if(source instanceof HomeChannel){
            HomeChannel c=(HomeChannel)source;
            task(()->c.compatibility(),info->{
                int b=info.optInt("build");
                check.setText(info.optInt("protocol")!=HomeChannel.PROTOCOL||info.optInt("minBuild")>HomeChannel.BUILD?"请更新手机和电脑插件":
                    b<32?"电脑插件待更新 · 多图和生活册需要 0.32":"电脑端 0."+b+"  ·  协议兼容");
            },()->{});
        }
        list.addView(button("连接引导",false,v->{dlg.dismiss();welcome();}));
        list.addView(button("模型署名与软件许可",false,v->{dlg.dismiss();notices();}));
        list.addView(button("导出脱敏诊断报告",false,v->{
            dlg.dismiss();startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain").putExtra(Intent.EXTRA_TITLE,"小屋诊断.txt"),955);
        }));
        gap(list,12);list.addView(label("加密备份当前手机记录、已缓存附件、外观、合照、小屋和本机模型。不含配对凭据、发送队列和授权。电脑资料请使用 DSH 的备份与导出。",14,muted));
        list.addView(button("导出手机备份",true,v->{dlg.dismiss();backupPicker(false);}));
        list.addView(button("恢复手机备份",false,v->{dlg.dismiss();backupPicker(true);}));
        dlg.show();
    }
    private void backupPicker(boolean read){
        if(busy||saving||!running.isEmpty()){toast("请等当前任务完成");return;}
        Intent i=new Intent(read?Intent.ACTION_OPEN_DOCUMENT:Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
        if(!read)i.putExtra(Intent.EXTRA_TITLE,"微光小屋-"+java.time.LocalDate.now()+".mhbackup");
        startActivityForResult(i.setType(read?"*/*":"application/octet-stream"),read?954:953);
    }
    private void backupResult(Uri file,boolean read){
        EditText password=new EditText(this);password.setInputType(129);password.setHint("至少 8 位，请妥善保管");
        AlertDialog dialog=prompt().setTitle(read?"恢复手机备份？":"设置备份密码")
            .setMessage(read?"只恢复自己创建的备份。将替换外观、模型和房间设置，聊天记录只补缺失文件。建议先导出现有设置。新手机仍需配对。":"密码无法找回。导出完成前请保持应用开启。")
            .setView(password).setNegativeButton("取消",null).setPositiveButton(read?"恢复":"导出",null).create();
        dialog.show();dialog.getButton(-1).setOnClickListener(v->{
            if(password.length()<8){password.setError("请至少输入 8 位");return;}
            char[] secret=password.getText().toString().toCharArray();password.setText("");dialog.dismiss();setBusy(true);
            LocalHistory h=history;
            AlertDialog wait=prompt().setTitle(read?"验证并恢复中…":"正在加密备份…").setView(new ProgressBar(this)).setCancelable(false).show();
            runTask(mediaSync,()->{
                try{return HouseBackup.run(getApplicationContext(),h,file,read,secret);}
                catch(Exception bad){throw new IOException(read?"restore":"export",bad);}
            },id->{
                toast(read?"备份已恢复":"备份已导出");
                if(read){
                    if(source instanceof DemoChat&&!"demo".equals(id))reset(new LocalHistory(getFilesDir(),id));
                    recreate();
                }
            },()->{setBusy(false);wait.dismiss();});
        });
    }
    private void diagnostics(Uri uri){
        String report="微光小屋 0.32.2\nAndroid API "+Build.VERSION.SDK_INT+"\n协议 "+HomeChannel.PROTOCOL+
            "\n已配置通道 "+(source instanceof HomeChannel)+"\n连续同步失败 "+failures+
            "\n待发数量 "+outbox().getAll().size()+"\n通知已开启 "+getSystemService(NotificationManager.class).areNotificationsEnabled()+
            "\n后台收信 "+LinkStore.enabled(this)+"\n";
        task(()->{try(OutputStream out=getContentResolver().openOutputStream(uri,"wt")){out.write(report.getBytes("UTF-8"));}return true;},ok->toast("诊断报告已导出"),()->{});
    }
    private void settings(){
        if(busy)return;
        HomeChannel device=source instanceof HomeChannel?(HomeChannel)source:null;
        String background=device!=null&&device.managed()&&InboxService.current!=null?"暂停后台收信（保留配对）":InboxService.current==null?"开启后台收信":"停止后台收信并清除保存的配对";
        String[] options=routes==null?new String[]{"粘贴网络配对串","USB 端口和密钥","本机演示"}:
            new String[]{"切换已配对线路","粘贴新配对串","USB 端口和密钥","本机演示"};
        if(source instanceof HomeChannel){
            options=java.util.Arrays.copyOf(options,options.length+2);
            options[options.length-2]=background;options[options.length-1]="新消息弹窗设置";
            if(device.managed()){
                options=java.util.Arrays.copyOf(options,options.length+(device.canDiscover()?2:1));
                options[6]="忘记本机配对";if(device.canDiscover())options[7]="手动更新电脑热点地址";
            }
        }
        if(source instanceof DemoChat&&lastChannel()!=null){
            options=java.util.Arrays.copyOf(options,options.length+1);
            options[options.length-1]="查看上次连接的手机记录";
        }
        menu("选择连接方式",options,(d,i)->{
            int choice=i+(routes==null?1:0);
            if(choice==6){
                prompt().setTitle("忘记本机配对？").setMessage("聊天记录仍在手机上。要撤销设备权限，请在电脑控制台操作。")
                    .setPositiveButton("忘记",(a,b)->{
                        InboxService.disable(this);LinkStore.clear(this);routes=null;
                        reset(new LocalHistory(getFilesDir(),device.instance()));
                    }).setNegativeButton("取消",null).show();return;
            }
            if(choice==7){
                EditText ip=new EditText(this);ip.setHint("电脑 WLAN 的 IPv4 地址");
                prompt().setTitle("更新热点地址").setView(ip).setPositiveButton("验证并连接",(a,b)->{
                    try{
                        String[] fields=device.pairing().split("[|]");
                        int port=Integer.parseInt(fields[3].split(",")[2]);
                        HomeChannel updated=device.withAddress(ip.getText().toString().trim(),port);
                        connect(updated,HomeChannel.pair(updated.pairing()));
                    }catch(Exception ex){toast("请输入有效的局域网地址");}
                }).setNegativeButton("取消",null).show();return;
            }
            if(choice==0)choose(routes);
            if(choice==1)pair();
            if(choice==2)usb();
            if(choice==3&&!(source instanceof DemoChat)){routes=null;reset(new DemoChat());}
            if(choice==4&&source instanceof DemoChat){reset(new LocalHistory(getFilesDir(),lastChannel()));return;}
            if(choice==4){
                if(InboxService.current!=null){InboxService.disable(this);toast("后台收信已关闭");}
                else if(((HomeChannel)source).pairing()==null)enableInbox();
                else prompt().setTitle("离开聊天后继续收信")
                    .setMessage(device.managed()?"使用常驻通知接收消息。停止后台收信后仍保留本机加密配对。":"使用常驻通知收信，加密保存本次配对。停止后台收信会清除临时配对。")
                    .setPositiveButton("开启", (a,b)->enableInbox()).setNegativeButton("取消",null).show();
            }
            if(choice==5){
                InboxService.channels(this);
                startActivity(new Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName())
                    .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID,InboxService.ALERTS));
            }
        });
    }
    private void checkAlerts(){
        InboxService.channels(this);
        NotificationManager manager=getSystemService(NotificationManager.class);
        NotificationChannel channel=manager.getNotificationChannel(InboxService.ALERTS);
        boolean allowed=manager.areNotificationsEnabled();
        int importance=channel.getImportance();
        boolean power=getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
        String info="后台收信  ·  "+(InboxService.current==null?"未开启":"已开启")+
            "\n应用通知  ·  "+(allowed?"已允许":"未允许")+
            "\n新消息渠道  ·  "+(importance==0?"已关闭":importance<NotificationManager.IMPORTANCE_HIGH?"优先级较低":"高优先级")+
            "\n系统电池优化  ·  "+(power?"已豁免":"未豁免")+
            "\n\n点「测试提醒」后，5 秒后本机会发一条测试通知。可以切到桌面或锁屏。若只有状态栏图标，请检查系统悬浮通知、锁屏通知和勿扰模式。";
        prompt().setTitle("通知与后台自检").setMessage(info)
            .setNegativeButton("关闭",null)
            .setNeutralButton("通知设置",(d,i)->{
                Intent intent=new Intent(allowed?android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS:android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                intent.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName());
                if(allowed)intent.putExtra(android.provider.Settings.EXTRA_CHANNEL_ID,InboxService.ALERTS);
                startActivity(intent);
            }).setPositiveButton("测试提醒",(d,i)->{
                if(Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0){
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},42);return;
                }
                scheduleTest();
            }).show();
    }
    private void scheduleTest(){
        NotificationManager manager=getSystemService(NotificationManager.class);
        if(!manager.areNotificationsEnabled()||manager.getNotificationChannel(InboxService.ALERTS).getImportance()==0){
            toast("请先在通知设置中允许应用和新消息提醒");return;
        }
        toast("5 秒后发送本机测试提醒");
        ui.removeCallbacks(testAlert);ui.postDelayed(testAlert,5000);
    }
    private final Runnable testAlert=()->{
        Intent open=new Intent(this,ChatLab.class).setAction("home.channel.OPEN_CHAT").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP);
        Notification test=new Notification.Builder(this,InboxService.ALERTS).setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("微光小屋 · 本机测试").setContentText("提醒测试完成，点此回到聊天")
            .setCategory(Notification.CATEGORY_MESSAGE).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(PendingIntent.getActivity(this,12,open,PendingIntent.FLAG_IMMUTABLE))
            .setTimeoutAfter(60000).setAutoCancel(true).build();
        try{getSystemService(NotificationManager.class).notify(103,test);}
        catch(SecurityException e){toast("通知权限未开启");}
    };
    private void enableInbox(){
        if(!(source instanceof HomeChannel)||cursor<0){toast("请先等待消息同步");return;}
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0){
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},41);return;
        }
        InboxService.channels(this);
        NotificationManager m=getSystemService(NotificationManager.class);
        if(!m.areNotificationsEnabled()||m.getNotificationChannel(InboxService.ALERTS).getImportance()==0){
            toast("请在系统设置中允许新消息通知");return;
        }
        try{
            InboxService.enable(this,(HomeChannel)source,routes,cursor);
            toast("已开启后台收信，可从常驻通知停止");
        }catch(RuntimeException e){toast("系统未允许后台收信，请检查权限");}
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){
        super.onRequestPermissionsResult(request,permissions,results);
        if(request==44){if(room!=null)roomTools();else options();return;}
        if(request==42){
            if(results.length>0&&results[0]==0)scheduleTest();else toast("未授予测试通知权限");
        }
        if(request==41){
            if(results.length>0&&results[0]==0)enableInbox();
            else toast("未开启后台收信，前台聊天不受影响");
        }
    }
    private void pair(){
        LinearLayout fields=box(false);fields.setPadding(dp(20),0,dp(20),0);
        fields.addView(label("打开电脑 DSH → 微光小屋 → 手机连接 → 配对新手机。配对串五分钟有效，成功后本机加密保存，重启无需重配。",14,muted));
        EditText code=new EditText(this);code.setHint("wn2|…");code.setSingleLine();code.setInputType(129);
        code.setSaveEnabled(false);fields.addView(code);
        prompt().setTitle("连接我的电脑").setView(fields)
            .setPositiveButton("查看线路",(d,i)->{
                try{choose(HomeChannel.pair(code.getText().toString()));}
                catch(Exception e){toast("配对串格式或地址有误，请重新复制完整一行");}
            }).setNegativeButton("取消",null).show();
    }
    private void choose(HomeChannel[] choices){
        boolean multiple=choices.length>1||choices[0].canDiscover();
        HomeChannel previous=choices==routes&&source instanceof HomeChannel?(HomeChannel)source:null;
        int offset=multiple?1:0;
        String[] labels=new String[choices.length+offset];
        if(multiple)labels[0]=(previous!=null&&previous.automatic()?"当前 · ":"")+(choices[0].canDiscover()?"自动连接 · 跟随热点地址（推荐）":"自动切换（断线换路）");
        for(int i=0;i<choices.length;i++)labels[i+offset]=(previous!=null&&!previous.automatic()&&previous.selected()==i?"当前 · ":"")+"固定 "+choices[i].label();
        menu("选择线路",labels,(d,i)->{
            boolean auto=multiple&&i==0;
            int start=auto?(previous==null?0:previous.selected()):i-offset;
            try{connect(HomeChannel.select(choices,start,auto,previous==null?null:previous.instance()),choices);}
            catch(Exception e){toast("请重新配对");}
        });
    }
    private void connect(HomeChannel target,HomeChannel[] choices){
        if(busy)return;
        HomeChannel previous=source instanceof HomeChannel?(HomeChannel)source:null;
        setBusy(true);
        task(()->{
            HomeChannel verified=target.activate();
            if(!verified.ready())throw new IOException();
            if(choices!=null&&choices==routes&&previous!=null&&!previous.instance().equals(verified.instance()))
                throw new HomeChannel.Failure(409);
            return verified;
        },next->{
            try{routes=target.invitation()?HomeChannel.pair(next.pairing()):choices;}
            catch(Exception e){toast("设备信息异常，请重新配对");return;}
            if(previous!=null&&previous.instance().equals(next.instance())){
                InboxService.switchTo(this,next,routes);
                batch++;mediaIdle();stopVoice();source=next;mode.setText(next.label());failures=0;updateStatus(next.label()+" · 正在同步");poll();
            }else reset(next);
            if(next.managed()&&InboxService.current!=next){
                try{LinkStore.remember(this,next);toast("已保存配对，重启后自动连接");}
                catch(Exception e){toast("本次已连接，但无法保存配对");}
            }else if(!next.managed()&&InboxService.current==null)LinkStore.clear(this);
        },()->setBusy(false));
    }
    private void usb(){
        LinearLayout fields=box(false);fields.setPadding(dp(20),0,dp(20),0);
        fields.addView(label("仅连接 USB 转发的独立测试通道。请使用测试会话的端口和手机密钥。",14,muted));
        EditText port=new EditText(this),key=new EditText(this);
        port.setHint("端口");port.setInputType(2);key.setHint("phoneKey");key.setSingleLine();key.setInputType(129);
        fields.addView(port);fields.addView(key);
        AlertDialog.Builder b=prompt().setTitle("连接测试会话").setView(fields)
            .setPositiveButton("连接",(d,i)->{
                try{
                    HomeChannel target=new HomeChannel(Integer.parseInt(port.getText().toString().trim()),key.getText().toString().trim());
                    connect(target,null);
                }catch(Exception e){toast("请检查端口和 64 位手机密钥");}
            }).setNegativeButton("取消",null);
        b.show();
    }
    private String reason(Exception e){
        if(e instanceof javax.net.ssl.SSLException)return "无法验证电脑证书，请检查时间或重新配对";
        if(e instanceof java.net.ConnectException||e instanceof java.net.SocketTimeoutException)
            return "连接失败，请检查线路、电脑服务和防火墙";
        if(e instanceof HomeChannel.Failure){
            switch(((HomeChannel.Failure)e).status){
                case 426:return "版本不兼容，请更新微光小屋 App 和电脑插件";
                case 401:return "配对串过期、已使用或设备已撤销";
                case 409:return "会话绑定或消息状态已变更";
                case 503:return "会话未加载或历史存档不可用";
                case 415:return "文件格式不受支持";
                case 413:return "附件超过 12 MiB";
                case 502:return "投递未确认，请核对记录，勿重复发送";
                default:return "请求失败 · "+((HomeChannel.Failure)e).status;
            }
        }
        if("restore".equals(e.getMessage()))return "恢复未完成，请确认密码、原通道、文件完整性与剩余空间";
        if("export".equals(e.getMessage()))return "备份未完成，请检查容量和写入权限";
        if("stale-quote".equals(e.getMessage()))return "这条消息还没有保存在手机上";
        if("no-stars".equals(e.getMessage()))return "手机还没有收藏记录，请先联网打开一次收藏夹";
        if("offline".equals(e.getMessage()))return "正在浏览手机记录，连接电脑后可使用此功能";
        if("uncached".equals(e.getMessage()))return "附件还没保存在手机上，请连接电脑后打开";
        if("archive".equals(e.getMessage()))return "保存手机记录失败，请检查存储空间";
        if("demo-full".equals(e.getMessage()))return "演示空间已满，请退出重进";
        if("size".equals(e.getMessage()))return "文件为空或超过 12 MiB";
        if("type".equals(e.getMessage()))return "请选择 PNG、JPEG、GIF、WebP、MP3、WAV、M4A 或 OGG";
        if("stale".equals(e.getMessage()))return "请打开最新棋盘落子";
        if("gap".equals(e.getMessage()))return "消息序号不连续，已保留进度";
        if("storage".equals(e.getMessage()))return "无法保存发送编号，已停止发送";
        return "操作未确认，请检查文件或连接";
    }
    private interface Work<T>{T run()throws Exception;}
    private <T> void task(Work<T> work,java.util.function.Consumer<T> done,Runnable finish){
        runTask(io,work,done,finish);
    }
    private <T> void runTask(ExecutorService executor,Work<T> work,java.util.function.Consumer<T> done,Runnable finish){
        ChatSource current=source;
        executor.execute(()->{
            try{
                T result=work.run();
                ui.post(()->{if(current==source&&!isDestroyed()){finish.run();done.accept(result);}});
            }catch(Exception e){
                ui.post(()->{if(current==source&&!isDestroyed()){finish.run();toast(reason(e));}});
            }
        });
    }
    private long edge(boolean first){
        if(feed.getChildCount()<2)return 0;
        return (Long)feed.getChildAt(first?1:feed.getChildCount()-1).getTag();
    }
    private void controls(){
        boolean past=edge(true)>missing+1;
        pages.setVisibility(browsing||past?View.VISIBLE:View.GONE);
        older.setEnabled(past);older.setText(past?"‹ 更早":missing>0?"有缺失":"已到开头");
        newer.setVisibility(browsing?View.VISIBLE:View.GONE);
        newer.setEnabled(edge(false)<cursor);
        backToLive.setVisibility(browsing?View.VISIBLE:View.GONE);
        long incoming=cursor-liveAtEntry;
        backToLive.setText(incoming>0?"最新 +"+incoming:"回到最新");
    }
    private void page(int direction){
        if(busy||cursor<0)return;
        ChatSource c=source;LocalHistory store=history;
        long boundary=edge(direction<0);
        setBusy(true);
        runTask(localReader,()->{
            JSONObject local=direction<0?store.before(boundary):direction>0?store.poll(boundary):store.latest();
            JSONArray rows=local.getJSONArray("events");
            if(direction==0||!(c instanceof HomeChannel))return local;
            if(rows.length()>0&&rows.getJSONObject(direction<0?rows.length()-1:0).getLong("seq")==boundary+direction)return local;
            try{
                JSONObject p=direction<0?c.before(boundary):c.poll(boundary);
                store.save(p);return p;
            }catch(Exception e){if(rows.length()>0)return local;throw e;}
        },p->{
            JSONArray items=p.optJSONArray("events");
            if(items==null||items.length()==0){toast("手机上没有更多记录");return;}
            if(!browsing)liveAtEntry=cursor;
            browsing=direction!=0;
            if(direction==0){cursor=Math.max(cursor,p.optLong("cursor",cursor));roomBatch(items);}
            missing=p.optLong("earlierUnavailable",missing);
            feed.removeAllViews();
            long begin=items.optJSONObject(0).optLong("seq"),end=items.optJSONObject(items.length()-1).optLong("seq");
            String info=browsing?"历史记录  ·  "+begin+" – "+end:"已回到最新消息";
            if(missing>0&&begin==missing+1)info+="  ·  更早的 "+missing+" 条未保存";
            TextView title=label(info,13,muted);title.setGravity(Gravity.CENTER);round(title,look.surface,14);feed.addView(title);
            for(int i=0;i<items.length();i++)bubble(items.optJSONObject(i));
            controls();
            if(browsing)scroll.scrollTo(0,0);else down();
        },()->{setBusy(false);ui.post(tick);});
    }
    private final Runnable tick=this::poll;
    private void poll(){
        ui.removeCallbacks(tick);
        if(!active||loading||polling||capturing||source instanceof LocalHistory)return;
        LocalHistory store=history;
        polling=true;
        ChatSource c=source;long after=cursor;
        // Rebuild the visible window before catching up after reopening the app.
        long saved=sync==null?-1:sync.getLong("cursor",-1);
        long boundary=after<0&&saved>=0?Math.max(0,saved-50):after;

        io.execute(()->{
            try{
                JSONObject page;
                try{page=boundary<0?c.latest():c.poll(boundary);}
                catch(HomeChannel.Failure e){
                    if(e.status!=410)throw e;
                    long unavailable=c.before(1).getLong("earlierUnavailable");
                    page=c.poll(unavailable);
                    afterGap(c,unavailable);
                }
                JSONArray list=page.getJSONArray("events");long next=page.getLong("cursor");
                boolean more=page.getBoolean("more");
                String activity=page.optString("presence","");
                try{store.save(page);}catch(Exception failure){throw new IOException("archive",failure);}
                int revision=page.optInt("lifeRev",-1);
                java.util.HashSet<Long> pending=new java.util.HashSet<>();
                JSONArray buffered=page.optJSONArray("buffered");
                if(buffered!=null)for(int i=0;i<buffered.length();i++)pending.add(buffered.optLong(i));
                ui.post(()->{
                    if(isDestroyed())return;
                    polling=false;
                    if(!active||capturing)return;
                    if(c!=source){poll();return;}
                    failures=0;
                    if(c instanceof HomeChannel)updateStatus(more?"正在补收 · 已到第 "+next+" 条":((HomeChannel)c).label()+" · 已同步");
                    if(!more&&c instanceof HomeChannel)presence(activity);
                    if(!pending.equals(bufferedSeq)){
                        bufferedSeq=pending;
                        for(int n=0;n<feed.getChildCount();n++){
                            View v=feed.getChildAt(n);
                            if(v instanceof SwipeItem)((SwipeItem)v).updateDelivery();
                        }
                    }
                    if(revision>=0&&revision!=life.optInt("rev",-1))refreshLife(null);
                    refreshOutbox();
                    if(list.length()>0)glance(list.optJSONObject(list.length()-1));
                    if(seen<0)seen=saved<0?next:saved;
                    roomBatch(list);
                    if(!inChat&&(room==null||!room.chat.reading()))for(int i=0;i<list.length();i++){
                        JSONObject item=list.optJSONObject(i);
                        if(item.optLong("seq")>seen&&"agent".equals(item.optString("kind")))waiting++;
                    }
                    seen=Math.max(seen,next);countBadge();roomState();
                    boolean bottom=!scroll.canScrollVertically(1)||after<0;
                    if(!browsing&&next>cursor){
                        for(int i=0;i<list.length();i++){
                            JSONObject item=list.optJSONObject(i);
                            if(item.optLong("seq")>cursor){
                                bubble(item);
                                if(inChat&&bottom&&after>=0&&list.length()<=2)enter(feed.getChildAt(feed.getChildCount()-1),0,9);
                            }
                        }
                        if(inChat&&list.length()>0&&bottom)down();
                    }
                    cursor=Math.max(next,cursor);controls();
                    if(list.length()>0){
                        if(c instanceof DemoChat||scan==-1)archiveStatus.setText("聊天记录已存到手机 · 共 "+cursor+" 条");
                        else if(scan==0)archiveStatus.setText("手机记录已更新 · 最新第 "+cursor+" 条");
                    }
                    if(!more&&c instanceof HomeChannel)backfill((HomeChannel)c);
                    if(c instanceof HomeChannel){
                        HomeChannel linked=(HomeChannel)c;
                        mode.setText(linked.label());
                        if(linked.managed())try{
                            if(routes==null||!linked.pairing().equals(routes[0].pairing()))routes=HomeChannel.pair(linked.pairing());
                            LinkStore.refreshAddress(this,linked);
                        }catch(Exception ignored){}
                    }
                    InboxService.rendered(this,c,cursor);
                    if(sync!=null&&cursor>saved)sync.edit().putLong("cursor",cursor).apply();
                    if(active&&c instanceof HomeChannel)ui.postDelayed(tick,more?0:1500);
                });
            }catch(Exception e){
                ui.post(()->{
                    polling=false;if(isDestroyed())return;
                    if(c!=source){poll();return;}
                    int code=e instanceof HomeChannel.Failure?((HomeChannel.Failure)e).status:0;
                    if("archive".equals(e.getMessage()))archiveStatus.setText("手机记录保存失败，请检查存储空间");
                    if(code==401||code==409||code==400||code==426||e instanceof javax.net.ssl.SSLException&&
                       !(c instanceof HomeChannel&&((HomeChannel)c).managed()&&((HomeChannel)c).automatic())){
                        updateStatus(reason(e)+" · 请重新连接");return;
                    }
                    int delay=Math.min(30,1<<Math.min(5,failures++));
                    updateStatus((code==0&&!"gap".equals(e.getMessage())&&!"archive".equals(e.getMessage())?"连接中断":reason(e))+" · "+delay+" 秒后重试，点此重连");
                    if(active)ui.postDelayed(tick,delay*1000L);
                });
            }
        });
    }
    private void afterGap(ChatSource c,long unavailable){ui.post(()->{if(source==c&&!isDestroyed()){
        liveMessages.clear();if(room!=null)room.chat.sync(true);
        browsing=false;missing=unavailable;cursor=-1;feed.removeAllViews();feed.addView(label("较早的 "+missing+" 条已缺失，从现存记录开始补收",13,muted));
    }});}
    private void down(){scroll.post(()->scroll.scrollTo(0,feed.getHeight()));}
    private void bubble(JSONObject e){
        boolean mine="user".equals(e.optString("kind"));
        FrameLayout row=new SwipeItem(e);row.setTag(e.optLong("seq"));
        row.setPadding(dp(2),dp(5),dp(2),dp(4));
        if(Play.compact(e)){
            String value=e.optString("action");
            TextView pill=label(Play.symbol(value)+"   "+sender(e)+"  ·  "+value,13,ink);
            pill.setGravity(Gravity.CENTER);pill.setMinHeight(dp(40));pill.setPadding(dp(16),dp(8),dp(16),dp(8));
            round(pill,(look.surface&0xffffff)|0xea000000,24);feedback(pill);
            pill.setOnClickListener(v->chooseGesture(value));
            pill.setOnLongClickListener(v->{messageMenu(e);return true;});
            LinearLayout small=box(false);small.setGravity(Gravity.CENTER);small.addView(pill);reactionLabel(small,e);
            row.addView(small,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
            appendRow(row);return;
        }
        int side=mine?Gravity.RIGHT:Gravity.LEFT;
        View avatar=look.avatar(mine);avatar.setOnClickListener(v->profiles());
        row.addView(avatar,new FrameLayout.LayoutParams(look.size,look.size,Gravity.TOP|side));
        boolean custom=!mine&&look.shape>=4;
        boolean separated=custom||e.has("action");
        LinearLayout card=box(false);card.setGravity(side|Gravity.TOP);
        if(!separated){look.bubble(card,mine);card.setPadding(dp(7),dp(4),dp(7),dp(6));}
        String who=mine?look.self:look.peer;
        if(!mine&&e.optBoolean("proactive",false)&&e.optInt("index",0)==0)who+="  ·  主动来信";
        TextView head=line(who+"   "+android.text.format.DateFormat.format(android.text.format.DateUtils.isToday(e.optLong("time"))?"HH:mm":"MM/dd HH:mm",e.optLong("time"))+"    ☆",12,muted);
        if(mine&&!"demo".equals(history.key)){
            ((SwipeItem)row).heading=head;((SwipeItem)row).original=head.getText().toString();
            ((SwipeItem)row).updateDelivery();
        }
        head.setTextSize(11);head.setPadding(dp(7),dp(3),dp(7),dp(3));
        head.setContentDescription(head.getText()+"，收藏消息");
        if(separated&&look.wallPresent)round(head,look.surface,10);
        head.setOnClickListener(v->star(e));card.addView(head,new LinearLayout.LayoutParams(-2,-2));
        card.setOnLongClickListener(v->{messageMenu(e);return true;});
        head.setOnLongClickListener(v->{messageMenu(e);return true;});
        JSONObject quote=e.optJSONObject("quoted");
        if(quote!=null){
            String excerpt=LocalHistory.body(quote);
            TextView citation=label("引用 "+sender(quote)+"  ·  "+(excerpt.isEmpty()?"附件":excerpt),13,muted);
            citation.setMaxLines(2);citation.setEllipsize(android.text.TextUtils.TruncateAt.END);
            citation.setOnClickListener(v->locate(quote.optLong("seq")));
            if(separated)round(citation,look.surface,10);card.addView(citation);
        }
        String gesture=e.optString("action","");
        int index=java.util.Arrays.asList(ChatLook.actions).indexOf(gesture);
        boolean illustrated=index>=0||gesture.equals("偷看")||gesture.startsWith("小屋邀请·");
        if(illustrated){
            int width=Math.min(dp(210),getResources().getDisplayMetrics().widthPixels-look.size-dp(68));
            card.addView(actionPanel(index,mine,e),new LinearLayout.LayoutParams(Math.max(dp(148),width),-2));
        }else if(Play.group(gesture)>=0)card.addView(specialCard(gesture,mine,e));
        else if(!gesture.isEmpty())card.addView(label(gesture,15,ink));
        if(!illustrated&&Play.group(gesture)!=2&&!e.optString("text","").isEmpty()){
            TextView msg=label(e.optString("text"),look.font,ink);msg.setSingleLine(false);msg.setHorizontallyScrolling(false);msg.setLineSpacing(dp(2),1f);
            msg.setOnLongClickListener(v->{messageMenu(e);return true;});
            View body=msg;
            if(custom){body=look.peerMessage(msg,look.shape);body.setOnLongClickListener(v->{messageMenu(e);return true;});}
            else if(separated){look.bubble(msg,mine);msg.setPadding(dp(13),dp(9),dp(13),dp(9));}
            card.addView(body,new LinearLayout.LayoutParams(-2,-2));
        }
        JSONObject a=e.optJSONObject("attachment");
        JSONArray images=e.optJSONArray("images");
        if(images!=null){for(int i=0;i<images.length();i++)media(card,images.optJSONObject(i),e);}
        else if(a!=null)media(card,a,e);
        reactionLabel(card,e);
        FrameLayout.LayoutParams position=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|side);
        int gutter=look.size+dp(9),far=dp(24);
        position.setMargins(mine?far:gutter,0,mine?gutter:far,0);
        row.addView(card,position);appendRow(row);
    }
    private void appendRow(View row){
        feed.addView(row,-1,-2);
        if(feed.getChildCount()>101)feed.removeViewAt(1);
    }
    private String sender(JSONObject e){return "user".equals(e.optString("kind"))?look.self:look.peer;}
    private void search(){
        if(busy||capturing)return;
        LinearLayout col=box(false);col.setPadding(dp(12),0,dp(12),0);
        LinearLayout row=box(true);EditText query=new EditText(this);
        query.setSingleLine();query.setHint("搜索手机上的聊天记录");query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        flex(row,query);col.addView(row,-1,-2);
        Spinner filters=new Spinner(this);
        ArrayAdapter<String> choices=new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"全部","图片与表情","语音","互动"});
        filters.setAdapter(choices);
        LinearLayout tools=box(true);flex(tools,filters);
        TextView date=button("选日期",false,null),clear=button("×",false,null);
        clear.setContentDescription("清除日期筛选");clear.setVisibility(View.GONE);
        tools.addView(date);tools.addView(clear);col.addView(tools,-1,dp(50));
        ScrollView pane=new ScrollView(this);LinearLayout results=box(false);pane.addView(results);
        col.addView(pane,new LinearLayout.LayoutParams(-1,Math.min(dp(390),getResources().getDisplayMetrics().heightPixels/2)));
        AlertDialog dialog=prompt().setTitle("聊天记录").setView(col).setNegativeButton("关闭",null).create();
        LocalHistory store=history;
        class Search {
            int version;java.time.LocalDate day;
            void show(long before){
                java.time.LocalDate selectedDay=day;
                int token=++version,filter=filters.getSelectedItemPosition();
                String term=query.getText().toString().trim();
                results.removeAllViews();results.addView(label("正在查找…",14,muted));pane.scrollTo(0,0);
                localReader.execute(()->{
                    try{
                        JSONArray hits=store.search(term,before,filter,selectedDay,java.time.ZoneId.systemDefault());
                        ui.post(()->{
                            if(!dialog.isShowing()||history!=store||token!=version||isDestroyed())return;
                            results.removeAllViews();
                            if(hits.length()==0)results.addView(label("手机记录里没有找到匹配消息",15,muted));
                            for(int i=0;i<Math.min(30,hits.length());i++){
                                JSONObject e=hits.optJSONObject(i);long seq=e.optLong("seq");
                                LinearLayout tile=box(false);round(tile,look.tint,14);
                                tile.setPadding(dp(5),dp(4),dp(5),dp(6));
                                tile.addView(line(sender(e)+"  ·  "+android.text.format.DateFormat.format("yyyy/MM/dd HH:mm",e.optLong("time")),13,green));
                                String text=LocalHistory.body(e);
                                int found=text.toLowerCase(java.util.Locale.ROOT).indexOf(term.toLowerCase(java.util.Locale.ROOT));
                                if(found>18&&found<text.length())text="…"+text.substring(found-18);
                                TextView preview=label(text,15,ink);preview.setMaxLines(3);preview.setEllipsize(android.text.TextUtils.TruncateAt.END);tile.addView(preview);
                                tile.setOnClickListener(v->{dialog.dismiss();locate(seq);});
                                tile.setOnLongClickListener(v->{dialog.dismiss();navigate(true);messageMenu(e);return true;});
                                results.addView(tile,-1,-2);gap(results,7);
                            }
                            if(hits.length()>30)results.addView(button("更早的匹配消息",false,v->show(hits.optJSONObject(29).optLong("seq"))),-1,-2);
                        });
                    }catch(Exception ex){ui.post(()->{if(token==version&&dialog.isShowing())toast("读取手机记录失败");});}
                });
            }
        }
        Search viewer=new Search();
        date.setOnClickListener(v->{
            java.time.LocalDate d=viewer.day==null?java.time.LocalDate.now():viewer.day;
            new DatePickerDialog(this,(picker,y,m,day)->{
                viewer.day=java.time.LocalDate.of(y,m+1,day);
                date.setText(viewer.day.toString());clear.setVisibility(View.VISIBLE);
                viewer.show(Long.MAX_VALUE);
            },d.getYear(),d.getMonthValue()-1,d.getDayOfMonth()).show();
        });
        clear.setOnClickListener(v->{
            viewer.day=null;date.setText("选日期");clear.setVisibility(View.GONE);viewer.show(Long.MAX_VALUE);
        });
        row.addView(button("查找",true,v->viewer.show(Long.MAX_VALUE)));
        query.setOnEditorActionListener((v,a,e)->{viewer.show(Long.MAX_VALUE);return true;});
        filters.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> p,View v,int i,long id){viewer.show(Long.MAX_VALUE);}
            public void onNothingSelected(AdapterView<?> p){}
        });
        dialog.show();
        dialog.getWindow().setLayout(-1,-2);
        dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
    }
    private void locate(long seq){
        if(busy||seq<1||capturing)return;
        LocalHistory store=history;setBusy(true);
        runTask(localReader,()->{
            JSONArray rows=store.before(seq+1).getJSONArray("events");
            JSONArray tail=store.poll(seq).getJSONArray("events");
            if(rows.length()==0||rows.getJSONObject(rows.length()-1).getLong("seq")!=seq)throw new IOException("stale-quote");
            for(int i=0;i<tail.length();i++)rows.put(tail.getJSONObject(i));
            return rows;
        },rows->{
            navigate(true);stopVoice();browsing=true;liveAtEntry=cursor;
            feed.removeAllViews();feed.addView(label("已定位到第 "+seq+" 条消息",13,muted));
            for(int i=0;i<rows.length();i++){
                JSONObject e=rows.optJSONObject(i);bubble(e);
                if(e.optLong("seq")==seq){
                    View target=feed.getChildAt(feed.getChildCount()-1);
                    round(target,look.tint,16);
                    scroll.post(()->{if(target.getParent()==feed)scroll.scrollTo(0,Math.max(0,target.getTop()-dp(36)));});
                }
            }
            controls();
        },()->setBusy(false));
    }
    private void messageMenu(JSONObject event){messageMenu(event,event.optJSONObject("attachment"));}
    private void messageMenu(JSONObject event,JSONObject media){
        if(busy||capturing)return;
        String body=LocalHistory.body(event);
        boolean image=media!=null&&!"voice".equals(media.optString("kind"));
        String[] choices={"复制","引用回复","加入两个人的收藏夹","从这条开始截长图","收藏为表情","用作对方头像","用作我的头像"};
        LinearLayout bodyView=box(false);Dialog popup=sheet(sender(event)+"  ·  "+android.text.format.DateFormat.format("MM/dd HH:mm",event.optLong("time")),bodyView);
        LinearLayout reactions=box(true);bodyView.addView(reactions);
        for(String icon:new String[]{"❤️","😂","🥺","👍","✨","抱抱"}){
            TextView b=button(icon,false,v->{popup.dismiss();react(event,icon);});b.setPadding(0,0,0,0);b.setTextSize(15);flex(reactions,b);
        }
        gap(bodyView,8);
        android.content.DialogInterface.OnClickListener pick=(d,i)->{
                if(i==0){
                    getSystemService(android.content.ClipboardManager.class).setPrimaryClip(android.content.ClipData.newPlainText("聊天消息",body));
                    toast("已复制");
                }else if(i==1){
                    quoting=event;showQuote();draft.requestFocus();
                    getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(draft,0);
                }else if(i==2)star(event);
                else if(i==3)prepareShot(event.optLong("seq"));
                else if(i==4)editSticker(media);
                else{
                    ChatSource c=source;LocalHistory store=history;setBusy(true);
                    runTask(localReader,()->{look.saveAvatar(i==5?ChatLook.PEER:ChatLook.SELF,store.fetch(c,media.getString("id")));return true;},
                        ok->recreate(),()->setBusy(false));
                }
        };
        LinearLayout buttons=box(true);bodyView.addView(buttons);
        for(int k=0;k<(image?7:4);k++){
            int j=k;TextView b=button(j==2?"收藏":j==3?"长截图":choices[j],false,v->{popup.dismiss();pick.onClick(popup,j);});
            if(j<4)flex(buttons,b);else bodyView.addView(b);
        }
        JSONArray photos=event.optJSONArray("images");
        if(photos!=null&&photos.length()>1)bodyView.addView(button("重新放入整组  ·  "+photos.length()+" 张",false,v->{
            if(hasDraft()){toast("请先处理当前草稿");return;}
            JSONArray ids=new JSONArray();
            try{
                for(int i=0;i<photos.length();i++)ids.put(photos.getJSONObject(i).getString("id"));
                sticker=new JSONObject().put("images",ids);
            }catch(JSONException bad){toast("部分图片不可用");return;}
            popup.dismiss();draft.setText(event.optString("text",""));draft.setSelection(draft.length());
            selection();navigate(true);
        }));
        bodyView.addView(button(photos!=null&&photos.length()>1?"只放入这张图片":"重新放入输入框",false,v->{
            if(hasDraft()){toast("请先处理当前草稿");return;}
            popup.dismiss();draft.setText(photos!=null&&photos.length()>1?"":event.optString("text",""));draft.setSelection(draft.length());
            if(media!=null){sticker=media;selection();chip.setText("待重发附件   × 取消");}
            if(event.has("action")&&media==null&&!Play.board(Play.name(event.optString("action"))))chooseGesture(event.optString("action"));
            navigate(true);
        }));
        if(image){
            LinearLayout share=box(true);bodyView.addView(share);
            flex(share,button("发图文动态",false,v->{popup.dismiss();writeLife("post",media.optString("id"),0);}));
            flex(share,button("加入共同相册",true,v->{popup.dismiss();writeLife("photo",media.optString("id"),0);}));
        }
        popup.getWindow().setGravity(Gravity.CENTER);popup.show();
    }
    private void prepareShot(long seq){
        for(int i=1;i<feed.getChildCount();i++){
            View row=feed.getChildAt(i);
            if(Long.valueOf(seq).equals(row.getTag())){
                gestures.setVisibility(View.GONE);draft.clearFocus();
                getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(draft.getWindowToken(),0);
                scroll.post(()->scroll.scrollTo(0,row.getTop()));toast("已定位，请用系统截图并选择滚动截屏");return;
            }
        }
        locate(seq);
    }
    private void star(JSONObject event){
        EditText reason=new EditText(this);reason.setHint("为什么想留下它？（可不填）");
        prompt().setTitle("两个人的收藏夹").setView(reason)
            .setPositiveButton("收藏",(d,i)->{
                String note=reason.getText().toString().trim();
                if(note.length()>200){toast("理由最多 200 字");return;}
                changeStar(event.optLong("seq"),"save",note);
            }).setNegativeButton("取消",null).show();
    }
    private void changeStar(long seq,String action,String reason){
        ChatSource c=source;LocalHistory store=history;
        task(()->{
            JSONObject result=c.favorites(new JSONObject().put("action",action).put("seq",seq).put("reason",reason));
            if(c instanceof HomeChannel)try{store.syncFavorites(c);}catch(Exception ex){ui.post(()->toast("收藏已修改，手机副本待下次刷新"));}
            return result;
        },
            ok->toast(action.equals("save")?"已加入两个人的收藏夹":"已移除收藏"),()->{});
    }
    private void favorites(int offset){
        if(busy)return;
        ChatSource c=source;LocalHistory store=history;
        setBusy(true);
        runTask(localReader,()->{
            boolean offline=c instanceof LocalHistory;
            if(c instanceof HomeChannel&&offset==0){
                if(failures>0)offline=true;
                else try{store.syncFavorites(c);}catch(Exception ex){offline=true;}
            }
            return store.favorites(new JSONObject().put("action","list").put("offset",offset))
                .put("cached",offline||c instanceof HomeChannel&&failures>0);
        },page->{
            if(c!=source)return;
            JSONArray items=page.optJSONArray("items");
            if(items==null||items.length()==0){toast("点消息旁的 ☆ 收藏文字、图片或语音");return;}
            ScrollView scroll=new ScrollView(this);LinearLayout list=box(false);scroll.addView(list);
            list.setPadding(dp(16),dp(8),dp(16),dp(8));
            AlertDialog dialog=prompt().setTitle((page.optBoolean("cached")?"离线收藏 · ":"两个人的收藏夹 · ")+page.optInt("total"))
                .setView(scroll).setNegativeButton("关闭",null).create();
            for(int i=0;i<items.length();i++){
                JSONObject item=items.optJSONObject(i),e=item.optJSONObject("message");
                boolean mine="user".equals(item.optString("by"));
                LinearLayout card=box(false);round(card,mine?look.mine:look.tint,16);
                card.setPadding(dp(12),dp(10),dp(12),dp(10));
                card.addView(label((mine?look.self:look.peer)+" 收藏   "+(e==null?"":android.text.format.DateFormat.format("yyyy/MM/dd HH:mm",e.optLong("time"))),13,green));
                if(e==null)card.addView(label("原消息已缺失",14,muted));
                else{
                    JSONObject a=e.optJSONObject("attachment");
                    String text=e.optString("text","");
                    if(!text.isEmpty()&&!(a!=null&&text.matches("\\[(图片|语音|表情)\\]")))card.addView(label(text,16,ink));
                    if(e.has("action"))card.addView(label("✦ "+Play.name(e.optString("action")),14,green));
                    JSONArray photos=e.optJSONArray("images");
                    if(photos!=null)for(int j=0;j<photos.length();j++)media(card,photos.optJSONObject(j),null);
                    else if(a!=null)media(card,a,null);
                }
                if(!item.optString("reason").isEmpty())card.addView(label("♡  "+item.optString("reason"),14,muted));
                if(e!=null)card.addView(button("查看前后消息",false,v->{dialog.dismiss();locate(item.optLong("seq"));}));
                if(mine&&!page.optBoolean("cached"))card.addView(button("移除收藏",false,v->{dialog.dismiss();changeStar(item.optLong("seq"),"remove","");}));
                list.addView(card);list.addView(new View(this),-1,dp(10));
            }
            if(offset>0)list.addView(button("上一页",false,v->{dialog.dismiss();favorites(offset-15);}));
            if(offset+items.length()<page.optInt("total"))list.addView(button("下一页",false,v->{dialog.dismiss();favorites(offset+15);}));
            dialog.show();
        },()->setBusy(false));
    }
    private VoiceRow currentVoice;
    private void stopVoice(){
        if(currentVoice!=null)currentVoice.close();
    }
    private final class VoiceRow implements View.OnAttachStateChangeListener {
        final TextView play,clock;
        final SeekBar seek=new SeekBar(ChatLab.this);
        final JSONObject attachment;
        final ChatSource channel=source;
        android.media.MediaPlayer player;
        byte[] audio;
        boolean ready,dragging,ended;
        final Runnable update=new Runnable(){
            public void run(){
                if(currentVoice!=VoiceRow.this||!ready)return;
                try{
                    if(!dragging)position(player.getCurrentPosition());
                    if(player.isPlaying())ui.postDelayed(this,180);
                }catch(IllegalStateException ex){failed();}
            }
        };
        VoiceRow(LinearLayout card,JSONObject a,JSONObject event){
            attachment=a;
            LinearLayout panel=box(false),row=box(true);
            panel.setMinimumWidth(dp(230));
            round(panel,look.tint,16);
            play=button("▶ 播放",false,v->toggle());
            clock=label(size(),12,muted);clock.setGravity(Gravity.CENTER);
            row.addView(play);flex(row,clock);
            row.addView(button("另存",false,v->preview(a,audio)));
            panel.addView(row,-1,-2);
            seek.setEnabled(false);
            seek.setContentDescription("语音播放位置");
            seek.setProgressTintList(android.content.res.ColorStateList.valueOf(green));
            seek.setThumbTintList(android.content.res.ColorStateList.valueOf(green));
            panel.addView(seek,-1,dp(40));
            panel.addOnAttachStateChangeListener(this);
            if(event!=null)play.setOnLongClickListener(v->{messageMenu(event);return true;});
            card.addView(panel);
            seek.setOnTouchListener((view,e)->{
                if(view.isEnabled()&&e.getActionMasked()==MotionEvent.ACTION_DOWN)view.getParent().requestDisallowInterceptTouchEvent(true);
                return false;
            });
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onStartTrackingTouch(SeekBar b){dragging=true;}
                public void onStopTrackingTouch(SeekBar b){dragging=false;jump(b.getProgress());}
                public void onProgressChanged(SeekBar b,int value,boolean manual){
                    if(manual){position(value);if(!dragging)jump(value);}
                }
            });
        }
        String size(){return Math.max(1,attachment.optInt("size")/1024)+" KB";}
        String time(int ms){return String.format(java.util.Locale.ROOT,"%d:%02d",ms/60000,ms/1000%60);}
        void position(int ms){
            seek.setProgress(ms);
            clock.setText(time(ms)+" / "+time(seek.getMax()));
        }
        void jump(int ms){
            if(!ready)return;
            try{ended=false;player.seekTo(ms,android.media.MediaPlayer.SEEK_CLOSEST);}
            catch(IllegalStateException ex){failed();}
        }
        void close(){
            if(currentVoice!=this)return;
            currentVoice=null;ready=dragging=ended=false;audio=null;
            ui.removeCallbacks(update);
            if(player!=null){player.release();player=null;}
            seek.setEnabled(false);seek.setProgress(0);
            play.setText("▶ 播放");clock.setText(size());
        }
        void failed(){close();play.setText("重试");toast("语音加载失败，可重试或另存原文件");}
        public void onViewAttachedToWindow(View v){}
        public void onViewDetachedFromWindow(View v){close();}
        void toggle(){
            if(!active||source!=channel)return;
            if(currentVoice==this){
                if(!ready){close();return;}
                try{
                    ui.removeCallbacks(update);
                    if(player.isPlaying()){player.pause();play.setText("▶ 继续");}
                    else{
                        if(ended){ended=false;player.seekTo(0,android.media.MediaPlayer.SEEK_CLOSEST);}
                        player.start();play.setText("Ⅱ 暂停");ui.post(update);
                    }
                }catch(IllegalStateException ex){failed();}
                return;
            }
            stopVoice();currentVoice=this;
            play.setText("取消");clock.setText("加载中…");
            final android.media.MediaPlayer p=new android.media.MediaPlayer();
            player=p;
            (channel instanceof HomeChannel?thumbnails:io).execute(()->{
                try{
                    byte[] data=archive(channel).fetch(channel,attachment.getString("id"));
                    ui.post(()->{
                        if(player!=p)return;
                        if(!active||source!=channel){close();return;}
                        audio=data;
                        try{
                            p.setOnErrorListener((m,x,y)->{if(player==m)failed();return true;});
                            p.setOnPreparedListener(m->{
                                if(player!=m)return;
                                if(!active||source!=channel){close();return;}
                                ready=true;seek.setMax(Math.max(1,m.getDuration()));seek.setEnabled(true);
                                toggle();
                            });
                            p.setOnCompletionListener(m->{
                                if(player!=m)return;
                                ui.removeCallbacks(update);ended=true;
                                position(seek.getMax());play.setText("▶ 重播");
                            });
                            p.setDataSource(new android.media.MediaDataSource(){
                                public long getSize(){return data.length;}
                                public int readAt(long offset,byte[] buf,int start,int len){
                                    if(len==0)return 0;
                                    if(offset<0||offset>=data.length)return -1;
                                    int count=Math.min(len,data.length-(int)offset);
                                    System.arraycopy(data,(int)offset,buf,start,count);return count;
                                }
                                public void close(){}
                            });
                            p.prepareAsync();
                        }catch(Exception ex){failed();}
                    });
                }catch(Exception ex){ui.post(()->{if(player==p)failed();});}
            });
        }
    }
    private void media(LinearLayout card,JSONObject a,JSONObject event){
        boolean voice="voice".equals(a.optString("kind"));
        if(voice){new VoiceRow(card,a,event);return;}
        String type="sticker".equals(a.optString("kind"))?"表情":"图片";
        String size=Math.max(1,a.optInt("size")/1024)+" KB";
        TextView open=button(type+"  ·  "+size,false,v->preview(a));
        card.addView(open);
        open.setVisibility(View.GONE);
        View.OnLongClickListener choose=v->{
            if(event==null)editSticker(a);
            else messageMenu(event,a);
            return true;
        };
        open.setOnLongClickListener(choose);
        ImageView thumb=new ImageView(this);thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
        thumb.setContentDescription(type+"，点按查看原图，长按更多选项");
        round(thumb,look.tint,12);thumb.setClipToOutline(true);
        thumb.setOnClickListener(v->preview(a));
        thumb.setOnLongClickListener(choose);
        card.addView(thumb,new LinearLayout.LayoutParams(dp(146),dp(146)));
        if(event!=null&&a.optInt("size")>2*1024*1024){thumb.setVisibility(View.GONE);open.setVisibility(View.VISIBLE);return;}
        ChatSource c=source;
        Runnable load=()->{
            if(!thumb.isAttachedToWindow()||isDestroyed()||source!=c)return;
            (c instanceof HomeChannel?thumbnails:io).execute(()->{
                try{
                    byte[] bytes=archive(c).fetch(c,a.getString("id"));
                    Bitmap bitmap=thumbnail(bytes,320);
                    ui.post(()->thumb.setImageBitmap(bitmap));
                }catch(Exception ex){ui.post(()->{thumb.setVisibility(View.GONE);open.setVisibility(View.VISIBLE);open.setText("缩略图不可用 · 点此重试原图");});}
            });
        };
        thumb.post(load);
    }
    private void preview(JSONObject a){preview(a,null);}
    private void preview(JSONObject a,byte[] cached){
        if(busy)return;
        setBusy(true);ChatSource c=source;
        runTask(localReader,()->{
            byte[] bytes=cached!=null?cached:archive(c).fetch(c,a.getString("id"));
            File f=File.createTempFile("preview-",".bin",getCacheDir());
            try(FileOutputStream out=new FileOutputStream(f)){out.write(bytes);}
            return f;
        },f->{
            if(!active){f.delete();return;}
            startActivity(new Intent(this,MediaLab.class).putExtra("cache",f.getName()).putExtra("mime",a.optString("mime")));
        },()->setBusy(false));
    }
    private LinearLayout tabRow,playGrid;
    private void showTab(int tab){
        playGrid.removeAllViews();
        for(int i=0;i<4;i++){
            TextView b=(TextView)tabRow.getChildAt(i);
            round(b,i==tab?look.tint:look.surface,18);b.setTextColor(i==tab?green:muted);
            b.setTypeface(i==tab?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);b.setSelected(i==tab);
        }
        LinearLayout row=null;
        int columns=tab==0||getResources().getConfiguration().screenWidthDp<365||getResources().getConfiguration().fontScale>1.15f?3:4;
        for(int i=0;i<Play.tabs[tab].length;i++){
            if(i%columns==0){row=box(true);playGrid.addView(row,-1,-2);}
            String value=Play.tabs[tab][i];
            LinearLayout tile=box(false);tile.setGravity(Gravity.CENTER);
            wash(tile,look.paper,look.tint,18);feedback(tile);
            int idx=java.util.Arrays.asList(ChatLook.actions).indexOf(value);
            if(idx>=0){
                tile.addView(look.badge(idx),-1,dp(57));
            }else{
                TextView icon=label(Play.symbol(value),21,green);icon.setGravity(Gravity.CENTER);
                tile.addView(icon,-1,dp(57));
            }
            TextView name=line(value,value.length()>4?11:13,ink);name.setGravity(Gravity.CENTER);
            name.setPadding(0,0,0,dp(6));tile.addView(name,-1,-2);
            tile.setOnClickListener(v->startPlay(value));
            LinearLayout.LayoutParams cell=new LinearLayout.LayoutParams(0,-2,1);
            cell.setMargins(dp(3),dp(3),dp(3),dp(3));row.addView(tile,cell);
        }
        while(row!=null&&row.getChildCount()<columns)flex(row,new View(this));
        ((ScrollView)playGrid.getParent()).scrollTo(0,0);
        if(gestures.isShown())enter(playGrid,0,10);
    }
    private void sketch(){
        if(busy||capturing)return;
        if(sticker!=null||selected!=null||drawing!=null){toast("请先发送或取消已选附件");return;}
        gestures.setVisibility(View.GONE);
        draft.clearFocus();getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(draft.getWindowToken(),0);
        ScrollView scrollBox=new ScrollView(this);LinearLayout col=box(false);col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(12),dp(6),dp(12),dp(6));scrollBox.addView(col);
        SketchPad pad=new SketchPad(this);
        FrameLayout frame=new FrameLayout(this);round(frame,look.tint,15);frame.setPadding(dp(4),dp(4),dp(4),dp(4));
        frame.addView(pad,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
        col.addView(frame,-1,Math.min(dp(336),getResources().getDisplayMetrics().heightPixels/2));
        LinearLayout swatches=box(true);col.addView(swatches,-1,dp(50));
        int[] colors={0xff263453,0xff446ee9,0xff109271,0xffffa22a,0xffdb4567,0xff9554cd,Color.WHITE};
        String[] names={"墨蓝","蓝色","绿色","橙色","红色","紫色","橡皮擦"};
        for(int i=0;i<colors.length;i++){
            int color=colors[i];
            TextView pen=label(i==0?"✓":color==Color.WHITE?"擦":"",16,color==Color.WHITE?0xff263453:Color.WHITE);
            pen.setContentDescription(names[i]);pen.setPadding(0,0,0,0);pen.setGravity(Gravity.CENTER);round(pen,color,20);
            pen.setOnClickListener(v->{
                for(int j=0;j<swatches.getChildCount()-1;j++)((TextView)swatches.getChildAt(j)).setText("");
                pad.color=color;pen.setText(color==Color.WHITE?"擦✓":"✓");
                if(color!=Color.WHITE)((TextView)swatches.getChildAt(colors.length-1)).setText("擦");
            });
            LinearLayout.LayoutParams cell=new LinearLayout.LayoutParams(0,dp(36),1);cell.setMargins(dp(2),0,dp(2),0);swatches.addView(pen,cell);
        }
        LinearLayout actions=box(true);col.addView(actions,-1,-2);
        flex(actions,button("细笔",false,v->{pad.width=pad.width==9?20:9;((TextView)v).setText(pad.width==9?"细笔":"粗笔");}));
        flex(actions,button("撤销",false,v->pad.undo()));flex(actions,button("清空",false,v->pad.clear()));
        AlertDialog dialog=prompt().setTitle("你画我猜").setView(scrollBox)
            .setNegativeButton("取消",null).setPositiveButton("放入聊天",null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(pad.blank()){toast("先画点什么吧");return;}
            picks.clear();selected=null;sticker=null;drawing=pad.png();chooseGesture("你画我猜");dialog.dismiss();
        });
    }
    private void startPlay(String value){
        if(busy||capturing)return;
        if("你画我猜".equals(value)){
            menu("你画我猜",new String[]{"打开画板","发起邀请或搭配现有图片"},(d,i)->{
                if(i==0)sketch();else{chooseGesture(value);toast("可点 ＋ 选图，也可直接发送邀请");}
            });return;
        }
        if(Play.board(value)){board(value+("五子棋".equals(value)?":v0:":":0:"),false);return;}
        if("猜拳".equals(value)){
            menu("出哪一手？",Play.signs,
                (d,i)->chooseGesture("猜拳·"+Play.signs[i]));return;
        }
        chooseGesture(value);
        if(Play.group(value)==2||java.util.Arrays.asList("真心话","大冒险","故事接龙","谁更了解谁","默契挑战").contains(value)){
            draft.requestFocus();
            draft.post(()->getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(draft,0));
        }

    }
    private void board(String value,boolean readOnly){
        String[] parts=value.split(":",-1);
        if(parts.length!=3)return;
        String game=parts[0],moves=parts[2];int n=Play.size(value);
        int win=Play.winner(moves,n);
        if(win<0)return;
        boolean can=!readOnly&&win==0&&moves.length()%2==0;
        LinearLayout content=box(false);
        Dialog dialog=sheet(game,content);
        String state=moves.isEmpty()?"你执黑先手":Play.summary(value);
        content.addView(label(n==15?"15 × 15   ·   五子连线获胜，长按放大选点":n==7?"轻点一列，棋子落到底部。先连四子获胜":n==4?"横竖斜连成三子的一方输":n==8?"8 × 8   ·   旧版棋局":"横竖斜连成三子获胜",13,ink));
        TextView hint=label(state+(can?"   ·   选好后再确认":""),14,green);
        content.addView(hint);gap(content,6);
        TextView confirm=button("选择落点",true,null);
        confirm.setEnabled(false);confirm.setAlpha(.48f);
        GoBoard grid=new GoBoard(this,n,moves,false,can?(token,coord)->{
            hint.setText(state+"   ·   已选 "+coord);
            confirm.setText("放入聊天  ·  "+coord);
            confirm.setEnabled(true);confirm.setAlpha(1);
            confirm.setOnClickListener(v->{dialog.dismiss();chooseGesture(value+token);});
        }:null);
        content.addView(grid,-1,-2);gap(content,12);
        if(can)content.addView(confirm);
        if(!moves.isEmpty()){
            gap(content,6);
            content.addView(button("新开一局",false,v->{dialog.dismiss();startPlay(game);}));
        }
        dialog.show();
    }
    private View specialCard(String value,boolean mine,JSONObject event){
        String name=Play.name(value);
        int group=Play.group(value);
        LinearLayout card=box(false);card.setMinimumWidth(dp(208));
        card.setPadding(dp(10),dp(10),dp(10),dp(10));
        int color=group==1?0xff994255:group==2?0xff895422:green;
        wash(card,group==1?0xffffe3eb:group==2?0xffffedc0:look.tint,group==1||group==2?Color.WHITE:look.surface,21);feedback(card);
        boolean invite=Play.invitation(value);
        if(invite)card.addView(label("一起玩  ·  游戏邀请",12,muted));
        TextView title=label(Play.symbol(value)+"  "+name,18,color);title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);
        if(group==2&&!event.optString("text","").isEmpty()){
            String message=event.optString("text");
            TextView note=label(message,16,color);
            note.setPadding(dp(6),dp(10),dp(6),dp(14));
            note.setLineSpacing(dp(3),1f);
            if(name.equals("惊喜卡")){
                note.setText("轻点拆开这份惊喜  ✧");
                note.setOnClickListener(v->{
                    note.setText(message);
                    note.setOnClickListener(null);
                    note.setTextIsSelectable(true);
                });
            }else note.setTextIsSelectable(true);
            card.addView(note,-1,-2);
        }
        String summary=Play.summary(value);
        if(!summary.isEmpty())card.addView(label(summary,14,color));
        boolean chess=Play.board(name);
        if(chess&&!invite){
            String[] fields=value.split(":",-1);
            int size=Play.size(value);
            if(fields.length==3&&Play.winner(fields[2],size)>=0){
                GoBoard mini=new GoBoard(this,size,fields[2],true,null);
                LinearLayout.LayoutParams thumb=new LinearLayout.LayoutParams(-1,-2);
                thumb.setMargins(dp(6),dp(4),dp(6),dp(10));card.addView(mini,thumb);
            }
        }
        boolean guess=!mine&&name.equals("你画我猜")&&event.has("attachment");
        String button=invite?(Play.board(name)?"开局 · 你先落子  ›":name.equals("猜拳")?"选择出拳  ›":"一起掷骰子  ›"):guess?"我来猜  ›":chess?"打开棋盘  ›":group==1?"回赠礼物  ›":group==2?"回一张  ›":
            name.equals("故事接龙")?"接着写  ›":group==3?"参与互动  ›":"回一个  ›";
        TextView answer=label(button,13,color);round(answer,group==3?look.surface:Color.WHITE,12);answer.setGravity(Gravity.CENTER);
        card.addView(answer,-1,dp(36));
        card.setOnClickListener(v->{
            if(invite){startPlay(name);return;}
            if(guess){
                if(busy||capturing)return;
                quoting=event;showQuote();draft.requestFocus();
                draft.post(()->getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(draft,0));
            }else if(chess)board(value,mine);
            else if(group==1){if(gestures.getVisibility()!=View.VISIBLE)toggleGestures();showTab(1);}
            else startPlay(name);
        });
        card.setOnLongClickListener(v->{messageMenu(event);return true;});
        return card;
    }
    private void chooseGesture(String value){
        if(busy||capturing)return;
        if(drawing!=null&&!"你画我猜".equals(value)){toast("请先发送或取消手绘图");return;}
        action=value;gestures.setVisibility(View.GONE);selection();enter(chip,0,8);
    }
    private View actionPanel(int index,boolean mine,JSONObject event){
        String value=event.optString("action"),reply=mine?value:Play.replyTo(value);
        LinearLayout panel=box(false),header=box(true);
        round(panel,look.surface,21);panel.setClipToOutline(true);panel.setElevation(dp(1));
        header.setBackgroundColor(look.blend(look.surface,green,look.dark?.17f:.10f));
        header.setPadding(dp(9),dp(8),dp(8),dp(8));
        View icon=index>=0?look.badge(index):label(Play.symbol(value),19,ink);
        header.addView(icon,dp(44),dp(44));
        TextView title=label(value,16,ink);title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(7),0,0,0);flex(header,title);
        header.addView(label("互动",12,green));panel.addView(header,-1,-2);
        String text=event.optString("text","");
        if(!text.isEmpty()){
            TextView caption=label(text,look.font,ink);caption.setLineSpacing(dp(2),1f);
            caption.setPadding(dp(14),dp(10),dp(14),dp(10));panel.addView(caption,-1,-2);
        }
        panel.setOnLongClickListener(v->{messageMenu(event);return true;});
        if(value.startsWith("小屋邀请·")){
            TextView visit=label("进入窗边小屋   ›",14,green);visit.setGravity(Gravity.CENTER);
            visit.setMinHeight(dp(43));panel.addView(visit,-1,-2);
            panel.setOnClickListener(v->openRoom(null));feedback(panel);return panel;
        }
        panel.setOnClickListener(v->chooseGesture(reply));feedback(panel);
        if(!mine){
            LinearLayout choices=box(true);choices.setPadding(dp(7),dp(6),dp(7),dp(7));
            TextView answer=label("回个"+reply,14,green);answer.setGravity(Gravity.CENTER);
            round(answer,look.tint,16);answer.setMinHeight(dp(40));answer.setOnClickListener(v->chooseGesture(reply));
            flex(choices,answer);
            TextView more=label("更多 ›",13,muted);more.setMinHeight(dp(40));more.setGravity(Gravity.CENTER);
            more.setOnClickListener(v->menu("选择回应",Play.tabs[0],(d,i)->chooseGesture(Play.tabs[0][i])));
            choices.addView(more);panel.addView(choices,-1,-2);
        }
        return panel;
    }

    private void toggleGestures(){
        if(busy)return;
        if(gestures.getVisibility()==View.VISIBLE){gestures.setVisibility(View.GONE);return;}
        boolean atEnd=!scroll.canScrollVertically(1);
        draft.clearFocus();
        getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(draft.getWindowToken(),0);
        gestures.setVisibility(View.VISIBLE);enter(gestures,0,24);
        if(atEnd)down();
    }
    @Override public void onBackPressed(){
        if(room!=null){room.onBackPressed();return;}
        if(gestures.getVisibility()==View.VISIBLE)gestures.setVisibility(View.GONE);
        else if(inChat)navigate(false);
        else super.onBackPressed();
    }
    private void configureCapture(){
        if(Build.VERSION.SDK_INT<31)return;
        if(look.prefs.getBoolean("nativeScroll",false)){
            scroll.setScrollCaptureCallback(null);
            scroll.setScrollCaptureHint(View.SCROLL_CAPTURE_HINT_INCLUDE);
        }else ChatCapture.install(scroll,feed,look.paper,freeze->{
            capturing=freeze;
            if(freeze)ui.removeCallbacks(tick);
            else if(active&&!isDestroyed())poll();
        });
    }
    private void captureMode(){
        if(Build.VERSION.SDK_INT<31){toast("请使用手机自带的滚动截图");return;}
        prompt().setTitle("系统长截图兼容模式")
            .setSingleChoiceItems(new String[]{"应用适配 · 按系统要求绘制聊天记录","系统识别 · 由手机控制滚动"},look.prefs.getBoolean("nativeScroll",false)?1:0,(d,i)->{
                look.prefs.edit().putBoolean("nativeScroll",i==1).apply();configureCapture();d.dismiss();
                gestures.setVisibility(View.GONE);draft.clearFocus();
                getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(draft.getWindowToken(),0);
                scroll.post(()->scroll.scrollTo(0,0));
                toast("已切换，请在记录超过一屏时使用系统截图");
            }).setNegativeButton("取消",null).show();
    }
    private void demoInvitation(){
        if(!(source instanceof DemoChat)||busy||capturing)return;
        DemoChat sample=(DemoChat)source;
        String[] games={"五子棋","井字棋","猜拳","掷骰子","重力四连","反井棋"};
        menu("模拟收到游戏邀请",games,(d,i)->{
            setBusy(true);
            task(()->{sample.invite(games[i]);return true;},ok->{if(browsing)page(0);else poll();},()->setBusy(false));
        });
    }
    private void options(){
        if(busy)return;
        boolean canSeed=source instanceof DemoChat&&cursor==0;
        String[] names={"选择图片","选择音频","收藏的表情",canSeed?"载入 620 条分页示例":"准备系统长截图","长截图兼容模式"};
        if(source instanceof DemoChat){names=java.util.Arrays.copyOf(names,6);names[5]="模拟收到游戏邀请";}
        menu("聊天工具",names,(d,i)->{

            if(i<=2)attachmentTool(i);
            if(i==4)captureMode();
            if(i==5)demoInvitation();
            if(i==3){
                if(!canSeed){
                    if(feed.getHeight()<=scroll.getHeight()){toast("当前内容不足一屏");return;}
                    draft.clearFocus();
                    getSystemService(android.view.inputmethod.InputMethodManager.class)
                        .hideSoftInputFromWindow(draft.getWindowToken(),0);
                    scroll.post(()->scroll.scrollTo(0,0));
                    toast("已回到本页开头，请用系统截图并选择滚动截屏");
                    return;
                }
                DemoChat demo=(DemoChat)source;
                setBusy(true);
                task(()->{demo.seed();return demo;},this::reset,()->setBusy(false));
            }
        });
    }
    protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(result==RESULT_OK&&data!=null&&data.getData()!=null&&code>=953&&code<=955){
            if(code==955)diagnostics(data.getData());else backupResult(data.getData(),code==954);return;
        }
        if(result==RESULT_OK&&data!=null&&data.getData()!=null&&code==952&&portraitFile!=null){
            File file=portraitFile;task(()->{try(OutputStream os=getContentResolver().openOutputStream(data.getData())){java.nio.file.Files.copy(file.toPath(),os);}return true;},ok->toast("合照已保存"),()->{});return;
        }
        if(code>=930&&code<934){
            if(room!=null&&result==RESULT_OK&&data!=null&&data.getData()!=null)room.importProp(code-930,data.getData());
            return;
        }
        if(code>=920&&code<924){
            if(room!=null&&result==RESULT_OK&&data!=null&&data.getData()!=null)
                room.importModel((code-920)/2,1+(code-920)%2,data.getData());
            return;
        }
        if(code==82){if(result==RESULT_OK)recreate();return;}
        if(code>=ChatLook.SELF&&code<=ChatLook.HOME&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            setBusy(true);
            task(()->{look.save(code,data.getData());return true;},ok->recreate(),()->setBusy(false));
            return;
        }
        if(code==11&&result==RESULT_OK&&data!=null&&data.getData()!=null){
            if(history.key.equals(importKey))editSticker(new JSONObject(),data.getData());
            else toast("会话已切换，请重新选择图片");
            return;
        }
        if(code==10&&result==RESULT_OK&&data!=null){
            selectFrom(data,false);
        }
    }
    private String importKey;
    private void importSticker(){
        if(busy||source instanceof LocalHistory)return;
        importKey=history.key;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),11);
    }
    private void shelf(){
        if(busy||capturing)return;
        ChatSource c=source;LocalHistory store=history;
        boolean useLocal=c instanceof LocalHistory||c instanceof HomeChannel&&failures>0;
        setBusy(true);
        task(()->{
            if(useLocal)return store.stickers().put("offline",true);
            try{
                JSONObject data=c.stickers();
                if(c instanceof HomeChannel)store.saveStickers(data);
                return data;
            }catch(Exception e){return store.stickers().put("offline",true);}
        },data->stickerSheet(data.optJSONArray("items"),data.optBoolean("offline")),()->setBusy(false));
    }
    private void stickerSheet(JSONArray items,boolean offline){
        if(items==null||items.length()==0){
            if(offline)toast("还没有本机表情，请联网打开一次表情册");
            else prompt().setTitle("表情册").setMessage("可以从相册添加，也可以长按聊天图片收藏。")
                .setPositiveButton("从相册添加",(d,i)->importSticker()).setNegativeButton("关闭",null).show();
            return;
        }
        LocalHistory store=history;ChatSource channel=source;
        LinearLayout column=box(false);column.setPadding(dp(14),dp(6),dp(14),0);
        EditText query=new EditText(this);query.setHint("输入表情名或标签，如 晚安 贴贴");
        query.setSingleLine();query.setTextSize(15);column.addView(query,-1,-2);
        HorizontalScrollView strip=new HorizontalScrollView(this);strip.setHorizontalScrollBarEnabled(false);
        LinearLayout tags=box(true);strip.addView(tags);column.addView(strip,-1,-2);
        TextView info=label("",12,muted);column.addView(info,-1,-2);
        GridView grid=new GridView(this);grid.setNumColumns(3);grid.setVerticalSpacing(dp(7));grid.setHorizontalSpacing(dp(7));
        column.addView(grid,-1,Math.min(dp(390),getResources().getDisplayMetrics().heightPixels/2));
        AlertDialog dialog=prompt().setTitle(offline?"离线表情册":"表情册").setView(column).setNegativeButton("关闭",null).create();
        if(!offline)dialog.setButton(AlertDialog.BUTTON_NEUTRAL,"从相册添加",(android.content.DialogInterface.OnClickListener)(d,i)->importSticker());
        android.util.LruCache<String,Bitmap> cache=new android.util.LruCache<>(28);
        class Gallery extends BaseAdapter {
            final java.util.ArrayList<JSONObject> shown=new java.util.ArrayList<>();
            void filter(String term){
                shown.clear();
                for(int i=0;i<items.length();i++){
                    JSONObject item=items.optJSONObject(i);
                    if(LocalHistory.matchesSticker(item,term))shown.add(item);
                }
                info.setText(shown.isEmpty()?"没有匹配的表情":shown.size()+" 张  ·  "+(offline?"点按预览已保存的图片":"点按加入消息，长按预览或管理"));
                notifyDataSetChanged();grid.setSelection(0);
            }
            public int getCount(){return shown.size();}
            public JSONObject getItem(int position){return shown.get(position);}
            public long getItemId(int position){return position;}
            public View getView(int position,View reused,ViewGroup parent){
                JSONObject item=getItem(position);String id=item.optString("id");
                LinearLayout tile;
                if(reused==null){
                    tile=box(false);round(tile,look.tint,14);tile.setPadding(dp(4),dp(6),dp(4),dp(5));
                    ImageView image=new ImageView(ChatLab.this);image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    tile.addView(image,-1,dp(75));
                    for(int i=0;i<2;i++){
                        TextView name=line("",i==0?13:11,i==0?ink:muted);name.setGravity(Gravity.CENTER);
                        name.setPadding(0,dp(2),0,0);tile.addView(name,-1,-2);
                    }
                }else tile=(LinearLayout)reused;
                ImageView image=(ImageView)tile.getChildAt(0);
                TextView sub=(TextView)tile.getChildAt(2);
                ((TextView)tile.getChildAt(1)).setText(item.optString("label"));sub.setText(tagsText(item));
                Bitmap hit=cache.get(id);image.setImageBitmap(hit);
                Object token=new Object();image.setTag(token);
                if(hit==null)image.post(()->{
                    if(!dialog.isShowing()||image.getTag()!=token||isDestroyed())return;
                    thumbnails.execute(()->{
                        try{
                            byte[] bytes=store.fetch(offline?store:channel,id);
                            Bitmap icon=thumbnail(bytes,224);
                            ui.post(()->{
                                if(!dialog.isShowing()||history!=store)return;
                                cache.put(id,icon);
                                if(image.getTag()==token)image.setImageBitmap(icon);
                            });
                        }catch(Exception failure){ui.post(()->{
                            if(image.getTag()==token)sub.setText(offline?"尚未保存":"加载失败");
                        });}
                    });
                });
                return tile;
            }
        }
        Gallery gallery=new Gallery();grid.setAdapter(gallery);
        gallery.filter("");
        query.addTextChangedListener(new android.text.TextWatcher(){
            public void onTextChanged(CharSequence s,int a,int b,int n){gallery.filter(s.toString());}
            public void beforeTextChanged(CharSequence s,int a,int b,int n){}
            public void afterTextChanged(android.text.Editable s){}
        });
        java.util.LinkedHashSet<String> words=new java.util.LinkedHashSet<>();words.add("");
        for(int i=0;i<items.length();i++){
            JSONArray labels=items.optJSONObject(i).optJSONArray("tags");
            if(labels!=null)for(int n=0;n<labels.length()&&words.size()<25;n++)words.add(labels.optString(n));
        }
        for(String word:words){
            TextView tag=button(word.isEmpty()?"全部":word,false,v->{query.setText(word);query.setSelection(query.length());});
            LinearLayout.LayoutParams cell=new LinearLayout.LayoutParams(-2,dp(38));cell.rightMargin=dp(5);tags.addView(tag,cell);
        }
        grid.setOnItemClickListener((parent,v,i,id)->{
            JSONObject item=gallery.getItem(i);
            if(offline){preview(item);return;}
            if(drawing!=null||selected!=null){toast("请先发送或取消已选附件");return;}
            dialog.dismiss();picks.clear();selected=null;drawing=null;sticker=item;selection();gestures.setVisibility(View.GONE);if(room==null)navigate(true);
        });
        grid.setOnItemLongClickListener((parent,v,i,id)->{
            JSONObject item=gallery.getItem(i);
            if(offline){preview(item);return true;}
            menu(item.optString("label"),new String[]{"查看原图","编辑名称和标签"},(d,n)->{
                if(n==0)preview(item);else{dialog.dismiss();editSticker(item);}
            });return true;
        });
        dialog.show();dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
    }
    private static Bitmap thumbnail(byte[] bytes,int limit)throws IOException{
        BitmapFactory.Options opt=new BitmapFactory.Options();opt.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);
        opt.inJustDecodeBounds=false;opt.inSampleSize=1;
        while(Math.max(opt.outWidth,opt.outHeight)/opt.inSampleSize>limit)opt.inSampleSize*=2;
        Bitmap bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length,opt);
        if(bitmap==null)throw new IOException();
        return bitmap;
    }
    private String tagsText(JSONObject item){
        JSONArray tags=item.optJSONArray("tags");
        StringBuilder out=new StringBuilder();
        if(tags!=null)for(int i=0;i<tags.length();i++)out.append(tags.optString(i)).append(" ");
        return out.toString().trim();
    }
    private void editSticker(JSONObject item){editSticker(item,null);}
    private void editSticker(JSONObject item,Uri image){
        if(source instanceof LocalHistory){toast("连接电脑后可编辑共享表情册");return;}
        EditText name=new EditText(this);name.setSingleLine();name.setText(item.optString("label"));
        name.setHint("表情名称");
        LinearLayout fields=box(false);fields.setPadding(dp(18),dp(8),dp(18),0);fields.addView(name);
        EditText tags=new EditText(this);tags.setHint("添加标签，如 开心 晚安 贴贴");tags.setText(tagsText(item));fields.addView(tags);
        fields.addView(label("标签用空格或逗号分隔，方便对方按情绪找表情",13,muted));
        if(image!=null)fields.addView(label(source instanceof DemoChat?"仅保存到本机演示，不发消息。":"保存时将图片上传到当前会话的共享表情册，不发送聊天消息。",13,green));
        AlertDialog.Builder b=prompt().setTitle("收藏为表情").setView(fields)
            .setPositiveButton("保存",(d,i)->{
                String s=name.getText().toString().trim();
                if(s.isEmpty()||s.length()>36){toast("请输入 1–36 个字");return;}
                java.util.LinkedHashSet<String> words=new java.util.LinkedHashSet<>();
                for(String word:tags.getText().toString().split("[，、,\\s]+"))if(!word.isEmpty()){
                    if(word.length()>16){toast("每个标签最多 16 字");return;}words.add(word);
                }
                if(words.size()>8){toast("最多 8 个标签");return;}
                if(image!=null){
                    ChatSource c=source;setBusy(true);
                    task(()->{
                        String id=upload(c,image,true);
                        c.updateSticker(id,s,false,new JSONArray(words));
                        try{archive(c).saveStickers(c.stickers());return true;}catch(Exception ex){return false;}
                    },saved->toast(saved?"已添加到表情册":"已添加，手机副本待刷新"),()->setBusy(false));
                }else change(item,s,false,words.isEmpty()&&!item.has("label")?null:new JSONArray(words));
            }).setNegativeButton("取消",null);
        if(item.has("label"))b.setNeutralButton("移除",(d,i)->change(item,"",true,null));
        b.show();
    }
    private void change(JSONObject item,String name,boolean remove,JSONArray tags){
        ChatSource c=source;
        LocalHistory store=history;
        task(()->{
            if(c instanceof DemoChat)((DemoChat)c).remember(item);
            c.updateSticker(item.getString("id"),name,remove,tags);
            if(c instanceof HomeChannel){
                try{
                    store.saveStickers(c.stickers());
                    if(!remove)store.pin(c,item.getString("id"));
                }catch(Exception ignored){return false;}
            }
            return true;
        },ok->toast(ok?(remove?"已移除":"已收藏"):"电脑端已更新，离线副本待刷新"),()->{});
    }
    private void clearSelection(){picks.clear();drawing=null;action=null;selected=null;sticker=null;selection();}
    private void selection(){
        String s=action==null?"":Play.name(action)+"  ";
        if(action!=null&&Play.board(Play.name(action))){
            int cell=Play.cells.indexOf(action.charAt(action.length()-1)),n=Play.size(action);
            s+="第 "+(cell/n+1)+" 行 "+(cell%n+1)+" 列  ";
        }else if(action!=null&&action.startsWith("猜拳·"))s+=Play.summary(action)+"  ";
        if(sticker!=null)s+=sticker.has("images")?"待重发  ·  "+sticker.optJSONArray("images").length()+" 张":sticker.has("label")?"表情 · "+sticker.optString("label"):"待重发附件";
        if(selected!=null)s+=picks.isEmpty()?"已选附件":picks.size()+" 张原图";
        if(drawing!=null)s+="手绘图已就绪";
        chip.setVisibility(s.isEmpty()?View.GONE:View.VISIBLE);chip.setText(s+"    × 取消");roomControls();
    }
    private void setBusy(boolean value){
        busy=value;draft.setEnabled(!value);send.setEnabled(!value);send.setText(value?"…":source instanceof LocalHistory?"连接":"发送");roomControls();
    }
    private String upload(ChatSource c,Uri uri)throws Exception{return upload(c,uri,false);}
    private String upload(ChatSource c,Uri uri,boolean asSticker)throws Exception{
        String mime=getContentResolver().getType(uri);
        if(asSticker&&(mime==null||!mime.startsWith("image/")))throw new IOException("type");
        if("audio/mp3".equals(mime))mime="audio/mpeg";
        if("audio/x-wav".equals(mime))mime="audio/wav";
        if("audio/x-m4a".equals(mime))mime="audio/mp4";
        if("application/ogg".equals(mime))mime="audio/ogg";
        if(mime==null||!mime.matches("image/(png|jpeg|gif|webp)|audio/(wav|mpeg|mp4|ogg)"))throw new IOException("type");
        try(InputStream in=getContentResolver().openInputStream(uri);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[32768];int n;
            while((n=in.read(buf))!=-1){
                if(out.size()+n>12582912)throw new IOException("size");
                out.write(buf,0,n);
            }
            if(out.size()==0)throw new IOException("size");
            byte[] bytes=out.toByteArray();
            String mediaId=c.upload(bytes,mime,asSticker).getString("id");
            try{archive(c).keep(mediaId,bytes);}catch(IOException ignored){}
            return mediaId;
        }
    }
    private JSONObject life=new JSONObject();
    private TextView signature;
    private boolean readingLife;
    private Dialog lifeDialog;
    private String lifeTab="post",lifeFilter="";
    private int lifePage;
    private android.content.SharedPreferences album(){return getSharedPreferences("album-"+history.key,MODE_PRIVATE);}
    private void loadLife(){
        readingLife=false;lifeFilter="";
        if(lifeDialog!=null){lifeDialog.dismiss();lifeDialog=null;}
        try{life=new JSONObject(album().getString("book","{}"));}catch(Exception bad){life=new JSONObject();}
        signature.setText(life.optString("status"));signature.setVisibility(signature.length()==0?View.GONE:View.VISIBLE);
    }
    private void applyLife(JSONObject book){
        if(book.optInt("rev")<life.optInt("rev"))return;
        life=book;album().edit().putString("book",book.toString()).apply();
        signature.setText(book.optString("status"));signature.setVisibility(signature.length()==0?View.GONE:View.VISIBLE);
        for(int i=0;i<feed.getChildCount();i++){
            View row=feed.getChildAt(i);
            if(row instanceof SwipeItem)((SwipeItem)row).updateReactions();
        }
        if(lifeDialog!=null&&lifeDialog.isShowing())showLife(lifeTab,lifePage);
    }
    private void refreshLife(Runnable after){
        if(readingLife||!(source instanceof HomeChannel))return;
        readingLife=true;HomeChannel channel=(HomeChannel)source;
        localReader.execute(()->{
            try{
                JSONObject book=channel.life(new JSONObject().put("verb","list"));
                ui.post(()->{if(source==channel&&!isDestroyed()){readingLife=false;applyLife(book);if(after!=null)after.run();}});
            }catch(Exception failure){ui.post(()->{if(source==channel)readingLife=false;});}
        });
    }
    private void lifeChange(String verb,String type,String text,String date,long id,String mediaId,String emoji,boolean like){
        if(!(source instanceof HomeChannel)){toast("连接电脑后才能修改生活册");return;}
        HomeChannel c=(HomeChannel)source;
        task(()->{
            JSONObject change=new JSONObject().put("requestId",HomeChannel.newId()).put("verb",verb).put("type",type)
                .put("text",text).put("date",date).put("mediaId",mediaId).put("like",like).put("emoji",emoji);
            if(id!=0)change.put(verb.equals("react")?"seq":"id",id);
            return c.life(change);
        },r->{applyLife(r);if(verb.equals("add"))toast("已分享至生活册");},()->{});
    }
    private String reactions(JSONObject e,boolean onlyMine){
        JSONArray list=life.optJSONArray("reactions");StringBuilder b=new StringBuilder();
        if(list!=null)for(int i=0;i<list.length();i++){
            JSONObject a=list.optJSONObject(i);
            if(a==null||a.optLong("seq")!=e.optLong("seq"))continue;
            boolean mine="user".equals(a.optString("by"));
            if(onlyMine){if(mine)return a.optString("emoji");continue;}
            b.append(mine?look.self:look.peer).append(" ").append(a.optString("emoji")).append("   ");
        }
        return b.toString().trim();
    }
    private void react(JSONObject e,String emoji){
        lifeChange("react",null,null,null,e.optLong("seq"),null,emoji.equals(reactions(e,true))?"":emoji,false);
    }
    private void reactionLabel(LinearLayout card,JSONObject e){
        TextView v=label(reactions(e,false),12,green);v.setTag("reaction");round(v,look.tint,13);
        v.setVisibility(v.length()==0?View.GONE:View.VISIBLE);card.addView(v);
        v.setOnClickListener(x->messageMenu(e));
    }
    private void showLife(String tab,int page){
        if(lifeDialog!=null)lifeDialog.dismiss();
        if(!lifeTab.equals(tab))lifeFilter="";lifeTab=tab;lifePage=page;
        LinearLayout list=box(false),bar=box(true);Dialog dlg=lifeDialog=sheet("两个人的生活册",list);
        String[] types={"post","photo","date"},labels={"动态","共同相册","纪念日"};
        for(int j=0;j<3;j++){String t=types[j];flex(bar,button(labels[j],t.equals(tab),v->showLife(t,0)));}
        list.addView(bar);gap(list,6);
        boolean photo=tab.equals("photo"),dates=tab.equals("date");
        list.addView(button(photo?"＋  从聊天图片添加":dates?"＋  记下一个日子":"＋  发布新动态",false,v->{
            if(photo){dlg.dismiss();library(1,Long.MAX_VALUE,null);toast("长按图片，选择加入共同相册");}
            else writeLife(tab,null,0);
        }));
        LinearLayout find=box(true);
        EditText words=new EditText(this);words.setText(lifeFilter);words.setSingleLine(true);
        words.setTextSize(14);words.setTextColor(ink);words.setHintTextColor(muted);words.setHint("按月份、标签、事件查找");flex(find,words);
        find.addView(button("搜索",false,v->{lifeFilter=words.getText().toString().trim();showLife(tab,0);}));
        if(!lifeFilter.isEmpty())find.addView(button("清除",false,v->{lifeFilter="";showLife(tab,0);}));
        list.addView(find);
        JSONArray rows=life.optJSONArray("items");int n=0;
        if(rows!=null)for(int i=0;i<rows.length();i++){
            JSONObject item=rows.optJSONObject(i);
            if(!tab.equals(item.optString("type")))continue;
            String month=android.text.format.DateFormat.format("yyyy-MM",item.optLong("at")).toString();
            if(!lifeFilter.isEmpty()&&!(month+" "+item.optString("date")+" "+item.optString("text")+" "+item.optString("comments")).toLowerCase().contains(lifeFilter.toLowerCase()))continue;
            int index=n++;if(index<page*10||index>=(page+1)*10)continue;
            long id=item.optLong("id");boolean own="user".equals(item.optString("by"));
            LinearLayout card=box(false);round(card,look.paper,22);card.setPadding(dp(10),dp(12),dp(10),dp(12));
            LinearLayout head=box(true);head.addView(look.avatar(own),dp(36),dp(36));
            flex(head,line((own?look.self:look.peer)+"   "+android.text.format.DateFormat.format("MM/dd HH:mm",item.optLong("at")),13,muted));
            if(own)head.addView(button("移除",false,v->prompt().setTitle("移除这条记录和评论？").setNegativeButton("取消",null)
                .setPositiveButton("移除",(a,b)->lifeChange("remove",null,null,null,id,null,null,false)).show()));
            card.addView(head);
            if(dates)try{
                java.time.LocalDate day=java.time.LocalDate.parse(item.getString("date"));
                long days=java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(),day);
                card.addView(label(day+"  ·  "+(days>0?"还有 "+days+" 天":days==0?"就是今天":"已过 "+(-days)+" 天"),18,green));
            }catch(Exception ignored){}
            if(!item.optString("text").isEmpty())card.addView(label(item.optString("text"),16,ink));
            JSONObject a=item.optJSONObject("image");
            if(a!=null){
                media(card,a,null);
                if(photo)card.addView(button("放到小屋照片墙",false,v->mountPhoto(a)));
            }
            JSONArray likes=item.optJSONArray("likes");
            boolean liked=likes!=null&&likes.toString().contains("\"user\"");
            LinearLayout line=box(true);card.addView(line);
            flex(line,button((liked?"♥  ":"♡  ")+(likes==null?0:likes.length()),liked,v->lifeChange("like",null,null,null,id,null,null,!liked)));
            flex(line,button("评论",false,v->writeLife("comment",null,id)));
            JSONArray comments=item.optJSONArray("comments");
            if(comments!=null)for(int k=0;k<comments.length();k++){
                JSONObject msg=comments.optJSONObject(k);
                card.addView(label(("user".equals(msg.optString("by"))?look.self:look.peer)+"  ·  "+msg.optString("text"),14,ink));
            }
            gap(list,10);list.addView(card);
        }
        if(n==0)list.addView(label("这里还没有记录",15,muted));
        if(page>0)list.addView(button("上一页",false,v->showLife(tab,page-1)));
        if(n>(page+1)*10)list.addView(button("下一页",false,v->showLife(tab,page+1)));
        list.addView(label(life.has("rev")?"已缓存到本机  ·  在线自动同步":"连接 0.32 电脑插件后同步",12,muted));dlg.show();
    }
    private void writeLife(String type,String media,long id){
        boolean dates="date".equals(type),comment="comment".equals(type);
        LinearLayout body=box(false);EditText editor=new EditText(this);editor.setMinLines(2);
        editor.setHint(comment?"留一句评论":dates?"纪念什么日子":media!=null?"备注或 #标签（选填）":"记录此刻");
        editor.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(comment?400:600)});
        body.addView(editor);
        String[] date={java.time.LocalDate.now().toString()};
        if(dates)body.addView(button(date[0],false,v->{
            java.time.LocalDate a=java.time.LocalDate.parse(date[0]);
            new DatePickerDialog(this,(p,y,m,d)->{date[0]=java.time.LocalDate.of(y,m+1,d).toString();((TextView)v).setText(date[0]);},a.getYear(),a.getMonthValue()-1,a.getDayOfMonth()).show();
        }));
        AlertDialog d=prompt().setTitle(comment?"写评论":"分享到生活册").setView(body).setNegativeButton("取消",null).setPositiveButton("分享",null).create();
        d.show();d.getButton(-1).setOnClickListener(v->{
            String text=editor.getText().toString().trim();
            if(text.isEmpty()&&media==null){editor.setError("请填写内容");return;}
            if(!(source instanceof HomeChannel)){toast("请先连接电脑");return;}
            lifeChange(comment?"comment":"add",type,text,dates?date[0]:null,id,media,null,false);d.dismiss();
        });
    }
    private void mountPhoto(JSONObject photo){
        String[] slots={"左边","中间","右边"};
        menu("照片墙位置",slots,(d,i)->{
            ChatSource channel=source;LocalHistory store=history;
            runTask(localReader,()->{
                Bitmap b=thumbnail(store.fetch(channel,photo.getString("id")),768);
                if(b==null)throw new IOException("type");
                return b;
            },b->{
                album().edit().putString("wall"+i,photo.optString("id")).apply();
                if(room!=null)room.refreshWall();
                toast("已放到小屋照片墙 · "+slots[i]);
            },()->{});
        });
    }
    void wall(RoomGL renderer,android.opengl.GLSurfaceView surface){
        LocalHistory store=history;android.content.SharedPreferences a=album();
        String[] ids={a.getString("wall0",""),a.getString("wall1",""),a.getString("wall2","")};
        localReader.execute(()->{
            Bitmap[] bitmaps=new Bitmap[3];
            for(int i=0;i<3;i++)if(!ids[i].isEmpty())try{bitmaps[i]=thumbnail(store.download(ids[i]),768);}catch(Exception ignored){}
            ui.post(()->{if(!isDestroyed()&&history==store){renderer.photos=bitmaps;surface.requestRender();}});
        });
    }
    void clearWall(){album().edit().remove("wall0").remove("wall1").remove("wall2").apply();}
    void savePortrait(Bitmap b){
        runTask(localReader,()->{
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();b.compress(Bitmap.CompressFormat.JPEG,94,bytes);
            String file="pair-"+System.currentTimeMillis()+".jpg";
            File dest=new File(getFilesDir(),file);java.nio.file.Files.write(dest.toPath(),bytes.toByteArray());
            return dest;
        },dest->portraitOptions(dest,b),()->{});
    }
    private void portraitOptions(File dest,Bitmap b){
            ChatSource c=source;LocalHistory store=history;
            LinearLayout body=box(false);
            ImageView view=new ImageView(this);view.setImageBitmap(b);view.setAdjustViewBounds(true);body.addView(view,-1,-2);
            Dialog d=sheet("合照  ·  已保存在本机",body);
            body.addView(button("另存到手机",false,v->{
                d.dismiss();portraitFile=dest;startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("image/jpeg").putExtra(Intent.EXTRA_TITLE,dest.getName()),952);
            }));
            body.addView(button("分享至共同相册",true,v->{
                if(!(c instanceof HomeChannel)){toast("连接电脑后可分享");return;}
                d.dismiss();task(()->{
                    byte[] data=java.nio.file.Files.readAllBytes(dest.toPath());
                    String id=c.upload(data,"image/jpeg",false).getString("id");store.keep(id,data);return id;
                },id->lifeChange("add","photo","双人合照",null,0,id,null,false),()->{});
            }));d.show();
    }
    void roomAlbum(){showLife("photo",0);}
    void portraits(){
        File[] files=getFilesDir().listFiles(f->f.getName().matches("pair-[0-9]+[.]jpg"));
        if(files==null||files.length==0){toast("还没有合照");return;}
        java.util.Arrays.sort(files,(a,b)->b.getName().compareTo(a.getName()));
        LinearLayout body=box(false);Dialog dialog=sheet("本机合照",body);
        for(File f:files){
            body.addView(button(android.text.format.DateFormat.format("yyyy/MM/dd HH:mm:ss",f.lastModified())+"  ›",false,v->{
                dialog.dismiss();task(()->thumbnail(java.nio.file.Files.readAllBytes(f.toPath()),1250),b->portraitOptions(f,b),()->{});
            }));
        }
        dialog.show();
    }
    private File portraitFile;
    private final java.util.ArrayList<Uri> picks=new java.util.ArrayList<>();
    private boolean content(Uri u){
        return u!=null&&"content".equals(u.getScheme())&&u.getAuthority()!=null;
    }
    private void receiveShare(Intent intent){
        String verb=intent.getAction();
        if(!Intent.ACTION_SEND.equals(verb)&&!Intent.ACTION_SEND_MULTIPLE.equals(verb))return;
        setIntent(new Intent());navigate(true);
        CharSequence t=intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if(t!=null&&t.length()>0&&t.length()+draft.length()<=8000){
            if(draft.length()>0)draft.append("\n");draft.append(t.toString());
        }
        if(intent.getType()!=null&&intent.getType().startsWith("image/"))selectFrom(intent,true);
        else toast("已放入输入框，确认后发送");
    }
    private boolean pasteImages(){
        android.content.ClipData clip=getSystemService(android.content.ClipboardManager.class).getPrimaryClip();
        if(clip==null||!clip.getDescription().hasMimeType("image/*"))return false;
        Intent data=new Intent();data.setClipData(clip);selectFrom(data,true);return true;
    }
    private void selectFrom(Intent data,boolean external){
        java.util.LinkedHashSet<Uri> all=new java.util.LinkedHashSet<>();
        try{
            android.content.ClipData clip=data.getClipData();
            if(clip!=null){
                if(clip.getItemCount()>9){toast("一次最多 9 张图片");return;}
                for(int i=0;i<clip.getItemCount();i++)all.add(clip.getItemAt(i).getUri());
            }
            if(!external)all.add(data.getData());
            else if(Intent.ACTION_SEND_MULTIPLE.equals(data.getAction())){
                java.util.ArrayList<Uri> files=data.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if(files!=null)all.addAll(files);
            }else all.add((Uri)data.getParcelableExtra(Intent.EXTRA_STREAM));
            all.removeIf(u->!content(u));
            if(all.isEmpty()||all.size()>9){toast("一次可选择 1–9 张图片");return;}
            for(Uri u:all){
                String type=getContentResolver().getType(u);
                if(!external)try{getContentResolver().takePersistableUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(SecurityException ignored){}
                if(!external&&type!=null&&type.startsWith("audio/")&&all.size()==1){
                    picks.clear();drawing=null;selected=u;sticker=null;selection();return;
                }
                if(type==null||!type.startsWith("image/")){toast("只能选择图片");return;}
            }
            choosePhotos(new java.util.ArrayList<>(all));
        }catch(RuntimeException denied){toast("无法读取图片，请重新选择");}
    }
    private void recentStrip(LinearLayout parent,Dialog owner){
        LinearLayout links=box(true);
        flex(links,button("媒体库",false,v->{owner.dismiss();library(1,Long.MAX_VALUE,null);}));
        flex(links,button("粘贴图片",false,v->{owner.dismiss();if(!pasteImages())toast("剪贴板没有图片");}));
        flex(links,button("发件箱",false,v->{owner.dismiss();sendList();}));
        String read=Build.VERSION.SDK_INT>=33?"android.permission.READ_MEDIA_IMAGES":"android.permission.READ_EXTERNAL_STORAGE";
        if(checkSelfPermission(read)!=0&&(Build.VERSION.SDK_INT<34||checkSelfPermission("android.permission.READ_MEDIA_VISUAL_USER_SELECTED")!=0)){
            parent.addView(button("允许显示最近图片   ›",false,v->{owner.dismiss();
                requestPermissions(Build.VERSION.SDK_INT>=34?new String[]{read,"android.permission.READ_MEDIA_VISUAL_USER_SELECTED"}:new String[]{read},44);
            }),-1,-2);
        }else{
            LinearLayout heading=box(true);flex(heading,label("最近图片",14,muted));
            if(Build.VERSION.SDK_INT>=34&&checkSelfPermission(read)!=0)heading.addView(button("管理可见照片",false,v->{
                owner.dismiss();requestPermissions(new String[]{read,"android.permission.READ_MEDIA_VISUAL_USER_SELECTED"},44);}));
            java.util.ArrayList<Uri> chosen=new java.util.ArrayList<>(picks);
            TextView ready=button("预览 "+chosen.size(),true,v->{if(!chosen.isEmpty()){owner.dismiss();choosePhotos(chosen);}});
            heading.addView(ready);parent.addView(heading);
            HorizontalScrollView strip=new HorizontalScrollView(this);LinearLayout line=box(true);strip.addView(line);parent.addView(strip);
            runTask(localReader,()->{
                java.util.ArrayList<Uri> rows=new java.util.ArrayList<>();
                Uri table=android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                try(android.database.Cursor c=getContentResolver().query(table,new String[]{"_id"},"mime_type IN ('image/jpeg','image/png','image/gif','image/webp')",null,"date_added DESC, _id DESC")){
                    while(c!=null&&rows.size()<18&&c.moveToNext())rows.add(android.content.ContentUris.withAppendedId(table,c.getLong(0)));
                }
                return rows;
            },rows->{
                for(Uri u:rows){
                    ImageView t=tile(line,u,85);t.setAlpha(chosen.contains(u)?.44f:1f);
                    t.setOnClickListener(v->{
                        if(!chosen.remove(u)){
                            if(chosen.size()>=9){toast("一次最多 9 张");return;}
                            chosen.add(u);
                        }
                        t.setAlpha(chosen.contains(u)?.44f:1f);ready.setText("预览 "+chosen.size());
                    });
                }
                if(rows.isEmpty())line.addView(label("没有可显示的图片，可从下方选择",13,muted));
            },()->{});
        }
        parent.addView(links);
    }
    private ImageView tile(LinearLayout line,Uri u,int size){
        ImageView t=new ImageView(this);t.setScaleType(ImageView.ScaleType.CENTER_CROP);
        round(t,look.tint,14);t.setClipToOutline(true);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(dp(size),dp(size));p.setMargins(dp(3),dp(4),dp(3),dp(4));line.addView(t,p);
        thumbnails.execute(()->{
            try{
                Bitmap b=android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(getContentResolver(),u),(dec,info,src)->{
                    android.util.Size dim=info.getSize();
                    dec.setTargetSampleSize(Math.max(1,Math.max(dim.getWidth(),dim.getHeight())/dp(size)));
                });
                ui.post(()->{if(!isDestroyed())t.setImageBitmap(b);});
            }catch(Exception bad){ui.post(()->t.setImageResource(android.R.drawable.ic_delete));}
        });return t;
    }
    private void choosePhotos(java.util.ArrayList<Uri> list){
        LinearLayout body=box(false);Dialog d=sheet("发送原图  ·  "+list.size(),body);
        for(int i=0;i<list.size();i++){
            int n=i;Uri u=list.get(n);LinearLayout row=box(true);body.addView(row);
            row.addView(label(""+(n+1),15,green));ImageView t=tile(row,u,86);
            t.setOnClickListener(v->{LinearLayout full=box(false);tile(full,u,Math.min(400,(getResources().getDisplayMetrics().widthPixels-dp(60))/dp(1))).setScaleType(ImageView.ScaleType.FIT_CENTER);sheet("原图预览",full).show();});
            if(n>0)flex(row,button("上移",false,v->{java.util.Collections.swap(list,n,n-1);d.dismiss();choosePhotos(list);}));
            flex(row,button("移除",false,v->{list.remove(n);d.dismiss();if(!list.isEmpty())choosePhotos(list);}));
        }
        body.addView(button("放入聊天  ·  每张最多 12 MB",true,v->{
            picks.clear();picks.addAll(list);selected=picks.get(0);sticker=null;drawing=null;selection();d.dismiss();
            if(room!=null)room.chat.openComposer();
        }),-1,-2);d.show();
    }
    private void library(int kind,long before,java.time.LocalDate day){
        LocalHistory store=history;
        runTask(localReader,()->store.search("",before,kind,day,java.time.ZoneId.systemDefault()),rows->{
            LinearLayout body=box(false),tabs=box(true);Dialog d=sheet("聊天媒体库",body);body.addView(tabs);
            for(int i:new int[]{1,2,4}){int k=i;flex(tabs,button(k==1?"图片":k==2?"语音":"附件",kind==k,v->{d.dismiss();library(k,Long.MAX_VALUE,day);}));}
            flex(tabs,button(day==null?"日期":"全部",false,v->{d.dismiss();
                if(day!=null){library(kind,Long.MAX_VALUE,null);return;}
                java.time.LocalDate t=java.time.LocalDate.now();
                new DatePickerDialog(this,(a,y,m,b)->library(kind,Long.MAX_VALUE,java.time.LocalDate.of(y,m+1,b)),t.getYear(),t.getMonthValue()-1,t.getDayOfMonth()).show();
            }));
            if(rows.length()==0)body.addView(label("这段时间还没有本地记录",14,muted));
            for(int i=0;i<Math.min(30,rows.length());i++){
                JSONObject e=rows.optJSONObject(i);
                body.addView(button(android.text.format.DateFormat.format("yyyy/MM/dd HH:mm",e.optLong("time"))+"  "+sender(e)+"  ›",false,v->{d.dismiss();navigate(true);locate(e.optLong("seq"));}));
                JSONArray images=e.optJSONArray("images");
                if(images!=null)for(int j=0;j<images.length();j++)media(body,images.optJSONObject(j),e);
                else media(body,e.optJSONObject("attachment"),e);
            }
            if(rows.length()>30)body.addView(button("更早的记录",false,v->{d.dismiss();library(kind,rows.optJSONObject(29).optLong("seq"),day);}));
            d.setOnDismissListener(x->stopVoice());d.show();
        },()->{});
    }
    private java.util.Set<Long> bufferedSeq=new java.util.HashSet<>();
    private final class SwipeItem extends FrameLayout{
        TextView heading;String original;
        void updateDelivery(){
            if(heading==null)return;
            boolean queued=bufferedSeq.contains(row.optLong("seq"));
            heading.setText(original+(queued?"  待处理":"  ✓"));
            heading.setContentDescription(original+(queued?" 等待合并处理":" 电脑已接收"));
        }
        float x,y;boolean swiping;final JSONObject row;
        void updateReactions(){
            TextView v=findViewWithTag("reaction");
            if(v!=null){v.setText(reactions(row,false));v.setVisibility(v.length()==0?View.GONE:View.VISIBLE);}
        }
        SwipeItem(JSONObject e){super(ChatLab.this);row=e;}
        public boolean onInterceptTouchEvent(MotionEvent e){
            if(e.getActionMasked()==0){x=e.getRawX();y=e.getRawY();swiping=false;}
            if(!capturing&&!busy&&e.getActionMasked()==2&&x-e.getRawX()>dp(18)&&x-e.getRawX()>2*Math.abs(y-e.getRawY())){
                getParent().requestDisallowInterceptTouchEvent(true);swiping=true;return true;
            }
            return false;
        }
        public boolean onTouchEvent(MotionEvent e){
            if(!swiping)return true;
            float dx=Math.min(dp(66),Math.max(0,x-e.getRawX()));
            if(e.getActionMasked()==2)setTranslationX(-dx);
            else if(e.getActionMasked()==1||e.getActionMasked()==3){
                swiping=false;animate().translationX(0).setDuration(160).start();
                if(e.getActionMasked()==1&&dx>dp(44)){performHapticFeedback(1);quoting=row;showQuote();draft.requestFocus();}
            }
            return true;
        }
    }
    private TextView sending;
    private static final ExecutorService uploads=Executors.newSingleThreadExecutor();
    private static final java.util.Set<String> running=java.util.Collections.newSetFromMap(new ConcurrentHashMap<String,Boolean>());
    private android.content.SharedPreferences outbox(){return getSharedPreferences("out-"+history.key,MODE_PRIVATE);}
    private void refreshOutbox(){
        if(history==null)return;
        android.content.SharedPreferences p=outbox();
        int size=p.getAll().size(),inProgress=0;
        for(String id:p.getAll().keySet())if(running.contains(id))inProgress++;
        sending.setVisibility(size==0?View.GONE:View.VISIBLE);
        sending.setText((inProgress>0?"发送中 "+inProgress+"  ":"")+(size>inProgress?"待核对 / 失败 "+(size-inProgress):"")+"   ·   查看发件箱  ›");
    }
    private void sendList(){
        LinearLayout body=box(false);Dialog dlg=sheet("发件箱",body);
        android.content.SharedPreferences p=outbox();
        if(p.getAll().isEmpty())body.addView(label("没有待发送的消息",15,muted));
        java.util.List<JSONObject> rows=new java.util.ArrayList<>();
        for(String key:p.getAll().keySet())try{rows.add(new JSONObject(p.getString(key,"")));}catch(Exception ignored){}
        rows.sort((a,b)->Long.compare(a.optLong("at"),b.optLong("at")));
        for(JSONObject job:rows){
            String id=job.optString("requestId");boolean working=running.contains(id);
            String name=job.optString("text",job.optString("action","附件"));
            body.addView(label(name.substring(0,Math.min(name.length(),80)),16,ink));
            body.addView(label(working?"排队 / 上传中":job.optString("error","等待核对上次投递"),13,muted));
            if(!working){
                LinearLayout line=box(true);body.addView(line);
                flex(line,button("查回执并重试",true,v->{dlg.dismiss();enqueue(job,true);}));
                flex(line,button("移除",false,v->prompt().setTitle("移除本机待发记录？").setMessage("不会撤回已送达的消息。")
                    .setPositiveButton("移除",(a,b)->{if(!running.contains(id))p.edit().remove(id).apply();dlg.dismiss();refreshOutbox();}).setNegativeButton("取消",null).show()));
            }
        }
        dlg.show();
    }
    private void enqueue(JSONObject job,boolean retry){
        ChatSource c=source;LocalHistory store=history;
        if(c instanceof LocalHistory){toast("请先连接原会话");return;}
        String id=job.optString("requestId");android.content.SharedPreferences p=outbox();
        if(!running.add(id))return;
        p.edit().putString(id,job.toString()).apply();refreshOutbox();
        uploads.execute(()->{
            boolean success=false;
            try{
                if(!p.edit().putString(id,job.toString()).commit())throw new IOException("storage");
                String result=retry&&c instanceof HomeChannel?((HomeChannel)c).receipt(id).getString("status"):"unknown";
                if("unknown".equals(result)){
                    JSONArray files=job.optJSONArray("files"),ids=job.optJSONArray("ids");
                    if(ids==null){ids=new JSONArray();job.put("ids",ids);}
                    if(files!=null)for(int i=ids.length();i<files.length();i++){
                        Uri u=Uri.parse(files.getString(i));if(!content(u))throw new IOException("type");
                        ids.put(upload(c,u));p.edit().putString(id,job.toString()).apply();
                    }
                    if(job.has("sketch")&&ids.length()==0){
                        byte[] bytes=android.util.Base64.decode(job.getString("sketch"),0);
                        String mid=c.upload(bytes,"image/png",false).getString("id");
                        ids.put(mid);store.keep(mid,bytes);p.edit().putString(id,job.toString()).apply();
                    }
                    String msg=job.optString("text",null),act=job.optString("action",null);
                    Long quote=job.has("replyTo")?job.getLong("replyTo"):null;
                    if(ids.length()>1&&!(c instanceof HomeChannel))throw new IOException("type");
                    JSONObject r=ids.length()>1?((HomeChannel)c).sendGroup(id,msg,act,quote,null,ids):c.submit(id,msg,act,quote,ids.optString(0,null));
                    result=r.getString("status");
                }
                if(accepted(result)){success=true;p.edit().remove(id).commit();}
                else job.put("error","投递未确认，请先核对记录，系统不会自动重发");
            }catch(Exception bad){
                try{job.put("error",bad instanceof HomeChannel.Failure&&((HomeChannel.Failure)bad).status==404?"请检查插件版本和图片是否可用":reason(bad));}catch(Exception ignored){}
            }finally{
                if(!success)p.edit().putString(id,job.toString()).apply();
                running.remove(id);
                final boolean ok=success;
                ui.post(()->{
                    if(isDestroyed()||!history.key.equals(store.key))return;
                    refreshOutbox();
                    if(ok){
                        if(room!=null)room.chat.followSend();
                        if(browsing&&room==null)page(0);else{poll();if(room==null)down();}
                        if(p.getAll().isEmpty()){
                            sending.setText("电脑已接收  ·  查看发件箱");sending.setVisibility(View.VISIBLE);
                            ui.postDelayed(this::refreshOutbox,2500);
                        }
                    }else toast("未确认送达，请检查发件箱");
                });
            }
        });
    }
    private void send(){
        if(source instanceof LocalHistory){settings();return;}
        if(busy)return;
        String text=draft.getText().toString().trim();
        if(text.isEmpty()&&action==null&&selected==null&&sticker==null&&drawing==null)return;
        if(Play.group(action)==2&&text.isEmpty()){toast("先写下卡片内容");return;}
        if(text.length()>8000){toast("文字最多 8000 字");return;}
        try{
            String id=HomeChannel.newId();
            JSONObject job=new JSONObject().put("requestId",id).put("at",System.currentTimeMillis()).put("text",text.isEmpty()?null:text).put("action",action);
            if(quoting!=null)job.put("replyTo",quoting.getLong("seq"));
            if(drawing!=null)job.put("sketch",android.util.Base64.encodeToString(drawing,android.util.Base64.NO_WRAP));
            else if(selected!=null){
                JSONArray files=new JSONArray();
                if(picks.isEmpty())files.put(selected.toString());else for(Uri u:picks)files.put(u.toString());
                job.put("files",files);
            }else if(sticker!=null)job.put("ids",sticker.has("images")?sticker.getJSONArray("images"):new JSONArray().put(sticker.getString("id")));
            if(room!=null&&action!=null&&action.startsWith("小屋邀请·"))room.sentInvite(action,id);
            enqueue(job,false);
            draft.setText("");saveDraft();clearSelection();quoting=null;showQuote();
        }catch(JSONException bad){toast("未能创建待发消息");}
    }
    private boolean accepted(String state){return "queued".equals(state)||"replied".equals(state);}
    private final android.net.ConnectivityManager.NetworkCallback network=new android.net.ConnectivityManager.NetworkCallback(){
        public void onAvailable(android.net.Network n){refresh();}
        public void onLost(android.net.Network n){refresh();}
        private void refresh(){ui.post(()->{
            if(active&&source instanceof HomeChannel){failures=0;ui.removeCallbacks(tick);ui.postDelayed(tick,350);}
        });}
    };
    protected void onResume(){
        super.onResume();active=true;InboxService.visibility(this,true,cursor);poll();
        if(room!=null)room.resume();
        try{getSystemService(android.net.ConnectivityManager.class).registerDefaultNetworkCallback(network);}catch(RuntimeException ignored){}
    }
    protected void onPause(){if(room!=null)room.pause();saveDraft();try{getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(network);}catch(RuntimeException ignored){}stopVoice();active=false;InboxService.visibility(this,false,cursor);ui.removeCallbacks(tick);super.onPause();}
    protected void onDestroy(){if(room!=null)room.close();ui.removeCallbacksAndMessages(null);generation++;batch++;mediaSync.shutdownNow();localReader.shutdownNow();olderPages.shutdownNow();io.shutdownNow();thumbnails.shutdownNow();super.onDestroy();}
}
