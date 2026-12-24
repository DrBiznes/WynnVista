package me.jamino.plumetest;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.render.IDhApiBlazeTextureWrapper;
import com.seibel.distanthorizons.api.methods.events.DhApiEventRegister;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderEvent;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiCancelableEventParam;
import com.seibel.distanthorizons.api.methods.events.sharedParameterObjects.DhApiRenderParam;
import com.seibel.distanthorizons.api.objects.DhApiResult;
import com.seibel.distanthorizons.api.objects.math.DhApiMat4f;
import org.joml.Matrix4f;

/**
 * The depth of Distant Horizons' terrain, which it draws into textures of its own with its own projection. Only
 * loaded when the mod is there.
 */
final class DistantHorizonsDepth {
    private static final Matrix4f inverse = new Matrix4f();
    private static final float[] scratch = new float[16];
    private static boolean drawn;

    private DistantHorizonsDepth() {}

    static void register() {
        DhApiEventRegister.on(DhApiBeforeRenderEvent.class, new DhApiBeforeRenderEvent() {
            @Override
            public void beforeRender(DhApiCancelableEventParam<DhApiRenderParam> event) {
                // Distant Horizons uses the parameter again, so its matrices are copied at once.
                inverse.set(matrix(event.value.dhProjectionMatrix)).mul(matrix(event.value.dhModelViewMatrix)).invert();
                drawn = true;
            }
        });
    }

    /** The depth drawn since the last call, or null. */
    static GpuTextureView take() {
        if (!drawn || DhApi.Delayed.renderProxy == null) return null;
        drawn = false;
        DhApiResult<IDhApiBlazeTextureWrapper> depth = DhApi.Delayed.renderProxy.getDhDepthTextureBlazeWrapper();
        if (!depth.success || depth.payload == null) return null;
        // The texture, its view and its sampler.
        return depth.payload.getWrappedMcObject() instanceof Object[] parts && parts[1] instanceof GpuTextureView view ? view : null;
    }

    /** From the clip space of that depth to the world around the camera. */
    static Matrix4f inverse() {
        return inverse;
    }

    /** Its matrices are stored row by row. */
    private static Matrix4f matrix(DhApiMat4f matrix) {
        matrix.putValuesInArray(scratch);
        return new Matrix4f().set(scratch).transpose();
    }
}
