package dev.ivnc.nativeclient;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import java.util.Locale;

/** Advertised capabilities only: this does not instantiate or validate a decoder. */
final class HevcCapabilities {
    static String report(int width,int height,boolean zh){
        StringBuilder out=new StringBuilder();
        int count=0;
        try{
            for(MediaCodecInfo info:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()){
                if(info.isEncoder())continue;
                for(String type:info.getSupportedTypes()){
                    if(!MediaFormat.MIMETYPE_VIDEO_HEVC.equalsIgnoreCase(type))continue;
                    count++;
                    out.append(info.getName()).append("\n");
                    out.append(info.isHardwareAccelerated()?(zh?"硬件加速":"Hardware accelerated"):info.isSoftwareOnly()?(zh?"软件解码":"Software only"):(zh?"类型未知":"Unknown type")).append("\n");
                    try{
                        MediaCodecInfo.CodecCapabilities caps=info.getCapabilitiesForType(type);
                        MediaCodecInfo.VideoCapabilities video=caps.getVideoCapabilities();
                        out.append(zh?"低延迟支持: ":"Low latency: ").append(caps.isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)).append("\n");
                        if(video!=null){
                            out.append(zh?"尺寸范围: ":"Size ranges: ").append(video.getSupportedWidths()).append(" × ").append(video.getSupportedHeights()).append("\n");
                            out.append(zh?"尺寸对齐: ":"Alignment: ").append(video.getWidthAlignment()).append(" × ").append(video.getHeightAlignment()).append("\n");
                            if(width>0&&height>0){
                                out.append(width).append(" × ").append(height).append(" @ 60: ").append(video.areSizeAndRateSupported(width,height,60)).append("\n");
                            }
                        }
                        out.append(zh?"色彩格式: ":"Color formats: ");
                        for(int color:caps.colorFormats)out.append(String.format(Locale.ROOT,"0x%08x ",color));
                        out.append("\n").append(zh?"Profile / Level: ":"Profile / Level: ");
                        for(MediaCodecInfo.CodecProfileLevel p:caps.profileLevels)out.append(p.profile).append('/').append(p.level).append(' ');
                        out.append("\n");
                    }catch(RuntimeException e){out.append(zh?"能力查询失败":"Capability query failed").append("\n");}
                    out.append("\n");
                }
            }
        }catch(RuntimeException e){out.append(zh?"解码器枚举失败":"Decoder enumeration failed").append("\n");}
        if(count==0)out.append(zh?"未发现 HEVC 解码器":"No HEVC decoder found").append("\n");
        out.append(zh?"以上为系统声明能力，不代表 HPSS 条带兼容性或实测性能。当前仍使用 FFmpeg。":"Advertised capabilities only; HPSS stripe compatibility and performance are untested. FFmpeg remains active.");
        return out.toString();
    }
}
