package net.onixary.shapeShifterCurseForge.client.effect;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.onixary.shapeShifterCurseForge.ShapeShifterCurseForge;

import java.io.IOException;
import java.util.function.Consumer;

/** Hooks the scan ring and the entity markers into the frame. */
@Mod.EventBusSubscriber(modid = ShapeShifterCurseForge.MOD_ID, value = Dist.CLIENT)
public final class WorldScreenEffects {
    private WorldScreenEffects() { }

    @SubscribeEvent
    public static void stage(RenderLevelStageEvent event) {
        ClientLevel level = Minecraft.getInstance().level;
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_ENTITIES) {
            var view = event.getPoseStack().last().pose();
            WorldDepthPulse.beginFrame(level, event.getProjectionMatrix(), view);
            EntityMarkers.beginFrame(level, event.getProjectionMatrix(), view, event.getCamera().getPosition());
        } else if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            WorldDepthPulse.captureDepth();
        }
    }

    /** Called right after GameRenderer.renderLevel. */
    public static void renderAfterLevel(float partialTick) {
        WorldDepthPulse.render(partialTick);
        EntityMarkers.render(partialTick);
    }

    @SubscribeEvent
    public static void tick(TickEvent.LevelTickEvent event) {
        if (event.phase == TickEvent.Phase.END && event.level instanceof ClientLevel level) EntityMarkers.tick(level);
    }

    @SubscribeEvent
    public static void loggedOut(ClientPlayerNetworkEvent.LoggingOut event) {
        WorldDepthPulse.clear();
        EntityMarkers.clear();
    }

    @Mod.EventBusSubscriber(modid = ShapeShifterCurseForge.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class Registration {
        private Registration() { }

        @SubscribeEvent
        public static void shaders(RegisterShadersEvent event) {
            register(event, "depth_scan", DefaultVertexFormat.POSITION, shader -> WorldDepthPulse.SHADERS.put(id("depth_scan"), shader));
            register(event, "entity_marker_id", DefaultVertexFormat.POSITION_COLOR_TEX, shader -> EntityMarkers.idShader = shader);
            register(event, "entity_marker_overlay", DefaultVertexFormat.POSITION, shader -> EntityMarkers.overlayShader = shader);
        }

        private static void register(RegisterShadersEvent event, String name, VertexFormat format, Consumer<ShaderInstance> loaded) {
            try {
                event.registerShader(new ShaderInstance(event.getResourceProvider(), id(name), format), loaded);
            } catch (IOException exception) {
                ShapeShifterCurseForge.LOGGER.error("Scan effect '{}' is unavailable until the next resource reload", name, exception);
            }
        }

        private static ResourceLocation id(String name) {
            return ResourceLocation.fromNamespaceAndPath(ShapeShifterCurseForge.RESOURCE_NAMESPACE, name);
        }

        @SubscribeEvent
        public static void reloadListeners(RegisterClientReloadListenersEvent event) {
            event.registerReloadListener(EntityMarkers.PALETTE);
        }
    }
}
