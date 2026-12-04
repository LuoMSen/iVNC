package dev.ivnc.nativeclient;

/** Pure monotonic-clock media watchdog. Ages are milliseconds. */
final class HpRecoveryPolicy {
    static boolean shouldRecover(long now,long lastRecovery,long picture,long video,long control){
        return now-lastRecovery>=15000 &&
            ((now-video>15000 && now-control>15000) ||
             (now-picture>10000 && now-video<2000));
    }
}
