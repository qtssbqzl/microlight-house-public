package home.channel;
import org.json.JSONObject;

interface ChatSource {
    boolean ready() throws Exception;
    JSONObject before(long exclusive) throws Exception;
    JSONObject latest() throws Exception;
    JSONObject poll(long cursor) throws Exception;
    JSONObject submit(String id,String text,String action,Long replyTo,String mediaId) throws Exception;
    JSONObject upload(byte[] data,String mime,boolean sticker) throws Exception;
    byte[] download(String id) throws Exception;
    JSONObject stickers() throws Exception;
    default void updateSticker(String id,String label,boolean remove) throws Exception{updateSticker(id,label,remove,null);}
    void updateSticker(String id,String label,boolean remove,org.json.JSONArray tags) throws Exception;
    JSONObject favorites(JSONObject request) throws Exception;
}
