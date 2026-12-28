package net.onixary.shapeShifterCurseForge.client.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.onixary.shapeShifterCurseForge.other.config.SscClientConfig;
import net.onixary.shapeShifterCurseForge.form.FormBodyType;
import net.onixary.shapeShifterCurseForge.form.FormManager;
import net.onixary.shapeShifterCurseForge.ShapeShifterCurseForge;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.core.state.BoneSnapshot;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoRenderer;
import software.bernie.geckolib.core.animation.AnimationState;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

@SuppressWarnings("StatementWithEmptyBody")
public final class FormGeoModel extends GeoModel<FormGeoAnimatable> {
    private static final ResourceLocation EMPTY_ANIMATION = ResourceLocation.fromNamespaceAndPath(
            ShapeShifterCurseForge.RESOURCE_NAMESPACE, "animations/empty.animation.json");
    private static final float DEG_TO_RAD = (float) Math.PI / 180.0F;
    private final ResourceLocation model;
    private final ResourceLocation texture;
    private final ResourceLocation animation;
    private final ResourceLocation animationConfigResource;
    private ModelAnimationConfig animationConfig;
    private boolean animationConfigLoaded;
    private final Map<UUID, TailState> tailStates = new HashMap<>();
    private final Map<UUID, BlinkState> blinkStates = new HashMap<>();
    private final Map<UUID, NeckState> neckStates = new HashMap<>();
    private final Map<UUID, NeckState> inventoryNeckStates = new HashMap<>();
    private static final String[] AXOLOTL_TAIL_BONES = {"tail_0", "tail_1", "tail_2", "tail_3"};
    private float axolotlTailFlightPitch = 0.0F;
    private float axolotlTailFlightPitchVelocity = 0.0F;
    private float axolotlPreviousFlightTrajectory = 0.0F;
    private final Map<FormTextureUtils.ColorSetting, ResourceLocation> bakedSkins = new HashMap<>();

    public FormGeoModel(ResourceLocation model, ResourceLocation texture, ResourceLocation animationConfigResource) {
        this(model, texture, animationConfigResource, EMPTY_ANIMATION);
    }

    public FormGeoModel(ResourceLocation model, ResourceLocation texture, ResourceLocation animationConfigResource,
                        ResourceLocation animation) {
        this.model = model;
        this.texture = texture;
        this.animation = animation == null ? EMPTY_ANIMATION : animation;
        this.animationConfigResource = animationConfigResource;
    }

    public static ResourceLocation emptyAnimationResource() {
        return EMPTY_ANIMATION;
    }

    @Override
    public ResourceLocation getModelResource(FormGeoAnimatable animatable) {
        return model;
    }

    @Override
    public ResourceLocation getModelResource(FormGeoAnimatable animatable, GeoRenderer<FormGeoAnimatable> renderer) {
        return model;
    }

    @Override
    public ResourceLocation getTextureResource(FormGeoAnimatable animatable) {
        Player player = animatable.getPlayer();
        ModelAnimationConfig config = animationConfig();
        ResourceLocation mask = config.textureMask();
        if (player != null && mask != null) {
            if (FormTextureUtils.useTempFormTexture
                    && FormTextureUtils.tempFormTextureProcessor != null
                    && player == Minecraft.getInstance().player) {
                ResourceLocation temp = FormTextureUtils.tempFormTextureProcessor.getTexture(
                        model.getPath(), texture, mask, config.useMultiplyMask());
                if (temp != null) {
                    return temp;
                }
            }
            FormTextureUtils.ColorSetting setting = FormTextureUtils.getPlayerColorSetting(player);
            if (setting != null) {
                ResourceLocation baked = bakedSkins.get(setting);
                if (baked == null) {
                    com.mojang.blaze3d.platform.NativeImage image = FormTextureUtils.bakeTextureImage(
                            texture, mask, setting, config.useMultiplyMask());
                    if (image != null) {
                        baked = FormTextureUtils.registerBakedTexture(image, "ssc_skin_");
                        bakedSkins.put(setting, baked);
                    }
                }
                if (baked != null) {
                    return baked;
                }
            }
        }
        return texture;
    }

    @Override
    public ResourceLocation getTextureResource(FormGeoAnimatable animatable, GeoRenderer<FormGeoAnimatable> renderer) {
        return getTextureResource(animatable);
    }

    @Override
    public ResourceLocation getAnimationResource(FormGeoAnimatable animatable) {
        return animation;
    }

