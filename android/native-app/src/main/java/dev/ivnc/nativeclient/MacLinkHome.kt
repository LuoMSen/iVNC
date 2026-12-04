package dev.ivnc.nativeclient

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MacLinkHome(context: Context, private val action: (String) -> Unit, private val save: (Int, Int, Int, Boolean) -> Unit) {
    val view = ComposeView(context)
    private val zh = context.resources.configuration.locales[0].language == "zh"
    private fun tr(en: String, cn: String) = if (zh) cn else en
    private var device by mutableStateOf("")
    private var message by mutableStateOf("")
    private var hasDevice by mutableStateOf(false)
    private var settings by mutableStateOf(false)
    private var draftW by mutableStateOf("1920")
    private var draftH by mutableStateOf("1080")
    private var hz by mutableIntStateOf(60)
    private var hud by mutableStateOf(true)
    private var error by mutableStateOf(false)
    private val bg = Color(0xff101216)
    private val card = Color(0xff20242c)
    private val accent = Color(0xff3679e8)
    private val muted = Color(0xff9ca8ba)
    init {
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = accent, background = bg, surface = card, onSurface = Color(0xffedf1f7))) {
                Surface(Modifier.fillMaxSize(), color = bg) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                        Column(Modifier.widthIn(max = 900.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(if(settings) tr("Display & performance","显示与性能") else "MacLink", fontSize = 25.sp)
                                TextButton(onClick = { if(settings) settings=false else action("settings") }) { Text(if(settings) tr("Back","返回") else tr("Settings","设置")) }
                            }
                            if(settings) Settings() else Home()
                        }
                    }
                }
            }
        }
    }
    fun update(device: String, message: String, hasDevice: Boolean) { this.device=device; this.message=message; this.hasDevice=hasDevice }
    fun openSettings(w: Int,h: Int,rate: Int,enabled: Boolean) { draftW=w.toString();draftH=h.toString();hz=rate;hud=enabled;error=false;settings=true }
    fun back(): Boolean { if(!settings)return false;settings=false;return true }
    @Composable private fun Home() {
        Text(tr("My devices","我的设备"), fontSize=20.sp)
        Text(tr("Local Mac screen sharing","局域网 · Mac 原生屏幕共享"),color=muted)
        Surface(shape=RoundedCornerShape(22.dp),color=card) {
            Column(Modifier.fillMaxWidth().padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Text(device.ifEmpty { tr("No saved Mac","尚未保存 Mac") },fontSize=20.sp)
                if(message.isNotEmpty()) Text(message,color=Color(0xffff8585))
                Button(onClick={action("connect")},modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),shape=RoundedCornerShape(12.dp)) { Text(if(hasDevice)tr("Connect","连接") else tr("Add Mac","添加 Mac")) }
                OutlinedButton(onClick={action("edit")},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),shape=RoundedCornerShape(12.dp)) { Text(tr("Edit device","编辑设备")) }
            }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick={action("devices")},modifier=Modifier.weight(1f).heightIn(min=48.dp)) { Text(tr("Saved Macs","已保存设备")) }
            OutlinedButton(onClick={action("discover")},modifier=Modifier.weight(1f).heightIn(min=48.dp)) { Text(tr("Discover Mac","发现 Mac")) }
        }
    }
    @Composable private fun Settings() {
        Surface(shape=RoundedCornerShape(22.dp),color=card) {
            Column(Modifier.fillMaxWidth().padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Text(tr("Virtual display","虚拟显示器"),fontSize=20.sp)
                Text(tr("Applies to next connection","下次连接生效"),color=muted)
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf(1920 to 1080,1920 to 1280,2560 to 1600).forEachIndexed { i,p ->
                        FilterChip(selected=draftW==p.first.toString()&&draftH==p.second.toString(),onClick={draftW=p.first.toString();draftH=p.second.toString()},label={Text(listOf("16:9","3:2","16:10")[i])},modifier=Modifier.weight(1f))
                    }
                }
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(draftW,{draftW=it;error=false},label={Text(tr("Width","宽度"))},modifier=Modifier.weight(1f),singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
                    OutlinedTextField(draftH,{draftH=it;error=false},label={Text(tr("Height","高度"))},modifier=Modifier.weight(1f),singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
                }
                Text(tr("Refresh rate","刷新率"),fontSize=20.sp)
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf(30,60,120).forEach { rate -> FilterChip(selected=hz==rate,onClick={hz=rate},label={Text("$rate Hz")},modifier=Modifier.weight(1f)) }
                }
                Text(tr("120 Hz is an experimental request.","120Hz 为实验性请求，不保证传输帧率。"),color=muted)
                if(error)Text(tr("Invalid resolution","分辨率超出支持范围"),color=Color(0xffff8585))
            }
        }
        Surface(shape=RoundedCornerShape(22.dp),color=card) {
            Row(Modifier.fillMaxWidth().padding(24.dp),verticalAlignment=Alignment.CenterVertically) {
                Column(Modifier.weight(1f)){Text(tr("Live performance HUD","实时性能 HUD"),fontSize=20.sp);Text("FFmpeg",color=muted)}
                Switch(checked=hud,onCheckedChange={hud=it})
            }
        }
        Button(onClick={
            val w=draftW.toIntOrNull();val h=draftH.toIntOrNull()
            if(w==null||h==null||w !in 640..4096||h !in 480..4096||w.toLong()*h>8388608L)error=true
            else {save(w,h,hz,hud);settings=false}
        },modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),shape=RoundedCornerShape(12.dp)){Text(tr("Save settings","保存设置"))}
    }
}
