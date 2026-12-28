package net.onixary.shapeShifterCurseForge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.player.AbstractClientPlayer;
import net.onixary.shapeShifterCurseForge.client.render.BedrockAnimationPlayer;
import net.onixary.shapeShifterCurseForge.client.render.FormClientRenderEvents;
import net.onixary.shapeShifterCurseForge.client.render.FormGeoAnimatable;
import net.onixary.shapeShifterCurseForge.client.render.FormGeoRenderer;
import net.onixary.shapeShifterCurseForge.form.FormDefinition;
import net.onixary.shapeShifterCurseForge.form.FormManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.world.phys.Vec3;
import net.onixary.shapeShifterCurseForge.form.FormBodyType;

/**
 * Mirrors PAL's {@code PlayerRendererMixin#applyBodyTransforms}: the {@code body} clip
 * channel is a renderer-level transform that must sit inside vanilla's own matrix
 * stack. The Pre-pass copy only feeds the Geo overlay; vanilla layers (armor via
 * {@code copyPropertiesTo}, held items, capes) never see it, so armor keeps an
 * upright pose while the form prostrates. Applying the stored transform here puts
 * every vanilla layer under the same root motion, exactly like Fabric.
 *
 * <p>Player renderers only exist on the client, so this mixin never activates on a
 * dedicated server.</p>
 */
// Run the SSC root after PlayerAnimator's priority-1000 root injection.
@Mixin(value = net.minecraft.client.renderer.entity.player.PlayerRenderer.class, priority = 1100)
public abstract class PlayerRendererBodyMixin {
    /**
     * Feral forms carry items in the mouth (FeralMouthItemLayer), like vanilla's fox, so the
     * humanoid hand poses (item, block, bow, crossbow...) must not reach the front legs. Feral
     * clips that only move a leg keep its vanilla rotation (PAL semantics), which otherwise
     * lifted the right front paw whenever an item was held. Runs before RenderPlayerEvent.Pre,
     * so the Geo pre-pass and the vanilla pass both see it.
     */
    @Inject(method = "setModelProperties(Lnet/minecraft/client/player/AbstractClientPlayer;)V", at = @At("RETURN"))
    private void ssc$feralArmPoses(AbstractClientPlayer player, CallbackInfo ci) {
        if (FormManager.current(player).bodyType() != FormBodyType.FERAL) return;
        net.minecraft.client.model.PlayerModel<AbstractClientPlayer> model =
                ((net.minecraft.client.renderer.entity.player.PlayerRenderer) (Object) this).getModel();
        model.rightArmPose = net.minecraft.client.model.HumanoidModel.ArmPose.EMPTY;
        model.leftArmPose = net.minecraft.client.model.HumanoidModel.ArmPose.EMPTY;
    }

    /**
     * Fabric's {@code FeralPlayerEntityRendererMixin}: feral clips author their own crouch, so
     * vanilla's 2px sneak drop must not lower the form, armor and held items again.
     */
    @Inject(method = "getRenderOffset(Lnet/minecraft/client/player/AbstractClientPlayer;F)Lnet/minecraft/world/phys/Vec3;",
            at = @At("RETURN"), cancellable = true)
    private void ssc$cancelFeralSneakOffset(AbstractClientPlayer player, float partialTick,
                                            CallbackInfoReturnable<Vec3> cir) {
        if (FormManager.current(player).bodyType() == FormBodyType.FERAL) {
            cir.setReturnValue(Vec3.ZERO);
        }
    }

