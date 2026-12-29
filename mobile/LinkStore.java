package home.channel;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

// Paired HTTPS devices. Background polling is a separate opt-in. No session material in notifications, intents or backups.
final class LinkStore {
    private static final String ALIAS="microlight-inbox-v1";
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("background-link",Context.MODE_PRIVATE);}
    static boolean saved(Context c){return prefs(c).contains("sealed");}
    static boolean enabled(Context c){return saved(c)&&prefs(c).getBoolean("background",true);}
    static void pause(Context c){prefs(c).edit().putBoolean("background",false).commit();}
    static void remember(Context c,HomeChannel channel)throws Exception{
        save(c,channel,0,0,false);
    }
    static void refreshAddress(Context c,HomeChannel channel)throws Exception{
        if(channel.managed()&&saved(c)&&!channel.pairing().equals(channel.persisted)){
            Inbox progress=progress(c);
            save(c,channel,progress.cursor(),progress.count(),enabled(c));
        }
    }
    static void clear(Context c){prefs(c).edit().clear().commit();}
    private static SecretKey key(boolean create)throws Exception{
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if(store.containsAlias(ALIAS))return (SecretKey)store.getKey(ALIAS,null);
        if(!create)throw new java.security.KeyStoreException();
        KeyGenerator g=KeyGenerator.getInstance("AES","AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return g.generateKey();
    }
    static void save(Context c,HomeChannel channel,long cursor,int count)throws Exception{
        save(c,channel,cursor,count,true);
    }
    private static void save(Context c,HomeChannel channel,long cursor,int count,boolean background)throws Exception{
        if(channel.invitation())throw new IllegalStateException();
        if(channel.pairing()==null){clear(c);return;}
        String code=channel.pairing();
        JSONObject item=new JSONObject().put("code",code).put("instance",channel.instance())
            .put("at",channel.selected()).put("auto",channel.automatic());
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,key(true));
        byte[] data=cipher.doFinal(item.toString().getBytes("UTF-8"));
        if(!prefs(c).edit().putString("sealed",Base64.encodeToString(data,Base64.NO_WRAP))
            .putString("iv",Base64.encodeToString(cipher.getIV(),Base64.NO_WRAP))
            .putLong("after",cursor).putInt("count",count).putBoolean("background",background).commit())throw new java.io.IOException();
        channel.persisted=code;
    }
    static void checkpoint(Context c,Inbox inbox){
        if(enabled(c))prefs(c).edit().putLong("after",inbox.cursor()).putInt("count",inbox.count()).apply();
    }
    static HomeChannel load(Context c)throws Exception{
        SharedPreferences p=prefs(c);
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,Base64.decode(p.getString("iv",""),Base64.NO_WRAP)));
        JSONObject o=new JSONObject(new String(cipher.doFinal(Base64.decode(p.getString("sealed",""),Base64.NO_WRAP)),"UTF-8"));
        HomeChannel channel=HomeChannel.select(HomeChannel.pair(o.getString("code")),o.getInt("at"),o.getBoolean("auto"),o.getString("instance"));
        channel.persisted=o.getString("code");return channel;
    }
    static Inbox progress(Context c){
        SharedPreferences p=prefs(c);
        return new Inbox(p.getLong("after",0),p.getInt("count",0));
    }
}
