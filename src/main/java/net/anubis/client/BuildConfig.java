package net.anubis.client;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;

@Environment(EnvType.CLIENT)
public final class BuildConfig {
    public static final boolean DEBUG = false;
    public static final String[] SIGN_CERT_PARTS = new String[0];

    private BuildConfig() {
    }
}
