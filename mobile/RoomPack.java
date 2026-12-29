package home.channel;

import java.io.*;
import java.util.zip.*;
import java.util.*;
import org.json.*;
import java.nio.charset.StandardCharsets;

/** Only in-memory data entries. No archive-provided path is ever used on disk. */
final class RoomPack {
    static final int LIMIT=24*1024*1024;
    String title,author,credit;
    int[] palette,bubble;
    byte[] glb;
    int slot=-1;
    static byte[] read(InputStream in,int limit)throws IOException{
        if(in==null)throw new IOException("无法打开文件");
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] b=new byte[32768];int n;
        while((n=in.read(b))!=-1){
            if(n>limit-out.size())throw new IOException("文件过大");
            out.write(b,0,n);
        }
        return out.toByteArray();
    }
    static String label(String s,int max)throws IOException{
        if(s.trim().isEmpty()||s.length()>max||s.matches("(?s).*[\\p{Cntrl}\\p{Cf}].*"))throw new IOException("请检查名称和署名");
        return s.trim();
    }
    static int color(String s)throws IOException{
        if(!s.matches("#[0-9a-fA-F]{6}"))throw new IOException("颜色应为 #RRGGBB");
        return 0xff000000|Integer.parseInt(s.substring(1),16);
    }
    private static double level(int rgb){
        double n=0;
        for(int i=0;i<3;i++){
            double v=((rgb>>(16-i*8))&255)/255.;
            n+=(i==0?.2126:i==1?.7152:.0722)*(v<=.04045?v/12.92:Math.pow((v+.055)/1.055,2.4));
        }
        return n+.05;
    }
    private static void contrast(int a,int b)throws IOException{
        double r=level(a)/level(b);
        if(Math.max(r,1/r)<3)throw new IOException("文字与背景对比度过低");
    }
    static RoomPack parse(InputStream source)throws Exception{
        byte[] json=null,model=null;
        try(ZipInputStream in=new ZipInputStream(new BufferedInputStream(source))){
            ZipEntry entry;
            while((entry=in.getNextEntry())!=null){
                String name=entry.getName();
                if("pack.json".equals(name)&&json==null)json=read(in,8192);
                else if("furniture.glb".equals(name)&&model==null)model=read(in,LIMIT);
                else throw new IOException("资源包条目重复或不支持");
                in.closeEntry();
            }
        }
        if(json==null)throw new IOException("缺少 pack.json");
        JSONObject o=new JSONObject(new String(json,StandardCharsets.UTF_8));
        if(o.getInt("version")!=1)throw new IOException("未知版本");
        RoomPack p=new RoomPack();
        p.title=label(o.getString("name"),32);p.author=label(o.getString("author"),48);
        p.credit=label(o.getString("license"),180);
        if(o.has("theme")){
            JSONArray a=o.getJSONArray("theme");
            if(a.length()!=6)throw new IOException("主题应有六个颜色");
            int[] c=p.palette=new int[6];
            for(int i=0;i<c.length;i++)c[i]=color(a.getString(i));
            contrast(c[0],-1);contrast(c[4],-1);contrast(c[4],c[1]);contrast(c[4],c[2]);contrast(c[4],c[3]);contrast(c[5],c[1]);
        }
        if(o.has("bubble")){
            JSONObject b=o.getJSONObject("bubble");
            int radius=b.getInt("radius");
            if(radius<4||radius>30)throw new IOException("气泡圆角需在 4 到 30 之间");
            int[] c=p.bubble=new int[]{color(b.getString("start")),color(b.getString("end")),color(b.getString("border")),color(b.getString("ink")),radius};
            contrast(c[3],c[0]);contrast(c[3],c[1]);
            if((level(c[0])-level(c[3]))*(level(c[1])-level(c[3]))<0)throw new IOException("请使用明暗一致的渐变");
        }
        if(model!=null||o.has("slot")){
            p.slot=o.getInt("slot");
            if(p.slot<0||p.slot>=4||model==null||model.length<32)throw new IOException("缺少家具或尺寸编号无效");
            p.glb=model;
        }
        if(p.palette==null&&p.bubble==null&&p.glb==null)throw new IOException("空资源包");
        return p;
    }
    String info(){return title+"  ·  "+author+"\n"+credit;}
    String description(){
        return info()+"\n\n"+(palette==null?"":"主题色  ")+(bubble==null?"":"渐变气泡  ")+
            (glb==null?"":"家具 · "+RoomPlan.NAMES[RoomPlan.CUSTOM+slot])+
            "\n覆盖对应的社区位置。内置外观、头像与背景保留。家具在每个房间共用同一位置的模型。";
    }
    static void save(OutputStream dest,String title,String author,String license,int[] colors,int[] bubble,int slot,byte[] model)throws Exception{
        JSONObject root=new JSONObject().put("version",1).put("name",label(title,32)).put("author",label(author,48)).put("license",label(license,180));
        if(colors!=null){
            JSONArray theme=new JSONArray();
            for(int c:colors)theme.put(hex(c));
            root.put("theme",theme);
        }
        if(bubble!=null)root.put("bubble",new JSONObject().put("start",hex(bubble[0])).put("end",hex(bubble[1]))
            .put("border",hex(bubble[2])).put("ink",hex(bubble[3])).put("radius",bubble[4]));
        if(model!=null)root.put("slot",slot);
        try(ZipOutputStream out=new ZipOutputStream(dest)){
            out.putNextEntry(new ZipEntry("pack.json"));out.write(root.toString().getBytes(StandardCharsets.UTF_8));out.closeEntry();
            if(model!=null){out.putNextEntry(new ZipEntry("furniture.glb"));out.write(model);out.closeEntry();}
        }
    }
    private static String hex(int c){return String.format(Locale.ROOT,"#%06X",c&0xffffff);}
    // Desktop creator: manifest, target ZIP and optional GLB. Never reads app data.
    public static void main(String[] args)throws Exception{
        if(args.length<2||args.length>3)throw new IOException("pack.json target.zip [furniture.glb]");
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(ZipOutputStream out=new ZipOutputStream(bytes)){
            for(int i:new int[]{0,2})if(i<args.length){
                out.putNextEntry(new ZipEntry(i==0?"pack.json":"furniture.glb"));
                try(InputStream src=new FileInputStream(args[i])){out.write(read(src,i==0?8192:LIMIT));}
                out.closeEntry();
            }
        }
        RoomPack p=parse(new ByteArrayInputStream(bytes.toByteArray()));
        if(p.glb!=null)RoomGlb.inspectFurniture(p.glb,p.slot);
        java.nio.file.Files.write(new File(args[1]).toPath(),bytes.toByteArray(),java.nio.file.StandardOpenOption.CREATE_NEW);
        System.out.println(p.info());
    }
}
