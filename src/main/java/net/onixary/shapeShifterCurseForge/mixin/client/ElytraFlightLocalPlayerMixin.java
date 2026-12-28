package net.onixary.shapeShifterCurseForge.mixin.client;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.onixary.shapeShifterCurseForge.power.ElytraFlightPowerService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Let virtual Elytra powers use the normal jump-input and server-command path.
 *
 * <p>This runs just before vanilla reads the chest slot instead of redirecting its Elytra check:
 * other mods (Legendary Spellbooks) redirect that call, and only one redirect can apply.</p>
 */
@Mixin(LocalPlayer.class)
public abstract class ElytraFlightLocalPlayerMixin {
    @Inject(method = "aiStep", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;getItemBySlot(Lnet/minecraft/world/entity/EquipmentSlot;)Lnet/minecraft/world/item/ItemStack;"))
    private void ssc$startPowerFlight(CallbackInfo ci) {
        LocalPlayer player = (LocalPlayer) (Object) this;
        // A real Elytra keeps going through vanilla's own check right after this.
        if (ElytraFlightPowerService.hasFlight(player)
                && !player.getItemBySlot(EquipmentSlot.CHEST).canElytraFly(player)
                && player.tryToStartFallFlying()) {
            player.connection.send(new ServerboundPlayerCommandPacket(player,
                    ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
        }
    }
}