    /**
     * Fabric {@code PlayerEntityRendererFallFlyingMixin}: a feral body is already horizontal, so
     * after vanilla's velocity-alignment yaw it is tipped back up by 90 degrees. Without this the
     * elytra and other vanilla layers point straight down while the form glides.
     * {@link FormClientRenderEvents} applies the same rotation to the Geo pre-pass.
     */
    @Inject(method = "setupRotations(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;FFF)V",
            at = @At(value = "INVOKE", ordinal = 0, shift = At.Shift.AFTER,
                    target = "Lcom/mojang/blaze3d/vertex/PoseStack;mulPose(Lorg/joml/Quaternionf;)V"),
            slice = @Slice(from = @At(value = "INVOKE", target = "Ljava/lang/Math;acos(D)D", remap = false)))
    private void ssc$feralFallFlyingRotation(AbstractClientPlayer player, PoseStack poseStack,
                                             float age, float bodyYaw, float partialTick, CallbackInfo ci) {
        if (player.isFallFlying() && FormManager.current(player).bodyType() == FormBodyType.FERAL) {
            poseStack.mulPose(Axis.XP.rotationDegrees(90.0F));
        }
    }

    @Inject(method = "setupRotations(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;FFF)V",
            at = @At("HEAD"))
    private void ssc$scaleForm(AbstractClientPlayer player, PoseStack poseStack,
                                float age, float bodyYaw, float partialTick, CallbackInfo ci) {
        FormDefinition form = FormManager.current(player);
        if (form.hasFlag("special_form") || form.stage() > 0) {
            poseStack.scale(form.widthScale(), form.heightScale(), form.widthScale());
        }
    }

    /** Fabric's no_vanilla_scale_modify flag: undo the player model's 0.9375 for forms drawn at full size. */
    @Inject(method = "scale(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;F)V",
            at = @At("RETURN"))
    private void ssc$undoVanillaScale(AbstractClientPlayer player, PoseStack poseStack, float partialTick,
                                      CallbackInfo ci) {
        if (FormManager.current(player).hasFlag("no_vanilla_scale_modify")) {
            float scale = 1.0F / 0.9375F;
            poseStack.scale(scale, scale, scale);
        }
    }

    @Redirect(method = "setupRotations(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;FFF)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/player/AbstractClientPlayer;getSwimAmount(F)F"))
    private float ssc$matchFormSwimRotation(AbstractClientPlayer player, float partialTick) {
        FormDefinition form = FormManager.current(player);
        if (form.hasFlag("special_form") || form.stage() > 0) {
            FormGeoRenderer renderer = FormClientRenderEvents.rendererFor(form);
            if (renderer != null) {
                FormGeoAnimatable animation = renderer.getAnimatable();
                if (animation.hasPreparedPose(player) && !animation.hasSafeRenderState()
                        && animation.suppressesVanillaSwimRotation()) {
                    return 0.0F;
                }
            }
        }
        return player.getSwimAmount(partialTick);
    }

    @Inject(method = "setupRotations(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;FFF)V",
            at = @At("RETURN"))
    private void ssc$applyBodyTransform(AbstractClientPlayer entity, PoseStack poseStack,
                                        float animationProgress, float bodyYaw, float partialTick,
                                        CallbackInfo ci) {
        FormDefinition form = FormManager.current(entity);
        if (!form.hasFlag("special_form") && form.stage() <= 0) {
            return;
        }
        FormGeoRenderer renderer = FormClientRenderEvents.rendererFor(form);
        if (renderer == null) {
            return;
        }
        FormGeoAnimatable animatable = renderer.getAnimatable();
        if (animatable == null || !animatable.hasPreparedPose(entity) || animatable.hasSafeRenderState()) {
            return;
        }
        BedrockAnimationPlayer.BodyTransform transform = animatable.getBodyTransform();
        if (transform == null || transform.isIdentity()) {
            return;
        }
        poseStack.translate(transform.x(), transform.y() + 0.7F, transform.z());
        poseStack.mulPose(Axis.ZP.rotation(transform.roll()));
        poseStack.mulPose(Axis.YP.rotation(transform.yaw()));
        poseStack.mulPose(Axis.XP.rotation(transform.pitch()));
        poseStack.translate(0.0D, -0.7D, 0.0D);
    }
}
