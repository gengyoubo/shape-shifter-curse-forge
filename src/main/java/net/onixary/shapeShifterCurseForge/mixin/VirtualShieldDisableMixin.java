package net.onixary.shapeShifterCurseForge.mixin;

import net.minecraft.world.entity.player.Player;
import net.onixary.shapeShifterCurseForge.power.FormPowerEvents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** An axe cannot knock lowered antlers aside, nor put a carried shield on cooldown for it. */
@Mixin(Player.class)
public abstract class VirtualShieldDisableMixin {
    @Inject(method = "disableShield", at = @At("HEAD"), cancellable = true)
    private void ssc$keepVirtualShield(boolean always, CallbackInfo ci) {
        Player player = (Player) (Object) this;
        if (!player.isBlocking() && FormPowerEvents.blocksInteractions(player)) ci.cancel();
    }
}
