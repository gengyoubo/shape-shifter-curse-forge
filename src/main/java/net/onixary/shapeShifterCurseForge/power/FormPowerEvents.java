package net.onixary.shapeShifterCurseForge.power;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.MobEffectEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.ShieldBlockEvent;
import net.minecraftforge.event.entity.living.LivingFallEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.player.CriticalHitEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.fml.common.Mod;
import net.onixary.shapeShifterCurseForge.ShapeShifterCurseForge;
import net.onixary.shapeShifterCurseForge.other.config.SscCommonConfig;
import net.onixary.shapeShifterCurseForge.api.registry.SscJavaRegistries;
import net.onixary.shapeShifterCurseForge.other.advancement.SscAdvancementTriggers;
import net.onixary.shapeShifterCurseForge.form.FormDefinition;
import net.onixary.shapeShifterCurseForge.form.FormManager;
import net.onixary.shapeShifterCurseForge.effect.TransformativeStatusEffect;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Server event bridge for the high-frequency Apoli power families used by the forms. */
@SuppressWarnings("deprecation")
@Mod.EventBusSubscriber(modid = ShapeShifterCurseForge.MOD_ID)
public final class FormPowerEvents {
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void onShieldBlock(ShieldBlockEvent event) {
        if (!(event.getEntity() instanceof Player player) || player.level().isClientSide || !player.isBlocking()
                || !event.getDamageSource().is(DamageTypeTags.IS_PROJECTILE)
                || !(event.getDamageSource().getEntity() instanceof LivingEntity attacker) || attacker == player) return;
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if ("shape-shifter-curse:action_on_shield_block".equals(FormPowerRegistry.typeOf(power))
                    && FormPowerRuntime.test(player, attacker, power.getAsJsonObject("condition"))) {
                FormPowerRuntime.executeBiEntity(player, attacker, power.getAsJsonObject("bientity_action"));
            }
        });
    }
    private FormPowerEvents() {
    }

    private static final Map<UUID, Map<ResourceLocation, Float>> FOOD_HEAL_REMAINDERS = new HashMap<>();
    /** Modifiers currently owned by the Forge-native Apoli compatibility layer, per player. */
    private static final Map<UUID, Map<UUID, AttributeInstance>> OWNED_ATTRIBUTE_MODIFIERS = new HashMap<>();
    private static final Map<UUID, Integer> LAST_ATTRIBUTE_REFRESH_TICK = new HashMap<>();
    /** Last Axolotl III movement snapshot written to the server log, per player. */
    private static final Map<UUID, String> LAST_AXOLOTL_MOVE_DEBUG = new HashMap<>();
    /** Previous position used to report actual per-tick displacement on each logical side. */
    private static final Map<UUID, Vec3> LAST_AXOLOTL_MOVE_POSITION = new HashMap<>();
    /** Per-power transition state matching SSC Fabric's DelayAttributePower. */
    private static final Map<UUID, Map<UUID, DelayAttributeState>> DELAY_ATTRIBUTE_STATES = new HashMap<>();
    /** Cached condition results for apoli:conditioned_attribute tick_rate semantics. */
    private static final Map<UUID, Map<UUID, ConditionedAttributeState>> CONDITIONED_ATTRIBUTE_STATES = new HashMap<>();
    /** Whether an owned modifier must preserve the player's health percentage on changes. */
    private static final Map<UUID, Map<UUID, Boolean>> UPDATE_HEALTH_MODIFIERS = new HashMap<>();
    /** Apoli keeps accumulated exposure for 20 ticks after the condition stops matching. */
    private static final Map<UUID, Map<UUID, DamageOverTimeState>> DAMAGE_OVER_TIME_STATES = new HashMap<>();
    private static final class DamageOverTimeState {
        int inDamageTicks;
        int outOfDamageTicks;
    }
    /** Apoli anchors action_over_time intervals to each power instance's first tick. */
    private static final Map<UUID, Map<ResourceLocation, Integer>> ACTION_OVER_TIME_PHASES = new HashMap<>();
    private static final Map<UUID, Map<ResourceLocation, Boolean>> ACTION_OVER_TIME_ACTIVE = new HashMap<>();
    /** The owning client predicts continuous velocity actions, as Apoli does. */
    private static final Map<UUID, Map<ResourceLocation, Integer>> CLIENT_MOVEMENT_ACTION_PHASES = new HashMap<>();
    private static final ResourceLocation LEGACY_WATER_SPEED = ResourceLocation.fromNamespaceAndPath(
            "additionalentityattributes", "generic.water_speed");

    @SubscribeEvent
    public static void tick(LivingEvent.LivingTickEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        // Fabric's UpdateAir mixin runs on both sides.  Mirror its air value on the
        // client as well, otherwise the vanilla client prediction refills the HUD
        // until the next server entity-data sync.
        if (player.level().isClientSide) {
            // Fabric's AttributePower and ConditionedAttributePower also update on
            // the logical client.  The server's attribute value was already right,
            // but omitting this left the owning client predicting vanilla movement
            // until a correction arrived.
            refreshAttributes(player);
            Set<ResourceLocation> currentMovementActions = new HashSet<>();
            FormPowerRegistry.visitActive(player, (id, power) ->
                    tickClientMovementAction(player, id, power, currentMovementActions));
            Map<ResourceLocation, Integer> phases = CLIENT_MOVEMENT_ACTION_PHASES.get(player.getUUID());
            if (phases != null) phases.keySet().retainAll(currentMovementActions);
            CustomPowerTypeService.clientTick(player);
            logAxolotlMovementState(player);
            enforceSprinting(player);
            applyClimbing(player);
            BatAttachService.tick(player);
            return;
        }

        refreshAttributes(player);
        logAxolotlMovementState(player);
        FormActivePowerService.tick(player);
        InstinctService.tick((net.minecraft.server.level.ServerPlayer) player);
        BatAttachService.tick(player);
        PowerAnimationService.tick((net.minecraft.server.level.ServerPlayer) player);
        MovementPowerService.tick(player);
        enforceSprinting(player);
        adjustFoodHealTimer(player);
        SscJavaRegistries.tickActivePowers(player);
        CustomPowerTypeService.tick((net.minecraft.server.level.ServerPlayer) player);
        FormPowerRegistry.visitActive(player, (id, power) -> tickPower(player, id, power));
        applyClimbing(player);
        maintainBreathingAndImmunity(player);
    }

    @SubscribeEvent
    public static void playerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        MovementPowerService.clearForcedSneakingState(event.getEntity());
        if (!event.getEntity().level().isClientSide) {
            FormActivePowerService.clearTransientInput(event.getEntity());
            PowerTimers.forget(event.getEntity());
            SHIELD_COOLDOWNS.remove(event.getEntity().getUUID());
            if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
                BatAttachService.forget(player);
                PowerAnimationService.forget(player);
                CustomPowerTypeService.forget(player);
            }
        }
    }

    @SubscribeEvent
    public static void playerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Player player = event.player;
        FormActivePowerService.postTravelTick(player);
        // Fabric updates moisture at Player.tick TAIL, after vanilla breathing.
        tickCustomWaterBreathing(player);
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            MovementPowerService.synchronizeForcedSneakingIfChanged(serverPlayer);
            FormActivePowerService.refreshMana(serverPlayer);
        }

    }

    @SubscribeEvent
    public static void startTracking(PlayerEvent.StartTracking event) {
        if (event.getEntity().level().isClientSide
                || !(event.getEntity() instanceof net.minecraft.server.level.ServerPlayer receiver)
                || !(event.getTarget() instanceof net.minecraft.server.level.ServerPlayer target)) {
            return;
        }
        PowerAnimationService.synchronizeTo(target, receiver);
        BatAttachService.synchronizeTo(target, receiver);
    }

    @SubscribeEvent
    public static void potionEffectAdded(MobEffectEvent.Added event) {
        if (!(event.getEntity() instanceof Player player) || player.level().isClientSide) return;
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if ("apoli:effect_immunity".equals(FormPowerRegistry.typeOf(power))
                    && effectIsListed(event.getEffectInstance().getEffect(), power)) {
                event.setCanceled(true);
                return;
            }
        });
        // Effect immunity must win.  Only a potion that actually remains on the
        // player may create a pending transformative effect.
        if (!event.isCanceled()
                && player instanceof net.minecraft.server.level.ServerPlayer serverPlayer
                && event.getEffectInstance().getEffect() instanceof TransformativeStatusEffect transformative) {
            transformative.queue(serverPlayer, event.getEffectInstance().getDuration());
        }
    }

    @SubscribeEvent
    public static void hurt(LivingHurtEvent event) {
        LivingEntity attacker = event.getSource().getEntity() instanceof LivingEntity living ? living : null;
        Entity directEntity = event.getSource().getDirectEntity();
        if (event.getEntity() instanceof Player defender) {
            FormPowerRegistry.visitActive(defender, (id, power) -> {
                String type = FormPowerRegistry.typeOf(power);
                if (("apoli:fire_immunity".equals(type) && event.getSource().is(DamageTypeTags.IS_FIRE))
                        || ("apoli:invulnerability".equals(type)
                        && FormPowerRuntime.matchesDamageSource(event.getSource(), power.getAsJsonObject("damage_condition")))) {
                    event.setCanceled(true);
                    return;
                }
                if ("apoli:modify_damage_taken".equals(type)
                        && FormPowerRuntime.test(defender, defender, power.getAsJsonObject("condition"))
                        && FormPowerRuntime.testDamageCondition(defender, attacker, event.getSource(),
                        event.getAmount(), power.getAsJsonObject("damage_condition"))) {
                    event.setAmount((float) FormPowerRuntime.applyModifier(event.getAmount(), power.getAsJsonObject("modifier")));
                }
                if ("apoli:self_action_when_hit".equals(type)
                        && FormPowerRuntime.test(defender, defender, power.getAsJsonObject("condition"))
                        && FormPowerRuntime.testDamageCondition(defender, attacker, event.getSource(), event.getAmount(),
                        power.getAsJsonObject("damage_condition"))
                        && FormActivePowerService.usePowerCooldown(defender, id,
                        FormPowerRuntime.intValue(power, "cooldown", 1))) {
                    FormPowerRuntime.execute(defender, defender, power.getAsJsonObject("entity_action"));
                }
                if ("apoli:action_when_hit".equals(type)
                        && attacker != null && FormPowerRuntime.testDamageCondition(defender, attacker, event.getSource(),
                        event.getAmount(), power.getAsJsonObject("damage_condition"))
                        && FormPowerRuntime.test(defender, attacker, power.getAsJsonObject("condition"))) {
                    FormPowerRuntime.execute(defender, attacker, power.getAsJsonObject("entity_action"));
                    JsonObject biAction = power.getAsJsonObject("bientity_action");
                    if (biAction != null && "shape-shifter-curse:bi_summon_anubis_wolf_minion".equals(FormPowerRegistry.typeOf(biAction))
                            && FormPowerRuntime.booleanValue(biAction, "reverse", false)) {
                        JsonObject ownerAction = biAction.deepCopy();
                        ownerAction.addProperty("reverse", false);
                        AnubisMinionService.summon(defender, attacker, ownerAction);
                    } else if (biAction != null) {
                        FormPowerRuntime.executeBiEntity(defender, attacker, biAction);
                    }
                }
                if ("shape-shifter-curse:burn_damage_modifier".equals(type)
                        && event.getSource().is(DamageTypeTags.IS_FIRE)
                        && defender.isOnFire()
                        && !defender.hasEffect(MobEffects.FIRE_RESISTANCE)
                        && FormPowerRuntime.test(defender, attacker, power.getAsJsonObject("condition"))) {
                    event.setAmount(event.getAmount() + FormPowerRuntime.floatValue(power, "modifier", 0.0F));
                    FormPowerRuntime.execute(defender, defender, power.getAsJsonObject("action"));
                }
            });
        }

        if (attacker instanceof Player player) {
            FormPowerRegistry.visitActive(player, (id, power) -> {
                String type = FormPowerRegistry.typeOf(power);
                if ("apoli:modify_damage_dealt".equals(type)
                        && FormPowerRuntime.test(player, event.getEntity(), power.getAsJsonObject("bientity_condition"))
                        && FormPowerRuntime.test(player, event.getEntity(), power.getAsJsonObject("condition"))
                        && FormPowerRuntime.testDamageCondition(player, event.getEntity(), event.getSource(),
                        event.getAmount(), power.getAsJsonObject("damage_condition"))) {
                    event.setAmount((float) FormPowerRuntime.applyModifier(event.getAmount(), power.getAsJsonObject("modifier")));
                }
                if ("apoli:action_on_hit".equals(type)
                        && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))
                        && FormPowerRuntime.testDamageCondition(player, event.getEntity(), event.getSource(), event.getAmount(),
                        power.getAsJsonObject("damage_condition"))
                        && FormPowerRuntime.test(player, event.getEntity(), power.getAsJsonObject("bientity_condition"))
                        && FormActivePowerService.usePowerCooldown(player, id,
                        FormPowerRuntime.intValue(power, "cooldown", 1))) {
                    FormPowerRuntime.executeBiEntity(player, event.getEntity(), power.getAsJsonObject("bientity_action"));
                }
            });
        }

        if (directEntity instanceof Projectile projectile && projectile.getOwner() instanceof Player player) {
            FormPowerRegistry.visitActive(player, (id, power) -> {
                if (!"apoli:modify_projectile_damage".equals(FormPowerRegistry.typeOf(power))
                        || !FormPowerRuntime.test(player, event.getEntity(), power.getAsJsonObject("condition"))
                        || !matchesProjectile(projectile, power.getAsJsonObject("damage_condition"))) return;
                event.setAmount((float) FormPowerRuntime.applyModifier(event.getAmount(), power.getAsJsonObject("modifier")));
                FormPowerRuntime.execute(player, event.getEntity(), power.getAsJsonObject("target_action"));
                FormPowerRuntime.execute(player, player, power.getAsJsonObject("self_action"));
            });
        }
    }

    /** Apoli invokes self_action_on_hit after LivingEntity.hurt returns true. */
    public static void onSuccessfulHit(LivingEntity target, net.minecraft.world.damagesource.DamageSource source,
                                       float amount) {
        if (target.level().isClientSide || !(source.getEntity() instanceof Player player)) return;
        FormPowerRegistry.visitActive(player, (id, power) -> {
            String hitType = FormPowerRegistry.typeOf(power);
            if (!"apoli:self_action_on_hit".equals(hitType) && !"apoli:target_action_on_hit".equals(hitType)) return;
            if (!FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))
                    || !FormPowerRuntime.testDamageCondition(player, target, source, amount,
                    power.getAsJsonObject("damage_condition"))
                    || !FormPowerRuntime.test(player, target, power.getAsJsonObject("target_condition"))
                    || !FormActivePowerService.usePowerCooldown(player, id,
                    FormPowerRuntime.intValue(power, "cooldown", 1))) return;
            FormPowerRuntime.execute(player, "apoli:target_action_on_hit".equals(hitType) ? target : player,
                    power.getAsJsonObject("entity_action"));
        });
    }

    @SubscribeEvent
    public static void trackMobAttacks(LivingAttackEvent event) {
        if (event.getEntity().level().isClientSide
                || !(event.getSource().getEntity() instanceof Player player)) return;
        FormPowerRuntime.recordPlayerAttack(player, event.getEntity());
    }

    @SubscribeEvent
    public static void attack(LivingAttackEvent event) {
        if (!(event.getEntity() instanceof Player player) || player.level().isClientSide
                || !"sweetBerryBush".equals(event.getSource().getMsgId())) return;
        final boolean[] immune = {false};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if ("shape-shifter-curse:prevent_berry_effect".equals(FormPowerRegistry.typeOf(power))
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) {
                immune[0] = true;
            }
        });
        if (immune[0]) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void criticalHit(CriticalHitEvent event) {
        Player player = event.getEntity();
        if (player.level().isClientSide || !event.isVanillaCritical()) return;
        float fallProgress = net.minecraft.util.Mth.clamp(player.fallDistance - 1.0F, 0.0F, 1.0F);
        // These powers replace vanilla's 1.5x critical multiplier instead of stacking on it.
        final float[] replacement = {1.0F};
        final float[] fallMultiplier = {1.0F};
        final boolean[] replaced = {false};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (!FormPowerRuntime.test(player, event.getTarget(), power.getAsJsonObject("condition"))) return;
            String type = FormPowerRegistry.typeOf(power);
            if ("shape-shifter-curse:critical_damage_modifier".equals(type)) {
                replaced[0] = true;
                replacement[0] *= FormPowerRuntime.floatValue(power, "multiplier", 1.5F);
                FormPowerRuntime.execute(player, player, power.getAsJsonObject("action"));
            } else if ("shape-shifter-curse:enhanced_falling_attack".equals(type)) {
                replaced[0] = true;
                float maximum = Math.max(1.0F, FormPowerRuntime.floatValue(power, "max_multiplier", 2.0F));
                fallMultiplier[0] = Math.max(fallMultiplier[0], 1.0F + (maximum - 1.0F) * fallProgress);
                if (event.getTarget() instanceof LivingEntity target) {
                    FormPowerRuntime.execute(player, target, power.getAsJsonObject("target_action_on_critical_hit"));
                }
                FormPowerRuntime.execute(player, player, power.getAsJsonObject("self_action_on_critical_hit"));
            }
        });
        if (replaced[0]) {
            event.setDamageModifier(event.getDamageModifier() / 1.5F * replacement[0] * fallMultiplier[0]);
        }
    }

    @SubscribeEvent
    public static void jump(LivingEvent.LivingJumpEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (!player.level().isClientSide) {
            if (BatAttachService.detachForJump(player)) {
                return;
            }
            FormActivePowerService.triggerVanillaKey(player, "key.jump");
        }

        // Jump height itself is handled by LivingEntityMixin#getJumpPower,
        // which applies apoli:modify_jump inside vanilla's calculation.
        // This handler only runs the jump-triggered actions (particles, sounds,
        // forward dash, entity_action of modify_jump powers).
        List<JsonObject> pendingActions = new ArrayList<>();

        FormPowerRegistry.visitActive(player, (id, power) -> {
            String type = FormPowerRegistry.typeOf(power);
            JsonObject condition = power.has("entity_condition")
                    ? power.getAsJsonObject("entity_condition") : power.getAsJsonObject("condition");
            if ("shape-shifter-curse:action_on_jump".equals(type)
                    && testJumpCondition(player, condition)) {
                pendingActions.add(power.getAsJsonObject("entity_action"));
            }
            if ("apoli:modify_jump".equals(type)
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))
                    && power.has("entity_action")) {
                pendingActions.add(power.getAsJsonObject("entity_action"));
            }
        });

        Vec3 velocityBeforeActions = player.getDeltaMovement();
        for (JsonObject action : pendingActions) {
            FormPowerRuntime.execute(player, player, action);
        }
        // Fabric executes ActionOnJumpPower on both logical sides, so the local
        // player immediately sees its forward boost. Forge's Entity#push only
        // marks hasImpulse, whose tracker broadcast excludes the owning player;
        // hurtMarked uses the matching broadcast-and-send path for that owner.
        if (!player.level().isClientSide
                && !player.getDeltaMovement().equals(velocityBeforeActions)) {
            player.hurtMarked = true;
        }
        if (player instanceof LivingEntityJumpState jumpState) {
            jumpState.ssc$clearJumpStartedOnBlock();
        }
    }

    private static boolean testJumpCondition(Player player, JsonObject condition) {
        if (condition == null) return true;
        String type = FormPowerRegistry.typeOf(condition);
        boolean result;
        if ("apoli:and".equals(type)) {
            result = true;
            for (var child : condition.getAsJsonArray("conditions")) {
                if (child.isJsonObject() && !testJumpCondition(player, child.getAsJsonObject())) {
                    result = false;
                    break;
                }
            }
        } else if ("apoli:or".equals(type)) {
            result = false;
            for (var child : condition.getAsJsonArray("conditions")) {
                if (child.isJsonObject() && testJumpCondition(player, child.getAsJsonObject())) {
                    result = true;
                    break;
                }
            }
        } else if ("apoli:on_block".equals(type) && !condition.has("block_condition")
                && player instanceof LivingEntityJumpState jumpState) {
            result = jumpState.ssc$wasJumpStartedOnBlock();
        } else {
            result = FormPowerRuntime.test(player, player, condition);
        }
        return (condition.has("inverted") && condition.get("inverted").getAsBoolean()) != result;
    }

    @SubscribeEvent
    public static void fall(LivingFallEvent event) {
        if (!(event.getEntity() instanceof Player player) || player.level().isClientSide) return;
        final float[] distance = {event.getDistance()};
        final float[] multiplier = {event.getDamageMultiplier()};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            String type = FormPowerRegistry.typeOf(power);
            if (!"shape-shifter-curse:modfiy_fall_damage".equals(type)) return;
            distance[0] = (float) applyFallModifiers(distance[0], power, "modifier_fall_distance", "modifiers_fall_distance");
            multiplier[0] = (float) applyFallModifiers(multiplier[0], power, "modifier_damage_multiplier", "modifiers_damage_multiplier");
        });
        event.setDistance(Math.max(0.0F, distance[0]));
        event.setDamageMultiplier(Math.max(0.0F, multiplier[0]));
    }

    @SubscribeEvent
    public static void useItem(PlayerInteractEvent.RightClickItem event) {
        if (!event.getEntity().level().isClientSide) {
            if (handleCustomEdible(event.getEntity())) {
                event.setCanceled(true);
                return;
            }
            if (preventsItemUse(event.getEntity(), event.getItemStack())) {
                event.setCanceled(true);
                return;
            }
            runItemUseInteraction(event.getEntity(), event.getItemStack(), false);
        }
    }

    @SubscribeEvent
    public static void finishUsingItem(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof Player player) || player.level().isClientSide) return;
        ItemStack used = event.getItem();
        // Apoli action_on_item_use with trigger=finish fires after the use duration completes.
        runItemUseInteraction(player, used, true);
        if (used.is(Items.GOLDEN_APPLE) || used.is(Items.ENCHANTED_GOLDEN_APPLE)) {
            if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
                FormDefinition current = FormManager.current(player);
                if (!current.hasFlag("no_instinct") && !current.hasFlag("lock_instinct")) {
                    SscAdvancementTriggers.ON_USE_GOLDEN_APPLE.trigger(serverPlayer);
                }
                TransformativeEffectService.clear(serverPlayer);
            }
        }
        FoodProperties food = used.getFoodProperties(player);
        if (food == null) return;
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (!"apoli:modify_food".equals(FormPowerRegistry.typeOf(power))
                    || !FormPowerRuntime.matchesItem(used, power.getAsJsonObject("item_condition"))) return;
            // Vanilla applies the food's status effects inside the Eat event, so "prevent_effects"
            // removes them again here.
            if (FormPowerRuntime.booleanValue(power, "prevent_effects", false)) {
                for (var effectPair : food.getEffects()) {
                    player.removeEffect(effectPair.getFirst().getEffect());
                }
            }
        });
    }

    @SubscribeEvent
    public static void useBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!event.getEntity().level().isClientSide) {
            if (event.getHand() == net.minecraft.world.InteractionHand.MAIN_HAND
                    && BatAttachService.toggleOrAttach((net.minecraft.server.level.ServerPlayer) event.getEntity(),
                    event.getPos(), event.getFace())) {
                event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
                event.setCanceled(true);
                return;
            }
            if (useBlockPowers(event)) return;
            runInteraction(event.getEntity(), null, "apoli:action_on_block_use", event.getFace(), event.getHand());
        }
    }

    /** Block-use powers that change the clicked block replace the normal interaction. */
    private static boolean useBlockPowers(PlayerInteractEvent.RightClickBlock event) {
        Player player = event.getEntity();
        if (player.isSpectator() || event.getHand() != net.minecraft.world.InteractionHand.MAIN_HAND
                || !(player.level() instanceof net.minecraft.server.level.ServerLevel level)) return false;
        final boolean[] used = {false};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (used[0] || !"apoli:action_on_block_use".equals(FormPowerRegistry.typeOf(power))
                    || !power.has("block_action")
                    || !FormPowerRuntime.matchesBlockState(level, event.getPos(), power.getAsJsonObject("block_condition"))
                    || !FormPowerRuntime.matchesItem(player.getMainHandItem(), power.getAsJsonObject("item_condition"))
                    || !FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) return;
            FormPowerRuntime.executeBlock(level, event.getPos(), power.getAsJsonObject("block_action"));
            FormPowerRuntime.execute(player, player, power.getAsJsonObject("entity_action"));
            used[0] = true;
        });
        if (used[0]) {
            event.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            event.setCanceled(true);
        }
        return used[0];
    }

    @SubscribeEvent
    public static void breakBlock(BlockEvent.BreakEvent event) {
        if (event.getPlayer() instanceof net.minecraft.server.level.ServerPlayer player) {
            // A right-clicked attachment always detaches safely when its supporting block changes.
            BatAttachService.tick(player);
        }
    }

    @SubscribeEvent
    public static void useEntity(PlayerInteractEvent.EntityInteract event) {
        if (!event.getEntity().level().isClientSide && event.getTarget() instanceof LivingEntity target) {
            if (eatEntity(event.getEntity(), target)) {
                event.setCanceled(true);
                return;
            }
            runInteraction(event.getEntity(), target, "apoli:action_on_entity_use", null, event.getHand());
        }
    }

    @SubscribeEvent
    public static void breakSpeed(PlayerEvent.BreakSpeed event) {
        Player player = event.getEntity();
        final float[] speed = {event.getOriginalSpeed()};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if ("apoli:modify_break_speed".equals(FormPowerRegistry.typeOf(power))
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))
                    && (!power.has("block_condition") || FormPowerRuntime.matchesBlockState(player.level(),
                    event.getPosition().orElse(player.blockPosition()), power.getAsJsonObject("block_condition")))) {
                speed[0] = (float) FormPowerRuntime.applyModifier(speed[0], power.getAsJsonObject("modifier"));
            }
        });
        event.setNewSpeed(speed[0]);
    }

    private static void tickPower(Player player, ResourceLocation powerId, JsonObject power) {
        if ("apoli:exhaust".equals(FormPowerRegistry.typeOf(power))) {
            // Apoli's exhaust power drains hunger every "interval" ticks while its condition holds.
            int interval = Math.max(1, FormPowerRuntime.intValue(power, "interval", 20));
            if (player.tickCount % interval == 0
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) {
                float exhaustion = FormPowerRuntime.floatValue(power, "exhaustion", 0.0F);
                if (exhaustion != 0.0F) {
                    player.causeFoodExhaustion(exhaustion);
                }
            }
        }
        if ("apoli:action_over_time".equals(FormPowerRegistry.typeOf(power))) {
            int interval = Math.max(1, FormPowerRuntime.intValue(power, "interval", 20));
            Map<ResourceLocation, Integer> phases = ACTION_OVER_TIME_PHASES.computeIfAbsent(
                    player.getUUID(), ignored -> new HashMap<>());
            // Multiple powers may share a parent ID, but their schedules and edges are independent.
            ResourceLocation instanceId = ResourceLocation.fromNamespaceAndPath(powerId.getNamespace(),
                    powerId.getPath() + "/timer_" + UUID.nameUUIDFromBytes(power.toString().getBytes(StandardCharsets.UTF_8)).toString().replace("-", ""));
            Integer phase = phases.putIfAbsent(instanceId, player.tickCount % interval);
            if (phase != null && player.tickCount % interval == phase) {
                boolean active = FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"));
                Map<ResourceLocation, Boolean> prior = ACTION_OVER_TIME_ACTIVE.computeIfAbsent(
                        player.getUUID(), ignored -> new HashMap<>());
                boolean wasActive = prior.getOrDefault(instanceId, false);
                if (active) {
                    if (!wasActive) FormPowerRuntime.execute(player, player, power.getAsJsonObject("rising_action"));
                    FormPowerRuntime.execute(player, player, power.getAsJsonObject("entity_action"));
                } else if (wasActive) {
                    FormPowerRuntime.execute(player, player, power.getAsJsonObject("falling_action"));
                }
                prior.put(instanceId, active);
            }
        }
        if ("shape-shifter-curse:timer".equals(FormPowerRegistry.typeOf(power))) PowerTimers.tick(player, power);
        if ("shape-shifter-curse:add_sustained_instinct".equals(FormPowerRegistry.typeOf(power))
                && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) {
            InstinctService.add(player, FormPowerRuntime.stringValue(power, "instinct_effect_id", "shape-shifter-curse:unknown"),
                    FormPowerRuntime.floatValue(power, "value", 0.0F), FormPowerRuntime.intValue(power, "duration", 1), false);
        }
        if ("shape-shifter-curse:action_on_entity_in_range".equals(FormPowerRegistry.typeOf(power))) {
            int interval = Math.max(1, FormPowerRuntime.intValue(power, "detection_interval", 20));
            if (player.tickCount % interval == 0) {
                double radius = FormPowerRuntime.doubleValue(power, "action_radius", 4.0D);
                for (LivingEntity target : player.level().getEntitiesOfClass(LivingEntity.class, player.getBoundingBox().inflate(radius),
                        target -> target != player && FormPowerRuntime.test(player, target, power.getAsJsonObject("entity_condition")))) {
                    FormPowerRuntime.execute(player, target, power.getAsJsonObject("entity_action"));
                }
                // Fabric also runs the optional self_action on the owner once per detection interval.
                if (power.has("self_action")) {
                    FormPowerRuntime.execute(player, player, power.getAsJsonObject("self_action"));
                }
            }
        }
        if ("apoli:damage_over_time".equals(FormPowerRegistry.typeOf(power))) {
            UUID stateId = UUID.nameUUIDFromBytes((powerId + "|" + power).getBytes(StandardCharsets.UTF_8));
            Map<UUID, DamageOverTimeState> states = DAMAGE_OVER_TIME_STATES.computeIfAbsent(
                    player.getUUID(), ignored -> new HashMap<>());
            DamageOverTimeState state = states.computeIfAbsent(stateId, ignored -> new DamageOverTimeState());
            if (!FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) {
                if (state.outOfDamageTicks >= 20) state.inDamageTicks = 0;
                else state.outOfDamageTicks++;
                return;
            }
            state.outOfDamageTicks = 0;
            int interval = Math.max(1, FormPowerRuntime.intValue(power, "interval", 20));
            int onset = Math.max(0, FormPowerRuntime.intValue(power, "onset_delay", interval));
            if (state.inDamageTicks >= onset && (state.inDamageTicks - onset) % interval == 0) {
                String damageType = FormPowerRuntime.stringValue(power, "damage_type", "minecraft:generic");
                var source = "minecraft:on_fire".equals(damageType) ? player.damageSources().onFire()
                        : player.damageSources().generic();
                float amount = player.level().getDifficulty() == net.minecraft.world.Difficulty.EASY
                        ? FormPowerRuntime.floatValue(power, "damage_easy",
                                FormPowerRuntime.floatValue(power, "damage", 0.0F))
                        : FormPowerRuntime.floatValue(power, "damage", 0.0F);
                player.hurt(source, amount);
            }
            state.inDamageTicks++;
        }
    }

    private static void tickClientMovementAction(Player player, ResourceLocation powerId, JsonObject power,
                                                 Set<ResourceLocation> currentActions) {
        if (!"apoli:action_over_time".equals(FormPowerRegistry.typeOf(power))) return;
        JsonObject action = power.getAsJsonObject("entity_action");
        if (action == null || !"apoli:add_velocity".equals(FormPowerRegistry.typeOf(action))) return;
        currentActions.add(powerId);
        int interval = Math.max(1, FormPowerRuntime.intValue(power, "interval", 20));
        Map<ResourceLocation, Integer> phases = CLIENT_MOVEMENT_ACTION_PHASES.computeIfAbsent(
                player.getUUID(), ignored -> new HashMap<>());
        Integer phase = phases.putIfAbsent(powerId, player.tickCount % interval);
        if (phase != null && player.tickCount % interval == phase
                && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) {
            FormPowerRuntime.execute(player, player, action);
        }
    }

    private static void runInteraction(Player player, LivingEntity target, String expectedType, Direction face,
                                       net.minecraft.world.InteractionHand hand) {
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (power.has("hands") && power.get("hands").isJsonArray()) {
                boolean handAllowed = false;
                String usedHand = hand == net.minecraft.world.InteractionHand.MAIN_HAND ? "main_hand" : "off_hand";
                for (var allowed : power.getAsJsonArray("hands")) {
                    if (allowed.isJsonPrimitive() && usedHand.equals(allowed.getAsString())) {
                        handAllowed = true;
                        break;
                    }
                }
                if (!handAllowed) return;
            }
            if (power.has("directions") && power.get("directions").isJsonArray()) {
                boolean faceAllowed = false;
                for (var direction : power.getAsJsonArray("directions")) {
                    if (face != null && direction.isJsonPrimitive()
                            && face.getName().equals(direction.getAsString())) {
                        faceAllowed = true;
                        break;
                    }
                }
                if (!faceAllowed) return;
            }
            JsonObject condition = power.has("bientity_condition") ? power.getAsJsonObject("bientity_condition")
                    : power.getAsJsonObject("condition");
            if (expectedType.equals(FormPowerRegistry.typeOf(power)) && !power.has("block_action")
                    && FormPowerRuntime.test(player, target, condition)
                    && (!power.has("item_condition")
                    || FormPowerRuntime.matchesHeldItem(player, power.getAsJsonObject("item_condition")))) {
                FormPowerRuntime.execute(player, target, power.getAsJsonObject("entity_action"));
                FormPowerRuntime.executeHeldItemAction(player, power.getAsJsonObject("item_action"));
                if (target != null) {
                    FormPowerRuntime.executeBiEntity(player, target, power.getAsJsonObject("bientity_action"));
                }
                FormPowerRuntime.executeHeldItemAction(player, power.getAsJsonObject("held_item_action"));
            }
        });
    }

    /**
     * Apoli's action_on_item_use fires on a per-power {@code trigger}: "instant" on the
     * initial right-click, "finish" after the use duration completes (or a custom edible
     * is consumed). The stack to match is passed explicitly so finished stacks still match.
     */
    private static void runItemUseInteraction(Player player, ItemStack stack, boolean finish) {
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (!"apoli:action_on_item_use".equals(FormPowerRegistry.typeOf(power))) return;
            // Apoli ActionOnItemUsePower's omitted trigger defaults to FINISH.
            boolean powerFinish = "finish".equals(FormPowerRuntime.stringValue(power, "trigger", "finish"));
            if (powerFinish != finish) return;
            if (power.has("item_condition")
                    && !FormPowerRuntime.matchesItem(stack, power.getAsJsonObject("item_condition"))) return;
            JsonObject condition = power.has("bientity_condition") ? power.getAsJsonObject("bientity_condition")
                    : power.getAsJsonObject("condition");
            if (!FormPowerRuntime.test(player, player, condition)) return;
            FormPowerRuntime.execute(player, player, power.getAsJsonObject("entity_action"));
            FormPowerRuntime.executeHeldItemAction(player, power.getAsJsonObject("item_action"));
        });
    }

    private static boolean preventsItemUse(Player player, ItemStack usedStack) {
        final boolean[] prevents = {false};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if ("apoli:prevent_item_use".equals(FormPowerRegistry.typeOf(power))
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))
                    && FormPowerRuntime.matchesItem(usedStack, power.getAsJsonObject("item_condition"))) {
                prevents[0] = true;
            }
        });
        return prevents[0];
    }

    private static boolean handleCustomEdible(Player player) {
        ItemStack stack = player.getMainHandItem();
        if (stack.isEmpty()) return false;
        if (preventsItemUse(player, stack)) return false;
        ItemStack eaten = stack.copy();
        final boolean[] consumed = {false};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (!"shape-shifter-curse:custom_edible".equals(FormPowerRegistry.typeOf(power))
                    || !matchesCustomFood(stack, power) || (!power.has("always_edible") || !power.get("always_edible").getAsBoolean())
                    && player.getFoodData().getFoodLevel() >= 20) return;
            player.getFoodData().eat(FormPowerRuntime.intValue(power, "hunger", 0),
                    FormPowerRuntime.floatValue(power, "saturation_modifier", 0.0F));
            FormPowerRuntime.consumeHeldItem(player, 1);
            consumed[0] = true;
        });
        if (consumed[0]) {
            // Custom edibles consume without a vanilla use duration; fire finish-triggered item-use powers here.
            runItemUseInteraction(player, eaten, true);
        }
        return consumed[0];
    }

    private static boolean matchesCustomFood(ItemStack stack, JsonObject power) {
        if (!power.has("item_id_list") || !power.get("item_id_list").isJsonArray()) return false;
        ResourceLocation stackId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        for (var entry : power.getAsJsonArray("item_id_list")) {
            if (stackId.toString().equals(entry.getAsString())) return true;
        }
        return false;
    }

    /** Reconcile installed modifiers with the newly selected form immediately. */
    public static void onFormChanged(Player player) {
        UUID stateKey = attributeStateKey(player);
        FOOD_HEAL_REMAINDERS.remove(player.getUUID());
        DAMAGE_OVER_TIME_STATES.remove(player.getUUID());
        ACTION_OVER_TIME_PHASES.remove(player.getUUID());
        ACTION_OVER_TIME_ACTIVE.remove(player.getUUID());
        SHIELD_COOLDOWNS.remove(player.getUUID());
        if (!player.level().isClientSide) PowerTimers.forget(player);
        LAST_AXOLOTL_MOVE_DEBUG.remove(stateKey);
        LAST_AXOLOTL_MOVE_POSITION.remove(stateKey);
        refreshAttributes(player);
    }

    private static void refreshAttributes(Player player) {
        UUID stateKey = attributeStateKey(player);
        Map<UUID, AttributeInstance> owned = OWNED_ATTRIBUTE_MODIFIERS.computeIfAbsent(
                stateKey, ignored -> new HashMap<>());
        Set<UUID> wanted = new HashSet<>();
        Set<UUID> seen = new HashSet<>();
        FormPowerRegistry.visitActive(player, (id, power) -> refreshAttribute(player, id, power, wanted, seen, owned));
        owned.entrySet().removeIf(entry -> {
            if (wanted.contains(entry.getKey())) {
                return false;
            }
            Map<UUID, Boolean> healthStates = UPDATE_HEALTH_MODIFIERS.get(stateKey);
            boolean updateHealth = healthStates != null && healthStates.getOrDefault(entry.getKey(), false);
            float oldMaxHealth = player.getMaxHealth();
            float healthRatio = oldMaxHealth <= 0.0F ? 1.0F : player.getHealth() / oldMaxHealth;
            entry.getValue().removeModifier(entry.getKey());
            if (updateHealth && oldMaxHealth != player.getMaxHealth()) {
                player.setHealth(player.getMaxHealth() * healthRatio);
            }
            if (healthStates != null) {
                healthStates.remove(entry.getKey());
            }
            return true;
        });
        Map<UUID, DelayAttributeState> delayStates = DELAY_ATTRIBUTE_STATES.get(stateKey);
        if (delayStates != null) {
            delayStates.keySet().retainAll(seen);
        }
        Map<UUID, ConditionedAttributeState> conditionedStates = CONDITIONED_ATTRIBUTE_STATES.get(stateKey);
        if (conditionedStates != null) {
            conditionedStates.keySet().retainAll(seen);
        }
        Map<UUID, Boolean> updateHealthStates = UPDATE_HEALTH_MODIFIERS.get(stateKey);
        if (updateHealthStates != null) {
            updateHealthStates.keySet().retainAll(seen);
        }
        LAST_ATTRIBUTE_REFRESH_TICK.put(stateKey, player.tickCount);
    }

    /**
     * Integrated servers host the logical client and server in one JVM.  Their
     * Player instances have the same UUID but must never share transient-modifier
     * bookkeeping, or one side can believe the other side's modifier is local.
     */
    private static UUID attributeStateKey(Player player) {
        if (!player.level().isClientSide) {
            return player.getUUID();
        }
        return UUID.nameUUIDFromBytes(("client-attributes:" + player.getUUID())
                .getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The in-game power-status command writes to chat, not latest.log.  Keep a
     * compact server-log probe for the three Axolotl III land-speed powers so a
     * dedicated-server report contains the actual condition and installed state.
     * It is edge-triggered, so ordinary movement does not flood the log.
     */
    private static void logAxolotlMovementState(Player player) {
        if (!SscCommonConfig.ENABLE_MOVEMENT_DEBUG_LOGGING.get()) return;
        if (!"shape-shifter-curse:axolotl_3".equals(FormManager.current(player).id().toString())) {
            UUID stateKey = attributeStateKey(player);
            LAST_AXOLOTL_MOVE_DEBUG.remove(stateKey);
            LAST_AXOLOTL_MOVE_POSITION.remove(stateKey);
            return;
        }
        Vec3 velocity = player.getDeltaMovement();
        Vec3 position = player.position();
        UUID stateKey = attributeStateKey(player);
        Vec3 previousPosition = LAST_AXOLOTL_MOVE_POSITION.put(stateKey, position);
        Vec3 tickDisplacement = previousPosition == null ? Vec3.ZERO : position.subtract(previousPosition);
        double horizontalSpeed = Math.sqrt(velocity.x * velocity.x + velocity.z * velocity.z);
        String snapshot = "side=" + (player.level().isClientSide ? "client" : "server")
                + ", tick=" + player.tickCount
                + ", pos=(" + position.x + "," + position.y + "," + position.z + ")"
                + ", tickDisplacement=(" + tickDisplacement.x + "," + tickDisplacement.y + "," + tickDisplacement.z + ")"
                + ", horizontalDisplacement=" + Math.sqrt(tickDisplacement.x * tickDisplacement.x
                        + tickDisplacement.z * tickDisplacement.z)
                + ", yaw=" + player.getYRot() + ", pitch=" + player.getXRot()
                + ", swimming=" + player.isSwimming() + ", sprinting=" + player.isSprinting()
                + ", " + swimDebugString(player)
                + ", velocity=(" + velocity.x + "," + velocity.y + "," + velocity.z + ")"
                + ", horizontalSpeed=" + horizontalSpeed;
        if (!snapshot.equals(LAST_AXOLOTL_MOVE_DEBUG.put(stateKey, snapshot))) {
            ShapeShifterCurseForge.LOGGER.info("[SSC-MOVE-DEBUG] {}", snapshot);
        }
    }

    private static void adjustFoodHealTimer(Player player) {
        if (player.getFoodData().getFoodLevel() < 18 || player.getHealth() >= player.getMaxHealth()) return;
        Map<ResourceLocation, Float> remainders = FOOD_HEAL_REMAINDERS.computeIfAbsent(
                player.getUUID(), ignored -> new HashMap<>());
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (!"shape-shifter-curse:modify_food_heal".equals(FormPowerRegistry.typeOf(power))
                    || !FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) return;
            int rate = Math.max(1, FormPowerRuntime.intValue(power, "modify_food_timer_tick_rate", 20));
            if (player.tickCount % rate != 0) return;
            float pending = remainders.getOrDefault(id, 0.0F)
                    + FormPowerRuntime.floatValue(power, "food_timer_add_amount", 1.0F);
            int adjustment = pending > 0.0F ? (int) Math.floor(pending) : (int) Math.ceil(pending);
            remainders.put(id, pending - adjustment);
            FoodData food = player.getFoodData();
            food.tickTimer = Math.max(0, food.tickTimer + adjustment);
        });
    }

    private static boolean effectIsListed(net.minecraft.world.effect.MobEffect effect, JsonObject power) {
        ResourceLocation effectId = BuiltInRegistries.MOB_EFFECT.getKey(effect);
        boolean listed = false;
        // Apoli (and SSC's optional variant) accept a single "effect" and/or an "effects" list.
        if (power.has("effect") && power.get("effect").isJsonPrimitive()) {
            listed = Objects.requireNonNull(effectId).toString().equals(power.get("effect").getAsString());
        }
        if (!listed && power.has("effects") && power.get("effects").isJsonArray()) {
            for (var entry : power.getAsJsonArray("effects")) {
                if (Objects.requireNonNull(effectId).toString().equals(entry.getAsString())) {
                    listed = true;
                    break;
                }
            }
        }
        // "inverted" means immune to everything EXCEPT the listed effects.
        return (power.has("inverted") && power.get("inverted").getAsBoolean()) != listed;
    }

    /** Collects the "effect" and "effects" ids declared by an effect filter. */
    private static java.util.List<ResourceLocation> collectedEffectIds(JsonObject power) {
        java.util.List<ResourceLocation> ids = new java.util.ArrayList<>();
        if (power.has("effect") && power.get("effect").isJsonPrimitive()) {
            ResourceLocation id = ResourceLocation.tryParse(power.get("effect").getAsString());
            if (id != null) ids.add(id);
        }
        if (power.has("effects") && power.get("effects").isJsonArray()) {
            for (var entry : power.getAsJsonArray("effects")) {
                ResourceLocation id = ResourceLocation.tryParse(entry.getAsString());
                if (id != null) ids.add(id);
            }
        }
        return ids;
    }

    /** Ends a sprint already in progress when a prevent_sprinting power becomes active. */
    private static void enforceSprinting(Player player) {
        if (player.isSprinting() && preventsSprinting(player)) player.setSprinting(false);
    }

    /**
     * Whether an active apoli:prevent_sprinting power applies. Apoli makes the client's
     * "can sprint" check fail, so sprinting never starts; Forge blocks setSprinting(true) for
     * the same result (PreventSprintingMixin), on both logical sides.
     */
    public static boolean preventsSprinting(Player player) {
        final boolean[] prevent = {false};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (!prevent[0] && "apoli:prevent_sprinting".equals(FormPowerRegistry.typeOf(power))
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) {
                prevent[0] = true;
            }
        });
        return prevent[0];
    }

    private static boolean matchesProjectile(Projectile projectile, JsonObject condition) {
        if (condition == null) return true;
        String type = FormPowerRegistry.typeOf(condition);
        boolean result;
        if ("apoli:projectile".equals(type)) {
            ResourceLocation id = ResourceLocation.tryParse(FormPowerRuntime.stringValue(condition, "projectile", ""));
            result = (!condition.has("projectile") || id != null && id.equals(BuiltInRegistries.ENTITY_TYPE.getKey(projectile.getType())))
                    && (!condition.has("projectile_condition") || FormPowerRuntime.matchesEntityNbt(
                            projectile, condition.getAsJsonObject("projectile_condition")));
        } else if (("apoli:or".equals(type) || "apoli:and".equals(type)) && condition.has("conditions")) {
            boolean all = "apoli:and".equals(type);
            result = all;
            for (var entry : condition.getAsJsonArray("conditions")) {
                boolean match = entry.isJsonObject() && matchesProjectile(projectile, entry.getAsJsonObject());
                if (all && !match) { result = false; break; }
                if (!all && match) { result = true; break; }
            }
        } else {
            result = false;
        }
        return FormPowerRuntime.booleanValue(condition, "inverted", false) != result;
    }

    private static final int MAX_SHIELD_ATTACKERS = 64;
    /** Last game time each attacker triggered a virtual shield's actions, per defender and power. */
    private static final Map<UUID, Map<String, Long>> SHIELD_COOLDOWNS = new HashMap<>();

    private static boolean shieldActionReady(Player defender, JsonObject power, Entity attacker) {
        int cooldown = FormPowerRuntime.intValue(power, "action_cooldown_entity", 0);
        if (cooldown <= 0) return true;
        String key = System.identityHashCode(power) + "|" + (attacker == null ? "" : attacker.getUUID());
        Map<String, Long> seen = SHIELD_COOLDOWNS.computeIfAbsent(defender.getUUID(),
                ignored -> new java.util.LinkedHashMap<>(16, 0.75F, true) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
                        return size() > MAX_SHIELD_ATTACKERS;
                    }
                });
        long now = defender.level().getGameTime();
        Long last = seen.get(key);
        if (last != null && now - last < cooldown) return false;
        seen.put(key, now);
        return true;
    }

    /** True while a raised virtual shield occupies the player, as the lowered antlers do. */
    public static boolean blocksInteractions(Player player) {
        final boolean[] locked = {false};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (!locked[0] && "shape-shifter-curse:virtual_shield".equals(FormPowerRegistry.typeOf(power))
                    && FormPowerRuntime.booleanValue(power, "lock_interactions", false)
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("active_shield_condition"))) locked[0] = true;
        });
        return locked[0];
    }

    /** Strongest thorns level among raised virtual shields. */
    public static int virtualShieldThorns(Player player) {
        final int[] level = {0};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if ("shape-shifter-curse:virtual_shield".equals(FormPowerRegistry.typeOf(power)) && power.has("thorns_level")
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("active_shield_condition"))
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("thorns_condition"))) {
                level[0] = Math.max(level[0], FormPowerRuntime.intValue(power, "thorns_level", 0));
            }
        });
        return level[0];
    }

    /** Hits back with vanilla's thorns roll; a shooter is hurt rather than the projectile. */
    public static void applyShieldThorns(LivingEntity defender, net.minecraft.world.damagesource.DamageSource source, int level) {
        Entity attacker = source.getEntity();
        if (level <= 0 || defender.level().isClientSide || attacker == null || attacker == defender
                || source.is(net.minecraft.world.damagesource.DamageTypes.THORNS)) return;
        var random = defender.getRandom();
        if (net.minecraft.world.item.enchantment.ThornsEnchantment.shouldHit(level, random)) {
            attacker.hurt(defender.damageSources().thorns(defender),
                    net.minecraft.world.item.enchantment.ThornsEnchantment.getDamage(level, random));
        }
    }

    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void lockInteractions(PlayerInteractEvent event) {
        if (!event.isCancelable() || !blocksInteractions(event.getEntity())) return;
        event.setCancellationResult(net.minecraft.world.InteractionResult.FAIL);
        event.setCanceled(true);
    }

    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void lockAttacks(net.minecraftforge.event.entity.player.AttackEntityEvent event) {
        if (blocksInteractions(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void lockBlockBreaking(BlockEvent.BreakEvent event) {
        if (blocksInteractions(event.getPlayer())) event.setCanceled(true);
    }

    /** Called at LivingEntity.isDamageSourceBlocked, before vanilla shield processing. */
    public static boolean blocksWithVirtualShield(Player defender,
                                                   net.minecraft.world.damagesource.DamageSource source) {
        final boolean[] blocked = {false};
        FormPowerRegistry.visitActive(defender, (id, power) -> {
            if ("shape-shifter-curse:virtual_shield".equals(FormPowerRegistry.typeOf(power))
                    && FormPowerRuntime.test(defender, defender, power.getAsJsonObject("condition"))
                    && blocksWithOneVirtualShield(defender, source, power)) blocked[0] = true;
        });
        return blocked[0];
    }

    private static boolean blocksWithOneVirtualShield(Player defender,
                                                       net.minecraft.world.damagesource.DamageSource source,
                                                       JsonObject power) {
        if (!FormPowerRuntime.test(defender, defender,
                power.getAsJsonObject("active_shield_condition"))) return false;
        if (source.is(DamageTypeTags.BYPASSES_SHIELD)) return false;
        if (source.getDirectEntity() instanceof AbstractArrow arrow && arrow.getPierceLevel() > 0) return false;
        Vec3 sourcePosition = source.getSourcePosition();
        if (sourcePosition == null) return false;
        Vec3 incoming = sourcePosition.vectorTo(defender.position()).normalize();
        Vec3 facing = defender.getLookAngle();
        if (new Vec3(incoming.x, 0.0D, incoming.z).dot(new Vec3(facing.x, 0.0D, facing.z)) >= 0.0D) {
            return false;
        }
        Entity attacker = source.getEntity() != null ? source.getEntity() : source.getDirectEntity();
        if (!shieldActionReady(defender, power, attacker)) return true;
        FormPowerRuntime.execute(defender, defender, power.getAsJsonObject("taken_damage_action"));
        if (source.getEntity() instanceof LivingEntity living && living.canDisableShield()) {
            FormPowerRuntime.execute(defender, defender, power.getAsJsonObject("shield_break_action"));
        } else {
            FormPowerRuntime.execute(defender, defender, power.getAsJsonObject("normal_damage_action"));
        }
        return true;
    }

    private static double applyFallModifiers(double value, JsonObject power, String single, String plural) {
        if (power.has(single) && power.get(single).isJsonObject()) {
            value = FormPowerRuntime.applyModifier(value, power.getAsJsonObject(single));
        }
        if (power.has(plural) && power.get(plural).isJsonArray()) {
            for (var modifier : power.getAsJsonArray(plural)) {
                if (modifier.isJsonObject()) value = FormPowerRuntime.applyModifier(value, modifier.getAsJsonObject());
            }
        }
        return value;
    }

    private static void applyClimbing(Player player) {
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (!"shape-shifter-curse:climbing_ex".equals(FormPowerRegistry.typeOf(power))) return;
            if (ClimbingExService.isActive(player, id, power)) {
                player.resetFallDistance();
            }
        });
    }

    private static boolean eatEntity(Player player, LivingEntity target) {
        if (!player.getMainHandItem().isEmpty()) return false;
        final boolean[] ate = {false};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (ate[0] || !"shape-shifter-curse:eat_entity".equals(FormPowerRegistry.typeOf(power))
                    || !FormPowerRuntime.test(player, target, power.getAsJsonObject("condition"))) return;
            if (power.has("must_empty_hand") && power.get("must_empty_hand").getAsBoolean() && !player.getMainHandItem().isEmpty()) return;
            if (!power.has("food_map") || !power.get("food_map").isJsonArray()) return;
            ResourceLocation targetId = BuiltInRegistries.ENTITY_TYPE.getKey(target.getType());
            for (var mapping : power.getAsJsonArray("food_map")) {
                if (!mapping.isJsonObject() || !targetId.toString().equals(FormPowerRuntime.stringValue(mapping.getAsJsonObject(), "entity", ""))) continue;
                JsonObject food = mapping.getAsJsonObject().getAsJsonObject("food");
                if (food == null) continue;
                player.getFoodData().eat(FormPowerRuntime.intValue(food, "hunger", 0),
                        FormPowerRuntime.floatValue(food, "saturation", 0.0F));
                if (food.has("effects") && food.get("effects").isJsonArray()) {
                    for (var entry : food.getAsJsonArray("effects")) {
                        if (entry.isJsonObject() && entry.getAsJsonObject().has("effect")) {
                            JsonObject apply = new JsonObject();
                            apply.addProperty("type", "apoli:apply_effect");
                            apply.add("effect", entry.getAsJsonObject().getAsJsonObject("effect"));
                            FormPowerRuntime.execute(player, player, apply);
                        }
                    }
                }
                target.hurt(player.damageSources().playerAttack(player), Float.MAX_VALUE);
                ate[0] = true;
                break;
            }
        });
        return ate[0];
    }

    private static void maintainBreathingAndImmunity(Player player) {
        FormPowerRegistry.visitActive(player, (id, power) -> {
            String type = FormPowerRegistry.typeOf(power);
            if ("shape-shifter-curse:optional_effect_immunity".equals(type)) {
                if (power.has("inverted") && power.get("inverted").getAsBoolean()) {
                    // Immune to everything except the listed effects.
                    for (var instance : new java.util.ArrayList<>(player.getActiveEffects())) {
                        if (!effectIsListed(instance.getEffect(), power)) {
                            player.removeEffect(instance.getEffect());
                        }
                    }
                } else {
                    for (ResourceLocation effectId : collectedEffectIds(power)) {
                        var effect = BuiltInRegistries.MOB_EFFECT.get(effectId);
                        if (effect != null) player.removeEffect(effect);
                    }
                }
            }
        });
    }

    /**
     * Forge port of Fabric's CustomWaterBreathingMixin UpdateAir tick (moisture/oxygen).
     * Vanilla's underwater air drain is neutralized in {@link #onLivingBreathe}. This runs
     * at the end of Player.tick, matching Fabric's UpdateAir mixin:
     * <ul>
     *   <li>creative refills to maxAir (Fabric first branch); without this,
     *       creative air sticks at &le;0 and every air&gt;0-gated power (e.g. axolotl
     *       sprinting_speed) silently stops working;</li>
     *   <li>land drain follows the current Fabric respiration-style roll: normally
     *       one air point is consumed with probability {@code 1 / (level + 1)} per tick;
     *       {@code level &gt;= 1000} prevents the drain;</li>
     *   <li>eye-in-water recovers by +4; rain and breathing effects retain vanilla's
     *       baseTick +4 and this tick's +4, as in Fabric;</li>
     *   <li>depleted state: without damage configured negatives clamp to -1
     *       ("oxygen (moisture)"); with damage configured the -20 loop deals the
     *       custom gills damage instead of vanilla drown (see {@link #onLivingDrown}).</li>
     * </ul>
     */
    private static void tickCustomWaterBreathing(Player player) {
        final int[] totalLevel = {0};
        final boolean[] damageWhenNoAir = {false};
        final boolean[] any = {false};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (!"shape-shifter-curse:custom_water_breathing".equals(FormPowerRegistry.typeOf(power))) return;
            if (!FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) return;
            any[0] = true;
            totalLevel[0] += Math.max(0, FormPowerRuntime.intValue(power, "land_water_breathing_level", 24));
            if (FormPowerRuntime.booleanValue(power, "damage_when_no_air", false)) damageWhenNoAir[0] = true;
        });
        if (!any[0]) return;

        if (player.isCreative()) {
            if (player.getAirSupply() < player.getMaxAirSupply()) {
                player.setAirSupply(player.getMaxAirSupply());
            }
            return;
        }
        if (!isDryLandForCustomWaterBreathing(player)) {
            if (player.getAirSupply() < player.getMaxAirSupply()) {
                player.setAirSupply(Math.min(player.getAirSupply() + 4, player.getMaxAirSupply()));
            }
        } else {
            boolean skip = totalLevel[0] >= 1000
                    || (totalLevel[0] > 0 && player.getRandom().nextInt(totalLevel[0] + 1) > 0);
            player.setAirSupply(player.getAirSupply() - (skip ? 0 : 1));
        }
        if (damageWhenNoAir[0]) {
            if (player.getAirSupply() == -20) {
                player.setAirSupply(0);
                if (player.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
                    serverLevel.sendParticles(net.minecraft.core.particles.ParticleTypes.BUBBLE,
                            player.getX(), player.getY() + 0.5D, player.getZ(),
                            8, 0.5D, 0.1D, 0.5D, 0.0D);
                }
                player.hurt(gillsDamageSource(player), 2.0F);
            }
        } else {
            if (player.getAirSupply() < 0) {
                player.setAirSupply(-1);
            }
        }
    }

    /** Matches Entity.isInRain, which checks both the feet and top of the bounding box. */
    private static boolean isInRain(Player player) {
        BlockPos pos = player.blockPosition();
        return player.level().isRainingAt(pos) || player.level().isRainingAt(
                BlockPos.containing(pos.getX(), player.getBoundingBox().maxY, pos.getZ()));
    }

    /** Shared by the baseTick hook and the Player.tick moisture update. */
    public static boolean isDryLandForCustomWaterBreathing(Player player) {
        return !player.isEyeInFluid(net.minecraft.tags.FluidTags.WATER)
                && !player.hasEffect(MobEffects.WATER_BREATHING)
                && !player.hasEffect(MobEffects.CONDUIT_POWER)
                && !isInRain(player);
    }

    public static boolean hasCustomWaterBreathing(Player player) {
        final boolean[] active = {false};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if (!active[0] && "shape-shifter-curse:custom_water_breathing".equals(FormPowerRegistry.typeOf(power))
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) {
                active[0] = true;
            }
        });
        return active[0];
    }

    private static net.minecraft.world.damagesource.DamageSource gillsDamageSource(Player player) {
        var key = net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DAMAGE_TYPE,
                ResourceLocation.fromNamespaceAndPath(ShapeShifterCurseForge.RESOURCE_NAMESPACE, "no_water_for_gills"));
        var holder = player.level().registryAccess().registryOrThrow(
                net.minecraft.core.registries.Registries.DAMAGE_TYPE).getHolderOrThrow(key);
        return new net.minecraft.world.damagesource.DamageSource(holder);
    }

    /**
     * Stops vanilla's underwater drain and dry-land refill for custom water breathers.
     * Rain and breathing effects keep their normal baseTick refill, followed by the
     * Player.tick refill in {@link #tickCustomWaterBreathing}, matching Fabric.
     */
    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void onLivingBreathe(net.minecraftforge.event.entity.living.LivingBreatheEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (!hasCustomWaterBreathing(player)) return;
        event.setConsumeAirAmount(0);
        if (isDryLandForCustomWaterBreathing(player)
                || player.isEyeInFluid(net.minecraft.tags.FluidTags.WATER)) {
            event.setCanRefillAir(false);
            event.setRefillAirAmount(0);
        }
    }

    /**
     * Takes over the -20 drowning loop for power holders: vanilla drown is cancelled,
     * {@link #tickCustomWaterBreathing} applies the custom gills damage (or the -1 clamp)
     * on the same tick instead.
     */
    @SubscribeEvent
    public static void onLivingDrown(net.minecraftforge.event.entity.living.LivingDrownEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (hasCustomWaterBreathing(player)) {
            event.setCanceled(true);
        }
    }

    /**
     * Applies only the modifiers selected by the current form.  Keeping an already installed
     * modifier avoids a remove/add attribute packet every server tick, while the owned set
     * removes modifiers from a previous form (including children of apoli:multiple).
     */
    private static void refreshAttribute(Player player, ResourceLocation powerId, JsonObject power,
                                         Set<UUID> wanted, Set<UUID> seen, Map<UUID, AttributeInstance> owned) {
        String type = FormPowerRegistry.typeOf(power);
        boolean waterSpeedModifier = "shape-shifter-curse:in_water_speed_modifier".equals(type);
        if (!"apoli:attribute".equals(type) && !"apoli:conditioned_attribute".equals(type)
                && !"shape-shifter-curse:delay_attribute".equals(type) && !waterSpeedModifier) {
            return;
        }

        JsonObject modifier = waterSpeedModifier ? null : power.getAsJsonObject("modifier");
        ResourceLocation attributeId = waterSpeedModifier ? LEGACY_WATER_SPEED
                : ResourceLocation.tryParse(FormPowerRuntime.stringValue(modifier, "attribute", ""));
        // Additional Entity Attributes supplied the Fabric water-speed attribute. Forge 1.20.1
        // has the same movement hook built in; mapping it preserves the original JSON values
        // without retaining that dependency.
        Attribute attribute = LEGACY_WATER_SPEED.equals(attributeId)
                ? ForgeMod.SWIM_SPEED.get()
                : attributeId == null ? null : BuiltInRegistries.ATTRIBUTE.get(attributeId);
        AttributeInstance instance = attribute == null ? null : player.getAttribute(attribute);
        if (instance == null) {
            return;
        }

        UUID uuid = attributeModifierId(powerId, attributeId, power);
        seen.add(uuid);
        boolean updateHealth = power.has("updateHealth") && power.get("updateHealth").getAsBoolean();
        UPDATE_HEALTH_MODIFIERS.computeIfAbsent(attributeStateKey(player), ignored -> new HashMap<>()).put(uuid, updateHealth);
        if (!attributeConditionMet(player, power, type, uuid)) {
            return;
        }

        wanted.add(uuid);
        owned.put(uuid, instance);
        if (instance.getModifier(uuid) != null) {
            return;
        }

        boolean isLegacy = LEGACY_WATER_SPEED.equals(attributeId);
        AttributeModifier.Operation operation;
        double amount;
        if (waterSpeedModifier) {
            // Fabric's in_water_speed_modifier multiplies travel's g by this top-level factor.
            // Forge multiplies g by SWIM_SPEED.getValue(), so m maps to a MULTIPLY_TOTAL m-1.
            operation = AttributeModifier.Operation.MULTIPLY_TOTAL;
            amount = FormPowerRuntime.doubleValue(power, "modifier", 1.0D) - 1.0D;
        } else if (isLegacy) {
            // AdditionalEntityAttributes sets WATER_SPEED's base to travel's g and returns
            // base * (1 + value). Forge SWIM_SPEED has base 1.0, so the same result is a
            // MULTIPLY_BASE modifier of the raw value (1.2 -> 2.2x, matching Fabric).
            operation = AttributeModifier.Operation.MULTIPLY_BASE;
            amount = FormPowerRuntime.doubleValue(modifier, "value", 1.0D);
        } else {
            // Apoli's extended attribute operations are collapsed to the three vanilla
            // AttributeModifier operations. SSC's data only uses addition/multiply_base/multiply_total,
            // so this is currently equivalent, but it is not a general Apoli attribute pipeline.
            operation = switch (FormPowerRuntime.stringValue(modifier, "operation", "addition")) {
                case "multiply_base" -> AttributeModifier.Operation.MULTIPLY_BASE;
                case "multiply_total" -> AttributeModifier.Operation.MULTIPLY_TOTAL;
                default -> AttributeModifier.Operation.ADDITION;
            };
            amount = FormPowerRuntime.doubleValue(modifier, "value", 0.0D);
        }
        float oldMaxHealth = player.getMaxHealth();
        float healthRatio = oldMaxHealth <= 0.0F ? 1.0F : player.getHealth() / oldMaxHealth;
        instance.addTransientModifier(new AttributeModifier(uuid,
                waterSpeedModifier ? powerId.toString() : FormPowerRuntime.stringValue(modifier, "name", powerId.toString()),
                amount, operation));
        if (updateHealth && oldMaxHealth != player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth() * healthRatio);
        }
    }

    private static boolean attributeConditionMet(Player player, JsonObject power, String type, UUID modifierId) {
        if ("apoli:attribute".equals(type)) {
            return true;
        }
        if ("shape-shifter-curse:in_water_speed_modifier".equals(type)) {
            return player.isInWater() && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"));
        }
        if ("apoli:conditioned_attribute".equals(type)) {
            ConditionedAttributeState state = CONDITIONED_ATTRIBUTE_STATES
                    .computeIfAbsent(attributeStateKey(player), ignored -> new HashMap<>())
                    .computeIfAbsent(modifierId, ignored -> new ConditionedAttributeState());
            int tickRate = Math.max(1, FormPowerRuntime.intValue(power, "tick_rate", 20));
            if (!state.initialized || player.tickCount % tickRate == 0) {
                state.applied = FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"));
                state.initialized = true;
            }
            return state.applied;
        }
        boolean conditionMet = FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"));
        if (!"shape-shifter-curse:delay_attribute".equals(type)) {
            return conditionMet;
        }
        DelayAttributeState state = DELAY_ATTRIBUTE_STATES.computeIfAbsent(attributeStateKey(player), ignored -> new HashMap<>())
                .computeIfAbsent(modifierId, ignored -> new DelayAttributeState(
                        Math.max(0, FormPowerRuntime.intValue(power, "delay", 0))));
        int tickRate = Math.max(1, FormPowerRuntime.intValue(power, "tick_rate", 1));
        if (player.tickCount % tickRate != 0) {
            return state.applied;
        }
        if (conditionMet == state.applied) {
            state.transitionTicks = 0;
            return state.applied;
        }
        if (state.transitionTicks >= state.delay) {
            state.applied = conditionMet;
            state.transitionTicks = 0;
        } else {
            state.transitionTicks++;
        }
        return state.applied;
    }

    /** Server-side probe used by /ssc power status to verify the complete swim-speed chain. */
    public static SwimSpeedDebug swimSpeedDebug(Player player) {
        AttributeInstance instance = player.getAttribute(ForgeMod.SWIM_SPEED.get());
        List<SwimModifierDebug> powers = new ArrayList<>();
        FormPowerRegistry.visitActive(player, (powerId, power) -> {
            String type = FormPowerRegistry.typeOf(power);
            boolean waterSpeedModifier = "shape-shifter-curse:in_water_speed_modifier".equals(type);
            if (!"apoli:attribute".equals(type) && !"apoli:conditioned_attribute".equals(type)
                    && !"shape-shifter-curse:delay_attribute".equals(type) && !waterSpeedModifier) {
                return;
            }
            JsonObject modifier = waterSpeedModifier ? null : power.getAsJsonObject("modifier");
            ResourceLocation attributeId = waterSpeedModifier ? LEGACY_WATER_SPEED
                    : ResourceLocation.tryParse(FormPowerRuntime.stringValue(modifier, "attribute", ""));
            if (!LEGACY_WATER_SPEED.equals(attributeId)) {
                return;
            }
            UUID modifierId = attributeModifierId(powerId, attributeId, power);
            boolean conditionMet = attributeConditionMet(player, power, type, modifierId);
            boolean installed = instance != null && instance.getModifier(modifierId) != null;
            powers.add(new SwimModifierDebug(powerId, conditionMet, installed,
                    waterSpeedModifier ? FormPowerRuntime.doubleValue(power, "modifier", 1.0D) - 1.0D
                            : FormPowerRuntime.doubleValue(modifier, "value", 0.0D),
                    waterSpeedModifier ? "multiply_total" : FormPowerRuntime.stringValue(modifier, "operation", "addition")));
        });
        return new SwimSpeedDebug(instance != null, instance == null ? 0.0D : instance.getBaseValue(),
                instance == null ? 0.0D : instance.getValue(),
                LAST_ATTRIBUTE_REFRESH_TICK.getOrDefault(attributeStateKey(player), -1), List.copyOf(powers));
    }

    private static UUID attributeModifierId(ResourceLocation powerId, ResourceLocation attributeId, JsonObject power) {
        return UUID.nameUUIDFromBytes((powerId + "|" + attributeId + "|" + power)
                .getBytes(StandardCharsets.UTF_8));
    }

    /** Compact water-speed summary appended to the axolotl move probe. */
    private static String swimDebugString(Player player) {
        SwimSpeedDebug swim = swimSpeedDebug(player);
        String modifiers = swim.powers().stream()
                .map(power -> power.powerId().getPath() + "=" + power.conditionMet() + "/" + power.installed()
                        + "(" + power.amount() + "," + power.operation() + ")")
                .reduce((left, right) -> left + "," + right).orElse("<none>");
        return "swim=" + swim.effectiveValue() + ", swimPowers=" + modifiers;
    }

    public record SwimSpeedDebug(boolean attributePresent, double baseValue, double effectiveValue,
                                 int lastRefreshTick, List<SwimModifierDebug> powers) {
    }

    public record SwimModifierDebug(ResourceLocation powerId, boolean conditionMet, boolean installed,
                                    double amount, String operation) {
    }

    /** Movement-speed probe for the walk-vs-sprint report: lists every movement_speed
     * modifier (installed or not), the vanilla sprint boost, and the live sprint flag. */
    public static MoveSpeedDebug moveSpeedDebug(Player player) {
        var instance = player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
        List<SwimModifierDebug> powers = new ArrayList<>();
        FormPowerRegistry.visitActive(player, (powerId, power) -> {
            String type = FormPowerRegistry.typeOf(power);
            if (!"apoli:attribute".equals(type) && !"apoli:conditioned_attribute".equals(type)
                    && !"shape-shifter-curse:delay_attribute".equals(type)) {
                return;
            }
            com.google.gson.JsonElement modEl = power.get("modifier");
            if (modEl == null || !modEl.isJsonObject()) return;
            JsonObject modifier = modEl.getAsJsonObject();
            ResourceLocation attributeId = ResourceLocation.tryParse(
                    FormPowerRuntime.stringValue(modifier, "attribute", ""));
            if (attributeId == null || !attributeId.toString().equals("minecraft:generic.movement_speed")) {
                return;
            }
            UUID modifierId = attributeModifierId(powerId, attributeId, power);
            boolean conditionMet = attributeConditionMet(player, power, type, modifierId);
            boolean installed = instance != null && instance.getModifier(modifierId) != null;
            powers.add(new SwimModifierDebug(powerId, conditionMet, installed,
                    FormPowerRuntime.doubleValue(modifier, "value", 0.0D),
                    FormPowerRuntime.stringValue(modifier, "operation", "addition")));
        });
        boolean vanillaBoost = false;
        try {
            vanillaBoost = instance != null && instance.getModifier(
                    UUID.fromString("662A6B8D-DA3E-4C1C-8813-96EA6097278D")) != null;
        } catch (IllegalArgumentException ignored) { }
        return new MoveSpeedDebug(player.isSprinting(), instance != null,
                instance == null ? 0.0D : instance.getBaseValue(),
                instance == null ? 0.0D : instance.getValue(), vanillaBoost,
                LAST_ATTRIBUTE_REFRESH_TICK.getOrDefault(attributeStateKey(player), -1), List.copyOf(powers));
    }

    public record MoveSpeedDebug(boolean sprinting, boolean attributePresent, double baseValue,
                                 double effectiveValue, boolean vanillaSprintBoost, int lastRefreshTick,
                                 List<SwimModifierDebug> powers) {
    }

    private static final class DelayAttributeState {
        private final int delay;
        private int transitionTicks;
        private boolean applied;

        private DelayAttributeState(int delay) {
            this.delay = delay;
            // Fabric initializes NowDelay to TargetDelay so an already-active
            // condition applies on the power's first tick.
            this.transitionTicks = delay;
        }
    }

    private static final class ConditionedAttributeState {
        private boolean initialized;
        private boolean applied;
    }
}
