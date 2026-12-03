package dev.ivnc.nativeclient;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.HashSet;

/** Foreground-only Bonjour browsing; no credentials or network scans. */
final class MacDiscovery {
    interface Selected {void accept(String host,int port);}
    static void show(Activity a,Selected selected){new MacDiscovery(a,selected).open();}
    private final Activity activity;
    private final Selected selected;
    private final NsdManager manager;
    private final ArrayList<NsdServiceInfo> results=new ArrayList<>();
    private final ArrayDeque<NsdServiceInfo> pending=new ArrayDeque<>();
    private final HashSet<String> present=new HashSet<>();
    private ArrayAdapter<String> adapter;
    private AlertDialog dialog;
    private TextView status;
    private boolean active,resolving,requested;
    private MacDiscovery(Activity a,Selected s){activity=a;selected=s;manager=a.getSystemService(NsdManager.class);}
    private String tr(String en,String zh){return activity.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("zh")?zh:en;}
    private void open(){
        LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);
        status=new TextView(activity);status.setPadding(24,16,24,16);status.setText(tr("Searching local network…","正在搜索局域网…"));body.addView(status);
        ListView list=new ListView(activity);adapter=new ArrayAdapter<>(activity,android.R.layout.simple_list_item_1,new ArrayList<String>());list.setAdapter(adapter);body.addView(list,new LinearLayout.LayoutParams(-1,Math.round(240*activity.getResources().getDisplayMetrics().density)));
        dialog=new AlertDialog.Builder(activity).setTitle(tr("Discover Mac","发现 Mac")).setView(body).setNegativeButton(tr("Close","关闭"),null).create();
        list.setOnItemClickListener((p,v,i,id)->{if(i>=results.size())return;NsdServiceInfo info=results.get(i);String host=info.getHost().getHostAddress();int port=info.getPort();dialog.dismiss();selected.accept(host,port);});
        dialog.setOnDismissListener(d->stop());dialog.show();active=true;
        if(manager==null){status.setText(tr("Discovery unavailable","设备发现不可用"));return;}
        try{requested=true;manager.discoverServices("_rfb._tcp.",NsdManager.PROTOCOL_DNS_SD,listener);}catch(RuntimeException e){requested=false;status.setText(tr("Discovery unavailable; enter address manually.","无法发现设备，请手动输入地址。"));}
    }
    private void stop(){active=false;pending.clear();if(requested){requested=false;try{manager.stopServiceDiscovery(listener);}catch(RuntimeException ignored){}}}
    private final NsdManager.DiscoveryListener listener=new NsdManager.DiscoveryListener(){
        public void onDiscoveryStarted(String type){activity.runOnUiThread(()->{if(!active&&requested)stop();});}
        public void onDiscoveryStopped(String type){}
        public void onStartDiscoveryFailed(String type,int code){activity.runOnUiThread(()->{if(active)status.setText(tr("Discovery failed; enter address manually.","发现失败，请手动输入地址。"));stop();});}
        public void onStopDiscoveryFailed(String type,int code){}
        public void onServiceFound(NsdServiceInfo info){activity.runOnUiThread(()->{if(active&&present.add(info.getServiceName())){pending.add(info);resolveNext();}});}
        public void onServiceLost(NsdServiceInfo info){activity.runOnUiThread(()->{if(!active)return;present.remove(info.getServiceName());results.removeIf(x->x.getServiceName().equals(info.getServiceName()));refresh();});}
    };
    private void resolveNext(){
        if(!active||resolving||pending.isEmpty())return;
        NsdServiceInfo info=pending.remove();resolving=true;
        try{manager.resolveService(info,new NsdManager.ResolveListener(){
            public void onResolveFailed(NsdServiceInfo service,int code){activity.runOnUiThread(()->{resolving=false;resolveNext();});}
            public void onServiceResolved(NsdServiceInfo service){activity.runOnUiThread(()->{resolving=false;if(active&&present.contains(service.getServiceName())&&service.getHost()!=null&&service.getPort()>0){results.removeIf(x->x.getServiceName().equals(service.getServiceName()));results.add(service);refresh();}resolveNext();});}
        });}catch(RuntimeException e){resolving=false;resolveNext();}
    }
    private void refresh(){adapter.clear();for(NsdServiceInfo info:results)adapter.add(info.getServiceName()+" · "+info.getHost().getHostAddress());status.setText(results.isEmpty()?tr("Searching local network…","正在搜索局域网…"):tr("Select a screen sharing service","请选择屏幕共享设备"));}
}
