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
    static native long createConfigured(int width, int height, int stripes, boolean triple, int threads, boolean gpu);
    static native int renderStatus(long handle);
    static native int[] decoderInfo(long handle);
    static native int bufferCount(long handle);
    static native void surface(long handle, Surface surface);
    static native int decode(long handle, byte[] data, long timestamp, int stripe);
    /** Decodes a dependent stripe without blocking on a display buffer. */
    static final int OUTPUT_LABEL_CAPACITY = 128;
    static native int decodeOnly(long handle, byte[] data, long timestamp, int stripe, int frame, int[] outputFrames);
    static final int POSTED = 0x10000, COMPOSED = 0x20000;
    /** Presents the latest composition; flags distinguish composition and successful post. */
    static native int present(long handle);
    /** Latest initialized RGBA composition, not a synchronized sender frame. */
    static native byte[] snapshot(long handle);
    /** Stripe, complete composition and last locked Surface width/height pairs. */
    static native int[] dimensions(long handle);
    /** Per-stage interval samples: count, mean, max, P95 and P99; durations in nanoseconds. */
    static native long[] drainTimings(long handle);
    static native void destroy(long handle);
}
