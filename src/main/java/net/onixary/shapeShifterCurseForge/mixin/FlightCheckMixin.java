package net.onixary.shapeShifterCurseForge.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.onixary.shapeShifterCurseForge.power.FlightCheckService;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Servers with allow-flight=false must not kick players whose powers hold them in the air. */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class FlightCheckMixin {
    @Shadow public ServerPlayer player;
    @Shadow private boolean clientIsFloating;
    /** Still the height at the start of the previous tick when this one begins. */
    @Shadow private double firstGoodY;

    @Inject(method = "tick", at = @At("HEAD"))
    private void ssc$allowPowerFlight(CallbackInfo ci) {
        if (clientIsFloating && FlightCheckService.isLegitimatelyAirborne(player, player.getY() < firstGoodY)) {
            clientIsFloating = false;
        }
    }
}
