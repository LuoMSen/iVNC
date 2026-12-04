package dev.ivnc.nativeclient;
import java.util.TreeMap;
final class HpAudioJitter {
    private final TreeMap<Long,Unit> packets=new TreeMap<>();
    private long highest=-1,next=-1,waiting=-1;
    long skipped,late,overflow;
    private final boolean adaptive;
    HpAudioJitter(){this(true);}
    HpAudioJitter(boolean adaptive){this.adaptive=adaptive;}
    private int waitMs=40, stable=0;
    synchronized int targetWaitMs(){return waitMs;}
    record Unit(long index,long timestamp,byte[] data){}
    synchronized void offer(int seq,byte[] data){offer(seq,-1,data);}
    synchronized void offer(int seq,long timestamp,byte[] data){
        long index=HpSrtp.extend(highest,seq);
        if(next>=0&&index<next){late++;if(adaptive)waitMs=Math.min(100,waitMs+10);stable=0;return;}
        highest=Math.max(highest,index);
        if(next<0)next=index;
        if(packets.putIfAbsent(index,new Unit(index,timestamp,data))!=null){late++;return;}
        while(packets.size()>8){long removed=packets.pollFirstEntry().getKey();overflow++;if(removed>=next){skipped+=removed-next+1;next=removed+1;waiting=-1;}}
    }
    synchronized byte[] poll(long now){Unit u=pollUnit(now);return u==null?null:u.data();}
    synchronized Unit pollUnit(long now){
        Unit data=packets.remove(next);
        if(data!=null){next++;waiting=-1;if(adaptive&&++stable>=500){waitMs=Math.max(40,waitMs-5);stable=0;}return data;}
        if(packets.isEmpty()){waiting=-1;return null;}
        if(waiting<0)waiting=now;
        if(now-waiting<waitMs&&packets.size()<Math.min(7,Math.max(4,(waitMs+19)/20+1)))return null;
        stable=0;
        long first=packets.firstKey();skipped+=Math.max(0,first-next);next=first+1;waiting=-1;return packets.pollFirstEntry().getValue();
    }
    synchronized void clear(){packets.clear();highest=next=waiting=-1;waitMs=40;stable=0;}
}
