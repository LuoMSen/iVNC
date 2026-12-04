package dev.ivnc.nativeclient;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.view.Surface;
import java.nio.ByteBuffer;
import java.util.HashMap;

/** Experimental worker-confined HEVC stripe decoder. Not wired into production.
 * Output Surface must belong to a stripe compositor, never the desktop Surface.
 * A caller must supply verified coded stripe dimensions and complete Annex-B CSD.
 */
final class HardwareStripeDecoder implements AutoCloseable {
    interface Output {void stripeReady(int stripe,long timestampUs);}
    private final MediaCodec codec;
    private final int codedWidth,codedHeight;
    private final HashMap<Long,Integer> pending=new HashMap<>();
    private final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
    private long sequence;
    private boolean closed;
    HardwareStripeDecoder(int width,int height,byte[] csd,Surface stripeSurface)throws Exception{
        if(width<1||height<1||width>4096||height>4096||csd==null||csd.length==0||stripeSurface==null||!stripeSurface.isValid())throw new IllegalArgumentException("Invalid stripe format");
        codedWidth=width;codedHeight=height;
        MediaFormat format=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC,width,height);
        format.setByteBuffer("csd-0",ByteBuffer.wrap(csd));
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,4194304);
        String name=null;
        for(MediaCodecInfo candidate:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()){
            if(candidate.isEncoder()||!candidate.isHardwareAccelerated())continue;
            try{MediaCodecInfo.CodecCapabilities caps=candidate.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_HEVC);
                if(!caps.isFormatSupported(format))continue;
                if(caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency))format.setInteger(MediaFormat.KEY_LOW_LATENCY,1);
                name=candidate.getName();break;
            }catch(IllegalArgumentException ignored){}
        }
        if(name==null)throw new IllegalStateException("No compatible hardware HEVC decoder");
        codec=MediaCodec.createByCodecName(name);
        try{codec.configure(format,stripeSurface,null,0);codec.start();}
        catch(RuntimeException e){codec.release();throw e;}
    }
    /** False means backpressure; caller must retain the picture and retry, not drop it. */
    boolean submit(byte[] annexB,int stripe){
        if(closed||stripe<0||stripe>=64||annexB.length<1||annexB.length>4194304)throw new IllegalArgumentException("Invalid stripe");
        if(pending.size()>=128)return false;
        int index=codec.dequeueInputBuffer(0);if(index<0)return false;
        ByteBuffer buffer=codec.getInputBuffer(index);
        if(buffer==null||buffer.capacity()<annexB.length)throw new IllegalStateException("HEVC input capacity");
        buffer.clear();buffer.put(annexB);long pts=++sequence;
        pending.put(pts,stripe);codec.queueInputBuffer(index,0,annexB.length,pts,0);return true;
    }
    /** Release at most one output per call; compositor must latch it before the next release. */
    boolean drainOne(Output output){
        if(closed)return false;
        int index=codec.dequeueOutputBuffer(info,0);
        if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
            MediaFormat actual=codec.getOutputFormat();
            int w=actual.getInteger(MediaFormat.KEY_WIDTH),h=actual.getInteger(MediaFormat.KEY_HEIGHT);
            if(w<1||h<1||w>codedWidth||h>codedHeight)throw new IllegalStateException("Unexpected HEVC output dimensions");
            return false;
        }
        if(index<0)return false;
        if((info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)!=0){codec.releaseOutputBuffer(index,false);return false;}
        Integer stripe=pending.remove(info.presentationTimeUs);
        if(stripe==null){codec.releaseOutputBuffer(index,false);throw new IllegalStateException("Unknown HEVC output timestamp");}
        codec.releaseOutputBuffer(index,info.presentationTimeUs*1000L);output.stripeReady(stripe,info.presentationTimeUs);return true;
    }
    @Override public void close(){if(closed)return;closed=true;pending.clear();try{codec.stop();}finally{codec.release();}}
}
