package dev.ivnc.nativeclient;
public final class HpAudioJitterTest {
    static void check(boolean ok){if(!ok)throw new AssertionError("audio jitter");}
    static void put(HpAudioJitter j,int seq){j.offer(seq,new byte[]{(byte)seq});}
    static void take(HpAudioJitter j,long now,int seq){byte[] b=j.poll(now);check(b!=null&&b[0]==(byte)seq);}
    public static void main(String[] args){
        HpAudioJitter j=new HpAudioJitter();
        put(j,10);take(j,0,10);put(j,12);check(j.poll(1)==null);put(j,11);take(j,2,11);take(j,3,12);
        put(j,12);check(j.late==1);put(j,14);check(j.poll(10)==null);check(j.poll(49)==null);take(j,50,14);check(j.skipped==1);
        j.clear();put(j,65535);take(j,0,65535);put(j,1);put(j,0);take(j,1,0);take(j,2,1);
        j.clear();for(int i=0;i<12;i++)put(j,i);check(j.overflow==4);take(j,0,4);
        System.out.println("HP audio jitter tests passed");
    }
}
