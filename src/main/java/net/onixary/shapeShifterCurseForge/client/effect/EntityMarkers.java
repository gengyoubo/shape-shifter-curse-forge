package net.onixary.shapeShifterCurseForge.client.effect;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.onixary.shapeShifterCurseForge.power.DepthPulseService;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Coloured silhouettes of scanned entities. Slot ids are drawn against a private depth buffer first,
 * so marked models hide each other while terrain never hides them.
 */
public final class EntityMarkers {
    static final EntityMarkerPalette PALETTE = new EntityMarkerPalette();
    private static final EntityMarkerState MARKERS = new EntityMarkerState();
    private static final Matrix4f VIEW_PROJECTION = new Matrix4f();
    private static final Map<ResourceLocation, BufferBuilder> BATCHES = new LinkedHashMap<>();
    private static final List<BufferBuilder> POOL = new ArrayList<>();
    static ShaderInstance idShader;
    static ShaderInstance overlayShader;
    private static ClientLevel level;
    private static Frustum frustum;
    private static RenderTarget mask;

    private EntityMarkers() { }

    public static void showTarget(ClientLevel current, UUID target, int slots, int ticks) {
        if (current == null || slots <= 0 || slots >= 1 << DepthPulseService.MAX_MARKER_SLOT || ticks <= 0) return;
        if (current != level) reset();
        level = current;
        MARKERS.show(target, slots, ticks);
    }

    static void tick(ClientLevel current) {
        if (current == level && MARKERS.active()) MARKERS.tick();
    }

    static void beginFrame(ClientLevel current, Matrix4f projection, Matrix4f view, Vec3 eye) {
        if (level != null && level != current) reset();
        if (!MARKERS.active()) return;
        VIEW_PROJECTION.set(projection).mul(view);
        frustum = new Frustum(view, projection);
        frustum.prepare(eye.x, eye.y, eye.z);
    }

    static void render(float partialTick) {
        if (!MARKERS.active() || frustum == null || idShader == null || overlayShader == null) return;
        Minecraft client = Minecraft.getInstance();
        Vec3 eye = client.gameRenderer.getMainCamera().getPosition();
        for (Entity entity : level.entitiesForRendering()) {
            int slots = MARKERS.matches(entity.getUUID(), PALETTE.slots(entity.getType()));
            if (slots == 0 || entity == client.getCameraEntity() && client.options.getCameraType().isFirstPerson()
                    || !client.getEntityRenderDispatcher().shouldRender(entity, frustum, eye.x, eye.y, eye.z)) continue;
            collect(client, entity, eye, partialTick, Integer.numberOfTrailingZeros(slots) + 1);
        }
        if (!BATCHES.isEmpty()) draw(client.getMainRenderTarget());
        frustum = null;
    }

    private static <T extends Entity> void collect(Minecraft client, T entity, Vec3 eye, float partialTick, int slot) {
        var renderer = client.getEntityRenderDispatcher().getRenderer(entity);
        Vec3 position = entity.getPosition(partialTick).subtract(eye).add(renderer.getRenderOffset(entity, partialTick));
        PoseStack pose = new PoseStack();
        pose.translate(position.x, position.y, position.z);
        renderer.render(entity, Mth.lerp(partialTick, entity.yRotO, entity.getYRot()), partialTick, pose,
                layer -> consumer(layer, slot), LightTexture.FULL_BRIGHT);
    }

