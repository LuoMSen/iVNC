#!/bin/bash
# HP protocol tests use project-local Java and synthetic independent reference fixtures.
set -euo pipefail
source "$(dirname "$0")/env.sh"
OUT="$PROJECT_ROOT/.dev/hp-test"
mkdir -p "$OUT"
BASE="$PROJECT_ROOT/android/native-app"
javac -d "$OUT" "$BASE"/src/main/java/dev/ivnc/nativeclient/Hp{Wire,Plist,Offer,Srtp,Feedback,Video}.java "$BASE/tests/HpProtocolTest.java"
java -cp "$OUT" dev.ivnc.nativeclient.HpProtocolTest "$BASE/tests/hp-fixtures"

javac -d "$OUT" "$BASE/src/main/java/dev/ivnc/nativeclient/HevcParameters.java" "$BASE/tests/HevcParametersTest.java"
java -cp "$OUT" dev.ivnc.nativeclient.HevcParametersTest

javac -d "$OUT" "$BASE/src/main/java/dev/ivnc/nativeclient/HpRecoveryPolicy.java" "$BASE/tests/HpRecoveryPolicyTest.java"
java -cp "$OUT" dev.ivnc.nativeclient.HpRecoveryPolicyTest

javac -cp "$OUT" -d "$OUT" "$BASE/src/main/java/dev/ivnc/nativeclient/HpAudioJitter.java" "$BASE/tests/HpAudioJitterTest.java"
java -cp "$OUT" dev.ivnc.nativeclient.HpAudioJitterTest

 javac -d "$OUT" "$BASE/src/main/java/dev/ivnc/nativeclient/HpAudioClock.java" "$BASE/tests/HpAudioClockTest.java"
java -cp "$OUT" dev.ivnc.nativeclient.HpAudioClockTest

javac -d "$OUT" "$BASE/src/main/java/dev/ivnc/nativeclient/MediaBufferPolicy.java" "$BASE/tests/MediaBufferPolicyTest.java"
java -cp "$OUT" dev.ivnc.nativeclient.MediaBufferPolicyTest

javac -cp "$OUT" -d "$OUT" "$BASE"/src/main/java/dev/ivnc/nativeclient/Hp{FrameCounter,RtpStatistics,PerformancePolicy}.java "$BASE/tests/HpPerformancePolicyTest.java"
java -cp "$OUT" dev.ivnc.nativeclient.HpPerformancePolicyTest
