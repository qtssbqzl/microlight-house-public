package home.channel;
import java.util.*;
import java.io.IOException;
import org.json.*;

/** Local loopback. Never opens a socket or loads agent settings. */
final class DemoChat implements ChatSource {
    private final ArrayList<JSONObject> events=new ArrayList<>();
    private final Map<String,byte[]> files=new HashMap<>();
    private final Map<String,JSONObject> meta=new HashMap<>();
    private final Map<String,String> shelf=new LinkedHashMap<>();
    private final Map<String,JSONArray> tags=new HashMap<>();
    private final ArrayList<JSONObject> stars=new ArrayList<>();
    public JSONObject favorites(JSONObject request)throws Exception{
        if(archive!=null)return archive.favorites(request);
        String action=request.getString("action");
        if(action.equals("list")){
            int offset=request.optInt("offset");
            JSONArray page=new JSONArray();
            for(int i=offset;i<Math.min(stars.size(),offset+15);i++)page.put(stars.get(i));
            return new JSONObject().put("total",stars.size()).put("items",page);
        }
        long n=request.getLong("seq");
        stars.removeIf(item->item.optLong("seq")==n);
        if(action.equals("save"))for(JSONObject event:events)if(event.getLong("seq")==n)
            stars.add(0,new JSONObject().put("message",event).put("seq",n).put("by","user").put("reason",request.optString("reason")));
        return new JSONObject();
    }
    private LocalHistory archive;
    void restore(LocalHistory store,JSONObject page)throws Exception{
        events.clear();archive=store;seq=page.getLong("cursor");
        shelf.clear();tags.clear();
        JSONArray saved=store.stickers().getJSONArray("items");
        for(int i=0;i<saved.length();i++){
            JSONObject item=saved.getJSONObject(i);
            String id=item.getString("id");
            shelf.put(id,item.getString("label"));
            tags.put(id,item.optJSONArray("tags"));
            item.remove("label");item.remove("tags");meta.put(id,item);
        }
        JSONArray rows=page.getJSONArray("events");
        for(int i=0;i<rows.length();i++)events.add(rows.getJSONObject(i));
    }
    private int bytes;
    private long seq;
    public boolean ready(){return true;}
    public JSONObject latest() throws Exception{return poll(Math.max(0,seq-50));}
    public JSONObject before(long exclusive)throws Exception{
        if(exclusive<1||exclusive>seq+1)throw new IOException("Invalid history boundary");
        JSONArray list=new JSONArray();
        long missing=seq-events.size(),start=Math.max(missing+1,exclusive-50);
        for(JSONObject e:events){
            long n=e.getLong("seq");
            if(n>=start&&n<exclusive)list.put(e);
        }
        return new JSONObject().put("events",list).put("cursor",seq).put("nextBefore",start)
            .put("more",start>missing+1).put("earlierUnavailable",missing);
    }
    void invite(String game)throws Exception{
        if(!Play.invitation("邀请"+game))throw new IOException("game");
        JSONObject item=new JSONObject().put("kind","agent").put("proactive",true).put("seq",seq+1)
            .put("time",System.currentTimeMillis()).put("action","邀请"+game);
        if(archive!=null)archive.save(new JSONObject().put("events",new JSONArray().put(item)));
        events.add(item);seq++;if(events.size()>1000)events.remove(0);
    }
    public void seed()throws Exception{
        if(seq!=0)throw new IOException();
        for(int i=1;i<=310;i++)submit(HomeChannel.newId(),"分页示例 · 第 "+i+" 组",i%20==0?"抱抱":null,null,null);
    }
    public JSONObject poll(long cursor)throws Exception{
        JSONArray list=new JSONArray();
        long next=cursor;
        for(JSONObject e:events)if(e.getLong("seq")>cursor){
            list.put(e);next=e.getLong("seq");
            if(list.length()==50)break;
        }
        return new JSONObject().put("events",list).put("cursor",next).put("more",next<seq);
    }
    public JSONObject submit(String id,String text,String action,Long replyTo,String mediaId)throws Exception{
        if(mediaId!=null&&!files.containsKey(mediaId)){
            if(archive==null||!meta.containsKey(mediaId))throw new IOException();
            archive.download(mediaId);
        }
        JSONObject quote=null;
        if(replyTo!=null){
            JSONObject original=archive==null?null:archive.find(replyTo);
            if(original==null)for(JSONObject item:events)if(item.optLong("seq")==replyTo)original=item;
            if(original==null)throw new IOException("stale-quote");
            String body=LocalHistory.body(original);
            quote=new JSONObject().put("seq",replyTo).put("kind",original.getString("kind")).put("text",body.substring(0,Math.min(body.length(),240)));
        }
        String[] turns=Play.simulate(action,seq+1,events);
        for(String kind:new String[]{"user","agent"}){
            events.add(new JSONObject().put("seq",++seq).put("time",System.currentTimeMillis()).put("kind",kind)
                .put("text",kind.equals("user")?text:mediaId==null?"已收到你的测试消息":"原样回传附件，点开试试看")
                .put("quoted",kind.equals("user")?quote:null).put("action",turns[kind.equals("user")?0:1]).put("attachment",meta.get(mediaId)));
            if(events.size()>1000)events.remove(0);
        }
        if(archive!=null)archive.save(poll(seq-2));
        return new JSONObject().put("status","queued");
    }
    public JSONObject upload(byte[] data,String mime,boolean sticker)throws Exception{
        if(bytes+data.length>24*1024*1024||files.size()>=100)throw new IOException("demo-full");
        String id=HomeChannel.newId();
        JSONObject item=new JSONObject().put("id",id).put("mime",mime).put("size",data.length)
            .put("kind",sticker?"sticker":mime.startsWith("image/")?"image":"voice");
        if(archive!=null)archive.keep(id,data);
        files.put(id,data);meta.put(id,item);bytes+=data.length;
        return item;
    }
    public byte[] download(String id)throws IOException{
        if(!files.containsKey(id)&&archive!=null)return archive.download(id);
        if(!files.containsKey(id))throw new IOException();
        return files.get(id);
    }
    public JSONObject stickers()throws Exception{
        JSONArray items=new JSONArray();
        for(String id:shelf.keySet())items.put(new JSONObject(meta.get(id).toString()).put("label",shelf.get(id)).put("tags",tags.get(id)));
        return new JSONObject().put("items",items);
    }
    void remember(JSONObject file)throws Exception{
        if(archive==null||file==null)return;
        String id=file.getString("id");
        if(!meta.containsKey(id)){
            archive.download(id);
            meta.put(id,file);
        }
    }
    public void updateSticker(String id,String label,boolean remove,JSONArray words)throws Exception{
        if(!meta.containsKey(id)||"voice".equals(meta.get(id).getString("kind")))throw new IOException();
        if(remove){shelf.remove(id);tags.remove(id);}else{shelf.put(id,label);if(words!=null)tags.put(id,words);}
        if(archive!=null)archive.saveStickers(stickers());
    }
}
