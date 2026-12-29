package home.channel;

import org.json.JSONObject;
import org.json.JSONException;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import javax.net.ssl.*;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

/** Blocking transport. Call on an IO thread. Persist IDs before submitting. */
public final class HomeChannel implements ChatSource {
    static final int BUILD=32,PROTOCOL=2;
    private final String base, key;
    private volatile String instance;
    private SSLSocketFactory tls;
    private String label="USB 测试";
    private String pairing;
    volatile String persisted;
    private int routeIndex;
    private HomeChannel[] alternatives;
    private volatile HomeChannel activeRoute;
    private boolean managed,invitation;
    private String host;
    private byte[] fingerprint;

    boolean managed(){return managed&&!invitation;}
    boolean canDiscover(){return managed&&pairing.contains("|lan,");}
    boolean invitation(){return invitation;}
    private static byte[] sha(byte[] b)throws java.security.NoSuchAlgorithmException{
        return MessageDigest.getInstance("SHA-256").digest(b);
    }
    private static String hex(byte[] b){
        StringBuilder out=new StringBuilder();
        for(byte x:b)out.append(Integer.toHexString((x&255)|256).substring(1));
        return out.toString();
    }
    private boolean verifySession(String address,SSLSession session){
        if(!host.equals(address))return false;
        try{
            X509Certificate cert=(X509Certificate)session.getPeerCertificates()[0];
            cert.checkValidity();
            return MessageDigest.isEqual(fingerprint,sha(cert.getEncoded()));
        }catch(Exception invalid){return false;}
    }
    // Exchange a short-lived invitation once. Only the phone-generated credential is stored.
    HomeChannel activate()throws Exception{
        if(!invitation)return this;
        byte[] bytes=new byte[32];new java.security.SecureRandom().nextBytes(bytes);
        String token=hex(bytes);
        HomeChannel[] stored=pair("wn2d|"+token+pairing.substring(pairing.indexOf('|',4)));
        attempt(this,"device",new byte[0],"application/json",false,token);
        return select(stored,routeIndex,automatic(),null);
    }
    private String[] fields(){return pairing.split("[|]",-1);}
    private volatile HomeChannel recovered;
    private long retryDiscovery;
    HomeChannel withAddress(String address,int port)throws Exception{
        if(!managed()||!canDiscover()||port<1||port>65535)throw new IllegalArgumentException();
        String[] values=fields();
        for(int i=3;i<values.length;i++){
            if(values[i].startsWith("lan,")){
                values[i]="lan,"+address+","+port;
                HomeChannel[] options=pair(String.join("|",values));
                return select(options,i-3,automatic(),instance);
            }
        }
        throw new IllegalArgumentException();
    }
    HomeChannel acceptBeacon(String message,String sender,long time)throws Exception{
        String[] parts=message.split("[|]",-1);
        if(parts.length!=5||!parts[0].equals("wn2")||!parts[1].equals(sender)||
            !parts[2].matches("[1-9][0-9]{0,4}")||!parts[3].matches("[0-9]{10}")||
            Math.abs(Long.parseLong(parts[3])-time/1000)>180||!parts[4].matches("[0-9a-f]{64}"))return null;
        javax.crypto.Mac hmac=javax.crypto.Mac.getInstance("HmacSHA256");
        hmac.init(new javax.crypto.spec.SecretKeySpec(sha(("discover:"+key).getBytes(StandardCharsets.UTF_8)),"HmacSHA256"));
        byte[] expected=hmac.doFinal(message.substring(0,message.lastIndexOf('|')).getBytes(StandardCharsets.UTF_8));
        if(!MessageDigest.isEqual(hex(expected).getBytes(StandardCharsets.UTF_8),parts[4].getBytes(StandardCharsets.UTF_8)))return null;
        return withAddress(sender,Integer.parseInt(parts[2]));
    }
    // Passive, bounded listening on a hotspot. No subnet probes or outbound credentials.
    private synchronized HomeChannel discover(HomeChannel last)throws IOException{
        if(last!=activeRoute)return activeRoute;
        if(!managed()||!canDiscover()||instance==null||!automatic()||(retryDiscovery!=0&&System.nanoTime()<retryDiscovery))return null;
        retryDiscovery=System.nanoTime()+6000000000L;
        long end=System.nanoTime()+2600000000L;
        try(DatagramSocket socket=new DatagramSocket(18769)){
            byte[] bytes=new byte[192];
            for(int i=0;i<48;i++){
                long left=(end-System.nanoTime())/1000000;
                if(left<=0)break;
                socket.setSoTimeout((int)left);
                DatagramPacket packet=new DatagramPacket(bytes,bytes.length);
                socket.receive(packet);
                HomeChannel found=acceptBeacon(new String(bytes,0,packet.getLength(),StandardCharsets.US_ASCII),
                    packet.getAddress().getHostAddress(),System.currentTimeMillis());
                if(found==null)continue;
                HomeChannel target=found.alternatives[found.routeIndex];
                JSONObject info=new JSONObject(new String(attempt(target,"link",null,null,false),StandardCharsets.UTF_8));
                if(!info.getBoolean("ready")||!instance.equals(info.getString("instance")))throw new Failure(409);
                alternatives=found.alternatives;recovered=target;activeRoute=target;
                return target;
            }
        }catch(Failure e){throw e;}catch(Exception unavailable){return null;}
        return null;
    }
    public String label(){return activeRoute==null?label:"自动 · "+activeRoute.label;}
    boolean automatic(){return alternatives!=null;}
    String pairing(){return recovered==null?pairing:recovered.pairing;}
    int selected(){return activeRoute==null?routeIndex:activeRoute.routeIndex;}
    static HomeChannel select(HomeChannel[] choices,int at,boolean auto,String expected)throws Exception{
        // A new session object prevents late results from changing a manual selection.
        HomeChannel[] fresh=pair(choices[at].pairing);
        HomeChannel session=fresh[at];
        if(expected!=null)session.instance=UUID.fromString(expected).toString();
        if(auto&&(fresh.length>1||session.canDiscover())){session.alternatives=fresh;session.activeRoute=session;}
        return session;
    }
    public String instance(){return instance;}

