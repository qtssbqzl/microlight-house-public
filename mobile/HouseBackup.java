package home.channel;

import android.content.*;
import android.net.Uri;
import java.io.*;
import java.util.*;
import java.nio.file.*;
import java.security.SecureRandom;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.json.*;
import java.nio.charset.StandardCharsets;

/** Password-protected phone archive. No network keys, device grants or pending sends. */
final class HouseBackup {
    private static final int MAGIC=0x4d483332, BLOCK=65536;
    private static final String[] PREFS={"local-appearance","window-room","album"};
    private static final SecureRandom rand=new SecureRandom();
    private static final long LIMIT=2048L*1024*1024;
    private static byte[] random(int n){byte[] b=new byte[n];rand.nextBytes(b);return b;}
    private static SecretKey key(char[] pass,byte[] salt)throws Exception{
        PBEKeySpec spec=new PBEKeySpec(pass,salt,210000,256);
        try{return new SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(),"AES");}
        finally{spec.clearPassword();Arrays.fill(pass,'\0');}
    }
    // Independently authenticated chunks keep large media off the Java heap.
    private static Cipher cipher(SecretKey key,int mode,byte[] iv,int pos)throws Exception{
        Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode,key,new GCMParameterSpec(128,iv));
        c.updateAAD(java.nio.ByteBuffer.allocate(8).putInt(MAGIC).putInt(pos).array());return c;
    }
    static void lock(InputStream in,OutputStream output,char[] password)throws Exception{
        DataOutputStream out=new DataOutputStream(output);byte[] salt=random(16);
        out.writeInt(MAGIC);out.write(salt);SecretKey secret=key(password,salt);
        byte[] b=new byte[BLOCK];int pos=0;
        for(;;){
            int n=Math.max(0,in.read(b));byte[] iv=random(12);
            byte[] chunk=cipher(secret,Cipher.ENCRYPT_MODE,iv,pos++).doFinal(b,0,n);
            out.writeInt(chunk.length);out.write(iv);out.write(chunk);
            if(n==0)break;
        }
        out.flush();
    }
    static void unlock(InputStream input,OutputStream out,char[] password)throws Exception{
        DataInputStream in=new DataInputStream(input);
        if(in.readInt()!=MAGIC)throw new IOException();
        byte[] salt=new byte[16];in.readFully(salt);SecretKey secret=key(password,salt);
        long total=0;
        for(int pos=0;;pos++){
            int n=in.readInt();if(n<16||n>BLOCK+16)throw new IOException();
            byte[] iv=new byte[12],b=new byte[n];in.readFully(iv);in.readFully(b);
            byte[] chunk=cipher(secret,Cipher.DECRYPT_MODE,iv,pos).doFinal(b);
            if(chunk.length==0){if(in.read()!=-1)throw new IOException();break;}
            if((total+=chunk.length)>LIMIT)throw new IOException();
            out.write(chunk);
        }
    }
    static boolean allowed(String f){
        return f.matches("look-3[1-4][.]png|pair-[0-9]{12,14}[.]jpg|room-avatar-[01]-[12][.]mha|decor-[0-3][.]mhf|archive/([0-9]+[.]json|media/[0-9a-f]{64}|saved/[0-9]+[.]msg|stickers[.]index|favorites[.]index)");
    }
    static boolean include(String k){
        return !k.startsWith("room.feed.")&&!k.startsWith("motion.")&&!k.startsWith("autoDress.")&&!k.startsWith("move.")&&!k.equals("roomShare");
    }
    private static File dest(Context c,String id,String name)throws Exception{
        if(!allowed(name))throw new IOException();
        if(name.startsWith("archive/"))return new File(new LocalHistory(c.getFilesDir(),id).dir,name.substring(8));
        return new File(name.endsWith(".mha")||name.endsWith(".mhf")?c.getNoBackupFilesDir():c.getFilesDir(),name);
    }
    private static SharedPreferences prefs(Context c,String id,String name){return c.getSharedPreferences(name.equals("album")?"album-"+id:name,0);}
    private static JSONObject settings(Context c,String id)throws Exception{
        JSONObject meta=new JSONObject().put("channel",id);
        for(String name:PREFS){
            JSONObject p=new JSONObject();meta.put(name,p);
            for(Map.Entry<String,?> e:prefs(c,id,name).getAll().entrySet()){
                Object v=e.getValue();
                if(include(e.getKey())&&(v instanceof String||v instanceof Boolean||v instanceof Integer||v instanceof Long||v instanceof Float))
                    p.put(e.getKey(),new JSONArray().put(v.getClass().getSimpleName()).put(v));
            }
        }
        return meta;
    }
    private static void apply(Context c,JSONObject data,boolean rollback)throws Exception{
        String id=data.getString("channel");
        for(String name:PREFS){
            SharedPreferences p=prefs(c,id,name);
            if(!rollback&&name.equals("album")&&p.contains("book"))continue;
            SharedPreferences.Editor e=p.edit();JSONObject values=data.getJSONObject(name);
            if(rollback)for(String k:p.getAll().keySet())if(include(k)&&!values.has(k)&&!(p.getAll().get(k) instanceof Set))e.remove(k);
            for(Iterator<String> it=values.keys();it.hasNext();){
                String k=it.next();if(!include(k))continue;JSONArray a=values.getJSONArray(k);
                switch(a.getString(0)){
                    case "String":e.putString(k,a.getString(1));break;
                    case "Integer":e.putInt(k,a.getInt(1));break;
                    case "Long":e.putLong(k,a.getLong(1));break;
                    case "Float":e.putFloat(k,(float)a.getDouble(1));break;
                    case "Boolean":e.putBoolean(k,a.getBoolean(1));break;
                    default:throw new IOException();
                }
            }
            if(!e.commit())throw new IOException();
        }
    }
    private static void add(java.util.zip.ZipOutputStream z,File base,String prefix,long[] total)throws Exception{
        File[] files=base.listFiles();if(files==null)return;
        for(File f:files){
            String name=prefix+f.getName();
            if(!f.isFile()||!allowed(name)||Files.isSymbolicLink(f.toPath()))continue;
            if((total[0]+=f.length())>LIMIT-16777216L)throw new IOException();
            z.putNextEntry(new java.util.zip.ZipEntry(name));Files.copy(f.toPath(),z);z.closeEntry();
        }
    }
    private static void archive(Context c,LocalHistory h,File temp)throws Exception{
        try(java.util.zip.ZipOutputStream z=new java.util.zip.ZipOutputStream(new BufferedOutputStream(new FileOutputStream(temp)))){
            z.setLevel(1);z.putNextEntry(new java.util.zip.ZipEntry("settings"));
            z.write(settings(c,h.key).toString().getBytes(StandardCharsets.UTF_8));z.closeEntry();
            long[] total={0};
            add(z,c.getFilesDir(),"",total);add(z,c.getNoBackupFilesDir(),"",total);
            add(z,h.dir,"archive/",total);for(String n:new String[]{"saved","media"})add(z,new File(h.dir,n),"archive/"+n+"/",total);
        }
    }
    private static String restore(Context c,LocalHistory h,File tmp,File stage)throws Exception{
        Map<File,File> files=new LinkedHashMap<>();String id;JSONObject meta;
        try(java.util.zip.ZipInputStream zip=new java.util.zip.ZipInputStream(new BufferedInputStream(new FileInputStream(tmp)))){
            byte[] buf=new byte[BLOCK];long total=0;
            java.util.zip.ZipEntry entry=zip.getNextEntry();
            if(entry==null||!"settings".equals(entry.getName()))throw new IOException();
            ByteArrayOutputStream raw=new ByteArrayOutputStream();int n;
            while((n=zip.read(buf))!=-1){if(raw.size()+n>16*1024*1024)throw new IOException();raw.write(buf,0,n);}
            meta=new JSONObject(raw.toString("UTF-8"));id=meta.getString("channel");
            if(!id.equals(h.key)&&!"demo".equals(h.key))throw new IOException("other");
            new LocalHistory(c.getFilesDir(),id);
            while((entry=zip.getNextEntry())!=null){
                String name=entry.getName();File target=dest(c,id,name);
                if(files.size()>=50000||files.containsKey(target))throw new IOException();
                File copy=File.createTempFile("part",".bin",stage);
                try(OutputStream out=new FileOutputStream(copy)){
                    while((n=zip.read(buf))!=-1){if((total+=n)>LIMIT)throw new IOException();out.write(buf,0,n);}
                }
                if(!name.startsWith("archive/")||!target.exists())files.put(target,copy);
            }
        }
        JSONObject before=settings(c,id);Map<File,File> rollback=new LinkedHashMap<>();
        try{
            for(Map.Entry<File,File> entry:files.entrySet()){
                File f=entry.getKey();f.getParentFile().mkdirs();File old=null;
                if(f.exists()){
                    if(f.getAbsolutePath().contains("/conversations/"))continue;
                    old=File.createTempFile("keep",".bin",stage);Files.copy(f.toPath(),old.toPath(),StandardCopyOption.REPLACE_EXISTING);
                }
                Files.move(entry.getValue().toPath(),f.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
                rollback.put(f,old);
            }
            apply(c,meta,false);return id;
        }catch(Exception failure){
            for(Map.Entry<File,File> e:rollback.entrySet()){
                if(e.getValue()==null)e.getKey().delete();else Files.move(e.getValue().toPath(),e.getKey().toPath(),StandardCopyOption.REPLACE_EXISTING);
            }
            apply(c,before,true);throw failure;
        }
    }
    static String run(Context c,LocalHistory h,Uri uri,boolean reading,char[] pass)throws Exception{
        File stage=Files.createTempDirectory(c.getCacheDir().toPath(),"house").toFile(),tmp=new File(stage,"copy");
        try{
            if(reading){
                try(InputStream in=c.getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(tmp)){unlock(in,out,pass);}
                return restore(c,h,tmp,stage);
            }
            archive(c,h,tmp);
            try(InputStream in=new FileInputStream(tmp);OutputStream out=c.getContentResolver().openOutputStream(uri,"wt")){lock(in,out,pass);}
            return h.key;
        }finally{
            File[] parts=stage.listFiles();if(parts!=null)for(File file:parts)file.delete();stage.delete();
        }
    }
}
