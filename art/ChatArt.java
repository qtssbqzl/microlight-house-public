import java.awt.*;
import java.awt.geom.*;
import java.awt.image.*;
import java.io.*;
import javax.imageio.ImageIO;

/** Draw the Android nine-patch resources and a contact sheet from the same artwork. */
public final class ChatArt {
    static final int S=3;
    static final Color navy=c(0x334278),white=Color.WHITE,gold=c(0xffcf64);
    static final String[] names={"探头鲸","呆萌问号","坏笑鲸","铁盆鲸","红发铁盆鲸","心动鲸"};
    static final String[] actions={"抱抱","摸头","亲亲","戳戳","送礼物","揪呆毛","投喂","求抱抱","早安","晚安"};
    static final int[] inks={0xa33c68,0x34608b,0xab3a52,0x4853a1,0xa54b37,0x237463,0x966022,0x864c99,0xa35a19,0x384c93};
    static final int[] fills={0xffe2ec,0xd8eeff,0xffe0df,0xe3e6ff,0xffe5da,0xd5f5e7,0xffedd0,0xf3e0ff,0xffedc2,0xdbe3ff};
    static BufferedImage girl;
    static File out;
    static Color c(int n){return new Color(n);}
    static Graphics2D pen(BufferedImage im){
        Graphics2D g=im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL,RenderingHints.VALUE_STROKE_PURE);
        return g;
    }
    static void shape(Graphics2D g,Shape s,Paint fill,Color edge,double w){
        if(fill!=null){g.setPaint(fill);g.fill(s);}
        if(edge!=null){g.setColor(edge);g.setStroke(new BasicStroke((float)w,1,1));g.draw(s);}
    }
    static void box(Graphics2D g,double x,double y,double w,double h,double r,Paint fill,Color edge,double weight){
        shape(g,new RoundRectangle2D.Double(x,y,w,h,r*2,r*2),fill,edge,weight);
    }
    static void dot(Graphics2D g,double x,double y,double r,Color color){
        shape(g,new Ellipse2D.Double(x-r,y-r,2*r,2*r),color,null,0);
    }
    static void line(Graphics2D g,double x,double y,double xx,double yy,Color color,double w){
        shape(g,new Line2D.Double(x,y,xx,yy),null,color,w);
    }
    static void text(Graphics2D g,String s,int x,int y,int size,Color color,boolean bold){
        g.setColor(color);g.setFont(new Font("Microsoft YaHei",bold?Font.BOLD:Font.PLAIN,size));g.drawString(s,x,y);
    }
    static void star(Graphics2D g,double x,double y,double r,Color fill,Color edge){
        Path2D p=new Path2D.Double();p.moveTo(x,y-r);
        p.quadTo(x+.18*r,y-.2*r,x+.77*r,y);p.quadTo(x+.18*r,y+.2*r,x,y+r);
        p.quadTo(x-.18*r,y+.2*r,x-.77*r,y);p.quadTo(x-.18*r,y-.2*r,x,y-r);
        shape(g,p,fill,edge,1.15);
    }
    static void heart(Graphics2D g,double x,double y,double r,Color color){
        Path2D p=new Path2D.Double();p.moveTo(x,y+r);
        p.curveTo(x-2*r,y-r*.22,x-.7*r,y-1.52*r,x,y-.52*r);
        p.curveTo(x+.7*r,y-1.52*r,x+2*r,y-.22*r,x,y+r);
        shape(g,p,color,null,0);
    }
    static void eye(Graphics2D g,double x,double y,double radius,boolean sleepy){
        Graphics2D p=(Graphics2D)g.create();p.translate(x,y);
        if(sleepy)p.clip(new Rectangle2D.Double(-5,-.6,10,6));
        LinearGradientPaint iris=new LinearGradientPaint(0,(float)-radius,0,(float)radius,
            new float[]{0,.35f,.68f,1},new Color[]{c(0x262052),c(0x423380),c(0x7662da),c(0xc1b6ff)});
        shape(p,new Ellipse2D.Double(-radius,-radius,radius*2,radius*2.05),iris,c(0x302651),.52);
        dot(p,.08,-.28,radius*.39,c(0x34265f));
        dot(p,-radius*.32,-radius*.45,radius*.27,white);
        dot(p,radius*.45,-radius*.24,radius*.13,white);
        shape(p,new Ellipse2D.Double(-radius*.6,radius*.46,radius*1.17,radius*.54),c(0xffc8c4ff),null,0);
        p.dispose();
    }
    static void character(Graphics2D base,double x,double y,double scale,int kind){
        Graphics2D g=(Graphics2D)base.create();g.translate(x,y);g.scale(scale,scale);g.translate(-47,-46);
        if(kind==4){
            // Draw a warm palette variant of the bundled character.
            float[][] palette={{0,0,1,0},{0,1,0,0},{1,0,0,0},{0,0,0,1}};
            BufferedImage warm=new BufferedImage(96,96,BufferedImage.TYPE_INT_ARGB);
            new BandCombineOp(palette,null).filter(girl.getRaster(),warm.getRaster());
            g.drawImage(warm,0,0,null);
        }else g.drawImage(girl,0,0,null);
        Color ink=kind==4?c(0x612631):c(0x252243);
        if(kind==1||kind==6){
            // Wide, glossy eyes and a tiny surprised mouth for the hair-tug card.
            for(double i:new double[]{39.7,54.2}){
                eye(g,i,46.2,kind==6?3.73:3.36,false);
                if(kind==6)line(g,i-2,50.7,i+1,50.7,c(0xff9fae),1.4);
            }
            if(kind==6){dot(g,47,50.2,1.14,c(0xb86177));dot(g,47,50.5,.57,c(0xffbdca));}
        }else{
            for(int i:new int[]{40,54}){
                box(g,i-3.8,42,7.6,7.2,2.3,c(0xffe6e2),null,0);
                if(kind==5){
                    shape(g,new Arc2D.Double(i-3.3,45,6.6,4.5,0,180,Arc2D.OPEN),null,ink,1.55);
                    line(g,i-1.8,49,i+1.8,49,c(0xff9eac),1.35);
                }else{
                    eye(g,i,45.8,2.8,true);
                    line(g,i-3.6,45,i+3,45.5,ink,1.55);
                }
            }
            if(kind==2){
                box(g,42,49,10,3.6,1.6,white,ink,.8);
                for(int i=44;i<52;i+=2)line(g,i,49.6,i,51.6,ink,.45);
            }
        }
        if(kind==3||kind==4){
            Path2D pot=new Path2D.Double();pot.moveTo(22,38);pot.lineTo(26,24);
            pot.curveTo(27,18,65,18,67,24);pot.lineTo(71,38);pot.closePath();
            LinearGradientPaint steel=new LinearGradientPaint(22,20,71,20,
                new float[]{0,.14f,.34f,.53f,.73f,1},new Color[]{c(0x535160),c(0x9596a9),c(0x68697c),white,c(0xbebeca),c(0x535460)});
            shape(g,pot,steel,ink,1.25);
            box(g,19,36,55,3.5,1.5,steel,ink,1);
            line(g,33,22,56,22,white,1);
            if(kind==4)star(g,68,40,5,gold,c(0xbf742c));
        }
        if(kind==5)shape(g,new Arc2D.Double(45,48,4,4,180,180,Arc2D.OPEN),null,ink,1);
        g.dispose();
    }
    static BufferedImage patch(int w,int h){
        return new BufferedImage(w*S+2,h*S+2,BufferedImage.TYPE_INT_ARGB);
    }
    static Graphics2D begin(BufferedImage im){
        Graphics2D g=pen(im);g.translate(1,1);g.scale(S,S);
        g.clipRect(0,0,(im.getWidth()-2)/S,(im.getHeight()-2)/S);return g;
    }
    static void save(BufferedImage im,String key,int x,int y,int left,int top,int right,int bottom)throws IOException{
        int w=im.getWidth(),h=im.getHeight();
        Graphics2D g=im.createGraphics();g.setColor(Color.BLACK);
        g.fillRect(1+x*S,0,S,1);g.fillRect(0,1+y*S,1,S);
        g.fillRect(1+left*S,h-1,w-2-(left+right)*S,1);
        g.fillRect(w-1,1+top*S,1,h-2-(top+bottom)*S);
        g.dispose();ImageIO.write(im,"png",new File(out,key+".9.png"));
    }
    static void symbol(Graphics2D g,int i){
        Color edge=c(inks[i]),pink=c(0xf57091);
        if(i==8){
            for(int j=0;j<8;j++){g.rotate(Math.PI/4);line(g,0,8,0,10,edge,1.5);}
            dot(g,0,0,6,c(0xffb838));dot(g,-2,-2,1.5,white);
        }else if(i==9){
            dot(g,0,0,9,edge);dot(g,4,-3,8,c(fills[i]));star(g,5,-2,4,gold,null);
        }else if(i==4){
            box(g,-8,-3,16,12,2,c(0xff8d75),edge,1);
            box(g,-9,-5,18,5,1,gold,edge,1);line(g,0,-4,0,8,white,2);
            shape(g,new Ellipse2D.Double(-6,-10,6,5),null,edge,1.5);
            shape(g,new Ellipse2D.Double(0,-10,6,5),null,edge,1.5);
        }else if(i==6){
            dot(g,0,0,9,c(0xd08040));dot(g,0,-1,7,c(0xffce7c));
            for(int j=0;j<5;j++){g.rotate(1.2566);dot(g,0,-5,1.25,c(0x7c4328));}
            dot(g,0,0,1.5,c(0x7c4328));
        }else if(i==5){
            line(g,0,9,0,-3,edge,1.6);
            shape(g,new Ellipse2D.Double(-10,-6,10,6),c(0x50bb99),edge,1.1);
            shape(g,new Ellipse2D.Double(0,-9,10,7),c(0x91db87),edge,1.1);
        }else if(i==1){
            for(int j=0;j<4;j++)dot(g,-8+j*5.5,Math.abs(j-1.5)*3-9,2.6,edge);
            box(g,-6,0,12,9,5,edge,null,0);
        }else if(i==3){
            dot(g,0,0,9,white);dot(g,0,0,6,edge);dot(g,0,0,3,white);star(g,7,-6,4,gold,edge);
        }else{
            heart(g,0,0,9,i==7?edge:pink);
            if(i==2)heart(g,8,-7,3.7,edge);
            if(i==0)heart(g,0,0,4,white);
        }
    }
    static BufferedImage card(int i)throws IOException{
        BufferedImage im=patch(192,84);Graphics2D g=begin(im);
        Color ink=c(inks[i]),fill=c(fills[i]);
        box(g,1,1,190,82,17,new GradientPaint(0,0,fill,184,72,white),white,1.4);
        Graphics2D background=g;
        BufferedImage badge=new BufferedImage(80*S,80*S,BufferedImage.TYPE_INT_ARGB);
        g=pen(badge);g.scale(S,S);
        dot(g,40,42,32,new Color(255,255,255,182));
        dot(g,40,42,28,fill);
        Graphics2D avatar=(Graphics2D)g.create();
        avatar.clip(new Ellipse2D.Double(11,13,58,58));
        character(avatar,40,i==5?48:46,.87,i==5||i==3?6:i==9?0:i==7||i==1||i==4||i==6?1:5);avatar.dispose();
        if(i==5){
            Path2D curl=new Path2D.Double();curl.moveTo(39,18);
            curl.curveTo(39,6,48,4,49,10);curl.quadTo(49,13,46,12);
            shape(g,curl,null,c(0x273866),2.9);shape(g,curl,null,c(0x8194e7),1.35);
            shape(g,new Arc2D.Double(32,7,10,10,131,62,Arc2D.OPEN),null,ink,1.35);
            shape(g,new Arc2D.Double(35,8,9,10,129,54,Arc2D.OPEN),null,ink,1.1);
            heart(g,55,11,3.6,c(0xf5819d));
        }
        dot(g,60,60,14,white);dot(g,60,60,12,fill);
        Graphics2D glyph=(Graphics2D)g.create();glyph.translate(60,60);glyph.scale(.84,.84);symbol(glyph,i);glyph.dispose();
        star(g,12,26,4,white,null);star(g,69,19,5,white,ink);
        dot(g,75,28,1.6,white);dot(g,17,68,2,white);
        g.dispose();g=background;
        g.drawImage(badge,0,0,80,80,null);
        ImageIO.write(badge,"png",new File(out,"badge_"+i+".png"));
        if(i==0||i==2||i==7)heart(g,174,15,5,c(0xfa98ad));
        else star(g,174,15,5,fill,ink);
        g.dispose();save(im,"gesture_"+i,90,8,81,10,11,10);
        BufferedImage tile=patch(64,62);g=begin(tile);
        box(g,1,1,62,60,15,fill,white,1.2);
        g.translate(32,20);symbol(g,i);g.dispose();save(tile,"choice_"+i,16,34,2,33,2,5);
        return im;
    }
    static BufferedImage bubble(int k)throws IOException{
        BufferedImage im=patch(150,76);Graphics2D g=begin(im);
        Color edge=k==4?c(0x91384e):k==2?c(0x87858e):k==5?c(0xbd7091):navy;
        if(k==1){
            box(g,13,11,108,45,1,white,navy,1.5);
            box(g,13,11,108,7,1,c(0x5064a5),navy,1.1);
            star(g,10,13,7,gold,c(0x25213d));star(g,19,7,4,gold,c(0x25213d));
            text(g,"?",124,20,14,navy,true);text(g,"?",2,62,14,navy,true);
        }else{
            if(k==2)for(int j=5;j>0;j--)box(g,8-j*.6,15-j*.2,115+j*1.2,41+j,12,new Color(46,45,58,11),null,0);
            box(g,8,12,115,42,k==2?12:18,white,edge,k==2?.85:1.4);
            if(k==3||k==4){
                Path2D tail=new Path2D.Double();tail.moveTo(92,53);tail.quadTo(98,61,105,58);tail.lineTo(107,53);
                shape(g,tail,white,edge,1.4);line(g,92,53,106,53,white,2.2);
            }
            if(k==5){heart(g,11,17,6,c(0xef759c));heart(g,19,9,3,c(0xffb5c6));}
        }
        if(k==0||k==2){
            g.clipRect(98,k==0?29:25,50,k==0?44:48);g.rotate(.13,130,58);character(g,130,k==0?67:64,.91,k);
        }else{
            if(k==3||k==4)g.clipRect(94,33,56,40);
            else if(k==5)g.clipRect(94,27,56,46);
            else g.clipRect(94,23,56,50);
            character(g,123,k==1?54:k==5?58:55,.84,k);
            if(k==5)heart(g,142,31,5,c(0xef759c));
        }
        g.dispose();
        int[] stretchY={28,21,24,31,31,26};
        save(im,"peer_"+k,53,stretchY[k],22,k==1?24:21,49,k==1?28:31);
        return im;
    }
    static void draw(Graphics2D g,BufferedImage im,int x,int y){
        int w=im.getWidth()-2,h=im.getHeight()-2;
        g.drawImage(im,x,y,x+w/S,y+h/S,1,1,1+w,1+h,null);
    }
    // Exercise the actual stretch markers on a wider, three-line example.
    static void sampleLong(Graphics2D g,BufferedImage art,int dx,int dy){
        int x=1,y=1,w=art.getWidth()-2,h=art.getHeight()-2;
        while(x<=w&&art.getRGB(x,0)!=Color.BLACK.getRGB())x++;
        while(y<=h&&art.getRGB(0,y)!=Color.BLACK.getRGB())y++;
        if(x>w||y>h)throw new IllegalStateException("No stretch area");
        int[] xs={1,x,x+S,1+w},ys={1,y,y+S,1+h};
        int[] xx={0,(x-1)/S,(x-1)/S+87,w/S+86},yy={0,(y-1)/S,(y-1)/S+55,h/S+54};
        for(int i=0;i<3;i++)for(int j=0;j<3;j++)
            g.drawImage(art,dx+xx[i],dy+yy[j],dx+xx[i+1],dy+yy[j+1],xs[i],ys[j],xs[i+1],ys[j+1],null);
        String[] rows={"今天的云很像一只","趴在海面上打瞌睡的","小鲸鱼。"};
        for(int i=0;i<rows.length;i++)text(g,rows[i],dx+22,dy+44+i*22,16,navy,false);
    }
    public static void main(String[] args)throws Exception{
        {
            girl=new BufferedImage(96,96,BufferedImage.TYPE_INT_ARGB);
            Graphics2D m=pen(girl);
            box(m,16,21,62,63,26,c(0x79cbb9),navy,2);
            box(m,25,30,44,32,16,c(0xffefe2),null,0);
            dot(m,36,27,9,c(0x79cbb9));dot(m,58,27,9,c(0x79cbb9));
            line(m,47,18,51,12,navy,2);dot(m,52,11,4,gold);
            dot(m,47,70,5,gold);m.dispose();
        }
        out=new File(args[0],"drawable-xxhdpi");out.mkdirs();
        BufferedImage sheet=new BufferedImage(1440,1532,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=pen(sheet);g.scale(2,2);g.setColor(c(0xf2f3fa));g.fillRect(0,0,720,766);
        text(g,"小屋聊天气泡",36,46,21,navy,true);
        BufferedImage check=new BufferedImage(1000,840,BufferedImage.TYPE_INT_RGB);
        Graphics2D samples=pen(check);samples.scale(2,2);samples.setColor(c(0xf2f3fa));samples.fillRect(0,0,500,420);
        for(int i=0;i<names.length;i++){
            int x=36+i%3*219,y=66+i/3*142;
            box(g,x,y,206,130,16,white,null,0);
            BufferedImage skin=bubble(i);
            draw(g,skin,x+26,y+9);
            sampleLong(samples,skin,6+250*(i%2),140*(i/2));
            text(g,"大家好！",x+51,y+(i==1?52:49),18,i==4?c(0x873446):i==5?c(0x89385c):i==1||i==2?c(0x272637):navy,false);
            text(g,names[i],x+17,y+111,14,navy,true);
        }
        samples.dispose();ImageIO.write(check,"png",new File(new File(args[1]).getParent(),"long-bubbles.png"));
        text(g,"聊天互动",36,383,20,navy,true);
        int n=0;
        for(int i=0;i<10;i++){
            BufferedImage panel=card(i);
            int x=41+(n%3)*219,y=398+(n/3)*89;n++;
            draw(g,panel,x,y);text(g,actions[i],x+81,y+34,17,c(inks[i]),true);
            box(g,x+81,y+43,83,26,13,white,null,0);text(g,"回一个  ›",x+94,y+61,13,c(inks[i]),true);
            if(i==5){
                BufferedImage detail=new BufferedImage(576,252,BufferedImage.TYPE_INT_RGB);
                Graphics2D p=pen(detail);p.scale(3,3);p.setColor(c(0xf2f3fa));p.fillRect(0,0,192,84);
                draw(p,panel,0,0);text(p,actions[i],81,34,17,c(inks[i]),true);
                box(p,81,43,83,26,13,white,null,0);text(p,"回一个  ›",94,61,13,c(inks[i]),true);
                p.dispose();ImageIO.write(detail,"png",new File(new File(args[1]).getParent(),"ahoge-preview.png"));
            }
        }
        g.dispose();ImageIO.write(sheet,"png",new File(args[1]));
    }
}
