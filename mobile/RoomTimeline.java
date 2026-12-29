package home.channel;

import java.util.*;
import org.json.*;

/** A bounded view of the main feed. No independent cursor, persistence or transport. */
final class RoomTimeline {
    static final int LIMIT=24;
    private final NavigableMap<Long,JSONObject> rows=new TreeMap<>();
    void clear(){rows.clear();}
    long last(){return rows.isEmpty()?0:rows.lastKey();}
    void accept(JSONArray batch){
        for(int i=0;i<batch.length();i++){
            JSONObject e=batch.optJSONObject(i);
            if(e==null||e.optLong("seq")<=0)continue;
            rows.put(e.optLong("seq"),e);
        }
        while(rows.size()>LIMIT)rows.pollFirstEntry();
    }
    Collection<JSONObject> events(){return Collections.unmodifiableCollection(rows.values());}
    static String caption(JSONObject e){
        String action=e.optString("action","");
        String name=Play.name(action);
        if("惊喜卡".equals(name))return "✉  惊喜卡";
        String text=e.optString("text","").trim();
        if(!name.isEmpty()){
            String prefix=Play.invitation(action)?"游戏邀请 · ":Play.symbol(action)+"  ";
            if(Play.board(name)&&!Play.invitation(action))prefix+=Play.summary(action)+" · ";
            text=prefix+name+(text.isEmpty()||text.equals(name)?"":"\n"+text);
        }
        if(text.isEmpty()&&!e.has("attachment"))return "消息";
        return text;
    }
    static int laneWidth(int width){return Math.max(0,Math.min(width-20,Math.min(272,Math.max(218,Math.round(width*.58f)))));}
    static int barWidth(int width,boolean typing){return Math.max(0,Math.min(width-24,typing?455:335));}
    static int laneHeight(int height,boolean composing){
        return Math.min(composing?310:210,Math.round(height*(composing?.66f:.40f)));
    }
}
