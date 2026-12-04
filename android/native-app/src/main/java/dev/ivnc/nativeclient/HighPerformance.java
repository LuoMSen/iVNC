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

/** Owns one HP media lifetime. Its worker serializes crypto, assembly, decode and RTCP feedback. */
final class HighPerformance implements AutoCloseable {
    private record Datagram(int channel,byte[] bytes,long receivedNs){}
    private final Surface surface;private final NativeRfb.Events events;private final InetAddress peer;
    private final DatagramSocket[] sockets=new DatagramSocket[2];private final int[] ports={5900,5901};
    private final ArrayBlockingQueue<Datagram> queue=new ArrayBlockingQueue<>(4096);
    private final ArrayBlockingQueue<byte[]> control=new ArrayBlockingQueue<>(8);
    private final AtomicBoolean failed=new AtomicBoolean();private volatile boolean running=true;private final Thread worker;
    private final java.util.concurrent.Semaphore wake=new java.util.concurrent.Semaphore(0);
    private void signal(){if(wake.availablePermits()==0)wake.release();}
    private final Object state=new Object();private HpOffer offer;private HpOffer.Answer answer;private HpSrtp[] incoming,outgoing;private HpVideo assembler;private long decoder;
    // Disabled until an explicit experimental setting is wired in.
    static volatile boolean experimentalHardware=false;
    static volatile boolean hardwareBlocked=false;
    private boolean hardwareRequested=experimentalHardware&&!hardwareBlocked;
    private boolean fallbackPending,firstPost=true;
    private long hardwareProgress=now();
    private HardwareDesktop hardware;
    private HevcParameters parameters;
    private final java.util.ArrayDeque<HpVideo.Picture> hardwareQueue=new java.util.ArrayDeque<>();
    private long hardwareBytes;
    private static final class HardwareFailure extends RuntimeException {HardwareFailure(Throwable cause){super(cause);}}
    private long sampleAt=now(),samplePosts,samplePictures,sampleDecoded,decodeNs,presentNs,presentCalls,decodeCalls,queueWaitNs,queueSamples,queuePeak;
    private long started=now(),lastPicture=started,lastPacket=started,lastPost,lastRate,lastReport,posts,packets,pictures,authFailures;
    private final long[] highest={-1,-1},lsr=new long[2],senderAt=new long[2];private int recoveries;private long recoveryWindow=now();
    HighPerformance(String address,Surface surface,NativeRfb.Events events)throws Exception{
        this.surface=surface;this.events=events;peer=InetAddress.getByName(address);
        if(!NativeVideo.AVAILABLE)throw new IllegalStateException("HP decoder unavailable");
        try{for(int channel=0;channel<2;channel++){sockets[channel]=new DatagramSocket(null);sockets[channel].setReceiveBufferSize(4*1024*1024);sockets[channel].bind(new InetSocketAddress(5900+channel));}}
        catch(Exception error){for(DatagramSocket socket:sockets)if(socket!=null)socket.close();throw error;}
        worker=new Thread(this::pump,"ivnc-hp-media");worker.start();
        for(int i=0;i<2;i++){final int channel=i;new Thread(()->receive(channel),"ivnc-hp-udp-"+i).start();}
        events.event("status","High Performance UDP channels ready");
    }
    static long now(){return System.nanoTime()/1000000;}
    /** Called only for metadata rectangles; no packet/key bytes enter the diagnostic callback. */
    void message(int encoding,byte[] body){
        try{synchronized(state){
            if(encoding==1110){if(body.length<16)throw new IllegalArgumentException("HP message 1");newOffer();}
            else if(body.length>=20&&HpWire.u16(body,0)==1){ports[0]=HpWire.u16(body,8);ports[1]=HpWire.u16(body,14);if(ports[0]<1||ports[1]<1)throw new IllegalArgumentException("HP port");if(offer!=null)newOffer();}
            else {if(offer==null)throw new IllegalArgumentException("HP unsolicited answer");answer=HpOffer.answer(body);incoming=new HpSrtp[2];outgoing=new HpSrtp[2];for(int i=0;i<2;i++){incoming[i]=HpSrtp.from(offer.keys[i],true);outgoing[i]=HpSrtp.from(offer.keys[i],false);}assembler=new HpVideo(answer.videoSsrc(),answer.stripes(),this::picture);started=lastPicture=lastPacket=now();events.event("size",answer.width()+","+answer.height());events.event("status","High Performance waiting for HEVC pictures");}
        }}catch(Exception error){fail("High Performance negotiation failed; select Standard to reconnect");}
    }
    private void newOffer(){
        if(now()-recoveryWindow>30000){recoveryWindow=now();recoveries=0;}
        if(offer!=null&&recoveries++>=3){fail("High Performance recovery limit reached; select Standard to reconnect");return;}
        resetCrypto();if(offer!=null)offer.close();offer=new HpOffer();answer=null;assembler=null;queue.clear();
        Arrays.fill(highest,-1);Arrays.fill(lsr,0);Arrays.fill(senderAt,0);clearControl();control.offer(offer.build());signal();started=lastPicture=now();events.event("status","High Performance encrypted media offer ready");
    }
    /** Native TCP loop sends offers only after its encrypted record transition completes. */
    byte[] poll(){if(failed.get())throw new IllegalStateException("HP media failed");return control.poll();}
    private void receive(int channel){byte[] buffer=new byte[2049];try{while(running){DatagramPacket packet=new DatagramPacket(buffer,buffer.length);sockets[channel].receive(packet);
        if(!peer.equals(packet.getAddress())||packet.getLength()>2048)continue;
        if(!queue.offer(new Datagram(channel,Arrays.copyOf(buffer,packet.getLength()),System.nanoTime()))){fail("High Performance receive queue exhausted; reconnect");return;}signal();
    }}catch(Exception error){if(running)fail("High Performance UDP receive failed");}}
    private void pump(){
        try{while(running&&!failed.get()){
            synchronized(state){Datagram packet=answer==null?null:queue.poll();
                if(answer!=null){try{ensureDecoder();int count=0;while(packet!=null){accept(packet);if(++count>=64)break;packet=queue.poll();}
                    long time=now();assembler.tick(time);if(time-lastPost>=8){long begin=System.nanoTime();int rendered;if(hardwareRequested){try{if(hardware!=null){hardware.pump();int completed=hardware.takeDecoded();sampleDecoded+=completed;if(completed>0)hardwareProgress=now();flushHardware();if(now()-hardwareProgress>3000)throw new IllegalStateException("Hardware output stalled");}rendered=hardware!=null&&hardware.present()?0x10000:0;}catch(RuntimeException|LinkageError e){throw new HardwareFailure(e);}}else rendered=NativeVideo.present(decoder);presentNs+=System.nanoTime()-begin;presentCalls++;lastPost=time;if(rendered<0)throw new IllegalStateException("HP presentation");if((rendered&0x10000)!=0){posts++;if(firstPost||posts%30==0){firstPost=false;events.event("frames",Long.toString(posts));}if(fallbackPending){fallbackPending=false;events.event("status","HPSS recovered with FFmpeg");}}}
                    feedback(time);
                    if(time-lastPicture>3000){if(hardwareRequested)throw new HardwareFailure(new IllegalStateException("Hardware stalled"));newOffer();events.event("status","High Performance stalled; restarting media");}
                    }catch(HardwareFailure failure){hardwareRequested=false;hardwareBlocked=true;fallbackPending=true;closeHardware();decoderFormat=null;events.event("status","Experimental hardware decode failed; restarting HPSS with FFmpeg");newOffer();}
                }else if(now()-started>8000)fail("High Performance negotiation timed out; select Standard to reconnect");
            }
            // Sleep longer when idle; packet arrival wakes the worker immediately.
            if(queue.isEmpty())wake.tryAcquire(hardwareRequested?2:8,java.util.concurrent.TimeUnit.MILLISECONDS);
            else if(answer==null)wake.tryAcquire(8,java.util.concurrent.TimeUnit.MILLISECONDS);
            wake.drainPermits();
        }}catch(InterruptedException ignored){}catch(Throwable error){if(running)fail("High Performance media decode failed; select Standard to reconnect");}
        finally{synchronized(state){closeHardware();if(decoder!=0)NativeVideo.destroy(decoder);decoder=0;resetCrypto();if(offer!=null)offer.close();queue.clear();}}
    }
    private HpOffer.Answer decoderFormat;
    private void ensureDecoder(){if(answer==decoderFormat)return;closeHardware();if(hardwareRequested){parameters=new HevcParameters();hardwareProgress=now();firstPost=true;decoderFormat=answer;return;}if(decoder!=0)NativeVideo.destroy(decoder);decoder=NativeVideo.create(answer.width(),answer.height(),answer.stripes());if(decoder==0)throw new IllegalStateException("HP decoder allocation");NativeVideo.surface(decoder,surface);firstPost=true;decoderFormat=answer;}
    private void accept(Datagram datagram)throws Exception{
        queueWaitNs+=System.nanoTime()-datagram.receivedNs();queueSamples++;queuePeak=Math.max(queuePeak,queue.size()+1);int channel=datagram.channel();byte[] bytes=datagram.bytes();if(bytes.length<2)return;
        if((bytes[1]&255)>=192&&(bytes[1]&255)<=223){byte[] plain=incoming[channel].rtcp(bytes);if(plain==null){authFailures++;return;}if(plain.length>=16&&(plain[1]&255)==200){lsr[channel]=HpWire.u32(plain,10);senderAt[channel]=now();}return;}
        HpSrtp.Rtp rtp=incoming[channel].rtp(bytes);if(rtp==null){authFailures++;return;}lastPacket=now();
        if(channel==0){highest[0]=Math.max(highest[0],HpSrtp.extend(highest[0],rtp.seq()));return;}
        if(rtp.payloadType()!=100)throw new IllegalArgumentException("HP unsupported video payload");packets++;if(rtp.ssrc()==answer.videoSsrc())highest[1]=Math.max(highest[1],HpSrtp.extend(highest[1],rtp.seq()));assembler.push(rtp,now());
    }
    private void picture(HpVideo.Picture picture){
        if(hardwareRequested){try{hardwarePicture(picture);}catch(Exception|LinkageError e){throw new HardwareFailure(e);}return;}
        long begin=System.nanoTime();int decoded=NativeVideo.decodeOnly(decoder,picture.data(),picture.don(),picture.stripe());decodeNs+=System.nanoTime()-begin;decodeCalls++;if(decoded>=0)sampleDecoded+=decoded&0xffff;if(decoded<0)throw new IllegalStateException("HP HEVC stripe");pictures++;lastPicture=now();
        try{send(1,HpFeedback.ack(offer.ssrc[1],picture.don()));}catch(Exception error){throw new IllegalStateException("HP acknowledgement");}
    }
    private void closeHardware(){
        if(hardware!=null){try{hardware.close();}catch(RuntimeException|LinkageError ignored){}hardware=null;}
        hardwareQueue.clear();hardwareBytes=0;parameters=null;
    }
    private void hardwarePicture(HpVideo.Picture picture)throws Exception{
        boolean changed=parameters.accept(picture.data());
        if(hardware!=null&&changed)throw new IllegalStateException("HEVC parameters changed");
        if(hardware==null){
            if(!parameters.ready()||!picture.key())throw new IllegalStateException("Missing initial HEVC configuration");
            hardware=new HardwareDesktop(surface,answer.width(),answer.height(),answer.stripes(),parameters);
        }
        if(hardwareQueue.size()>=64||hardwareBytes+picture.data().length>16777216)throw new IllegalStateException("Hardware queue capacity");
        hardwareQueue.add(picture);hardwareBytes+=picture.data().length;flushHardware();
    }
    private void flushHardware(){
        while(!hardwareQueue.isEmpty()){
            HpVideo.Picture p=hardwareQueue.peek();long begin=System.nanoTime();
            boolean accepted=hardware.submit(p);decodeNs+=System.nanoTime()-begin;decodeCalls++;
            if(!accepted)return;
            hardwareQueue.remove();hardwareBytes-=p.data().length;pictures++;lastPicture=now();
            try{send(1,HpFeedback.ack(offer.ssrc[1],p.don()));}catch(Exception e){throw new HardwareFailure(e);}
        }
    }
    private void feedback(long time)throws Exception{
        if(time-lastRate>=50){lastRate=time;send(1,HpFeedback.rate(offer.ssrc[1],pictures,time-lastPacket,packets));}
        if(time-lastReport>=1000){lastReport=time;for(int i=0;i<2;i++)if(highest[i]>=0)send(i,HpFeedback.report(offer.ssrc[i],i==0?answer.audioSsrc():answer.videoSsrc(),highest[i],lsr[i],senderAt[i]==0?0:(time-senderAt[i])*65536/1000));
            long elapsed=Math.max(1,time-sampleAt);
            events.event("metrics",String.format(java.util.Locale.ROOT,"hp_post_fps=%.1f hp_stripes_s=%.1f hp_decoded_stripes_s=%.1f hp_decode_ms=%.2f hp_present_ms=%.2f hp_queue_wait_ms=%.2f hp_queue_peak=%d hp_backend=%s",1000.0*(posts-samplePosts)/elapsed,1000.0*(pictures-samplePictures)/elapsed,1000.0*sampleDecoded/elapsed,decodeNs/1000000.0/Math.max(1,decodeCalls),presentNs/1000000.0/Math.max(1,presentCalls),queueWaitNs/1000000.0/Math.max(1,queueSamples),queuePeak,hardwareRequested?(hardware==null?"initializing":"MediaCodec"):"FFmpeg"));
            sampleAt=time;samplePosts=posts;samplePictures=pictures;sampleDecoded=decodeNs=presentNs=presentCalls=decodeCalls=queueWaitNs=queueSamples=queuePeak=0;
            events.event("metrics","hp_posts="+posts+" hp_pictures="+pictures+" hp_packets="+packets+" hp_auth_rejects="+authFailures+" hp_queue="+queue.size());}
    }
    private void send(int channel,byte[] plain)throws Exception{byte[] bytes=outgoing[channel].protectRtcp(plain);sockets[channel].send(new DatagramPacket(bytes,bytes.length,peer,ports[channel]));}
    private void clearControl(){byte[] bytes;while((bytes=control.poll())!=null)Arrays.fill(bytes,(byte)0);}
    private void resetCrypto(){if(incoming!=null)for(HpSrtp context:incoming)if(context!=null)context.close();if(outgoing!=null)for(HpSrtp context:outgoing)if(context!=null)context.close();incoming=outgoing=null;}
    private void fail(String message){if(failed.compareAndSet(false,true))events.event("error",message);}
    @Override public void close(){running=false;for(DatagramSocket socket:sockets)socket.close();worker.interrupt();try{worker.join(5000);}catch(InterruptedException ignored){}clearControl();}
}
