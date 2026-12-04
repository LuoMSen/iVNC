package dev.ivnc.nativeclient;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** PCM sink only. Callers must decode and validate negotiated audio before enqueueing. */
final class HpAudioOutput implements AutoCloseable {
    private final ArrayBlockingQueue<byte[]> queue=new ArrayBlockingQueue<>(8);
    private final Thread worker;
    private volatile boolean running=true;
    private static volatile float volume=1f;
    private static volatile boolean muted=false;
    static void settings(int percent,boolean mute){volume=Math.max(0,Math.min(100,percent))/100f;muted=mute;}
    private final int rate,channels;
    private final java.util.concurrent.atomic.AtomicLong drops=new java.util.concurrent.atomic.AtomicLong();
    HpAudioOutput(int rate,int channels){
        if(rate<8000||rate>96000||(channels!=1&&channels!=2))throw new IllegalArgumentException("PCM format");
        this.rate=rate;this.channels=channels;
        worker=new Thread(this::play,"maclink-audio");worker.start();
    }
    void volume(float value){volume=Math.max(0f,Math.min(1f,value));}
    long drops(){return drops.get();}
    private volatile long writtenBytes;
    private volatile int underruns;
    boolean alive(){return running;}
    String metrics(){return " hp_audio_written_bytes="+writtenBytes+" hp_audio_pcm_drops="+drops.get()+" hp_audio_underruns="+underruns+" hp_audio_output_alive="+(running?1:0);}
    boolean offer(byte[] pcm){
        if(!running||pcm==null||pcm.length==0||pcm.length%(channels*2)!=0||pcm.length>rate*channels*2/10)return false;
        byte[] copy=pcm.clone();if(!queue.offer(copy)){queue.poll();drops.incrementAndGet();return queue.offer(copy);}return true;
    }
    private void play(){
        AudioTrack track=null;
        try{
            int mask=channels==1?AudioFormat.CHANNEL_OUT_MONO:AudioFormat.CHANNEL_OUT_STEREO;
            int min=AudioTrack.getMinBufferSize(rate,mask,AudioFormat.ENCODING_PCM_16BIT);
            if(min<=0)return;
            track=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(Math.max(min,rate*channels*2/20)).setTransferMode(AudioTrack.MODE_STREAM).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build();
            if(track.getState()!=AudioTrack.STATE_INITIALIZED)return;
            track.play();
            while(running){
                track.setVolume(muted?0f:volume);underruns=track.getUnderrunCount();
                byte[] pcm=queue.poll(50,TimeUnit.MILLISECONDS);if(pcm==null)continue;
                int at=0;
                while(running&&at<pcm.length){
                    int n=track.write(pcm,at,pcm.length-at,AudioTrack.WRITE_NON_BLOCKING);
                    if(n<0)return;if(n==0)Thread.sleep(2);else {at+=n;writtenBytes+=n;}
                }
            }
        }catch(InterruptedException ignored){}catch(RuntimeException ignored){}
        finally{running=false;queue.clear();if(track!=null){try{track.stop();}catch(RuntimeException ignored){}track.release();}}
    }
    @Override public void close(){running=false;worker.interrupt();queue.clear();}
}
