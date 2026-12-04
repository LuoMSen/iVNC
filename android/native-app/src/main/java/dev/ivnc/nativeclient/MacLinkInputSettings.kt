package dev.ivnc.nativeclient

import androidx.activity.ComponentActivity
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

object MacLinkInputSettings {
    @JvmStatic fun show(activity:ComponentActivity,pointer:java.util.function.BiConsumer<Int,Boolean>, scrolling:java.util.function.IntConsumer){
        val prefs=activity.getSharedPreferences("viewer-input",0)
        if(activity.isFinishing||activity.isDestroyed)return
        val zh=activity.resources.configuration.locales[0].language=="zh"
        fun tr(en:String,cn:String)=if(zh)cn else en
        val host=androidx.activity.ComponentDialog(activity)
        val view=ComposeView(host.context)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        view.setContent{
            MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xff3679e8),surface=Color(0xff20242c))){
                var speed by remember{mutableFloatStateOf(prefs.getInt("pointer-speed",100).coerceIn(25,250).toFloat())}
                var scroll by remember{mutableFloatStateOf(prefs.getInt("scroll-speed",12).coerceIn(1,24).toFloat())}
                var accel by remember{mutableStateOf(prefs.getBoolean("pointer-acceleration",false))}
                Surface(shape=RoundedCornerShape(22.dp)){
                    Column(Modifier.widthIn(max=480.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Text(tr("Input settings","输入设置"),fontSize=22.sp)
                        Text(tr("Pointer speed","指针速度")+" · "+speed.toInt()+"%")
                        Slider(speed,{speed=it},valueRange=25f..250f,steps=44)
                        Row(verticalAlignment=Alignment.CenterVertically){Text(tr("Pointer acceleration","指针加速度"),Modifier.weight(1f));Switch(accel,{accel=it})}
                        HorizontalDivider()
                        Text(tr("Scroll sensitivity","滚动灵敏度")+" · "+scroll.toInt()+"×")
                        Slider(scroll,{scroll=it},valueRange=1f..24f,steps=22)
                        Text(tr("Higher values scroll farther for the same gesture.","数值越大，相同手势滚动距离越远。"),color=Color(0xff9ca8ba))
                        TextButton(onClick={speed=100f;scroll=12f;accel=false}){Text(tr("Restore defaults","恢复默认"))}
                        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            OutlinedButton(onClick={host.dismiss()},modifier=Modifier.weight(1f)){Text(tr("Cancel","取消"))}
                            Button(onClick={val p=kotlin.math.round(speed).toInt();val s=kotlin.math.round(scroll).toInt();prefs.edit().putInt("pointer-speed",p).putBoolean("pointer-acceleration",accel).putInt("scroll-speed",s).apply();pointer.accept(p,accel);scrolling.accept(s);host.dismiss()},modifier=Modifier.weight(1f)){Text(tr("Save","保存"))}
                        }
                    }
                }
            }
        }
        val observer=object:DefaultLifecycleObserver{override fun onDestroy(owner:LifecycleOwner){host.dismiss()}}
        activity.lifecycle.addObserver(observer)
        host.setOnDismissListener{activity.lifecycle.removeObserver(observer)}
        host.setContentView(view)
        host.window?.setBackgroundDrawableResource(android.R.color.transparent)
        host.show()
        host.window?.setLayout(minOf((480*activity.resources.displayMetrics.density).toInt(),(activity.resources.displayMetrics.widthPixels-(32*activity.resources.displayMetrics.density).toInt()).coerceAtLeast(1)),-2)
    }
}
