package dev.ivnc.nativeclient;

import android.app.Activity;
import android.app.AlertDialog;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.ScrollView;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Displays local media measurements, never connection credentials. Main thread only. */
final class PerformancePanel {
    private final Activity activity;
    private final java.util.function.Consumer<String> saveReport;
    private final Map<String,String> values=new HashMap<>();
    private Map<String,String> completeSample=Map.of();
    private MacLinkPerformance dialog;
    private long sampledAt;
    private final PerformanceHistory history=new PerformanceHistory();
    private long batterySampledAt;
    private int batteryTenths=Integer.MIN_VALUE;
    private float displayHz,textureFps=Float.NaN;
    private boolean textureFpsAvailable;
    PerformancePanel(Activity activity,java.util.function.Consumer<String> saveReport){this.activity=activity;this.saveReport=saveReport;}
    private String tr(String en,String zh){return activity.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("zh")?zh:en;}
    void update(String metrics){
        if(!metrics.startsWith("hp_post_fps=")&&!metrics.startsWith("hp_posts=")&&!metrics.startsWith("hp_decode_p95_ms=")&&!metrics.startsWith("hp_post_gap_ms=")&&!metrics.startsWith("hp_decode_frame_estimate=")&&!metrics.startsWith("hp_queue_wait_max_ms=")&&!metrics.startsWith("hp_video_crypto_ms=")&&!metrics.startsWith("hp_stage_decode_wait_count=")&&!metrics.startsWith("hp_requested_hz="))return;
        if(metrics.startsWith("hp_post_fps=")||metrics.startsWith("hp_requested_hz="))values.clear();
        if(metrics.startsWith("hp_requested_hz="))completeSample=Map.of();
        for(String item:metrics.split(" ")){int eq=item.indexOf('=');if(eq>0)values.put(item.substring(0,eq),item.substring(eq+1));}
        sampledAt=android.os.SystemClock.elapsedRealtime();
        if(metrics.startsWith("hp_posts=")){
            completeSample=Map.copyOf(values);
            recordPressure(false);
        }
    }
    void localDisplay(float hz,float fps){
        displayHz=hz;
        textureFps=fps;
        textureFpsAvailable=Float.isFinite(fps);
    }
    HpOffer.DisplayRequest sessionRequest(){
        try{
            return new HpOffer.DisplayRequest(Integer.parseInt(values.get("hp_requested_w")),
                Integer.parseInt(values.get("hp_requested_h")),Integer.parseInt(values.get("hp_requested_hz")),
                "1".equals(values.get("hp_requested_hidpi")));
        }catch(IllegalArgumentException ignored){return null;}
    }
    private String requestedHz(HpOffer.DisplayRequest pending){
        String value=metric("hp_requested_hz","Hz");
        return !value.equals("—")||pending==null?value:pending.hz()+" Hz";
    }
    private String answerHz(){
        String value=metric("hp_answer_hz","Hz");
        return value.equals("—")?tr("Unknown","未知"):value;
    }
    private String androidHz(){return displayHz>0?String.format(Locale.ROOT,"%.1f Hz",displayHz):"—";}
    String textureRate(){return textureFpsAvailable?String.format(Locale.ROOT,"%.1f FPS",textureFps):"—";}
    String hud(int width,int height,HpOffer.DisplayRequest request,boolean hp){
        if(!hp)return "VNC · "+width+" × "+height+"\n"+tr("HPSS metrics unavailable","无 HPSS 性能指标");
        String backend="FFmpeg";
        return "HPSS · "+backend+(request!=null&&request.hiDpi()?"\n"+tr("HiDPI requested (unverified)","已请求 HiDPI（未确认）")+"\n"+tr("Requested logical size","请求逻辑尺寸")+"  "+request.logicalWidth()+" × "+request.logicalHeight()+"\n"+tr("Requested pixels","请求像素")+"  "+request.width()+" × "+request.height():"")+"\n"+tr("Desktop","桌面")+"  "+width+" × "+height+"\n"+tr("HPSS negotiated video","HPSS 协商视频")+"  "+metric("hp_answer_width","")+" × "+metric("hp_answer_height","")+"\n"+tr("Negotiated stripes","协商条带")+"  "+metric("hp_answer_stripes","")+"\n"+tr("Decoded stripe","解码条带")+"  "+geometry("hp_stripe")+"\n"+tr("Decoded composition","解码合成")+"  "+geometry("hp_composite")+"\n"+tr("Surface buffer","Surface 缓冲区")+"  "+geometry("hp_surface")+
            "\n"+tr("Requested refresh","请求刷新率")+"  "+requestedHz(request)+
            "\n"+tr("HPSS confirmed refresh","HPSS 确认刷新率")+"  "+answerHz()+
            "\n"+tr("Android display refresh","Android 屏幕刷新率")+"  "+androidHz()+
            "\n"+tr("Received FPS estimate","接收帧率估算")+"  "+metric("hp_rx_fps","FPS")+
            "\n"+tr("Surface posts","画面提交")+"  "+metric("hp_post_fps","FPS")+
            "\n"+tr("Decode call","解码调用")+"  "+metric("hp_decode_ms","ms")+
            "\n"+tr("Queue wait","队列等待")+"  "+metric("hp_queue_wait_ms","ms")+
            "\n"+tr("End-to-end","端到端延迟")+"  —\n"+tr("Audio packets / skipped","音频包 / 跳过")+"  "+metric("hp_audio_packets","")+" / "+metric("hp_audio_skipped","");
    }
    void reset(){values.clear();completeSample=Map.of();sampledAt=0;history.reset();localDisplay(0,Float.NaN);refresh();}
    boolean showing(){return dialog!=null&&dialog.showing();}
    void close(){if(dialog!=null)dialog.close();}
    void show(){
        if(showing())return;
        dialog=new MacLinkPerformance(activity,this::exportReport);refresh();
    }
    private void exportReport(){
        if(!hasSamples())return;
        try{
            saveReport.accept(PerformanceReport.create(activity,completeSample,displayHz,textureFps,batteryTemperature(),history));
        }catch(org.json.JSONException error){
            android.widget.Toast.makeText(activity,tr("Could not prepare the report","无法生成报告"),android.widget.Toast.LENGTH_SHORT).show();
        }
    }
    private boolean hasSamples(){return completeSample.containsKey("hp_post_fps");}
    private String metric(String key,String unit){String value=sampledAt==0||android.os.SystemClock.elapsedRealtime()-sampledAt>3000?null:values.get(key);return value==null||value.equals("na")?"—":value+(unit.isEmpty()?"":" "+unit);}
    private String localAudioBacklog(){
        if(!"1".equals(metric("hp_audio_output_alive","")))return "—";
        try{
            double ingress=Double.parseDouble(metric("hp_audio_net_wait_ms",""));
            double pcm=Double.parseDouble(metric("hp_audio_pcm_queue_ms",""));
            double device=Double.parseDouble(metric("hp_audio_device_pending_ms",""));
            return String.format(Locale.ROOT,"%.1f ms",ingress+pcm+device);
        }catch(NumberFormatException e){return "—";}
    }
    private String stage(String key,String en,String zh){
        String prefix="hp_stage_"+key;
        String count=metric(prefix+"_count","");
        if(count.equals("0")||count.equals("—"))return "";
        return tr(en,zh)+" · "+count+"\n"+
            metric(prefix+"_mean_ms","ms")+" / "+metric(prefix+"_max_ms","ms")+" / "+
            metric(prefix+"_p95_ms","ms")+" / "+metric(prefix+"_p99_ms","ms")+"\n\n";
    }
    private String renderer(){
        return switch(metric("hp_render_status","")){
            case "0" -> "CPU";
            case "1" -> tr("Waiting for OpenGL ES","等待 OpenGL ES 初始化");
            case "2" -> "OpenGL ES";
            case "3" -> tr("CPU · GPU failed","CPU · GPU 运行失败");
            case "4" -> tr("CPU · unsupported GPU input","CPU · GPU 输入格式不支持");
            case "5" -> tr("CPU · GPU support absent in build","CPU · 此版本未启用 GPU 支持");
            case "6" -> tr("CPU · EGL context or Surface failed","CPU · EGL 上下文或 Surface 失效");
            default -> "—";
        };
    }
    private String policyMode(){
        return switch(metric("hp_policy_mode","")){
            case "0" -> tr("Retina clarity","Retina 清晰度优先");
            case "1" -> tr("Stable 60","稳定 60");
            case "2" -> tr("High performance 120","高性能 120");
            case "3" -> tr("Automatic","自动");
            case "4" -> tr("Manual","手动");
            default -> "—";
        };
    }
    int localTargetHz(){
        try{return Integer.parseInt(metric("hp_submit_target_hz",""));}
        catch(NumberFormatException unavailable){return 0;}
    }
    private String policyReasons(){
        int reasons;
        try{reasons=Integer.parseInt(metric("hp_policy_reasons",""));}
        catch(NumberFormatException unavailable){return "—";}
        java.util.List<String> labels=new java.util.ArrayList<>();
        if((reasons&HpPerformancePolicy.BACKLOG)!=0)labels.add(tr("video queue","视频积压"));
        if((reasons&HpPerformancePolicy.DECODE)!=0)labels.add(tr("decode load","解码负载"));
        if((reasons&HpPerformancePolicy.AUDIO)!=0)labels.add(tr("audio pressure","音频压力"));
        if((reasons&HpPerformancePolicy.THERMAL)!=0)labels.add(tr("thermal pressure","热压力"));
        if((reasons&HpPerformancePolicy.JITTER)!=0)labels.add(tr("ingress jitter","接收抖动"));
        return labels.isEmpty()?tr("Normal","正常"):String.join(" · ",labels);
    }
    private String decoderThreads(){
        String requested=metric("hp_ffmpeg_threads_requested","");
        String configured=metric("hp_ffmpeg_threads","");
        String type=metric("hp_ffmpeg_thread_type","");
        String mode=switch(type){
            case "0" -> tr("Single-thread mode","单线程模式");
            case "2" -> tr("Slice threading","Slice 多线程");
            default -> type;
        };
        return ("0".equals(requested)?tr("Auto","自动"):requested)+" / "+configured+" · "+mode;
    }
    private String stageReport(){
        if(metric("hp_stage_decode_wait_count","").equals("—"))return "";
        return tr("Stage timing", "分阶段耗时")+"\n"+
            tr("Mean / max / P95 / P99, with sample counts","平均 / 最大 / P95 / P99，标题附样本数")+"\n\n"+
            stage("ingress_wait","Video UDP queue wait","视频 UDP 队列等待")+
            stage("rtp_crypto","RTP validation and decryption","RTP 验证与解密")+
            stage("assembly","Video stripe assembly","视频条带组装")+
            stage("decode_wait","Decode queue wait","解码队列等待")+
            stage("send","FFmpeg send_packet","FFmpeg 送包")+
            stage("receive","FFmpeg receive_frame","FFmpeg 取帧")+
            stage("convert","CPU YUV to RGBA","CPU YUV 转 RGBA")+
            stage("compose","CPU stripe bookkeeping and padded copy","CPU 条带合成与边界复制")+
            stage("desktop_copy","CPU dirty desktop copy","CPU 桌面脏区复制")+
            stage("window_copy","CPU copy to Surface","CPU 复制到 Surface")+
            stage("gpu_upload","GPU texture upload (CPU elapsed)","GPU 纹理上传（CPU 侧耗时）")+
            stage("gpu_compose","GPU shader and stripe composition (CPU elapsed)","GPU 着色器与条带合成（CPU 侧耗时）")+
            stage("gpu_execution","GPU upload and composition execution","GPU 上传与合成执行耗时")+
            stage("egl_swap","eglSwapBuffers call","eglSwapBuffers 调用")+
            stage("window_lock","ANativeWindow_lock call","ANativeWindow_lock 调用")+
            stage("window_post","ANativeWindow_unlockAndPost call","ANativeWindow_unlockAndPost 调用");
    }
    private String geometry(String key){String w=metric(key+"_w",""),h=metric(key+"_h","");return w.equals("0")||h.equals("0")||w.equals("—")||h.equals("—")?"—":w+" × "+h;}
    private String thermal(int status){
        return switch(status){
            case 0 -> tr("None","正常");
            case 1 -> tr("Light","轻度");
            case 2 -> tr("Moderate","中度");
            case 3 -> tr("Severe","严重");
            case 4 -> tr("Critical","临界");
            case 5 -> tr("Emergency","紧急");
            case 6 -> tr("Shutdown","即将关机");
            default -> "—";
        };
    }
    private int batteryTemperature(){
        long now=android.os.SystemClock.elapsedRealtime();
        if(batterySampledAt==0||now-batterySampledAt>=2000){
            android.content.Intent battery=activity.registerReceiver(null,
                new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
            batteryTenths=battery==null?Integer.MIN_VALUE:
                battery.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);
            batterySampledAt=now;
        }
        return batteryTenths;
    }
    private String battery(){
        int value=batteryTemperature();
        return value==Integer.MIN_VALUE?"—":String.format(Locale.ROOT,"%.1f °C",value/10.0);
    }
    void thermalChanged(){
        if(sampledAt!=0)recordPressure(true);
        refresh();
    }
    private void recordPressure(boolean thermalChange){
        history.add(ThermalMonitor.current(),batteryTemperature(),completeSample,thermalChange);
    }
    private String thermalCorrelation(){
        PerformanceHistory.Point sample=history.latest();
        if(sample==null)return "—";
        return tr("FPS / decode / oldest video queue","提交帧率 / 解码耗时 / 最旧视频队列")+"\n"+
            sampleValue(sample.postFps(),"FPS")+" / "+sampleValue(sample.decodeMs(),"ms")+" / "+sampleValue(sample.oldestVideoMs(),"ms");
    }
    private static String sampleValue(String value,String unit){return value==null||value.equals("na")?"—":value+" "+unit;}
    void refresh(){
        if(!showing())return;
        dialog.setExportEnabled(hasSamples());
        if(sampledAt==0){dialog.update(tr("Waiting for HPSS measurements. Standard VNC does not provide these metrics.","等待 HPSS 性能采样。普通 VNC 不提供这些指标。"));return;}
        dialog.update(tr("Active backend","实际解码后端")+"\n"+metric("hp_backend","")+"\n\n"+
            tr("Requested / HPSS confirmed refresh","请求 / HPSS 确认刷新率")+"\n"+requestedHz(null)+" / "+answerHz()+"\n\n"+
            tr("Android display refresh","Android 屏幕刷新率")+"\n"+androidHz()+"\n\n"+
            tr("Performance mode / local submission target","性能模式 / 本地提交目标")+"\n"+
            policyMode()+" / "+metric("hp_submit_target_hz","Hz")+" · "+policyReasons()+"\n\n"+
            tr("Threads requested for the next decoder","下次创建解码器的线程请求")+"\n"+
            ("0".equals(metric("hp_policy_threads_next",""))?tr("Auto","自动"):metric("hp_policy_threads_next",""))+"\n\n"+
            tr("Surface submissions","画面提交频率")+"\n"+metric("hp_post_fps","FPS")+"\n\n"+
            tr("Complete desktop compositions","完整桌面合成频率")+"\n"+metric("hp_composed_fps","FPS")+"\n\n"+
            tr("Renderer","渲染路径")+"\n"+renderer()+"\n\n"+
            tr("Allocated CPU desktop buffers","已分配 CPU 桌面缓冲")+"\n"+metric("hp_presentation_buffers","")+"\n\n"+
            tr("New TextureView buffers (presentation estimate)","TextureView 新缓冲率（呈现估算）")+"\n"+textureRate()+"\n\n"+
            tr("Physical video presentation FPS","实际屏幕视频呈现帧率")+"\n"+tr("Unknown","未知")+"\n\n"+
            tr("FFmpeg requested / configured threads","FFmpeg 请求 / 配置线程数")+"\n"+decoderThreads()+"\n\n"+
            tr("FFmpeg Slice capability / NEON detected (1=yes)","FFmpeg Slice 能力 / 检测到 NEON（1=是）")+"\n"+
            metric("hp_ffmpeg_slice_capable","")+" / "+metric("hp_ffmpeg_neon","")+"\n\n"+
            tr("Received frame estimate","接收帧率估算")+"\n"+metric("hp_rx_fps","FPS")+"\n\n"+
            tr("Decoded frame FPS estimate (output labels)","解码画面帧率估算（输出标签）")+"\n"+metric("hp_decode_frame_estimate","FPS")+"\n\n"+
            tr("Received / decoded stripes","接收 / 解码条带")+"\n"+metric("hp_stripes_s","/s")+" / "+metric("hp_decoded_stripes_s","/s")+"\n\n"+
            tr("RTP crypto / assembly per packet","每包 RTP 解密 / 组装")+"\n"+metric("hp_video_crypto_ms","ms")+" / "+metric("hp_video_assembly_ms","ms")+"\n\n"+
            tr("Mean decode call","平均解码调用")+"\n"+metric("hp_decode_ms","ms")+"\n\n"+
            tr("Mean successful presentation call","平均成功提交调用")+"\n"+metric("hp_present_ms","ms")+"\n\n"+
            tr("Decode P95 / P99 / max (stripe call)","解码 P95 / P99 / 最大值（条带调用）")+"\n"+metric("hp_decode_p95_ms","ms")+" / "+metric("hp_decode_p99_ms","ms")+" / "+metric("hp_decode_max_ms","ms")+"\n\n"+
            tr("Present P95 / P99 / max (successful call)","提交 P95 / P99 / 最大值（成功调用）")+"\n"+metric("hp_present_p95_ms","ms")+" / "+metric("hp_present_p99_ms","ms")+" / "+metric("hp_present_max_ms","ms")+"\n\n"+
            stageReport()+
            tr("Post interval mean / max","提交间隔平均 / 最大")+"\n"+metric("hp_post_gap_ms","ms")+" / "+metric("hp_post_gap_max_ms","ms")+"\n\n"+
            tr("Mean absolute deviation from requested interval","提交间隔相对请求周期的平均绝对偏差")+"\n"+metric("hp_post_jitter_ms","ms")+"\n\n"+
            tr("Mean / peak packet queue wait","平均 / 峰值队列等待")+"\n"+metric("hp_queue_wait_ms","ms")+" / "+metric("hp_queue_wait_max_ms","ms")+"\n\n"+
            tr("Observed queue peak","观测队列峰值")+"\n"+metric("hp_queue_peak","")+"\n\n"+
            tr("Audio packets / payload type","音频包 / 载荷类型")+"\n"+metric("hp_audio_packets","")+" / "+metric("hp_audio_pt","")+"\n\n"+
            tr("Audio reorder wait","音频乱序等待")+"\n"+metric("hp_audio_jitter_wait_ms"," ms")+"\n\n"+
            tr("Audio late / skipped / overflow","音频过期 / 跳过 / 溢出")+"\n"+metric("hp_audio_late","")+" / "+metric("hp_audio_skipped","")+" / "+metric("hp_audio_overflow","")+"\n\n"+
            tr("Decoded / written PCM bytes","解码 / 写入 PCM 字节")+"\n"+metric("hp_audio_pcm_bytes","")+" / "+metric("hp_audio_written_bytes","")+"\n\n"+
            tr("Audio sink stalls / restarts","音频播放停滞 / 重建")+"\n"+metric("hp_audio_sink_stalls","")+" / "+metric("hp_audio_sink_restarts","")+"\n\n"+
            tr("Audio video protection (1=active)","音频优先降载（1=启用）")+"\n"+metric("hp_audio_video_protection","")+"\n\n"+
            tr("PCM starvation polls","PCM 供给不足检测次数")+"\n"+metric("hp_audio_starvation_polls","")+"\n\n"+
            tr("PCM drops / underruns","PCM 丢弃 / 欠载")+"\n"+metric("hp_audio_pcm_drops","")+" / "+metric("hp_audio_underruns","")+"\n\n"+
            tr("Audio ingress mean / peak","音频接收排队平均 / 峰值")+"\n"+metric("hp_audio_net_wait_ms","ms")+" / "+metric("hp_audio_net_max_ms","ms")+"\n\n"+
            tr("Audio ingress drops","音频接收队列丢包")+"\n"+metric("hp_audio_net_drops","")+"\n\n"+
            tr("Video capacity / queued packets","视频缓存容量 / 排队包数")+"\n"+metric("hp_video_capacity_mb","MiB")+" / "+metric("hp_queue","")+" / "+metric("hp_video_queue_capacity","")+"\n\n"+
            tr("Oldest video ingress or decode task / warning target","最旧视频接收包或解码任务 / 警告目标")+"\n"+metric("hp_video_oldest_ms","ms")+" / "+metric("hp_video_delay_target_ms","ms")+"\n\n"+
            tr("Decode queue tasks / bytes / age / overflows","解码队列任务数 / 字节数 / 等待 / 溢出")+"\n"+metric("hp_decode_queue","")+" / "+metric("hp_decode_queue_bytes","B")+" / "+metric("hp_decode_queue_age_ms","ms")+" / "+metric("hp_decode_queue_overflows","")+"\n\n"+
            tr("Video catch-up / backlog recoveries","视频追帧状态 / 积压恢复次数")+"\n"+metric("hp_video_catchup","")+" / "+metric("hp_video_backlog_recoveries","")+"\n\n"+
            tr("Audio submitted / decoded units","音频输入 / 输出单元")+"\n"+metric("hp_audio_submitted","")+" / "+metric("hp_audio_decoded","")+"\n\n"+
            tr("Audio device pending / RTP clock","音频设备待播放 / RTP 时钟")+"\n"+metric("hp_audio_device_pending_ms","ms")+" / "+metric("hp_audio_clock_hz","Hz")+"\n\n"+
            tr("RTP cadence deviation (not device clock drift)","RTP 节奏偏差（非设备时钟漂移）")+"\n"+metric("hp_audio_cadence_ppm","ppm")+"\n\n"+
            tr("Local audio backlog estimate","本地音频积压估算")+"\n"+localAudioBacklog()+"\n\n"+
            tr("Audio silence compensation","音频静音补偿累计")+"\n"+metric("hp_audio_concealed_ms","ms")+"\n\n"+
            tr("A/V sync offset unavailable without a shared sender clock","缺少共同发送时钟，暂无法测量音画同步偏差")+"\n\n"+
            tr("Audio buffer / PCM queue","音频缓冲 / PCM 排队")+"\n"+metric("hp_audio_buffer_ms","ms")+" / "+metric("hp_audio_pcm_queue_ms","ms")+"\n\n"+
            tr("Actual UDP receive buffers audio / video","UDP 实际接收缓冲 音频 / 视频")+"\n"+metric("hp_udp_audio_rcvbuf","B")+" / "+metric("hp_udp_video_rcvbuf","B")+"\n\n"+
            tr("Video ingress drops / RTP gaps (estimate)","视频接收队列丢包 / RTP 缺包估算")+"\n"+metric("hp_queue_drops","")+" / "+metric("hp_rtp_missing_estimate","")+"\n\n"+
            tr("Audio decoder starts","音频解码器启动次数")+"\n"+metric("hp_audio_attempts","")+"\n\n"+
            tr("System thermal status / recent peak","系统热状态 / 近期最高等级")+"\n"+
            thermal(ThermalMonitor.current())+" / "+thermal(history.recentPeakThermal())+
            (ThermalMonitor.current()>=android.os.PowerManager.THERMAL_STATUS_MODERATE?
                "\n"+tr("Elevated thermal pressure may limit performance.","系统热压力升高，性能可能受限。"):"")+"\n\n"+
            tr("Thermal and media sample","热状态与媒体采样")+"\n"+thermalCorrelation()+"\n\n"+
            tr("Battery temperature","电池温度")+"\n"+battery()+"\n\n"+
            tr("Surface submissions are not physical display FPS. Decode calls include stripe conversion.","画面提交频率不等于屏幕实际帧率；解码调用包含条带转换。"));
    }
}
