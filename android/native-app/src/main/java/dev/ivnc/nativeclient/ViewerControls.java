package dev.ivnc.nativeclient;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class ViewerControls {
    private static int dp(Activity a,int n){return Math.round(n*a.getResources().getDisplayMetrics().density);}
    private static String tr(Activity a,String en,String cn){return a.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("zh")?cn:en;}
    static void immersive(Activity a){
        android.view.WindowInsetsController c=a.getWindow().getDecorView().getWindowInsetsController();
        if(c!=null){c.hide(android.view.WindowInsets.Type.systemBars());c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);}
    }
    static void reserved(FrameLayout root,int bottom){
        View bar=root.findViewWithTag("maclink-toolbar");if(bar==null)return;
        android.view.WindowInsets insets=root.getRootWindowInsets();
        int safe=insets==null?0:insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout()).bottom;
        FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)bar.getLayoutParams();
        int margin=Math.max(safe,bottom)+Math.round(8*root.getResources().getDisplayMetrics().density);
        if(lp.bottomMargin!=margin){lp.bottomMargin=margin;bar.setLayoutParams(lp);}
    }
    private static GradientDrawable bg(Activity a,int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(a,radius));return d;}
    private static Button key(Activity a,LinearLayout row,String label,String tag,String desc){
        Button b=new Button(a);b.setText(label);b.setAllCaps(false);b.setTextSize(14);b.setTextColor(0xfff4f6fa);b.setPadding(dp(a,4),0,dp(a,4),0);b.setMinWidth(0);b.setMinimumWidth(0);b.setBackground(bg(a,0xff303641,12));b.setContentDescription(desc);if(tag!=null)b.setTag(tag);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(a,52),dp(a,48));lp.setMargins(dp(a,2),0,dp(a,2),0);row.addView(b,lp);return b;
    }
    static void attach(Activity a,FrameLayout root,Supplier<String> status,Supplier<Boolean> pipeline,Supplier<Boolean> dragging,Supplier<Boolean> direct,java.util.function.IntSupplier reserved,Consumer<String> action){
        LinearLayout bar=new LinearLayout(a);bar.setGravity(Gravity.CENTER);bar.setPadding(dp(a,4),dp(a,4),dp(a,4),dp(a,4));bar.setBackground(bg(a,0xe622262e,24));bar.setTag("maclink-toolbar");
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);root.addView(bar,lp);
        Button mode=key(a,bar,"PAD","native-input-mode","Input mode");
        Button keyboard=key(a,bar,"⌨","native-keyboard-button",tr(a,"Open keyboard","打开键盘"));
        Button fit=key(a,bar,"⛶",null,tr(a,"Fit desktop","适应屏幕"));
        Button menu=key(a,bar,"⋯","native-viewer-menu",tr(a,"Viewer options","远程控制"));
        Button collapse=key(a,bar,"⌄",null,tr(a,"Collapse toolbar","收起工具栏"));
        inputMode(mode,direct.get());
        mode.setOnClickListener(v->{action.accept("input-mode");inputMode(mode,direct.get());});
        keyboard.setOnClickListener(v->action.accept("keyboard"));fit.setOnClickListener(v->action.accept("fit"));
        menu.setOnClickListener(v->panel(a,status,pipeline,dragging,action));
        collapse.setOnClickListener(v->{boolean expand=mode.getVisibility()!=View.VISIBLE;for(View child:new View[]{mode,keyboard,fit,menu})child.setVisibility(expand?View.VISIBLE:View.GONE);collapse.setText(expand?"⌄":"⌃");collapse.setContentDescription(expand?tr(a,"Collapse toolbar","收起工具栏"):tr(a,"Expand toolbar","展开工具栏"));});
        bar.setOnApplyWindowInsetsListener((v,i)->{reserved(root,reserved.getAsInt());return i;});reserved(root,reserved.getAsInt());
    }
    private static void panel(Activity a,Supplier<String> status,Supplier<Boolean> pipeline,Supplier<Boolean> dragging,Consumer<String> action){
        LinearLayout body=new LinearLayout(a);body.setOrientation(LinearLayout.VERTICAL);body.setPadding(dp(a,16),dp(a,8),dp(a,16),dp(a,8));
        ScrollView scroll=new ScrollView(a);scroll.addView(body);
        AlertDialog dialog=new AlertDialog.Builder(a).setTitle(tr(a,"Remote controls","远程控制")).setMessage(status.get()).setView(scroll).setNegativeButton(tr(a,"Close","关闭"),null).create();
        String[][][] groups={{{"Display","显示",""},{"Zoom in","放大","zoom-in"},{"Zoom out","缩小","zoom-out"},{"Fit desktop","完整显示","fit"},{"Fill screen","铺满屏幕","fill"},{"Refresh desktop","刷新桌面","refresh"}},{{"Input","输入",""},{"Drag lock"+(dragging.get()?" ✓":""),"拖拽锁定"+(dragging.get()?" ✓":""),"drag-lock"},{"Trackpad settings","触控板设置","pointer-settings"},{"Scroll sensitivity","滚动灵敏度","scroll"},{"Gesture help","手势帮助","help"}},{{"Clipboard","剪贴板",""},{"Get Mac clipboard","获取 Mac 剪贴板","clipboard-get"},{"Send Pad clipboard","发送 Pad 剪贴板","clipboard-send"}},{{"Connection","连接",""},{"Connection settings","连接设置","connection"},{"Pipeline updates"+(pipeline.get()?" ✓":""),"流水线更新"+(pipeline.get()?" ✓":""),"pipeline"},{"Performance","性能监控","performance"},{"Toggle live HUD","切换实时性能 HUD","hud"},{"HEVC capabilities","HEVC 解码能力","codec-capabilities"},{"Decoder settings","解码器设置","decoder-settings"},{"Virtual display","虚拟显示器","display-settings"},{"Debug log","调试日志","log"},{"Disconnect","断开连接","disconnect"}}};
        for(String[][] group:groups){TextView title=new TextView(a);title.setText(tr(a,group[0][0],group[0][1]));title.setTextSize(13);title.setPadding(0,dp(a,12),0,dp(a,4));body.addView(title);
            for(int i=1;i<group.length;i++){String[] item=group[i];Button b=new Button(a);b.setAllCaps(false);b.setText(tr(a,item[0],item[1]));b.setMinHeight(dp(a,48));body.addView(b);b.setOnClickListener(v->{dialog.dismiss();action.accept(item[2]);});}}
        dialog.show();
        android.view.Window w=dialog.getWindow();if(w!=null){boolean landscape=a.getResources().getConfiguration().orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE;w.setGravity(landscape?Gravity.END|Gravity.CENTER_VERTICAL:Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);w.setLayout(Math.min(dp(a,420),a.getResources().getDisplayMetrics().widthPixels-dp(a,24)),Math.min(w.getDecorView().getMeasuredHeight()>0?w.getDecorView().getMeasuredHeight():dp(a,560),a.getResources().getDisplayMetrics().heightPixels-dp(a,48)));}
    }
    private static void inputMode(Button b,boolean direct){b.setText(direct?"TOUCH":"PAD");b.setTextSize(direct?10:14);b.setContentDescription(b.getContext().getString(direct?R.string.ml_mode_touch:R.string.ml_mode_pad));}
}
