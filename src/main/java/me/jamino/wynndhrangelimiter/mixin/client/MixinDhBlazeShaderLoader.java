package me.jamino.wynndhrangelimiter.mixin.client;

import com.mojang.renderpearl.api.pipeline.ShaderType;
import me.jamino.wynndhrangelimiter.compat.dh.DhBlazeExactState;
import me.jamino.wynndhrangelimiter.compat.dh.DhBlazeShaderPatch;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Patches DH's Blaze terrain shaders as Minecraft hands their sources to the pipeline compiler. Each shader
 * reload loads a new {@link ShaderManager.Configs}, the source every pipeline is compiled from; DH's pipelines
 * are compiled from it afterwards.
 */
@Mixin(ShaderManager.Configs.class)
public abstract class MixinDhBlazeShaderLoader {
    private static final Logger WYNNVISTA_LOGGER = LoggerFactory.getLogger("wynnvista-dh");

    @Inject(method = "<init>", at = @At("RETURN"))
    private void wynnvista$resetOnShaderReload(CallbackInfo ci) {
        DhBlazeExactState.resetForShaderReload();
    }

    @Inject(method = "getShader", at = @At("RETURN"), cancellable = true)
    private void wynnvista$patchTerrainSource(Identifier id, ShaderType type,
                                              CallbackInfoReturnable<String> cir) {
        String name = id.toString();
        if (!DhBlazeShaderPatch.VERTEX.equals(name) && !DhBlazeShaderPatch.FRAGMENT.equals(name)) return;
        String source = cir.getReturnValue();
        if (source == null) {
            DhBlazeExactState.mark(name, false);
            return;
        }
        try {
            cir.setReturnValue(DhBlazeShaderPatch.patch(name, source));
            DhBlazeExactState.mark(name, true);
        } catch (IllegalArgumentException e) {
            DhBlazeExactState.mark(name, false);
            WYNNVISTA_LOGGER.error("DH Blaze terrain shader did not match pinned source: {}", name, e);
        }
    }
}
