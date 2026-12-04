package dev.ivnc.nativeclient

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MacLinkHud(private val activity:Activity,private val root:FrameLayout){
    private val view=ComposeView(activity)
    private val prefs=activity.getSharedPreferences("maclink-hud",0)
    private var report by mutableStateOf("")
    private var compact by mutableStateOf(prefs.getBoolean("compact-v2",true))
    private var x=prefs.getFloat("x",0f).coerceIn(0f,1f)
    private var y=prefs.getFloat("y",0f).coerceIn(0f,1f)
    private val layoutListener=View.OnLayoutChangeListener{_,_,_,_,_,_,_,_,_->place()}
    private var dragX=0f
    private var dragY=0f
    private val zh=activity.resources.configuration.locales[0].language=="zh"
    private fun dp(n:Int)=(n*activity.resources.displayMetrics.density+.5f).toInt()
    init{
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.visibility=View.GONE
        root.addView(view,FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.LEFT))
        root.addOnLayoutChangeListener(layoutListener)
        view.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View){root.removeOnLayoutChangeListener(layoutListener);root.addOnLayoutChangeListener(layoutListener)}
            override fun onViewDetachedFromWindow(v:View){root.removeOnLayoutChangeListener(layoutListener)}
        })
        view.addOnLayoutChangeListener{_,_,_,_,_,_,_,_,_->place()}
        view.setContent{
            MaterialTheme(colorScheme=darkColorScheme()){
                Surface(shape=RoundedCornerShape(12.dp),color=Color(0xb3000000)){
                    Column(Modifier.widthIn(max=360.dp).heightIn(max=(activity.resources.configuration.screenHeightDp*.75f).dp).padding(10.dp),verticalArrangement=Arrangement.spacedBy(3.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text(report.lineSequence().firstOrNull().orEmpty(),color=Color(0xff8de6ae),fontSize=12.sp,fontFamily=FontFamily.Monospace,
                                modifier=Modifier.pointerInput(Unit){
                                    detectDragGestures(onDragStart={dragX=view.left.toFloat();dragY=view.top.toFloat()},onDragEnd={persist()},onDragCancel={persist()}){change,delta->
                                        change.consume();dragX+=delta.x;dragY+=delta.y
                                        x=((dragX-dp(12))/maxX()).coerceIn(0f,1f);y=((dragY-dp(12))/maxY()).coerceIn(0f,1f);place()
                                    }
                                }.padding(vertical=10.dp))
                            TextButton(onClick={compact=!compact;prefs.edit().putBoolean("compact-v2",compact).apply()},contentPadding=PaddingValues(0.dp),modifier=Modifier.size(48.dp,48.dp)){
                                Text(if(compact)"+" else "−",color=Color.White)
                            }
                        }
                        val lines=report.lines().drop(1)
                        val shown=if(compact)lines.filter{line->listOf("HPSS 协商视频","HPSS negotiated video","接收帧率","Received frames","平板屏幕","Pad display","画面提交","Surface posts","解码调用","Decode call","音频包 / 跳过","Audio packets / skipped").any{line.startsWith(it)}} else lines
                        Column(Modifier.weight(1f,fill=false).verticalScroll(rememberScrollState())){shown.forEach{Text(it,color=Color(0xffedf1f7),fontSize=12.sp,fontFamily=FontFamily.Monospace)}}
                    }
                }
            }
        }
    }
    private fun maxX()=maxOf(1,root.width-view.width-dp(24)).toFloat()
    private fun maxY()=maxOf(1,root.height-view.height-dp(24)).toFloat()
    private fun place(){
        val p=view.layoutParams as FrameLayout.LayoutParams
        val left=dp(12)+(x*maxX()).toInt();val top=dp(12)+(y*maxY()).toInt()
        if(p.leftMargin!=left||p.topMargin!=top){p.leftMargin=left;p.topMargin=top;view.layoutParams=p}
    }
    private fun persist(){prefs.edit().putFloat("x",x).putFloat("y",y).apply()}
    fun update(visible:Boolean,text:String){report=text;view.visibility=if(visible)View.VISIBLE else View.GONE;if(visible)place()}
}
