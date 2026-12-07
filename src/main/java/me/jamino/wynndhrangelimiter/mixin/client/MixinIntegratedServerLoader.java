package me.jamino.wynndhrangelimiter.mixin.client;

import me.jamino.wynndhrangelimiter.debug.FixtureSelection;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.worldselection.WorldOpenFlows;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WorldOpenFlows.class)
public class MixinIntegratedServerLoader {
    @Inject(method = "openWorld(Ljava/lang/String;Ljava/lang/Runnable;)V", at = @At("HEAD"))
    private void wynnvista$selectFixture(String saveName, Runnable onCancel, CallbackInfo ci) {
        FixtureSelection.onSaveSelected(Minecraft.getInstance(), saveName);
    }
}
