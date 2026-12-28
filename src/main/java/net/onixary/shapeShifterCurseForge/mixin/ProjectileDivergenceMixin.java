package net.onixary.shapeShifterCurseForge.mixin;

import com.google.gson.JsonObject;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.onixary.shapeShifterCurseForge.power.FormPowerRegistry;
import net.onixary.shapeShifterCurseForge.power.FormPowerRuntime;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.ArrayList;
import java.util.List;

/** The {@code projectile_divergence_modify} power changes how far a player's shots stray. */
@Mixin(Projectile.class)
public abstract class ProjectileDivergenceMixin {
    @ModifyVariable(method = "shoot(DDDFF)V", at = @At("HEAD"), ordinal = 1, argsOnly = true)
    private float ssc$modifyDivergence(float divergence) {
        if (!(((Projectile) (Object) this).getOwner() instanceof Player player)) return divergence;
        List<JsonObject> modifiers = new ArrayList<>();
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if ("shape-shifter-curse:projectile_divergence_modify".equals(FormPowerRegistry.typeOf(power))
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) {
                modifiers.add(power.getAsJsonObject("modifier"));
            }
        });
        return modifiers.isEmpty() ? divergence
                : (float) FormPowerRuntime.applyModifierList(player, divergence, modifiers);
    }
}
