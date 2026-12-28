package net.onixary.shapeShifterCurseForge.client.render;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.onixary.shapeShifterCurseForge.ShapeShifterCurseForge;
import net.onixary.shapeShifterCurseForge.entity.TransformativeDeerEntity;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoEntityRenderer;
import software.bernie.geckolib.renderer.layer.AutoGlowingGeoLayer;

public final class TransformativeDeerRenderer extends GeoEntityRenderer<TransformativeDeerEntity> {
    private static final ResourceLocation MODEL = id("geo/entity/sika_deer_spirit.geo.json");
    private static final ResourceLocation TEXTURE = id("textures/entity/mob/sika_deer_spirit.png");
    private static final ResourceLocation EMISSION = id("textures/entity/mob/sika_deer_spirit_emission.png");
    private static final ResourceLocation ANIMATION = id("animations/sika_deer_spirit.animation.json");

    public TransformativeDeerRenderer(EntityRendererProvider.Context context) {
        super(context, new Model());
        addRenderLayer(new AutoGlowingGeoLayer<>(this) {
            @Override
            protected RenderType getRenderType(TransformativeDeerEntity entity) {
                // GeckoLib already supplies full light; the emissive shader would discard the faint pixels.
                return RenderType.entityNoOutline(EMISSION);
            }
        });
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ShapeShifterCurseForge.RESOURCE_NAMESPACE, path);
    }

    private static final class Model extends GeoModel<TransformativeDeerEntity> {
        @Override public ResourceLocation getModelResource(TransformativeDeerEntity entity) { return MODEL; }
        @Override public ResourceLocation getTextureResource(TransformativeDeerEntity entity) { return TEXTURE; }
        @Override public ResourceLocation getAnimationResource(TransformativeDeerEntity entity) { return ANIMATION; }
    }
}
