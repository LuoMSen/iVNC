package dev.ivnc.nativeclient;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Exports only explicitly listed diagnostics and platform metadata. */
final class PerformanceReport {
    private static final String[] METRICS = {
        "hp_requested_w", "hp_requested_h", "hp_requested_logical_w", "hp_requested_logical_h",
        "hp_requested_hidpi", "hp_requested_hz", "hp_answer_hz", "hp_answer_width",
        "hp_answer_height", "hp_answer_stripes", "hp_stripe_w", "hp_stripe_h",
        "hp_composite_w", "hp_composite_h", "hp_surface_w", "hp_surface_h",
        "hp_rx_fps", "hp_decode_frame_estimate", "hp_composed_fps", "hp_post_fps",
        "hp_stripes_s", "hp_decoded_stripes_s", "hp_post_gap_ms", "hp_post_gap_max_ms",
        "hp_post_jitter_ms", "hp_decode_ms", "hp_decode_p95_ms", "hp_decode_p99_ms",
        "hp_decode_max_ms", "hp_present_ms", "hp_present_p95_ms", "hp_present_p99_ms",
        "hp_present_max_ms", "hp_packets", "hp_queue", "hp_queue_peak", "hp_queue_drops",
        "hp_rtp_missing_estimate", "hp_auth_rejects", "hp_decode_errors", "hp_decode_queue",
        "hp_decode_queue_bytes", "hp_decode_queue_age_ms", "hp_decode_queue_overflows",
        "hp_video_oldest_ms", "hp_video_delay_target_ms", "hp_video_catchup",
        "hp_video_backlog_recoveries", "hp_submit_target_hz", "hp_local_ceiling_hz", "hp_recoveries", "hp_presentation_buffers", "hp_render_status",
        "hp_ffmpeg_threads_requested", "hp_ffmpeg_threads", "hp_ffmpeg_thread_type", "hp_ffmpeg_slice_capable",
        "hp_ffmpeg_cpu_flags", "hp_ffmpeg_neon", "hp_policy_mode", "hp_policy_reasons", "hp_policy_batch",
        "hp_policy_threads_next", "hp_policy_threads_applied",
        "hp_audio_packets", "hp_audio_net_drops", "hp_audio_net_wait_ms",
        "hp_audio_late", "hp_audio_skipped", "hp_audio_overflow", "hp_audio_jitter_wait_ms",
        "hp_audio_buffer_ms", "hp_audio_pcm_queue_ms", "hp_audio_device_pending_ms",
        "hp_audio_pcm_drops", "hp_audio_underruns", "hp_audio_sink_stalls",
        "hp_audio_sink_restarts", "hp_audio_starvation_polls", "hp_audio_video_protection"
    };
    private static final String[] STAGES = {
        "ingress_wait", "rtp_crypto", "assembly", "decode_wait", "send", "receive",
        "convert", "compose", "desktop_copy", "window_copy", "gpu_upload", "gpu_compose",
        "egl_swap", "window_lock", "window_post", "gpu_execution"
    };
    private static final String[] TIMING_KEYS = {"count","mean_ms","max_ms","p95_ms","p99_ms"};

    static String create(Activity activity, Map<String,String> values, float displayHz,
                         float textureFps, int batteryTenths, PerformanceHistory history)
        throws JSONException {
        JSONObject report = new JSONObject();
        report.put("schema_version", 1);
        report.put("generated_at_epoch_ms", System.currentTimeMillis());
        report.put("app_version", appVersion(activity));
        report.put("device_model", Build.MODEL);
        report.put("android_version", Build.VERSION.RELEASE);
        report.put("android_api", Build.VERSION.SDK_INT);
        report.put("android_display_hz", displayHz > 0 ? displayHz : JSONObject.NULL);
        report.put("texture_buffer_fps_estimate", Float.isFinite(textureFps) ? textureFps : JSONObject.NULL);
        report.put("physical_video_presentation_fps", JSONObject.NULL);
        report.put("thermal_status", ThermalMonitor.current() < 0 ? JSONObject.NULL : ThermalMonitor.current());
        report.put("battery_temperature_c", batteryTenths == Integer.MIN_VALUE ? JSONObject.NULL : batteryTenths / 10.0);

        JSONObject metrics = new JSONObject();
        for (String key : METRICS) metrics.put(key, number(values.get(key)));
        report.put("metrics", metrics);

        JSONObject stages = new JSONObject();
        for (String stage : STAGES) {
            JSONObject timing = new JSONObject();
            for (String key : TIMING_KEYS) timing.put(key, number(values.get("hp_stage_" + stage + "_" + key)));
            stages.put(stage, timing);
        }
        report.put("stage_timings", stages);

        JSONArray timeline = new JSONArray();
        for (PerformanceHistory.Point point : history.points()) {
            JSONObject sample = new JSONObject();
            sample.put("elapsed_ms", point.elapsedMs());
            sample.put("thermal_status", point.thermalStatus() < 0 ? JSONObject.NULL : point.thermalStatus());
            sample.put("battery_temperature_c", point.batteryTenths() == Integer.MIN_VALUE ? JSONObject.NULL : point.batteryTenths() / 10.0);
            sample.put("thermal_change", point.thermalChange());
            sample.put("surface_post_fps", number(point.postFps()));
            sample.put("decode_ms", number(point.decodeMs()));
            sample.put("oldest_video_ms", number(point.oldestVideoMs()));
            sample.put("decode_queue_tasks", number(point.decodeQueue()));
            sample.put("audio_protection", number(point.audioProtection()));
            sample.put("video_catchup", number(point.catchUp()));
            sample.put("local_submit_target_hz", number(point.submitTarget()));
            sample.put("policy_reasons", number(point.reasons()));
            timeline.put(sample);
        }
        report.put("recent_pressure_and_media", timeline);
        report.put("metric_notes", new JSONObject()
            .put("gpu_upload_and_compose", "CPU elapsed time for GL calls")
            .put("gpu_execution", "Asynchronous GPU elapsed timer for the stripe batch, when supported")
            .put("hp_policy_mode", "0 Clarity, 1 Stable 60, 2 High 120, 3 Auto, 4 Manual")
            .put("hp_policy_reasons", "Bitmask: 1 video backlog, 2 decode load, 4 audio pressure, 8 thermal pressure, 16 ingress jitter")
            .put("hp_render_status", "0 CPU, 1 GPU pending, 2 GPU active, 3 GPU failed, 4 unsupported input, 5 GPU compiled out, 6 EGL context or Surface failed")
            .put("rtp_missing_estimate", "Observed gaps in authenticated video RTP sequences within the current media offer, including possible local ingress drops")
            .put("fps_estimates", "Sender frame labels and unique TextureView buffer timestamps")
            .put("percentiles", "0.25 ms histogram buckets; maximum bounds overflowing buckets"));
        return report.toString(2);
    }

    private static Object number(String value) {
        if (value == null) return JSONObject.NULL;
        try { return Long.valueOf(value); }
        catch (NumberFormatException ignored) {
            try {
                double parsed = Double.parseDouble(value);
                return Double.isFinite(parsed) ? parsed : JSONObject.NULL;
            } catch (NumberFormatException unavailable) { return JSONObject.NULL; }
        }
    }

    private static Object appVersion(Activity activity) {
        try {
            String version=activity.getPackageManager().getPackageInfo(activity.getPackageName(),0).versionName;
            return version==null?JSONObject.NULL:version;
        } catch (PackageManager.NameNotFoundException unavailable) { return JSONObject.NULL; }
    }
}
