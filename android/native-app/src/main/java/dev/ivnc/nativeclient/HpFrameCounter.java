package dev.ivnc.nativeclient;

import java.util.Arrays;

/** Bounded deduplication of the sender's wrapping 16-bit frame labels. */
final class HpFrameCounter {
    private final long[] seen = new long[1024];
    private long newest, count;

    HpFrameCounter() { reset(); }

    void reset() {
        Arrays.fill(seen, Long.MIN_VALUE);
        newest = Long.MIN_VALUE;
        count = 0;
    }

    void observe(int label) {
        long id = newest == Long.MIN_VALUE ? label : newest + (short)(label - (int)newest);
        if (newest != Long.MIN_VALUE && id <= newest - seen.length) return;
        newest = Math.max(newest, id);
        int slot = (int)id & (seen.length - 1);
        if (seen[slot] != id) {
            seen[slot] = id;
            count++;
        }
    }

    long count() { return count; }
}
