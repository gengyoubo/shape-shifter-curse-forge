package net.onixary.shapeShifterCurseForge.power;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.raid.Raider;
import net.minecraft.world.entity.monster.Witch;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.AbstractSkeleton;
import net.minecraftforge.event.entity.living.LivingChangeTargetEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.onixary.shapeShifterCurseForge.ShapeShifterCurseForge;

/** Prevents the native hostile AI from selecting forms it considers friendly. */
@Mod.EventBusSubscriber(modid = ShapeShifterCurseForge.MOD_ID)
public final class MobRelationEvents {
    private MobRelationEvents() { }

    @SubscribeEvent
    public static void changeTarget(LivingChangeTargetEvent event) {
        if (!(event.getNewTarget() instanceof Player player) || !(event.getEntity() instanceof Mob mob)) return;
        final boolean[] friendly = {false};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            String type = FormPowerRegistry.typeOf(power);
            boolean applies = ("shape-shifter-curse:witch_friendly".equals(type) && mob instanceof Witch)
                    || ("shape-shifter-curse:pillager_friendly".equals(type) && mob instanceof Raider)
                    || ("shape-shifter-curse:t_wolf_friendly".equals(type)
                    && mob instanceof net.onixary.shapeShifterCurseForge.entity.TransformativeWolfEntity);
            if ("apoli:simple".equals(type)) {
                applies = ("scare_creepers".equals(id.getPath()) && mob instanceof Creeper)
                        || ("scare_skeleton".equals(id.getPath()) && mob instanceof AbstractSkeleton)
                        || ("cat_friendly".equals(id.getPath()) && mob instanceof net.minecraft.world.entity.animal.Cat)
                        || ("spider_friendly".equals(id.getPath()) && mob instanceof net.minecraft.world.entity.monster.Spider);
            }
            if (applies && FormPowerRuntime.test(player, mob, power.getAsJsonObject("condition"))) friendly[0] = true;
        });
        if (friendly[0]) event.setCanceled(true);
    }

    /** Wolves and polar bears hunt forms with the matching {@code hostile_*} power inside its range. */
    @SubscribeEvent
    public static void addHuntingGoals(net.minecraftforge.event.entity.EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide) return;
        if (event.getEntity() instanceof net.minecraft.world.entity.animal.Wolf wolf) {
            wolf.targetSelector.addGoal(5, new net.minecraft.world.entity.ai.goal.target.NonTameRandomTargetGoal<>(
                    wolf, Player.class, false, target -> isHunted(target, wolf, "shape-shifter-curse:hostile_wolf")));
        } else if (event.getEntity() instanceof net.minecraft.world.entity.animal.PolarBear bear) {
            bear.targetSelector.addGoal(4, new net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal<>(
                    bear, Player.class, 10, false, false,
                    target -> isHunted(target, bear, "shape-shifter-curse:hostile_polar_bear")));
        }
    }

    public static boolean isHunted(LivingEntity target, Mob hunter, String powerType) {
        if (!(target instanceof Player player)) return false;
        final double[] range = {0.0D};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (powerType.equals(FormPowerRegistry.typeOf(power))
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) {
                range[0] = Math.max(range[0], FormPowerRuntime.doubleValue(power, "range", 8.0D));
            }
        });
        return hunter.distanceToSqr(player) <= range[0] * range[0];
    }

    /** Judged by mount species, so untamed horses count too. Llamas are Saddleable but never take a saddle. */
    private static boolean refusesSaddle(Player player, net.minecraft.world.entity.Entity vehicle) {
        return vehicle instanceof LivingEntity && vehicle instanceof net.minecraft.world.entity.Saddleable
                && !(vehicle instanceof net.minecraft.world.entity.animal.horse.Llama)
                && FormPowerRegistry.hasActiveType(player, "shape-shifter-curse:no_saddle_riding");
    }

    @SubscribeEvent
    public static void preventSaddleRiding(net.minecraftforge.event.entity.EntityMountEvent event) {
        if (event.isMounting() && event.getEntityMounting() instanceof Player player
                && refusesSaddle(player, event.getEntityBeingMounted())) event.setCanceled(true);
    }

    /** Covers players who transform while already riding. */
    @SubscribeEvent
    public static void dismountSaddle(LivingEvent.LivingTickEvent event) {
        if (event.getEntity() instanceof Player player && !player.level().isClientSide && player.getVehicle() != null
                && refusesSaddle(player, player.getVehicle())) player.stopRiding();
    }

    @SubscribeEvent
    public static void villagerFear(LivingEvent.LivingTickEvent event) {
        if (!(event.getEntity() instanceof Player player) || player.level().isClientSide
                || player.tickCount % 10 != 0 || !hasScareVillagerPower(player)) return;
        for (Villager villager : player.level().getEntitiesOfClass(Villager.class,
                player.getBoundingBox().inflate(8.0D), LivingEntity::isAlive)) {
            villager.getBrain().setMemoryWithExpiry(MemoryModuleType.NEAREST_HOSTILE, player, 20L);
        }
    }

    private static boolean hasScareVillagerPower(Player player) {
        final boolean[] result = {false};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if ("shape-shifter-curse:scare_villager".equals(FormPowerRegistry.typeOf(power))
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) {
                result[0] = true;
            }
        });
        return result[0];
    }
}
