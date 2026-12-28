package net.onixary.shapeShifterCurseForge.client;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.WolfRenderer;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.onixary.shapeShifterCurseForge.ShapeShifterCurseForge;
import net.onixary.shapeShifterCurseForge.client.screen.AltarScreen;
import net.onixary.shapeShifterCurseForge.client.render.FormAttunerBeamRenderer;
import net.onixary.shapeShifterCurseForge.client.render.AnubisWolfMinionRenderer;
import net.onixary.shapeShifterCurseForge.registry.ModBlockEntities;
import net.onixary.shapeShifterCurseForge.registry.ModMenuTypes;
import net.onixary.shapeShifterCurseForge.registry.ModEntities;
import net.onixary.shapeShifterCurseForge.registry.ModBlocks;

@SuppressWarnings("removal")
@Mod.EventBusSubscriber(modid = ShapeShifterCurseForge.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ModClient {
    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent e) {
        e.enqueueWork(() -> {
            MenuScreens.register(ModMenuTypes.ALTAR.get(), AltarScreen::new);
            var bow = net.onixary.shapeShifterCurseForge.registry.ModItems.COMPOUND_KINETIC_BOW.get();
            net.minecraft.client.renderer.item.ItemProperties.register(bow, new net.minecraft.resources.ResourceLocation("pull"),
                    (stack, level, entity, seed) -> entity == null || entity.getUseItem() != stack ? 0.0F
                            : (stack.getUseDuration() - entity.getUseItemRemainingTicks()) / 20.0F);
            net.minecraft.client.renderer.item.ItemProperties.register(bow, new net.minecraft.resources.ResourceLocation("pulling"),
                    (stack, level, entity, seed) -> entity != null && entity.isUsingItem() && entity.getUseItem() == stack ? 1.0F : 0.0F);
            ItemBlockRenderTypes.setRenderLayer(ModBlocks.TEMP_WEB_BRIDGE.get(), RenderType.cutout());
            ItemBlockRenderTypes.setRenderLayer(ModBlocks.FORM_ATTUNER.get(), RenderType.translucent());
        });
    }

    @SubscribeEvent
    public static void registerEntityRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(ModEntities.MANA_RESERVOIR.get(), context -> new net.minecraft.client.renderer.entity.ThrownItemRenderer<>(context, 1.0F, true));
        event.registerEntityRenderer(ModEntities.ANUBIS_WOLF_MINION.get(), AnubisWolfMinionRenderer::new);
        event.registerEntityRenderer(ModEntities.TRANSFORMATIVE_BAT.get(),
                net.onixary.shapeShifterCurseForge.client.render.TransformativeMobRenderers.TransformativeBat::new);
        event.registerEntityRenderer(ModEntities.TRANSFORMATIVE_AXOLOTL.get(),
                net.onixary.shapeShifterCurseForge.client.render.TransformativeMobRenderers.Axolotl::new);
        event.registerEntityRenderer(ModEntities.TRANSFORMATIVE_OCELOT.get(),
                net.onixary.shapeShifterCurseForge.client.render.TransformativeMobRenderers.Ocelot::new);
        event.registerEntityRenderer(ModEntities.TRANSFORMATIVE_SPIDER.get(),
                net.onixary.shapeShifterCurseForge.client.render.TransformativeMobRenderers.Spider::new);
        event.registerEntityRenderer(ModEntities.TRANSFORMATIVE_WOLF.get(), WolfRenderer::new);
        event.registerEntityRenderer(ModEntities.TRANSFORMATIVE_DEER.get(),
                net.onixary.shapeShifterCurseForge.client.render.TransformativeDeerRenderer::new);
        event.registerBlockEntityRenderer(ModBlockEntities.FORM_ATTUNER.get(), FormAttunerBeamRenderer::new);
    }

    @SubscribeEvent
    public static void addPlayerLayers(EntityRenderersEvent.AddLayers event) {
        for (String skin : event.getSkins()) {
            net.minecraft.client.renderer.entity.player.PlayerRenderer renderer = event.getSkin(skin);
            if (renderer != null) {
                renderer.addLayer(new net.onixary.shapeShifterCurseForge.client.render.FeralFirstPersonItemLayer(renderer));
                renderer.addLayer(new net.onixary.shapeShifterCurseForge.client.render.FeralMouthItemLayer(renderer));
                renderer.addLayer(new net.onixary.shapeShifterCurseForge.client.render.SpiderExtraHandItemLayer(renderer));
            }
        }
    }

    @SubscribeEvent
    public static void registerLayers(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(AnubisWolfMinionRenderer.LAYER,
                AnubisWolfMinionRenderer::createBodyLayer);
    }
}
