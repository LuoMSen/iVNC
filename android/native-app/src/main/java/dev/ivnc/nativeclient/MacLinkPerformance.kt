package dev.ivnc.nativeclient

import android.app.Activity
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

class MacLinkPerformance(activity:Activity,onExport:Runnable){
    private val dialog=ComponentDialog(activity)
    private var report by mutableStateOf("")
    private var exportEnabled by mutableStateOf(false)
    fun setExportEnabled(value:Boolean){exportEnabled=value}
    fun update(value:String){report=value}
    fun showing()=dialog.isShowing
    fun close(){if(dialog.isShowing)dialog.dismiss()}
    init{
        val zh=activity.resources.configuration.locales[0].language=="zh"
        val view=ComposeView(dialog.context)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        view.setContent{
            MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xff3679e8),surface=Color(0xff20242c))){
                Surface(shape=RoundedCornerShape(22.dp)){
                    Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Text(if(zh)"HPSS 性能监控" else "HPSS performance",fontSize=22.sp)
                        Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                            report.split("\n\n").filter{it.isNotBlank()}.forEach{block->
                                Surface(shape=RoundedCornerShape(12.dp),color=Color(0xff15181e)){
                                    Column(Modifier.fillMaxWidth().padding(12.dp)){
                                        Text(block.substringBefore('\n'),color=Color(0xff9ca8ba),fontSize=13.sp)
                                        if(block.contains('\n'))Text(block.substringAfter('\n'),fontSize=18.sp)
                                    }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            OutlinedButton(onClick={onExport.run()},enabled=exportEnabled,modifier=Modifier.weight(1f)){
                                Text(if(zh)"导出 JSON" else "Export JSON")
                            }
                            Button(onClick={close()},modifier=Modifier.weight(1f)){Text(if(zh)"关闭" else "Close")}
                        }
                    }
                }
            }
        }
        dialog.setContentView(view)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        val density=activity.resources.displayMetrics.density
        dialog.window?.setLayout(minOf((520*density).toInt(),(activity.resources.displayMetrics.widthPixels-(32*density).toInt()).coerceAtLeast(1)),minOf((680*density).toInt(),(activity.resources.displayMetrics.heightPixels-(48*density).toInt()).coerceAtLeast(1)))
    }
}
