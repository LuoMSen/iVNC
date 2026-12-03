#!/bin/bash
set -euo pipefail
source "$(dirname "$0")/env.sh"
BASE="$PROJECT_ROOT/android/native-app"
SRC="$BASE/src/main/java/dev/ivnc/nativeclient"
OUT="$PROJECT_ROOT/.dev/input-test"
mkdir -p "$OUT"
javac -d "$OUT" "$SRC"/{NativeTrackpad,NativeKeyboard,DesktopViewport,ViewportMath}.java "$BASE"/tests/{NativeTrackpadTest,NativeTouchTest,NativeDragTest,NativeKeyboardTest,DesktopViewportTest,MacLinkInputTest}.java
for test in NativeTrackpadTest NativeTouchTest NativeDragTest NativeKeyboardTest DesktopViewportTest MacLinkInputTest; do
    java -cp "$OUT" "dev.ivnc.nativeclient.$test"
done
