package me.jamino.wynndhrangelimiter.compat.iris;

import me.jamino.wynndhrangelimiter.effects.BiomeFog;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.gui.option.IrisVideoSettings;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import org.joml.Vector3d;

import java.lang.reflect.Field;

/**
 * Reads what WynnIris gave its Mist Woods fog pass this frame. None of this is in stock Iris, so it is kept
 * in this class alone and only reached once {@link IrisSupport#biomeFog()} has found the fields.
 */
final class IrisBiomeFog {
    private static Field opacity;

    private IrisBiomeFog() {}

    /**
     * The fog WynnIris drew over this frame's image, null when it drew none. Read after the pipeline has
     * finished the world, the values are the ones the pass was given: {@code finalizeLevelRendering}.
     */
    static BiomeFog current(float viewDistance) throws ReflectiveOperationException {
        if (!(Iris.getPipelineManager().getPipelineNullable() instanceof IrisRenderingPipeline pipeline)) return null;
        if (opacity == null) {
            opacity = IrisRenderingPipeline.class.getDeclaredField("biomeFogOpacity");
            opacity.setAccessible(true);
        }
        float fadedIn = opacity.getFloat(pipeline);
        if (!(fadedIn > 0)) return null;
        Vector3d fog = CapturedRenderingState.INSTANCE.getFogColor();
        Vector3d untinted = CapturedRenderingState.INSTANCE.getUntintedFogColor();
        float untintedShare = IrisVideoSettings.wynncraftMistWoodsFogSunTintReduction
                ? IrisVideoSettings.wynncraftMistWoodsFogSunTintAmount / 100f : 0;
        return BiomeFog.of(IrisRenderingPipeline.biomeFogStart, IrisRenderingPipeline.biomeFogEnd,
                IrisVideoSettings.wynncraftMistWoodsFogMinDistance, IrisVideoSettings.wynncraftMistWoodsFogDensity,
                fadedIn, new float[] {(float) fog.x, (float) fog.y, (float) fog.z},
                new float[] {(float) untinted.x, (float) untinted.y, (float) untinted.z}, untintedShare, viewDistance);
    }
}
