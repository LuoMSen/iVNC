package dev.ivnc.nativeclient;

/** One policy per media connection. All rendering rates are local after negotiation. */
final class HpPerformancePolicy {
    enum Mode {
        CLARITY, STABLE_60, HIGH_120, AUTO, MANUAL;

        static Mode load(String value) {
            try { return valueOf(value); }
            catch (IllegalArgumentException | NullPointerException invalid) { return CLARITY; }
        }

        int remoteHz(int selected) {
            return switch(this) {
                case STABLE_60 -> 60;
                case HIGH_120 -> 120;
                default -> selected;
            };
        }
    }

    static final int BACKLOG=1, DECODE=2, AUDIO=4, THERMAL=8, JITTER=16;
    record Load(long oldestMs, int ingressDepth, int decodeDepth, double decodeBusy,
                double ingressWaitMs, double ingressPeakMs, boolean audioPressure, int thermal) {}
    record Plan(int localHz, int reasons, int batch, int warningMs, int nextThreads) {}

    private final Mode mode;
    private final int ceilingHz, warningMs;
    private final boolean adaptiveMedia;
    private int hz, badSamples, goodSamples, nextThreads;
    private long lastChange;

    HpPerformancePolicy(Mode mode, int hz, int warningMs, boolean adaptiveMedia) {
        this.mode=mode;this.hz=mode==Mode.AUTO?Math.min(hz,60):hz;this.ceilingHz=hz;this.warningMs=warningMs;this.adaptiveMedia=adaptiveMedia;
    }

    Plan initial() { return new Plan(hz,0,64,warningMs,0); }

    Plan update(long now, Load load, int width, int height, int stripes, boolean slices) {
        boolean backlog=load.oldestMs()>warningMs || load.decodeDepth()>32;
        boolean decode=load.decodeBusy()>=0.82;
        boolean jitter=load.ingressPeakMs()>=warningMs && load.ingressWaitMs()>warningMs/4.0;
        boolean warm=load.thermal()>=2, hot=load.thermal()>=3;
        int reasons=(backlog?BACKLOG:0)|(decode?DECODE:0)|(load.audioPressure()?AUDIO:0)|
            (warm?THERMAL:0)|(jitter?JITTER:0);
        boolean stressed=backlog||jitter||load.audioPressure()||(decode&&(mode!=Mode.CLARITY||load.decodeDepth()>8));
        badSamples=stressed?Math.min(3,badSamples+1):0;
        goodSamples=!stressed&&!warm?Math.min(12,goodSamples+1):0;

        int desired=hz;
        if(mode!=Mode.MANUAL){
            if(hot)desired=30;
            else if(warm)desired=Math.min(desired,60);
            else if(badSamples>=3 && now-lastChange>=4000)desired=hz==120?60:30;
            else if(goodSamples>=8 && now-lastChange>=8000)desired=Math.min(ceilingHz,hz==30?60:120);
        }
        if(desired!=hz){hz=desired;lastChange=now;badSamples=goodSamples=0;}

        int batch=64,target=warningMs;
        if(adaptiveMedia){
            if(backlog||load.ingressDepth()>128)batch=128;
            else if(warm||load.audioPressure())batch=32;
            if(jitter)target=Math.min(500,warningMs+Math.min(35,warningMs/2));
        }

        long pixelsPerStripe=(long)width*height/Math.max(1,stripes);
        if(!slices||warm||load.audioPressure())nextThreads=1;
        else if(badSamples>=2&&decode&&pixelsPerStripe>=1_000_000)
            nextThreads=pixelsPerStripe>=3_000_000&&!warm?3:2;
        else if(goodSamples>=6||nextThreads==0)nextThreads=warm?1:0;

        return new Plan(hz,reasons,batch,target,nextThreads);
    }
}
