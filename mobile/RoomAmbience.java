package home.channel;

import android.media.*;
import java.util.Random;

/** Filtered, non-musical room noise. No recordings or audio files. */
final class RoomAmbience {
    private volatile int generation;
    private int sound;
    volatile boolean walking,steps;
    private volatile float level;
    void set(int mode,int volume){
        level=volume==0?.12f:volume==1?.29f:.55f;
        if(mode==sound)return;
        sound=mode;int token=++generation;
        if(mode!=0)new Thread(()->stream(mode,token),"room-weather").start();
    }
    private void stream(int mode,int token){
        AudioTrack track=null;
        try{
            int rate=24000;
            track=new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setSampleRate(rate).build())
                .setBufferSizeInBytes(Math.max(8192,AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT))).build();
            Random rand=new Random();short[] buffer=new short[960];
            float wind=0,low=0,high=0,gain=0,crackle=0,breeze=0;
            if(generation!=token)return;
            track.play();
            int delay=0;float foot=0;
            while(generation==token){
                breeze=.976f*breeze+.024f*(rand.nextFloat()-.5f);
                for(int i=0;i<buffer.length;i++){
                    float n=rand.nextFloat()*2-1;
                    low+=.042f*(n-low);wind+=.052f*(low-wind);high+=.52f*(n-high);
                    gain+=.002f*(level-gain);
                    if(rand.nextFloat()<(mode==2?.002f:.00013f))crackle=rand.nextFloat()*.65f;
                    crackle*=mode==2?.989f:.996f;
                    float sample=mode==2?high*.37f+low*.5f+n*crackle:mode==3?wind*(2.1f+4*breeze):low*.86f+crackle*high;
                    if(walking&&steps&&--delay<=0){delay=9700+rand.nextInt(1200);foot=.85f;}
                    sample+=foot*low*3;foot*=.9991f;
                    buffer[i]=(short)(Math.min(1,Math.max(-1,sample*gain))*32767);
                }
                if(track.write(buffer,0,buffer.length)<0)break;
            }
        }catch(RuntimeException unavailable){/* Room visuals still work when audio output is unavailable. */}
        finally{if(track!=null)track.release();}
    }
}
