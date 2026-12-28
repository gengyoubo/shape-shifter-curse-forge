package net.onixary.shapeShifterCurseForge.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.ParrotModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ParrotRenderer;
import net.minecraft.client.renderer.entity.layers.ParrotOnShoulderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Parrot;
import net.minecraft.world.entity.player.Player;
import net.onixary.shapeShifterCurseForge.client.render.FormClientRenderEvents;
import net.onixary.shapeShifterCurseForge.client.render.FormGeoModel;
import net.onixary.shapeShifterCurseForge.client.render.FormGeoRenderer;
import net.onixary.shapeShifterCurseForge.client.render.GeoBonePose;
import net.onixary.shapeShifterCurseForge.form.FormManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Seats shoulder parrots where a form's {@code parrot_pos} puts them. */
@Mixin(ParrotOnShoulderLayer.class)
public abstract class ShoulderParrotMixin {
    @Shadow @Final private ParrotModel model;

    @Inject(method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;ILnet/minecraft/world/entity/player/Player;FFFFZ)V",
            at = @At("HEAD"), cancellable = true)
    private void ssc$seatOnForm(PoseStack poseStack, MultiBufferSource buffers, int light, Player player,
                                float limbSwing, float limbSwingAmount, float headYaw, float headPitch,
                                boolean left, CallbackInfo ci) {
        CompoundTag parrot = left ? player.getShoulderEntityLeft() : player.getShoulderEntityRight();
        if (EntityType.byString(parrot.getString("id")).orElse(null) != EntityType.PARROT) return;
        FormGeoRenderer renderer = FormClientRenderEvents.rendererFor(FormManager.current(player));
        if (renderer == null) return;
        FormGeoModel form = (FormGeoModel) renderer.getGeoModel();
        FormGeoModel.ShoulderBind bind = form.shoulderBind(left);
        if (bind == null) return;
        poseStack.pushPose();
        if (GeoBonePose.applyShoulder(form, bind, poseStack)) {
            Parrot.Variant variant = Parrot.Variant.byId(parrot.getInt("Variant"));
            model.renderOnShoulder(poseStack, buffers.getBuffer(model.renderType(ParrotRenderer.getVariantTexture(variant))),
                    light, OverlayTexture.NO_OVERLAY, limbSwing, limbSwingAmount,
                    bind.followHead() ? headYaw : 0.0F, bind.followHead() ? headPitch : 0.0F, player.tickCount);
            ci.cancel();
        }
        poseStack.popPose();
    }
}
