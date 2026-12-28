package net.onixary.shapeShifterCurseForge.mixin.client;

import net.minecraft.client.renderer.GameRenderer;
import net.onixary.shapeShifterCurseForge.client.effect.WorldScreenEffects;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Draws world-space screen effects after the world and hand, but still below the HUD. */
@Mixin(GameRenderer.class)
public abstract class WorldScreenEffectMixin {
    @Inject(method = "render(FJZ)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;renderLevel(FJLcom/mojang/blaze3d/vertex/PoseStack;)V",
            shift = At.Shift.AFTER))
    private void ssc$renderWorldEffects(float partialTick, long time, boolean renderLevel, CallbackInfo ci) {
        WorldScreenEffects.renderAfterLevel(partialTick);
    }
}
