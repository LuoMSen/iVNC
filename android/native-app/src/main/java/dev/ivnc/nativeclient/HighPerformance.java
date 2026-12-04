/* Direct Java UDP/crypto and native HEVC sink; ported from archived HpSession, without a browser bridge. */
package dev.ivnc.nativeclient;

import android.view.Surface;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/** Owns one HP media lifetime. Separate workers handle crypto/assembly, decoding, rendering and audio. */
final class HighPerformance implements AutoCloseable {
    private record Datagram(int channel,byte[] bytes,long receivedNs,long epoch){}
    private final java.util.concurrent.ConcurrentHashMap<Integer,ArrayBlockingQueue<byte[]>> packetPools=new java.util.concurrent.ConcurrentHashMap<>();
    private byte[] copyPacket(byte[] source,int length){
        ArrayBlockingQueue<byte[]> pool=packetPools.get(length);
        byte[] bytes=pool==null?null:pool.poll();
        if(bytes==null)bytes=new byte[length];
        System.arraycopy(source,0,bytes,0,length);return bytes;
    }
    private void recycle(Datagram packet){
        if(packet==null)return;
        int length=packet.bytes().length;
        // Only pool common full-size datagrams; bound total retained memory.
        if(length<1000||length>2048)return;
        ArrayBlockingQueue<byte[]> pool=packetPools.get(length);
        if(pool==null){synchronized(packetPools){pool=packetPools.get(length);if(pool==null&&packetPools.size()<8){pool=new ArrayBlockingQueue<>(32);packetPools.put(length,pool);}}}
        if(pool!=null)pool.offer(packet.bytes());
    }
    private volatile long audioEpoch;
    private final AtomicBoolean closed=new AtomicBoolean();
    private final Surface surface;private final NativeRfb.Events events;private final InetAddress peer;
    private final DatagramSocket[] sockets=new DatagramSocket[2];private final int[] ports={5900,5901};
    private final int[] receiveBufferBytes=new int[2];
    private final MediaBufferSettings.Config buffers=MediaBufferSettings.current;
    private final ArrayBlockingQueue<Datagram> queue=new ArrayBlockingQueue<>(buffers.videoMb()*512);
    private final ArrayBlockingQueue<Datagram> audioQueue=new ArrayBlockingQueue<>(64);
    private final java.util.concurrent.atomic.AtomicLong audioQueueDrops=new java.util.concurrent.atomic.AtomicLong();
    private long audioWaitNs,audioWaitSamples,audioWaitMaxNs;
    private final Object audioLock=new Object();
    private final Thread audioWorker;
    private final Thread[] receivers=new Thread[2];
    private HpSrtp audioIncoming,audioOutgoing;
    private long audioSsrc,audioLocalSsrc,audioHighest=-1,audioLsr,audioSenderAt,audioReportAt;
    private int audioPort;
    private volatile String audioMetrics="";
    private final HpAudioOutput.Counters audioCounters=new HpAudioOutput.Counters();
    private void pumpAudio(){
        try{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);}catch(SecurityException ignored){}
        while(running&&!failed.get()){
            try{
                Datagram d=audioQueue.poll(20,java.util.concurrent.TimeUnit.MILLISECONDS);
                synchronized(audioLock){
                    if(audioIncoming==null){recycle(d);continue;}
                    try{if(d!=null&&d.epoch()==audioEpoch){long wait=System.nanoTime()-d.receivedNs();audioWaitNs+=wait;audioWaitSamples++;audioWaitMaxNs=Math.max(audioWaitMaxNs,wait);acceptAudio(d.bytes());}}finally{recycle(d);}
                    long time=now();
                    if(time-audioReportAt>=1000){
                        audioReportAt=time;
                        if(audioHighest>=0){byte[] report=audioOutgoing.protectRtcp(HpFeedback.report(audioLocalSsrc,audioSsrc,audioHighest,audioLsr,audioSenderAt==0?0:(time-audioSenderAt)*65536/1000));sockets[0].send(new DatagramPacket(report,report.length,peer,audioPort));}
                        audioMetrics=" hp_audio_video_protection="+(audioProtectionActive?1:0)+" hp_audio_packets="+audioPackets+" hp_audio_bytes="+audioBytes+" hp_audio_pt="+audioPayload+" hp_audio_ts_step="+audioTimestampStep+(audioDecoder==null?"":audioDecoder.metrics())+audioCounters.metrics()+" hp_audio_attempts="+audioAttempts+" hp_audio_net_drops="+audioQueueDrops.get()+" hp_audio_net_wait_ms="+String.format(java.util.Locale.ROOT,"%.2f",audioWaitNs/1000000.0/Math.max(1,audioWaitSamples))+" hp_audio_net_max_ms="+String.format(java.util.Locale.ROOT,"%.2f",audioWaitMaxNs/1000000.0);
                        audioWaitNs=audioWaitSamples=audioWaitMaxNs=0;
                    }
                }
            }catch(InterruptedException e){return;}catch(Exception e){if(running&&!failed.get())events.event("status","HP audio transport: "+e.getClass().getSimpleName());}
        }
    }
    private void acceptAudio(byte[] bytes)throws Exception{
        if(bytes.length<2)return;
        if((bytes[1]&255)>=192&&(bytes[1]&255)<=223){byte[] plain=audioIncoming.rtcp(bytes);if(plain!=null&&plain.length>=16&&(plain[1]&255)==200){audioLsr=HpWire.u32(plain,10);audioSenderAt=now();}return;}
        HpSrtp.Rtp rtp=audioIncoming.rtp(bytes);if(rtp==null||rtp.ssrc()!=audioSsrc)return;
        audioHighest=Math.max(audioHighest,HpSrtp.extend(audioHighest,rtp.seq()));audioPackets++;audioBytes+=rtp.payload().length;
        if(audioLastTimestamp>=0)audioTimestampStep=(rtp.timestamp()-audioLastTimestamp)&0xffffffffL;audioLastTimestamp=rtp.timestamp();
        if(rtp.payloadType()==101){if((audioDecoder==null||!audioDecoder.alive())&&audioAttempts<3&&(audioAttempts==0||now()-audioAttemptAt>=5000)){if(audioDecoder!=null)audioDecoder.close();audioAttempts++;audioAttemptAt=now();long decoderEpoch=audioEpoch;audioDecoder=new HpAudioDecoder(message->{if(running&&!failed.get()&&audioEpoch==decoderEpoch)events.event("status",message);},buffers,audioCounters);}if(audioDecoder!=null)audioDecoder.offer(rtp.seq(),rtp.timestamp(),rtp.payload());}
        if(audioPayload!=rtp.payloadType()){audioPayload=rtp.payloadType();events.event("status","HP audio RTP: payload_type="+audioPayload);}
    }

    private final ArrayBlockingQueue<byte[]> control=new ArrayBlockingQueue<>(8);
    private final AtomicBoolean failed=new AtomicBoolean();private volatile boolean running=true;private final Thread worker;
    private final java.util.concurrent.Semaphore wake=new java.util.concurrent.Semaphore(0);
    private void signal(){if(wake.availablePermits()==0)wake.release();}
    private final Object state=new Object();private HpOffer offer;private volatile HpOffer.Answer answer;private HpSrtp[] incoming,outgoing;private HpVideo assembler;private long decoder;
    private boolean firstPost=true;
    private final HpDecodeQueue decodeQueue=new HpDecodeQueue(128,16*1024*1024);
    private long decodeQueueOverflows;
    private final Object decodeGate=new Object(), renderGate=new Object();
    private record DecodeResult(long epoch,long outputLabels,long don,int decoded,long cost,long queueWaitNs){}
    private final ArrayBlockingQueue<DecodeResult> decodeResults=new ArrayBlockingQueue<>(128);
    private final Thread decodeWorker,renderWorker;
    private record RenderResult(long epoch,int flags,long cost,long completedNs){}
    private final ArrayBlockingQueue<RenderResult> renderResults=new ArrayBlockingQueue<>(256);
    private final AtomicBoolean decodeResultOverflow=new AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicReference<HighPerformance> active=new java.util.concurrent.atomic.AtomicReference<>();
    private final java.util.concurrent.atomic.AtomicReference<SnapshotCallback> snapshotRequest=new java.util.concurrent.atomic.AtomicReference<>();
    interface SnapshotCallback { void complete(byte[] rgba,int width,int height); }
    static boolean requestSnapshot(SnapshotCallback callback){
        HighPerformance session=active.get();
        if(session==null||!session.running||session.failed.get())return false;
        if(!session.snapshotRequest.compareAndSet(null,callback))return false;
        if(!session.running||session.failed.get()){session.snapshotRequest.compareAndSet(callback,null);return false;}
        session.signal();return true;
    }
    private void capture(){
        SnapshotCallback callback=snapshotRequest.getAndSet(null);
        if(callback==null)return;
        byte[] rgba=null;int w=0,h=0;
        try{if(decoder!=0&&answer!=null){rgba=NativeVideo.snapshot(decoder);w=answer.width();h=answer.height();}}catch(OutOfMemoryError ignored){}
        try{callback.complete(rgba,w,h);}catch(RuntimeException ignored){}
    }
    private final HpFrameCounter receivedFrames=new HpFrameCounter(), decodedFrames=new HpFrameCounter();
    private long sampledReceivedFrames,sampledDecodedFrames,decodedFrameTotal;
    private long sampleAt=now(),samplePosts,sampleDecoded,decodeNs,presentNs,presentCalls,decodeCalls,queueWaitNs,queueSamples,queuePeak;
    private final java.util.concurrent.atomic.AtomicLong queueDrops=new java.util.concurrent.atomic.AtomicLong();
    private HpAudioDecoder audioDecoder;private int audioAttempts;private long audioAttemptAt;
    private long audioPackets,audioBytes,audioLastTimestamp=-1;private int audioPayload=-1;private long audioTimestampStep;
    private long decodeErrors;private int consecutiveDecodeErrors;private boolean decoderRecoveryPending;
    private long lastVideoPacket=now(),lastVideoControl=now(),lastRecoveryAt;
    private final HpOffer.DisplayRequest displayRequest=MediaBufferSettings.sessionDisplayRequest(HpOffer.displayRequest,buffers);
    private final int localCeilingHz=Math.min(displayRequest.hz(),MediaBufferSettings.displayCapacityHz);
    private final HpPerformancePolicy policy=new HpPerformancePolicy(buffers.mode(),localCeilingHz,buffers.videoDelayMs(),buffers.adaptive());
    private volatile HpPerformancePolicy.Plan plan=policy.initial();
    private long reportedUnderruns;
    private boolean sliceCapable;
    private int threadRequest;
    private final long postIntervalNs=1000000000L/displayRequest.hz();
    byte[] virtualDisplay(){return HpOffer.virtualDisplay(displayRequest);}
    private long sampleReceivedStripes,receivedStripes,compositions,sampleCompositions;
    private final HpRtpStatistics videoRtpStatistics=new HpRtpStatistics();
    private volatile int localSubmitHz;
    private long nextPostNs; // render worker only
    private long decodeMaxNs,presentMaxNs,queueWaitMaxNs;
    private long previousPostNs,postGapCount,postGapSum,postGapMax,postJitterSum;
    private void recordPost(long ns){if(previousPostNs!=0){long gap=ns-previousPostNs;postGapCount++;postGapSum+=gap;postGapMax=Math.max(postGapMax,gap);postJitterSum+=Math.abs(gap-postIntervalNs);}previousPostNs=ns;}
    private final long[] decodeHistogram=new long[129],presentHistogram=new long[129],decodeWaitHistogram=new long[129];
    private long decodeWaitNs,decodeWaitMaxNs;
    private static void observe(long[] histogram,long ns){histogram[(int)Math.min(histogram.length-1,Math.max(0,ns/250000L))]++;}
    private static double percentile(long[] histogram,int percent,long maxNs){
        long total=0;for(long n:histogram)total+=n;
        long rank=(total*percent+99)/100;
        for(int i=0;i<histogram.length-1;i++){
            rank-=histogram[i];
            if(rank<=0)return Math.min((i+1)*0.25,maxNs/1e6);
        }
        return maxNs/1e6;
    }
    // This order mirrors VideoTiming::Stage on the JNI boundary.
    private static final String[] NATIVE_STAGES={
        "send","receive","convert","compose","desktop_copy","window_copy",
        "gpu_upload","gpu_compose","egl_swap","window_lock","window_post","gpu_execution"
    };
    private static final String[] STAGE_FIELDS={"count","mean_ms","max_ms","p95_ms","p99_ms"};
    private static void appendStage(StringBuilder output,String stage,long count,double mean,double max,double p95,double p99){
        double[] durations={mean,max,p95,p99};
        for(int field=0;field<STAGE_FIELDS.length;field++){
            if(output.length()!=0)output.append(' ');
            output.append("hp_stage_").append(stage).append('_').append(STAGE_FIELDS[field]).append('=');
            if(field==0)output.append(count);
            else output.append(count==0?"na":String.format(java.util.Locale.ROOT,"%.3f",durations[field-1]));
        }
    }
    private void emitStageTimings(){
        StringBuilder report=new StringBuilder(3000);
        appendStage(report,"decode_wait",decodeCalls,decodeWaitNs/1e6/Math.max(1,decodeCalls),decodeWaitMaxNs/1e6,
            percentile(decodeWaitHistogram,95,decodeWaitMaxNs),percentile(decodeWaitHistogram,99,decodeWaitMaxNs));
        appendStage(report,"ingress_wait",queueSamples,queueWaitNs/1e6/Math.max(1,queueSamples),queueWaitMaxNs/1e6,
            percentile(ingressWaitHistogram,95,queueWaitMaxNs),percentile(ingressWaitHistogram,99,queueWaitMaxNs));
        appendStage(report,"rtp_crypto",videoCryptoCalls,videoCryptoNs/1e6/Math.max(1,videoCryptoCalls),videoCryptoMaxNs/1e6,
            percentile(videoCryptoHistogram,95,videoCryptoMaxNs),percentile(videoCryptoHistogram,99,videoCryptoMaxNs));
        appendStage(report,"assembly",videoAssemblyCalls,videoAssemblyNs/1e6/Math.max(1,videoAssemblyCalls),videoAssemblyMaxNs/1e6,
            percentile(videoAssemblyHistogram,95,videoAssemblyMaxNs),percentile(videoAssemblyHistogram,99,videoAssemblyMaxNs));
        decodeWaitNs=decodeWaitMaxNs=videoCryptoMaxNs=videoAssemblyMaxNs=0;
        Arrays.fill(ingressWaitHistogram,0);
        Arrays.fill(videoCryptoHistogram,0);
        Arrays.fill(videoAssemblyHistogram,0);
        Arrays.fill(decodeWaitHistogram,0);
        long[] nativeTimings=NativeVideo.drainTimings(decoder);
        if(nativeTimings!=null&&nativeTimings.length==NATIVE_STAGES.length*STAGE_FIELDS.length){
            for(int i=0;i<NATIVE_STAGES.length;i++){
                int offset=i*STAGE_FIELDS.length;
                appendStage(report,NATIVE_STAGES[i],nativeTimings[offset],nativeTimings[offset+1]/1e6,
                    nativeTimings[offset+2]/1e6,nativeTimings[offset+3]/1e6,nativeTimings[offset+4]/1e6);
            }
        }
        events.event("metrics",report.toString());
    }
    private long backlogSince,backlogRecoveries;
    private volatile boolean catchUp;
    private long started=now(),lastPicture=started,lastPacket=started,lastPost,lastRate,lastReport,posts,packets,pictures,authFailures;
    private final long[] highest={-1,-1},lsr=new long[2],senderAt=new long[2];private int recoveries;private long recoveryWindow=now();
    HighPerformance(String address,Surface surface,NativeRfb.Events events)throws Exception{
        this.surface=surface;this.events=events;peer=InetAddress.getByName(address);
        if(!NativeVideo.AVAILABLE)throw new IllegalStateException("HP decoder unavailable");
        try{for(int channel=0;channel<2;channel++){sockets[channel]=new DatagramSocket(null);sockets[channel].setReceiveBufferSize(channel==0?512*1024:Math.min(8*1024*1024,Math.max(4*1024*1024,buffers.videoMb()*256*1024)));sockets[channel].bind(new InetSocketAddress(5900+channel));receiveBufferBytes[channel]=sockets[channel].getReceiveBufferSize();}}
        catch(Exception error){for(DatagramSocket socket:sockets)if(socket!=null)socket.close();throw error;}
        audioWorker=new Thread(this::pumpAudio,"ivnc-hp-audio-transport");decodeWorker=new Thread(this::pumpDecode,"ivnc-hp-decode");renderWorker=new Thread(this::pumpRender,"ivnc-hp-render");worker=new Thread(this::pump,"ivnc-hp-media");active.set(this);audioWorker.start();decodeWorker.start();renderWorker.start();worker.start();
        for(int i=0;i<2;i++){final int channel=i;receivers[i]=new Thread(()->receive(channel),"ivnc-hp-udp-"+i);receivers[i].start();}
        events.event("status","High Performance UDP channels ready");
    }
    static long now(){return System.nanoTime()/1000000;}
    /** Called only for metadata rectangles; no packet/key bytes enter the diagnostic callback. */
    void message(int encoding,byte[] body){
        try{synchronized(state){
            if(!running||failed.get())return;
            if(encoding==1110){if(body.length<16)throw new IllegalArgumentException("HP message 1");newOffer();}
            else if(body.length>=20&&HpWire.u16(body,0)==1){ports[0]=HpWire.u16(body,8);ports[1]=HpWire.u16(body,14);if(ports[0]<1||ports[1]<1)throw new IllegalArgumentException("HP port");if(offer!=null)newOffer();}
            else {if(offer==null)throw new IllegalArgumentException("HP unsolicited answer");answer=HpOffer.answer(body);events.event("status","HP audio negotiation:"+answer.audioMetadata());incoming=new HpSrtp[2];outgoing=new HpSrtp[2];incoming[1]=HpSrtp.from(offer.keys[1],true);outgoing[1]=HpSrtp.from(offer.keys[1],false);synchronized(audioLock){audioIncoming=HpSrtp.from(offer.keys[0],true);audioOutgoing=HpSrtp.from(offer.keys[0],false);audioSsrc=answer.audioSsrc();audioLocalSsrc=offer.ssrc[0];audioPort=ports[0];audioLastTimestamp=-1;audioPayload=-1;audioHighest=-1;audioLsr=audioSenderAt=audioReportAt=0;}assembler=new HpVideo(answer.videoSsrc(),answer.stripes(),this::enqueuePicture);sampleAt=now();lastReport=sampleAt;started=lastPicture=lastPacket=lastVideoPacket=lastVideoControl=now();events.event("metrics",displayMetrics());events.event("size",answer.width()+","+answer.height());events.event("status","High Performance waiting for HEVC pictures");}
        }}catch(Exception error){fail("High Performance negotiation failed; select Standard to reconnect");}
    }
    private void newOffer(){
        if(now()-recoveryWindow>30000){recoveryWindow=now();recoveries=0;}
        if(offer!=null&&recoveries++>=3){fail("High Performance recovery limit reached; reconnect");return;}
        consecutiveDecodeErrors=0;decoderRecoveryPending=false;catchUp=false;backlogSince=0;synchronized(renderGate){synchronized(decodeGate){decodeQueue.clear();decodeResults.clear();renderResults.clear();decodedFrames.reset();decodeResultOverflow.set(false);answer=null;resetCrypto();}}previousPostNs=postGapCount=postGapSum=postGapMax=postJitterSum=0;if(offer!=null)offer.close();offer=new HpOffer();answer=null;assembler=null;queue.clear();audioQueue.clear();receivedFrames.reset();videoRtpStatistics.reset();sampledReceivedFrames=0;sampledDecodedFrames=decodedFrameTotal=0;
        sampleAt=now();samplePosts=posts;sampleReceivedStripes=receivedStripes;sampleCompositions=compositions;
        sampleDecoded=decodeNs=presentNs=presentCalls=decodeCalls=queueWaitNs=queueSamples=queuePeak=0;
        decodeMaxNs=presentMaxNs=queueWaitMaxNs=decodeWaitNs=decodeWaitMaxNs=0;
        videoCryptoNs=videoCryptoCalls=videoAssemblyNs=videoAssemblyCalls=videoCryptoMaxNs=videoAssemblyMaxNs=0;
        Arrays.fill(decodeHistogram,0);Arrays.fill(presentHistogram,0);Arrays.fill(decodeWaitHistogram,0);
        Arrays.fill(ingressWaitHistogram,0);Arrays.fill(videoCryptoHistogram,0);Arrays.fill(videoAssemblyHistogram,0);
        Arrays.fill(highest,-1);Arrays.fill(lsr,0);Arrays.fill(senderAt,0);clearControl();control.offer(offer.build());signal();started=lastPicture=now();events.event("status","High Performance encrypted media offer ready");
    }
    /** Native TCP loop sends offers only after its encrypted record transition completes. */
    byte[] poll(){if(failed.get())throw new IllegalStateException("HP media failed");return control.poll();}
    private void receive(int channel){try{android.os.Process.setThreadPriority(channel==0?android.os.Process.THREAD_PRIORITY_AUDIO:android.os.Process.THREAD_PRIORITY_DISPLAY);}catch(SecurityException ignored){}byte[] buffer=new byte[2049];DatagramPacket packet=new DatagramPacket(buffer,buffer.length);try{while(running&&!failed.get()){packet.setLength(buffer.length);sockets[channel].receive(packet);
        if(!running||failed.get())break;
        // The media workers verify the epoch and authenticate against that offer's keys.
        long epoch=audioEpoch;
        if(!peer.equals(packet.getAddress())||packet.getLength()>2048)continue;
        Datagram d=new Datagram(channel,copyPacket(buffer,packet.getLength()),System.nanoTime(),epoch);
        if(channel==0){if(!audioQueue.offer(d)){Datagram dropped=audioQueue.poll();if(dropped!=null){audioQueueDrops.incrementAndGet();recycle(dropped);}if(!audioQueue.offer(d)){audioQueueDrops.incrementAndGet();recycle(d);}}}else if(!queue.offer(d)){queueDrops.incrementAndGet();recycle(d);continue;}if(channel==1)signal();
    }}catch(Exception error){if(running)fail("High Performance UDP receive failed");}}
    private void pump(){
        try{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);}catch(SecurityException ignored){}
        try{while(running&&!failed.get()){
            synchronized(state){Datagram packet=answer==null?null:queue.poll();
                if(answer!=null){ensureDecoder();long age=oldestVideoMs();catchUp=MediaBufferPolicy.catchUp(buffers.adaptive(),catchUp,age,plan.warningMs());int budget=catchUp?128:plan.batch();int count=0;long batchStart=System.nanoTime();while(packet!=null&&running&&!failed.get()){try{if(packet.epoch()==audioEpoch)accept(packet);}finally{recycle(packet);}if(++count>=budget||decoderRecoveryPending||System.nanoTime()-batchStart>=Math.min(4000000L,postIntervalNs/3))break;packet=queue.poll();}
                    if(!running||failed.get())break;long time=now();if(!decoderRecoveryPending)assembler.tick(time);drainDecodeResults();if(decoderRecoveryPending){events.event("status","HP decoder recovery: errors="+decodeErrors);lastRecoveryAt=time;newOffer();continue;}drainRenderResults();
                    long backlog=oldestVideoMs();if(MediaBufferPolicy.severe(buffers.adaptive(),backlog,plan.warningMs())){if(backlogSince==0)backlogSince=time;if(time-backlogSince>=5000&&time-lastRecoveryAt>=30000){backlogRecoveries++;lastRecoveryAt=time;backlogSince=0;events.event("status","HP sustained video backlog: "+backlog+" ms");newOffer();continue;}}else backlogSince=0;
                    feedback(time);capture();
                    if(HpRecoveryPolicy.shouldRecover(time,lastRecoveryAt,lastPicture,lastVideoPacket,lastVideoControl)){lastRecoveryAt=time;events.event("status","HP media recovery: picture_age_ms="+(time-lastPicture)+" video_age_ms="+(time-lastVideoPacket)+" control_age_ms="+(time-lastVideoControl)+" queue_drops="+queueDrops.get());newOffer();}
                }else if(now()-started>15000)fail("High Performance negotiation timed out; reconnect");
            }
            // Sleep longer when idle; packet arrival wakes the worker immediately.
            if(answer==null)wake.tryAcquire(8,java.util.concurrent.TimeUnit.MILLISECONDS);
            else if(queue.isEmpty()&&decodeResults.isEmpty()&&renderResults.isEmpty())wake.tryAcquire(8,java.util.concurrent.TimeUnit.MILLISECONDS);
        }}catch(InterruptedException ignored){}catch(Throwable error){if(running){String detail=error.getClass().getSimpleName();String message=error.getMessage();if(message!=null&&message.matches("HP HEVC stripe error -?[0-9]+|HP presentation|HP decoder allocation|HP acknowledgement|HP unsupported video payload"))detail+=": "+message;events.event("status","HP media exception: "+detail+" queue_drops="+queueDrops.get()+" decode_errors="+decodeErrors);fail("High Performance media processing failed ("+detail+"); reconnect");}}
        finally{active.compareAndSet(this,null);SnapshotCallback pending=snapshotRequest.getAndSet(null);if(pending!=null)try{pending.complete(null,0,0);}catch(RuntimeException ignored){}synchronized(state){synchronized(renderGate){synchronized(decodeGate){if(decoder!=0)NativeVideo.destroy(decoder);decoder=0;resetCrypto();decodeResults.clear();renderResults.clear();}}if(offer!=null)offer.close();queue.clear();audioQueue.clear();decodeQueue.clear();}}
    }
    private HpOffer.Answer decoderFormat;
    private String decoderMetrics="";
    private void ensureDecoder(){if(answer==decoderFormat)return;synchronized(renderGate){synchronized(decodeGate){if(answer==decoderFormat)return;if(decoder!=0){NativeVideo.destroy(decoder);decoder=0;}threadRequest=buffers.decoderThreads()==0?plan.nextThreads():buffers.decoderThreads();decoder=NativeVideo.createConfigured(answer.width(),answer.height(),answer.stripes(),buffers.tripleBuffer(),threadRequest,buffers.gpu());if(decoder==0)throw new IllegalStateException("HP decoder allocation");NativeVideo.surface(decoder,surface);int[] info=NativeVideo.decoderInfo(decoder);sliceCapable=info!=null&&info.length==6&&info[3]!=0;decoderMetrics=describeDecoder(info);firstPost=true;decoderFormat=answer;}}}
    private static String describeDecoder(int[] info){
        if(info==null||info.length!=6)return "";
        return " hp_ffmpeg_threads_requested="+info[0]+" hp_ffmpeg_threads="+info[1]+
            " hp_ffmpeg_thread_type="+info[2]+" hp_ffmpeg_slice_capable="+info[3]+
            " hp_ffmpeg_cpu_flags="+info[4]+" hp_ffmpeg_neon="+info[5];
    }
    private long videoCryptoNs,videoCryptoCalls,videoAssemblyNs,videoAssemblyCalls;
    private long videoCryptoMaxNs,videoAssemblyMaxNs;
    private final long[] ingressWaitHistogram=new long[129],videoCryptoHistogram=new long[129],videoAssemblyHistogram=new long[129];
    private void accept(Datagram datagram)throws Exception{
        int channel=datagram.channel();if(channel==1){long wait=System.nanoTime()-datagram.receivedNs();queueWaitNs+=wait;observe(ingressWaitHistogram,wait);queueWaitMaxNs=Math.max(queueWaitMaxNs,wait);queueSamples++;queuePeak=Math.max(queuePeak,queue.size()+1);}byte[] bytes=datagram.bytes();if(bytes.length<2)return;
        if((bytes[1]&255)>=192&&(bytes[1]&255)<=223){byte[] plain=incoming[channel].rtcp(bytes);if(plain==null){authFailures++;return;}if(channel==1)lastVideoControl=now();if(plain.length>=16&&(plain[1]&255)==200){lsr[channel]=HpWire.u32(plain,10);senderAt[channel]=now();}return;}
        long cryptoStart=System.nanoTime();
        HpSrtp.Rtp rtp=incoming[channel].rtp(bytes);
        if(channel==1){
            long elapsed=System.nanoTime()-cryptoStart;
            videoCryptoNs+=elapsed;videoCryptoCalls++;videoCryptoMaxNs=Math.max(videoCryptoMaxNs,elapsed);
            observe(videoCryptoHistogram,elapsed);
        }if(rtp==null){authFailures++;return;}if(channel==1)lastPacket=now();

        lastVideoPacket=now();if(rtp.payloadType()!=100)throw new IllegalArgumentException("HP unsupported video payload");packets++;long stripeIndex=(rtp.ssrc()-answer.videoSsrc())&0xffffffffL;
        if(stripeIndex<answer.stripes())videoRtpStatistics.observe((int)stripeIndex,rtp.seq());
        if(rtp.ssrc()==answer.videoSsrc())highest[1]=Math.max(highest[1],HpSrtp.extend(highest[1],rtp.seq()));long assemblyStart=System.nanoTime();assembler.push(rtp,now());long elapsed=System.nanoTime()-assemblyStart;
        videoAssemblyNs+=elapsed;videoAssemblyCalls++;videoAssemblyMaxNs=Math.max(videoAssemblyMaxNs,elapsed);
        observe(videoAssemblyHistogram,elapsed);
    }
    private void enqueuePicture(HpVideo.Picture picture){
        if(decoderRecoveryPending)return;
        receivedFrames.observe(picture.frame());
        receivedStripes++;
        if(!decodeQueue.offer(audioEpoch,picture)){decodeQueueOverflows++;decoderRecoveryPending=true;}
    }
    private volatile boolean audioProtectionActive;
    private void pumpRender(){
        long audioProtectionUntilNs=0;
        boolean audioProtection=false;
        try{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);}catch(SecurityException ignored){}
        try{while(running&&!failed.get()){
            long begin=System.nanoTime();
            if(begin<nextPostNs){java.util.concurrent.TimeUnit.NANOSECONDS.sleep(nextPostNs-begin);continue;}
            int audioDepth=audioQueue.size();
            if(!buffers.adaptive()){audioProtection=false;audioProtectionUntilNs=0;}
            else if(audioDepth>=8){audioProtection=true;audioProtectionUntilNs=begin+1000000000L;}
            else if(audioProtection&&audioDepth<=2&&begin>=audioProtectionUntilNs){audioProtection=false;}
            audioProtectionActive=audioProtection;
            int protectedHz=(catchUp||audioProtection)?localCeilingHz/2:localCeilingHz;
            int target=Math.min(plan.localHz(),protectedHz);
            long interval=1_000_000_000L/target;
            localSubmitHz=target;
            nextPostNs=nextPostNs==0||begin-nextPostNs>=interval?begin+interval:nextPostNs+interval;
            synchronized(renderGate){
                long handle,epoch;
                synchronized(decodeGate){if(!running||failed.get()||answer==null||answer!=decoderFormat||decoder==0)continue;handle=decoder;epoch=audioEpoch;}
                long startedNs=System.nanoTime();
                int flags=NativeVideo.present(handle);long completed=System.nanoTime();
                if(flags<0)throw new IllegalStateException("HP presentation");
                if(flags==0)continue; // No composition or Surface post in this call.
                if(!renderResults.offer(new RenderResult(epoch,flags,completed-startedNs,completed)))throw new IllegalStateException("HP render result overflow");
            }
            signal();
        }}catch(InterruptedException ignored){}catch(Throwable error){if(running)fail("High Performance render worker failed; reconnect");}
    }
    private void drainRenderResults(){
        RenderResult result;
        while((result=renderResults.poll())!=null){
            if(result.epoch()!=audioEpoch)continue;
            if((result.flags()&NativeVideo.COMPOSED)!=0)compositions++;
            if((result.flags()&NativeVideo.POSTED)==0)continue;
            long cost=result.cost();presentNs+=cost;presentMaxNs=Math.max(presentMaxNs,cost);observe(presentHistogram,cost);presentCalls++;
            lastPost=result.completedNs()/1000000;
            recordPost(result.completedNs());posts++;
            if(firstPost||posts%30==0){firstPost=false;events.event("frames",Long.toString(posts));}
        }
    }
    private void pumpDecode(){
        // Keep CPU-heavy decode below audio and presentation scheduling priority.
        try{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT);}catch(SecurityException ignored){}
        int[] outputFrames=new int[NativeVideo.OUTPUT_LABEL_CAPACITY];
        try{while(running&&!failed.get()){
            HpDecodeQueue.Task task=decodeQueue.await(20);if(task==null)continue;
            synchronized(decodeGate){
                if(!running||failed.get()||task.epoch()!=audioEpoch||answer==null||answer!=decoderFormat||decoder==0||decodeResultOverflow.get())continue;
                HpVideo.Picture picture=task.picture();long begin=System.nanoTime();
                int decoded=NativeVideo.decodeOnly(decoder,picture.data(),picture.don(),picture.stripe(),picture.frame(),outputFrames);
                long cost=System.nanoTime()-begin;
                if(decoded>=0)for(int i=0;i<(decoded&0xffff)&&i<outputFrames.length;i++){
                    if(outputFrames[i]>=0)decodedFrames.observe(outputFrames[i]);
                }
                if(!decodeResults.offer(new DecodeResult(task.epoch(),decodedFrames.count(),picture.don(),decoded,cost,Math.max(0,begin-task.queuedNs()))))decodeResultOverflow.set(true);
            }
            signal();
        }}catch(InterruptedException ignored){}catch(Throwable error){if(running)fail("High Performance decode worker failed; reconnect");}
    }
    private void drainDecodeResults(){
        if(decodeResultOverflow.get()){decoderRecoveryPending=true;return;}
        for(int i=0;i<128&&!decoderRecoveryPending;i++){DecodeResult result=decodeResults.poll();if(result==null)break;if(result.epoch()==audioEpoch)picture(result);}
    }
    private void picture(DecodeResult result){
        long wait=result.queueWaitNs();
        decodeWaitNs+=wait;decodeWaitMaxNs=Math.max(decodeWaitMaxNs,wait);observe(decodeWaitHistogram,wait);
        int decoded=result.decoded();long cost=result.cost();decodeNs+=cost;decodeMaxNs=Math.max(decodeMaxNs,cost);observe(decodeHistogram,cost);decodeCalls++;if(decoded>=0){sampleDecoded+=decoded&0xffff;decodedFrameTotal=result.outputLabels();}if(decoded<0){decodeErrors++;if(decoded==-1094995529){if(++consecutiveDecodeErrors>=3)decoderRecoveryPending=true;return;}if(decoded==-3||decoded==-4||decoded==-5||decoded==-7){decoderRecoveryPending=true;return;}throw new IllegalStateException("HP HEVC stripe error "+decoded);}consecutiveDecodeErrors=0;pictures++;lastPicture=now();
        try{send(1,HpFeedback.ack(offer.ssrc[1],result.don()));}catch(Exception error){throw new IllegalStateException("HP acknowledgement");}
    }
    private long oldestVideoMs(){Datagram d=queue.peek();return Math.max(decodeQueue.oldestMs(),d==null?0:Math.max(0,(System.nanoTime()-d.receivedNs())/1000000));}
    private String displayMetrics(){
        int confirmed=answer.refreshHz();
        return "hp_requested_hz="+displayRequest.hz()+" hp_answer_hz="+(confirmed==0?"na":Integer.toString(confirmed))+
            " hp_requested_w="+displayRequest.width()+" hp_requested_h="+displayRequest.height()+
            " hp_requested_logical_w="+displayRequest.logicalWidth()+" hp_requested_logical_h="+displayRequest.logicalHeight()+
            " hp_requested_hidpi="+(displayRequest.hiDpi()?1:0);
    }
    private void updatePerformancePolicy(long time,long elapsed){
        long underruns=audioCounters.underruns.get();
        boolean audioPressure=audioProtectionActive||underruns>reportedUnderruns;
        reportedUnderruns=underruns;
        plan=policy.update(time,new HpPerformancePolicy.Load(oldestVideoMs(),queue.size(),decodeQueue.size(),
            decodeNs/(elapsed*1e6),queueWaitNs/1e6/Math.max(1,queueSamples),queueWaitMaxNs/1e6,
            audioPressure,ThermalMonitor.current()),answer.width(),answer.height(),answer.stripes(),sliceCapable);
    }
    private void feedback(long time)throws Exception{
        if(time-lastRate>=50){lastRate=time;send(1,HpFeedback.rate(offer.ssrc[1],pictures,time-lastPacket,packets));}
        if(time-lastReport>=1000){lastReport=time;for(int i=1;i<2;i++)if(highest[i]>=0)send(i,HpFeedback.report(offer.ssrc[i],i==0?answer.audioSsrc():answer.videoSsrc(),highest[i],lsr[i],senderAt[i]==0?0:(time-senderAt[i])*65536/1000));
            long elapsed=Math.max(1,time-sampleAt);
            updatePerformancePolicy(time,elapsed);
            int[] geometry=NativeVideo.dimensions(decoder);
            if(geometry==null||geometry.length!=6)geometry=new int[6];
            events.event("metrics",String.format(java.util.Locale.ROOT,"hp_post_fps=%.1f hp_stripes_s=%.1f hp_decoded_stripes_s=%.1f hp_decode_ms=%.2f hp_present_ms=%.2f hp_queue_wait_ms=%.2f hp_queue_peak=%d hp_backend=FFmpeg hp_rx_fps=%.1f hp_answer_width=%d hp_answer_height=%d hp_answer_stripes=%d hp_stripe_w=%d hp_stripe_h=%d hp_composite_w=%d hp_composite_h=%d hp_surface_w=%d hp_surface_h=%d",1000.0*(posts-samplePosts)/elapsed,1000.0*(receivedStripes-sampleReceivedStripes)/elapsed,1000.0*sampleDecoded/elapsed,decodeNs/1000000.0/Math.max(1,decodeCalls),presentNs/1000000.0/Math.max(1,presentCalls),queueWaitNs/1000000.0/Math.max(1,queueSamples),queuePeak,1000.0*(receivedFrames.count()-sampledReceivedFrames)/elapsed,answer.width(),answer.height(),answer.stripes(),geometry[0],geometry[1],geometry[2],geometry[3],geometry[4],geometry[5])+" "+displayMetrics());
            events.event("metrics",String.format(java.util.Locale.ROOT,"hp_decode_p95_ms=%.2f hp_decode_p99_ms=%.2f hp_present_p95_ms=%.2f hp_present_p99_ms=%.2f hp_decode_max_ms=%.2f hp_present_max_ms=%.2f",percentile(decodeHistogram,95,decodeMaxNs),percentile(decodeHistogram,99,decodeMaxNs),percentile(presentHistogram,95,presentMaxNs),percentile(presentHistogram,99,presentMaxNs),decodeMaxNs/1000000.0,presentMaxNs/1000000.0));
            events.event("metrics",String.format(java.util.Locale.ROOT,"hp_post_gap_ms=%s hp_post_gap_max_ms=%s hp_post_jitter_ms=%s",postGapCount==0?"na":String.format(java.util.Locale.ROOT,"%.2f",postGapSum/1000000.0/postGapCount),postGapCount==0?"na":String.format(java.util.Locale.ROOT,"%.2f",postGapMax/1000000.0),postGapCount==0?"na":String.format(java.util.Locale.ROOT,"%.2f",postJitterSum/1000000.0/postGapCount)));
            postGapCount=postGapSum=postGapMax=postJitterSum=0;
            emitStageTimings();
            events.event("metrics",String.format(java.util.Locale.ROOT,"hp_queue_wait_max_ms=%.2f",queueWaitMaxNs/1000000.0));queueWaitMaxNs=0;
            Arrays.fill(decodeHistogram,0);Arrays.fill(presentHistogram,0);decodeMaxNs=presentMaxNs=0;
            events.event("metrics",String.format(java.util.Locale.ROOT,"hp_decode_frame_estimate=%.1f hp_composed_fps=%.1f",
                1000.0*(decodedFrameTotal-sampledDecodedFrames)/elapsed,1000.0*(compositions-sampleCompositions)/elapsed));
            events.event("metrics",String.format(java.util.Locale.ROOT,"hp_video_crypto_ms=%.3f hp_video_assembly_ms=%.3f hp_video_crypto_calls=%d hp_video_assembly_calls=%d",videoCryptoNs/1000000.0/Math.max(1,videoCryptoCalls),videoAssemblyNs/1000000.0/Math.max(1,videoAssemblyCalls),videoCryptoCalls,videoAssemblyCalls));
            videoCryptoNs=videoCryptoCalls=videoAssemblyNs=videoAssemblyCalls=0;
            sampledDecodedFrames=decodedFrameTotal;sampledReceivedFrames=receivedFrames.count();
            sampleCompositions=compositions;sampleReceivedStripes=receivedStripes;sampleAt=time;samplePosts=posts;sampleDecoded=decodeNs=presentNs=presentCalls=decodeCalls=queueWaitNs=queueSamples=queuePeak=0;
            events.event("metrics","hp_posts="+posts+" hp_pictures="+pictures+" hp_packets="+packets+" hp_rtp_missing_estimate="+videoRtpStatistics.missingEstimate(answer.stripes())+" hp_render_status="+NativeVideo.renderStatus(decoder)+" hp_presentation_buffers="+NativeVideo.bufferCount(decoder)+" hp_submit_target_hz="+localSubmitHz+" hp_local_ceiling_hz="+localCeilingHz+" hp_policy_mode="+buffers.mode().ordinal()+" hp_policy_reasons="+plan.reasons()+" hp_policy_batch="+plan.batch()+" hp_policy_threads_next="+(buffers.decoderThreads()==0?plan.nextThreads():buffers.decoderThreads())+" hp_policy_threads_applied="+threadRequest+" hp_auth_rejects="+authFailures+" hp_queue="+queue.size()+" hp_decode_errors="+decodeErrors+decoderMetrics+audioMetrics+" hp_udp_audio_rcvbuf="+receiveBufferBytes[0]+" hp_udp_video_rcvbuf="+receiveBufferBytes[1]+" hp_video_capacity_mb="+buffers.videoMb()+" hp_video_queue_capacity="+(queue.size()+queue.remainingCapacity())+" hp_video_delay_target_ms="+plan.warningMs()+" hp_video_oldest_ms="+oldestVideoMs()+" hp_video_catchup="+(catchUp?1:0)+" hp_video_backlog_recoveries="+backlogRecoveries+" hp_decode_queue="+decodeQueue.size()+" hp_decode_queue_bytes="+decodeQueue.bytes()+" hp_decode_queue_age_ms="+decodeQueue.oldestMs()+" hp_decode_queue_overflows="+decodeQueueOverflows+" hp_queue_drops="+queueDrops.get()+" hp_recoveries="+recoveries+" hp_picture_age_ms="+(time-lastPicture)+" hp_video_age_ms="+(time-lastVideoPacket)+" hp_control_age_ms="+(time-lastVideoControl));}
    }
    private void send(int channel,byte[] plain)throws Exception{byte[] bytes=outgoing[channel].protectRtcp(plain);sockets[channel].send(new DatagramPacket(bytes,bytes.length,peer,ports[channel]));}
    private void clearControl(){byte[] bytes;while((bytes=control.poll())!=null)Arrays.fill(bytes,(byte)0);}
    private void resetCrypto(){synchronized(audioLock){audioEpoch++;audioAttempts=0;audioAttemptAt=0;if(audioDecoder!=null){audioDecoder.close();audioDecoder=null;}if(audioIncoming!=null)audioIncoming.close();if(audioOutgoing!=null)audioOutgoing.close();audioIncoming=audioOutgoing=null;audioQueue.clear();audioMetrics="";audioWaitNs=audioWaitSamples=audioWaitMaxNs=0;}if(incoming!=null)for(HpSrtp context:incoming)if(context!=null)context.close();if(outgoing!=null)for(HpSrtp context:outgoing)if(context!=null)context.close();incoming=outgoing=null;}
    private void stopWorkers(){
        for(DatagramSocket socket:sockets)if(socket!=null)socket.close();
        audioWorker.interrupt();decodeWorker.interrupt();renderWorker.interrupt();signal();
    }
    private void fail(String message){
        if(running&&failed.compareAndSet(false,true)){stopWorkers();events.event("error",message);}
    }
    @Override public void close(){
        if(!closed.compareAndSet(false,true))return;
        running=false;active.compareAndSet(this,null);stopWorkers();worker.interrupt();
        long deadline=now()+4500;
        try{
            for(Thread receiver:receivers)joinUntil(receiver,deadline);
            joinUntil(audioWorker,deadline);joinUntil(decodeWorker,deadline);
            joinUntil(renderWorker,deadline);joinUntil(worker,deadline);
        }catch(InterruptedException interrupted){Thread.currentThread().interrupt();}
        clearControl();
    }
    private static void joinUntil(Thread thread,long deadline)throws InterruptedException{
        if(thread==null||thread==Thread.currentThread())return;
        long remaining=deadline-now();
        if(remaining>0)thread.join(remaining);
    }
}
