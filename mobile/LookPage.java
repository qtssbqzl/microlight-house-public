package home.channel;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

public final class LookPage extends Activity {
    private ChatLook look;
    private int tab;
    private boolean writing;
    private ScrollView scroll;
    private LinearLayout body;
    private final Bitmap[] backgrounds=new Bitmap[2];
    private final ImageView[] thumbnails=new ImageView[2];
    private ImageView wall;

    protected void onCreate(Bundle state){
        super.onCreate(state);
        if(state!=null){tab=state.getInt("tab");if(state.getBoolean("changed"))changed();}
        render(false);
        ChatLook source=look;
        new Thread(()->{
            for(int i=0;i<2;i++){
                int index=i;
                Bitmap image=source.read(ChatLook.WALL+i);
                runOnUiThread(()->{
                    if(isDestroyed()||backgrounds[index]!=null)return;
                    backgrounds[index]=image;
                    displayWalls();
                });
            }
        }).start();
    }
    protected void onSaveInstanceState(Bundle out){
        super.onSaveInstanceState(out);out.putInt("tab",tab);out.putBoolean("changed",dirty);
    }
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout box(boolean row){
        LinearLayout v=new LinearLayout(this);v.setOrientation(row?0:1);
        v.setGravity(row?Gravity.CENTER_VERTICAL:Gravity.TOP);return v;
    }
    private void weight(LinearLayout parent,View view){
        parent.addView(view,new LinearLayout.LayoutParams(0,-2,1));
    }
    private TextView text(String s,int size,int color){
        TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(color);
        t.setGravity(Gravity.CENTER);return t;
    }
    private void round(View v,int fill,int radius){
        GradientDrawable bg=new GradientDrawable();bg.setColor(fill);bg.setCornerRadius(dp(radius));v.setBackground(bg);
    }
    private void pad(View v,int x,int y){v.setPadding(dp(x),dp(y),dp(x),dp(y));}
    private void gap(LinearLayout box,int h){box.addView(new View(this),-1,dp(h));}
    private void title(String name){
        TextView label=text(name,16,look.ink);label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setGravity(Gravity.START);pad(label,3,10);body.addView(label);
    }
    private void change(String key,int value){
        if(look.prefs.getInt(key,-1)==value)return;
        look.prefs.edit().putInt(key,value).apply();render(true);
    }
    private LinearLayout segments(String[] names,int active,boolean tabs){
        LinearLayout row=box(true);round(row,look.tint,26);pad(row,3,3);
        for(int i=0;i<names.length;i++){
            int n=i;
            TextView t=text(names[i],14,i==active?look.accent:look.muted);t.setMinHeight(dp(44));
            if(i==active){round(t,look.surface,24);t.setTypeface(Typeface.DEFAULT_BOLD);t.setSelected(true);}
            t.setOnClickListener(v->{
                if(n==active)return;
                if(!tabs){change("mode",n);return;}
                int dx=n>tab?12:-12;tab=n;render(false);
                if(android.animation.ValueAnimator.areAnimatorsEnabled()){
                    body.setTranslationX(dp(dx));body.setAlpha(.4f);
                    body.animate().translationX(0).alpha(1).setDuration(175).start();
                }
            });
            weight(row,t);
        }
        return row;
    }
    private void render(boolean keep){
        if(keep)changed();
        int y=keep?scroll.getScrollY():0;
        look=new ChatLook(this);
        getWindow().setStatusBarColor(look.surface);getWindow().setNavigationBarColor(look.paper);
        getWindow().getDecorView().setSystemUiVisibility(look.dark?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout page=box(false);page.setBackgroundColor(look.paper);
        LinearLayout bar=box(true);bar.setBackgroundColor(look.surface);
        TextView back=text("←",24,look.ink);back.setContentDescription("返回");back.setOnClickListener(v->finish());
        bar.addView(back,dp(52),dp(54));
        TextView heading=text("外观",19,look.ink);heading.setTypeface(Typeface.DEFAULT_BOLD);bar.addView(heading);
        TextView packs=text("资源包",14,look.accent);packs.setMinHeight(dp(48));pad(packs,12,0);
        packs.setOnClickListener(v->packs());
        weight(bar,new View(this));bar.addView(packs);
        page.addView(bar,-1,-2);
        scroll=new ScrollView(this);scroll.setVerticalScrollBarEnabled(false);page.addView(scroll,-1,-1);
        LinearLayout content=box(false);pad(content,15,14);scroll.addView(content);
        content.addView(preview(),-1,-2);gap(content,12);
        content.addView(segments(new String[]{"主题","气泡","细节","背景"},tab,true));gap(content,12);
        body=box(false);pad(body,12,9);round(body,look.surface,22);content.addView(body,-1,-2);
        thumbnails[0]=thumbnails[1]=null;
        if(tab==0)themes();else if(tab==1)bubbles();else if(tab==2)details();else walls();
        displayWalls();
        TextView reset=text("恢复默认外观（保留背景图）",14,look.accent);reset.setMinHeight(dp(56));
        reset.setOnClickListener(v->{
            android.content.SharedPreferences.Editor ed=look.prefs.edit();
            for(String key:new String[]{"theme","mode","shape","font","avatar","corner","shade","large","waves"})ed.remove(key);
            ed.apply();changed();render(false);
        });
        content.addView(reset);setContentView(page);
        ScrollView current=scroll;
        if(y>0)current.post(()->current.scrollTo(0,y));
    }
    private View sample(String s,boolean mine,int shape){
        TextView msg=text(s,look.font,look.ink);
        if(!mine&&shape>=4)return look.peerMessage(msg,shape);
        look.bubble(msg,mine,shape);pad(msg,13,9);return msg;
    }
    private FrameLayout preview(){
        FrameLayout card=new FrameLayout(this);round(card,look.tint,23);card.setClipToOutline(true);
        wall=new ImageView(this);card.addView(wall,-1,-1);
        LinearLayout lines=box(false);pad(lines,12,12);
        for(boolean mine:new boolean[]{true,false}){
            FrameLayout row=new FrameLayout(this);
            int side=mine?Gravity.RIGHT:Gravity.LEFT;
            row.addView(look.avatar(mine),new FrameLayout.LayoutParams(look.size,look.size,side|Gravity.TOP));
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-2,-2,side|Gravity.TOP);
            if(mine)lp.rightMargin=look.size+dp(8);else lp.leftMargin=look.size+dp(8);
            row.addView(sample(mine?"我回来啦":"欢迎回来呀～",mine,look.shape),lp);
            lines.addView(row,-1,-2);if(mine)gap(lines,7);
        }
        card.addView(lines,-1,-2);return card;
    }
    private void themes(){
        title("明暗模式");body.addView(segments(ChatLook.modes,look.mode,false));gap(body,6);
        title("主题色");
        for(int start=0;start<ChatLook.themes.length;start+=4){
            LinearLayout row=box(true);body.addView(row,-1,-2);
            for(int i=start;i<start+4;i++){
                if(i>=ChatLook.themes.length||i==ChatLook.PACK_THEME&&look.customPalette==null){weight(row,new View(this));continue;}
                int n=i;boolean active=i==look.theme;
                LinearLayout tile=box(false);tile.setGravity(Gravity.CENTER);pad(tile,0,7);
                int[] p=look.colors(i);
                FrameLayout ring=new FrameLayout(this);
                GradientDrawable outline=new GradientDrawable();outline.setShape(GradientDrawable.OVAL);
                if(active)outline.setStroke(dp(2),look.accent);ring.setBackground(outline);
                TextView swatch=text(active?"✓":"",21,look.dark?0xff162030:Color.WHITE);
                round(swatch,look.dark?look.blend(p[0],p[2],.66f):p[0],20);
                ring.addView(swatch,new FrameLayout.LayoutParams(dp(34),dp(34),Gravity.CENTER));
                tile.addView(ring,dp(44),dp(44));gap(tile,4);
                tile.addView(text(ChatLook.themes[i],12,active?look.accent:look.muted));
                tile.setSelected(active);tile.setOnClickListener(v->change("theme",n));weight(row,tile);
            }
        }
    }
    private void bubbles(){
        title("对方气泡");
        for(int i=0;i<ChatLook.bubbles.length;i++){
            if(i==ChatLook.PACK_BUBBLE&&look.customBubble==null)continue;
            int n=i;LinearLayout row=box(true);pad(row,6,4);row.setMinimumHeight(dp(62));
            boolean active=i==look.shape;round(row,active?look.tint:look.paper,17);
            FrameLayout area=new FrameLayout(this);area.addView(sample("你好呀",false,i),new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER));
            weight(row,area);
            row.addView(text(ChatLook.bubbles[i]+(active?"  ✓":""),14,active?look.accent:look.ink),dp(105),-2);
            row.setSelected(active);row.setOnClickListener(v->change("shape",n));body.addView(row,-1,-2);gap(body,6);
        }
    }
    private boolean dirty;
    private void changed(){dirty=true;setResult(RESULT_OK);}
    private void details(){
        slider("消息字号","font",14,22,16," sp");
        slider("头像大小","avatar",36,60,look.prefs.getBoolean("large",true)?50:38," dp");
        slider("头像圆角","corner",0,24,24," dp");
        slider("背景遮罩","shade",0,90,35,"%");
        Switch waves=new Switch(this);waves.setText("主页海浪装饰");waves.setTextColor(look.ink);
        waves.setChecked(look.prefs.getBoolean("waves",true));
        waves.setOnCheckedChangeListener((v,on)->{look.prefs.edit().putBoolean("waves",on).apply();changed();});
        body.addView(waves,-1,dp(52));
    }
    private void slider(String name,String key,int min,int max,int fallback,String unit){
        LinearLayout row=box(true);TextView label=text(name,15,look.ink);label.setGravity(Gravity.START);
        weight(row,label);TextView count=text("",14,look.accent);row.addView(count);body.addView(row,-1,dp(32));
        SeekBar seek=new SeekBar(this);seek.setMin(min);seek.setMax(max);seek.setContentDescription(name);
        seek.setThumbTintList(ColorStateList.valueOf(look.accent));seek.setProgressTintList(ColorStateList.valueOf(look.accent));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(look.tint));
        SeekBar.OnSeekBarChangeListener listener=new SeekBar.OnSeekBarChangeListener(){
            boolean dragging;
            public void onStartTrackingTouch(SeekBar v){dragging=true;}
            public void onStopTrackingTouch(SeekBar v){dragging=false;change(key,v.getProgress());}
            public void onProgressChanged(SeekBar v,int n,boolean user){
                count.setText(key.equals("corner")&&n==24?"圆形":n+unit);
                if(user&&!dragging)change(key,n);
            }
        };
        seek.setProgress(look.prefs.getInt(key,fallback));listener.onProgressChanged(seek,seek.getProgress(),false);
        seek.setOnSeekBarChangeListener(listener);body.addView(seek,-1,dp(45));
    }
    private void display(ImageView view,Bitmap image){
        if(view==null)return;
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);view.setImageBitmap(image);
        view.setAlpha(1f-look.prefs.getInt("shade",35)/100f);
    }
    private void displayWalls(){
        display(wall,backgrounds[0]);
        for(int i=0;i<2;i++)display(thumbnails[i],backgrounds[i]);
    }
    private void walls(){
        for(int i=0;i<2;i++){
            int index=i,slot=ChatLook.WALL+i;
            title(i==0?"聊天背景":"主页背景");
            LinearLayout row=box(true);body.addView(row);gap(body,12);
            ImageView thumb=thumbnails[i]=new ImageView(this);round(thumb,look.tint,14);thumb.setClipToOutline(true);
            row.addView(thumb,dp(76),dp(68));row.addView(new View(this),dp(9),1);
            TextView choose=text("选择图片",14,look.accent);round(choose,look.tint,20);choose.setMinHeight(dp(44));
            choose.setOnClickListener(v->{
                if(!writing)startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"),slot);
            });
            weight(row,choose);
            TextView clear=text("恢复默认",14,look.muted);clear.setMinHeight(dp(44));
            clear.setOnClickListener(v->{
                if(writing)return;
                look.clear(slot);backgrounds[index]=null;changed();displayWalls();
            });
            weight(row,clear);
        }
    }
    private static final int INSTALL_PACK=971;
    private void packs(){
        if(writing)return;
        LinearLayout list=box(false);pad(list,16,8);
        ScrollView pane=new ScrollView(this);pane.addView(list);
        android.app.AlertDialog dlg=new android.app.AlertDialog.Builder(this).setTitle("小屋资源管理")
            .setView(pane).setNegativeButton("关闭",null)
            .setPositiveButton("导入社区 ZIP",(d,v)->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),INSTALL_PACK)).create();
        list.addView(text("主题、气泡和家具从 ZIP 导入。角色在小屋衣橱中替换。",14,look.muted));
        android.content.SharedPreferences prefs=getSharedPreferences("window-room",0);
        for(int i=0;i<10;i++){
            int n=i;
            boolean skin=i<2,model=i>=6;int who=(i-6)/2,slot=(i-6)%2+1;
            String key=i==0?"packTheme":"packBubble";
            java.io.File file=skin?null:model?RoomModels.file(this,who,slot):RoomModels.propFile(this,i-2);
            String name=i==0?"主题":i==1?"气泡":model?(who==0?look.peer:look.self)+" · 模型 "+slot:RoomPlan.NAMES[RoomPlan.CUSTOM+i-2];
            String info=skin?look.prefs.getString(key+"Info",null):model?prefs.getString("modelInfo"+who+slot,"本机导入 · 未提供署名"):prefs.getString("propInfo"+(i-2),"本机导入");
            if(skin?info==null:!file.isFile())continue;
            gap(list,10);LinearLayout card=box(false);round(card,look.tint,19);pad(card,14,12);
            card.addView(text(name,16,look.ink));card.addView(text(info,13,look.muted));
            LinearLayout actions=box(true);card.addView(actions);
            if(skin||model){
                TextView enable=text("启用",15,look.accent);enable.setMinHeight(dp(44));weight(actions,enable);
                enable.setOnClickListener(v->{
                    if(model)prefs.edit().putInt("wear"+who,slot).apply();
                    else look.prefs.edit().putInt(n==0?"theme":"shape",n==0?ChatLook.PACK_THEME:ChatLook.PACK_BUBBLE).apply();
                    changed();dlg.dismiss();render(true);
                });
            }
            TextView remove=text("移除",15,look.accent);remove.setMinHeight(dp(44));weight(actions,remove);
            remove.setOnClickListener(v->new android.app.AlertDialog.Builder(this).setTitle("从本机移除"+name+"？")
                .setMessage("保留原始导入文件。已启用的资源会切回默认样式。").setNegativeButton("取消",null)
                .setPositiveButton("移除",(d,j)->{
                    if(skin){
                        android.content.SharedPreferences.Editor ed=look.prefs.edit();
                        for(String k:look.prefs.getAll().keySet())if(k.startsWith(key))ed.remove(k);
                        if(n==0&&look.theme==ChatLook.PACK_THEME)ed.putInt("theme",0);
                        if(n==1&&look.shape==ChatLook.PACK_BUBBLE)ed.putInt("shape",0);
                        ed.apply();
                    }else{
                        if(!file.delete()){Toast.makeText(this,"移除失败",Toast.LENGTH_SHORT).show();return;}
                        android.content.SharedPreferences.Editor ed=prefs.edit();
                        if(model){if(prefs.getInt("wear"+who,0)==slot)ed.putInt("wear"+who,0);ed.remove("modelInfo"+who+slot);}
                        else ed.remove("propInfo"+(n-2));
                        ed.apply();
                    }
                    changed();dlg.dismiss();render(true);packs();
                }).show());
            list.addView(card);
        }
        if(list.getChildCount()==1)list.addView(text("暂无已导入的资源",15,look.ink));
        dlg.show();
    }
    private void store(android.content.SharedPreferences.Editor ed,String key,int[] data,String credit){
        for(int i=0;i<data.length;i++)ed.putInt(key+i,data[i]);
        ed.putString(key+"Info",credit);
    }
    private void packError(){
        runOnUiThread(()->{writing=false;if(!isDestroyed())Toast.makeText(this,"资源包无法导入，请检查格式、配色和贴图大小",Toast.LENGTH_LONG).show();});
    }
    private void applyPack(RoomPack pack){
        writing=true;
        new Thread(()->{
            try{
                if(pack.glb!=null)RoomModels.installProp(this,pack.glb,pack.slot,pack.info());
                android.content.SharedPreferences.Editor ed=look.prefs.edit();
                if(pack.palette!=null){store(ed,"packTheme",pack.palette,pack.info());ed.putInt("theme",ChatLook.PACK_THEME);}
                if(pack.bubble!=null){store(ed,"packBubble",pack.bubble,pack.info());ed.putInt("shape",ChatLook.PACK_BUBBLE);}
                ed.apply();
                runOnUiThread(()->{
                    writing=false;if(isDestroyed())return;
                    changed();render(false);
                    Toast.makeText(this,pack.glb==null?"已应用，可在主题和气泡分页切换":"已应用，家具在小屋「布置 → 导入」中",Toast.LENGTH_LONG).show();
                });
            }catch(Exception|OutOfMemoryError|StackOverflowError bad){packError();}
        },"apply-pack").start();
    }
    private void inspectPack(android.net.Uri uri){
        writing=true;
        new Thread(()->{
            try(java.io.InputStream in=getContentResolver().openInputStream(uri)){
                RoomPack pack=RoomPack.parse(in);
                runOnUiThread(()->{
                    writing=false;if(isDestroyed()||isFinishing())return;
                    new android.app.AlertDialog.Builder(this).setTitle("应用资源包？").setMessage(pack.description())
                        .setNegativeButton("取消",null).setPositiveButton("应用",(d,k)->applyPack(pack)).show();
                });
            }catch(Exception|OutOfMemoryError|StackOverflowError bad){packError();}
        },"inspect-pack").start();
    }
    protected void onActivityResult(int slot,int result,Intent data){
        super.onActivityResult(slot,result,data);
        if(slot==INSTALL_PACK&&result==RESULT_OK&&data!=null&&data.getData()!=null){inspectPack(data.getData());return;}
        if(result!=RESULT_OK||data==null||data.getData()==null||(slot!=ChatLook.WALL&&slot!=ChatLook.HOME))return;
        writing=true;
        ChatLook source=look;
        new Thread(()->{
            try{
                source.save(slot,data.getData());Bitmap image=source.read(slot);
                runOnUiThread(()->{
                    writing=false;if(isDestroyed())return;
                    backgrounds[slot-ChatLook.WALL]=image;changed();displayWalls();
                });
            }catch(Exception ex){
                runOnUiThread(()->{writing=false;Toast.makeText(this,"无法读取图片，请换一张",Toast.LENGTH_SHORT).show();});
            }
        }).start();
    }
    public void finish(){
        if(writing){Toast.makeText(this,"正在处理文件",Toast.LENGTH_SHORT).show();return;}
        super.finish();
    }
}
