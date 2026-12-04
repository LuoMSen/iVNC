package dev.ivnc.nativeclient

import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

object MacLinkMediaSettings {
    private fun show(activity:ComponentActivity, content:@Composable (ComponentDialog,(String,String)->String)->Unit){
        if(activity.isFinishing || activity.isDestroyed)return
        val host=ComponentDialog(activity)
        val zh=activity.resources.configuration.locales[0].language=="zh"
        val view=ComposeView(host.context)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        view.setContent{
            MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xff3679e8),surface=Color(0xff20242c))){
                Surface(shape=RoundedCornerShape(22.dp)){
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        content(host){en,cn->if(zh)cn else en}
                    }
                }
            }
        }
        host.setContentView(view)
        host.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val observer=object:DefaultLifecycleObserver{
            override fun onDestroy(owner:LifecycleOwner){host.dismiss()}
        }
        activity.lifecycle.addObserver(observer)
        host.setOnDismissListener{activity.lifecycle.removeObserver(observer)}
        host.show()
        val d=activity.resources.displayMetrics
        host.window?.setLayout(minOf((480*d.density).toInt(),(d.widthPixels-32*d.density).toInt().coerceAtLeast(1)),-2)
    }
    @JvmStatic fun buffers(activity:ComponentActivity)=show(activity){host,tr->
        val c=remember{MediaBufferSettings.current}
        var video by remember{mutableIntStateOf(c.videoMb())}
        var delay by remember{mutableIntStateOf(c.videoDelayMs())}
        var audio by remember{mutableIntStateOf(c.audioMs())}
        var adaptive by remember{mutableStateOf(c.adaptive())}
        var triple by remember{mutableStateOf(c.tripleBuffer())}
        var gpu by remember{mutableStateOf(c.gpu())}
        var threads by remember{mutableIntStateOf(c.decoderThreads())}
        var mode by remember{mutableStateOf(c.mode())}
        Text(tr("Media buffers","媒体缓存"),fontSize=22.sp)
        Text(tr("Performance mode","性能模式"))
        val modes=listOf(
            HpPerformancePolicy.Mode.CLARITY to tr("Retina clarity","Retina 清晰度优先"),
            HpPerformancePolicy.Mode.STABLE_60 to tr("Stable 60","稳定 60"),
            HpPerformancePolicy.Mode.HIGH_120 to tr("High performance 120","高性能 120"),
            HpPerformancePolicy.Mode.AUTO to tr("Automatic","自动"),
            HpPerformancePolicy.Mode.MANUAL to tr("Manual","手动")
        )
        modes.chunked(2).forEach{row->
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
                row.forEach{(choice,label)->
                    FilterChip(selected=mode==choice,onClick={mode=choice},label={Text(label)})
                }
            }
        }
        Text(tr("Stable 60 and High performance 120 request those remote refresh rates. All modes keep the selected pixel size.",
            "稳定 60 和高性能 120 会请求对应的远端刷新率。所有模式都保留所选像素尺寸。"),color=Color(0xff9ca8ba))
        val presets=listOf(Triple(8,50,200),Triple(16,100,500),Triple(32,250,1000))
        val labels=listOf(tr("Low latency","低延迟"),tr("Balanced","均衡"),tr("Stable","稳定"))
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            presets.forEachIndexed{i,p->
                FilterChip(modifier=Modifier.weight(1f),selected=video==p.first&&delay==p.second&&audio==p.third,onClick={video=p.first;delay=p.second;audio=p.third},label={Text(labels[i])})
            }
        }
        Text(tr("Video capacity","视频缓存容量")+" · "+video+" MiB")
        Slider(video.toFloat(),{video=it.roundToInt()},valueRange=4f..64f,steps=59)
        Text(tr("Video queue warning target","视频排队警告目标")+" · "+delay+" ms")
        Slider(delay.toFloat(),{delay=it.roundToInt()},valueRange=20f..500f)
        Text(tr("Audio capacity","音频缓存容量")+" · "+audio+" ms")
        Slider(audio.toFloat(),{audio=it.roundToInt()},valueRange=200f..2000f)
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(tr("Adaptive media buffering","自适应音视频缓冲"),Modifier.weight(1f))
            Switch(adaptive,{adaptive=it})
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(tr("Experimental CPU triple buffering","实验性 CPU 三缓冲"),Modifier.weight(1f))
            Switch(triple,{triple=it;if(it)gpu=false})
        }
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(tr("Experimental OpenGL ES renderer","实验性 OpenGL ES 渲染"),Modifier.weight(1f))
            Switch(gpu,{gpu=it;if(it)triple=false})
        }
        Text(tr("GPU rendering requires GPU support in the app build.","GPU 渲染需要安装启用了 GPU 支持的版本。"),color=Color(0xff9ca8ba))
        Text(tr("FFmpeg decoder threads","FFmpeg 解码线程数"))
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(6.dp)){
            (0..4).forEach{count->
                FilterChip(selected=threads==count,onClick={threads=count},
                    label={Text(if(count==0)tr("Auto","自动") else count.toString())})
            }
        }
        Text(tr("Capacity is not fixed playback delay. Changes apply on next connection.","容量不等于固定播放延迟，下次连接生效。"),color=Color(0xff9ca8ba))
        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
            OutlinedButton(onClick={host.dismiss()},modifier=Modifier.weight(1f)){Text(tr("Cancel","取消"))}
            Button(onClick={MediaBufferSettings.save(activity,MediaBufferSettings.Config(video,delay,audio,adaptive,triple,threads,gpu,mode));host.dismiss()},modifier=Modifier.weight(1f)){Text(tr("Save","保存"))}
        }
    }
    @JvmStatic fun audio(activity:ComponentActivity)=show(activity){host,tr->
        val prefs=remember{activity.getSharedPreferences("maclink-audio",0)}
        var volume by remember{mutableIntStateOf(prefs.getInt("volume",100).coerceIn(0,100))}
        var mute by remember{mutableStateOf(prefs.getBoolean("mute",false))}
        fun applyLive(){HpAudioOutput.settings(volume,mute)}
        fun persist(){prefs.edit().putInt("volume",volume).putBoolean("mute",mute).apply()}
        Text(tr("Remote audio","远程声音"),fontSize=22.sp)
        Row(verticalAlignment=Alignment.CenterVertically){
            Text(tr("Mute remote audio","远程声音静音"),Modifier.weight(1f))
            Switch(mute,{mute=it;applyLive();persist()})
        }
        Text(tr("Volume","音量")+" · "+volume+"%")
        Slider(volume.toFloat(),{volume=it.roundToInt();applyLive()},onValueChangeFinished={persist()},valueRange=0f..100f)
        Text(tr("Changes apply immediately.","设置立即生效。"),color=Color(0xff9ca8ba))
        Button(onClick={persist();host.dismiss()},modifier=Modifier.fillMaxWidth()){Text(tr("Close","关闭"))}
    }
}
