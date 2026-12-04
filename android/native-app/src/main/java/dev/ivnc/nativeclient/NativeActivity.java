/* Independent Android viewer for testing LibVNCClient against the Mac without WebView. */
package dev.ivnc.nativeclient;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.graphics.SurfaceTexture;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Experimental Standard-mode path; kept separate from the working HP client. */
public final class NativeActivity extends androidx.activity.ComponentActivity implements TextureView.SurfaceTextureListener {
    private NativeConnection connection;
    private SavedConnection saved;
    private ClipboardSync clipboard;
    private boolean resumed,profileSaved,haveFramebuffer,screenReady;
    private android.widget.CheckBox remember;
    private boolean synthetic;
    private TextureView texture;
    private ViewportRenderer renderer;
    private KeyboardDock keyboardDock;
    private int keyboardReserved;
    private final DesktopViewport viewport=new DesktopViewport();
    private CursorOverlay cursor;
    private android.widget.ToggleButton pipeline;
    private boolean connected,touchActive,ignoreTouch;
    private int mouseButtons;
    private float mouseWheelX,mouseWheelY;
    private long lastLocalPointerAt;
    private static final long CURSOR_ECHO_GRACE_MS=150;
    private Surface surface;
    private TextView status;
    private FrameLayout home;
    private MacLinkHome composeHome;
    private MacLinkViewer composeViewer;
    private TextView homeMessage;
    
    
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private boolean zh(){return getResources().getConfiguration().getLocales().get(0).getLanguage().equals("zh");}
    private String tr(String en,String cn){return zh()?cn:en;}
    private android.graphics.drawable.GradientDrawable rounded(int color,int radius){android.graphics.drawable.GradientDrawable d=new android.graphics.drawable.GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    private TextView homeText(String value,int size,int color){TextView t=new TextView(this);t.setText(value);t.setTextSize(size);t.setTextColor(color);return t;}
    private void showHome(){if(home==null||synthetic)return;syncHome();home.setVisibility(View.VISIBLE);}
    private void syncHome(){if(composeHome==null)return;ConnectionProfile p=saved.profile();composeHome.update(p==null?tr("No saved Mac","尚未保存 Mac"):p.host+":"+p.port+"\n"+p.username+" · "+(p.highPerformance?"HPSS · FFmpeg":p.enhanced?"Standard":"Compatibility"),homeMessage.getText().toString(),p!=null);}
    private ConnectionProfile selectedDevice;
    private void loadDevice(ConnectionProfile p){
        selectedDevice=p;
        host.setText(p.host);port.setText(String.valueOf(p.port));user.setText(p.username);password.setText("");password.setHint(getString(R.string.ml_saved_password));
        compatibility.setChecked(!p.enhanced);highPerformance.setChecked(p.highPerformance);pipeline.setChecked(p.pipeline);remember.setChecked(true);
    }
    private void deviceList(){
        saved.listDevices(list->{
            if(isFinishing()||isDestroyed())return;
            if(list==null){android.widget.Toast.makeText(this,tr("Could not unlock devices","无法解锁设备列表"),android.widget.Toast.LENGTH_LONG).show();return;}
            String[] labels=new String[list.size()];for(int i=0;i<list.size();i++){ConnectionProfile p=list.get(i).profile;labels[i]=p.host+":"+p.port+" · "+p.username;}
            if(!synthetic){MacLinkDeviceList.show(this,labels,(i,action)->{
                if(action==3){selectedDevice=null;host.setText("");port.setText("5900");user.setText("");password.setText("");connectionDialog();return;}
                if(i<0||i>=list.size())return;
                DeviceStore.Device device=list.get(i);
                if(action==0){loadDevice(device.profile);connect();}
                else if(action==1){loadDevice(device.profile);connectionDialog();}
                else if(action==2)saved.removeDevice(device,ok->{showHome();if(!ok)android.widget.Toast.makeText(this,tr("Removal failed","删除失败"),android.widget.Toast.LENGTH_LONG).show();});
            });return;}
            new AlertDialog.Builder(this).setTitle(tr("Saved Macs","已保存的 Mac")).setItems(labels,(d,i)->{
                DeviceStore.Device device=list.get(i);
                new AlertDialog.Builder(this).setTitle(device.profile.host).setItems(new String[]{tr("Connect","连接"),tr("Edit","编辑"),tr("Remove","删除")},(choice,action)->{
                    if(action==0){loadDevice(device.profile);connect();}
                    else if(action==1){loadDevice(device.profile);connectionDialog();}
                    else new AlertDialog.Builder(this).setMessage(tr("Remove this saved Mac?","删除这台 Mac 的保存凭据？")).setNegativeButton(tr("Cancel","取消"),null).setPositiveButton(tr("Remove","删除"),(confirm,w)->saved.removeDevice(device,ok->{showHome();if(!ok)android.widget.Toast.makeText(this,tr("Removal failed","删除失败"),android.widget.Toast.LENGTH_LONG).show();})).show();
                }).show();
            }).setPositiveButton(tr("Add Mac","添加 Mac"),(d,w)->{selectedDevice=null;host.setText("");port.setText("5900");user.setText("");password.setText("");password.setHint(getString(R.string.ml_mac_password));connectionDialog();}).setNegativeButton(tr("Close","关闭"),null).show();
        });
    }
    private void hideHome(){if(home!=null){home.setVisibility(View.GONE);homeMessage.setText("");}}
    private void createHome(FrameLayout root){
        home=new FrameLayout(this);home.setClickable(true);
        homeMessage=new TextView(this);
        homeMessage.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){syncHome();}
            public void afterTextChanged(android.text.Editable s){}
        });
        composeHome=new MacLinkHome(this,action->{
            switch(action){
                case "connect":selectedDevice=null;ConnectionProfile p=saved.profile();if(p==null)connectionDialog();else{loadDevice(p);connect();}break;
                case "edit":connectionDialog();break;
                case "cancel-settings":if(connected&&screenReady)hideHome();break;
                case "cancel-edit":selectedDevice=null;password.setText("");if(connected&&screenReady)hideHome();break;
                case "cancel-connect":stop();break;
                case "forget":new AlertDialog.Builder(this).setMessage(tr("Forget saved credentials?","删除已保存凭据？")).setNegativeButton(tr("Cancel","取消"),null).setPositiveButton(tr("Forget","删除"),(d,i)->{stop();saved.forget(ok->{selectedDevice=null;password.setText("");composeHome.closeEditor();showHome();});}).show();break;
                case "devices":deviceList();break;
                case "discover":MacLinkDiscovery.show(this,(address,number)->{selectedDevice=null;host.setText(address);port.setText(String.valueOf(number));user.setText("");password.setText("");password.setHint(getString(R.string.ml_mac_password));connectionDialog();});break;
                case "settings":openComposeSettings();break;
            }
            return kotlin.Unit.INSTANCE;
        },(w,h,hz,enabled,retina)->{
            HpOffer.displayRequest=new HpOffer.DisplayRequest(w,h,hz,retina);
            getSharedPreferences("maclink-display",0).edit().putInt("width",w).putInt("height",h).putInt("hz",hz).putBoolean("retina",retina).remove("retina-layout").apply();
            hudEnabled=enabled;getSharedPreferences("maclink-video",0).edit().putBoolean("live-hud",enabled).apply();refreshHud();if(connected&&screenReady){hideHome();if(connection.profile()!=null&&connection.profile().highPerformance&&!MediaBufferSettings.sessionDisplayRequest(HpOffer.displayRequest,MediaBufferSettings.current).equals(activeRequest))new AlertDialog.Builder(this).setMessage(tr("Reconnect to apply display settings?","立即重连以应用显示设置？")).setPositiveButton(tr("Reconnect","重连"),(d,i)->quickReconnect()).setNegativeButton(tr("Later","稍后"),null).show();}
            return kotlin.Unit.INSTANCE;
        });
        composeHome.setSubmitDevice((address,number,username,secret,mode,keep)->{
            host.setText(address);port.setText(number);user.setText(username);password.setText(secret);highPerformance.setChecked(mode==0);compatibility.setChecked(mode==2);remember.setChecked(keep);
            boolean ok=connect();password.setText("");return ok;
        });
        home.addView(composeHome.getView(),new FrameLayout.LayoutParams(-1,-1));root.addView(home,new FrameLayout.LayoutParams(-1,-1));home.setVisibility(View.GONE);
        getOnBackPressedDispatcher().addCallback(this,new androidx.activity.OnBackPressedCallback(true){
            @Override public void handleOnBackPressed(){if(home.getVisibility()==View.VISIBLE&&composeHome.back()){if(connected&&screenReady)hideHome();return;}if(composeViewer!=null&&composeViewer.back())return;setEnabled(false);try{getOnBackPressedDispatcher().onBackPressed();}finally{setEnabled(true);}}
        });
    }
    private void openComposeSettings(){
        HpOffer.DisplayRequest current=HpOffer.displayRequest;
        android.view.Display display=getDisplay();android.view.Display.Mode mode=display==null?null:display.getMode();
        int pw=mode==null?getResources().getDisplayMetrics().widthPixels:mode.getPhysicalWidth(),ph=mode==null?getResources().getDisplayMetrics().heightPixels:mode.getPhysicalHeight();
        android.content.SharedPreferences prefs=getSharedPreferences("maclink-display",0);
        composeHome.setDisplayBases(Math.max(pw,ph),Math.min(pw,ph),connected&&haveFramebuffer?width:prefs.getInt("last-remote-width",0),connected&&haveFramebuffer?height:prefs.getInt("last-remote-height",0));
        composeHome.openSettings(current.width(),current.height(),current.hz(),hudEnabled,current.hiDpi());showHome();
    }
    private DebugLog debugLog;
    private AlertDialog debugDialog,connectionPanel;
    private PerformancePanel performancePanel;
    private ThermalMonitor thermalMonitor;
    private String pendingPerformanceReport;
    private final androidx.activity.result.ActivityResultLauncher<String> performanceDocument =
        registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
            this::writePerformanceReport);
    private void savePerformanceReport(String report){
        if(pendingPerformanceReport!=null)return;
        pendingPerformanceReport=report;
        try{performanceDocument.launch("MacLink-performance-"+System.currentTimeMillis()+".json");}
        catch(android.content.ActivityNotFoundException unavailable){
            pendingPerformanceReport=null;
            reportSaved(false);
        }
    }
    private void writePerformanceReport(android.net.Uri uri){
        String report=pendingPerformanceReport;
        pendingPerformanceReport=null;
        if(uri==null||report==null)return;
        new Thread(()->{
            boolean success;
            try(var output=getContentResolver().openOutputStream(uri)){
                if(output==null)throw new java.io.IOException("Missing document stream");
                output.write(report.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                success=true;
            }catch(java.io.IOException|RuntimeException error){success=false;}
            boolean saved=success;
            runOnUiThread(()->{if(!isDestroyed())reportSaved(saved);});
        },"maclink-report-export").start();
    }
    private void reportSaved(boolean saved){
        android.widget.Toast.makeText(this,saved?tr("Report saved","报告已保存"):
            tr("Could not save the report","无法保存报告"),android.widget.Toast.LENGTH_SHORT).show();
    }
    private MacLinkHud performanceHud;
    private final android.os.Handler hudHandler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable hudTick=new Runnable(){public void run(){sampleTextureRate();refreshHud();hudHandler.postDelayed(this,1000);}};
    private boolean hudEnabled;
    private HpOffer.DisplayRequest activeRequest;
    private int requestedModeId=-1;
    private Surface ratedSurface;
    private int requestedSurfaceHz=-1;
    private void updateDisplayCapacity(){
        android.view.Display display=getDisplay();
        if(display==null)return;
        android.view.Display.Mode current=display.getMode();
        float max=current.getRefreshRate();
        for(android.view.Display.Mode mode:display.getSupportedModes()){
            if(mode.getPhysicalWidth()==current.getPhysicalWidth()&&mode.getPhysicalHeight()==current.getPhysicalHeight())
                max=Math.max(max,mode.getRefreshRate());
        }
        MediaBufferSettings.displayCapacityHz=max>=119?120:max>=59?60:30;
    }
    private void updateDisplayMode(){
        android.view.Display display=getDisplay();
        if(display==null)return;
        int target=resumed&&connected&&activeRequest!=null&&connection.profile()!=null&&connection.profile().highPerformance?activeRequest.hz():0;
        if(target>0&&performancePanel!=null){
            int localTarget=performancePanel.localTargetHz();
            if(localTarget>0)target=Math.max(30,Math.min(target,localTarget));
        }
        if(surface!=ratedSurface||target!=requestedSurfaceHz){
            if(surface!=null&&surface.isValid())try{surface.setFrameRate(target,Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,Surface.CHANGE_FRAME_RATE_ALWAYS);}catch(RuntimeException ignored){}
            ratedSurface=surface;requestedSurfaceHz=target;
        }
        int modeId=0;
        if(target>0){
            android.view.Display.Mode current=display.getMode(),best=null;
            for(android.view.Display.Mode mode:display.getSupportedModes()){
                if(mode.getPhysicalWidth()!=current.getPhysicalWidth()||mode.getPhysicalHeight()!=current.getPhysicalHeight())continue;
                if(best==null||Math.abs(mode.getRefreshRate()-target)<Math.abs(best.getRefreshRate()-target))best=mode;
            }
            if(best!=null)modeId=best.getModeId();
        }
        if(requestedModeId!=modeId){
            android.view.WindowManager.LayoutParams params=getWindow().getAttributes();
            params.preferredDisplayModeId=modeId;getWindow().setAttributes(params);requestedModeId=modeId;
        }
    }
    private void updateScreenAwake(){if(resumed&&connected&&screenReady)getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);}
    private void refreshHud(){
        updateScreenAwake();updateDisplayMode();
        if(performanceHud==null)return;
        android.view.Display display=getDisplay();
        performancePanel.localDisplay(display==null?0:display.getRefreshRate(),textureUpdateFps);
        if(performancePanel.showing())performancePanel.refresh();
        boolean visible=hudEnabled&&connected&&screenReady;
        performanceHud.update(visible,visible?performancePanel.hud(width,height,activeRequest,connection.profile()!=null&&connection.profile().highPerformance)+(getDisplay()==null?"":"\n"+tr("Pad pixels","平板像素")+"  "+getDisplay().getMode().getPhysicalWidth()+" × "+getDisplay().getMode().getPhysicalHeight())+"\n"+tr("TextureView buffer FPS estimate","TextureView 缓冲帧率估算")+"  "+performancePanel.textureRate()+"\n"+tr("Viewport scale","画面缩放")+"  "+String.format(java.util.Locale.ROOT,"%.3f×",viewport.scale()):"");
    }
    private void mediaBufferSettings(){MacLinkMediaSettings.buffers(this);}
    private void performanceSettings(){
        new AlertDialog.Builder(this).setTitle(tr("Display & performance","显示与性能")).setItems(new String[]{tr("Resolution & refresh rate","分辨率与刷新率"),tr("Media buffers","媒体缓存"),hudEnabled?tr("Hide live HUD","关闭实时性能 HUD"):tr("Show live HUD","开启实时性能 HUD")},(d,i)->viewerAction(new String[]{"display-settings","media-buffers","hud"}[i])).setNegativeButton(tr("Close","关闭"),null).show();
    }
    private int width=1920,height=1080;
    private float cursorX=960,cursorY=540;
    private NativeTrackpad trackpad;
    private boolean errorShown;
    private EditText host,port,user,password;
    private android.widget.CheckBox compatibility,highPerformance;
    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        if(state!=null)pendingPerformanceReport=state.getString("maclink-pending-performance-report");
        MediaBufferSettings.load(this);HpAudioOutput.settings(getSharedPreferences("maclink-audio",0).getInt("volume",100),getSharedPreferences("maclink-audio",0).getBoolean("mute",false));
        android.content.SharedPreferences displayPrefs=getSharedPreferences("maclink-display",0);
        try{HpOffer.displayRequest=new HpOffer.DisplayRequest(displayPrefs.getInt("width",1920),displayPrefs.getInt("height",1080),displayPrefs.getInt("hz",60),displayPrefs.getBoolean("retina",false));}
        catch(IllegalArgumentException invalid){HpOffer.displayRequest=new HpOffer.DisplayRequest(1920,1080,60);}
        synthetic=(getApplicationInfo().flags&android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0&&getIntent().getBooleanExtra("ivnc.synthetic",false);
        saved=new SavedConnection(this,synthetic);
        connection=new NativeConnection(new NativeRfb.Events(){
            public void event(String kind,String value){NativeActivity.this.event(kind,value);}
            public void clipboard(byte[] bytes){clipboard.receive(bytes);}
        });
        clipboard=new ClipboardSync(synthetic?ClipboardSync.memory():ClipboardSync.android(this),connection::clipboard,message->android.widget.Toast.makeText(this,message,android.widget.Toast.LENGTH_SHORT).show());
        getWindow().setDecorFitsSystemWindows(false);
        String version="unknown";
        try{version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;}catch(android.content.pm.PackageManager.NameNotFoundException ignored){}
        debugLog=new DebugLog("iVNC Native "+version+" · "+android.os.Build.MANUFACTURER+" "+android.os.Build.MODEL+
            " · Android "+android.os.Build.VERSION.RELEASE+" (API "+android.os.Build.VERSION.SDK_INT+")");
        debugLog.attach(this);
        performancePanel=new PerformancePanel(this,this::savePerformanceReport);thermalMonitor=new ThermalMonitor(this,()->performancePanel.thermalChanged());hudEnabled=getSharedPreferences("maclink-video",0).getBoolean("live-hud",true);
        FrameLayout root=new FrameLayout(this);
        root.setBackgroundColor(0xff080d14);
        texture=new TextureView(this);texture.setSurfaceTextureListener(this);renderer=new ViewportRenderer(texture);
        root.addView(texture,new FrameLayout.LayoutParams(-1,-1));
        cursor=new CursorOverlay(this);cursor.setVisibility(View.INVISIBLE);root.addView(cursor,new FrameLayout.LayoutParams(-1,-1));
        cursor.viewport(viewport);
        performanceHud=new MacLinkHud(this,root);
        status=new TextView(this);status.setTag("native-status");status.setText("Disconnected");status.setVisibility(View.GONE);status.setPadding(20,40,20,12);status.setTextColor(0xffffffff);status.setBackgroundColor(0xcc101b2a);root.addView(status,new FrameLayout.LayoutParams(-1,-2));
        pipeline=new android.widget.ToggleButton(this);pipeline.setChecked(true);
        pipeline.setOnCheckedChangeListener((button,enabled)->{
            connection.input(handle->NativeRfb.pipeline(handle,enabled));
            debugLog.add("status","Update request pipeline "+(enabled?"enabled":"disabled")+" for subsequent updates");
        });
        if(synthetic)ViewerControls.attach(this,root,()->(connected?tr("Connected","已连接"):tr("Disconnected","未连接"))+" · "+(connection.profile()!=null&&connection.profile().highPerformance?"HPSS · ":"")+Math.round(viewport.zoom()*100)+"%",pipeline::isChecked,()->trackpad!=null&&trackpad.dragLocked(),()->trackpad!=null&&trackpad.direct(),()->keyboardReserved,this::viewerAction);
        else composeViewer=new MacLinkViewer(this,root,()->(connected?tr("Connected","已连接"):tr("Disconnected","未连接"))+" · "+(connection.profile()!=null&&connection.profile().highPerformance?"HPSS · ":"")+Math.round(viewport.zoom()*100)+"%",pipeline::isChecked,()->trackpad!=null&&trackpad.dragLocked(),()->trackpad!=null&&trackpad.direct(),()->keyboardReserved,this::viewerAction);
        trackpad=new NativeTrackpad(getResources().getDisplayMetrics().density,new NativeTrackpad.Output(){
            public void move(float dx,float dy){
                float scale=Math.max(.01f,viewport.scale());
                cursorX=Math.max(0,Math.min(width-1,cursorX+dx/scale));
                cursorY=Math.max(0,Math.min(height-1,cursorY+dy/scale));pointer(trackpad.buttons());
            }
            public void position(float x,float y){cursorX=viewport.remoteX(x);cursorY=viewport.remoteY(y);pointer(trackpad.buttons());}
            public void zoom(float factor,float x,float y,float dx,float dy){
                viewport.zoomBy(factor,x-dx,y-dy);viewport.panBy(dx,dy);applyViewport();
            }
            public void hold(boolean down){cursor.dragging(down);pointer(down?1:0);}
            public void click(int button){pointer(button);pointer(0);}
            public void wheel(int mask){connection.input(handle->NativeRfb.wheel(handle,(int)cursorX,(int)cursorY,mask));}
        });
        trackpad.setScrollSpeed(ScrollSettings.savedSpeed(this));PointerSettings.apply(this,trackpad);
        keyboardDock=new KeyboardDock(this,root,new NativeKeyboard(events->{
            return connected&&connection.keys(events);
        }),bottom->{
            keyboardReserved=Math.min(bottom,Math.max(0,root.getHeight()-(int)(72*getResources().getDisplayMetrics().density)));if(composeViewer!=null)composeViewer.layout();else ViewerControls.reserved(root,keyboardReserved);
            int margin=keyboardReserved;
            for(View viewer:new View[]{texture,cursor}){FrameLayout.LayoutParams layout=(FrameLayout.LayoutParams)viewer.getLayoutParams();if(layout.bottomMargin!=margin){layout.bottomMargin=margin;viewer.setLayoutParams(layout);}}
        });
        texture.setOnTouchListener(this::touch);
        texture.setOnGenericMotionListener((v,e)->mouse(e));
        setContentView(root);root.post(()->ViewerControls.immersive(this));
        host=field(getString(R.string.ml_mac_address),InputType.TYPE_CLASS_TEXT);port=field(getString(R.string.ml_port),InputType.TYPE_CLASS_NUMBER);port.setText("5900");
        user=field(getString(R.string.ml_mac_username),InputType.TYPE_CLASS_TEXT);password=field(getString(R.string.ml_mac_password),InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        password.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
        password.setTag("native-password");
        password.setSaveEnabled(false);
        password.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        compatibility=new android.widget.CheckBox(this);compatibility.setText("Compatibility mode");
        highPerformance=new android.widget.CheckBox(this);highPerformance.setText("High Performance (virtual display)");
        highPerformance.setOnCheckedChangeListener((button,enabled)->{if(enabled)compatibility.setChecked(false);});
        compatibility.setOnCheckedChangeListener((button,enabled)->{if(enabled)highPerformance.setChecked(false);});
        remember=new android.widget.CheckBox(this);remember.setText(tr("Remember connection securely","安全保存连接凭据"));remember.setChecked(true);
        ConnectionProfile stored=saved.profile();
        if(stored!=null){host.setText(stored.host);port.setText(String.valueOf(stored.port));user.setText(stored.username);compatibility.setChecked(!stored.enhanced);pipeline.setChecked(stored.pipeline);highPerformance.setChecked(stored.highPerformance);password.setHint(getString(R.string.ml_saved_password));}
        // Always expose pre-connection settings on a fresh normal launch.
        if(!synthetic){createHome(root);showHome();}
        else if(getIntent().getBooleanExtra("ivnc.synthetic.autostart",false)&&stored!=null&&saved.autoResume()){profileSaved=true;connection.connect(stored);}
        else connectionDialog();
        if(saved.error()!=null){status.setText(saved.error());status.setVisibility(View.VISIBLE);if(homeMessage!=null)homeMessage.setText(saved.error());}
    }
    private void showDebugLog(){
        TextView text=new TextView(this);text.setTag("native-debug-text");text.setText(debugLog.snapshot());text.setTextIsSelectable(true);
        text.setTypeface(android.graphics.Typeface.MONOSPACE);text.setTextSize(12);text.setPadding(24,16,24,16);
        android.widget.ScrollView scroll=new android.widget.ScrollView(this);scroll.addView(text);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(getString(R.string.ml_debug_title)).setView(scroll)
            .setPositiveButton(getString(R.string.ml_copy),null).setNeutralButton(getString(R.string.ml_clear),null).setNegativeButton(getString(R.string.ml_close),null).create();
        debugDialog=dialog;dialog.show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
                android.content.ClipboardManager clipboard=getSystemService(android.content.ClipboardManager.class);
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("iVNC native debug log",text.getText()));
                android.widget.Toast.makeText(this,getString(R.string.ml_log_copied),android.widget.Toast.LENGTH_SHORT).show();
            });
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{debugLog.clear();text.setText(debugLog.snapshot());});
    }
    private EditText field(String hint,int type){EditText input=new EditText(this);input.setHint(hint);input.setSingleLine();input.setInputType(type);return input;}
    private void connectionDialog(){
        if(!synthetic&&composeHome!=null){ConnectionProfile p=selectedDevice!=null?selectedDevice:saved.profile();composeHome.openEditor(host.getText().toString(),port.getText().toString(),user.getText().toString(),highPerformance.isChecked()?0:compatibility.isChecked()?2:1,remember.isChecked(),p!=null);showHome();return;}
        if(connectionPanel!=null&&connectionPanel.isShowing())return;
        LinearLayout fields=new LinearLayout(this);fields.setPadding(dp(24),dp(12),dp(24),0);fields.setOrientation(LinearLayout.VERTICAL);
        for(EditText input:new EditText[]{host,port,user,password}){
            if(input.getParent()!=null)((android.view.ViewGroup)input.getParent()).removeView(input);TextView label=new TextView(this);label.setText(input==host?tr("Host address","主机地址"):input==port?tr(getString(R.string.ml_port),"端口"):input==user?tr("Username","用户名"):tr("Password","密码"));fields.addView(label);fields.addView(input);
        }
        if(compatibility.getParent()!=null)((android.view.ViewGroup)compatibility.getParent()).removeView(compatibility);
        if(synthetic)fields.addView(compatibility);
        if(highPerformance.getParent()!=null)((android.view.ViewGroup)highPerformance.getParent()).removeView(highPerformance);if(synthetic)fields.addView(highPerformance);
        else {
            TextView modeLabel=new TextView(this);modeLabel.setText(tr("Screen sharing mode","屏幕共享模式"));fields.addView(modeLabel);
            android.widget.RadioGroup modes=new android.widget.RadioGroup(this);String[] labels={tr("High Performance · virtual display","高性能 · 虚拟显示器"),tr("Standard · enhanced Apple session","标准 · Apple 增强会话"),tr("Compatibility · traditional RFB","兼容 · 传统 RFB")};int[] ids=new int[3];for(int i=0;i<3;i++){android.widget.RadioButton option=new android.widget.RadioButton(this);ids[i]=View.generateViewId();option.setId(ids[i]);option.setText(labels[i]);option.setMinHeight(dp(48));modes.addView(option);}modes.check(ids[highPerformance.isChecked()?0:compatibility.isChecked()?2:1]);modes.setOnCheckedChangeListener((group,id)->{compatibility.setChecked(id==ids[2]);highPerformance.setChecked(id==ids[0]);});fields.addView(modes);
        }
        if(remember.getParent()!=null)((android.view.ViewGroup)remember.getParent()).removeView(remember);fields.addView(remember);
        TextView note=new TextView(this);note.setText(saved.error()!=null?saved.error():saved.profile()==null?"Login is encrypted on this device when remembered.":"Saved connection · password stored securely");fields.addView(note);
        if(saved.profile()!=null||saved.error()!=null){Button forget=new Button(this);forget.setText(tr("Forget saved connection","忘记已保存连接"));forget.setTag("native-forget-connection");forget.setOnClickListener(view->new AlertDialog.Builder(this).setMessage(tr("Forget saved credentials?","删除已保存的连接凭据？")).setNegativeButton(tr("Cancel","取消"),null).setPositiveButton(tr("Forget","删除"),(confirm,which)->{
            stop();saved.forget(ok->{note.setText(ok?"Saved connection forgotten":"Could not fully remove saved connection");showHome();});
            selectedDevice=null;password.setText("");password.setHint(getString(R.string.ml_mac_password));remember.setChecked(false);forget.setEnabled(false);
        }).show());fields.addView(forget);}
        android.widget.ScrollView content=new android.widget.ScrollView(this);content.addView(fields);
        connectionPanel=new AlertDialog.Builder(this).setTitle(tr("Connect to your Mac","连接 Mac")).setView(content)
            .setMessage(tr("macOS Screen Sharing","macOS 原生屏幕共享")).setCancelable(true)
            .setPositiveButton(tr("Connect","连接"),null).setNeutralButton(tr("Disconnect","断开"),(dialog,which)->stop())
            .setNegativeButton(tr("Cancel","取消"),null).create();connectionPanel.show();
        connectionPanel.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{if(connect())connectionPanel.dismiss();});
        connectionPanel.setOnDismissListener(d->{password.setText("");selectedDevice=null;});
    }
    private boolean connect(){
        status.setVisibility(View.VISIBLE);
        final int selectedPort;
        try{selectedPort=Integer.parseInt(port.getText().toString());if(selectedPort<1||selectedPort>65535)throw new NumberFormatException();}
        catch(NumberFormatException invalid){status.setText("Invalid port");android.widget.Toast.makeText(this,tr("Invalid port","端口无效"),android.widget.Toast.LENGTH_SHORT).show();return false;}
        String address=host.getText().toString().trim(),username=user.getText().toString(),secret=password.getText().toString();
        ConnectionProfile stored=selectedDevice!=null?selectedDevice:saved.profile();if(secret.isEmpty()&&stored!=null&&stored.matches(address,selectedPort,username))secret=stored.password;
        if(address.isEmpty()||username.isEmpty()||secret.isEmpty()){status.setText("Enter the Mac address and login");android.widget.Toast.makeText(this,tr("Enter the Mac address and login","请输入主机地址和登录凭据"),android.widget.Toast.LENGTH_SHORT).show();return false;}
        selectedDevice=null;hideHome();password.setText("");releaseMouse();trackpad.cancel();clipboard.ready(false);connected=screenReady=false;haveFramebuffer=false;profileSaved=false;
        if(!remember.isChecked())saved.disableResume();
        if(composeHome!=null){composeHome.setConnecting(true);showHome();homeMessage.setText(tr("Preparing connection","正在准备连接"));}
        connection.connect(new ConnectionProfile(address,selectedPort,username,secret,!compatibility.isChecked(),pipeline.isChecked(),remember.isChecked(),highPerformance.isChecked()));return true;
    }
    private void event(String kind,String value){
        if(performancePanel==null)performancePanel=new PerformancePanel(this,this::savePerformanceReport);
        if(kind.equals("cursor")){
            if(!touchActive&&android.os.SystemClock.uptimeMillis()-lastLocalPointerAt>=CURSOR_ECHO_GRACE_MS){
                String[] position=value.split(",");cursorX=Math.max(0,Math.min(width-1,Float.parseFloat(position[0])));
                cursorY=Math.max(0,Math.min(height-1,Float.parseFloat(position[1])));updateCursor();
            }
            return;
        }
        if(kind.equals("status")&&value.equals("Apple encrypted control transport active"))clipboard.ready(true);
        if(kind.equals("error")&&NativeConnection.permanentFailure(value))saved.autoResume(false);
        debugLog.add(kind,kind.equals("metrics")?value+" "+renderer.counters():value);
        if(kind.equals("status")&&value.startsWith("Native standard VNC connected"))connected=true;
        if(kind.equals("error")||(kind.equals("status")&&value.equals("Native connection ended"))){connected=screenReady=false;resetTextureRate();clipboard.ready(false);trackpad.cancel();cursor.setVisibility(View.INVISIBLE);refreshHud();}
        if(kind.equals("metrics")){
            performancePanel.update(value);
            if(value.startsWith("hp_requested_hz=")){
                HpOffer.DisplayRequest sent=performancePanel.sessionRequest();
                if(sent!=null)activeRequest=sent;
                refreshHud();
            }else if(value.startsWith("hp_posts="))refreshHud();
            return;
        }
        if(performancePanel!=null&&(kind.equals("error")||(kind.equals("status")&&(value.startsWith("Connecting")||value.equals("Native connection ended")))))performancePanel.reset();
        if(kind.equals("protocol"))return;
        if(kind.equals("error")){if(errorShown&&connection.state()!=NativeConnection.State.FAILED)return;errorShown=true;if(!synthetic){keyboardDock.hide();if(composeHome!=null)composeHome.setConnecting(false);showHome();homeMessage.setText(value);}}
        else if(kind.equals("status")&&value.startsWith("Reconnecting in ")){errorShown=false;if(composeHome!=null)composeHome.setConnecting(true);showHome();if(homeMessage!=null)homeMessage.setText(tr(value,"正在等待自动重连 · "+value.substring("Reconnecting in ".length())));}
        else if(kind.equals("status")&&value.startsWith("Connecting")){activeRequest=MediaBufferSettings.sessionDisplayRequest(HpOffer.displayRequest,MediaBufferSettings.current);errorShown=false;if(composeHome!=null){composeHome.setConnecting(true);showHome();homeMessage.setText(value);}else hideHome();}
        else if(kind.equals("status")&&errorShown)return;
        status.setVisibility(connected&&screenReady&&!errorShown?View.GONE:View.VISIBLE);
        if(kind.equals("size")){
            String[] size=value.split(",");int nextWidth=Integer.parseInt(size[0]),nextHeight=Integer.parseInt(size[1]);
            if(!haveFramebuffer||width!=nextWidth||height!=nextHeight){cursorX=nextWidth/2f;cursorY=nextHeight/2f;viewport.reset();}
            width=nextWidth;height=nextHeight;haveFramebuffer=true;fit();
        }else if(kind.equals("frames")){
            boolean firstFrame=!screenReady;screenReady=true;if(firstFrame&&composeHome!=null)composeHome.setConnecting(false);if(haveFramebuffer)getSharedPreferences("maclink-display",0).edit().putInt("last-remote-width",width).putInt("last-remote-height",height).apply();if(firstFrame)hideHome();if(connected){cursor.setVisibility(View.VISIBLE);status.setVisibility(View.GONE);}
            if(!profileSaved&&connection.profile()!=null){profileSaved=true;ConnectionProfile profile=connection.profile();
                if(profile.remember){saved.autoResume(true);saved.save(profile,ok->{if(!ok)android.widget.Toast.makeText(this,getString(R.string.ml_save_failed),android.widget.Toast.LENGTH_LONG).show();else password.setHint(getString(R.string.ml_saved_password));});}}
            status.setText((connection.profile()!=null&&connection.profile().highPerformance?"High Performance":"Native Standard")+" · "+value+" Surface posts");
        }
        else status.setText(value);
        if(kind.equals("status")&&!screenReady&&homeMessage!=null&&home.getVisibility()==View.VISIBLE)homeMessage.setText(value);
        refreshHud();
    }
    private void quickReconnect(){
        ConnectionProfile p=connection.profile();
        if(p==null){android.widget.Toast.makeText(this,tr("Connect first","请先连接设备"),android.widget.Toast.LENGTH_SHORT).show();return;}
        offline();haveFramebuffer=false;viewport.reset();hideHome();errorShown=false;
        status.setText(tr("Reconnecting with display settings…","正在应用显示设置并重新连接…"));status.setVisibility(View.VISIBLE);
        connection.connect(new ConnectionProfile(p.host,p.port,p.username,p.password,p.enhanced,pipeline.isChecked(),p.remember,p.highPerformance));
    }
    private boolean snapshotBusy;
    private void exportSnapshot(){
        if(snapshotBusy)return;
        if(!connected||!screenReady||connection.profile()==null||!connection.profile().highPerformance){android.widget.Toast.makeText(this,tr("Connect HPSS first","请先连接 HPSS"),0).show();return;}
        snapshotBusy=true;
        boolean accepted=HighPerformance.requestSnapshot((rgba,w,h)->{
            if(rgba==null){runOnUiThread(()->{snapshotBusy=false;if(!isDestroyed())android.widget.Toast.makeText(this,tr("No complete frame","暂无完整画面"),0).show();});return;}
            new Thread(()->{
                boolean ok=false;
                try{RawSnapshot.save(getApplicationContext(),rgba,w,h);ok=true;}catch(Exception|OutOfMemoryError ignored){}
                final boolean saved=ok;
                runOnUiThread(()->{snapshotBusy=false;if(!isDestroyed())android.widget.Toast.makeText(this,saved?tr("PNG saved to Pictures/MacLink","PNG 已保存到 Pictures/MacLink"):tr("PNG export failed","PNG 导出失败"),1).show();});
            },"maclink-png").start();
        });
        if(!accepted){snapshotBusy=false;android.widget.Toast.makeText(this,tr("Snapshot unavailable","截图暂不可用"),0).show();}
    }
    private void showAudioSettings(){MacLinkMediaSettings.audio(this);}
    private void viewerAction(String action){
        switch(action){
            case "input-mode":trackpad.setDirect(!trackpad.direct());touchActive=false;break;
            case "keyboard":trackpad.cancel();keyboardDock.toggle();break;
            case "drag-lock":
                if(connected)trackpad.setDragLocked(!trackpad.dragLocked());else android.widget.Toast.makeText(this,getString(R.string.ml_connect_first),android.widget.Toast.LENGTH_SHORT).show();break;
            case "connection":trackpad.cancel();keyboardDock.hide();connectionDialog();break;
            case "refresh":if(connection.profile()!=null&&connection.profile().highPerformance&&!MediaBufferSettings.sessionDisplayRequest(HpOffer.displayRequest,MediaBufferSettings.current).equals(activeRequest))quickReconnect();else connection.input(NativeRfb::refresh);break;
            case "reconnect":quickReconnect();break;
            case "save-device":{
                ConnectionProfile p=connection.profile();if(!connected||!screenReady||p==null){android.widget.Toast.makeText(this,tr("Connect first","请先连接设备"),android.widget.Toast.LENGTH_SHORT).show();break;}
                ConnectionProfile stored=new ConnectionProfile(p.host,p.port,p.username,p.password,p.enhanced,pipeline.isChecked(),true,p.highPerformance);
                saved.save(stored,ok->{if(ok){connection.rememberCurrent(stored);remember.setChecked(true);password.setHint(getString(R.string.ml_saved_password));}android.widget.Toast.makeText(this,ok?tr("Device and credentials saved","设备及账号密码已安全保存"):getString(R.string.ml_save_failed),android.widget.Toast.LENGTH_SHORT).show();});break;
            }
            case "clipboard-get":clipboard.request();break;
            case "clipboard-send":clipboard.phone(true);break;
            case "display-settings":{
                if(composeHome!=null&&!synthetic){openComposeSettings();break;}
                HpOffer.DisplayRequest current=HpOffer.displayRequest;
                LinearLayout fields=new LinearLayout(this);fields.setOrientation(LinearLayout.VERTICAL);fields.setPadding(dp(20),dp(12),dp(20),dp(12));
                EditText w=new EditText(this),h=new EditText(this);w.setInputType(2);h.setInputType(2);w.setHint(tr("Width","宽度"));h.setHint(tr("Height","高度"));w.setText(""+current.width());h.setText(""+current.height());
                fields.addView(w);fields.addView(h);
                android.widget.Spinner rate=new android.widget.Spinner(this);rate.setAdapter(new android.widget.ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"60 Hz","30 Hz",tr("120 Hz (Experimental)","120 Hz（实验性）")}));rate.setSelection(current.hz()==120?2:current.hz()==30?1:0);fields.addView(rate);
                android.content.SharedPreferences prefs=getSharedPreferences("maclink-display",0);
                android.view.Display display=getDisplay();
                android.view.Display.Mode mode=display==null?null:display.getMode();
                int pw=mode==null?getResources().getDisplayMetrics().widthPixels:mode.getPhysicalWidth();
                int ph=mode==null?getResources().getDisplayMetrics().heightPixels:mode.getPhysicalHeight();
                int padW=Math.max(pw,ph),padH=Math.min(pw,ph);
                int macW=prefs.getInt("last-remote-width",0),macH=prefs.getInt("last-remote-height",0);
                if(connected&&screenReady&&haveFramebuffer){macW=width;macH=height;}
                final int remoteW=macW,remoteH=macH;
                TextView baseLabel=new TextView(this);fields.addView(baseLabel);
                final int[] base={current.width(),current.height()};
                final String[] baseName={tr("Saved resolution","已保存分辨率")};
                android.widget.SeekBar scale=new android.widget.SeekBar(this);scale.setMax(150);scale.setProgress(50);
                TextView scaleLabel=new TextView(this);
                Runnable applyScale=()->{
                    double factor=(50+scale.getProgress())/100.0;
                    int nw=(int)Math.round(base[0]*factor/2)*2,nh=(int)Math.round(base[1]*factor/2)*2;
                    w.setText(String.valueOf(nw));h.setText(String.valueOf(nh));
                    baseLabel.setText(baseName[0]+" · "+base[0]+" × "+base[1]);
                    boolean valid=true;try{new HpOffer.DisplayRequest(nw,nh,60);}catch(IllegalArgumentException e){valid=false;}
                    scaleLabel.setText((50+scale.getProgress())+"% · "+nw+" × "+nh+(valid?"":tr(" · Outside supported range"," · 超出允许范围")));
                };
                java.util.function.BiConsumer<int[],String> selectBase=(size,name)->{base[0]=size[0];base[1]=size[1];baseName[0]=name;scale.setProgress(50);applyScale.run();};
                Button pad=new Button(this);pad.setText(tr("Pad screen","本机屏幕")+" · "+padW+" × "+padH);fields.addView(pad);pad.setOnClickListener(v->selectBase.accept(new int[]{padW,padH},tr("Pad screen (landscape)","本机屏幕（横屏）")));
                Button remote=new Button(this);remote.setText((connected&&screenReady?tr("Current remote desktop","当前远程桌面"):tr("Last remote desktop","上次远程桌面"))+(remoteW>0&&remoteH>0?" · "+remoteW+" × "+remoteH:tr(" · Unavailable"," · 尚无记录")));remote.setEnabled(remoteW>0&&remoteH>0);fields.addView(remote);remote.setOnClickListener(v->selectBase.accept(new int[]{remoteW,remoteH},tr("Remote desktop","远程桌面")));
                Button custom=new Button(this);custom.setText(tr("Use entered size as base","使用输入尺寸作为缩放基准"));fields.addView(custom);custom.setOnClickListener(v->{try{int bw=Integer.parseInt(w.getText().toString()),bh=Integer.parseInt(h.getText().toString());new HpOffer.DisplayRequest(bw,bh,60);selectBase.accept(new int[]{bw,bh},tr("Custom base","自定义基准"));}catch(IllegalArgumentException e){w.setError(tr("Invalid dimensions","分辨率超出允许范围"));}});
                fields.addView(scaleLabel);fields.addView(scale);
                scale.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(android.widget.SeekBar bar,int progress,boolean fromUser){if(fromUser)applyScale.run();}public void onStartTrackingTouch(android.widget.SeekBar bar){}public void onStopTrackingTouch(android.widget.SeekBar bar){}});
                baseLabel.setText(baseName[0]+" · "+base[0]+" × "+base[1]);scaleLabel.setText("100%");
                Button reset=new Button(this);reset.setText(tr("Default 1920 × 1080","恢复默认 1920 × 1080"));fields.addView(reset);reset.setOnClickListener(v->{selectBase.accept(new int[]{1920,1080},tr("Default","默认"));rate.setSelection(0);});
                android.widget.ScrollView displayScroll=new android.widget.ScrollView(this);displayScroll.addView(fields);
                AlertDialog dialog=new AlertDialog.Builder(this).setTitle(tr("Virtual display","虚拟显示器")).setView(displayScroll).setNegativeButton(tr("Cancel","取消"),null).setPositiveButton(tr("Save","保存"),null).create();
                dialog.setOnShowListener(v->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(button->{
                    try{HpOffer.DisplayRequest request=new HpOffer.DisplayRequest(Integer.parseInt(w.getText().toString()),Integer.parseInt(h.getText().toString()),rate.getSelectedItemPosition()==2?120:rate.getSelectedItemPosition()==1?30:60);
                        HpOffer.displayRequest=request;getSharedPreferences("maclink-display",0).edit().putInt("width",request.width()).putInt("height",request.height()).putInt("hz",request.hz()).putBoolean("retina",request.hiDpi()).apply();
                        dialog.dismiss();
                        if(connected&&screenReady&&connection.profile()!=null&&connection.profile().highPerformance&&!MediaBufferSettings.sessionDisplayRequest(request,MediaBufferSettings.current).equals(activeRequest)){
                            new AlertDialog.Builder(this).setTitle(tr("Apply display settings","应用显示设置")).setMessage(tr("Reconnect now using the current Mac credentials?","使用当前 Mac 的账号密码快速重连并应用新分辨率和刷新率？")).setPositiveButton(tr("Reconnect now","立即重连"),(d,which)->quickReconnect()).setNegativeButton(tr("Later","稍后"),null).show();
                        }else android.widget.Toast.makeText(this,tr("Saved for the next HPSS connection","已保存，下次 HPSS 连接生效"),android.widget.Toast.LENGTH_SHORT).show();
                    }catch(IllegalArgumentException invalid){w.setError(tr("Invalid dimensions","分辨率超出允许范围"));}
                }));dialog.show();break;
            }
            case "hide-toolbar":if(composeViewer!=null)composeViewer.setHidden(true);break;
            case "immersive-view":hudEnabled=false;getSharedPreferences("maclink-video",0).edit().putBoolean("live-hud",false).apply();refreshHud();if(composeViewer!=null)composeViewer.setHidden(true);break;
            case "media-buffers":mediaBufferSettings();break;
            case "audio-settings":showAudioSettings();break;
            case "hud":hudEnabled=!hudEnabled;getSharedPreferences("maclink-video",0).edit().putBoolean("live-hud",hudEnabled).apply();refreshHud();break;
            case "snapshot":exportSnapshot();break;
            case "performance":if(performancePanel==null)performancePanel=new PerformancePanel(this,this::savePerformanceReport);performancePanel.show();break;
            case "log":showDebugLog();break;
            case "pipeline":pipeline.setChecked(!pipeline.isChecked());break;
            case "pointer-settings":trackpad.cancel();if(synthetic)PointerSettings.show(this,trackpad);else MacLinkInputSettings.show(this,trackpad::setPointerSpeed,trackpad::setScrollSpeed);break;
            case "scroll":trackpad.cancel();if(synthetic)ScrollSettings.show(this,speed->trackpad.setScrollSpeed(speed));else MacLinkInputSettings.show(this,trackpad::setPointerSpeed,trackpad::setScrollSpeed);break;
            case "disconnect":stop();break;
            case "fit":releaseMouse();trackpad.cancel();viewport.reset();applyViewport();break;
            case "fill":releaseMouse();trackpad.cancel();viewport.fill();applyViewport();break;
            case "zoom-in":case "zoom-out":
                releaseMouse();trackpad.cancel();touchActive=false;viewport.zoomBy(action.equals("zoom-in")?1.4f:1/1.4f,texture.getWidth()/2f,texture.getHeight()/2f);applyViewport();break;
            case "help":new AlertDialog.Builder(this).setTitle("Desktop gestures")
                .setMessage("Use the PAD / TOUCH button to switch input modes. Trackpad is the default. In touch mode, tap the target directly; slide one finger to drag or select text. Two-finger scrolling and pinch zoom work in both modes.\n\nIn trackpad mode: slide one finger to move the pointer. Tap to click. Double-tap with one finger, keep it down after the second tap, then slide to drag. Lift to release.\n\nFor longer text selections, enable Drag lock in the menu, slide one finger (lift and reposition as needed), then turn Drag lock off to release.\n\nSlide two fingers together to scroll; tap with two fingers to right-click.\n\nPinch to zoom. When zoomed in, the view follows your pointer near its edges—keep using one finger to reach the rest of the desktop.\n\nUse Fit desktop to show the whole screen.")
                .setPositiveButton("Done",null).show();break;
        }
    }
    private void fit(){viewport.resize(texture.getWidth(),texture.getHeight(),width,height);if(trackpad==null||!trackpad.direct())viewport.follow(cursorX,cursorY);applyViewport();}
    private void applyViewport(){renderer.apply(viewport);updateCursor();}
    private void updateCursor(){cursor.position(width,height,cursorX,cursorY);}
    private boolean mouse(MotionEvent e){
        if(!e.isFromSource(android.view.InputDevice.SOURCE_MOUSE))return false;
        if(!connected||!screenReady)return true;
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_HOVER_EXIT){releaseMouse();return true;}
        if(!viewport.contains(e.getX(),e.getY())&&mouseButtons==0)return true;
        cursorX=viewport.remoteX(e.getX());cursorY=viewport.remoteY(e.getY());
        if(action==MotionEvent.ACTION_SCROLL){
            lastLocalPointerAt=android.os.SystemClock.uptimeMillis();updateCursor();
            mouseWheelY+=e.getAxisValue(MotionEvent.AXIS_VSCROLL);mouseWheelX+=e.getAxisValue(MotionEvent.AXIS_HSCROLL);
            mouseWheelY=mouseWheel(mouseWheelY,8,16);mouseWheelX=mouseWheel(mouseWheelX,64,32);return true;
        }
        int state=e.getButtonState();int next=(state&MotionEvent.BUTTON_PRIMARY)!=0?1:0;
        if((state&MotionEvent.BUTTON_TERTIARY)!=0)next|=2;
        if((state&MotionEvent.BUTTON_SECONDARY)!=0)next|=4;
        if(action==MotionEvent.ACTION_UP)next=0;
        if(mouseButtons==0&&next!=0){trackpad.cancel();touchActive=false;}
        mouseButtons=next;lastLocalPointerAt=android.os.SystemClock.uptimeMillis();updateCursor();
        connection.input(h->NativeRfb.pointer(h,(int)cursorX,(int)cursorY,mouseButtons));return true;
    }
    private float mouseWheel(float amount,int positive,int negative){
        for(int i=0;i<16&&Math.abs(amount)>=1;i++){int mask=amount>0?positive:negative;connection.input(h->NativeRfb.wheel(h,(int)cursorX,(int)cursorY,mask));amount+=amount>0?-1:1;}return Math.max(-1,Math.min(1,amount));
    }
    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event){
        if(!hasWindowFocus()||getCurrentFocus() instanceof EditText||!connected||!screenReady||(home!=null&&home.getVisibility()==View.VISIBLE)||
            (connectionPanel!=null&&connectionPanel.isShowing())||
            (debugDialog!=null&&debugDialog.isShowing())||(performancePanel!=null&&performancePanel.showing())||
            event.getDeviceId()<0||!event.isFromSource(android.view.InputDevice.SOURCE_KEYBOARD))
            return super.dispatchKeyEvent(event);
        int code=event.getKeyCode();
        if(code==android.view.KeyEvent.KEYCODE_BACK||code==android.view.KeyEvent.KEYCODE_HOME||
            code==android.view.KeyEvent.KEYCODE_VOLUME_UP||code==android.view.KeyEvent.KEYCODE_VOLUME_DOWN||
            code==android.view.KeyEvent.KEYCODE_VOLUME_MUTE)return super.dispatchKeyEvent(event);
        int symbol=PhysicalKeys.symbol(event);
        if(symbol==0)return super.dispatchKeyEvent(event);
        if(event.getAction()==android.view.KeyEvent.ACTION_DOWN){
            connection.keys(PhysicalKeys.batch(symbol,event.isCtrlPressed(),event.isAltPressed(),event.isMetaPressed(),event.isShiftPressed()));
        }
        return true;
    }
    private void releaseMouse(){if(mouseButtons!=0){mouseButtons=0;connection.input(h->NativeRfb.pointer(h,(int)cursorX,(int)cursorY,0));}mouseWheelX=mouseWheelY=0;}
    private boolean touch(View view,MotionEvent event){
        if(event.isFromSource(android.view.InputDevice.SOURCE_MOUSE))return mouse(event);
        if(!connected||!screenReady)return true;
        if(event.getActionMasked()==MotionEvent.ACTION_DOWN)releaseMouse();
        int action=event.getActionMasked(),index=event.getActionIndex();
        if(action==MotionEvent.ACTION_DOWN)ignoreTouch=trackpad.direct()&&!viewport.contains(event.getX(),event.getY());
        if(ignoreTouch){if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){ignoreTouch=false;touchActive=false;}return true;}
        if(action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_POINTER_DOWN){
            touchActive=true;trackpad.down(event.getPointerId(index),event.getX(index),event.getY(index),event.getEventTime());
        }else if(action==MotionEvent.ACTION_MOVE){
            int count=event.getPointerCount();int[] ids=new int[count];float[] xs=new float[count],ys=new float[count];
            for(int i=0;i<count;i++){ids[i]=event.getPointerId(i);xs[i]=event.getX(i);ys[i]=event.getY(i);}
            trackpad.moveContacts(ids,xs,ys,event.getEventTime());
        }else if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_POINTER_UP){
            trackpad.up(event.getPointerId(index),event.getEventTime());touchActive=action!=MotionEvent.ACTION_UP;
        }else if(action==MotionEvent.ACTION_CANCEL){trackpad.cancel();touchActive=false;}
        return true;
    }
    private void pointer(int buttons){lastLocalPointerAt=android.os.SystemClock.uptimeMillis();if(trackpad==null||!trackpad.direct())viewport.follow(cursorX,cursorY);applyViewport();connection.input(handle->NativeRfb.pointer(handle,(int)cursorX,(int)cursorY,buttons));}
    private void offline(){if(composeViewer!=null)composeViewer.closePanel();
        releaseMouse();ignoreTouch=false;if(performancePanel!=null)performancePanel.reset();
        if(keyboardDock!=null)keyboardDock.hide();connected=screenReady=false;resetTextureRate();refreshHud();touchActive=false;clipboard.ready(false);
        if(trackpad!=null)trackpad.cancel();if(cursor!=null)cursor.setVisibility(View.INVISIBLE);
    }
    private void stop(){if(keyboardDock!=null)keyboardDock.hide();offline();connection.disconnect();saved.autoResume(false);if(composeHome!=null){composeHome.setConnecting(false);composeHome.closeEditor();}showHome();if(homeMessage!=null)homeMessage.setText("");}
    @Override public void onSurfaceTextureAvailable(SurfaceTexture value,int width,int height){surface=new Surface(value);fit();updateDisplayMode();connection.surface(surface);}
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture value){debugLog.add("status","Texture surface destroyed");offline();connection.surface(null);surface=null;ratedSurface=null;requestedSurfaceHz=-1;return true;}
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture value,int width,int height){fit();}
    private long textureSampleAt,lastTextureTimestamp;
    private int textureUpdates;
    private float textureUpdateFps=Float.NaN;
    private void resetTextureRate(){
        textureSampleAt=lastTextureTimestamp=0;textureUpdates=0;textureUpdateFps=Float.NaN;
    }
    private void sampleTextureRate(){
        if(textureSampleAt==0)return;
        long elapsed=android.os.SystemClock.elapsedRealtime()-textureSampleAt;
        if(elapsed<1000)return;
        textureUpdateFps=1000f*textureUpdates/elapsed;
        textureSampleAt+=elapsed;
        textureUpdates=0;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture value){
        if(!connected||!screenReady||!resumed)return;
        long timestamp=value.getTimestamp();
        if(timestamp==0||timestamp==lastTextureTimestamp)return;
        lastTextureTimestamp=timestamp;
        if(textureSampleAt==0)textureSampleAt=android.os.SystemClock.elapsedRealtime();
        textureUpdates++;
    }
    @Override public void onWindowFocusChanged(boolean focused){super.onWindowFocusChanged(focused);if(focused)ViewerControls.immersive(this);else {releaseMouse();if(trackpad!=null)trackpad.cancel();touchActive=false;if(keyboardDock!=null)keyboardDock.stopRepeating();}if(clipboard!=null)clipboard.focus(focused&&resumed);}
    @Override protected void onSaveInstanceState(Bundle state){
        super.onSaveInstanceState(state);
        state.putString("maclink-pending-performance-report",pendingPerformanceReport);
    }
    @Override protected void onStart(){super.onStart();thermalMonitor.start();}
    @Override protected void onResume(){super.onResume();hudHandler.removeCallbacks(hudTick);hudHandler.post(hudTick);resumed=true;updateDisplayCapacity();clipboard.focus(hasWindowFocus());connection.foreground(true);updateScreenAwake();}
    @Override protected void onPause(){hudHandler.removeCallbacks(hudTick);resumed=false;resetTextureRate();updateDisplayMode();clipboard.focus(false);releaseMouse();if(trackpad!=null)trackpad.cancel();touchActive=false;if(keyboardDock!=null)keyboardDock.stopRepeating();super.onPause();}
    @Override protected void onStop(){debugLog.add("status","Activity stopped; suspending connection");offline();connection.foreground(false);thermalMonitor.stop();getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);super.onStop();}
    @Override protected void onDestroy(){hudHandler.removeCallbacks(hudTick);if(performancePanel!=null)performancePanel.close();connection.close();saved.close();super.onDestroy();}
}
