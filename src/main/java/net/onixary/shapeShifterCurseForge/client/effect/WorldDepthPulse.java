package net.onixary.shapeShifterCurseForge.client.effect;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.util.HashMap;
import java.util.Map;

/**
 * A one-shot world-space pulse. Its shaders share a depth snapshot, the inverse view-projection,
 * a camera-relative origin and a growing radius; only the surface shading differs per effect.
 */
public final class WorldDepthPulse {
    static final Map<ResourceLocation, ShaderInstance> SHADERS = new HashMap<>();
    private static final Matrix4f INVERSE_VIEW_PROJECTION = new Matrix4f();
    private static RenderTarget depth;
    private static boolean captured;
    private static Pulse pulse;

    private WorldDepthPulse() { }

    private record Pulse(ClientLevel level, Vec3 origin, ResourceLocation shader, long start, int ticks, float range) { }

    public static void start(Vec3 origin, ResourceLocation shader, int ticks, float range) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !SHADERS.containsKey(shader) || ticks <= 0 || range <= 0.0F) return;
        pulse = new Pulse(level, origin, shader, level.getGameTime(), ticks, range);
    }

    static void beginFrame(ClientLevel level, Matrix4f projection, Matrix4f view) {
        captured = false;
        if (pulse == null) return;
        if (pulse.level != level || level.getGameTime() - pulse.start >= pulse.ticks) {
            pulse = null;
            return;
        }
        INVERSE_VIEW_PROJECTION.set(projection).mul(view).invert();
    }

    /** Copies the world depth before the held item clears it. */
    static void captureDepth() {
        if (pulse == null) return;
        RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
        int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        try {
            if (depth == null) {
                depth = new TextureTarget(main.width, main.height, true, Minecraft.ON_OSX);
            } else if (depth.width != main.width || depth.height != main.height) {
                depth.resize(main.width, main.height, Minecraft.ON_OSX);
            }
            // The blit needs matching depth formats, and another mod may have added a stencil buffer.
            if (main.isStencilEnabled() && !depth.isStencilEnabled()) depth.enableStencil();
            depth.copyDepthFrom(main);
            captured = true;
        } finally {
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        }
    }

    /** Runs after the world and hand, before the HUD, so the sampled depth is never the attached one. */
    static void render(float partialTick) {
        if (!captured || pulse == null) return;
        captured = false;
        Minecraft client = Minecraft.getInstance();
        ShaderInstance shader = SHADERS.get(pulse.shader);
        if (shader == null) return;
        Vec3 origin = pulse.origin.subtract(client.gameRenderer.getMainCamera().getPosition());
        shader.safeGetUniform("InvViewProj").set(INVERSE_VIEW_PROJECTION);
        shader.safeGetUniform("Origin").set((float) origin.x, (float) origin.y, (float) origin.z);
        shader.safeGetUniform("Radius").set(pulse.range * (pulse.level.getGameTime() - pulse.start + partialTick) / pulse.ticks);

        client.getMainRenderTarget().bindWrite(true);
        ShaderInstance previousShader = RenderSystem.getShader();
        int previousTexture = RenderSystem.getShaderTexture(0);
        RenderSystem.setShader(() -> shader);
        RenderSystem.setShaderTexture(0, depth.getDepthTextureId());
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            drawFullScreen();
        } finally {
            RenderSystem.disableBlend();
            RenderSystem.depthMask(true);
            RenderSystem.setShaderTexture(0, previousTexture);
            RenderSystem.setShader(() -> previousShader);
        }
    }

    /** One oversized triangle covers the whole screen without a seam. */
    static void drawFullScreen() {
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION);
        buffer.vertex(-1.0D, -1.0D, 0.0D).endVertex();
        buffer.vertex(3.0D, -1.0D, 0.0D).endVertex();
        buffer.vertex(-1.0D, 3.0D, 0.0D).endVertex();
        BufferUploader.drawWithShader(buffer.end());
    }

    static void clear() {
        pulse = null;
        captured = false;
        if (depth != null) depth.destroyBuffers();
        depth = null;
    }
}
