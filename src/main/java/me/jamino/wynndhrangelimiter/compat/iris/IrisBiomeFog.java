package me.jamino.wynndhrangelimiter.compat.iris;

import me.jamino.wynndhrangelimiter.effects.BiomeFog;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gui.option.IrisVideoSettings;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import org.joml.Vector3d;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Reads what WynnIris gave its Mist Woods fog pass this frame. None of this is in stock Iris, so it is kept
 * in this class alone and only reached once {@link IrisSupport#biomeFog()} has found the fields. WynnIris has
 * no build for this Minecraft version and the mod is compiled against stock Iris, so its own members are
 * looked up by name.
 */
final class IrisBiomeFog {
    private static Field opacity;
    private static Field start;
    private static Field end;
    private static Field minDistance;
    private static Field density;
    private static Field sunTintReduction;
    private static Field sunTintAmount;
    private static Method untintedFogColor;

    private IrisBiomeFog() {}

    /**
     * The fog WynnIris drew over this frame's image, null when it drew none. Read after the pipeline has
     * finished the world, the values are the ones the pass was given: {@code finalizeLevelRendering}.
     */
    static BiomeFog current(float viewDistance) throws ReflectiveOperationException {
        if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline)) return null;
        if (opacity == null) {
            start = field(IrisRenderingPipeline.class, "biomeFogStart");
            end = field(IrisRenderingPipeline.class, "biomeFogEnd");
            minDistance = field(IrisVideoSettings.class, "wynncraftMistWoodsFogMinDistance");
            density = field(IrisVideoSettings.class, "wynncraftMistWoodsFogDensity");
            sunTintReduction = field(IrisVideoSettings.class, "wynncraftMistWoodsFogSunTintReduction");
            sunTintAmount = field(IrisVideoSettings.class, "wynncraftMistWoodsFogSunTintAmount");
            untintedFogColor = CapturedRenderingState.class.getDeclaredMethod("getUntintedFogColor");
            untintedFogColor.setAccessible(true);
            opacity = field(IrisRenderingPipeline.class, "biomeFogOpacity");
        }
        float fadedIn = opacity.getFloat(pipeline);
        if (!(fadedIn > 0)) return null;
        Vector3d fog = CapturedRenderingState.INSTANCE.getFogColor();
        Vector3d untinted = (Vector3d) untintedFogColor.invoke(CapturedRenderingState.INSTANCE);
        float untintedShare = sunTintReduction.getBoolean(null) ? sunTintAmount.getInt(null) / 100f : 0;
        return BiomeFog.of(start.getFloat(null), end.getFloat(null), minDistance.getInt(null), density.getInt(null),
                fadedIn, new float[] {(float) fog.x, (float) fog.y, (float) fog.z},
                new float[] {(float) untinted.x, (float) untinted.y, (float) untinted.z}, untintedShare, viewDistance);
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
