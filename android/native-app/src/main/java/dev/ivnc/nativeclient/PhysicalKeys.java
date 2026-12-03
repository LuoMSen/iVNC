package dev.ivnc.nativeclient;

import android.view.KeyEvent;
import java.util.ArrayList;

/** Atomic physical-key chords; never leave remote modifiers held across focus changes. */
final class PhysicalKeys {
    static int symbol(KeyEvent e){
        int k=e.getKeyCode();
        if(k>=KeyEvent.KEYCODE_F1&&k<=KeyEvent.KEYCODE_F12)return 0xffbe+k-KeyEvent.KEYCODE_F1;
        switch(k){
            case KeyEvent.KEYCODE_DEL:return 0xff08;
            case KeyEvent.KEYCODE_FORWARD_DEL:return 0xffff;
            case KeyEvent.KEYCODE_ENTER:case KeyEvent.KEYCODE_NUMPAD_ENTER:return 0xff0d;
            case KeyEvent.KEYCODE_TAB:return 0xff09;
            case KeyEvent.KEYCODE_ESCAPE:return 0xff1b;
            case KeyEvent.KEYCODE_DPAD_LEFT:return 0xff51;
            case KeyEvent.KEYCODE_DPAD_UP:return 0xff52;
            case KeyEvent.KEYCODE_DPAD_RIGHT:return 0xff53;
            case KeyEvent.KEYCODE_DPAD_DOWN:return 0xff54;
            case KeyEvent.KEYCODE_MOVE_HOME:return 0xff50;
            case KeyEvent.KEYCODE_MOVE_END:return 0xff57;
            case KeyEvent.KEYCODE_PAGE_UP:return 0xff55;
            case KeyEvent.KEYCODE_PAGE_DOWN:return 0xff56;
            case KeyEvent.KEYCODE_SHIFT_LEFT:case KeyEvent.KEYCODE_SHIFT_RIGHT:
            case KeyEvent.KEYCODE_CTRL_LEFT:case KeyEvent.KEYCODE_CTRL_RIGHT:
            case KeyEvent.KEYCODE_ALT_LEFT:case KeyEvent.KEYCODE_ALT_RIGHT:
            case KeyEvent.KEYCODE_META_LEFT:case KeyEvent.KEYCODE_META_RIGHT:return 0;
            default:
                int c=e.getUnicodeChar(e.getMetaState()&~(KeyEvent.META_CTRL_MASK|KeyEvent.META_ALT_MASK|KeyEvent.META_META_MASK|KeyEvent.META_SHIFT_MASK));
                if(c<32||c>0x10ffff)return 0;
                return c<=255?c:0x01000000|c;
        }
    }
    static int[] batch(int symbol,boolean ctrl,boolean alt,boolean meta,boolean shift){
        ArrayList<Integer> keys=new ArrayList<>();
        if(ctrl)keys.add(NativeKeyboard.CTRL);
        if(alt)keys.add(NativeKeyboard.ALT);
        if(meta)keys.add(NativeKeyboard.CMD);
        if(shift)keys.add(NativeKeyboard.SHIFT);
        int count=keys.size();keys.add(symbol);keys.add(-symbol);
        for(int i=count-1;i>=0;i--)keys.add(-keys.get(i));
        return keys.stream().mapToInt(Integer::intValue).toArray();
    }
}
