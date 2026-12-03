package dev.ivnc.nativeclient;
import android.app.Activity;
import android.app.AlertDialog;
import android.widget.*;
final class PointerSettings {
    private static final String PREF="viewer-input";
    static void apply(Activity a,NativeTrackpad pad){
        android.content.SharedPreferences p=a.getSharedPreferences(PREF,0);
        pad.setPointerSpeed(p.getInt("pointer-speed",100),p.getBoolean("pointer-acceleration",false));
    }
    static void show(Activity a,NativeTrackpad pad){
        boolean zh=a.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("zh");
        android.content.SharedPreferences p=a.getSharedPreferences(PREF,0);
        LinearLayout body=new LinearLayout(a);body.setOrientation(LinearLayout.VERTICAL);
        int d=Math.round(24*a.getResources().getDisplayMetrics().density);body.setPadding(d,d,d,d);
        TextView label=new TextView(a);body.addView(label);
        SeekBar speed=new SeekBar(a);speed.setMax(45);speed.setProgress(Math.max(0,Math.min(45,(p.getInt("pointer-speed",100)-25)/5)));body.addView(speed);
        String prefix=zh?"指针速度：":"Pointer speed: ";label.setText(prefix+(25+5*speed.getProgress())+"%");
        speed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int value,boolean user){label.setText(prefix+(25+5*value)+"%");}
            public void onStartTrackingTouch(SeekBar b){}
            public void onStopTrackingTouch(SeekBar b){}
        });
        CheckBox accel=new CheckBox(a);accel.setText(zh?"指针加速度":"Pointer acceleration");accel.setChecked(p.getBoolean("pointer-acceleration",false));body.addView(accel);
        new AlertDialog.Builder(a).setTitle(zh?"触控板设置":"Trackpad settings").setView(body)
            .setNegativeButton(zh?"取消":"Cancel",null)
            .setNeutralButton(zh?"恢复默认":"Reset",(dialog,which)->{p.edit().remove("pointer-speed").remove("pointer-acceleration").apply();apply(a,pad);})
            .setPositiveButton(zh?"保存":"Save",(dialog,which)->{p.edit().putInt("pointer-speed",25+5*speed.getProgress()).putBoolean("pointer-acceleration",accel.isChecked()).apply();apply(a,pad);}).show();
    }
}
