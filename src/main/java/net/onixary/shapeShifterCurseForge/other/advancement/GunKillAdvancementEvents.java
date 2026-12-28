package net.onixary.shapeShifterCurseForge.other.advancement;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.onixary.shapeShifterCurseForge.ShapeShifterCurseForge;
import net.onixary.shapeShifterCurseForge.form.FormManager;

/** Recognises TACZ gun kills by registry id, so TACZ stays an optional dependency. */
@Mod.EventBusSubscriber(modid = ShapeShifterCurseForge.MOD_ID)
public final class GunKillAdvancementEvents {
    private static final String TACZ = "tacz";

    private GunKillAdvancementEvents() {
    }

    /** Runs last: a totem or another mod may still cancel the death. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onDeath(LivingDeathEvent event) {
        if (event.getSource().getEntity() instanceof ServerPlayer player && player != event.getEntity()
                && isGunDamage(event.getSource())) {
            SscAdvancementTriggers.ON_GUN_KILL.triggerForm(player, FormManager.current(player));
        }
    }

    private static boolean isGunDamage(DamageSource source) {
        if (source.typeHolder().unwrapKey().filter(key -> TACZ.equals(key.location().getNamespace())).isPresent()) {
            return true;
        }
        // Rockets and explosive rounds deal ordinary explosion damage, but the bullet is still its direct source.
        return source.getDirectEntity() != null
                && TACZ.equals(EntityType.getKey(source.getDirectEntity().getType()).getNamespace());
    }
}
