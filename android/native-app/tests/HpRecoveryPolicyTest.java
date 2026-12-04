package dev.ivnc.nativeclient;
public final class HpRecoveryPolicyTest {
    static void check(boolean expected,long now,long recovery,long picture,long video,long control){
        if(HpRecoveryPolicy.shouldRecover(now,recovery,picture,video,control)!=expected)
            throw new AssertionError("watchdog at "+now);
    }
    public static void main(String[] args){
        check(false,60000,0,0,0,59900); // static desktop with control traffic
        check(false,60000,0,59000,57000,57000); // transient loss
        check(true,60000,0,0,0,0); // no media or control
        check(true,60000,0,40000,59900,59900); // incoming video without pictures
        check(false,60000,55000,0,0,0); // recovery cooldown
        check(false,60000,0,59900,59900,59900); // healthy
        System.out.println("PASS: HP media watchdog");
    }
}
