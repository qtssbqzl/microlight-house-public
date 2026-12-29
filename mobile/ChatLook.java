package home.channel;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.util.AtomicFile;
import android.view.*;
import android.widget.*;
import java.io.*;

/** Phone-local appearance. No pairing tokens, personal paths or agent settings. */
final class ChatLook {
    static final int SELF=31, PEER=32, WALL=33, HOME=34;
    static final String[] themes={"薄荷湾","暮蓝星河","樱花笺","杏子茶","海蓝","暖橙","墨绿","藕粉","墨灰","藤紫","浅海","社区主题"};
    static final String[] bubbles={"柔角","细描边","信笺","圆润","探头鲸","呆萌问号","坏笑鲸","铁盆鲸","红发铁盆鲸","心动鲸","社区气泡"};
    static final String[] actions={"抱抱","摸头","亲亲","戳戳","送礼物","揪呆毛","投喂","求抱抱","早安","晚安"};
    static final int[] actionColors={0xffa33c68,0xff34608b,0xffab3a52,0xff4853a1,0xffa54b37,0xff237463,0xff966022,0xff864c99,0xffa35a19,0xff384c93};
    static final int PACK_THEME=themes.length-1,PACK_BUBBLE=bubbles.length-1;
    final int[] customPalette,customBubble;
    int[] colors(int i){return i==PACK_THEME?customPalette:palettes[i];}
    private int[] imported(String key,int count){
        if(!prefs.contains(key+"Info"))return null;
        int[] c=new int[count];
        for(int i=0;i<count;i++)c[i]=prefs.getInt(key+i,0);
        return c;
    }
    private final int[] skins=new int[bubbles.length-5],tiles=new int[actions.length];
    static final int[][] palettes={
        {0xff166861,0xffedf6f3,0xffd5f1e6,0xffdcece7,0xff193c3c,0xff4d6866},
        {0xff4256a3,0xffeef1fb,0xffdce5ff,0xffe1e6f9,0xff212d52,0xff53638a},
        {0xff9d476a,0xfffcf2f6,0xffffdeeb,0xfff6e2eb,0xff482438,0xff81576d},
        {0xff8c5026,0xfffbf4e8,0xffffe3bd,0xfff6e8d2,0xff453126,0xff795b48},
        {0xff365fc1,0xffeff4ff,0xffdce7ff,0xffe1ebff,0xff1b2c53,0xff526687},
        {0xffad5028,0xfffff4eb,0xffffe1ce,0xffffe9dd,0xff4c3024,0xff805540},
        {0xff26735e,0xffeff7f2,0xffcfefe1,0xffdbeee5,0xff183c32,0xff46695e},
        {0xffae4878,0xfffff1f7,0xffffd9ec,0xfff9e3ed,0xff4a2237,0xff86516a},
        {0xff4c596b,0xfff2f4f8,0xffdde4ed,0xffe7ebf0,0xff222e40,0xff536175},
        {0xff7050b8,0xfff5f1ff,0xffe8dcff,0xffece5ff,0xff36265b,0xff6a5986},
        {0xff007282,0xffedf8fa,0xffcbf1f5,0xffd9eff3,0xff123f48,0xff48656c}
    };
    final SharedPreferences prefs;
    final int theme,shape,accent,paper,mine,tint,ink,muted,size;
    final String self,peer;
    final int surface,onAccent,font,mode;
    final boolean dark,wallPresent;
    static final String[] modes={"跟随系统","浅色","深色"};
    int blend(int base,int tone,float ratio){
        return Color.rgb(Math.round(Color.red(base)*(1-ratio)+Color.red(tone)*ratio),
            Math.round(Color.green(base)*(1-ratio)+Color.green(tone)*ratio),
            Math.round(Color.blue(base)*(1-ratio)+Color.blue(tone)*ratio));
    }
    private final Activity host;
    private final Bitmap[] faces=new Bitmap[2];
    private int dp(int n){return Math.round(n*host.getResources().getDisplayMetrics().density);}
    ChatLook(Activity context){
        host=context;wallPresent=file(WALL).getBaseFile().exists();
        prefs=host.getSharedPreferences("local-appearance",Context.MODE_PRIVATE);
        customPalette=imported("packTheme",6);customBubble=imported("packBubble",5);
        int themeId=prefs.getInt("theme",0),skinId=prefs.getInt("shape",4);
        theme=themeId==PACK_THEME&&customPalette==null?0:themeId;
        shape=skinId==PACK_BUBBLE&&customBubble==null?4:skinId;
        for(int i=0;i<skins.length;i++)skins[i]=resource("peer_"+i);
        for(int i=0;i<actions.length;i++){tiles[i]=resource("badge_"+i);}
        int[] p=colors(theme);
        mode=prefs.getInt("mode",0);
        dark=mode==2||mode==0&&(context.getResources().getConfiguration().uiMode&0x30)==0x20;
        font=prefs.getInt("font",16);
        accent=dark?blend(p[0],p[2],.68f):p[0];
        paper=dark?blend(0xff10131b,p[0],.08f):p[1];
        mine=dark?blend(0xff202430,p[0],.58f):p[2];
        tint=dark?blend(0xff242834,p[0],.26f):p[3];
        ink=dark?0xfff2f4fa:p[4];muted=dark?0xffb9c5d6:p[5];
        surface=dark?blend(0xff20232c,p[0],.09f):Color.WHITE;
        onAccent=dark?0xff111622:Color.WHITE;
        self=prefs.getString("self","我");int nameId=host.getResources().getIdentifier("house_peer","string",host.getPackageName());
        peer=prefs.getString("peer",nameId==0?"伙伴":host.getString(nameId));
        size=dp(prefs.getInt("avatar",prefs.getBoolean("large",true)?50:38));
        for(int i=0;i<2;i++)faces[i]=read(SELF+i);
    }
    private AtomicFile file(int slot){return new AtomicFile(new File(host.getFilesDir(),"look-"+slot+".png"));}
    Bitmap read(int slot){
        try(InputStream in=file(slot).openRead()){return BitmapFactory.decodeStream(in);}
        catch(IOException ex){return null;}
    }
    void clear(int slot){file(slot).delete();}
    void save(int slot,Uri uri)throws IOException{
        if(slot<SELF||slot>HOME||!"content".equals(uri.getScheme()))throw new IOException();
        saveImage(slot,ImageDecoder.createSource(host.getContentResolver(),uri));
    }
    void saveAvatar(int slot,byte[] data)throws IOException{
        if(slot!=SELF&&slot!=PEER)throw new IOException();
        saveImage(slot,ImageDecoder.createSource(java.nio.ByteBuffer.wrap(data)));
    }
    private void saveImage(int slot,ImageDecoder.Source source)throws IOException{
        Bitmap bitmap=ImageDecoder.decodeBitmap(source,(decoder,info,src)->{
            int w=info.getSize().getWidth(),h=info.getSize().getHeight();
            float scale=Math.min(1f,(slot>=WALL?1920f:384f)/Math.max(w,h));
            decoder.setTargetSize(Math.max(1,Math.round(w*scale)),Math.max(1,Math.round(h*scale)));
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
        AtomicFile out=file(slot);
        FileOutputStream stream=out.startWrite();
        try{
            if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,stream))throw new IOException();
            out.finishWrite(stream);
        }catch(IOException|RuntimeException ex){out.failWrite(stream);throw ex;}
        finally{bitmap.recycle();}
    }
    void applyWall(ImageView view){applyWall(view,WALL);}
    void applyWall(ImageView view,int slot){
        Bitmap wall=read(slot);
        if(wall!=null){view.setScaleType(ImageView.ScaleType.CENTER_CROP);view.setImageBitmap(wall);view.setAlpha(1f-prefs.getInt("shade",35)/100f);}
    }
    View avatar(boolean my){
        Bitmap face=faces[my?0:1];
        String name=my?self:peer;
        View v;
        if(face==null&&!my){
            ImageView image=badge(0);image.setScaleType(ImageView.ScaleType.CENTER_CROP);v=image;
        }else if(face!=null){
            ImageView image=new ImageView(host);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);image.setImageBitmap(face);
            v=image;
        }else{
            TextView letter=new TextView(host);letter.setGravity(Gravity.CENTER);
            letter.setText(name.substring(0,name.offsetByCodePoints(0,1)));
            letter.setTextColor(my?accent:onAccent);letter.setTextSize(18);
            letter.setTypeface(Typeface.DEFAULT_BOLD);v=letter;
        }
        GradientDrawable d=new GradientDrawable();int corner=prefs.getInt("corner",24);
        if(corner==24)d.setShape(GradientDrawable.OVAL);else d.setCornerRadius(dp(corner));
        d.setColor(my?mine:tint);v.setBackground(d);v.setClipToOutline(true);
        v.setContentDescription(name+"的头像");v.setElevation(dp(1));return v;
    }
    private int resource(String name){
        int res=host.getResources().getIdentifier(name,"drawable",host.getPackageName());
        if(res==0)throw new IllegalStateException(name);
        return res;
    }
    ImageView badge(int index){
        ImageView art=new ImageView(host);
        art.setScaleType(ImageView.ScaleType.FIT_CENTER);
        art.setImageResource(tiles[index]);
        return art;
    }
    View peerMessage(TextView msg,int style){
        FrameLayout wrap=new FrameLayout(host);
        if(style==PACK_BUBBLE){
            int[] b=customBubble;
            GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{b[0],b[1]});
            d.setCornerRadius(dp(b[4]));d.setStroke(dp(1),b[2]);wrap.setBackground(d);
            wrap.setPadding(dp(16),dp(10),dp(16),dp(10));msg.setTextColor(b[3]);
            wrap.addView(msg,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER_VERTICAL|Gravity.LEFT));
            return wrap;
        }
        wrap.setBackgroundResource(skins[style-4]);
        wrap.setPadding(dp(22),dp(style==5?24:20),dp(51),dp(style==5?28:30));
        wrap.setMinimumWidth(dp(150));wrap.setMinimumHeight(dp(76));
        msg.setPadding(0,0,0,0);
        msg.setGravity(Gravity.CENTER_VERTICAL|Gravity.LEFT);msg.setIncludeFontPadding(true);
        wrap.addView(msg,new FrameLayout.LayoutParams(-2,-2,Gravity.CENTER_VERTICAL|Gravity.LEFT));
        msg.setTextColor(style==8?0xff873446:style==9?0xff89385c:style==5||style==6?0xff272637:0xff303f77);
        return wrap;
    }
    void bubble(View v,boolean my){bubble(v,my,shape);}
    void bubble(View v,boolean my,int shape){
        GradientDrawable d=new GradientDrawable();
        int style=my?0:shape;
        d.setColor(my?mine:surface);
        float r=dp(style==2?7:style==3?25:17),end=style==0?dp(5):r;
        d.setCornerRadii(new float[]{my?r:end,my?r:end,my?end:r,my?end:r,r,r,r,r});
        if(style==1)d.setStroke(dp(1),accent);
        if(style==2){
            d.setColors(new int[]{tint,surface});
            d.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
            d.setStroke(dp(1),surface);
        }
        v.setBackground(d);v.setElevation(dp(1));
    }
}
