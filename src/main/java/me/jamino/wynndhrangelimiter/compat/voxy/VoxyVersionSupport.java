package me.jamino.wynndhrangelimiter.compat.voxy;

import me.jamino.wynndhrangelimiter.compat.dh.DhVersionSupport;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.CustomValue;

public final class VoxyVersionSupport {
    /** The Voxy build the integration is compiled and checked against: 0.2.20-beta for 26.3, as no 26.4 build exists yet. */
    public static final String VOXY_VERSION = "0.2.20-beta";
    public static final String VOXY_COMMIT = "5bf33350a1cc7bb7e2b5d947b236c56d878b8a7d";
    public static final String MC_VERSION = "26.4";

    private VoxyVersionSupport() {}

    public static boolean supported() {
        FabricLoader loader = FabricLoader.getInstance();
        boolean minecraft = loader.getModContainer("minecraft")
                .map(mod -> DhVersionSupport.minecraftSupported(mod.getMetadata().getVersion().getFriendlyString()))
                .orElse(false);
        return minecraft && loader.getModContainer("voxy").map(VoxyVersionSupport::matches).orElse(false);
    }

    private static boolean matches(ModContainer voxy) {
        if (!VOXY_VERSION.equals(voxy.getMetadata().getVersion().getFriendlyString())) return false;
        CustomValue commit = voxy.getMetadata().getCustomValue("commit");
        return commit == null || VOXY_COMMIT.equals(commit.getAsString());
    }
}