    /**
     * The Fabric implementation copies the current PlayerModel pose to the form bones every frame.
     * GeckoLib provides the model renderer; the original Bedrock/Azure animation files are applied
     * by the Forge-side animation state machine after the vanilla player pose is copied.
     */
    @Override
    public void setCustomAnimations(FormGeoAnimatable animatable, long instanceId,
                                    AnimationState<FormGeoAnimatable> animationState) {
        Player player = animatable.getPlayer();
        if (player == null) {
            return;
        }

        resetToInitial("bipedHead");
        resetToInitial("bipedBody");
        resetToInitial("bipedLeftArm");
        resetToInitial("bipedRightArm");
        resetToInitial("bipedLeftLeg");
        resetToInitial("bipedRightLeg");
        ModelAnimationConfig config = animationConfig();
        // Surface-sprint is a form-only clip. Keep its target chain deterministic even when a
        // custom/old metadata file cannot be loaded; otherwise additive samples can leak from
        // the previous GeckoLib render pass and appear as tail twitching.
        for (String boneName : AXOLOTL_TAIL_BONES) {
            resetToInitial(boneName);
        }
        // Tail/head-tail/wing bones are form-only.  They must begin from their baked pose on
        // every render, otherwise GeckoLib's shared model cache makes their previous frame leak
        // into the next player or render pass.
        config.resetDynamicBones(this);

        float partialTick = animationState.getPartialTick();
        boolean inventoryPreview = animatable.isInventoryPreview();
        // InventoryScreen temporarily writes the current rotations only.  Its previous-frame
        // rotations still belong to the world player, so interpolation tears the head away from
        // the body.  The preview must use the values set for this render call verbatim.
        float bodyYaw = inventoryPreview ? player.yBodyRot : Mth.rotLerp(partialTick, player.yBodyRotO, player.yBodyRot);
        float headYaw = inventoryPreview ? player.yHeadRot : Mth.rotLerp(partialTick, player.yHeadRotO, player.yHeadRot);
        float headPitch = inventoryPreview ? player.getXRot() : player.getViewXRot(partialTick);
        float age = player.tickCount + partialTick;
        float movement = inventoryPreview ? 0.0F : (float) Math.min(1.0D,
                Math.sqrt(player.getDeltaMovement().horizontalDistanceSqr()) * 8.0D);
        if (!player.onGround() || player.isFallFlying() || player.isSwimming()
                || player.isVisuallyCrawling()) {
            movement = 0.0F;
        }

        PlayerModel<?> vanillaModel = animatable.getVanillaPlayerModel();
        if (vanillaModel != null) {
            // Fabric copies the prepared PlayerModel pose, then inverts its Y/Z axes for
            // GeoBone space. This preserves swimming, crouching, attack and item poses.
            copyVanillaRotation("bipedHead", vanillaModel.head, true);
            copyVanillaRotation("bipedBody", vanillaModel.body, false);
            copyVanillaRotation("bipedRightArm", vanillaModel.rightArm, true);
            copyVanillaRotation("bipedLeftArm", vanillaModel.leftArm, true);
            copyVanillaRotation("bipedRightLeg", vanillaModel.rightLeg, true);
            copyVanillaRotation("bipedLeftLeg", vanillaModel.leftLeg, true);

            // ModelPart#getTransform().pivot is copied as a negated translation by the
            // Fabric renderer.  Forge 1.20.1 exposes the same pivot as x/y/z.  Keep the
            // vanilla biped offsets for arms and legs so the GeoBone origin matches the
            // PlayerModel origin before form animations are applied.
            copyVanillaPosition("bipedHead", vanillaModel.head, 0.0F, 0.0F);
            copyVanillaPosition("bipedBody", vanillaModel.body, 0.0F, 0.0F);
            copyVanillaPosition("bipedRightArm", vanillaModel.rightArm, -5.0F, 2.0F);
            copyVanillaPosition("bipedLeftArm", vanillaModel.leftArm, 5.0F, 2.0F);
            copyVanillaPosition("bipedRightLeg", vanillaModel.rightLeg, -2.0F, 12.0F);
            copyVanillaPosition("bipedLeftLeg", vanillaModel.leftLeg, 2.0F, 12.0F);
            copyVanillaScale("bipedHead", vanillaModel.head);
            copyVanillaScale("bipedBody", vanillaModel.body);
            copyVanillaScale("bipedRightArm", vanillaModel.rightArm);
            copyVanillaScale("bipedLeftArm", vanillaModel.leftArm);
            copyVanillaScale("bipedRightLeg", vanillaModel.rightLeg);
            copyVanillaScale("bipedLeftLeg", vanillaModel.leftLeg);
        } else {
            // Safe fallback for non-player preview callers that do not provide a renderer model.
            setRotation("bipedHead", headPitch * DEG_TO_RAD,
                    Mth.wrapDegrees(headYaw - bodyYaw) * DEG_TO_RAD, 0.0F);
            setRotation("bipedBody", !inventoryPreview && player.isCrouching() ? 0.50F : 0.0F, 0.0F, 0.0F);
            setRotation("bipedRightArm", -movement * 0.95F, 0.0F, 0.0F);
            setRotation("bipedLeftArm", movement * 0.95F, 0.0F, 0.0F);
        }

        applyDefaultModelAnimationSystem(config, animatable, player, partialTick, age,
                inventoryPreview ? 0.0F : player.walkAnimation.position(partialTick),
                inventoryPreview ? 0.0F : Math.min(player.walkAnimation.speed(partialTick), 1.0F),
                inventoryPreview, headYaw, headPitch);

    }

    /**
     * Fabric-counterpart reset: bones are restored from their baked initial snapshot
     * before animation, exactly like Azurite's {@code resetBone} (pos/rot/scale, never
     * pivots). Unlike the old zeroing version this preserves a rest pose authored in
     * the Geo file, which matters for custom form packs. Hidden flags are left alone
     * like Fabric: nothing in the third-person pass hides bones.
     */
    void resetToInitial(String boneName) {
        getBone(boneName).ifPresent(FormGeoModel::resetToInitial);
    }

    static void resetToInitial(GeoBone bone) {
        var initial = bone.getInitialSnapshot();
        if (initial == null) {
            bone.setPosX(0.0F);
            bone.setPosY(0.0F);
            bone.setPosZ(0.0F);
            bone.setRotX(0.0F);
            bone.setRotY(0.0F);
            bone.setRotZ(0.0F);
            bone.setScaleX(1.0F);
            bone.setScaleY(1.0F);
            bone.setScaleZ(1.0F);
            return;
        }
        applySnapshot(bone, initial);
    }

    static void applySnapshot(GeoBone bone, BoneSnapshot pose) {
        bone.setPosX(pose.getOffsetX());
        bone.setPosY(pose.getOffsetY());
        bone.setPosZ(pose.getOffsetZ());
        bone.setRotX(pose.getRotX());
        bone.setRotY(pose.getRotY());
        bone.setRotZ(pose.getRotZ());
        bone.setScaleX(pose.getScaleX());
        bone.setScaleY(pose.getScaleY());
        bone.setScaleZ(pose.getScaleZ());
    }

    private void setRotation(String boneName, float x, float y, float z) {
        getBone(boneName).ifPresent(bone -> {
            bone.setRotX(x);
            bone.setRotY(y);
            bone.setRotZ(z);
        });
    }

    private void copyVanillaRotation(String boneName, ModelPart part, boolean invertGeoZ) {
        float y = true ? -part.yRot : part.yRot;
        float z = invertGeoZ ? -part.zRot : part.zRot;
        setRotation(boneName, part.xRot, y, z);
    }

