package dev.ivnc.nativeclient

import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.activity.ComponentActivity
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
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.util.function.BiConsumer

object MacLinkDiscovery {
    @JvmStatic fun show(activity:ComponentActivity,selected:BiConsumer<String,Int>){
        if(activity.isFinishing||activity.isDestroyed)return
        val dialog=ComponentDialog(activity)
        val manager=activity.getSystemService(NsdManager::class.java)
        val results=mutableStateListOf<NsdServiceInfo>()
        val pending=java.util.ArrayDeque<NsdServiceInfo>()
        val names=mutableSetOf<String>()
        var active=true;var started=false;var resolving=false
        var failed by mutableStateOf(false)
        val zh=activity.resources.configuration.locales[0].language=="zh"
        fun tr(en:String,cn:String)=if(zh)cn else en
        fun resolve(){
            if(!active||resolving||pending.isEmpty()||manager==null)return
            val item=pending.removeFirst();resolving=true
            try{manager.resolveService(item,object:NsdManager.ResolveListener{
                override fun onResolveFailed(service:NsdServiceInfo,code:Int){activity.runOnUiThread{resolving=false;resolve()}}
                override fun onServiceResolved(service:NsdServiceInfo){activity.runOnUiThread{
                    resolving=false
                    if(active&&service.serviceName in names&&service.host!=null&&service.port>0){results.removeAll{it.serviceName==service.serviceName};results.add(service)}
                    resolve()
                }}
            })}catch(e:RuntimeException){resolving=false;activity.window.decorView.post{resolve()}}
        }
        val listener=object:NsdManager.DiscoveryListener{
            override fun onDiscoveryStarted(type:String){activity.runOnUiThread{started=true;if(!active)try{manager?.stopServiceDiscovery(this)}catch(_:RuntimeException){}}}
            override fun onDiscoveryStopped(type:String){}
            override fun onStartDiscoveryFailed(type:String,code:Int){activity.runOnUiThread{failed=true}}
            override fun onStopDiscoveryFailed(type:String,code:Int){}
            override fun onServiceFound(info:NsdServiceInfo){activity.runOnUiThread{if(active&&names.add(info.serviceName)){pending.add(info);resolve()}}}
            override fun onServiceLost(info:NsdServiceInfo){activity.runOnUiThread{names.remove(info.serviceName);pending.removeAll{it.serviceName==info.serviceName};results.removeAll{it.serviceName==info.serviceName}}}
        }
        val observer=object:DefaultLifecycleObserver{override fun onStop(owner:LifecycleOwner){dialog.dismiss()}}
        dialog.setOnDismissListener{active=false;pending.clear();activity.lifecycle.removeObserver(observer);if(started)try{manager?.stopServiceDiscovery(listener)}catch(_:RuntimeException){}}
        activity.lifecycle.addObserver(observer)
        val view=ComposeView(dialog.context)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        view.setContent{
            MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xff3679e8),surface=Color(0xff20242c))){
                Surface(shape=RoundedCornerShape(22.dp)){
                    Column(Modifier.fillMaxWidth().padding(24.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                        Text(tr("Discover devices","发现设备"),style=MaterialTheme.typography.headlineSmall)
                        Text(if(failed)tr("Discovery unavailable. Enter address manually.","发现失败，请手动输入地址。") else tr("Searching local screen sharing services","正在搜索局域网屏幕共享服务"))
                        if(!failed&&results.isEmpty())LinearProgressIndicator(Modifier.fillMaxWidth())
                        Column(Modifier.heightIn(max=300.dp).verticalScroll(rememberScrollState())){
                            results.forEach{service->TextButton(onClick={val host=service.host?.hostAddress;if(host!=null){dialog.dismiss();selected.accept(host,service.port)}},modifier=Modifier.fillMaxWidth()){Text(service.serviceName+" · "+service.host?.hostAddress)}}
                        }
                        Text(tr("Discovery does not confirm HPSS support.","发现设备不代表支持 HPSS。"),color=Color(0xff9ca8ba))
                        OutlinedButton(onClick={dialog.dismiss()},modifier=Modifier.fillMaxWidth()){Text(tr("Close","关闭"))}
                    }
                }
            }
        }
        dialog.setContentView(view);dialog.window?.setBackgroundDrawableResource(android.R.color.transparent);dialog.show()
        dialog.window?.setLayout(minOf((520*activity.resources.displayMetrics.density).toInt(),(activity.resources.displayMetrics.widthPixels-(32*activity.resources.displayMetrics.density).toInt()).coerceAtLeast(1)),-2)
        try{if(manager==null)failed=true else manager.discoverServices("_rfb._tcp.",NsdManager.PROTOCOL_DNS_SD,listener)}catch(_:RuntimeException){failed=true}
    }
}
