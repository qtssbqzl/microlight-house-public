package home.channel;
import java.util.Arrays;
public class DemoSmoke {
    public static void main(String[] args)throws Exception{
        for(String name:new String[]{"重力四连","反井棋","五子棋","井字棋"}){
            ChatSource test=new DemoChat();
            boolean big="五子棋".equals(name);
            String play=name+(big?":v0:":":0:")+Play.cells.charAt(big?224:"重力四连".equals(name)?42:0);
            test.submit(HomeChannel.newId(),null,play,null,null);
            String reply=test.latest().getJSONArray("events").getJSONObject(1).getString("action");
            int w=Play.size(reply);
            if(w!=(big?15:"重力四连".equals(name)?7:"反井棋".equals(name)?4:3)||!Play.summary(reply).contains("轮到你"))throw new AssertionError(reply);
            if(big&&!reply.startsWith("五子棋:v1:"))throw new AssertionError();
        }
        if(Play.size("五子棋:53:A")!=8||Play.winner("AHBIC",4)!=2||Play.winner("A",7)!=-1||
            Play.landing("",7,6)!=48||Play.winner("qrstu",7)!=0||Play.winner("qjrkslt",7)!=1)throw new AssertionError("board variants");
        ChatSource game=new DemoChat();
        game.submit(HomeChannel.newId(),null,"井字棋:0:A",null,null);
        String board=game.latest().getJSONArray("events").getJSONObject(1).getString("action");
        if(!board.matches("井字棋:1:A[B-I]")||Play.winner("ADBEC",3)!=1||Play.winner("AIBJCKDLE",8)!=1)throw new AssertionError();
        if(!Play.summary("猜拳·石头·剪刀").contains("你赢了"))throw new AssertionError();
        ChatSource demo=new DemoChat();
        for(String mime:new String[]{"image/png","audio/wav"}){
            byte[] data={1,2,3};
            String id=demo.upload(data,mime,false).getString("id");
            if(!Arrays.equals(data,demo.download(id)))throw new AssertionError();
            if(mime.startsWith("image")){
                demo.updateSticker(id,"小猫",false);
                if(!demo.stickers().getJSONArray("items").getJSONObject(0).getString("label").equals("小猫"))throw new AssertionError();
                demo.updateSticker(id,"",true);
                if(demo.stickers().getJSONArray("items").length()!=0)throw new AssertionError();
            }
            long before=demo.latest().getLong("cursor");
            demo.submit(HomeChannel.newId(),null,"抱抱",null,id);
            var events=demo.poll(before).getJSONArray("events");
            if(events.length()!=2||!events.getJSONObject(1).getJSONObject("attachment").getString("id").equals(id))throw new AssertionError();
        }
        for(int n=0;n<75;n++)demo.submit(HomeChannel.newId(),"消息",null,null,null);
        if(demo.latest().getJSONArray("events").length()!=50)throw new AssertionError();
        DemoChat example=new DemoChat();example.seed();
        long boundary=621;
        while(boundary>1){
            var page=example.before(boundary);
            var list=page.getJSONArray("events");
            if(list.length()!=Math.min(50,boundary-1))throw new AssertionError();
            long first=page.getLong("nextBefore");
            if(example.poll(first-1).getJSONArray("events").getJSONObject(0).getLong("seq")!=first)throw new AssertionError();
            if(first!=boundary-list.length())throw new AssertionError();
            boundary=first;
        }
    }
}
