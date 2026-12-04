/* Native accessory keys above the Android IME; no WebView or external application UI. */
package dev.ivnc.nativeclient;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** Keeps modifier/navigation keys available alongside normal phone typing. */
final class KeyboardDock {
    private final Activity activity;
    private final FrameLayout root;
    private final LinearLayout panel;
    private final RemoteKeyInput input;
    private final NativeKeyboard keyboard;
    private final Consumer<Integer> reserved;
    private final Map<Integer,Button> modifiers=new HashMap<>();
    private int imeBottom;
    private final RepeatingKeys repeating;
    KeyboardDock(Activity activity,FrameLayout root,NativeKeyboard keyboard,Consumer<Integer> reserved){
        this.activity=activity;this.root=root;this.keyboard=keyboard;this.reserved=reserved;repeating=new RepeatingKeys(keyboard,this::result);
        panel=new LinearLayout(activity);panel.setOrientation(LinearLayout.VERTICAL);panel.setBackgroundColor(0xf020242c);panel.setPadding(dp(8),dp(6),dp(8),dp(6));panel.setTag("native-keyboard-dock");panel.setVisibility(View.GONE);
        FrameLayout.LayoutParams layout=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);root.addView(panel,layout);
        LinearLayout keys=row();
        modifier(keys,"Ctrl",NativeKeyboard.CTRL);modifier(keys,"Alt",NativeKeyboard.ALT);modifier(keys,"⌘",NativeKeyboard.CMD);modifier(keys,"Shift",NativeKeyboard.SHIFT);
        key(keys,"←",0xff51);key(keys,"↑",0xff52);key(keys,"↓",0xff54);key(keys,"→",0xff53);
        LinearLayout extra=row();View extraRow=(View)extra.getParent();extraRow.setVisibility(View.GONE);
        key(extra,"Esc",0xff1b);key(extra,"Tab",0xff09);key(extra,"Enter",0xff0d);key(extra,"⌫",0xff08);
        key(extra,"Home",0xff50);key(extra,"End",0xff57);key(extra,"PgUp",0xff55);key(extra,"PgDn",0xff56);key(extra,"Delete",0xffff);
        for(int i=1;i<=12;i++)key(extra,"F"+i,0xffbd+i);
        LinearLayout typing=new LinearLayout(activity);panel.addView(typing);
        input=new RemoteKeyInput(activity,text->result(keyboard.text(text)),symbol->result(keyboard.press(symbol)));
        typing.addView(input,new LinearLayout.LayoutParams(0,-2,1));
        Button more=button(typing,activity.getString(R.string.ml_keyboard_more));more.setOnClickListener(view->extraRow.setVisibility(extraRow.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));
        Button close=button(typing,activity.getString(R.string.ml_keyboard_hide));close.setOnClickListener(view->hide());
        panel.addOnLayoutChangeListener((view,l,t,r,b,ol,ot,or,ob)->reserve());
        root.setOnApplyWindowInsetsListener((view,insets)->{
            imeBottom=insets.getInsets(WindowInsets.Type.ime()).bottom;
            if(layout.bottomMargin!=imeBottom){layout.bottomMargin=imeBottom;panel.setLayoutParams(layout);}reserve();return insets;
        });
    }
    private LinearLayout row(){
        HorizontalScrollView scroll=new HorizontalScrollView(activity);scroll.setHorizontalScrollBarEnabled(false);panel.addView(scroll);
        LinearLayout row=new LinearLayout(activity);scroll.addView(row);return row;
    }
    private void key(LinearLayout row,String label,int symbol){Button button=button(row,label);button.setOnClickListener(view->result(keyboard.press(symbol)));if(symbol>=0xff51&&symbol<=0xff54)repeating.attach(button,symbol);}
    private String tr(String en,String cn){return activity.getResources().getConfiguration().getLocales().get(0).getLanguage().equals("zh")?cn:en;}
    private int dp(int n){return Math.round(n*activity.getResources().getDisplayMetrics().density);}
    private Button button(LinearLayout row,String label){Button button=new Button(activity);button.setText(label);button.setTextSize(14);button.setAllCaps(false);button.setTextColor(0xffeeeeee);button.setMinHeight((int)(48*activity.getResources().getDisplayMetrics().density));button.setMinWidth(0);button.setMinimumWidth((int)(44*activity.getResources().getDisplayMetrics().density));button.setPadding(dp(12),0,dp(12),0);android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();bg.setColor(0xff303641);bg.setCornerRadius(10*activity.getResources().getDisplayMetrics().density);button.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x3378aaff),bg,null));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);lp.setMargins(dp(3),dp(3),dp(3),dp(3));row.addView(button,lp);return button;}
    private void modifier(LinearLayout row,String label,int symbol){Button button=button(row,label);modifiers.put(symbol,button);button.setOnClickListener(view->{keyboard.toggle(symbol);refresh();});}
    private boolean result(boolean accepted){
        if(!accepted)android.widget.Toast.makeText(activity,activity.getString(R.string.ml_input_unavailable),android.widget.Toast.LENGTH_SHORT).show();refresh();return accepted;
    }
    private void refresh(){for(Map.Entry<Integer,Button> entry:modifiers.entrySet()){boolean selected=keyboard.selected(entry.getKey());entry.getValue().setTextColor(selected?0xffffffff:0xffeeeeee);entry.getValue().setBackgroundTintList(android.content.res.ColorStateList.valueOf(selected?0xff3679e8:0xff303641));entry.getValue().setSelected(selected);}}
    private void reserve(){reserved.accept(panel.getVisibility()==View.VISIBLE?panel.getHeight()+imeBottom:0);}
    void toggle(){if(panel.getVisibility()==View.VISIBLE)hide();else show();}
    void show(){panel.setVisibility(View.VISIBLE);input.requestFocus();input.post(()->showIme(10));reserve();}
    private void showIme(int retries){
        if(panel.getVisibility()!=View.VISIBLE)return;
        input.requestFocus();
        if(input.hasWindowFocus()&&input.isAttachedToWindow()){
            android.view.WindowInsetsController controller=input.getWindowInsetsController();if(controller!=null)controller.show(WindowInsets.Type.ime());
            activity.getSystemService(InputMethodManager.class).showSoftInput(input,InputMethodManager.SHOW_IMPLICIT);
        }else if(retries>0)input.postDelayed(()->showIme(retries-1),50);
    }
    void stopRepeating(){repeating.stop();}
    void hide(){repeating.stop();keyboard.clear();input.getText().clear();refresh();panel.setVisibility(View.GONE);activity.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(input.getWindowToken(),0);reserved.accept(0);root.requestFocus();}
    void clear(){repeating.stop();keyboard.clear();input.getText().clear();refresh();}
}
