package home.channel;
import org.json.JSONArray;
import org.json.JSONObject;

public class InboxSmoke {
    private static JSONObject page(long start,String... kinds)throws Exception{
        JSONArray rows=new JSONArray();
        for(String kind:kinds)rows.put(new JSONObject().put("kind",kind).put("seq",++start));
        return new JSONObject().put("cursor",start).put("events",rows);
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0){
            java.io.BufferedReader in=new java.io.BufferedReader(new java.io.InputStreamReader(System.in));
            if(args[0].equals("managed")){
                String invitation=in.readLine();
                HomeChannel phone=HomeChannel.pair(invitation)[0].activate();
                if(!phone.ready()||!phone.managed())throw new AssertionError();
                try{HomeChannel.pair(invitation)[0].activate();throw new AssertionError("reused invite");}
                catch(HomeChannel.Failure denied){if(denied.status!=401)throw denied;}
                String[] wrong=phone.pairing().split("[|]");wrong[2]="0".repeat(64);
                try{HomeChannel.pair(String.join("|",wrong))[0].ready();throw new AssertionError("wrong pin");}
                catch(javax.net.ssl.SSLException expected){}
                String saved=phone.pairing(),instance=phone.instance();
                System.out.println("paired");System.out.flush();
                String signal=in.readLine(),sender="192.168.43.8";
                String hint=saved+"|lan,192.168.43.7,18768";
                HomeChannel listen=HomeChannel.select(HomeChannel.pair(hint),1,true,instance);
                long now=System.currentTimeMillis();
                HomeChannel next=listen.acceptBeacon(signal,sender,now);
                if(next==null||!next.label().contains(sender)||!next.automatic()||
                   listen.acceptBeacon(signal,sender,now+190000)!=null||
                   listen.acceptBeacon(signal,"192.168.43.4",now)!=null||
                   listen.acceptBeacon(signal.replace("18768","18767"),sender,now)!=null)
                    throw new AssertionError("hotspot address proof");
                HomeChannel restored=HomeChannel.select(HomeChannel.pair(saved),0,false,instance);
                if(!restored.ready()||restored.latest().getLong("cursor")!=0)throw new AssertionError("restart");
                System.out.println("restored");System.out.flush();
                in.readLine();
                try{restored.ready();throw new AssertionError("revoked device");}
                catch(HomeChannel.Failure denied){if(denied.status!=401)throw denied;}
                return;
            }
            HomeChannel[] routes=HomeChannel.pair(in.readLine());
            HomeChannel auto=HomeChannel.select(routes,0,true,null);
            if(!auto.ready()||auto.selected()!=0)throw new AssertionError();
            String id=HomeChannel.newId();
            auto.submit(id,"切换测试");
            System.out.println("disconnect");System.out.flush();
            if(!"offline".equals(in.readLine()))throw new AssertionError();
            Inbox box=new Inbox(0);
            for(int n=0;box.cursor()<2&&n<30;n++){
                box.accept(auto.poll(box.cursor()));Thread.sleep(50);
            }
            if(box.cursor()!=2||box.count()!=1||auto.selected()!=1)throw new AssertionError("handover");
            if(!"replied".equals(auto.receipt(id).getString("status")))throw new AssertionError("receipt");
            Inbox restored=new Inbox(box.cursor(),box.count());
            HomeChannel reopened=HomeChannel.select(routes,0,true,auto.instance());
            if(restored.accept(reopened.poll(restored.cursor()))!=0||restored.count()!=1||reopened.selected()!=1)
                throw new AssertionError("duplicated notification");
            try{HomeChannel.select(routes,0,false,auto.instance()).ready();throw new AssertionError("manual fallback");}
            catch(java.net.ConnectException expected){}
            try{HomeChannel.select(routes,0,true,HomeChannel.newId()).poll(0);throw new AssertionError("different channel");}
            catch(HomeChannel.Failure expected){if(expected.status!=409)throw expected;}
            String[] bad=auto.pairing().split("[|]");bad[2]="0".repeat(64);
            try{HomeChannel.select(HomeChannel.pair(String.join("|",bad)),1,true,null).ready();throw new AssertionError("pin");}
            catch(javax.net.ssl.SSLException expected){}
            System.out.println("drop-backup");System.out.flush();
            if(!"both-offline".equals(in.readLine()))throw new AssertionError();
            try{auto.poll(box.cursor());throw new AssertionError("both routes should be down");}
            catch(java.net.ConnectException expected){}
            System.out.println("restore");System.out.flush();
            if(!"restored".equals(in.readLine()))throw new AssertionError();
            if(box.accept(auto.poll(box.cursor()))!=0||auto.selected()!=0||box.cursor()!=2||box.count()!=1)
                throw new AssertionError("reverse handover");
            if(!auto.submit(id,"切换测试").getBoolean("duplicate")||auto.latest().getLong("cursor")!=2)
                throw new AssertionError("duplicate send");
            return;
        }
        Inbox box=new Inbox(800);
        if(box.accept(page(800,"user"))!=0)throw new AssertionError("self");
        JSONObject incoming=page(801,"agent","user","agent");
        if(box.accept(incoming)!=2||box.accept(incoming)!=0)throw new AssertionError("duplicate");
        if(box.accept(page(803,"agent","agent"))!=3)throw new AssertionError("overlap");
        try{box.accept(page(807,"agent"));throw new AssertionError("gap");}
        catch(java.io.IOException expected){}
        if(box.cursor()!=805)throw new AssertionError("partial");
        box.seen(809);
        if(box.accept(page(809,"agent"))!=1)throw new AssertionError("read");
        box.seen(804);
        if(box.cursor()!=810)throw new AssertionError("regression");
        System.out.println("PASS notification count, own message filtering, gaps and replay");
    }
}
