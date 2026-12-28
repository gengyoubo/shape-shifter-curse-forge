package net.onixary.shapeShifterCurseForge.client.effect;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.EntityType;
import net.onixary.shapeShifterCurseForge.ShapeShifterCurseForge;
import net.onixary.shapeShifterCurseForge.power.DepthPulseService;

import java.util.HashMap;
import java.util.Map;

/** Marker colours and members; the topmost resource pack supplies the complete palette. Bit n is slot n + 1. */
final class EntityMarkerPalette implements ResourceManagerReloadListener {
    private static final int SLOTS = DepthPulseService.MAX_MARKER_SLOT;
    private static final ResourceLocation FILE = ResourceLocation.fromNamespaceAndPath(
            ShapeShifterCurseForge.RESOURCE_NAMESPACE, "entity_markers.json");
    private Map<EntityType<?>, Integer> memberships = Map.of();
    private int[] colors = new int[SLOTS];
    private DynamicTexture texture;
    private boolean dirty = true;

    @Override
    public void onResourceManagerReload(ResourceManager resources) {
        Map<EntityType<?>, Integer> loaded = new HashMap<>();
        int[] rgba = new int[SLOTS];
        int used = 0;
        try (var reader = resources.openAsReader(FILE)) {
            for (JsonElement entry : JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("slots")) {
                JsonObject slotData = entry.getAsJsonObject();
                int slot = slotData.get("id").getAsBigDecimal().intValueExact();
                if (slot < 1 || slot > SLOTS) throw new IllegalArgumentException("Invalid slot: " + slot);
                int bit = 1 << (slot - 1);
                if ((used & bit) != 0) throw new IllegalArgumentException("Duplicate slot: " + slot);
                used |= bit;
                rgba[slot - 1] = color(slot, slotData);
                for (JsonElement name : slotData.getAsJsonArray("entities")) {
                    // Unknown ids are skipped, so a shared resource pack may list entities of optional mods.
                    BuiltInRegistries.ENTITY_TYPE.getOptional(ResourceLocation.tryParse(name.getAsString()))
                            .ifPresent(type -> loaded.merge(type, bit, (first, second) -> first | second));
                }
            }
        } catch (Exception exception) {
            ShapeShifterCurseForge.LOGGER.error("Could not read {}; keeping the previous entity marker palette", FILE, exception);
            return;
        }
        memberships = loaded;
        colors = rgba;
        dirty = true;
    }

    /** Parses #RRGGBB[AA] into the ABGR order used by NativeImage. */
    private static int color(int slot, JsonObject data) {
        String color = data.get("color").getAsString();
        if (!color.matches("#[0-9a-fA-F]{6}([0-9a-fA-F]{2})?")) throw new IllegalArgumentException("Invalid color: " + color);
        int rgb = Integer.parseInt(color.substring(1, 7), 16);
        int alpha = color.length() == 9 ? Integer.parseInt(color.substring(7), 16) : 255;
        if (data.has("opacity")) {
            double opacity = data.get("opacity").getAsDouble();
            if (!(opacity >= 0.0D && opacity <= 1.0D)) throw new IllegalArgumentException("Slot " + slot + ": opacity must be 0..1");
            alpha = (int) Math.round(opacity * 255.0D);
        }
        return Integer.reverseBytes(rgb << 8 | alpha);
    }

    int slots(EntityType<?> type) {
        return memberships.getOrDefault(type, 0);
    }

    int textureId() {
        if (texture == null) texture = new DynamicTexture(SLOTS, 1, false);
        if (dirty && texture.getPixels() != null) {
            for (int i = 0; i < SLOTS; i++) texture.getPixels().setPixelRGBA(i, 0, colors[i]);
            texture.upload();
            dirty = false;
        }
        return texture.getId();
    }
}