    private void copyVanillaPosition(String boneName, ModelPart part, float offsetX, float offsetY) {
        setPosition(boneName, -part.x + offsetX, -part.y + offsetY, -part.z + (float) 0.0);
    }

    private void copyVanillaScale(String boneName, ModelPart part) {
        getBone(boneName).ifPresent(bone -> {
            bone.setScaleX(bone.getScaleX() * part.xScale);
            bone.setScaleY(bone.getScaleY() * part.yScale);
            bone.setScaleZ(bone.getScaleZ() * part.zScale);
        });
    }

    private void setPosition(String boneName, float x, float y, float z) {
        getBone(boneName).ifPresent(bone -> {
            bone.setPosX(x);
            bone.setPosY(y);
            bone.setPosZ(z);
        });
    }

    private void resetRotation(String boneName) {
        getBone(boneName).ifPresent(bone -> {
            var initial = bone.getInitialSnapshot();
            bone.setRotX(initial.getRotX());
            bone.setRotY(initial.getRotY());
            bone.setRotZ(initial.getRotZ());
        });
    }

    /**
     * The original form renderer has a second, model-driven animation system in addition to
     * Player Animation Lib.  The form metadata already ships in this Forge project under
     * {@code ssc_form_model}; load it lazily because model instances are created on the render
     * thread only after the resource manager is available.
     */
    private ModelAnimationConfig animationConfig() {
        if (animationConfigLoaded) {
            return animationConfig;
        }
        animationConfigLoaded = true;
        animationConfig = ModelAnimationConfig.EMPTY;
        Minecraft minecraft = Minecraft.getInstance();
        try {
            var resource = minecraft.getResourceManager().getResource(animationConfigResource);
            if (resource.isEmpty()) {
                return animationConfig;
            }
            try (var reader = new InputStreamReader(resource.get().open(), StandardCharsets.UTF_8)) {
                animationConfig = ModelAnimationConfig.parse(JsonParser.parseReader(reader).getAsJsonObject());
            }
        } catch (RuntimeException | java.io.IOException ignored) {
            // A malformed cosmetic model must never prevent the owning player from rendering.
            animationConfig = ModelAnimationConfig.EMPTY;
        }
        return animationConfig;
    }

    /** Direct Forge counterpart of Fabric DefaultModelAnimationSystem's tail/head-tail/wing pass. */
    private void applyDefaultModelAnimationSystem(ModelAnimationConfig config, FormGeoAnimatable animatable,
                                                   Player player, float partialTick, float age,
                                                   float limbAngle, float limbDistance,
                                                   boolean inventoryPreview, float headYawDeg, float headPitchDeg) {
        if (config.isEmpty()) {
            return;
        }
        applyExtraBones(config, animatable);
        TailState tail = tailStates.computeIfAbsent(player.getUUID(), ignored -> new TailState());
        tail.advance(player);
        float horizontalDrag = tail.currentHorizontal(partialTick);
        float verticalDrag = tail.currentVertical(partialTick);
        boolean feral = FormManager.current(player).bodyType() == FormBodyType.FERAL;

        // Axolotl elytra: flat tail base + trajectory-driven pitch (Forge-side extension).
        // Uses flight trajectory angle (atan2 vertical/horizontal) rather than raw world Y,
        // so fast forward vs slow forward with same vy don't look identical, and not just view pitch
        // (head may look elsewhere while body follows velocity).
        boolean isAxolotl = "axolotl_3".equals(FormManager.current(player).id().getPath());
        boolean isWaterFallFlying = player.isFallFlying() && player.isInWater();
        if (isAxolotl && player.isFallFlying()) {
            // Water-fall-flying is a feature: elytra is main, swim tail is suppressed
            // to avoid two full animations fighting (elytra base + swim procedural)
            applyAxolotlElytraTail(player, partialTick, inventoryPreview);
            if (isWaterFallFlying) {
                // Keep elytra as main; optionally add small water sway overlay here
                // applySmallWaterTailOverlay(...); // reserved for future
            }
        } else if (isWaterFallFlying) {
            // Generic forms: also suppress normal swim tail when elytra in water
            // to prevent乱跳/翻转, keep flat base
            // No tailChains applied, leave at initial (flat) pose
        } else {
            if (isAxolotl) {
                // Axolotl has no configured tail chain; ensure elytra offsets don't leak when landing
                for (String boneName : new String[]{"tail_0", "tail_1", "tail_2", "tail_3"}) {
                    resetToInitial(boneName);
                }
            }
            for (List<String> chain : config.tailChains) {
                applyTailChain(chain, feral, age, limbAngle, limbDistance, horizontalDrag, verticalDrag);
            }
        }
        // Fabric's head-tail controller uses the smoothed neck yaw when a neck exists.
        // Axolotl does not have a long-neck configuration, so the prepared head yaw is its exact input.
        float headAngle = Mth.wrapDegrees(player.getYHeadRot() - player.yBodyRot) * DEG_TO_RAD;
        float[] neckAngles;
        if (config.neck != null) {
            neckAngles = smoothedNeckAngles(config.neck, player, partialTick, inventoryPreview,
                    headYawDeg, headPitchDeg);
            applyNeckBones(config.neck, neckAngles[0], neckAngles[1]);
            headAngle = neckAngles[0] * DEG_TO_RAD;
        }
        for (List<String> chain : config.headTailChains) {
            applyHeadTailChain(chain, headAngle, age, horizontalDrag, verticalDrag);
        }
        for (List<String> chain : config.leftWingChains) {
            applyWingChain(chain, true, age, limbAngle, limbDistance, verticalDrag);
        }
        for (List<String> chain : config.rightWingChains) {
            applyWingChain(chain, false, age, limbAngle, limbDistance, verticalDrag);
        }
        applyBlink(config, player, partialTick);
    }

