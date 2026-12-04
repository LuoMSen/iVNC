package dev.ivnc.nativeclient;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** PCM sink only. Callers must decode and validate negotiated audio before enqueueing. */
final class HpAudioOutput implements AutoCloseable {
    private static final java.util.concurrent.locks.ReentrantLock TRACK_OWNER=new java.util.concurrent.locks.ReentrantLock();
    static final class Counters {
        final java.util.concurrent.atomic.AtomicLong underruns=new java.util.concurrent.atomic.AtomicLong();
        final java.util.concurrent.atomic.AtomicLong stalls=new java.util.concurrent.atomic.AtomicLong();
        final java.util.concurrent.atomic.AtomicLong restarts=new java.util.concurrent.atomic.AtomicLong();
        String metrics(){return " hp_audio_underruns="+underruns.get()+" hp_audio_sink_stalls="+stalls.get()+
            " hp_audio_sink_restarts="+restarts.get();}
    }
    private final MediaBufferSettings.Config buffers;
    private final Counters counters;
    private final ArrayBlockingQueue<byte[]> queue=new ArrayBlockingQueue<>(8);
    private final Object queueLock=new Object();
    private final Thread worker;
    private volatile boolean running=true;
    private static volatile float volume=1f;
    private static volatile boolean muted=false;
    static void settings(int percent,boolean mute){volume=Math.max(0,Math.min(100,percent))/100f;muted=mute;}
    private final int rate,channels;
    private final java.util.concurrent.atomic.AtomicLong drops=new java.util.concurrent.atomic.AtomicLong();
    HpAudioOutput(int rate,int channels,MediaBufferSettings.Config buffers,Counters counters){
        if(rate<8000||rate>96000||(channels!=1&&channels!=2))throw new IllegalArgumentException("PCM format");
        this.rate=rate;this.channels=channels;this.buffers=buffers;this.counters=counters;
        worker=new Thread(this::play,"maclink-audio");worker.start();
    }
    void volume(float value){volume=Math.max(0f,Math.min(1f,value));}
    long drops(){return drops.get();}
    private volatile long writtenBytes;
    private volatile int underruns;
    private volatile long starvationPolls;
    private volatile int bufferMs;
    private volatile int queuedMs,devicePendingMs;
    private volatile long playedFrames;
    boolean alive(){return running;}
    String metrics(){return " hp_audio_written_bytes="+writtenBytes+" hp_audio_pcm_drops="+drops.get()+" hp_audio_starvation_polls="+starvationPolls+" hp_audio_buffer_ms="+bufferMs+" hp_audio_pcm_queue_ms="+queuedMs+" hp_audio_played_frames="+playedFrames+" hp_audio_device_pending_ms="+devicePendingMs+" hp_audio_output_alive="+(running?1:0);}
    boolean offer(byte[] pcm){
        if(!running||pcm==null||pcm.length==0||pcm.length%(channels*2)!=0||pcm.length>rate*channels*2/10)return false;
        synchronized(queueLock){if(!running)return false;byte[] copy=pcm.clone();if(!queue.offer(copy)){if(queue.poll()!=null)drops.incrementAndGet();return queue.offer(copy);}return true;}
    }
    private void play(){
        AudioTrack track=null;
        boolean ownsTrack=false;
        try{
            TRACK_OWNER.lockInterruptibly();
            ownsTrack=true;
            if(!running)return;
            try{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);}catch(SecurityException ignored){}
            int mask=channels==1?AudioFormat.CHANNEL_OUT_MONO:AudioFormat.CHANNEL_OUT_STEREO;
            int min=AudioTrack.getMinBufferSize(rate,mask,AudioFormat.ENCODING_PCM_16BIT);
            if(min<=0)return;
            track=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(Math.max(min,rate*channels*2*buffers.audioMs()/1000)).setTransferMode(AudioTrack.MODE_STREAM).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build();
            if(track.getState()!=AudioTrack.STATE_INITIALIZED)return;
            int frameBytes=channels*2;
            int targetFrames=Math.min(track.getBufferCapacityInFrames(),rate*MediaBufferPolicy.audioTargetMs(buffers.audioMs())/1000);
            int actual=track.setBufferSizeInFrames(targetFrames);
            bufferMs=(actual>0?actual:track.getBufferSizeInFrames())*1000/rate;
            if(android.os.Build.VERSION.SDK_INT>=31)track.setStartThresholdInFrames(Math.max(1,Math.min(track.getBufferSizeInFrames(),rate*MediaBufferPolicy.audioStartMs(buffers.audioMs())/1000)));
            track.play();
            int previousUnderruns=track.getUnderrunCount();long lastGrow=0,lastUnderrun=android.os.SystemClock.elapsedRealtime(),lastShrink=lastUnderrun;
            long previousHead=0,headWrap=0;boolean growPending=false;
            long lastHeadAdvance=android.os.SystemClock.elapsedRealtime();
            while(running){
                long head=track.getPlaybackHeadPosition()&0xffffffffL;if(head<previousHead&&previousHead-head>0x80000000L)headWrap+=0x100000000L;if(head!=previousHead)lastHeadAdvance=android.os.SystemClock.elapsedRealtime();previousHead=head;playedFrames=headWrap+head;devicePendingMs=(int)Math.min(Integer.MAX_VALUE,Math.max(0,writtenBytes/frameBytes-playedFrames)*1000/rate);
                track.setVolume(muted?0f:volume);underruns=track.getUnderrunCount();
                long now=android.os.SystemClock.elapsedRealtime();
                // A queued device buffer with a frozen playback head indicates a stalled sink.
                if(underruns>previousUnderruns)counters.underruns.addAndGet(underruns-previousUnderruns);
                if(devicePendingMs>=40&&now-lastHeadAdvance>=3000){counters.stalls.incrementAndGet();return;}
                if(underruns>previousUnderruns)growPending=true;
                if(buffers.adaptive()&&growPending&&now-lastGrow>=1000){int grown=track.setBufferSizeInFrames(Math.min(track.getBufferCapacityInFrames(),track.getBufferSizeInFrames()+rate*20/1000));if(grown>0)bufferMs=grown*1000/rate;lastGrow=now;growPending=false;}
                if(underruns>previousUnderruns)lastUnderrun=now;
                if(buffers.adaptive()&&now-lastUnderrun>=30000&&now-lastShrink>=10000&&track.getBufferSizeInFrames()>targetFrames){int reduced=track.setBufferSizeInFrames(Math.max(targetFrames,track.getBufferSizeInFrames()-rate*20/1000));if(reduced>0)bufferMs=reduced*1000/rate;lastShrink=now;}
                previousUnderruns=underruns;long queued=0;for(byte[] block:queue)queued+=block.length;queuedMs=(int)(queued*1000/(rate*frameBytes));
                byte[] pcm=queue.poll(50,TimeUnit.MILLISECONDS);if(pcm==null){if(writtenBytes>0&&devicePendingMs<=10)starvationPolls++;continue;}
                int at=0;long lastProgress=android.os.SystemClock.elapsedRealtime();
                while(running&&at<pcm.length){
                    int n=track.write(pcm,at,pcm.length-at,AudioTrack.WRITE_NON_BLOCKING);
                    if(n<0)return;if(n==0){if(android.os.SystemClock.elapsedRealtime()-lastProgress>2000)return;Thread.sleep(2);}else {at+=n;writtenBytes+=n;lastProgress=android.os.SystemClock.elapsedRealtime();}
                }
            }
        }catch(InterruptedException ignored){}catch(RuntimeException ignored){}
        finally{
            synchronized(queueLock){running=false;queue.clear();}
            try{
                if(track!=null){
                    try{track.stop();}catch(RuntimeException ignored){}
                    try{track.release();}catch(RuntimeException ignored){}
                }
            }finally{if(ownsTrack)TRACK_OWNER.unlock();}
        }
    }
    @Override public void close(){synchronized(queueLock){running=false;queue.clear();}worker.interrupt();}
}
