package net.anubis.client.easyplace.util;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

@Environment(EnvType.CLIENT)
public final class SmoothView {
    private static final long TICK_NANOS = 50_000_000L;
    private static volatile boolean enabled;
    private static boolean started;
    private static float fromYaw;
    private static float fromPitch;
    private static float toYaw;
    private static float toPitch;
    private static long startNanos;

    private SmoothView() {
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        started = false;
    }

    public static boolean enabled() {
        return enabled;
    }

    public static float yaw(float yaw, float pitch) {
        update(yaw, pitch);
        return fromYaw + (toYaw - fromYaw) * progress();
    }

    public static float pitch(float yaw, float pitch) {
        update(yaw, pitch);
        return fromPitch + (toPitch - fromPitch) * progress();
    }

    private static void update(float yaw, float pitch) {
        if (!started) {
            fromYaw = toYaw = yaw;
            fromPitch = toPitch = pitch;
            startNanos = System.nanoTime();
            started = true;
        } else if (yaw != toYaw || pitch != toPitch) {
            float shown = progress();
            fromYaw = fromYaw + (toYaw - fromYaw) * shown;
            fromPitch = fromPitch + (toPitch - fromPitch) * shown;
            if (Math.abs(yaw - fromYaw) > 180.0F) {
                fromYaw = yaw;
            }

            toYaw = yaw;
            toPitch = pitch;
            startNanos = System.nanoTime();
        }
    }

    private static float progress() {
        long elapsed = System.nanoTime() - startNanos;
        return elapsed >= TICK_NANOS ? 1.0F : (float)elapsed / TICK_NANOS;
    }
}
