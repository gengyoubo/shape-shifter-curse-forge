package net.onixary.shapeShifterCurseForge.power;

import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.onixary.shapeShifterCurseForge.api.SscApi;
import net.onixary.shapeShifterCurseForge.capability.PlayerFormData;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Server-side elapsed time of {@code shape-shifter-curse:timer} powers. */
public final class PowerTimers {
    private static final Map<UUID, Map<ResourceLocation, Integer>> TIMES = new HashMap<>();
    private static final int SAVE_INTERVAL = 100;

    private PowerTimers() { }

    static void tick(Player player, JsonObject power) {
        ResourceLocation id = id(power);
        if (id == null) return;
        boolean counting = FormPowerRuntime.test(player, player, power.getAsJsonObject("tick_condition"));
        boolean reset = power.has("reset_condition")
                ? FormPowerRuntime.test(player, player, power.getAsJsonObject("reset_condition")) : !counting;
        int start = FormPowerRuntime.intValue(power, "default_time", 0);
        if (reset) {
            store(player, id, start);
        } else if (counting) {
            int time = Math.max(0, times(player).computeIfAbsent(id, key -> stored(player, key, start))
                    + FormPowerRuntime.intValue(power, "time_add_per_tick", 1));
            int maximum = FormPowerRuntime.intValue(power, "max_time", 100);
            times(player).put(id, maximum > 0 ? Math.min(time, maximum) : time);
            if (player.tickCount % SAVE_INTERVAL == 0) store(player, id, times(player).get(id));
        }
    }

    /** Elapsed ticks, or -1 when the player has no such timer. */
    public static int time(Player player, ResourceLocation id) {
        return id == null || definition(player, id) == null ? -1
                : times(player).computeIfAbsent(id, key -> stored(player, key, 0));
    }

    public static void set(Player player, ResourceLocation id, int time) {
        if (id != null && !player.level().isClientSide) store(player, id, Math.max(0, time));
    }

    /** The active timer power with this id. */
    static JsonObject definition(Player player, ResourceLocation id) {
        JsonObject[] found = {null};
        FormPowerRegistry.visitActive(player, (powerId, power) -> {
            if (found[0] == null && "shape-shifter-curse:timer".equals(FormPowerRegistry.typeOf(power))
                    && id.equals(id(power))) found[0] = power;
        });
        return found[0];
    }

    static void forget(Player player) {
        TIMES.remove(player.getUUID());
    }

    private static ResourceLocation id(JsonObject power) {
        return ResourceLocation.tryParse(FormPowerRuntime.stringValue(power, "timer_id", ""));
    }

    private static Map<ResourceLocation, Integer> times(Player player) {
        return TIMES.computeIfAbsent(player.getUUID(), ignored -> new HashMap<>());
    }

    private static int stored(Player player, ResourceLocation id, int fallback) {
        return SscApi.currentForm(player).map(data -> data instanceof PlayerFormData saved
                ? saved.powerResources().getOrDefault(id.toString(), (double) fallback).intValue() : fallback).orElse(fallback);
    }

    private static void store(Player player, ResourceLocation id, int time) {
        times(player).put(id, time);
        SscApi.currentForm(player).ifPresent(data -> {
            if (data instanceof PlayerFormData saved) saved.setPowerResource(id.toString(), time);
        });
    }
}
