package dev.ivnc.nativeclient;

import android.content.Context;
import android.os.PowerManager;

/** Android exposes a device thermal pressure level. */
final class ThermalMonitor {
    static final int UNKNOWN = -1;
    private static volatile int current = UNKNOWN;
    private final Context context;
    private final PowerManager power;
    private final Runnable onChange;
    private PowerManager.OnThermalStatusChangedListener listener;

    ThermalMonitor(Context context, Runnable onChange) {
        this.context = context;
        this.power = context.getSystemService(PowerManager.class);
        this.onChange = onChange;
    }

    static int current() { return current; }

    void start() {
        if (power == null || listener != null) return;
        PowerManager.OnThermalStatusChangedListener registration =
            new PowerManager.OnThermalStatusChangedListener() {
                @Override public void onThermalStatusChanged(int status) {
                    if (listener == this) publish(status);
                }
            };
        listener = registration;
        try {
            power.addThermalStatusListener(context.getMainExecutor(), registration);
            publish(power.getCurrentThermalStatus());
        } catch (RuntimeException unavailable) {
            stop();
        }
    }

    void stop() {
        var previous = listener;
        listener = null;
        if (previous != null) {
            try { power.removeThermalStatusListener(previous); }
            catch (RuntimeException ignored) {}
        }
        current = UNKNOWN;
    }

    private void publish(int status) {
        if (current == status) return;
        current = status;
        onChange.run();
    }
}
