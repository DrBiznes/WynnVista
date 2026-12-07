package me.jamino.wynndhrangelimiter.compat.dh;

import net.fabricmc.loader.api.FabricLoader;

public final class DhVersionSupport {
    /** The DH build the integration is compiled and checked against: 3.4.0 for 26.3, as no 26.4 build exists yet. */
    public static final String DH_VERSION = "3.4.0";
    public static final String MC_VERSION = "26.4";

    private DhVersionSupport() {}

    /** 26.4 and its release candidates, which Fabric Loader names {@code 26.4-rc.N}. */
    public static boolean minecraftSupported(String version) {
        return MC_VERSION.equals(version) || version.startsWith(MC_VERSION + "-rc.");
    }

    public static boolean supported() {
        FabricLoader loader = FabricLoader.getInstance();
        return loader.getModContainer("minecraft")
                .map(mod -> minecraftSupported(mod.getMetadata().getVersion().getFriendlyString()))
                .orElse(false)
                && loader.getModContainer("distanthorizons")
                .map(mod -> DH_VERSION.equals(mod.getMetadata().getVersion().getFriendlyString()))
                .orElse(false);
    }
}
