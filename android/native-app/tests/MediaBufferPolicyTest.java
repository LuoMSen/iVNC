package dev.ivnc.nativeclient;
public final class MediaBufferPolicyTest {
    static void check(boolean ok){if(!ok)throw new AssertionError("media buffer policy");}
    public static void main(String[] args){
        for(int target:new int[]{20,50,100,250,500}){
            check(!MediaBufferPolicy.catchUp(true,false,target,target));
            check(MediaBufferPolicy.catchUp(true,false,target+1,target));
            check(MediaBufferPolicy.catchUp(true,true,target/2+1,target));
            check(!MediaBufferPolicy.catchUp(true,true,target/2,target));
            check(!MediaBufferPolicy.catchUp(false,true,10000,target));
            long limit=Math.max(1000L,target*4L);
            check(!MediaBufferPolicy.severe(true,limit,target));
            check(MediaBufferPolicy.severe(true,limit+1,target));
            check(!MediaBufferPolicy.severe(false,limit+1,target));
        }
        for(int[] p:new int[][]{{200,80,40},{499,80,40},{500,120,60},{999,120,60},{1000,200,100},{2000,200,100}}){
            check(MediaBufferPolicy.audioTargetMs(p[0])==p[1]);
            check(MediaBufferPolicy.audioStartMs(p[0])==p[2]);
        }
        System.out.println("Media buffer policy tests passed");
    }
}
