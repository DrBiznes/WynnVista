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
 * Keeps the world's depth for the world effects before the game draws gizmos over it. At the end of the main
 * pass, {@code executeAlwaysOnTop} draws the gizmos to be drawn on top of everything: it clears the depth
 * buffer for them (or, when a post effect needs consistent depth, draws them against a cleared depth of their
 * own and writes theirs into the world's). The effects run after it and would otherwise find the world empty.
 */
@Mixin(LevelRenderer.class)
public abstract class MixinWorldRendererGizmoDepth {
    @Inject(method = "executeAlwaysOnTop", at = @At("HEAD"))
    private void wynnvista$keepDepthBeforeClear(CallbackInfo ci) {
        if (Minecraft.getInstance().gameRenderer.mainRenderTarget().getDepthTexture()
                instanceof FrameBufferAttachment depth) {
            SceneDepth.keep(depth.glId());
        }
    }
}
