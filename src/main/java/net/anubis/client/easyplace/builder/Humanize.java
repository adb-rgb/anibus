package net.anubis.client.easyplace.builder;

import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

public final class Humanize {
    private static float walkPitchTarget = 8.0F;
    private static int walkPitchTicks;

    private Humanize() {
    }

    public static Random random() {
        return ThreadLocalRandom.current();
    }

    public static double gaussian() {
        return random().nextGaussian();
    }

    public static float between(float min, float max) {
        return min + random().nextFloat() * (max - min);
    }

    public static float jitter(float amount) {
        return (float)(gaussian() * amount);
    }

    public static float smooth(float t) {
        float c = Math.max(0.0F, Math.min(1.0F, t));
        return c * c * c * (c * (c * 6.0F - 15.0F) + 10.0F);
    }

    public static float walkPitch(float current) {
        if (--walkPitchTicks <= 0) {
            walkPitchTarget = between(2.0F, 14.0F);
            walkPitchTicks = 12 + random().nextInt(30);
        }

        return current + (walkPitchTarget - current) * 0.12F + jitter(0.06F);
    }
}
