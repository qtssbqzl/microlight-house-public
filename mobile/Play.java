package home.channel;

import java.util.*;
import org.json.JSONObject;

final class Play {
    static final String cells=alphabet();
    private static String alphabet(){
        StringBuilder s=new StringBuilder("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_");
        while(s.length()<225)s.append((char)(0x3400+s.length()));
        return s.toString();
    }
    static final String[] signs={"石头","剪刀","布"};
    static final String[][] tabs={
        {"抱抱","摸头","亲亲","戳戳","揪呆毛","求抱抱","早安","晚安","偷看"},
        {"草莓","奶茶","蛋糕","小鱼干","鲜花","玩偶","投喂","送礼物"},
        {"小纸条","惊喜卡","点歌","心情","签名"},
        {"五子棋","井字棋","猜拳","掷骰子","真心话","大冒险","默契挑战","你画我猜","故事接龙","谁更了解谁","重力四连","反井棋"}
    };
    static final String[][] symbols={
        {"♡","🖐","♥","👉","🌱","♡","☀️","🌙","👀"},
        {"🍓","🧋","🍰","🐟","💐","🧸","🍴","🎁"},
        {"✉","✨","♫","☁","✎"},
        {"●","⊞","✌","⚄","♡","⚡","◎","✎","✦","?","⬇","◇"}
    };
    static boolean compact(JSONObject event){
        if(!event.optString("text","").trim().isEmpty()||event.optJSONObject("attachment")!=null||
            event.optJSONObject("quoted")!=null||event.optBoolean("proactive"))return false;
        switch(event.optString("action")){
            case "戳戳":case "摸头":case "揪呆毛":case "偷看":case "早安":case "晚安":return true;
            default:return false;
        }
    }
    static String replyTo(String value){
        return Arrays.asList("求抱抱","送礼物","投喂").contains(value)?"抱抱":value;
    }
    static boolean invitation(String value){
        return value!=null&&value.startsWith("邀请")&&board(value.substring(2))||"邀请猜拳".equals(value)||"邀请掷骰子".equals(value);
    }
    static String name(String action){
        if(invitation(action))return action.substring(2);
        if(action!=null&&action.startsWith("小屋邀请·"))return action;
        if(action==null)return "";
        return action.split("[:·]",2)[0];
    }
    static int group(String action){
        for(int i=0;i<tabs.length;i++)if(Arrays.asList(tabs[i]).contains(name(action)))return i;
        return -1;
    }
    static String symbol(String value){
        int tab=group(value);
        return tab<0?"✦":symbols[tab][Arrays.asList(tabs[tab]).indexOf(name(value))];
    }
    static boolean board(String name){return "井字棋".equals(name)||"五子棋".equals(name)||"重力四连".equals(name)||"反井棋".equals(name);}
    static int size(String game){if(game.startsWith("五子棋:v"))return 15;game=name(game);return "井字棋".equals(game)?3:"重力四连".equals(game)?7:"反井棋".equals(game)?4:8;}
    static int landing(String moves,int w,int col){
        for(int cell=w*(w-1)+col;cell>=0;cell-=w)if(moves.indexOf(cells.charAt(cell))<0)return cell;
        return -1;
    }
    static boolean legal(String moves,int w,int i){return w==7?landing(moves,w,i%w)==i:moves.indexOf(cells.charAt(i))<0;}
    static int winner(String moves,int w){
        int[] grid=new int[w*w];int goal=w>=8?5:w==7?4:3;
        for(int i=0;i<moves.length();i++){
            int n=cells.indexOf(moves.charAt(i));
            if(n<0||n>=grid.length||grid[n]!=0||w==7&&n+7<49&&grid[n+7]==0)return -1;
            grid[n]=1+i%2;
        }
        for(int n=0;n<grid.length;n++)if(grid[n]!=0){
            for(int[] d:new int[][]{{0,1},{1,0},{1,1},{1,-1}}){
                int col=n%w,row=n/w;
                for(int k=1;k<goal;k++){
                    col+=d[0];row+=d[1];
                    if(col>=w||row<0||row>=w||grid[row*w+col]!=grid[n])break;
                    if(k==goal-1)return w==4?3-grid[n]:grid[n];
                }
            }
        }
        return moves.length()==grid.length?3:0;
    }
    static String summary(String action){
        String[] parts=action.split("[:·]",-1);
        if(board(parts[0])&&parts.length==3){
            String m=parts[2];int win=winner(m,size(action));
            return win<0?"棋盘不可用":win==3?"平局":win==1?"黑棋获胜":win==2?"白棋获胜":
                "第 "+m.length()+" 手  ·  "+(m.length()%2==0?"轮到你":"等待对方");
        }
        if(parts.length==3){
            int score;
            if("猜拳".equals(parts[0])){
                int a=Arrays.asList(signs).indexOf(parts[1]),b=Arrays.asList(signs).indexOf(parts[2]);
                score=a==b?0:(a+1)%3==b?1:-1;
            }else score=parts[1].compareTo(parts[2]);
            return parts[1]+"  vs  "+parts[2]+"   "+(score==0?"平局":score>0?"你赢了":"对方赢了");
        }
        return parts.length==2?parts[1]:"";
    }
    static String[] simulate(String action,long seq,List<JSONObject> events)throws Exception{
        Random r=new Random();
        if(action==null)return new String[]{null,null};
        if(invitation(action))return new String[]{action,null};
        String game=name(action);
        if(board(game)){
            String[] parts=action.split(":");
            String m=parts[2];int width=size(action);
            String prefix=game+":"+(m.length()==1?(width==15?"v":"")+seq:parts[1])+":";
            if(m.length()>1){
                String last="";
                for(JSONObject e:events)if(e.optString("action").startsWith(game+":"))last=e.optString("action");
                if(!last.equals(prefix+m.substring(0,m.length()-1)))throw new java.io.IOException("stale");
            }
            if(winner(m,width)!=0)return new String[]{prefix+m,null};
            int ai=-1;
            for(int i=0;i<width*width;i++)if(legal(m,width,i)&&winner(m+cells.charAt(i),width)==2){ai=i;break;}
            if(ai<0){
                List<Integer> free=new ArrayList<>(),safe=new ArrayList<>();
                for(int i=0;i<width*width;i++)if(legal(m,width,i)){
                    free.add(i);if(winner(m+cells.charAt(i),width)!=1)safe.add(i);
                }
                if(!safe.isEmpty())free=safe;
                ai=free.get(r.nextInt(free.size()));
            }
            return new String[]{prefix+m,prefix+m+cells.charAt(ai)};
        }
        if("掷骰子".equals(game)){
            String mine=game+"·"+(1+r.nextInt(6));
            return new String[]{mine,mine+"·"+(1+r.nextInt(6))};
        }
        if("猜拳".equals(game))return new String[]{action,action+"·"+signs[r.nextInt(3)]};
        return new String[]{action,action};
    }
}
