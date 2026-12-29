package home.channel;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Immutable selection passed to GL. Local slots never enter the message or scene protocol. */
final class RoomModels {
    final File[] override=new File[2];
    final File[] props=new File[4];
    final int[] outfit=new int[2];
    final boolean bundled,physics;
    RoomModels(Context ctx,SharedPreferences prefs,boolean bundled){
        this.bundled=bundled;
        for(int i=0;i<props.length;i++){
            File prop=propFile(ctx,i);
            if(prop.isFile())props[i]=prop;
        }
        physics=prefs.getBoolean("sway",true);
        for(int i=0;i<2;i++){
            outfit[i]=Math.min(RoomStyle.LOOKS.length-1,Math.max(0,prefs.getInt("look"+i,0)));
            int slot=prefs.getInt("wear"+i,0);
            if(slot>0&&slot<=2&&file(ctx,i,slot).isFile())override[i]=file(ctx,i,slot);
        }
    }
    boolean hasBundled(int who){return who==0&&bundled;}
    boolean available(){return bundled||override[0]!=null||override[1]!=null;}
    static File file(Context ctx,int who,int slot){
        return new File(ctx.getNoBackupFilesDir(),"room-avatar-"+who+"-"+slot+".mha");
    }
    static File propFile(Context ctx,int slot){return new File(ctx.getNoBackupFilesDir(),"decor-"+slot+".mhf");}
    static synchronized void installProp(Context ctx,byte[] source,int slot,String info)throws Exception{
        if(slot<0||slot>=4)throw new IOException();
        File tmp=File.createTempFile("prop-",".tmp",ctx.getNoBackupFilesDir());
        int[] total={0};
        try{
            try(OutputStream out=new FileOutputStream(tmp)){
                RoomGlb.furniture(source,slot,out,data->{
                    byte[] png=texture(data,total);
                    if(total[0]>2*1024*1024)throw new IOException("家具贴图总量超过 2 百万像素");
                    return png;
                });
            }
            try(InputStream check=new FileInputStream(tmp)){
                RoomActor.read(check,new RoomActor.Sink(){
                    public void texture(int index,byte[] data){}
                    public void mesh(RoomActor a,int t,int n,ByteBuffer b,ByteBuffer f){}
                },true);
            }
            Files.move(tmp.toPath(),propFile(ctx,slot).toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
            ctx.getSharedPreferences("window-room",0).edit().putString("propInfo"+slot,info).apply();
        }finally{tmp.delete();}
    }
    private static byte[] texture(byte[] bytes,int[] total)throws IOException{
        BitmapFactory.Options o=new BitmapFactory.Options();o.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(bytes,0,bytes.length,o);
        int size=Math.max(o.outWidth,o.outHeight);
        if(size>8192||Math.min(o.outWidth,o.outHeight)<=0)throw new IOException("贴图尺寸无效");
        o.inJustDecodeBounds=false;o.inSampleSize=1;o.inPremultiplied=false;
        while(size>1024*o.inSampleSize)o.inSampleSize*=2;
        Bitmap bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.length,o);
        if(bitmap==null)throw new IOException("贴图无法读取");
        try{
            total[0]+=bitmap.getWidth()*bitmap.getHeight();
            if(total[0]>8*1024*1024)throw new IOException("贴图总量过大");
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,out))throw new IOException("贴图转换失败");
            return out.toByteArray();
        }finally{bitmap.recycle();}
    }
    static synchronized void install(Context ctx,Uri uri,int who,int slot)throws Exception{
        if(who<0||who>1||slot<1||slot>2)throw new IOException();
        File dest=file(ctx,who,slot);
        File tmp=File.createTempFile("room-model-",".tmp",ctx.getNoBackupFilesDir());
        try{
            try(InputStream source=ctx.getContentResolver().openInputStream(uri);
                OutputStream output=new BufferedOutputStream(new FileOutputStream(tmp))){
                if(source==null)throw new IOException();
                byte[] block=new byte[65536];int n,total=0;
                while((n=source.read(block))!=-1){
                    total+=n;
                    if(total>RoomGlb.MAX)throw new IOException("文件超过 48 MiB");
                    output.write(block,0,n);
                }
            }
            byte[] source=Files.readAllBytes(tmp.toPath());
            int[] total={0};
            try(OutputStream out=new FileOutputStream(tmp)){
                RoomGlb.convert(source,who==1,out,data->texture(data,total));
            }
            try(InputStream check=new FileInputStream(tmp)){
                RoomActor.read(check,new RoomActor.Sink(){
                    public void texture(int index,byte[] data){}
                    public void mesh(RoomActor a,int t,int n,ByteBuffer b,ByteBuffer f){}
                });
            }
            Files.move(tmp.toPath(),dest.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        }finally{tmp.delete();}
    }
}
