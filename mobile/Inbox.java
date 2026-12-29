package home.channel;

import org.json.JSONObject;
import org.json.JSONArray;

// Notification progress is deliberately independent of the rendered chat cursor.
final class Inbox {
    private long cursor;
    private int count;
    Inbox(long start){this(start,0);}
    Inbox(long start,int unread){cursor=start;count=unread;}
    int count(){return count;}
    long cursor(){return cursor;}
    void seen(long through){cursor=Math.max(cursor,through);count=0;}
    int accept(JSONObject page)throws Exception {
        JSONArray rows=page.getJSONArray("events");
        long next=cursor;
        int incoming=0;
        for(int i=0;i<rows.length();i++){
            JSONObject item=rows.getJSONObject(i);
            long seq=item.getLong("seq");
            if(seq<=cursor)continue;
            if(seq!=next+1)throw new java.io.IOException("gap");
            if("agent".equals(item.getString("kind")))incoming++;
            next=seq;
        }
        if(next!=Math.max(cursor,page.getLong("cursor")))throw new java.io.IOException("gap");
        cursor=next;
        count+=incoming;
        return incoming==0?0:count;
    }
}
