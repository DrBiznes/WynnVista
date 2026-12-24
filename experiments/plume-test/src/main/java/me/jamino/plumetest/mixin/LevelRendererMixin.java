package me.jamino.plumetest.mixin;

import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import me.jamino.plumetest.PlumeTest;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
    /** The world image is finished here, a shader pack's final pass included, and the hand is not drawn yet. */
    @Inject(method = "render", at = @At("RETURN"))
    private void plumetest$afterWorld(GraphicsResourceAllocator resourceAllocator, boolean renderOutline,
                                      CameraRenderState cameraState, GpuBufferSlice fogBuffer,
                                      boolean consistentDepthRequired, CallbackInfo ci) {
        PlumeTest.afterWorld(cameraState);
    }
}
