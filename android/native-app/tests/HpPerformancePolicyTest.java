package dev.ivnc.nativeclient;

final class HpPerformancePolicyTest {
    private static void require(boolean condition,String message) {
        if(!condition)throw new AssertionError(message);
    }

    private static HpPerformancePolicy.Plan sample(HpPerformancePolicy policy,long time,int thermal) {
        return policy.update(time,new HpPerformancePolicy.Load(0,0,0,0.1,0,0,false,thermal),
            2880,1920,2,true);
    }

    public static void main(String[] args) {
        HpPerformancePolicy auto=new HpPerformancePolicy(HpPerformancePolicy.Mode.AUTO,120,100,true);
        require(auto.initial().localHz()==60,"Auto starts at 60 before reaching a 120 ceiling");
        for(int second=1;second<8;second++)
            require(sample(auto,1000L*second,0).localHz()==60,"A short quiet interval cannot raise the target");
        require(sample(auto,8000,0).localHz()==120,"A stable interval permits the 120 target");
        HpPerformancePolicy.Plan hot=sample(auto,9000,3);
        require(hot.localHz()==30&&hot.nextThreads()==1&&(hot.reasons()&HpPerformancePolicy.THERMAL)!=0,
            "Severe thermal state immediately protects local rendering and the next decoder");
        for(int second=10;second<17;second++)
            require(sample(auto,1000L*second,0).localHz()==30,"Thermal recovery requires a stable hold");
        require(sample(auto,17000,0).localHz()==60,"Thermal recovery steps up one tier");
        require(HpPerformancePolicy.Mode.HIGH_120.remoteHz(30)==120,"Performance mode sets the remote request");
        require(HpPerformancePolicy.Mode.CLARITY.remoteHz(30)==30,"Clarity preserves the user's refresh selection");

        HpFrameCounter labels=new HpFrameCounter();
        labels.observe(65535);labels.observe(0);labels.observe(65535);
        require(labels.count()==2,"Frame labels deduplicate delayed stripes across wrap");
        labels.reset();labels.observe(65535);
        require(labels.count()==1,"A new media epoch has its own sequence namespace");

        HpRtpStatistics rtp=new HpRtpStatistics();
        rtp.observe(0,65534);rtp.observe(0,0);
        require(rtp.missingEstimate(1)==1,"RTP sequence gap across wrap");
        rtp.observe(0,65535);
        require(rtp.missingEstimate(1)==0,"Late authenticated RTP can fill a gap");
        rtp.observe(1,10);rtp.observe(1,12);
        require(rtp.missingEstimate(2)==1,"Each stripe has its own sequence range");
    }
}
