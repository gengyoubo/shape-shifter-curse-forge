package net.onixary.shapeShifterCurseForge.entity;

import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.AgeableMob;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.BreedGoal;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.goal.FollowParentGoal;
import net.minecraft.world.entity.ai.goal.LookAtPlayerGoal;
import net.minecraft.world.entity.ai.goal.PanicGoal;
import net.minecraft.world.entity.ai.goal.RandomLookAroundGoal;
import net.minecraft.world.entity.ai.goal.TemptGoal;
import net.minecraft.world.entity.ai.goal.WaterAvoidingRandomStrollGoal;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.onixary.shapeShifterCurseForge.api.SscApi;
import net.onixary.shapeShifterCurseForge.capability.PlayerFormData;
import net.onixary.shapeShifterCurseForge.form.FormManager;
import net.onixary.shapeShifterCurseForge.form.FormRegistry;
import software.bernie.geckolib.animatable.GeoEntity;
import software.bernie.geckolib.core.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.core.animation.AnimatableManager;
import software.bernie.geckolib.core.animation.AnimationController;
import software.bernie.geckolib.core.animation.RawAnimation;
import software.bernie.geckolib.util.GeckoLibUtil;

/** The deer spirit cannot be fought; a shifter without a form touches it to receive the sika deer's effect. */
public final class TransformativeDeerEntity extends Animal implements GeoEntity {
    private static final double RESONANCE_RANGE = 4.0D;
    private static final int DESPAWN_GRACE_TICKS = 120 * 20;
    private static final int DESPAWN_GRACE_RANGE = 256;
    private static final RawAnimation WALK = RawAnimation.begin().thenLoop("sika_deer_3_walk");
    private static final RawAnimation IDLE = RawAnimation.begin().thenLoop("sika_deer_3_idle");
    private final AnimatableInstanceCache geoCache = GeckoLibUtil.createInstanceCache(this);

    public TransformativeDeerEntity(EntityType<? extends Animal> type, Level level) {
        super(type, level);
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes().add(Attributes.MAX_HEALTH, 20.0D)
                .add(Attributes.ATTACK_DAMAGE, 1.0D).add(Attributes.MOVEMENT_SPEED, 0.3D);
    }

    @Override
    protected void registerGoals() {
        goalSelector.addGoal(0, new FloatGoal(this));
        goalSelector.addGoal(1, new PanicGoal(this, 2.0D));
        goalSelector.addGoal(2, new BreedGoal(this, 1.0D));
        goalSelector.addGoal(3, new TemptGoal(this, 1.25D, Ingredient.of(Items.WHEAT), false));
        goalSelector.addGoal(4, new FollowParentGoal(this, 1.25D));
        goalSelector.addGoal(5, new WaterAvoidingRandomStrollGoal(this, 1.0D));
        goalSelector.addGoal(6, new LookAtPlayerGoal(this, Player.class, 6.0F));
        goalSelector.addGoal(7, new RandomLookAroundGoal(this));
    }

    /** Vanilla combat targeting, including the warden's, checks this flag. */
    @Override
    public boolean isInvulnerable() {
        return true;
    }

    /** /kill and the void still remove it. */
    @Override
    public boolean isInvulnerableTo(DamageSource source) {
        return !source.is(DamageTypes.GENERIC_KILL) && !source.is(DamageTypes.FELL_OUT_OF_WORLD);
    }

    @Override
    public boolean isAttackable() {
        return false;
    }

    /** Attacks and projectiles pass through it, but it can still be pushed. */
    @Override
    public boolean isPickable() {
        return false;
    }

    /**
     * Forest chunks can start ticking beyond the vanilla 128-block despawn radius, so a new
     * spirit waits for the player to reach it before the usual cleanup.
     */
    @Override
    public boolean removeWhenFarAway(double distanceSquared) {
        return tickCount >= DESPAWN_GRACE_TICKS || distanceSquared > DESPAWN_GRACE_RANGE * DESPAWN_GRACE_RANGE;
    }

    /** Only a right click can pick a spirit, and only in front of the first block or other entity. */
    public static HitResult interactionTarget(Entity camera, Vec3 start, HitResult original, double reach) {
        Vec3 end = original.getLocation();
        double limit = Math.min(reach * reach, start.distanceToSqr(end));
        HitResult hit = ProjectileUtil.getEntityHitResult(camera, start, end, new AABB(start, end).inflate(1.0D),
                entity -> entity instanceof TransformativeDeerEntity && entity.isAlive(), limit);
        return hit != null ? hit : original;
    }

    @Override
    public void tick() {
        super.tick();
        if (!isAlive()) return;
        if (level() instanceof ServerLevel level) {
            for (ServerPlayer player : level.players()) {
                if (canResonate(player) && SscApi.currentForm(player)
                        .map(data -> data instanceof PlayerFormData forms && forms.markDeerResonance()).orElse(false)) {
                    player.sendSystemMessage(Component.translatable("info.shape-shifter-curse.deer_resonance")
                            .withStyle(ChatFormatting.LIGHT_PURPLE));
                }
            }
        } else if (!isInvisible()) {
            spawnMotes();
        }
    }

    /** Motes drift just outside the coat, so the opaque model doesn't hide them. */
    private void spawnMotes() {
        int phase = tickCount + getId();
        if (phase % 40 == 0) {
            double angle = random.nextDouble() * Math.PI * 2.0D;
            double radius = getBbWidth() * (0.6D + random.nextDouble() * 0.3D);
            level().addParticle(ParticleTypes.END_ROD, getX() + Math.cos(angle) * radius,
                    getY(0.4D + random.nextDouble() * 0.6D), getZ() + Math.sin(angle) * radius,
                    0.0D, 0.012D + random.nextDouble() * 0.01D, 0.0D);
        }
        if (phase % 25 == 12 && onGround() && !isInWater()) {
            double dx = getX() - xo;
            double dz = getZ() - zo;
            if (dx * dx + dz * dz > 0.0004D) {
                level().addParticle(ParticleTypes.END_ROD, getRandomX(0.5D), getY() + 0.08D, getRandomZ(0.5D),
                        0.0D, 0.006D, 0.0D);
            }
        }
    }

    private boolean canResonate(Player player) {
        return distanceToSqr(player) <= RESONANCE_RANGE * RESONANCE_RANGE && player.isAlive() && !player.isSpectator()
                && FormRegistry.ORIGINAL_SHIFTER.equals(FormManager.current(player).id());
    }

    @Override
    public InteractionResult mobInteract(Player player, InteractionHand hand) {
        // A failed item use in the main hand also tries the off hand.
        if (hand != InteractionHand.MAIN_HAND || !player.getMainHandItem().isEmpty()
                || !isAlive() || !canResonate(player) || !player.hasLineOfSight(this)) {
            return super.mobInteract(player, hand);
        }
        TransformativeMobEffects.tryApply(player, 1.0F, "sika_deer_0");
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override
    public AgeableMob getBreedOffspring(ServerLevel level, AgeableMob partner) {
        return null;
    }

    @Override
    public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
        controllers.add(new AnimationController<>(this, "locomotion", 3,
                state -> state.setAndContinue(state.isMoving() ? WALK : IDLE)));
    }

    @Override
    public AnimatableInstanceCache getAnimatableInstanceCache() {
        return geoCache;
    }
}
