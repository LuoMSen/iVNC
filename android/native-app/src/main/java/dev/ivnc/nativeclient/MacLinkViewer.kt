package dev.ivnc.nativeclient

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.function.Supplier
import java.util.function.Consumer
import java.util.function.IntSupplier

class MacLinkViewer(private val activity: Activity, private val root: FrameLayout,
    private val status: Supplier<String>, private val pipeline: Supplier<Boolean>,
    private val dragging: Supplier<Boolean>, private val direct: Supplier<Boolean>,
    private val reserved: IntSupplier, private val action: Consumer<String>) {
    private val bar=ComposeView(activity)
    private val panel=ComposeView(activity)
    private val reveal=android.widget.Button(activity)
    private var hidden=false
    private var collapsed by mutableStateOf(false)
    private var opened by mutableStateOf(false)
    private var revision by mutableIntStateOf(0)
    private val zh=activity.resources.configuration.locales[0].language=="zh"
    private fun tr(en:String,cn:String)=if(zh)cn else en
    private fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
    private val background=Color(0xee20242c)
    private val accent=Color(0xff3679e8)
    init {
        bar.tag="maclink-toolbar"
        panel.tag="maclink-control-panel"
        for(v in listOf(bar,panel))v.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        root.addView(panel,FrameLayout.LayoutParams(dp(340),dp(520),Gravity.END or Gravity.BOTTOM))
        panel.visibility=View.GONE
        root.addView(bar,FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        reveal.text="⌃";reveal.contentDescription=tr("Restore controls","恢复工具栏")
        reveal.alpha=.55f;reveal.minWidth=0;reveal.minimumWidth=0;reveal.setPadding(0,0,0,0)
        root.addView(reveal,FrameLayout.LayoutParams(dp(48),dp(48),Gravity.BOTTOM or Gravity.END))
        reveal.visibility=View.GONE
        reveal.setOnClickListener{setHidden(false)}
        bar.setContent { Theme { Toolbar() } }
        panel.setContent { Theme { Panel() } }
        root.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_->layout() }
        bar.setOnApplyWindowInsetsListener { _,i->layout();i }
        layout()
    }
    fun layout(){
        val insets=root.rootWindowInsets?.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
        val bottom=maxOf(reserved.asInt,insets?.bottom?:0)+dp(8)
        val rp=reveal.layoutParams as FrameLayout.LayoutParams
        if(rp.bottomMargin!=bottom){rp.bottomMargin=bottom;reveal.layoutParams=rp}
        val b=bar.layoutParams as FrameLayout.LayoutParams
        if(b.bottomMargin!=bottom){b.bottomMargin=bottom;bar.layoutParams=b}
        val p=panel.layoutParams as FrameLayout.LayoutParams
        val landscape=root.width>root.height
        val w=minOf(dp(340),maxOf(dp(120),root.width-dp(24)))
        val h=minOf(dp(520),maxOf(dp(100),root.height-bottom-dp(76)))
        val gravity=Gravity.BOTTOM or (if(landscape)Gravity.END else Gravity.CENTER_HORIZONTAL)
        if(p.width!=w||p.height!=h||p.bottomMargin!=bottom+dp(64)||p.gravity!=gravity){
            p.width=w;p.height=h;p.bottomMargin=bottom+dp(64);p.rightMargin=if(landscape)dp(12) else 0;p.gravity=gravity;panel.layoutParams=p
        }
    }
    fun setHidden(value:Boolean){hidden=value;closePanel();bar.visibility=if(value)View.GONE else View.VISIBLE;reveal.visibility=if(value)View.VISIBLE else View.GONE;layout()}
    fun closePanel(){opened=false;panel.visibility=View.GONE}
    fun back():Boolean{if(hidden){setHidden(false);return true};if(!opened)return false;closePanel();return true}
    private fun togglePanel(){opened=!opened;revision++;panel.visibility=if(opened)View.VISIBLE else View.GONE;layout()}
    private fun invoke(id:String,close:Boolean=true){if(close)closePanel();action.accept(id);revision++}
    @Composable private fun Theme(content:@Composable ()->Unit){
        MaterialTheme(colorScheme=darkColorScheme(primary=accent,surface=background,onSurface=Color(0xffedf1f7)),content=content)
    }
    @Composable private fun Toolbar(){
        val current=revision
        Surface(shape=RoundedCornerShape(22.dp),color=background,tonalElevation=0.dp){
            Row(Modifier.padding(5.dp),verticalAlignment=Alignment.CenterVertically){
                AnimatedVisibility(!collapsed){
                    Row {
                        Key(if(direct.get())"TOUCH" else "PAD",tr("Input mode","输入模式")){invoke("input-mode")}
                        Key("⌨",tr("Keyboard","键盘")){invoke("keyboard")}
                        Key("FIT",tr("Fit desktop","完整显示")){invoke("fit")}
                        Key("•••",tr("Quick controls","快捷控制")){togglePanel()}
                    }
                }
                Key(if(collapsed)"⌃" else "⌄",if(collapsed)tr("Expand","展开") else tr("Collapse","收起")){collapsed=!collapsed;closePanel()}
            }
        }
        // Reading revision refreshes supplier-backed state after an action.
        SideEffect { current.hashCode() }
    }
    @Composable private fun Key(label:String,description:String,onClick:()->Unit){
        TextButton(onClick=onClick,modifier=Modifier.size(54.dp,48.dp).semantics { contentDescription=description },contentPadding=PaddingValues(0.dp),shape=RoundedCornerShape(12.dp)){
            Text(label,fontSize=if(label.length>4)11.sp else 15.sp,modifier=Modifier)
        }
    }
    @Composable private fun Panel(){
        val current=revision
        Surface(shape=RoundedCornerShape(22.dp),color=background){
            Column(Modifier.fillMaxSize().padding(16.dp)){
                Row(verticalAlignment=Alignment.CenterVertically){
                    Column(Modifier.weight(1f)){Text(tr("Quick controls","快捷控制"),fontSize=20.sp);Text(status.get(),color=Color(0xff8de6ae),fontSize=12.sp)}
                    TextButton(onClick={closePanel()}){Text(tr("Close","关闭"))}
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Group(tr("Display","显示"),listOf(Triple("fit","Fit desktop","完整显示"),Triple("fill","Fill screen","铺满屏幕"),Triple("zoom-in","Zoom in","放大"),Triple("zoom-out","Zoom out","缩小"),Triple("refresh","Refresh desktop","刷新桌面"),Triple("display-settings","Virtual display","虚拟显示器")))
                    Group(tr("Input","输入"),listOf(Triple("drag-lock","Drag lock"+if(dragging.get())" ✓" else "","拖拽锁定"+if(dragging.get())" ✓" else ""),Triple("pointer-settings","Trackpad settings","触控板设置"),Triple("scroll","Scroll sensitivity","滚动灵敏度"),Triple("help","Gesture help","手势帮助")))
                    Group(tr("Clipboard","剪贴板"),listOf(Triple("clipboard-get","Get Mac clipboard","获取 Mac 剪贴板"),Triple("clipboard-send","Send Pad clipboard","发送 Pad 剪贴板")))
                    Group(tr("Connection","连接"),listOf(Triple("connection","Connection settings","连接设置"),Triple("reconnect","Quick reconnect","快速重连"),Triple("save-device","Save current Mac","保存当前设备"),Triple("pipeline","Pipeline"+if(pipeline.get())" ✓" else "","流水线更新"+if(pipeline.get())" ✓" else ""),Triple("performance","Performance","性能监控"),Triple("snapshot","Export raw PNG","导出原始 PNG"),Triple("audio-settings","Remote audio","远程声音"),Triple("hud","Show / hide HUD","显示 / 隐藏 HUD"),Triple("hide-toolbar","Hide toolbar","隐藏工具栏"),Triple("immersive-view","Immersive view","沉浸模式"),Triple("log","Debug log","调试日志")))
                    TextButton(onClick={invoke("disconnect")},modifier=Modifier.fillMaxWidth()){Text(tr("Disconnect","断开连接"),color=Color(0xffff8585))}
                }
            }
        }
        SideEffect { current.hashCode() }
    }
    @Composable private fun Group(title:String,items:List<Triple<String,String,String>>){
        Text(title,color=Color(0xff9ca8ba),fontSize=13.sp,modifier=Modifier.padding(top=12.dp,bottom=4.dp))
        items.forEach{(id,en,cn)->
            TextButton(onClick={invoke(id)},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),shape=RoundedCornerShape(12.dp)){
                Box(Modifier.fillMaxWidth()){Text(tr(en,cn),color=Color(0xffedf1f7))}
            }
        }
    }
}
