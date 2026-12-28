package net.onixary.shapeShifterCurseForge.client;

import net.minecraft.world.entity.player.Player;
import net.onixary.shapeShifterCurseForge.power.FormPowerRegistry;
import net.onixary.shapeShifterCurseForge.power.FormPowerRuntime;

/** Returns the strongest active Apoli night-vision power or -1 when absent. */
public final class NightVisionPowerLookup {
    private NightVisionPowerLookup() { }

    /** Samples the condition once a tick and only follows it after it has held for {@code delay} ticks. */
    private static final class DelayState {
        private boolean active;
        private int remaining;
        private int lastTick = Integer.MIN_VALUE;
    }

    private static final java.util.Map<Player, java.util.Map<net.minecraft.resources.ResourceLocation, DelayState>> DELAYED =
            new java.util.WeakHashMap<>();

    private static boolean delayedActive(Player player, net.minecraft.resources.ResourceLocation id,
                                         com.google.gson.JsonObject power) {
        DelayState state = DELAYED.computeIfAbsent(player, ignored -> new java.util.HashMap<>())
                .computeIfAbsent(id, ignored -> new DelayState());
        if (state.lastTick == player.tickCount) return state.active;
        int elapsed = state.lastTick == Integer.MIN_VALUE ? 1 : Math.max(1, player.tickCount - state.lastTick);
        state.lastTick = player.tickCount;
        int delay = FormPowerRuntime.intValue(power, "delay", 0);
        boolean desired = FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"));
        if (desired == state.active) {
            state.remaining = delay;
        } else if ((state.remaining -= elapsed) <= 0) {
            state.active = desired;
            state.remaining = delay;
        }
        return state.active;
    }

    public static float strength(Player player) {
        final float[] strength = {-1.0F};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            if ("apoli:night_vision".equals(FormPowerRegistry.typeOf(power))
                    && FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) {
                strength[0] = Math.max(strength[0], FormPowerRuntime.floatValue(power, "strength", 1.0F));
            } else if ("shape-shifter-curse:delayed_night_vision".equals(FormPowerRegistry.typeOf(power))
                    && delayedActive(player, id, power)) {
                strength[0] = Math.max(strength[0], FormPowerRuntime.floatValue(power, "strength", 1.0F));
            }
        });
        return strength[0];
    }
}