    /**
     * Forge counterpart of Fabric's {@code ProcessExtraBone}. The selected clip can animate
     * form-only bones (calves, tail/neck mounts, hind legs, ...); PAL exposes them through
     * {@code get3DTransform} and the config maps each animated bone onto a GeoBone.
     * Rotation arrives in degrees and is converted with the same Y/Z inversion used for
     * the vanilla copy. PAL first inverts the JSON position Y axis, then Fabric
     * negates all three sampled axes in {@code ProcessExtraBone}.
     */
    private void applyExtraBones(ModelAnimationConfig config, FormGeoAnimatable animatable) {
        for (ExtraBoneMapping mapping : config.extraBones) {
            resetToInitial(mapping.geoBone());
            BedrockAnimationPlayer.BoneSample fallback = null;
            if (mapping.fallbackDriver() != null) {
                var driver = getBone(mapping.fallbackDriver());
                var target = getBone(mapping.geoBone());
                if (driver.isPresent() && target.isPresent()
                        && driver.get().getParent() == target.get().getParent()) {
                    fallback = GeoBoneAttachment.follow(driver.get(), target.get());
                }
            }
            BedrockAnimationPlayer.BoneSample sample = animatable.sampleExtraBone(mapping.animBone(), fallback);
            if (sample == null) {
                continue;
            }
            getBone(mapping.geoBone()).ifPresent(bone -> {
                bone.setPosX(-sample.posX());
                bone.setPosY(sample.posY());
                bone.setPosZ(-sample.posZ());
                bone.setRotX(sample.rotX() * DEG_TO_RAD);
                bone.setRotY(-sample.rotY() * DEG_TO_RAD);
                bone.setRotZ(-sample.rotZ() * DEG_TO_RAD);
            });
        }
    }

    /**
     * Smoothed long-neck look angles in degrees, mirroring Fabric's
     * {@code getLongNeckAngles}. The smoothing state is per player so neck motion lags
     * the head naturally; inventory previews use an isolated state like Fabric's
     * virtual-data map.
     */
    private float[] smoothedNeckAngles(NeckConfig neck, Player player, float partialTick,
                                       boolean inventoryPreview, float fallbackYawDeg, float fallbackPitchDeg) {
        // Faithful port of Fabric's getLongNeckAngles: the target is the interpolated
        // view yaw minus the interpolated body yaw (never headYaw taken directly), and
        // yaw keeps Fabric's lerpAngleAwayFrom(..., 180) semantics verbatim.
        float viewYaw = Mth.lerp(partialTick, player.yHeadRotO, player.yHeadRot);
        float targetPitch = inventoryPreview ? player.getXRot() : player.getViewXRot(partialTick);
        float bodyYaw = lerpAngle(partialTick, player.yBodyRotO, player.yBodyRot);
        float targetYaw = Mth.wrapDegrees(viewYaw - bodyYaw);
        Map<UUID, NeckState> states = inventoryPreview ? inventoryNeckStates : neckStates;
        NeckState state = states.computeIfAbsent(player.getUUID(),
                ignored -> new NeckState(targetYaw, targetPitch));
        double renderTick = player.tickCount + partialTick;
        float deltaTicks = Mth.clamp((float) (renderTick - state.lastRenderTick), 0.0F, 1.0F);
        state.lastRenderTick = renderTick;
        if (deltaTicks > 0.0F) {
            float yawLerp = Mth.clamp(deltaTicks * 0.45F, 0.0F, 1.0F);
            float pitchLerp = Mth.clamp(deltaTicks * 0.35F, 0.0F, 1.0F);
            state.headYaw = lerpAngleAwayFrom(yawLerp, state.headYaw, targetYaw);
            state.headPitch = Mth.lerp(pitchLerp, state.headPitch, targetPitch);
            if (!Float.isFinite(state.headYaw)) {
                state.headYaw = fallbackYawDeg;
            }
            if (!Float.isFinite(state.headPitch)) {
                state.headPitch = fallbackPitchDeg;
            }
        }
        return new float[]{state.headYaw, state.headPitch};
    }

    /** Distributes clamped yaw/pitch across the neck chain and head, mirroring Fabric. */
    private void applyNeckBones(NeckConfig neck, float headYawDeg, float headPitchDeg) {
        float yawDeg = Mth.clamp(headYawDeg, -neck.maxYawDeg, neck.maxYawDeg);
        float pitchDeg = Mth.clamp(headPitchDeg, -neck.maxPitchDegU, neck.maxPitchDegD);
        float yawRad = yawDeg * DEG_TO_RAD;
        float pitchRad = pitchDeg * DEG_TO_RAD;
        for (int index = 0; index <= neck.chain.size(); index++) {
            String boneName = index < neck.chain.size() ? neck.chain.get(index) : neck.headBone;
            float yaw = index < neck.yawWeights.length ? yawRad * neck.yawWeights[index] : 0.0F;
            float pitch = index < neck.pitchWeights.length ? pitchRad * neck.pitchWeights[index] : 0.0F;
            resetToInitial(boneName);
            getBone(boneName).ifPresent(bone -> {
                setAxisRotation(bone, neck.yawAxis, yaw);
                setAxisRotation(bone, neck.pitchAxis, pitch);
            });
        }
    }

    private static void setAxisRotation(software.bernie.geckolib.cache.object.GeoBone bone, int axis, float value) {
        switch (axis) {
            case 0 -> bone.setRotX(value);
            case 1 -> bone.setRotX(-value);
            case 2 -> bone.setRotY(value);
            case 3 -> bone.setRotY(-value);
            case 4 -> bone.setRotZ(value);
            case 5 -> bone.setRotZ(-value);
            default -> { }
        }
    }

    private static float lerpAngle(float delta, float start, float end) {
        return start + Mth.wrapDegrees(end - start) * delta;
    }

    /** Verbatim port of Fabric LongNeckRenderUtils#lerpAngleAwayFrom. */
    private static float lerpAngleAwayFrom(float delta, float start, float end) {
        if (Math.abs(Mth.wrapDegrees((float) 180.0 - end)) < 0.0001F) {
            return lerpAngle(delta, start, end);
        }
        start = Mth.wrapDegrees(start);
        end = Mth.wrapDegrees(end);
        float diff = Mth.wrapDegrees(end - start);
        float avoidDiff = Mth.wrapDegrees((float) 180.0 - start);
        boolean flipDir = Math.signum(diff) == Math.signum(avoidDiff)
                && Math.abs(diff) > Math.abs(avoidDiff);
        if (flipDir) {
            diff = Math.copySign(360.0F - Math.abs(diff), -diff);
        }
        return Mth.wrapDegrees(start + diff * delta);
    }

