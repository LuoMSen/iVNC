package dev.ivnc.nativeclient;

import android.os.SystemClock;
import java.util.ArrayDeque;
import java.util.Map;

/** Retains recent pressure changes alongside the latest available media sample. */
final class PerformanceHistory {
    record Point(long elapsedMs, int thermalStatus, int batteryTenths,
                 String postFps, String decodeMs, String oldestVideoMs,
                 String decodeQueue, String audioProtection, String catchUp, String submitTarget, String reasons,
                 boolean thermalChange) {}

    private static final int LIMIT = 60;
    private final ArrayDeque<Point> points = new ArrayDeque<>(LIMIT);
    private long start = SystemClock.elapsedRealtime();

    void reset() {
        points.clear();
        start = SystemClock.elapsedRealtime();
    }

    void add(int thermalStatus, int batteryTenths, Map<String,String> metrics, boolean thermalChange) {
        if (points.size() == LIMIT) points.removeFirst();
        points.addLast(new Point(SystemClock.elapsedRealtime() - start, thermalStatus, batteryTenths,
            metrics.get("hp_post_fps"), metrics.get("hp_decode_ms"), metrics.get("hp_video_oldest_ms"),
            metrics.get("hp_decode_queue"), metrics.get("hp_audio_video_protection"),
            metrics.get("hp_video_catchup"), metrics.get("hp_submit_target_hz"), metrics.get("hp_policy_reasons"), thermalChange));
    }

    Iterable<Point> points() { return points; }

    Point latest() { return points.peekLast(); }

    int recentPeakThermal() {
        int peak = ThermalMonitor.UNKNOWN;
        for (Point point : points) peak = Math.max(peak, point.thermalStatus());
        return peak;
    }
}
