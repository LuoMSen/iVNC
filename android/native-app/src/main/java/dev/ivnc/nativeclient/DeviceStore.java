package dev.ivnc.nativeclient;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

/** Each device has its own authenticated ciphertext and Android Keystore alias.
 * The index contains opaque IDs only. All methods are serialized by the caller's storage worker.
 */
final class DeviceStore {
    private final Context context;
    private final SharedPreferences index;
    private final String suffix;
    DeviceStore(Context context,boolean synthetic){
        this.context=context.getApplicationContext();suffix=synthetic?"-test":"";
        index=context.getSharedPreferences("maclink-device-index"+suffix,Context.MODE_PRIVATE);
    }
    static final class Device {
        final String id;final ConnectionProfile profile;
        Device(String id,ConnectionProfile profile){this.id=id;this.profile=profile;}
    }
    private ProfileStore store(String id){return new ProfileStore(context,"maclink-device-"+id+suffix,"maclink.device."+id+suffix);}
    private List<String> ids()throws Exception{
        JSONArray a=new JSONArray(index.getString("ids","[]"));List<String> ids=new ArrayList<>();
        for(int i=0;i<a.length();i++){String id=a.getString(i);if(!UUID.fromString(id).toString().equals(id)||ids.contains(id))throw new IllegalStateException("Invalid device index");ids.add(id);}return ids;
    }
    private boolean write(List<String> ids){return index.edit().putString("ids",new JSONArray(ids).toString()).commit();}
    synchronized List<Device> load()throws Exception{
        List<Device> result=new ArrayList<>();
        for(String id:ids()){JSONObject record=new JSONObject(store(id).load());if(record.has("error"))throw new IllegalStateException("Device could not be unlocked");if(record.isNull("profile"))continue;result.add(new Device(id,ConnectionProfile.parse(record.getJSONObject("profile"))));}
        return result;
    }
    synchronized String save(ConnectionProfile profile)throws Exception{
        if(!profile.remember)return null;
        List<String> ids=ids();String id=null;
        for(Device device:load())if(device.profile.matches(profile.host,profile.port,profile.username)){id=device.id;break;}
        boolean fresh=id==null;if(fresh)id=UUID.randomUUID().toString();
        if(!store(id).save(profile.encryptedInput()))return null;
        if(fresh){ids.add(id);if(!write(ids)){store(id).forget();return null;}}
        return id;
    }
    synchronized boolean remove(String id)throws Exception{
        List<String> ids=ids();if(!ids.contains(id))return true;
        // Keep the index entry until credential removal succeeds, so a failed deletion is visible.
        if(!store(id).forget())return false;
        ids.remove(id);return write(ids); // A missing credential is skipped on subsequent reads.
    }
    synchronized boolean migrate(ConnectionProfile legacy)throws Exception{
        if(legacy==null)return true;
        for(Device device:load())if(device.profile.matches(legacy.host,legacy.port,legacy.username))return true;
        return save(legacy)!=null;
    }
}