    private static final class NeckState {
        private float headYaw;
        private float headPitch;
        private double lastRenderTick = -1.0D;

        private NeckState(float headYaw, float headPitch) {
            this.headYaw = headYaw;
            this.headPitch = headPitch;
        }
    }

    private void applyAxolotlElytraTail(Player player, float partialTick, boolean inventoryPreview) {
        for (String boneName : AXOLOTL_TAIL_BONES) {
            resetToInitial(boneName);
        }

        // Velocity vector base: tail aligns with flight trajectory, then layered variations
        var velocity = player.getDeltaMovement();
        float worldTrajectory = (float) Math.toDegrees(Math.atan2(
                velocity.y,
                Math.sqrt(velocity.x * velocity.x + velocity.z * velocity.z)
        ));
        if (!Float.isFinite(worldTrajectory)) {
            worldTrajectory = 0.0F;
        }
        float trajectory = worldTrajectory;

        if (!Float.isFinite(axolotlTailFlightPitch)
                || !Float.isFinite(axolotlTailFlightPitchVelocity)
                || !Float.isFinite(axolotlPreviousFlightTrajectory)) {
            axolotlTailFlightPitch = 0.0F;
            axolotlTailFlightPitchVelocity = 0.0F;
            axolotlPreviousFlightTrajectory = trajectory;
        }

        float deltaTrajectory = Mth.wrapDegrees(trajectory - axolotlPreviousFlightTrajectory);
        axolotlPreviousFlightTrajectory = trajectory;

        axolotlTailFlightPitchVelocity += -deltaTrajectory * 0.18F;
        axolotlTailFlightPitchVelocity *= 0.82F;
        axolotlTailFlightPitch += axolotlTailFlightPitchVelocity;
        axolotlTailFlightPitch *= 0.90F;
        axolotlTailFlightPitch = Mth.clamp(axolotlTailFlightPitch, -25.0F, 25.0F);

        // Only control tail_0; children follow via parent transform. Prevents cumulative bend.
        float sway = Mth.cos((player.tickCount + partialTick) * 0.20F) * 1.5F;
        float segmentPitch = axolotlTailFlightPitch + sway;

        getBone("tail_0").ifPresent(bone -> bone.setRotX(
                bone.getRotX()
                        + segmentPitch * DEG_TO_RAD
        ));
    }

    private void applyTailChain(List<String> chain, boolean feral, float age, float limbAngle, float limbDistance,
                                 float horizontalDrag, float verticalDrag) {
        if (chain.isEmpty()) {
            return;
        }
        float swayRate = 0.33333334F * 0.5F;
        float swayScale = 0.05F;
        float sway = swayScale * Mth.cos(age * swayRate + ((float) Math.PI / 3.0F * 0.75F));
        float balance = Mth.cos(limbAngle * 0.6662F) * 0.325F * limbDistance;
        setChainRotation(chain.get(0), feral, Mth.lerp(limbDistance, sway, balance), horizontalDrag,
                -verticalDrag * 0.75F);
        float offset = 0.0F;
        for (int index = 1; index < chain.size(); index++) {
            float childSway = swayScale * Mth.cos(age * swayRate - ((float) Math.PI / 3.0F * offset));
            setChainRotation(chain.get(index), feral, Mth.lerp(limbDistance, childSway, 0.0F), horizontalDrag,
                    -verticalDrag * 0.75F * (offset + 0.75F));
            offset += 0.75F;
        }
    }

    private void applyHeadTailChain(List<String> chain, float headAngle, float age,
                                    float horizontalDrag, float verticalDrag) {
        if (chain.isEmpty()) {
            return;
        }
        float swayRate = 0.33333334F * 0.5F;
        float swayScale = 0.05F;
        float sway = swayScale * Mth.cos(age * swayRate + ((float) Math.PI / 3.0F * 0.75F));
        float balance = Mth.cos(headAngle * 0.6662F) * 0.325F * 0.1F;
        setChainRotation(chain.get(0), false, Mth.lerp(0.1F, sway, balance), horizontalDrag,
                -verticalDrag * 0.75F);
        float offset = 0.0F;
        for (int index = 1; index < chain.size(); index++) {
            float childSway = swayScale * Mth.cos(age * swayRate - ((float) Math.PI / 3.0F * offset));
            setChainRotation(chain.get(index), false, Mth.lerp(0.1F, childSway, 0.0F), horizontalDrag,
                    -verticalDrag * 0.75F * (offset + 0.75F));
            offset += 0.75F;
        }
    }

    private void setChainRotation(String boneName, boolean feral, float sway, float horizontalDrag, float pitch) {
        getBone(boneName).ifPresent(bone -> {
            if (feral) {
                bone.setRotZ(sway + horizontalDrag * 0.75F);
            } else {
                bone.setRotY(-sway - horizontalDrag * 0.75F);
            }
            bone.setRotX(pitch);
        });
    }

    private void applyWingChain(List<String> chain, boolean left, float age, float limbAngle,
                                float limbDistance, float verticalDrag) {
        if (chain.isEmpty()) {
            return;
        }
        float swayBase = Mth.cos(age * 20.0F * DEG_TO_RAD + limbAngle) * (float) Math.PI * 0.15F + limbDistance;
        getBone(chain.get(0)).ifPresent(bone -> {
            bone.setRotY((left ? -(float) Math.PI / 4.0F : (float) Math.PI / 4.0F)
                    + (left ? swayBase : -swayBase));
            bone.setRotX(-verticalDrag * 0.35F);
        });
        float offset = 0.0F;
        for (int index = 1; index < chain.size(); index++) {
            float childOffset = offset;
            getBone(chain.get(index)).ifPresent(bone -> bone.setRotX(-verticalDrag * 0.75F * childOffset));
            offset += 0.75F;
        }
    }

