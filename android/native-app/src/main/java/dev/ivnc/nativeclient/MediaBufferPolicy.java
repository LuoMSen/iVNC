package dev.ivnc.nativeclient;

/** Pure queue policy; ages and targets are milliseconds. */
final class MediaBufferPolicy {
    static boolean catchUp(boolean adaptive,boolean previous,long age,int target){
        return adaptive && age>(previous?target/2:target);
    }
    static boolean severe(boolean adaptive,long age,int target){
        return adaptive && age>Math.max(1000L,target*4L);
    }
    static int audioTargetMs(int capacity){return capacity>=1000?200:capacity>=500?120:80;}
    static int audioStartMs(int capacity){return capacity>=1000?100:capacity>=500?60:40;}
}
