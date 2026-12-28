package net.onixary.shapeShifterCurseForge.power;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.ForgeEventFactory;

import java.util.ArrayList;
import java.util.List;

/** Predators that find a deer after it has gone too long without meeting one. */
public final class HostileAmbushService {
    private static final int POSITION_ATTEMPTS = 16;

    private HostileAmbushService() { }

    /** Also the timer's tick condition: meeting a predator resets the elapsed time. */
    static boolean canSpawn(Player actor, JsonObject condition) {
        if (!(actor instanceof ServerPlayer player) || !player.isAlive() || player.isCreative() || player.isSpectator()) return false;
        ServerLevel level = player.serverLevel();
        ResourceLocation tagId = ResourceLocation.tryParse(FormPowerRuntime.stringValue(condition, "blocking_tag", ""));
        if (tagId == null || level.getDifficulty() == Difficulty.PEACEFUL
                || !level.getGameRules().getBoolean(GameRules.RULE_DOMOBSPAWNING)) return false;
        double radius = FormPowerRuntime.doubleValue(condition, "radius", 0.0D);
        TagKey<EntityType<?>> blocking = TagKey.create(Registries.ENTITY_TYPE, tagId);
        return level.getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(radius), mob -> mob.isAlive()
                && mob.getType().is(blocking) && !(mob instanceof TamableAnimal pet && pet.isTame())
                && mob.distanceToSqr(player) <= radius * radius).isEmpty();
    }

    static void run(Player actor, JsonObject action) {
        if (!(actor instanceof ServerPlayer player)) return;
        ResourceLocation timerId = ResourceLocation.tryParse(FormPowerRuntime.stringValue(action, "timer_id", ""));
        int time = PowerTimers.time(player, timerId);
        int step = FormPowerRuntime.intValue(action, "step_ticks", 0);
        if (step <= 0 || time < step) return;
        double chance = (time / step) * FormPowerRuntime.doubleValue(action, "chance_per_step", 0.0D);
        if (player.getRandom().nextDouble() >= chance) return;
        // A predator may have arrived this tick, before the timer had a chance to reset.
        JsonObject timer = PowerTimers.definition(player, timerId);
        if (timer != null && !FormPowerRuntime.test(player, player, timer.getAsJsonObject("tick_condition"))) {
            PowerTimers.set(player, timerId, 0);
            return;
        }
        spawnGroup(player, action, timerId);
    }

    /** Spawns the group described by the action; public so that tests need not wait for the roll. */
    public static boolean spawnGroup(ServerPlayer player, JsonObject action, ResourceLocation timerId) {
        List<EntityType<?>> types = new ArrayList<>();
        for (JsonElement entry : action.getAsJsonArray("entity_types")) {
            ResourceLocation id = ResourceLocation.tryParse(entry.getAsString());
            if (id != null && BuiltInRegistries.ENTITY_TYPE.containsKey(id)) types.add(BuiltInRegistries.ENTITY_TYPE.get(id));
        }
        double min = FormPowerRuntime.doubleValue(action, "min_distance", 10.0D);
        double max = FormPowerRuntime.doubleValue(action, "max_distance", 20.0D);
        int minCount = FormPowerRuntime.intValue(action, "min_count", 1);
        int maxCount = FormPowerRuntime.intValue(action, "max_count", 1);
        if (types.isEmpty() || minCount < 1 || maxCount < minCount || min < 0.0D || max < min) return false;
        int count = player.getRandom().nextIntBetweenInclusive(minCount, maxCount);
        boolean spawned = false;
        for (int i = 0; i < count; i++) {
            spawned |= spawn(player, types.get(player.getRandom().nextInt(types.size())), min, max, action);
        }
        if (spawned) {
            PowerTimers.set(player, timerId, 0);
            FormPowerRuntime.execute(player, player, action.getAsJsonObject("success_action"));
        }
        return spawned;
    }

    private static boolean spawn(ServerPlayer player, EntityType<?> type, double min, double max, JsonObject action) {
        ServerLevel level = player.serverLevel();
        boolean target = FormPowerRuntime.booleanValue(action, "target_actor", true);
        if (!(type.create(level) instanceof Mob mob) || target && !mob.canAttack(player)) return false;
        var random = player.getRandom();
        for (int attempt = 0; attempt < POSITION_ATTEMPTS; attempt++) {
            double angle = random.nextDouble() * Math.PI * 2.0D;
            double radius = min + random.nextDouble() * (max - min);
            BlockPos column = BlockPos.containing(player.getX() + Math.cos(angle) * radius, player.getY(),
                    player.getZ() + Math.sin(angle) * radius);
            if (!level.isLoaded(column)) continue;
            // Search around the player's own height instead of the surface, so caves work too.
            for (BlockPos pos : BlockPos.withinManhattan(column, 0, 6, 0)) {
                Vec3 feet = Vec3.atBottomCenterOf(pos);
                double distance = player.distanceToSqr(feet);
                BlockPos floor = pos.below();
                if (distance < min * min || distance > max * max || level.isOutsideBuildHeight(pos)
                        || !level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)
                        || !NaturalSpawner.isSpawnPositionOk(SpawnPlacements.Type.ON_GROUND, level, pos, type)) continue;
                mob.moveTo(feet.x, feet.y, feet.z, random.nextFloat() * 360.0F, 0.0F);
                if (!level.noCollision(mob, mob.getBoundingBox()) || !mob.hasLineOfSight(player)
                        || !level.getEntities(mob, mob.getBoundingBox(), Entity::isAlive).isEmpty()) continue;
                ForgeEventFactory.onFinalizeSpawn(mob, level, level.getCurrentDifficultyAt(pos), MobSpawnType.EVENT, null, null);
                addEffects(mob, action);
                if (target) {
                    mob.setTarget(player);
                    if (mob instanceof NeutralMob angry) {
                        angry.setPersistentAngerTarget(player.getUUID());
                        angry.startPersistentAngerTimer();
                    }
                }
                return level.addFreshEntity(mob);
            }
        }
        return false;
    }

    private static void addEffects(Mob mob, JsonObject action) {
        if (!action.has("status_effects")) return;
        for (JsonElement entry : action.getAsJsonArray("status_effects")) {
            JsonObject data = entry.getAsJsonObject();
            ResourceLocation id = ResourceLocation.tryParse(FormPowerRuntime.stringValue(data, "effect", ""));
            MobEffect effect = id == null ? null : BuiltInRegistries.MOB_EFFECT.get(id);
            if (effect != null) mob.addEffect(new MobEffectInstance(effect, FormPowerRuntime.intValue(data, "duration", 100),
                    FormPowerRuntime.intValue(data, "amplifier", 0)));
        }
    }
}
