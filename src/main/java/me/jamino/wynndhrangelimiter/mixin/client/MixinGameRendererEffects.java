package me.jamino.wynndhrangelimiter.mixin.client;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import me.jamino.wynndhrangelimiter.debug.FixtureBurst;
import me.jamino.wynndhrangelimiter.effects.WorldEffects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Runs world effects on the finished world image: after every world pass (LODs included), before the hand. */
@Mixin(GameRenderer.class)
public abstract class MixinGameRendererEffects {
    /**
     * {@code projectionMatrix} is the projection the world is drawn with: the camera's, with view bobbing and the
     * nausea and portal warp applied, the first {@code Matrix4f} local of {@code renderLevel}.
     */
    @WrapOperation(method = "renderLevel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;render(Lcom/mojang/blaze3d/resource/GraphicsResourceAllocator;ZLnet/minecraft/client/renderer/state/level/CameraRenderState;Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;Z)V"))
    private void wynnvista$renderWorldEffects(LevelRenderer levelRenderer, GraphicsResourceAllocator allocator,
                                              boolean renderOutline, CameraRenderState cameraState,
                                              GpuBufferSlice fogBuffer, boolean consistentDepthRequired,
                                              Operation<Void> original,
                                              @Local(ordinal = 0) Matrix4f projectionMatrix) {
        // Copied first: other mods are free to modify the matrices they are handed.
        Matrix4f view = new Matrix4f(cameraState.viewRotationMatrix);
        Matrix4f projection = new Matrix4f(projectionMatrix);
        WorldEffects.beginFrame();
        original.call(levelRenderer, allocator, renderOutline, cameraState, fogBuffer, consistentDepthRequired);
        Minecraft client = Minecraft.getInstance();
        WorldEffects.render(client, client.gameRenderer.mainCamera(), view, projection, cameraState.fogData.color,
                client.gameRenderer.gameRenderState().levelRenderState.worldPartialTicks);
        FixtureBurst.frame(client);
    }
}
