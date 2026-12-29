package home.channel;

import android.app.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import android.graphics.*;
import android.net.Uri;
import android.media.MediaPlayer;
import android.content.Intent;
import android.content.SharedPreferences;
import java.io.*;
import java.util.concurrent.*;

public class MediaLab extends Activity {
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private LinearLayout root,shelf;
    private FrameLayout stage;
    private TextView hint;
    private Button save,star;
    private Uri selected,export;
    private String mime;
    private SharedPreferences stickers;
    private MediaPlayer player;
    private boolean prepared;
    private int generation;
    private int ink,accent,light;
    private ChatLook look;
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private void bg(View v,int c,int r){
        android.graphics.drawable.GradientDrawable g=new android.graphics.drawable.GradientDrawable();
        g.setColor(c);g.setCornerRadius(dp(r));v.setBackground(g);
    }
    private LinearLayout stack(boolean horizontal){
        LinearLayout l=new LinearLayout(this);
        l.setOrientation(horizontal?0:1);return l;
    }
    private TextView label(String s,int size,int color){
        TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(color);
        v.setPadding(0,dp(5),0,dp(5));return v;
    }
    private Button button(String s,boolean primary,View.OnClickListener fn){
        Button b=new Button(this);b.setText(s);b.setTextSize(14);b.setTextColor(primary?look.onAccent:accent);
        bg(b,primary?accent:light,16);b.setOnClickListener(fn);b.setMinHeight(dp(48));return b;
    }
    private void pair(View a,View b){
        LinearLayout row=stack(true);
        for(View v:new View[]{a,b}){
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-2,1);
            params.setMargins(dp(3),dp(6),dp(3),dp(6));row.addView(v,params);
        }
        root.addView(row);
    }
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    public void onCreate(Bundle state){
        super.onCreate(state);
        look=new ChatLook(this);ink=look.ink;accent=look.accent;light=look.tint;
        if(look.dark)setTheme(android.R.style.Theme_Material_NoActionBar);
        getWindow().setStatusBarColor(look.paper);getWindow().setNavigationBarColor(look.paper);
        if(!look.dark)getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        stickers=getSharedPreferences("stickers",MODE_PRIVATE);
        ScrollView page=new ScrollView(this);page.setBackgroundColor(look.paper);
        root=stack(false);root.setPadding(dp(20),dp(22),dp(20),dp(32));
        page.addView(root);setContentView(page);
        if(android.animation.ValueAnimator.areAnimatorsEnabled()){root.setAlpha(0);root.setTranslationY(dp(14));root.animate().alpha(1).translationY(0).setDuration(230).start();}
        String file=getIntent().getStringExtra("cache");
        boolean viewer=file!=null&&file.matches("preview--?[0-9]+[.]bin");
        if(viewer){
            root.addView(button("‹  返回聊天",false,v->finish()));
        }else{
        root.addView(label("微光小屋   /   离线体验",13,accent));
        TextView title=label("图片与声音",28,ink);title.setTypeface(Typeface.DEFAULT_BOLD);root.addView(title);
        root.addView(label("仅在本机预览，不会发送到聊天。",14,look.muted));
        pair(button("选择图片",true,v->pick("image/*")),button("选择音频",true,v->pick("audio/*")));
        }
        stage=new FrameLayout(this);bg(stage,look.surface,22);stage.setClipToOutline(true);
        root.addView(stage,new LinearLayout.LayoutParams(-1,viewer?Math.max(dp(280),getResources().getDisplayMetrics().heightPixels-dp(270)):dp(300)));
        TextView empty=label("从手机选一张照片\n或一段喜欢的声音",16,accent);
        empty.setGravity(Gravity.CENTER);stage.addView(empty);
        hint=label("图片支持双指缩放，音频支持拖动进度。",13,ink);root.addView(hint);
        save=button("另存到手机",false,v->{
            export=selected;
            String ext="audio/mpeg".equals(mime)?"mp3":android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime).putExtra(Intent.EXTRA_TITLE,"微光小屋-"+System.currentTimeMillis()+(ext==null?"":"."+ext)),2);
        });
        star=button("收藏为表情",false,v->edit(selected));
        pair(save,star);save.setEnabled(false);star.setEnabled(false);
        if(viewer){
            star.setVisibility(View.GONE);
            open(Uri.fromFile(new File(getCacheDir(),file)));
            if(state!=null)export=state.getParcelable("export");
            return;
        }
        root.addView(label("我的表情",19,ink));
        shelf=stack(false);root.addView(shelf);refresh();
        if(state!=null){
            export=state.getParcelable("export");
            Uri uri=state.getParcelable("selected");if(uri!=null)open(uri);
        }
    }
    protected void onSaveInstanceState(Bundle b){
        b.putParcelable("selected",selected);b.putParcelable("export",export);super.onSaveInstanceState(b);
    }
    private void pick(String type){
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type),1);
    }
    protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(result!=RESULT_OK||data==null||data.getData()==null)return;
        Uri out=data.getData();
        if(code==1){open(out);return;}
        if(code!=2||export==null)return;
        final Uri src=export;
        if(src.equals(out)){toast("请另选一个文件");return;}
        io.execute(()->{
            try(InputStream in=getContentResolver().openInputStream(src);
                OutputStream dest=getContentResolver().openOutputStream(out,"wt")){
                byte[] buf=new byte[32768];int n;
                while((n=in.read(buf))!=-1)dest.write(buf,0,n);
            }catch(Exception e){runOnUiThread(()->toast("保存失败"));return;}
            runOnUiThread(()->toast("已保存"));
        });
    }
    private void edit(Uri uri){
        final String key=uri.toString();
        EditText field=new EditText(this);field.setSingleLine();field.setHint("表情名称");
        field.setText(stickers.getString(key,""));
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle("表情名称").setView(field)
            .setNegativeButton("取消",null).setPositiveButton("保存",(d,i)->{
                String name=field.getText().toString().trim();
                if(name.isEmpty()||name.length()>36){toast("请输入 1–36 个字");return;}
                try{getContentResolver().takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}
                catch(Exception e){toast("请从支持长期读取的相册中选择");return;}
                stickers.edit().putString(key,name).apply();refresh();
            });
        if(stickers.contains(key))dialog.setNeutralButton("移除",(d,i)->{
            stickers.edit().remove(key).apply();
            try{getContentResolver().releasePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(Exception ignored){}
            refresh();
        });
        dialog.show();
    }
    private void refresh(){
        shelf.removeAllViews();
        if(stickers.getAll().isEmpty())shelf.addView(label("收藏图片后，可以在这里重新打开。",14,look.muted));
        for(String key:stickers.getAll().keySet()){
            LinearLayout row=stack(true);row.setPadding(0,dp(4),0,dp(4));
            row.addView(button(stickers.getString(key,""),false,v->open(Uri.parse(key))),new LinearLayout.LayoutParams(0,-2,1));
            row.addView(button("管理",false,v->edit(Uri.parse(key))));shelf.addView(row);
        }
    }
    private void release(){
        prepared=false;if(player!=null){player.release();player=null;}
    }
    private void open(Uri uri){
        int seq=++generation;
        release();stage.removeAllViews();selected=uri;save.setEnabled(false);star.setEnabled(false);
        hint.setText("读取中…");
        try{mime="file".equals(uri.getScheme())?getIntent().getStringExtra("mime"):getContentResolver().getType(uri);
            if(mime==null)throw new IOException();
            if(mime.startsWith("audio/")){save.setEnabled(true);audio(uri);return;}
            if(!mime.startsWith("image/"))throw new IOException();
        }catch(Exception e){release();hint.setText("文件不可用，请重新选择");return;}
        io.execute(()->{
            try{
                ImageDecoder.Source src="file".equals(uri.getScheme())?ImageDecoder.createSource(new File(uri.getPath())):ImageDecoder.createSource(getContentResolver(),uri);
                Bitmap b=ImageDecoder.decodeBitmap(src,(decoder,info,s)->{
                    int w=info.getSize().getWidth(),h=info.getSize().getHeight();
                    decoder.setTargetSampleSize(Math.max(1,(Math.max(w,h)+2047)/2048));
                });
                runOnUiThread(()->{
                    if(generation!=seq)return;
                    ZoomImage image=new ZoomImage();image.setImageBitmap(b);stage.addView(image);
                    hint.setText("双指缩放，拖动查看，双击还原");star.setEnabled(true);save.setEnabled(true);
                });
            }catch(Exception e){runOnUiThread(()->{if(seq==generation)hint.setText("图片无法解码");});}
        });
    }
    class ZoomImage extends ImageView {
        float zoom=1;
        final ScaleGestureDetector scale;
        final GestureDetector drag;
        ZoomImage(){
            super(MediaLab.this);setScaleType(ScaleType.FIT_CENTER);
            scale=new ScaleGestureDetector(getContext(),new ScaleGestureDetector.SimpleOnScaleGestureListener(){
                public boolean onScale(ScaleGestureDetector d){
                    zoom=Math.min(5,Math.max(1,zoom*d.getScaleFactor()));setScaleX(zoom);setScaleY(zoom);move(0,0);return true;
                }
            });
            drag=new GestureDetector(getContext(),new GestureDetector.SimpleOnGestureListener(){
                public boolean onDown(MotionEvent e){return true;}
                public boolean onDoubleTap(MotionEvent e){zoom=1;setScaleX(1);setScaleY(1);move(0,0);return true;}
                public boolean onScroll(MotionEvent a,MotionEvent b,float x,float y){if(!scale.isInProgress())move(-x*zoom,-y*zoom);return true;}
            });
        }
        void move(float x,float y){
            float dx=getWidth()*(zoom-1)/2,dy=getHeight()*(zoom-1)/2;
            setTranslationX(Math.max(-dx,Math.min(dx,getTranslationX()+x)));
            setTranslationY(Math.max(-dy,Math.min(dy,getTranslationY()+y)));
        }
        public boolean onTouchEvent(MotionEvent e){
            getParent().requestDisallowInterceptTouchEvent(e.getPointerCount()>1||zoom>1);
            scale.onTouchEvent(e);drag.onTouchEvent(e);return true;
        }
    }
    private String time(int t){return String.format(java.util.Locale.ROOT,"%02d:%02d",t/60000,t/1000%60);}
    private void audio(Uri uri)throws IOException{
        LinearLayout panel=stack(false);panel.setPadding(dp(22),0,dp(22),0);panel.setGravity(Gravity.CENTER);
        stage.addView(panel);panel.addView(label("♫",44,accent));
        TextView clock=label("准备播放",16,ink);panel.addView(clock);
        SeekBar bar=new SeekBar(this);panel.addView(bar,new LinearLayout.LayoutParams(-1,dp(48)));
        MediaPlayer p=new MediaPlayer();player=p;
        Button play=button("播放",true,v->{if(p.isPlaying())p.pause();else p.start();});
        panel.addView(play);play.setEnabled(false);
        p.setOnErrorListener((m,a,b)->{if(player==m){release();play.setEnabled(false);bar.setEnabled(false);hint.setText("当前设备无法播放此音频");}return true;});
        p.setDataSource(this,uri);
        p.setOnPreparedListener(m->{
            if(player!=p)return;
            prepared=true;play.setEnabled(true);save.setEnabled(true);bar.setMax(p.getDuration());hint.setText("拖动进度条调整播放位置");
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onProgressChanged(SeekBar v,int pos,boolean manual){if(manual&&player==p)p.seekTo(pos);}
                public void onStartTrackingTouch(SeekBar v){}
                public void onStopTrackingTouch(SeekBar v){}
            });
            panel.post(new Runnable(){public void run(){
                if(player!=p)return;
                if(!bar.isPressed())bar.setProgress(p.getCurrentPosition());
                clock.setText(time(bar.getProgress())+" / "+time(bar.getMax()));
                play.setText(p.isPlaying()?"暂停":"播放");
                panel.postDelayed(this,200);
            }});
        });
        p.prepareAsync();
    }
    protected void onPause(){if(player!=null&&prepared&&player.isPlaying())player.pause();super.onPause();}
    protected void onDestroy(){
        if(isFinishing()&&selected!=null&&"file".equals(selected.getScheme()))new File(selected.getPath()).delete();
        generation++;release();io.shutdown();super.onDestroy();}
}
