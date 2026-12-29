package home.channel;

import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

/** Phone-private archive. Blocks and attachments are replaced atomically.
 * The foreground and notification service may save overlapping pages. */
final class LocalHistory implements ChatSource {
    private static final Object LOCK=new Object();
    final String key;
    final File dir;
    LocalHistory(File base,String id){
        key="demo".equals(id)?id:UUID.fromString(id).toString();
        dir=new File(new File(base,"conversations"),key);
    }
    private File block(long n){return new File(dir,n+".json");}
    private static void write(File dest,byte[] data)throws IOException{
        File parent=dest.getParentFile();
        if(!parent.isDirectory()&&!parent.mkdirs()&&!parent.isDirectory())throw new IOException("archive");
        File tmp=File.createTempFile("writing", ".part",parent);
        try{
            try(FileOutputStream out=new FileOutputStream(tmp)){out.write(data);out.getFD().sync();}
            Files.move(tmp.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{tmp.delete();}
    }
    private TreeMap<Long,JSONObject> read(long b)throws Exception{
        TreeMap<Long,JSONObject> rows=new TreeMap<>();
        File f=block(b);
        if(f.isFile()){
            JSONArray a=new JSONArray(new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8));
            for(int i=0;i<a.length();i++){
                JSONObject row=a.getJSONObject(i);
                rows.put(row.getLong("seq"),row);
            }
        }
        return rows;
    }
    void save(JSONObject page)throws Exception{
        JSONArray list=page.getJSONArray("events");
        if(list.length()==0)return;
        synchronized(LOCK){
            TreeMap<Long,TreeMap<Long,JSONObject>> changes=new TreeMap<>();
            for(int i=0;i<list.length();i++){
                JSONObject e=list.getJSONObject(i);
                long n=e.getLong("seq"),b=(n-1)/50;
                if(n<1||!e.has("kind"))throw new IOException("gap");
                if(!changes.containsKey(b))changes.put(b,read(b));
                changes.get(b).put(n,e);
            }
            for(long b:changes.keySet())
                write(block(b),new JSONArray(changes.get(b).values()).toString().getBytes(StandardCharsets.UTF_8));
        }
    }
    // Positive = continue before this sequence. Negative = oldest available sequence.
    long fill(ChatSource remote,long boundary)throws Exception{
        for(int i=0;i<5&&boundary>1;i++){
            JSONArray rows=before(boundary).getJSONArray("events");
            long previous=boundary;
            for(int j=rows.length()-1;j>=0;j--){
                if(rows.getJSONObject(j).getLong("seq")!=boundary-1)break;
                boundary--;
            }
            if(previous-boundary==50||boundary==1)continue;
            JSONObject p=remote.before(boundary);
            JSONArray items=p.getJSONArray("events");
            if(items.length()==0){
                if(p.optLong("earlierUnavailable",0)<boundary-1)throw new IOException("gap");
                return -boundary;
            }
            long first=boundary-items.length();
            if(first<1||items.length()>50)throw new IOException("gap");
            for(int j=0;j<items.length();j++)if(items.getJSONObject(j).getLong("seq")!=first+j)throw new IOException("gap");
            save(p);
            return first==1||(!p.optBoolean("more")&&p.optLong("earlierUnavailable")==first-1)?-first:first;
        }
        return boundary==1?-1:boundary;
    }
    public JSONObject latest()throws Exception{return before(Long.MAX_VALUE);}
    public JSONObject before(long exclusive)throws Exception{return page(exclusive,false);}
    public JSONObject poll(long after)throws Exception{return page(after,true);}
    private JSONObject page(long edge,boolean forward)throws Exception{
        synchronized(LOCK){
            TreeSet<Long> blocks=new TreeSet<>();
            String[] names=dir.list();
            if(names!=null)for(String name:names)if(name.matches("[0-9]+[.]json"))
                blocks.add(Long.parseLong(name.substring(0,name.length()-5)));
            TreeMap<Long,JSONObject> rows=new TreeMap<>();
            for(long b:forward?blocks:blocks.descendingSet()){
                if(forward?(b+1)*50<=edge:b*50+1>=edge)continue;
                TreeMap<Long,JSONObject> part=read(b);
                for(Map.Entry<Long,JSONObject> entry:(forward?part.tailMap(edge,false):part.headMap(edge,false).descendingMap()).entrySet()){
                    rows.put(entry.getKey(),entry.getValue());
                    if(rows.size()==50)break;
                }
                if(rows.size()==50)break;
            }
            long last=rows.isEmpty()?0:rows.lastKey();
            return new JSONObject().put("events",new JSONArray(rows.values())).put("cursor",last)
                .put("more",false);
        }
    }
    private File media(String id)throws IOException{
        if(!id.matches("[a-zA-Z0-9_-]{1,128}"))throw new IOException("media");
        return new File(new File(dir,"media"),id);
    }
    static String body(JSONObject e){
        String text=e.optString("text","").trim();
        String action=Play.name(e.optString("action",""));
        JSONObject a=e.optJSONObject("attachment");
        String kind=a==null?"":a.optString("kind");
        String tag=a==null?"":"voice".equals(kind)?"[语音]":"sticker".equals(kind)?"[表情]":"[图片]";
        return ((action.isEmpty()?"":"["+action+"] ")+tag+" "+text).trim();
    }
    JSONObject find(long seq)throws Exception{
        return seq<1?null:read((seq-1)/50).get(seq);
    }
    JSONArray search(String query,long before,int filter)throws Exception{
        return search(query,before,filter,null,java.time.ZoneId.systemDefault());
    }
    JSONArray search(String query,long before,int filter,java.time.LocalDate day,java.time.ZoneId zone)throws Exception{
        long from=day==null?Long.MIN_VALUE:day.atStartOfDay(zone).toInstant().toEpochMilli();
        long until=day==null?Long.MAX_VALUE:day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        String key=query.trim().toLowerCase(Locale.ROOT);
        JSONArray hits=new JSONArray();
        TreeSet<Long> blocks=new TreeSet<>();
        String[] names=dir.list();
        if(names!=null)for(String file:names)if(file.matches("[0-9]+[.]json"))
            blocks.add(Long.parseLong(file.substring(0,file.length()-5)));
        for(long b:blocks.descendingSet()){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            if(b*50+1>=before)continue;
            for(JSONObject e:read(b).descendingMap().values()){
                if(e.getLong("seq")>=before)continue;
                long time=e.optLong("time",0);
                if(time<from||time>=until)continue;
                JSONObject a=e.optJSONObject("attachment");
                String type=a==null?"":a.optString("kind");
                if(filter==1&&!"image".equals(type)&&!"sticker".equals(type))continue;
                if(filter==2&&!"voice".equals(type))continue;
                if(filter==3&&!e.has("action"))continue;
                if(filter==4&&a==null)continue;
                if(!body(e).toLowerCase(Locale.ROOT).contains(key))continue;
                hits.put(e);if(hits.length()==31)return hits;
            }
        }
        return hits;
    }
    Map<String,Long> missingMedia()throws Exception{
        Map<String,Long> items=new LinkedHashMap<>();
        String[] names=dir.list();
        if(names!=null)for(String name:names){
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            if(!name.matches("[0-9]+[.]json"))continue;
            for(JSONObject row:read(Long.parseLong(name.substring(0,name.length()-5))).values()){
                JSONArray images=row.optJSONArray("images");
                if(images!=null)for(int j=0;j<images.length();j++){
                    JSONObject image=images.getJSONObject(j);
                    String key=image.getString("id");
                    if(!media(key).isFile())items.put(key,Math.max(0,image.optLong("size")));
                }
                JSONObject file=row.optJSONObject("attachment");
                if(file==null)continue;
                String id=file.getString("id");
                if(!media(id).isFile())items.put(id,Math.max(0,file.optLong("size")));
            }
        }
        JSONArray stickers=stickers().getJSONArray("items");
        for(int i=0;i<stickers.length();i++){
            JSONObject item=stickers.getJSONObject(i);
            String id=item.getString("id");
            if(!media(id).isFile())items.put(id,Math.max(0,item.optLong("size")));
        }
        return items;
    }
    void pin(ChatSource remote,String id)throws Exception{
        if(!media(id).isFile())keep(id,remote.download(id));
    }
    void keep(String id,byte[] data)throws IOException{
        File f=media(id);
        if(!f.isFile())write(f,data);
    }
    public byte[] download(String id)throws IOException{
        File f=media(id);
        if(!f.isFile())throw new IOException("uncached");
        return Files.readAllBytes(f.toPath());
    }
    byte[] fetch(ChatSource remote,String id)throws Exception{
        if(media(id).isFile()||remote instanceof LocalHistory)return download(id);
        byte[] bytes=remote.download(id);
        try{keep(id,bytes);}catch(IOException ignored){}
        return bytes;
    }
    public boolean ready(){return false;}
    private IOException offline(){return new IOException("offline");}
    public JSONObject submit(String id,String text,String action,Long replyTo,String mediaId)throws IOException{throw offline();}
    public JSONObject upload(byte[] data,String mime,boolean sticker)throws IOException{throw offline();}
    void saveStickers(JSONObject sheet)throws Exception{
        JSONArray items=sheet.getJSONArray("items");
        for(int i=0;i<items.length();i++){
            JSONObject item=items.getJSONObject(i);
            media(item.getString("id"));
            if(!item.has("label")||"voice".equals(item.optString("kind")))throw new IOException("sticker");
        }
        write(new File(dir,"stickers.index"),items.toString().getBytes(StandardCharsets.UTF_8));
    }
    public JSONObject stickers()throws Exception{
        File f=new File(dir,"stickers.index");
        JSONArray rows=f.isFile()?new JSONArray(new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8)):new JSONArray();
        return new JSONObject().put("items",rows);
    }
    static boolean matchesSticker(JSONObject item,String term){
        String words=(item.optString("label","")+" "+item.optString("tags","")).toLowerCase(Locale.ROOT);
        for(String word:term.toLowerCase(Locale.ROOT).split("[，、,\\s]+"))
            if(!words.contains(word))return false;
        return true;
    }
    public void updateSticker(String id,String label,boolean remove,JSONArray tags)throws IOException{throw offline();}
    private JSONArray favoritesIndex()throws Exception{
        File f=new File(dir,"favorites.index");
        return f.isFile()?new JSONArray(new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8)):new JSONArray();
    }
    void syncFavorites(ChatSource remote)throws Exception{
        JSONArray index=new JSONArray();
        Set<String> unique=new HashSet<>();
        int total=-1;
        do{
            if(Thread.currentThread().isInterrupted())throw new InterruptedException();
            JSONObject page=remote.favorites(new JSONObject().put("action","list").put("limit",30).put("offset",index.length()));
            if(total<0)total=page.getInt("total");
            if(total>2000||total!=page.getInt("total"))throw new IOException("stale");
            JSONArray items=page.getJSONArray("items"),messages=new JSONArray();
            if(items.length()==0&&index.length()<total)throw new IOException("gap");
            for(int i=0;i<items.length();i++){
                JSONObject item=items.getJSONObject(i);
                if(!unique.add(item.getString("by")+":"+item.getLong("seq")))throw new IOException("gap");
                JSONObject event=item.optJSONObject("message");
                if(event!=null&&event.getLong("seq")==item.getLong("seq"))messages.put(event);
                item.remove("message");index.put(item);
            }
            // A favorite can precede the live cursor. Never advance history from sparse results.
            for(int i=0;i<messages.length();i++){
                JSONObject e=messages.getJSONObject(i);
                File f=new File(new File(dir,"saved"),e.getLong("seq")+".msg");
                if(!f.exists()&&find(e.getLong("seq"))==null)write(f,e.toString().getBytes(StandardCharsets.UTF_8));
            }
        }while(index.length()<total);
        if(index.length()!=total)throw new IOException("gap");
        write(new File(dir,"favorites.index"),index.toString().getBytes(StandardCharsets.UTF_8));
    }
    public JSONObject favorites(JSONObject request)throws Exception{
        String action=request.getString("action");
        if(!"list".equals(action)&&!"demo".equals(key))throw offline();
        JSONArray index=favoritesIndex();
        if(!"list".equals(action)){
            long seq=request.getLong("seq");
            JSONArray next=new JSONArray();
            if("save".equals(action)){
                if(find(seq)==null)throw new IOException("stale-quote");
                next.put(new JSONObject().put("by","user").put("reason",request.optString("reason","")).put("seq",seq));
            }
            for(int i=0;i<index.length();i++)if(index.getJSONObject(i).getLong("seq")!=seq)next.put(index.getJSONObject(i));
            write(new File(dir,"favorites.index"),next.toString().getBytes(StandardCharsets.UTF_8));
            return new JSONObject();
        }
        if(!"demo".equals(key)&&!new File(dir,"favorites.index").exists())throw new IOException("no-stars");
        JSONArray items=new JSONArray();int offset=request.optInt("offset",0);
        for(int i=offset;i<Math.min(index.length(),offset+15);i++){
            JSONObject item=index.getJSONObject(i);long seq=item.getLong("seq");
            JSONObject e=find(seq);
            File f=new File(new File(dir,"saved"),seq+".msg");
            if(e==null&&f.exists())e=new JSONObject(new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8));
            items.put(item.put("message",e));
        }
        return new JSONObject().put("total",index.length()).put("items",items);
    }
}
