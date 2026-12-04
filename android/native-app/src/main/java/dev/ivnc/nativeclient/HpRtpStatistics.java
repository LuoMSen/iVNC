package dev.ivnc.nativeclient;

import java.util.Arrays;

/** Tracks missing sequence positions over each video stripe's authenticated RTP stream. */
final class HpRtpStatistics {
    private final long[] first = new long[64], highest = new long[64], received = new long[64];

    HpRtpStatistics() { reset(); }

    void reset() {
        Arrays.fill(highest, -1);
        Arrays.fill(received, 0);
    }

    void observe(int stripe, int sequence) {
        long index = HpSrtp.extend(highest[stripe], sequence);
        if (highest[stripe] < 0) first[stripe] = index;
        highest[stripe] = Math.max(highest[stripe], index);
        // Positions before the first sample are outside the measurement window.
        if (index >= first[stripe]) received[stripe]++;
    }

    long missingEstimate(int stripes) {
        long missing = 0;
        for (int i = 0; i < stripes; i++) {
            if (highest[i] >= 0) missing += Math.max(0, highest[i] - first[i] + 1 - received[i]);
        }
        return missing;
    }
}