    private void applyBlink(ModelAnimationConfig config, Player player, float partialTick) {
        if (config.eyeBones.isEmpty()) {
            return;
        }
        BlinkState blink = blinkStates.computeIfAbsent(player.getUUID(), ignored -> new BlinkState());
        float scale = blink.scale(player, partialTick, config.openEyeScale, config.closedEyeScale);
        for (String eyeBone : config.eyeBones) {
            getBone(eyeBone).ifPresent(bone -> bone.setScaleY(scale));
        }
    }

    private static final class TailState {
        private int lastTick = Integer.MIN_VALUE;
        private float horizontal;
        private float horizontalOld;
        private float vertical;
        private float verticalOld;
        private float smoothHorizontal;
        private float smoothVertical;

        private void advance(Player player) {
            if (lastTick == player.tickCount) {
                return;
            }
            horizontalOld = horizontal;
            horizontal *= 0.75F;
            horizontal -= Mth.wrapDegrees(player.yBodyRot - player.yBodyRotO) * DEG_TO_RAD * 0.55F;
            horizontal = Mth.clamp(horizontal, -1.6F, 1.6F);
            verticalOld = vertical;
            float targetVerticalDrag = Mth.clamp((float) player.getDeltaMovement().y * 1.5F, -1.6F, 1.6F);
            vertical = Mth.clamp(vertical * 0.8F + targetVerticalDrag * 0.15F, -1.6F, 1.6F);
            lastTick = player.tickCount;
        }

        private float currentHorizontal(float partialTick) {
            smoothHorizontal = Mth.lerp(0.04F, smoothHorizontal, Mth.lerp(partialTick, horizontalOld, horizontal));
            return smoothHorizontal;
        }

        private float currentVertical(float partialTick) {
            smoothVertical = Mth.lerp(0.04F, smoothVertical, Mth.lerp(partialTick, verticalOld, vertical));
            return smoothVertical;
        }
    }

    private static final class BlinkState {
        private final Random random = new Random();
        private int lastTick = Integer.MIN_VALUE;
        private int waitTicks = -1;
        private int blinkTicks;
        private boolean blinking;
        private boolean wasSleeping;

        private float scale(Player player, float partialTick, float openScale, float closedScale) {
            if (player.isSleeping()) {
                lastTick = player.tickCount;
                wasSleeping = true;
                blinking = false;
                waitTicks = -1;
                blinkTicks = 0;
                return closedScale;
            }
            if (lastTick == Integer.MIN_VALUE || wasSleeping) {
                schedule();
                lastTick = player.tickCount;
                wasSleeping = false;
            }
            int elapsed = Mth.clamp(player.tickCount - lastTick, 0, 100);
            for (int i = 0; i < elapsed; i++) {
                advance();
            }
            lastTick = player.tickCount;
            if (!blinking) {
                return openScale;
            }
            float progress = Mth.clamp((blinkTicks + partialTick) / SscClientConfig.BLINK_DURATION.get().floatValue(), 0.0F, 1.0F);
            float closeAmount = progress <= 0.5F ? progress * 2.0F : (1.0F - progress) * 2.0F;
            return Mth.lerp(closeAmount, openScale, closedScale);
        }

        private void advance() {
            if (blinking) {
                if (++blinkTicks >= SscClientConfig.BLINK_DURATION.get()) {
                    schedule();
                }
                return;
            }
            if (--waitTicks <= 0) {
                blinking = true;
                blinkTicks = 0;
            }
        }

        private void schedule() {
            int minimum = SscClientConfig.BLINK_MIN_INTERVAL.get();
            int maximum = Math.max(minimum, SscClientConfig.BLINK_MAX_INTERVAL.get());
            waitTicks = minimum + random.nextInt(maximum - minimum + 1);
            blinking = false;
            blinkTicks = 0;
        }
    }

    /** Exposes the parsed form config to the first-person arm renderer. */
    private ModelAnimationConfig renderConfig() {
        return animationConfig();
    }

    /** Geo resource id, used to bake/resolve bones for the first-person arm pass. */
    public ResourceLocation modelResource() {
        return model;
    }

    /** Whether the form hides a vanilla player part (hat/head/body/jacket/arms/...). */
    public boolean isVanillaPartHidden(String partName) {
        return renderConfig().hiddenParts.contains(partName);
    }

    /**
     * GeoBone rendered as the first-person arm. Fabric defaults to the biped arm bones
     * and only overrides them through {@code first_person_render}.
     */
    public String firstPersonArmBone(boolean right) {
        ModelAnimationConfig config = renderConfig();
        String override = right ? config.firstPersonRightArm : config.firstPersonLeftArm;
        if (override != null) {
            return override;
        }
        return right ? "bipedRightArm" : "bipedLeftArm";
    }

    /** The first-person arm keeps its modelled pose; the hand matrix alone moves it. */
    public boolean firstPersonBindPose() {
        return renderConfig().firstPersonBindPose;
    }

    /** Custom shoulder parrot position, or null for vanilla's. */
    public ShoulderBind shoulderBind(boolean left) {
        return left ? renderConfig().leftShoulder : renderConfig().rightShoulder;
    }

    /** Copies a bone subtree in its modelled pose, sharing the cubes, so third-person poses stay untouched. */
    public static GeoBone copyBindPose(GeoBone source, GeoBone parent) {
        GeoBone bone = new GeoBone(parent, source.getName(), source.getMirror(), source.getInflate(),
                source.shouldNeverRender(), source.getReset());
        var pose = source.getInitialSnapshot();
        bone.updatePivot(source.getPivotX(), source.getPivotY(), source.getPivotZ());
        bone.updatePosition(pose.getOffsetX(), pose.getOffsetY(), pose.getOffsetZ());
        bone.updateRotation(pose.getRotX(), pose.getRotY(), pose.getRotZ());
        bone.updateScale(pose.getScaleX(), pose.getScaleY(), pose.getScaleZ());
        bone.getCubes().addAll(source.getCubes());
        for (GeoBone child : source.getChildBones()) bone.getChildBones().add(copyBindPose(child, bone));
        return bone;
    }

