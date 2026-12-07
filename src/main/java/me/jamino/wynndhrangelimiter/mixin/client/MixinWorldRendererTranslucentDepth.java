package me.jamino.wynndhrangelimiter.mixin.client;

import com.mojang.renderpearl.backend.opengl.FrameBufferAttachment;
import me.jamino.wynndhrangelimiter.effects.SceneDepth;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps the world's depth from just before and just after the game draws its translucent blocks, so that the
 * world effects can be seen through glass (see {@link SceneDepth}). Both are in the main pass, in
 * {@code executeClassicTransparency}: the translucent terrain group is drawn there into the main target's
 * depth. With improved transparency the translucent blocks are drawn by {@code executeOit} instead and these
 * do not run.
 */
@Mixin(LevelRenderer.class)
public abstract class MixinWorldRendererTranslucentDepth {
    @Inject(method = "executeClassicTransparency", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;renderGroup(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayerGroup;Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/renderpearl/api/textures/GpuSampler;Lcom/mojang/renderpearl/api/textures/GpuTextureView;Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender$ImprovedFogTextures;ZZ)V"))
    private void wynnvista$keepDepthBeforeTranslucent(CallbackInfo ci) {
        if (Minecraft.getInstance().gameRenderer.mainRenderTarget().getDepthTexture()
                instanceof FrameBufferAttachment depth) {
            SceneDepth.keepBeforeTranslucent(depth.glId());
        }
    }

    @Inject(method = "executeClassicTransparency", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;renderGroup(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayerGroup;Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/renderpearl/api/textures/GpuSampler;Lcom/mojang/renderpearl/api/textures/GpuTextureView;Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender$ImprovedFogTextures;ZZ)V",
            shift = At.Shift.AFTER))
    private void wynnvista$keepDepthAfterTranslucent(CallbackInfo ci) {
        if (Minecraft.getInstance().gameRenderer.mainRenderTarget().getDepthTexture()
                instanceof FrameBufferAttachment depth) {
            SceneDepth.keepAfterTranslucent(depth.glId());
        }
    }
}
