/* Owns native socket lifetime across foreground/surface transitions, independent of viewer widgets. */
package dev.ivnc.nativeclient;

import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongConsumer;

/** Stops background streams and creates a fresh session on return, discarding stale callbacks. */
final class NativeConnection implements AutoCloseable {
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final Object lifetime=new Object();
    private final NativeRfb.Events events;
    private volatile long epoch;
    private volatile boolean foreground;
    private Surface surface;
    private long handle;
    private boolean started,wanted,closed;
    private int retries;
    private long streamingSince;
    enum State { IDLE, CONNECTING, STREAMING, RETRY_WAIT, PAUSED, FAILED }
    private State state=State.IDLE;
    State state(){return state;}
    private static final long CONNECT_TIMEOUT_MS=30000;
    private Runnable timeout;
    private void cancelTimeout(){if(timeout!=null){main.removeCallbacks(timeout);timeout=null;}}
    private void armTimeout(long token){cancelTimeout();timeout=()->{if(token!=epoch||state!=State.CONNECTING)return;suspend();events.event("error","Connection timed out before first frame");retryLater();};main.postDelayed(timeout,CONNECT_TIMEOUT_MS);}
    private static final long[] RETRY_MS={1000,2000,4000,8000,16000};
    private final Runnable retry=()->start();
    private void cancelRetry(){main.removeCallbacks(retry);}
    private void retryLater(){
        cancelRetry();cancelTimeout();if(closed||!wanted||!foreground||surface==null||!surface.isValid()){state=wanted?State.PAUSED:(state==State.FAILED?State.FAILED:State.IDLE);return;}
        if(retries>=RETRY_MS.length){wanted=false;state=State.FAILED;events.event("error","Automatic reconnect limit reached; connect manually.");return;}
        state=State.RETRY_WAIT;long delay=RETRY_MS[retries++];events.event("status","Reconnecting in "+(delay/1000)+"s ("+retries+"/"+RETRY_MS.length+")");main.postDelayed(retry,delay);
    }
    private ConnectionProfile profile;
    NativeConnection(NativeRfb.Events events){this.events=events;}
    static boolean permanentFailure(String value){
        return value.contains("authentication")||value.contains("denied")||value.contains("does not permit")||value.contains("does not offer enhanced")||(value.contains("High Performance")&&value.contains("select Standard"));
    }
    ConnectionProfile profile(){return profile;}
    void rememberCurrent(ConnectionProfile saved){if(profile!=null&&profile.matches(saved.host,saved.port,saved.username))profile=saved;}
    void connect(ConnectionProfile profile){if(closed)return;suspend();this.profile=profile;wanted=true;retries=0;start();}
    void foreground(boolean visible){if(closed||foreground==visible)return;foreground=visible;if(visible){retries=0;start();}else {suspend();state=wanted?State.PAUSED:State.IDLE;}}
    void surface(Surface surface){if(closed){if(surface!=null)surface.release();return;}if(this.surface!=surface){suspend();Surface old=this.surface;this.surface=surface;if(old!=null)worker.execute(old::release);if(surface==null)state=wanted?State.PAUSED:State.IDLE;}start();}
    void disconnect(){wanted=false;profile=null;suspend();state=State.IDLE;}
    void input(LongConsumer action){synchronized(lifetime){if(handle!=0)action.accept(handle);}}
    boolean keys(int[] keys){synchronized(lifetime){return handle!=0&&NativeRfb.keys(handle,keys);}}
    boolean clipboard(int action,byte[] bytes){synchronized(lifetime){return handle!=0&&NativeRfb.clipboard(handle,action,bytes);}}
    private void suspend(){cancelRetry();cancelTimeout();epoch++;started=false;synchronized(lifetime){if(handle!=0)NativeRfb.stop(handle);}}
    private void start(){
        if(closed||!wanted||started||!foreground||surface==null||!surface.isValid()||profile==null)return;
        cancelRetry();started=true;state=State.CONNECTING;final long token=++epoch;armTimeout(token);events.event("status","Connecting to Mac");final Surface target=surface;final ConnectionProfile selected=profile;
        worker.execute(()->{
            long session=0;
            try{synchronized(lifetime){
                if(token!=epoch||!foreground)return;
                session=NativeRfb.create(new NativeRfb.Events(){
                    public void event(String kind,String value){main.post(()->{
                        if(token!=epoch||!foreground)return;
                        if(kind.equals("error")&&permanentFailure(value)){wanted=false;state=State.FAILED;cancelTimeout();}
                        if(kind.equals("error"))events.event("status","Connection failure: "+value);
                        if(kind.equals("frames")&&wanted){long now=android.os.SystemClock.elapsedRealtime();if(state!=State.STREAMING)streamingSince=now;if(now-streamingSince>=30000)retries=0;state=State.STREAMING;cancelTimeout();}
                        if(kind.equals("status")&&value.equals("Native connection ended")){events.event(kind,value);return;}
                        events.event(kind,value);
                    });}
                    public void clipboard(byte[] bytes){main.post(()->{if(token==epoch&&foreground)events.clipboard(bytes);});}
                });
                if(session==0)throw new IllegalStateException("Native session allocation failed");handle=session;NativeRfb.pipeline(session,selected.pipeline);NativeRfb.enhanced(session,selected.enhanced);NativeRfb.highPerformance(session,selected.highPerformance);
            }
            NativeRfb.run(session,selected.host,selected.port,selected.username,selected.password,target);}
            catch(RuntimeException|LinkageError failure){main.post(()->{if(token==epoch&&foreground)events.event("error","Native session initialization or execution failed");});}
            finally{try{synchronized(lifetime){if(handle==session)handle=0;if(session!=0)NativeRfb.destroy(session);}}finally{
                main.post(()->{if(token==epoch&&foreground&&started){started=false;retryLater();}});}
            }
        });
    }
    @Override public void close(){if(closed)return;disconnect();surface(null);closed=true;worker.shutdown();}
}
