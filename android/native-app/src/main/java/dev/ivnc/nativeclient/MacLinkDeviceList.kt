package dev.ivnc.nativeclient

import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.function.BiConsumer

object MacLinkDeviceList {
    @JvmStatic fun show(activity:ComponentActivity, labels:Array<String>, action:BiConsumer<Int,Int>){
        if(activity.isFinishing||activity.isDestroyed)return
        val zh=activity.resources.configuration.locales[0].language=="zh"
        fun tr(en:String,cn:String)=if(zh)cn else en
        val dialog=ComponentDialog(activity)
        val view=ComposeView(dialog.context)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        view.setContent {
            MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xff3679e8),surface=Color(0xff20242c))){
                var remove by remember{mutableIntStateOf(-1)}
                Surface(shape=RoundedCornerShape(22.dp)){
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Text(tr("Saved Macs","已保存设备"),fontSize=22.sp)
                        if(labels.isEmpty())Text(tr("No saved devices","暂无保存设备"),color=Color(0xff9ca8ba))
                        labels.forEachIndexed{i,label->
                            Surface(shape=RoundedCornerShape(12.dp),color=Color(0xff15181e)){
                                Column(Modifier.fillMaxWidth().padding(12.dp)){
                                    Text(label)
                                    if(remove==i){
                                        Text(tr("Remove saved credentials?","删除保存凭据？"),color=Color(0xffff8585))
                                        Row{TextButton(onClick={remove=-1}){Text(tr("Cancel","取消"))};TextButton(onClick={dialog.dismiss();action.accept(i,2)}){Text(tr("Remove","删除"),color=Color(0xffff8585))}}
                                    }else Row{
                                        TextButton(onClick={dialog.dismiss();action.accept(i,0)}){Text(tr("Connect","连接"))}
                                        TextButton(onClick={dialog.dismiss();action.accept(i,1)}){Text(tr("Edit","编辑"))}
                                        TextButton(onClick={remove=i}){Text(tr("Remove","删除"),color=Color(0xffff8585))}
                                    }
                                }
                            }
                        }
                        Button(onClick={dialog.dismiss();action.accept(-1,3)},modifier=Modifier.fillMaxWidth()){Text(tr("Add Mac","添加 Mac"))}
                        OutlinedButton(onClick={dialog.dismiss()},modifier=Modifier.fillMaxWidth()){Text(tr("Close","关闭"))}
                    }
                }
            }
        }
        val observer=object:DefaultLifecycleObserver{override fun onDestroy(owner:LifecycleOwner){dialog.dismiss()}}
        activity.lifecycle.addObserver(observer)
        dialog.setOnDismissListener{activity.lifecycle.removeObserver(observer)}
        dialog.setContentView(view);dialog.window?.setBackgroundDrawableResource(android.R.color.transparent);dialog.show()
        dialog.window?.setLayout(minOf((520*activity.resources.displayMetrics.density).toInt(),(activity.resources.displayMetrics.widthPixels-(32*activity.resources.displayMetrics.density).toInt()).coerceAtLeast(1)),-2)
    }
}
