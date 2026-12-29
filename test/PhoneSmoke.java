import home.channel.HomeChannel;
import java.io.*;
public class PhoneSmoke {
    public static void main(String[] args) throws Exception {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        if(args[0].equals("network-dsh")){
            var routes=HomeChannel.pair(in.readLine());
            if(!routes[0].ready()||!routes[1].ready()||!routes[0].instance().equals(routes[1].instance()))throw new AssertionError();
            byte[] png=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
            var wav=java.nio.ByteBuffer.allocate(1644).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            wav.put("RIFF".getBytes()).putInt(1636).put("WAVEfmt ".getBytes()).putInt(16)
                .putShort((short)1).putShort((short)1).putInt(8000).putInt(16000).putShort((short)2).putShort((short)16)
                .put("data".getBytes()).putInt(1600);
            for(int i=0;i<800;i++)wav.putShort((short)(3000*Math.sin(i*.3456)));
            String[] actions={"抱抱","早安","摸头"};
            for(int i=0;i<3;i++){
                HomeChannel a=routes[i%2],b=routes[1-i%2];
                byte[] data=i==0?null:i==1?png:wav.array();
                String media=data==null?null:b.upload(data,i==1?"image/png":"audio/wav",false).getString("id");
                String id=HomeChannel.newId();
                if(!"queued".equals(a.submit(id,"隔离测试",actions[i],null,media).getString("status")))throw new AssertionError();
                if(!b.submit(id,"隔离测试",actions[i],null,media).getBoolean("duplicate"))throw new AssertionError();
                for(int n=0;;n++){
                    var page=b.poll(i*2+1);
                    if(page.getJSONArray("events").length()>0){
                        var event=page.getJSONArray("events").getJSONObject(0);
                        if(!id.equals(event.getString("requestId"))||!"agent".equals(event.getString("kind"))||
                           !actions[i].equals(event.getString("action"))||!"DSH 隔离测试 · 已收到".equals(event.getString("text")))throw new AssertionError();
                        if(data!=null&&(!media.equals(event.getJSONObject("attachment").getString("id"))||
                            !java.util.Arrays.equals(data,b.download(media))))throw new AssertionError();
                        if(i==1){
                            a.favorites(new org.json.JSONObject().put("action","save").put("seq",event.getLong("seq")).put("reason","看看原图"));
                            var star=b.favorites(new org.json.JSONObject().put("action","list")).getJSONArray("items").getJSONObject(0);
                            String image=star.getJSONObject("message").getJSONObject("attachment").getString("id");
                            if(!java.util.Arrays.equals(png,b.download(image)))throw new AssertionError("Missing favorite image");
                            b.updateSticker(image,"猫猫",false,new org.json.JSONArray().put("开心").put("贴贴"));
                            if(!a.stickers().getJSONArray("items").getJSONObject(0).getJSONArray("tags").getString(1).equals("贴贴"))throw new AssertionError();
                        }
                        break;
                    }
                    if(n>100)throw new AssertionError("No response");
                    Thread.sleep(80);
                }
            }
            return;
        }
        if(args[0].equals("network")){
            String code=in.readLine();
            HomeChannel[] routes=HomeChannel.pair(code);
            if(routes.length!=2||!routes[0].ready()||!routes[1].ready()||
                !routes[0].instance().equals(routes[1].instance()))throw new AssertionError();
            String id=HomeChannel.newId();
            if(!routes[0].submit(id,"跨线路","抱抱").getString("status").equals("queued"))throw new AssertionError();
            if(!routes[1].submit(id,"跨线路","抱抱").getBoolean("duplicate"))throw new AssertionError();
            for(int i=0;i<50&&routes[1].poll(1).getLong("cursor")<2;i++)Thread.sleep(50);
            if(!"抱抱".equals(routes[1].poll(1).getJSONArray("events").getJSONObject(0).getString("action")))
                throw new AssertionError();
            String[] fields=code.split("[|]");
            fields[2]="0".repeat(64);
            try{HomeChannel.pair(String.join("|",fields))[0].ready();throw new AssertionError();}
            catch(javax.net.ssl.SSLException expected){}
            fields[3]="lan,8.8.8.8,443";
            try{HomeChannel.pair(String.join("|",fields));throw new AssertionError();}
            catch(IllegalArgumentException expected){}
            fields[3]="lan,192.168.43.9,18768";
            fields[4]="tail,100.92.0.2,18768";
            if(!HomeChannel.pair(String.join("|",fields))[1].label().startsWith("Tailscale"))throw new AssertionError();
            return;
        }
        HomeChannel phone = new HomeChannel(Integer.parseInt(args[0]), in.readLine());
        if (!phone.ready()) throw new AssertionError();
        if(phone.latest().getLong("cursor")<0)throw new AssertionError();
        if(args.length>1&&args[1].equals("mp3")){
            // Three silent MPEG-1 Layer III test frames, 128 kbit/s, 44.1 kHz.
            byte[] original=new byte[417*3];
            for(int i=0;i<original.length;i+=417){
                original[i]=(byte)0xff;original[i+1]=(byte)0xfb;
                original[i+2]=(byte)0x90;original[i+3]=(byte)0xc0;
            }
            String key=phone.upload(original,"audio/mpeg",false).getString("id");
            phone.submit(HomeChannel.newId(),null,null,null,key);
            for(int i=0;i<100;i++){
                var events=phone.latest().getJSONArray("events");
                if(events.length()==2){
                    var msg=events.getJSONObject(1);
                    var media=msg.getJSONObject("attachment");
                    if(!"agent".equals(msg.getString("kind"))||!"voice".equals(media.getString("kind"))||
                       !"audio/mpeg".equals(media.getString("mime"))||!key.equals(media.getString("id"))||
                       !java.util.Arrays.equals(original,phone.download(key)))throw new AssertionError("MP3 reply changed");
                    phone.favorites(new org.json.JSONObject().put("action","save").put("seq",msg.getLong("seq")).put("reason","试听"));
                    var favorite=phone.favorites(new org.json.JSONObject().put("action","list")).getJSONArray("items")
                        .getJSONObject(0).getJSONObject("message").getJSONObject("attachment");
                    if(!"audio/mpeg".equals(favorite.getString("mime"))||
                       !java.util.Arrays.equals(original,phone.download(favorite.getString("id"))))throw new AssertionError("MP3 favorite changed");
                    System.out.println("PASS original MP3 reply and favorite, bytes="+original.length);
                    return;
                }
                Thread.sleep(50);
            }
            throw new AssertionError("MP3 timeout");
        }
        if(args.length>1&&args[1].equals("generated")){
            var page=phone.latest().getJSONArray("events");
            if(page.length()!=4)throw new AssertionError("Unexpected message count");
            for(int i=1;i<=3;i+=2){
                var event=page.getJSONObject(i);
                var file=event.getJSONObject("attachment");
                if(!"agent".equals(event.getString("kind")))throw new AssertionError("Missing reply");
                byte[] data=phone.download(file.getString("id"));
                if(data.length!=file.getInt("size"))throw new AssertionError("Incomplete download");
                if(i==1){
                    try(var audio=javax.sound.sampled.AudioSystem.getAudioInputStream(new ByteArrayInputStream(data))){
                        if(audio.getFrameLength()<=0)throw new AssertionError("Empty WAV");
                        System.out.println("PASS Java voice frames="+audio.getFrameLength());
                    }
                }else{
                    var image=javax.imageio.ImageIO.read(new ByteArrayInputStream(data));
                    if(image==null||image.getWidth()!=1024||image.getHeight()!=1024)throw new AssertionError("Unexpected PNG");
                    System.out.println("PASS Java image 1024x1024 bytes="+data.length);
                }
            }
            return;
        }
        if(args.length>1&&args[1].equals("reconnect")){
            String id=HomeChannel.newId();
            if(!"unknown".equals(phone.receipt(id).getString("status")))throw new AssertionError();
            if(!"queued".equals(phone.submit(id,"测试断线","抱抱").getString("status")))throw new AssertionError();
            if(!phone.submit(id,"测试断线","抱抱").getBoolean("duplicate"))throw new AssertionError();
            long cursor=0;
            int interruptions=0;
            for(int i=0;i<40;i++){
                try{
                    var page=phone.poll(cursor);
                    var rows=page.getJSONArray("events");
                    for(int j=0;j<rows.length();j++)
                        if(rows.getJSONObject(j).getLong("seq")!=++cursor)throw new AssertionError();
                    if(cursor!=page.getLong("cursor"))throw new AssertionError();
                    if(!page.getBoolean("more"))break;
                }catch(IOException e){interruptions++;}
            }
            if(interruptions!=2||cursor!=1201)throw new AssertionError(interruptions+" / "+cursor);
            return;
        }
        if(args.length>1&&args[1].equals("archive")){
            long boundary=phone.latest().getLong("cursor")+1;
            if(boundary<=501)throw new AssertionError();
            while(boundary>1){
                var result=phone.before(boundary);
                var items=result.getJSONArray("events");
                if(items.length()!=Math.min(50,boundary-1))throw new AssertionError();
                for(int i=0;i<items.length();i++)
                    if(items.getJSONObject(i).getLong("seq")!=boundary-items.length()+i)throw new AssertionError();
                boundary=result.getLong("nextBefore");
                if(result.getBoolean("more")!=(boundary>1))throw new AssertionError();
            }
            return;
        }
        String id = HomeChannel.newId();
        byte[] png=java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
        var media=phone.upload(png,"image/png",true);
        if (!java.util.Arrays.equals(png,phone.download(media.getString("id")))) throw new AssertionError();
        if(args.length>1&&args[1].equals("usb")){
            String key=media.getString("id");
            phone.updateSticker(key,"测试",false);
            if(!phone.stickers().getJSONArray("items").getJSONObject(0).getString("id").equals(key))throw new AssertionError();
            phone.submit(id,null,"抱抱",null,key);
            for(int i=0;i<50;i++){
                var page=phone.latest();
                if(page.getLong("cursor")==2){
                    var reply=page.getJSONArray("events").getJSONObject(1);
                    if(!"抱抱".equals(reply.getString("action"))||!key.equals(reply.getJSONObject("attachment").getString("id")))throw new AssertionError();
                    return;
                }
                Thread.sleep(50);
            }
            throw new AssertionError();
        }
        boolean lab=args.length>1;

        if(lab && !phone.poll(0).getJSONArray("events").getJSONObject(0).getBoolean("proactive")) throw new AssertionError();
        if (!phone.submit(id, "你好 🌙", null, lab?1L:null,media.getString("id")).getString("status").equals("queued")) throw new AssertionError();
        if (!phone.submit(id, "你好 🌙", null, lab?1L:null,media.getString("id")).getBoolean("duplicate")) throw new AssertionError();
        System.out.println("QUEUED");
        for(int i=0;i<100;i++){
            var batch=phone.poll(lab?2:1);
            if(batch.getJSONArray("events").length()>0){
                var reply=batch.getJSONArray("events").getJSONObject(0);
                if(lab && args.length>1 && args[1].equals("actions")){
                    var motions=phone.room().getJSONArray("actions");
                    if(motions.length()!=1||!motions.getJSONObject(0).getString("action").equals("sit")||
                       !motions.getJSONObject(0).getString("text").equals("晚安"))throw new AssertionError("Missing motion");
                    var outcome=new org.json.JSONObject().put("id",motions.getJSONObject(0).getString("id")).put("result","finished");
                    var reported=new org.json.JSONObject().put("scene",new org.json.JSONObject().put("mode","editing"))
                        .put("receipts",new org.json.JSONArray().put(outcome));
                    if(phone.room(reported).getJSONArray("actions").length()!=0||phone.room(reported).getInt("v")!=1)
                        throw new AssertionError("Room feedback");
                }
                if(lab && !reply.getJSONObject("attachment").getString("id").equals(media.getString("id")))throw new AssertionError();
                if(lab && (!"抱抱".equals(reply.getString("action")) || reply.getJSONObject("quoted").getInt("seq")!=2 ||
                    !"明天见".equals(batch.getJSONArray("events").getJSONObject(1).getString("text")) ||
                    batch.getJSONArray("events").getJSONObject(1).has("action"))) throw new AssertionError();
                if (!reply.getString("requestId").equals(id) || !reply.getString("text").equals("晚安") ||
                     !phone.poll(batch.getLong("cursor")).getJSONArray("events").isEmpty()) throw new AssertionError();
                return;
            }
            Thread.sleep(80);
        }
        throw new AssertionError("Reply missing");
    }
}
