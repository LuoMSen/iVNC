package dev.ivnc.nativeclient

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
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

class MacLinkHome(context: Context, private val action: (String) -> Unit, private val save: (Int, Int, Int, Boolean, Boolean) -> Unit) {
    val view = ComposeView(context)
    private val zh = context.resources.configuration.locales[0].language == "zh"
    private fun tr(en: String, cn: String) = if (zh) cn else en
    private var device by mutableStateOf("")
    private var message by mutableStateOf("")
    private var hasDevice by mutableStateOf(false)
    private var settings by mutableStateOf(false)
    private var editing by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var padW by mutableIntStateOf(0); private var padH by mutableIntStateOf(0); private var remoteW by mutableIntStateOf(0); private var remoteH by mutableIntStateOf(0)
    private var baseW by mutableIntStateOf(1920); private var baseH by mutableIntStateOf(1080)
    private var scale by mutableFloatStateOf(100f)
    fun setDisplayBases(pw:Int,ph:Int,rw:Int,rh:Int){padW=pw;padH=ph;remoteW=rw;remoteH=rh}
    private fun base(w:Int,h:Int){baseW=w;baseH=h;scale=100f;draftW=w.toString();draftH=h.toString();error=false}
    private var address by mutableStateOf("")
    private var port by mutableStateOf("5900")
    private var username by mutableStateOf("")
    private var secret by mutableStateOf("")
    private var mode by mutableIntStateOf(0)
    private var rememberLogin by mutableStateOf(true)
    private var storedSecret by mutableStateOf(false)
    private var editorError by mutableStateOf("")
    var submitDevice: ((String,String,String,String,Int,Boolean)->Boolean)? = null
    fun openEditor(host:String,port:String,user:String,mode:Int,remember:Boolean,stored:Boolean) {
        address=host;this.port=port;username=user;this.mode=mode;rememberLogin=remember;storedSecret=stored;secret="";editorError="";settings=false;editing=true
    }
    fun setConnecting(value:Boolean){busy=value;if(value){editing=false;settings=false;secret=""}}
    fun closeEditor(){editing=false;secret="";editorError=""}
    fun isEditing()=editing
    
