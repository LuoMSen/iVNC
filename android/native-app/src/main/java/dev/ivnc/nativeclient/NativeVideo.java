/* JNI entry points for replaceable LGPL FFmpeg decoding; all calls use one worker. */
package dev.ivnc.nativeclient;

import android.view.Surface;

/** Native stream lifetime and stripe presentation API, isolated from protocol code. */
final class NativeVideo {
    static final boolean AVAILABLE;
    static {
        boolean loaded = false;
        try {
        System.loadLibrary("avutil");
        System.loadLibrary("swscale");
        System.loadLibrary("avcodec");
        System.loadLibrary("ivncvideo");
        loaded = true;
        } catch (LinkageError unavailable) { /* Standard mode remains usable. */ }
        AVAILABLE = loaded;
    }
    static native long create(int width, int height, int stripes);
    static native void surface(long handle, Surface surface);
    static native int decode(long handle, byte[] data, long timestamp, int stripe);
    /** Decodes a dependent stripe without blocking on a display buffer. */
    static native int decodeOnly(long handle, byte[] data, long timestamp, int stripe);
    /** Posts the latest composition after queued stripes have caught up. */
    static native int present(long handle);
    /** Latest initialized RGBA composition, not a synchronized sender frame. */
    static native byte[] snapshot(long handle);
    /** Stripe, complete composition and last locked Surface width/height pairs. */
    static native int[] dimensions(long handle);
    /** Per-stage interval samples: count, mean, max, P95 and P99; durations in nanoseconds. */
    static native long[] drainTimings(long handle);
    static native void destroy(long handle);
}
