package home.channel;
import org.json.*;
import java.util.*;
import java.io.*;

public class HistorySmoke {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void roomConversation(File root)throws Exception{
        String key=UUID.randomUUID().toString();
        LocalHistory disk=new LocalHistory(root,key);
        DemoChat chat=new DemoChat();
        RoomTimeline room=new RoomTimeline();
        chat.restore(disk,disk.latest());
        chat.submit("from-chat","一起去窗边吗",null,null,null);
        room.accept(disk.latest().getJSONArray("events"));
        check(room.last()==2&&room.events().size()==2);
        byte[] png={1,2,3,4};
        String photo=chat.upload(png,"image/png",true).getString("id");
        chat.submit("from-room","在这里","抱抱",1L,photo);
        JSONArray arrived=chat.poll(2).getJSONArray("events");
        room.accept(arrived);room.accept(arrived);
        check(room.events().size()==4);
        JSONObject event=arrived.getJSONObject(0);
        check(RoomTimeline.caption(event).contains("抱抱")&&RoomTimeline.caption(event).contains("在这里"));
        check(event.getJSONObject("quoted").getLong("seq")==1&&event.getJSONObject("attachment").getString("id").equals(photo));
        LocalHistory reopened=new LocalHistory(root,key);
        check(reopened.latest().getJSONArray("events").length()==4&&reopened.find(3).getString("text").equals("在这里"));
        check(reopened.search("在这里",Long.MAX_VALUE,0).length()>0);
        check(Arrays.equals(reopened.download(photo),png));
        chat.invite("井字棋");room.accept(chat.poll(4).getJSONArray("events"));
        check(room.last()==5&&RoomTimeline.caption(reopened.find(5)).contains("井字棋"));
        check(!RoomTimeline.caption(new JSONObject().put("action","惊喜卡").put("text","秘密")).contains("秘密"));
        for(int n=0;n<16;n++)chat.submit("more-"+n,"新消息 "+n,null,null,null);
        room.accept(chat.latest().getJSONArray("events"));room.accept(arrived);
        check(room.events().size()==RoomTimeline.LIMIT&&room.last()==37);
        check(room.events().iterator().next().getLong("seq")==14&&reopened.find(1)!=null&&reopened.find(37)!=null);
        room.clear();check(room.events().isEmpty()&&room.last()==0);
        System.out.println("PASS room and chat share history, quotes, stickers, proactive events, reconnect deduplication and offline search");
    }
    public static void main(String[] args)throws Exception{
        roomConversation(new File(args[0]));
        for(String action:Play.tabs[0]){
            JSONObject event=new JSONObject().put("kind","user").put("action",action);
            boolean light=Arrays.asList("戳戳","摸头","揪呆毛","偷看","早安","晚安").contains(action);
            check(Play.compact(event)==light);
            check(Play.compact(event.put("kind","assistant"))==light);
            for(String field:new String[]{"quoted","attachment","text","proactive"}){
                event.put(field,field.equals("text")?"附言":field.equals("proactive")?Boolean.TRUE:new JSONObject());
                check(!Play.compact(event));event.remove(field);
            }
        }
        check("亲亲".equals(Play.replyTo("亲亲"))&&"抱抱".equals(Play.replyTo("求抱抱")));
        File root=new File(args[0]);
        String key=UUID.randomUUID().toString();
        DemoChat server=new DemoChat();
        server.seed();
        LocalHistory disk=new LocalHistory(root,key);
        disk.save(server.latest());disk.save(server.latest());
        disk.save(server.before(90));
        check(disk.latest().getLong("cursor")==620);
        long n=621;
        for(int i=0;i<20&&n>0;i++)n=new LocalHistory(root,key).fill(server,n);
        check(n==-1);
        LocalHistory offline=new LocalHistory(root,key);
        for(long end=621;end>1;){
            JSONArray page=offline.before(end).getJSONArray("events");
            check(page.length()>0);
            for(int j=page.length()-1;j>=0;j--)check(page.getJSONObject(j).getLong("seq")==--end);
        }
        check(offline.poll(570).getJSONArray("events").getJSONObject(0).getLong("seq")==571);
        check(offline.before(1).getJSONArray("events").length()==0);
        check(new LocalHistory(root,UUID.randomUUID().toString()).latest().getLong("cursor")==0);
        byte[] clip={1,2,3};
        String id=server.upload(clip,"audio/ogg",false).getString("id");
        String photo=server.upload(clip,"image/png",false).getString("id");
        server.submit("upload","photo",null,null,photo);
        offline.save(server.poll(620));
        check(offline.missingMedia().size()==1&&offline.missingMedia().get(photo)==3L);
        offline.pin(server,photo);
        check(offline.missingMedia().isEmpty());
        check(Arrays.equals(offline.fetch(server,id),clip));
        check(Arrays.equals(new LocalHistory(root,key).download(id),clip));
        try{offline.download("../abc");throw new AssertionError();}catch(IOException expected){}
        try{offline.submit("1","hello",null,null,null);throw new AssertionError();}catch(IOException expected){}
        LocalHistory demo=new LocalHistory(root,"demo");
        server=new DemoChat();server.restore(demo,demo.latest());
        String picture=server.upload(clip,"image/png",false).getString("id");
        server.submit("1","纸条","小纸条",null,picture);
        DemoChat again=new DemoChat();again.restore(demo,demo.latest());
        again.submit("2","继续",null,null,null);
        check(demo.latest().getLong("cursor")==4);
        check(demo.latest().getJSONArray("events").getJSONObject(0).getString("text").equals("纸条"));
        check(Arrays.equals(demo.fetch(again,picture),clip));
        check(offline.latest().getLong("cursor")==622);
        JSONArray hits=offline.search("分页示例",Long.MAX_VALUE,0);
        check(hits.length()==31&&hits.getJSONObject(0).getLong("seq")==619);
        check(offline.search("分页示例",hits.getJSONObject(29).getLong("seq"),0).getJSONObject(0).getLong("seq")==559);
        check(offline.search("PHOTO",Long.MAX_VALUE,1).length()==1);
        check(offline.search("",Long.MAX_VALUE,2).length()==0);
        check(offline.search("抱抱",Long.MAX_VALUE,3).length()==30);
        check(demo.search("分页示例",Long.MAX_VALUE,0).length()==0);
        again.submit("3","带引用",null,1L,null);
        check(demo.find(5).getJSONObject("quoted").getLong("seq")==1);
        check(demo.find(5).getJSONObject("quoted").getString("text").contains("纸条"));
        check(!demo.find(6).has("quoted"));
        check(offline.find(630)==null);
        JSONObject list=new JSONObject().put("action","list");
        again.favorites(new JSONObject().put("action","save").put("seq",1).put("reason","旧纸条"));
        DemoChat reopened=new DemoChat();
        reopened.restore(demo,demo.latest());
        check(reopened.favorites(list).getInt("total")==1);
        LocalHistory copy=new LocalHistory(root,UUID.randomUUID().toString());
        copy.syncFavorites(reopened);
        check(copy.latest().getLong("cursor")==0);
        JSONObject item=copy.favorites(list).getJSONArray("items").getJSONObject(0);
        check(item.getString("reason").equals("旧纸条"));
        check(item.getJSONObject("message").getString("text").equals("纸条"));
        reopened.favorites(new JSONObject().put("action","remove").put("seq",1));
        check(copy.favorites(list).getInt("total")==1);
        copy.syncFavorites(reopened);
        check(copy.favorites(list).getInt("total")==0);
        DemoChat bulk=new DemoChat();bulk.seed();
        for(int i=1;i<=33;i++)bulk.favorites(new JSONObject().put("action","save").put("seq",i));
        copy.syncFavorites(bulk);
        check(copy.favorites(list).getInt("total")==33);
        check(copy.favorites(list.put("offset",30)).getJSONArray("items").length()==3);
        System.out.println("PASS offline favorites, restart, multi-page refresh, removal, independent cursor");
        java.time.ZoneId zone=java.time.ZoneId.of("America/New_York");
        java.time.LocalDate day=java.time.LocalDate.of(2026,3,8);
        long start=day.atStartOfDay(zone).toInstant().toEpochMilli(),end=day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        LocalHistory days=new LocalHistory(root,UUID.randomUUID().toString());
        JSONArray times=new JSONArray();
        for(long stamp:new long[]{start-1,start,end-1,end})times.put(new JSONObject().put("seq",times.length()+1).put("time",stamp).put("kind","user").put("text","约定"));
        days.save(new JSONObject().put("events",times));
        JSONArray match=days.search("约定",Long.MAX_VALUE,0,day,zone);
        check(match.length()==2&&match.getJSONObject(0).getLong("seq")==3&&match.getJSONObject(1).getLong("seq")==2);
        check(days.search("约定",3,0,day,zone).length()==1);
        check(days.search("约定",3,1,day,zone).length()==0);
        System.out.println("PASS local day boundary, DST, filter and pagination");
        System.out.println("PASS local search filters, pagination, isolation and reply after restart");
        reopened.remember(demo.find(1).getJSONObject("attachment"));
        reopened.updateSticker(picture,"星星",false,new JSONArray().put("晚安").put("贴贴"));
        DemoChat fresh=new DemoChat();fresh.restore(demo,demo.latest());
        JSONObject sticker=fresh.stickers().getJSONArray("items").getJSONObject(0);
        check(LocalHistory.matchesSticker(sticker,"星 晚安，贴贴"));
        check(!LocalHistory.matchesSticker(sticker,"星 开心"));
        check(Arrays.equals(clip,fresh.download(picture)));
        fresh.submit("4",null,null,null,picture);
        check(demo.find(7).getJSONObject("attachment").getString("id").equals(picture));
        check(copy.stickers().getJSONArray("items").length()==0);
        copy.saveStickers(fresh.stickers());
        check(copy.missingMedia().containsKey(picture));
        copy.pin(fresh,picture);check(!copy.missingMedia().containsKey(picture));
        fresh.updateSticker(picture,"",true,null);
        check(demo.stickers().getJSONArray("items").length()==0);
        check(copy.stickers().getJSONArray("items").length()==1);
        for(String name:new String[]{"井字棋","五子棋","猜拳","掷骰子"}){
            fresh.invite(name);
            JSONObject event=demo.find(demo.latest().getLong("cursor"));
            String action=event.getString("action");
            check(event.getBoolean("proactive")&&name.equals(Play.name(action))&&Play.group(action)==3);
            check(Play.invitation(action)&&Play.summary(action).isEmpty());
        }
        System.out.println("PASS sticker persistence, tags, offline pin, removal, resend and game invitations");
        System.out.println("PASS offline history: 620 messages, gaps, paging, replay, separate sessions, media, demo restart");
    }
}
