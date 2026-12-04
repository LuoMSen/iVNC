package dev.ivnc.nativeclient;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.AudioFormat;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/** PT 101 raw AAC-ELD-SBR, protocol parameters documented by iShareScreen.
 * https://github.com/renegadelink/iShareScreen/blob/main/src/isharescreen/proxy/media/aac_eld.py
 * Independent Android implementation; device codec compatibility is experimental.
 */
final class HpAudioDecoder implements AutoCloseable {
    private static final java.util.concurrent.locks.ReentrantLock CODEC_OWNER=new java.util.concurrent.locks.ReentrantLock();
    private final HpAudioJitter queue;
    private final MediaBufferSettings.Config buffers;
    private final HpAudioOutput.Counters counters;
    private volatile boolean running=true;
    private final Thread worker;
    private final Consumer<String> status;
    private volatile HpAudioOutput sink;
    private volatile long pcmBytes;
    private volatile long submittedUnits,decodedUnits,rtpClockRate,concealedMs,rtpCadencePpm;
    private volatile boolean rtpCadenceReady;
    HpAudioDecoder(Consumer<String> status,MediaBufferSettings.Config buffers,HpAudioOutput.Counters counters){
        this.status=status;this.buffers=buffers;this.counters=counters;
        queue=new HpAudioJitter(buffers.adaptive());worker=new Thread(this::decode,"maclink-aac");worker.start();
    }
    void offer(int seq,long timestamp,byte[] au){synchronized(queue){if(running&&au.length>0&&au.length<=4096)queue.offer(seq,timestamp,au);}}
    boolean alive(){return running;}
    String metrics(){synchronized(queue){return " hp_audio_jitter_wait_ms="+queue.targetWaitMs()+" hp_audio_late="+queue.late+" hp_audio_skipped="+queue.skipped+" hp_audio_overflow="+queue.overflow+" hp_audio_pcm_bytes="+pcmBytes+" hp_audio_concealed_ms="+concealedMs+" hp_audio_clock_hz="+rtpClockRate+" hp_audio_cadence_ppm="+(rtpCadenceReady?Long.toString(rtpCadencePpm):"na")+" hp_audio_submitted="+submittedUnits+" hp_audio_decoded="+decodedUnits+" hp_audio_decoder_alive="+(running?1:0)+(outputMetrics());}}
    private String outputMetrics(){HpAudioOutput output=sink;return output==null?"":output.metrics();}
    private void decode(){
        MediaCodec codec=null;HpAudioOutput output=null;
        boolean ownsCodec=false;
        try{
            CODEC_OWNER.lockInterruptibly();
            ownsCodec=true;
            if(!running)return;
            try{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);}catch(SecurityException ignored){}
            MediaFormat format=MediaFormat.createAudioFormat("audio/mp4a-latm",48000,2);
            // Decoder profile is supplied by csd-0, not the encoder profile hint.
            format.setByteBuffer("csd-0",ByteBuffer.wrap(new byte[]{(byte)0xf8,(byte)0xe6,0x51,0x32,(byte)0xe0,0}));
            format.setInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT);
            String name=new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).findDecoderForFormat(format);
            codec=name==null?MediaCodec.createDecoderByType("audio/mp4a-latm"):MediaCodec.createByCodecName(name);codec.configure(format,null,null,0);codec.start();
            status.accept("HP audio decoder started: "+codec.getName());
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();HpAudioJitter.Unit pending=null;HpAudioClock clock=new HpAudioClock();long pts=0,expectedOutputUs=-1;int pcmRate=0,pcmChannels=0;boolean reported=false;long pendingSince=0,lastOutput=android.os.SystemClock.elapsedRealtime(),firstOutstanding=0;
            long lastSinkRestart=0;int sinkRestartWindow=0;
            while(running){
                if(output!=null&&!output.alive()){
                    long recoveryNow=android.os.SystemClock.elapsedRealtime();
                    if(recoveryNow-lastSinkRestart>=60000)sinkRestartWindow=0;
                    if(sinkRestartWindow>=3)throw new IllegalStateException("audio output restart limit");
                    output.close();output=new HpAudioOutput(pcmRate,pcmChannels,buffers,counters);sink=output;
                    expectedOutputUs=-1;lastSinkRestart=recoveryNow;sinkRestartWindow++;counters.restarts.incrementAndGet();
                    status.accept("HP audio output restarted");
                }
                if(pending==null){pending=queue.pollUnit(android.os.SystemClock.elapsedRealtime());if(pending==null)Thread.sleep(5);else pendingSince=android.os.SystemClock.elapsedRealtime();}
                if(pending!=null){int i=codec.dequeueInputBuffer(0);if(i>=0){ByteBuffer b=codec.getInputBuffer(i);if(b==null||b.capacity()<pending.data().length)throw new IllegalStateException("audio input capacity");b.clear();b.put(pending.data());pts=clock.advance(pending.index(),pending.timestamp());rtpClockRate=clock.rate();rtpCadencePpm=clock.driftPpm();rtpCadenceReady=clock.driftReady();codec.queueInputBuffer(i,0,pending.data().length,pts,0);pending=null;submittedUnits++;if(firstOutstanding==0)firstOutstanding=android.os.SystemClock.elapsedRealtime();}}
                long now=android.os.SystemClock.elapsedRealtime();
                if(pending!=null&&now-pendingSince>2000)throw new IllegalStateException("audio input stalled");
                if(firstOutstanding!=0&&now-Math.max(firstOutstanding,lastOutput)>3000)throw new IllegalStateException("audio output stalled");
                for(int n=0;n<8;n++){
                    int i=codec.dequeueOutputBuffer(info,0);
                    if(i==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                        MediaFormat f=codec.getOutputFormat();
                        int encoding=f.containsKey(MediaFormat.KEY_PCM_ENCODING)?f.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;
                        if(encoding!=AudioFormat.ENCODING_PCM_16BIT)throw new IllegalStateException("audio PCM format");
                        if(output!=null)output.close();pcmRate=f.getInteger(MediaFormat.KEY_SAMPLE_RATE);pcmChannels=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);expectedOutputUs=-1;output=new HpAudioOutput(pcmRate,pcmChannels,buffers,counters);sink=output;status.accept("HP audio output: "+f.getInteger(MediaFormat.KEY_SAMPLE_RATE)+" Hz / "+f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)+" channels");
                    }else if(i>=0){
                        try{ByteBuffer b=codec.getOutputBuffer(i);if(output!=null&&b!=null&&info.size>0&&info.size<=65536){byte[] pcm=new byte[info.size];b.position(info.offset);b.limit(info.offset+info.size);b.get(pcm);long gap=expectedOutputUs<0?0:info.presentationTimeUs-expectedOutputUs;
                            if(gap>=15000&&gap<=60000){int frames=(int)(gap*pcmRate/1000000L);if(output.offer(new byte[frames*pcmChannels*2]))concealedMs+=frames*1000L/pcmRate;}
                            expectedOutputUs=info.presentationTimeUs+pcm.length*1000000L/(pcmRate*pcmChannels*2L);
                            pcmBytes+=pcm.length;decodedUnits++;lastOutput=android.os.SystemClock.elapsedRealtime();firstOutstanding=0;if(output.offer(pcm)&&!reported){reported=true;status.accept("HP audio PCM queued");}}}finally{codec.releaseOutputBuffer(i,false);}
                    }else break;
                }
            }
        }catch(InterruptedException ignored){}catch(Exception|LinkageError e){if(running)status.accept("HP audio unavailable: "+e.getClass().getSimpleName());}
        finally{
            synchronized(queue){running=false;queue.clear();}
            if(output!=null)output.close();
            sink=null;
            try{
                if(codec!=null){
                    try{codec.stop();}catch(RuntimeException ignored){}
                    try{codec.release();}catch(RuntimeException ignored){}
                }
            }finally{if(ownsCodec)CODEC_OWNER.unlock();}
        }
    }
    @Override public void close(){
        synchronized(queue){running=false;queue.clear();}
        HpAudioOutput output=sink;if(output!=null)output.close();
        worker.interrupt();
    }
}