    public HomeChannel(int localPort, String phoneKey) {
        if (localPort < 1 || localPort > 65535 || !phoneKey.matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("Invalid development channel");
        base = "http://127.0.0.1:" + localPort + "/v1/";
        key = phoneKey;
    }

    public static String newId() { return UUID.randomUUID().toString(); }

    public static HomeChannel[] pair(String code)throws Exception {
        if(code.length()>1024)throw new IllegalArgumentException();
        String[] parts=code.trim().split("[|]",-1);
        if(parts.length<4||parts.length>11||!("wn1".equals(parts[0])||"wn2".equals(parts[0])||"wn2d".equals(parts[0]))||
           !parts[1].matches("[a-f0-9]{64}")||!parts[2].matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException();
        byte[] pin=new byte[32];
        for(int i=0;i<32;i++)pin[i]=(byte)Integer.parseInt(parts[2].substring(i*2,i*2+2),16);
        HomeChannel[] routes=new HomeChannel[parts.length-3];
        for(int i=0;i<routes.length;i++){
            routes[i]=new HomeChannel(parts[1],pin,parts[i+3],!"wn1".equals(parts[0]));
            routes[i].invitation="wn2".equals(parts[0]);
            routes[i].pairing=code.trim();routes[i].routeIndex=i;
        }
        return routes;
    }
    private HomeChannel(String secret,byte[] pin,String route,boolean managed)throws Exception {
        String[] fields=route.split(",",-1);
        if(fields.length!=3||!fields[2].matches("[1-9][0-9]{0,4}"))throw new IllegalArgumentException();
        String ip=fields[1];
        this.host=ip;this.managed=managed;fingerprint=pin;
        String[] octets=ip.split("[.]",-1);
        if(octets.length!=4)throw new IllegalArgumentException();
        for(String octet:octets)
            if(!octet.matches("0|[1-9][0-9]{0,2}")||Integer.parseInt(octet)>255)throw new IllegalArgumentException();
        int a=Integer.parseInt(octets[0]),b=Integer.parseInt(octets[1]),port=Integer.parseInt(fields[2]);
        String kind=a==100&&b>=64&&b<=127?"tail":
            a==10||a==192&&b==168||a==172&&b>=16&&b<=31?"lan":"127.0.0.1".equals(ip)?"usb":"";
        if(kind.isEmpty()||!kind.equals(fields[0])||port>65535)throw new IllegalArgumentException();
        label=("tail".equals(kind)?"Tailscale":"lan".equals(kind)?"局域网 / 热点":"USB")+" · "+ip+":"+port;
        base="https://"+ip+":"+port+"/v1/";
        key=secret;
        SSLContext context=SSLContext.getInstance("TLS");
        context.init(null,new TrustManager[]{new X509TrustManager(){
            public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
            public void checkClientTrusted(X509Certificate[] chain,String auth)throws CertificateException{
                throw new CertificateException();
            }
            public void checkServerTrusted(X509Certificate[] chain,String auth)throws CertificateException{
                if(chain==null||chain.length==0)throw new CertificateException();
                chain[0].checkValidity();
                try{
                    if(!MessageDigest.isEqual(pin,MessageDigest.getInstance("SHA-256").digest(chain[0].getEncoded())))
                        throw new CertificateException("Certificate mismatch");
                }catch(java.security.NoSuchAlgorithmException e){throw new CertificateException(e);}
                if(chain[0].getSubjectAlternativeNames()!=null)
                    for(java.util.List<?> row:chain[0].getSubjectAlternativeNames())
                        if(managed?Integer.valueOf(2).equals(row.get(0))&&"microlight.invalid".equals(row.get(1)):
                           Integer.valueOf(7).equals(row.get(0))&&ip.equals(row.get(1)))return;
                throw new CertificateException("Address mismatch");
            }
        }},null);
        tls=context.getSocketFactory();
    }

    public boolean ready() throws IOException, JSONException {
        JSONObject info=call(managed?"link":"ready", null);
        if(info.optInt("protocol",PROTOCOL)!=PROTOCOL||info.optInt("minBuild",0)>BUILD)throw new Failure(426);
        if(!info.getBoolean("ready"))return false;
        String found=UUID.fromString(info.getString("instance")).toString();
        if(instance!=null&&!instance.equals(found))throw new Failure(409);
        instance=found;
        return true;
    }

    public JSONObject submit(String requestId, String text) throws IOException, JSONException {
        return submit(requestId,text,null);
    }

    public JSONObject submit(String requestId, String text, String action) throws IOException, JSONException {
        return submit(requestId,text,action,null);
    }

    public JSONObject submit(String requestId, String text, String action, Long replyTo) throws IOException, JSONException {
        return submit(requestId,text,action,replyTo,null);
    }
    public JSONObject submit(String requestId,String text,String action,Long replyTo,String mediaId) throws IOException,JSONException {
        return sendGroup(requestId,text,action,replyTo,mediaId,null);
    }
    JSONObject life(JSONObject req)throws IOException,JSONException{return call("life",req);}
    JSONObject compatibility()throws IOException,JSONException{return call("link",null);}
    JSONObject sendGroup(String requestId,String text,String action,Long replyTo,String mediaId,org.json.JSONArray images)throws IOException,JSONException {
        JSONObject body=new JSONObject().put("imageIds",images).put("mediaId",mediaId).put("requestId",requestId).put("text",text)
            .put("action",action).put("replyTo",replyTo);
        try{
            JSONObject result=call(images==null?"messages":"gallery",body);
            if(!requestId.equals(result.getString("requestId")))throw new IOException("receipt");
            return result;
        }catch(Failure e){throw e;}
        catch(IOException|JSONException lost){
            // Never resubmit after a broken response. Ask the durable index.
            if(instance==null)throw lost;
            JSONObject found=receipt(requestId);
            if("unknown".equals(found.getString("status")))throw lost;
            return found;
        }
    }
    public JSONObject receipt(String id)throws IOException,JSONException {
        JSONObject result=call("receipt",new JSONObject().put("requestId",id));
        if(!id.equals(result.getString("requestId")))throw new IOException("receipt");
        return result;
    }

    public JSONObject before(long exclusive) throws IOException,JSONException {
        if(exclusive<1)throw new IllegalArgumentException("Invalid history boundary");
        return call("history?before="+exclusive+"&limit=50",null);
    }
    /** Save the returned cursor only after storing all events locally. */
    public JSONObject latest() throws IOException, JSONException { return checked(call("events?latest=1",null),-1); }
    public JSONObject poll(long cursor) throws IOException, JSONException {
        if (cursor < 0) throw new IllegalArgumentException("Invalid cursor");
        return checked(call("events?after=" + cursor, null),cursor);
    }
    private JSONObject checked(JSONObject page,long after)throws IOException,JSONException {
        org.json.JSONArray rows=page.getJSONArray("events");
        long end=page.getLong("cursor"),start=after<0?end-rows.length():after;
        if(start<0||rows.length()>50||end-start!=rows.length()||
           (rows.length()==0&&(page.getBoolean("more")||after<0&&end!=0)))throw new IOException("gap");
        for(int i=0;i<rows.length();i++)
            if(rows.getJSONObject(i).getLong("seq")!=start+i+1)throw new IOException("gap");
        return page;
    }

    public static final class Failure extends IOException {
        public final int status;
        Failure(int code) { super("Home channel HTTP " + code); status = code; }
    }

    public JSONObject room(JSONObject report)throws IOException,JSONException{return call("room",report);}
    public JSONObject room()throws IOException,JSONException{return call("room",null);}
    public JSONObject stickers() throws IOException,JSONException {
        return call("stickers",null);
    }
    public JSONObject favorites(JSONObject request)throws IOException,JSONException{return call("favorites",request);}
    public void updateSticker(String id,String label,boolean remove,org.json.JSONArray tags) throws IOException,JSONException {
        call("stickers",new JSONObject().put("id",id).put("label",label).put("remove",remove).put("tags",tags));
    }
    public JSONObject sendMedia(String requestId,String caption,String mediaId) throws IOException,JSONException {
        return submit(requestId,caption,null,null,mediaId);
    }
    public JSONObject upload(byte[] data,String mime,boolean sticker) throws IOException,JSONException {
        if(data.length>12582912)throw new IOException("附件超过 12 MiB");
        return new JSONObject(new String(exchange("media",data,mime,sticker),StandardCharsets.UTF_8));
    }
    public byte[] download(String id) throws IOException {
        if(!id.matches("[a-f0-9]{64}"))throw new IOException("无效附件");
        return exchange("media/"+id,null,null,false);
    }
    private JSONObject call(String route, JSONObject body) throws IOException, JSONException {
        byte[] data=exchange(route,body==null?null:body.toString().getBytes(StandardCharsets.UTF_8),"application/json",false);
        return new JSONObject(new String(data,StandardCharsets.UTF_8));
    }
    private byte[] exchange(String route,byte[] bytes,String mime,boolean sticker) throws IOException {
        if(invitation)throw new Failure(401);
        HomeChannel first=activeRoute;
        if(first==null)return attempt(this,route,bytes,mime,sticker);
        // Room heartbeats and motion outcomes are idempotent. Never repeat a chat or upload.
        boolean safe=bytes==null||"receipt".equals(route)||"room".equals(route);
        IOException last=null;
        for(int n=0;n<(safe?alternatives.length:1);n++){
            HomeChannel candidate=alternatives[(first.routeIndex+n)%alternatives.length];
            try{
                if(n>0&&instance!=null){
                    JSONObject info=new JSONObject(new String(attempt(candidate,managed?"link":"ready",null,null,false),StandardCharsets.UTF_8));
                    if(!info.getBoolean("ready")||!instance.equals(info.getString("instance")))throw new Failure(409);
                }
                byte[] result=attempt(candidate,route,bytes,mime,sticker);
                if(n>0)synchronized(this){if(activeRoute==first)activeRoute=candidate;}
                return result;
            }catch(JSONException malformed){throw new IOException("invalid identity");}
            catch(IOException e){
                if(e instanceof SSLException&&!managed||e instanceof Failure||"Oversized response".equals(e.getMessage()))throw e;
                last=e;
            }
        }
        if(safe&&managed){
            HomeChannel target=discover(first);
            if(target!=null)return attempt(target,route,bytes,mime,sticker);
        }
        throw last;
    }
    private byte[] attempt(HomeChannel endpoint,String route,byte[] bytes,String mime,boolean sticker)throws IOException{
        return attempt(endpoint,route,bytes,mime,sticker,null);
    }
    private byte[] attempt(HomeChannel endpoint,String route,byte[] bytes,String mime,boolean sticker,String device)throws IOException{
        HttpURLConnection connection = (HttpURLConnection)new URL(endpoint.base + route).openConnection(Proxy.NO_PROXY);
        try {
            if(endpoint.tls!=null)((HttpsURLConnection)connection).setSSLSocketFactory(endpoint.tls);
            if(endpoint.managed)((HttpsURLConnection)connection).setHostnameVerifier(endpoint::verifySession);
            if(device!=null)connection.setRequestProperty("X-Device-Key",device);
            connection.setConnectTimeout(automatic()?2400:4000);
            connection.setReadTimeout(12000);
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            if(endpoint.managed){
                connection.setRequestProperty("X-WN-Build",Integer.toString(BUILD));
                connection.setRequestProperty("X-WN-Protocol",Integer.toString(PROTOCOL));
            }
            connection.setRequestProperty("Authorization", "Bearer " + key);
            if(instance!=null)connection.setRequestProperty("X-Channel-Instance",instance);
            if (bytes != null) {
                if(sticker)connection.setRequestProperty("X-Sticker","1");
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(bytes.length);
                connection.setRequestProperty("Content-Type", mime);
                try (OutputStream out = connection.getOutputStream()) { out.write(bytes); }
            }
            int code = connection.getResponseCode();
            if(code<0)throw new IOException("missing response");
            if (code != 200) throw new Failure(code);
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream data = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int size; (size = in.read(buffer)) != -1;) {
                    if (data.size() + size > 12582912) throw new IOException("Oversized response");
                    data.write(buffer, 0, size);
                }
                return data.toByteArray();
            }
        } finally { connection.disconnect(); }
    }
}
