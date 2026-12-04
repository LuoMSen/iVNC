package dev.ivnc.nativeclient;

import android.content.Context;
import android.content.SharedPreferences;

final class MediaBufferSettings {
    record Config(int videoMb,int videoDelayMs,int audioMs,boolean adaptive,boolean tripleBuffer,int decoderThreads,boolean gpu,HpPerformancePolicy.Mode mode) {
        Config(int videoMb,int videoDelayMs,int audioMs,boolean adaptive){this(videoMb,videoDelayMs,audioMs,adaptive,false,0,false,HpPerformancePolicy.Mode.CLARITY);}
        Config {decoderThreads=Math.max(0,Math.min(4,decoderThreads));videoMb=Math.max(4,Math.min(64,videoMb));videoDelayMs=Math.max(20,Math.min(500,videoDelayMs));audioMs=Math.max(200,Math.min(2000,audioMs));}
    }
    static HpOffer.DisplayRequest sessionDisplayRequest(HpOffer.DisplayRequest selected,Config config){
        int refresh=config.mode().remoteHz(selected.hz());
        return refresh==selected.hz()?selected:new HpOffer.DisplayRequest(selected.width(),selected.height(),refresh,selected.hiDpi());
    }
    static volatile int displayCapacityHz=120;
    static volatile Config current=new Config(16,100,500,true);
    static void load(Context c){SharedPreferences p=c.getSharedPreferences("maclink-media",0);current=new Config(p.getInt("videoMb",16),p.getInt("videoDelayMs",100),p.getInt("audioMs",500),p.getBoolean("adaptive",true),p.getBoolean("tripleBuffer",false),p.getInt("decoderThreads",0),p.getBoolean("gpu",false),HpPerformancePolicy.Mode.load(p.getString("performanceMode","CLARITY")));}
    static void save(Context c,Config v){current=v;c.getSharedPreferences("maclink-media",0).edit().putInt("videoMb",v.videoMb()).putInt("videoDelayMs",v.videoDelayMs()).putInt("audioMs",v.audioMs()).putBoolean("adaptive",v.adaptive()).putBoolean("tripleBuffer",v.tripleBuffer()).putInt("decoderThreads",v.decoderThreads()).putBoolean("gpu",v.gpu()).putString("performanceMode",v.mode().name()).apply();}
}