    /** As with vanilla glowing, only layers with an outline count; labels, shadows and glint do not. */
    private static VertexConsumer consumer(RenderType layer, int slot) {
        if (!(layer instanceof RenderType.CompositeRenderType model) || !layer.isOutline() && layer.outline().isEmpty()
                || layer.mode() != VertexFormat.Mode.QUADS) return Discard.INSTANCE;
        ResourceLocation texture = model.state().textureState.cutoutTexture().orElse(null);
        if (texture == null) return Discard.INSTANCE;
        return new SlotConsumer(BATCHES.computeIfAbsent(texture, key -> {
            int index = BATCHES.size();
            if (index == POOL.size()) POOL.add(new BufferBuilder(4096));
            BufferBuilder buffer = POOL.get(index);
            buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX);
            return buffer;
        }), slot);
    }

    private static void draw(RenderTarget main) {
        ShaderInstance previous = RenderSystem.getShader();
        int texture0 = RenderSystem.getShaderTexture(0);
        int texture1 = RenderSystem.getShaderTexture(1);
        try {
            if (mask == null) {
                mask = new TextureTarget(main.width, main.height, true, Minecraft.ON_OSX);
            } else if (mask.width != main.width || mask.height != main.height) {
                mask.resize(main.width, main.height, Minecraft.ON_OSX);
            }
            RenderSystem.depthMask(true);
            mask.setClearColor(0.0F, 0.0F, 0.0F, 0.0F);
            mask.clear(Minecraft.ON_OSX);
            mask.bindWrite(true);
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.disableCull();
            RenderSystem.disableBlend();
            RenderSystem.setShader(() -> idShader);
            idShader.safeGetUniform("WorldVP").set(VIEW_PROJECTION);
            BATCHES.forEach((texture, buffer) -> {
                BufferBuilder.RenderedBuffer rendered = buffer.endOrDiscardIfEmpty();
                if (rendered == null) return;
                RenderSystem.setShaderTexture(0, texture);
                BufferUploader.drawWithShader(rendered);
            });

            main.bindWrite(true);
            RenderSystem.disableDepthTest();
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.setShader(() -> overlayShader);
            RenderSystem.setShaderTexture(0, mask.getColorTextureId());
            RenderSystem.setShaderTexture(1, PALETTE.textureId());
            WorldDepthPulse.drawFullScreen();
        } finally {
            BATCHES.clear();
            main.bindWrite(true);
            RenderSystem.setShaderTexture(0, texture0);
            RenderSystem.setShaderTexture(1, texture1);
            RenderSystem.setShader(() -> previous);
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    private static void reset() {
        MARKERS.clear();
        level = null;
        frustum = null;
    }

    static void clear() {
        reset();
        if (mask != null) mask.destroyBuffers();
        mask = null;
        POOL.clear();
    }

    /** Keeps a model's shape and texture cutouts, but writes the marker slot as its colour. */
    private record SlotConsumer(BufferBuilder buffer, int slot) implements VertexConsumer {
        @Override
        public VertexConsumer vertex(double x, double y, double z) {
            buffer.vertex(x, y, z).color(slot, 0, 0, 255);
            return this;
        }

        @Override
        public VertexConsumer uv(float u, float v) {
            buffer.uv(u, v);
            return this;
        }

        @Override public VertexConsumer color(int red, int green, int blue, int alpha) { return this; }
        @Override public VertexConsumer overlayCoords(int u, int v) { return this; }
        @Override public VertexConsumer uv2(int u, int v) { return this; }
        @Override public VertexConsumer normal(float x, float y, float z) { return this; }
        @Override public void endVertex() { buffer.endVertex(); }
        @Override public void defaultColor(int red, int green, int blue, int alpha) { }
        @Override public void unsetDefaultColor() { }
    }

    private enum Discard implements VertexConsumer {
        INSTANCE;

        @Override public VertexConsumer vertex(double x, double y, double z) { return this; }
        @Override public VertexConsumer color(int red, int green, int blue, int alpha) { return this; }
        @Override public VertexConsumer uv(float u, float v) { return this; }
        @Override public VertexConsumer overlayCoords(int u, int v) { return this; }
        @Override public VertexConsumer uv2(int u, int v) { return this; }
        @Override public VertexConsumer normal(float x, float y, float z) { return this; }
        @Override public void endVertex() { }
        @Override public void defaultColor(int red, int green, int blue, int alpha) { }
        @Override public void unsetDefaultColor() { }
    }
}
