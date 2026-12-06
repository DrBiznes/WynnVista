package me.jamino.wynndhrangelimiter.mixin.client;

import me.jamino.wynndhrangelimiter.effects.SceneDepth;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.WorldRenderer;
import net.minecraft.client.texture.GlTexture;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps the world's depth from just before and just after the game draws its translucent blocks, so that the
 * world effects can be seen through glass (see {@link SceneDepth}). Both are in the main pass, set up in
 * {@code renderMain}: translucent blocks are drawn right after the water mask, and the tripwire layer right
 * after them.
 */
@Mixin(WorldRenderer.class)
public abstract class MixinWorldRendererTranslucentDepth {
    @Inject(method = "method_62214", at = @At(value = "FIELD", opcode = Opcodes.GETSTATIC,
            target = "Lnet/minecraft/client/render/BlockRenderLayerGroup;TRANSLUCENT:Lnet/minecraft/client/render/BlockRenderLayerGroup;"))
    private void wynnvista$keepDepthBeforeTranslucent(CallbackInfo ci) {
        if (MinecraftClient.getInstance().getFramebuffer().getDepthAttachment() instanceof GlTexture depth) {
            SceneDepth.keepBeforeTranslucent(depth.getGlId());
        }
    }

    @Inject(method = "method_62214", at = @At(value = "FIELD", opcode = Opcodes.GETSTATIC,
            target = "Lnet/minecraft/client/render/BlockRenderLayerGroup;TRIPWIRE:Lnet/minecraft/client/render/BlockRenderLayerGroup;"))
    private void wynnvista$keepDepthAfterTranslucent(CallbackInfo ci) {
        if (MinecraftClient.getInstance().getFramebuffer().getDepthAttachment() instanceof GlTexture depth) {
            SceneDepth.keepAfterTranslucent(depth.getGlId());
        }
    }
}