    /** Root of the long-neck chain, hidden under First-person Model so it clears the camera. */
    public java.util.Optional<software.bernie.geckolib.cache.object.GeoBone> neckRootBone() {
        NeckConfig neck = renderConfig().neck;
        if (neck == null) {
            return java.util.Optional.empty();
        }
        return getBone(neck.chain.isEmpty() ? neck.headBone : neck.chain.get(0));
    }

    /** Head at the end of the long-neck chain; helmets and head items follow it. */
    public java.util.Optional<software.bernie.geckolib.cache.object.GeoBone> neckHeadBone() {
        NeckConfig neck = renderConfig().neck;
        return neck == null ? java.util.Optional.empty() : getBone(neck.headBone);
    }

    private record ExtraBoneMapping(String animBone, String geoBone, String fallbackDriver) { }

    /**
     * Long-neck look distribution, mirroring Fabric's {@code NeckConfig}.
     * Axis ids: -1 none, 0 +x, 1 -x, 2 +y, 3 -y, 4 +z, 5 -z.
     */
    private record NeckConfig(List<String> chain, String headBone, int yawAxis, int pitchAxis,
                              float[] yawWeights, float[] pitchWeights,
                              float maxYawDeg, float maxPitchDegU, float maxPitchDegD) {
        private static NeckConfig of(JsonObject json) {
            List<String> chain = parseChain(json);
            String head = parseHead(json);
            int size = chain.size() + 1;
            return new NeckConfig(chain, head, parseAxis(json, "yaw_axis"), parseAxis(json, "pitch_axis"),
                    parseWeights(json, "yaw_weights", "yaw_total", size),
                    parseWeights(json, "pitch_weights", "pitch_total", size),
                    ModelAnimationConfig.number(json, "max_yaw_deg", 180.0F),
                    ModelAnimationConfig.number(json, "max_pitch_up_deg", 180.0F),
                    ModelAnimationConfig.number(json, "max_pitch_down_deg", 180.0F));
        }

        private static List<String> parseChain(JsonObject json) {
            if (json == null || !json.has("chain") || !json.get("chain").isJsonObject()) {
                throw new IllegalStateException("neck_config chain is missing");
            }
            List<String> chain = new ArrayList<>();
            for (Map.Entry<String, JsonElement> entry : json.getAsJsonObject("chain").entrySet()) {
                if (!entry.getValue().isJsonArray()) {
                    continue;
                }
                for (JsonElement index : entry.getValue().getAsJsonArray()) {
                    chain.add(entry.getKey() + "_" + index.getAsString());
                }
            }
            if (chain.isEmpty()) {
                throw new IllegalStateException("neck_config chain is empty");
            }
            return List.copyOf(chain);
        }

        private static String parseHead(JsonObject json) {
            if (json == null || !json.has("head")) {
                throw new IllegalStateException("neck_config head is missing");
            }
            return json.get("head").getAsString();
        }

        private static int parseAxis(JsonObject json, String key) {
            if (json == null || !json.has(key)) {
                return -1;
            }
            return switch (json.get(key).getAsString()) {
                case "x" -> 0;
                case "-x" -> 1;
                case "y" -> 2;
                case "-y" -> 3;
                case "z" -> 4;
                case "-z" -> 5;
                default -> -1;
            };
        }

        private static float[] parseWeights(JsonObject json, String key, String totalKey, int size) {
            Float total = json != null && json.has(totalKey) ? json.get(totalKey).getAsFloat() : null;
            float[] weights = new float[size];
            JsonArray array = json != null && json.has(key) && json.get(key).isJsonArray()
                    ? json.getAsJsonArray(key) : null;
            if (array == null) {
                Arrays.fill(weights, (total == null ? 1.0F : total) / size);
                return weights;
            }
            float realTotal = 0.0F;
            for (int index = 0; index < size; index++) {
                float weight = index < array.size() ? array.get(index).getAsFloat() : 0.0F;
                weights[index] = weight;
                realTotal += weight;
            }
            if (total != null && realTotal > 0.0001F) {
                float scale = total / realTotal;
                for (int index = 0; index < size; index++) {
                    weights[index] *= scale;
                }
            }
            return weights;
        }
    }

    /** Where a shoulder parrot sits: offsets in Geo pixels and radians, relative to a bone. */
    public record ShoulderBind(String bone, org.joml.Vector3f position, org.joml.Vector3f rotation, boolean followHead) {
        private static ShoulderBind of(JsonObject json) {
            if (json == null || !json.has("bind")) return null;
            JsonObject offset = ModelAnimationConfig.object(json, "offset");
            return new ShoulderBind(json.get("bind").getAsString(), vector(offset, "pos"), vector(offset, "rot"),
                    json.has("should_follow_head_rot") && json.get("should_follow_head_rot").getAsBoolean());
        }

        private static org.joml.Vector3f vector(JsonObject offset, String prefix) {
            return new org.joml.Vector3f(ModelAnimationConfig.number(offset, prefix + "_x", 0.0F),
                    ModelAnimationConfig.number(offset, prefix + "_y", 0.0F),
                    ModelAnimationConfig.number(offset, prefix + "_z", 0.0F));
        }
    }

