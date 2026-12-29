package home.channel;

import java.util.*;
import org.json.*;
import static home.channel.RoomPlan.*;

/** One foreground viewer. No display names, chat, textures or camera data are sent. */
final class RoomFeed {
    private final LinkedHashMap<String,String> seen=new LinkedHashMap<>();
    private final LinkedHashMap<String,String> pending=new LinkedHashMap<>();
    private static boolean uuid(String value){return value.matches("[0-9a-f-]{36}");}
    RoomFeed(Set<String> legacy,String state){
        for(String id:legacy)if(uuid(id))seen.put(id,"seen");
        for(String row:state.split(";")){
            String[] fields=row.split(":");
            if(fields.length!=2||!uuid(fields[0]))continue;
            String result=fields[1];
            if("playing".equals(result)||"offered".equals(result))result="interrupted";
            seen.put(fields[0],result);
            if(!result.equals("seen"))pending.put(fields[0],result);
        }
        trim();
    }
    private void trim(){
        while(seen.size()>24){
            String id=seen.keySet().iterator().next();seen.remove(id);pending.remove(id);
        }
        while(pending.size()>12)pending.remove(pending.keySet().iterator().next());
    }
    String save(){
        StringBuilder b=new StringBuilder();
        for(Map.Entry<String,String> e:seen.entrySet())b.append(e.getKey()).append(':').append(e.getValue()).append(';');
        return b.toString();
    }
    JSONObject select(JSONArray list,long lag){
        if(list==null||list.length()>12)return null;
        for(int i=0;i<list.length();i++){
            JSONObject item=list.optJSONObject(i);
            if(item==null||item.optLong("remaining")<=lag)continue;
            String id=item.optString("id");
            if(!uuid(id)||seen.containsKey(id))continue;
            record(id,"playing");
            return item;
        }
        return null;
    }
    void record(String id,String result){
        String old=seen.get(id);
        if(old!=null&&!"playing".equals(old)&&!"offered".equals(old))return;
        seen.put(id,result);pending.put(id,result);trim();
    }
    JSONObject request(JSONObject scene)throws JSONException{
        JSONArray reports=new JSONArray();
        for(Map.Entry<String,String> entry:pending.entrySet())
            reports.put(new JSONObject().put("id",entry.getKey()).put("result",entry.getValue()));
        return new JSONObject().put("life",1).put("scene",scene).put("receipts",reports);
    }
    void accepted(JSONObject request){
        JSONArray receipts=request.optJSONArray("receipts");
        if(receipts==null)return;
        for(int i=0;i<receipts.length();i++){
            JSONObject item=receipts.optJSONObject(i);
            if(item!=null)pending.remove(item.optString("id"),item.optString("result"));
        }
    }
    static JSONObject space(JSONObject snapshot,int zone,int revision,int[] masks)throws JSONException{
        if(!"open".equals(snapshot.optString("mode")))return snapshot;
        JSONArray state=new JSONArray().put(zone).put(revision);
        for(int mask:masks){
            JSONArray group=new JSONArray();
            for(int id=0;id<CUSTOM;id++)if((mask&(1<<id))!=0)group.put(id);
            state.put(group);
        }
        if(snapshot.optBoolean("resting")&&!"self".equals(snapshot.optString("actor")))snapshot.put("pose","resting");
        return snapshot.put("space",state);
    }
    static JSONObject scene(RoomPlan plan,RoomMotion motion,boolean night,boolean editing,boolean share,RoomDay d,long now)throws JSONException{
        JSONObject snapshot=scene(plan,motion,night,editing,share);
        if(!"open".equals(snapshot.optString("mode")))return snapshot;
        int cat=plan.get(CAT)==null?0:!d.cat.away()?1:d.cat.walk>=0?2:3;
        JSONArray state=new JSONArray().put(d.mode).put(d.weather==3?0:d.weather).put(d.current.isEmpty()?0:d.planned?2:1)
            .put(RoomDay.index(d.current)+1).put(cat).put(d.flowers).put(d.fed>0&&now-d.fed<60000?1:0)
            .put(d.watered>0&&now-d.watered<21600000?1:0).put(d.recordUntil>now?1:0).put(Math.min(60,d.remaining(now)));
        return snapshot.put("day",state).put("climate",new JSONArray().put(d.season).put(d.weather));
    }
    static JSONObject scene(RoomPlan plan,RoomMotion motion,boolean night,boolean editing,boolean share)throws JSONException{
        JSONObject scene=new JSONObject().put("mode",!share?"hidden":editing?"editing":"open");
        if(!share||editing)return scene;
        Place[] items=plan.snapshot();
        items[FIGURE]=motion.current(items[FIGURE]);items[SELF]=motion.partner(items[SELF]);
        JSONArray objects=new JSONArray(),furniture=new JSONArray(),props=new JSONArray();
        for(int i=0;i<COUNT;i++){
            Place p=items[i];
            if(p==null)continue;
            JSONArray row=new JSONArray();
            if(i>=BASE_COUNT)row.put(i>=CUSTOM?i-CUSTOM:i-BASE_COUNT);
            row.put(Math.round(p.x*100)).put(Math.round(p.z*100)).put(Math.floorMod(Math.round(p.angle(i)),360));
            (i<BASE_COUNT?objects:i>=CUSTOM?props:furniture).put(row);
        }
        if(props.length()>0)scene.put("props",props);
        if(furniture.length()>0)scene.put("furniture",furniture);
        String activity="vinyl".equals(motion.action)?"idle":motion.action;
        boolean legacy=Arrays.asList("idle","approach","wave","sit","stand","home","face","greet","together","hug").contains(activity);
        boolean both=RoomMotion.index(RoomMotion.DUOS,activity)>=0||"greet".equals(activity)||"face".equals(activity)||"together".equals(activity);
        boolean resting=motion.clip==RoomMotion.REST&&motion.amount>.98f;
        return scene.put("night",night).put("pose","resting".equals(motion.posture())?"standing":motion.posture())
          .put("action",legacy?activity:"idle").put("activity",activity).put("resting",resting)
          .put("actor",both?"both":motion.soloMine&&motion.active()?"self":"peer")
          .put("otherPose",resting&&(both||motion.soloMine)?"resting":motion.myStride>=0?"walking":motion.mySeat>0?"seated":"standing")
          .put("size",new JSONArray().put(plan.size().across).put(plan.size().along)).put("items",objects);
    }
}
