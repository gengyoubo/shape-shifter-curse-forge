package net.onixary.shapeShifterCurseForge.power;

import net.minecraft.world.entity.player.Player;
import net.onixary.shapeShifterCurseForge.form.FormManager;

/**
 * Tells the vanilla "flying is not enabled" check which powers keep a player airborne legitimately.
 * Vanilla kicks anyone without a block next to them for more than 80 ticks, even while they sink.
 */
public final class FlightCheckService {
    private FlightCheckService() {
    }

    /** @param descending whether the player lost height since the previous tick */
    public static boolean isLegitimatelyAirborne(Player player, boolean descending) {
        return BatAttachService.isAttached(player) || LevitatePowerService.isActive(player)
                || SurfaceGrappleService.isFlying(player) || FrostDiveService.isDiving(player)
                // Gliding only ever goes down, so hovering in place still counts as flying.
                || descending && glides(player);
    }

    private static boolean glides(Player player) {
        if (FormManager.current(player).hasFlag("slow_fall")) return true;
        final boolean[] found = {false};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (!found[0] && "apoli:modify_falling".equals(FormPowerRegistry.typeOf(power))
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) found[0] = true;
        });
        return found[0];
    }
}