    private record ModelAnimationConfig(List<List<String>> tailChains, List<List<String>> headTailChains,
                                        List<List<String>> leftWingChains, List<List<String>> rightWingChains,
                                        List<String> eyeBones, float openEyeScale, float closedEyeScale,
                                        Set<String> hiddenParts, List<ExtraBoneMapping> extraBones,
                                        String firstPersonLeftArm, String firstPersonRightArm,
                                        boolean firstPersonBindPose, ShoulderBind leftShoulder, ShoulderBind rightShoulder,
                                        NeckConfig neck, ResourceLocation textureMask, boolean useMultiplyMask) {
        private static final ModelAnimationConfig EMPTY = new ModelAnimationConfig(List.of(), List.of(), List.of(),
                List.of(), List.of(), 1.0F, 0.01F, Set.of(), List.of(), null, null,
                false, null, null, null, null, false);

        /** Fabric accepts {@code "eye"} as one bone name or an array (Spider 3 has two eye groups). */
        private static List<String> eyeBones(JsonObject blink) {
            if (blink == null || !blink.has("eye")) return List.of();
            JsonElement eye = blink.get("eye");
            if (eye.isJsonPrimitive()) return List.of(eye.getAsString());
            List<String> bones = new ArrayList<>();
            if (eye.isJsonArray()) {
                for (JsonElement entry : eye.getAsJsonArray()) {
                    if (entry.isJsonPrimitive()) bones.add(entry.getAsString());
                }
            }
            return List.copyOf(bones);
        }

        private static ModelAnimationConfig parse(JsonObject root) {
            Set<String> hidden = new HashSet<>();
            if (root.has("hidden") && root.get("hidden").isJsonArray()) {
                for (JsonElement entry : root.getAsJsonArray("hidden")) {
                    if (entry.isJsonPrimitive()) {
                        hidden.add(entry.getAsString());
                    }
                }
            }
            ResourceLocation textureMask = root.has("texture_mask") && root.get("texture_mask").isJsonPrimitive()
                    ? ResourceLocation.tryParse(root.get("texture_mask").getAsString()) : null;
            boolean useMultiplyMask = root.has("use_multiply_mask") && root.get("use_multiply_mask").isJsonPrimitive()
                    && root.get("use_multiply_mask").getAsBoolean();
            if (!root.has("animation_system_config") || !root.get("animation_system_config").isJsonObject()) {
                return new ModelAnimationConfig(List.of(), List.of(), List.of(), List.of(), List.of(), 1.0F, 0.01F,
                        Set.copyOf(hidden), List.of(), null, null, false, null, null, null, textureMask, useMultiplyMask);
            }
            JsonObject config = root.getAsJsonObject("animation_system_config");
            JsonObject blink = object(config, "eye_blink");
            List<ExtraBoneMapping> extraBones = new ArrayList<>();
            JsonObject extraParts = object(config, "extra_parts_map");
            if (extraParts != null) {
                for (Map.Entry<String, JsonElement> entry : extraParts.entrySet()) {
                    if (entry.getValue().isJsonPrimitive()) {
                        extraBones.add(new ExtraBoneMapping(entry.getKey(), entry.getValue().getAsString(), null));
                    } else if (entry.getValue().isJsonObject()) {
                        JsonObject mapping = entry.getValue().getAsJsonObject();
                        extraBones.add(new ExtraBoneMapping(entry.getKey(), mapping.get("bone").getAsString(),
                                mapping.has("fallback_driver") ? mapping.get("fallback_driver").getAsString() : null));
                    }
                }
            }
            String firstPersonLeft = null;
            String firstPersonRight = null;
            boolean firstPersonBindPose = false;
            JsonObject firstPerson = object(config, "first_person_render");
            if (firstPerson != null) {
                firstPersonBindPose = firstPerson.has("use_bind_pose") && firstPerson.get("use_bind_pose").getAsBoolean();
                if (firstPerson.has("left_arm")) {
                    firstPersonLeft = firstPerson.get("left_arm").getAsString();
                }
                if (firstPerson.has("right_arm")) {
                    firstPersonRight = firstPerson.get("right_arm").getAsString();
                }
            }
            JsonObject shoulders = object(config, "parrot_pos");
            NeckConfig neck = null;
            if (config.has("neck_config") && config.get("neck_config").isJsonObject()) {
                try {
                    neck = NeckConfig.of(config.getAsJsonObject("neck_config"));
                } catch (RuntimeException ignored) {
                }
            }
            return new ModelAnimationConfig(chains(object(config, "tail")), chains(object(config, "head_tail")),
                    chains(object(config, "wing_l")), chains(object(config, "wing_r")),
                    eyeBones(blink),
                    number(blink, "open_scale", 1.0F), number(blink, "close_scale", 0.01F),
                    Set.copyOf(hidden), List.copyOf(extraBones), firstPersonLeft, firstPersonRight,
                    firstPersonBindPose, ShoulderBind.of(object(shoulders, "l")), ShoulderBind.of(object(shoulders, "r")), neck,
                    textureMask, useMultiplyMask);
        }

        private boolean isEmpty() {
            return tailChains.isEmpty() && headTailChains.isEmpty() && leftWingChains.isEmpty()
                    && rightWingChains.isEmpty() && eyeBones.isEmpty() && extraBones.isEmpty() && neck == null;
        }

        private void resetDynamicBones(FormGeoModel model) {
            for (List<String> chain : tailChains) resetChain(model, chain);
            for (List<String> chain : headTailChains) resetChain(model, chain);
            for (List<String> chain : leftWingChains) resetChain(model, chain);
            for (List<String> chain : rightWingChains) resetChain(model, chain);
            for (String eyeBone : eyeBones) {
                model.getBone(eyeBone).ifPresent(bone -> bone.setScaleY(bone.getInitialSnapshot().getScaleY()));
            }
        }

        private static void resetChain(FormGeoModel model, List<String> chain) {
            for (String bone : chain) model.resetRotation(bone);
        }

        private static List<List<String>> chains(JsonObject definition) {
            if (definition == null || !definition.has("chain") || !definition.get("chain").isJsonObject()) {
                return List.of();
            }
            List<List<String>> chains = new ArrayList<>();
            for (Map.Entry<String, JsonElement> entry : definition.getAsJsonObject("chain").entrySet()) {
                if (!entry.getValue().isJsonArray()) continue;
                JsonArray indexes = entry.getValue().getAsJsonArray();
                List<String> chain = new ArrayList<>(indexes.size());
                for (JsonElement index : indexes) chain.add(entry.getKey() + "_" + index.getAsString());
                if (!chain.isEmpty()) chains.add(List.copyOf(chain));
            }
            return List.copyOf(chains);
        }

        private static JsonObject object(JsonObject parent, String key) {
            return parent != null && parent.has(key) && parent.get(key).isJsonObject()
                    ? parent.getAsJsonObject(key) : null;
        }

        private static float number(JsonObject object, String key, float fallback) {
            return object != null && object.has(key) ? object.get(key).getAsFloat() : fallback;
        }
    }
}
