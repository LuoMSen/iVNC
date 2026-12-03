/* Reuses the working client's Android Keystore profile format in a separate native-app namespace. */
package dev.ivnc.nativeclient;

import android.content.Context;
import android.os.Handler;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Serializes storage writes and Forget so an in-flight save cannot resurrect deleted credentials. */
final class SavedConnection implements AutoCloseable {
    private final ProfileStore store;
    private final DeviceStore devices;
    private final android.content.SharedPreferences preferences;
    private final ExecutorService storage=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(android.os.Looper.getMainLooper());
    private int revision;
    private ConnectionProfile cached;
    private String error;
    SavedConnection(Context context,boolean synthetic){
        String suffix=synthetic?"-test":"";
        store=new ProfileStore(context,"native-profile"+suffix,"ivnc.native.profile.v1"+suffix);
        preferences=context.getSharedPreferences("native-session"+suffix,0);
        devices=new DeviceStore(context,synthetic);
        try{JSONObject loaded=new JSONObject(store.load());if(loaded.has("error"))error=loaded.getString("error");
            else if(!loaded.isNull("profile"))cached=ConnectionProfile.parse(loaded.getJSONObject("profile"));}
        catch(Exception failure){error="Saved connection could not be loaded";}
    }
    ConnectionProfile profile(){return cached;}
    void listDevices(Consumer<java.util.List<DeviceStore.Device>> result){
        final ConnectionProfile legacy=cached;
        storage.execute(()->{try{if(!devices.migrate(legacy))throw new IllegalStateException();java.util.List<DeviceStore.Device> list=devices.load();main.post(()->result.accept(list));}catch(Exception failure){main.post(()->result.accept(null));}});
    }
    void removeDevice(DeviceStore.Device device,Consumer<Boolean> result){
        boolean selected=cached!=null&&cached.matches(device.profile.host,device.profile.port,device.profile.username);
        if(selected){revision++;cached=null;autoResume(false);}
        storage.execute(()->{boolean ok=false;try{ok=(!selected||store.forget())&&devices.remove(device.id);}catch(Exception ignored){}final boolean success=ok;main.post(()->result.accept(success));});
    }
    String error(){return error;}
    boolean autoResume(){return preferences.getBoolean("resume",true);}
    void autoResume(boolean wanted){preferences.edit().putBoolean("resume",wanted).apply();}
    void save(ConnectionProfile profile,Consumer<Boolean> result){
        if(!profile.remember)return;
        final int token=++revision;cached=profile;error=null;
        storage.execute(()->{boolean success=false;try{success=devices.save(profile)!=null&&store.save(profile.encryptedInput());}catch(Exception ignored){}
            final boolean saved=success;main.post(()->{if(token==revision){if(!saved)cached=null;result.accept(saved);}});});
    }
    void forget(Consumer<Boolean> result){
        final ConnectionProfile previous=cached;revision++;cached=null;error=null;autoResume(false);
        storage.execute(()->{boolean ok=store.forget();try{if(previous!=null)for(DeviceStore.Device d:devices.load())if(d.profile.matches(previous.host,previous.port,previous.username))ok=devices.remove(d.id)&&ok;}catch(Exception failure){ok=false;}final boolean forgotten=ok;main.post(()->result.accept(forgotten));});
    }
    void disableResume(){autoResume(false);}
    @Override public void close(){storage.shutdown();}
}