    private var draftW by mutableStateOf("1920")
    private var draftH by mutableStateOf("1080")
    private var hz by mutableIntStateOf(60)
    private var hud by mutableStateOf(true)
    private var retina by mutableStateOf(false)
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
                    Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                        Column(Modifier.widthIn(max = 900.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(if(editing) tr("Device configuration","设备配置") else if(settings) tr("Display & performance","显示与性能") else "MacLink", fontSize = 25.sp)
                                TextButton(enabled=!busy,onClick = { if(editing) {closeEditor();action("cancel-edit")} else if(settings) {settings=false;action("cancel-settings")} else action("settings") }) { Text(if(editing||settings) tr("Back","返回") else tr("Settings","设置")) }
                            }
                            if(busy) Connecting() else if(editing) Editor() else if(settings) Settings() else Home()
                        }
                    }
                }
            }
        }
    }
    fun update(device: String, message: String, hasDevice: Boolean) { this.device=device; this.message=message; this.hasDevice=hasDevice }
    fun openSettings(w: Int,h: Int,rate: Int,enabled: Boolean,hiDpi:Boolean) { base(w,h);hz=rate;hud=enabled;retina=hiDpi;error=false;editing=false;secret="";settings=true }
    fun back(): Boolean { if(busy){action("cancel-connect");return true};if(editing){closeEditor();action("cancel-edit");return true};if(!settings)return false;settings=false;action("cancel-settings");return true }
    @Composable private fun Connecting(){
        Surface(shape=RoundedCornerShape(22.dp),color=card){
            Column(Modifier.fillMaxWidth().padding(28.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(20.dp)){
                CircularProgressIndicator(color=accent)
                Text(tr("Connecting to Mac","正在连接 Mac"),fontSize=22.sp)
                Text(message.ifEmpty{tr("Waiting for the first frame","等待首帧画面")},color=muted)
                OutlinedButton(onClick={action("cancel-connect")},modifier=Modifier.fillMaxWidth()){Text(tr("Cancel connection","取消连接"))}
            }
        }
    }
    @Composable private fun Editor(){
        Surface(shape=RoundedCornerShape(22.dp),color=card){
            Column(Modifier.fillMaxWidth().padding(24.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                OutlinedTextField(address,{address=it},label={Text(tr("Host address","主机地址"))},singleLine=true,modifier=Modifier.fillMaxWidth())
                OutlinedTextField(port,{port=it},label={Text(tr("Port","端口"))},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),modifier=Modifier.fillMaxWidth())
                OutlinedTextField(username,{username=it},label={Text(tr("Username","用户名"))},singleLine=true,modifier=Modifier.fillMaxWidth())
                OutlinedTextField(secret,{secret=it},label={Text(tr("Password","密码"))},placeholder={if(storedSecret)Text(tr("Saved password","已保存密码"))},visualTransformation=androidx.compose.ui.text.input.PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password),singleLine=true,modifier=Modifier.fillMaxWidth())
                Text(tr("Screen sharing mode","屏幕共享模式"),fontSize=20.sp)
                listOf("HPSS",tr("Standard","标准"),tr("Compatibility","兼容")).forEachIndexed{i,label->
                    Row(verticalAlignment=Alignment.CenterVertically){RadioButton(selected=mode==i,onClick={mode=i});Text(label)}
                }
                Row(verticalAlignment=Alignment.CenterVertically){Checkbox(checked=rememberLogin,onCheckedChange={rememberLogin=it});Text(tr("Remember credentials","记住登录凭据"))}
                if(editorError.isNotEmpty())Text(editorError,color=Color(0xffff8585))
                Button(onClick={
                    if(submitDevice?.invoke(address,port,username,secret,mode,rememberLogin)==true){closeEditor()}
                    else editorError=tr("Check address, port and credentials","请检查地址、端口及登录凭据")
                },modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),shape=RoundedCornerShape(12.dp)){Text(tr("Connect","连接"))}
                if(storedSecret)TextButton(onClick={action("forget")}){Text(tr("Forget saved credentials","删除保存凭据"),color=Color(0xffff8585))}
            }
        }
    }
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
    private fun recommendedPixels(): Pair<Int,Int> {
        val w=maxOf(padW,padH);val h=minOf(padW,padH)
        if(w<640||h<480)return 2880 to 1920
        val factor=minOf(1.0,3840.0/w,2160.0/h,kotlin.math.sqrt(8388608.0/(w.toDouble()*h)))
        return ((w*factor/2).toInt()*2) to ((h*factor/2).toInt()*2)
    }
    @Composable private fun RetinaSize(w:Int,h:Int,label:String,index:Int,modifier:Modifier){
        val selected=draftW==(w*2).toString()&&draftH==(h*2).toString()
        val shape=RoundedCornerShape(12.dp)
        Column(modifier.border(2.dp,if(selected)accent else muted.copy(alpha=.35f),shape).clickable{base(w*2,h*2)}.padding(8.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(6.dp)){
            Canvas(Modifier.fillMaxWidth().aspectRatio(1.5f)){
                val x=size.width;val y=size.height
                drawRoundRect(Color(0xff526b8d),cornerRadius=androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()))
                drawRect(Color(0xffc5d5e7),size=androidx.compose.ui.geometry.Size(x,y*.09f))
                val f=1f-index*.13f
                drawRect(Color(0xffedf1f7),topLeft=androidx.compose.ui.geometry.Offset(x*.12f,y*.2f),size=androidx.compose.ui.geometry.Size(x*.72f*f,y*.58f*f))
                repeat(4){line->drawRect(Color(0xff8494a8),topLeft=androidx.compose.ui.geometry.Offset(x*.17f,y*(.27f+line*.09f*f)),size=androidx.compose.ui.geometry.Size(x*.48f*f,y*.035f*f))}
            }
            Text(label,fontSize=12.sp,color=if(selected)Color(0xff83b5ff) else muted)
            Text("$w × $h",fontSize=12.sp)
        }
    }
    @Composable private fun Settings() {
        Surface(shape=RoundedCornerShape(22.dp),color=card) {
            Column(Modifier.fillMaxWidth().padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
                Text(tr("Virtual display","虚拟显示器"),fontSize=20.sp)
                Text(tr("Applies to next connection","下次连接生效"),color=muted)
                Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("Retina / HiDPI 2×");Text(tr("High-density 2× rendering","高密度 2× 渲染"),color=muted)};Switch(checked=retina,onCheckedChange={retina=it;error=false})}
                if(retina){
                    Text(tr("Interface size · 2× rendering","界面大小 · 2× 渲染"),fontSize=18.sp)
                    val sizes=listOf(960 to 640,1200 to 800,1440 to 960,1560 to 1040)
                    val labels=listOf(tr("Larger","较大文字"),tr("Medium","适中文字"),tr("Balanced","平衡"),tr("More space","更多空间"))
                    BoxWithConstraints(Modifier.fillMaxWidth()){
                        val columns=if(maxWidth<460.dp)2 else 4
                        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                            sizes.indices.chunked(columns).forEach{group->
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                    group.forEach{i->RetinaSize(sizes[i].first,sizes[i].second,labels[i],i,Modifier.weight(1f))}
                                }
                            }
                        }
                    }
                    val recommended=recommendedPixels()
                    OutlinedButton(onClick={base(recommended.first,recommended.second)},modifier=Modifier.fillMaxWidth()){
                        Text(tr("Recommended for this Pad","本机推荐")+" · ${recommended.first} × ${recommended.second} px")
                    }
                    Text(tr("Requested render pixels","请求渲染像素")+" · $draftW × $draftH")
                    Text(tr("Requested logical size","请求逻辑尺寸")+" · "+(draftW.toIntOrNull()?.div(2)?:0)+" × "+(draftH.toIntOrNull()?.div(2)?:0))
                    Text(tr("Larger UI uses fewer pixels at fixed 2×; arbitrary macOS scaling is not verified.","固定 2× 模式下较大界面仍会减少渲染像素；尚未验证 macOS 任意比例缩放。"),color=muted)
                }
                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                    listOf(1920 to 1080,1920 to 1280,2560 to 1600).forEachIndexed { i,p ->
                        FilterChip(selected=draftW==p.first.toString()&&draftH==p.second.toString(),onClick={base(p.first,p.second)},label={Text(listOf("16:9","3:2","16:10")[i])},modifier=Modifier.weight(1f))
                    }
                }
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(draftW,{draftW=it;error=false},label={Text(tr("Pixel width","像素宽度"))},modifier=Modifier.weight(1f),singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
                    OutlinedTextField(draftH,{draftH=it;error=false},label={Text(tr("Pixel height","像素高度"))},modifier=Modifier.weight(1f),singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
                }
                if(!retina&&padW>0&&padH>0) OutlinedButton(onClick={base(padW,padH)},modifier=Modifier.fillMaxWidth()){Text(tr("Pad screen","本机屏幕")+" · $padW × $padH")}
                if(!retina&&remoteW>0&&remoteH>0) OutlinedButton(onClick={base(remoteW,remoteH)},modifier=Modifier.fillMaxWidth()){Text(tr("Remote desktop","远程桌面")+" · $remoteW × $remoteH")}
                if(!retina) OutlinedButton(onClick={val w=draftW.toIntOrNull();val h=draftH.toIntOrNull();if(w!=null&&h!=null&&w in 640..4096&&h in 480..4096&&w.toLong()*h<=8388608L)base(w,h) else error=true},modifier=Modifier.fillMaxWidth()){Text(tr("Use entered size as base","使用输入尺寸作为缩放基准"))}
                if(!retina){Text(tr("Pixel resolution scale","渲染像素缩放")+" · "+scale.toInt()+"%")
                Slider(value=scale,onValueChange={scale=it;draftW=(kotlin.math.round(baseW*it/200f).toInt()*2).toString();draftH=(kotlin.math.round(baseH*it/200f).toInt()*2).toString();error=false},valueRange=50f..200f)}
                TextButton(onClick={base(1920,1080);hz=60;retina=false}){Text(tr("Restore defaults","恢复默认"))}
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
            if(w==null||h==null||w !in 640..4096||h !in 480..4096||w.toLong()*h>8388608L||(retina&&(w%2!=0||h%2!=0||w>3840||h>2160)))error=true
            else {settings=false;save(w,h,hz,hud,retina)}
        },modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),shape=RoundedCornerShape(12.dp)){Text(tr("Save settings","保存设置"))}
    }
}
