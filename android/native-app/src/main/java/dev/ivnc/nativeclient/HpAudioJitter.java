package dev.ivnc.nativeclient;
import java.util.TreeMap;
final class HpAudioJitter {
    private final TreeMap<Long,byte[]> packets=new TreeMap<>();
    private long highest=-1,next=-1,waiting=-1;
    long skipped,late,overflow;
    synchronized void offer(int seq,byte[] data){
        long index=HpSrtp.extend(highest,seq);
        if(next>=0&&index<next){late++;return;}
        highest=Math.max(highest,index);
        if(next<0)next=index;
        if(packets.putIfAbsent(index,data)!=null){late++;return;}
        while(packets.size()>8){packets.pollFirstEntry();overflow++;}
    }
    synchronized byte[] poll(long now){
        byte[] data=packets.remove(next);
        if(data!=null){next++;waiting=-1;return data;}
        if(packets.isEmpty()){waiting=-1;return null;}
        if(waiting<0)waiting=now;
        if(now-waiting<40&&packets.size()<4)return null;
        long first=packets.firstKey();skipped+=Math.max(0,first-next);next=first+1;waiting=-1;return packets.pollFirstEntry().getValue();
    }
    synchronized void clear(){packets.clear();highest=next=waiting=-1;}
}
