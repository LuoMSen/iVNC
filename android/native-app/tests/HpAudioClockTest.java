package dev.ivnc.nativeclient;
public final class HpAudioClockTest {
    static void eq(long actual,long expected){if(actual!=expected)throw new AssertionError(actual+" != "+expected);}
    public static void main(String[] args){
        for(long step:new long[]{320,441,480,882,960}){
            HpAudioClock c=new HpAudioClock();
            long start=0xfffffff0L;
            for(int i=0;i<=8;i++)eq(c.advance(65530+i,(start+i*step)&0xffffffffL),i*20000L);
            eq(c.rate(),step*50);
            eq(c.advance(65540,(start+10*step)&0xffffffffL),200000);
            eq(c.advance(65540,123),200000);
            eq(c.advance(65539,456),200000);
            eq(c.advance(65541,0),220000);
            eq(c.advance(66541,-1),5220000);
        }
        HpAudioClock c=new HpAudioClock();
        eq(c.advance(0,0),0);
        for(int i=1;i<=7;i++)c.advance(i,i*480);
        eq(c.rate(),0);
        c.advance(8,-1);c.advance(9,4320);c.advance(10,4800);
        eq(c.rate(),0);
        System.out.println("HP audio clock tests passed");
    }
}
