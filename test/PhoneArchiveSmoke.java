package home.channel;
import java.io.*;
import java.util.*;
public final class PhoneArchiveSmoke{
    static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        byte[] raw=new byte[260001];new Random(32).nextBytes(raw);
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        HouseBackup.lock(new ByteArrayInputStream(raw),out,"test only".toCharArray());
        byte[] data=out.toByteArray();out.reset();
        HouseBackup.unlock(new ByteArrayInputStream(data),out,"test only".toCharArray());
        check(Arrays.equals(raw,out.toByteArray()));
        for(int i=0;i<3;i++){
            byte[] bad=data.clone();
            if(i==0)bad[100]^=1;
            if(i==1)bad=Arrays.copyOf(bad,bad.length-32);
            try{HouseBackup.unlock(new ByteArrayInputStream(bad),new ByteArrayOutputStream(),(i==2?"incorrect":"test only").toCharArray());throw new AssertionError();}
            catch(IOException|java.security.GeneralSecurityException expected){}
        }
        check(!HouseBackup.allowed("../transport.json")&&!HouseBackup.allowed("archive/../x")&&!HouseBackup.include("move.current"));
        check(HouseBackup.allowed("look-31.png")&&HouseBackup.allowed("archive/50.json"));
        System.out.println("PASS phone backup round trip, invalid password, changed and truncated data, path and consent filters");
    }
}
