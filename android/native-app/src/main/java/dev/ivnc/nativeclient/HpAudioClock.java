package dev.ivnc.nativeclient;

/** Estimates RTP ticks per 20 ms access unit; never uses arrival jitter as media time. */
final class HpAudioClock {
    private long index=-1,timestamp=-1,pts;
    private long candidate,step;
    private int observations;
    long rate(){return step*50;}
    long advance(long nextIndex,long nextTimestamp){
        if(index<0){index=nextIndex;timestamp=nextTimestamp;return 0;}
        if(nextIndex<=index)return pts;
        long gap=nextIndex-index;
        long delta=(nextTimestamp-timestamp)&0xffffffffL;
        if(timestamp>=0&&nextTimestamp>=0&&gap<=50&&delta%gap==0){
            long unit=delta/gap;
            if(unit==480||unit==960||unit==882||unit==441||unit==320){
                if(candidate==unit)observations++;else{candidate=unit;observations=1;}
                if(observations>=8)step=candidate;
            }else observations=0;
        }else observations=0;
        long elapsed=Math.min(gap,250)*20000L;
        if(step>0&&timestamp>=0&&nextTimestamp>=0&&gap<=250&&delta>0&&Math.abs(delta-gap*step)<=step/4)
            elapsed=delta*20000L/step;
        pts+=elapsed;index=nextIndex;timestamp=nextTimestamp;return pts;
    }
}
