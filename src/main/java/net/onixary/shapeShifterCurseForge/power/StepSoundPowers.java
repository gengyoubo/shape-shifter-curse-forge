package net.onixary.shapeShifterCurseForge.power;

import com.google.gson.JsonObject;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;

/** The {@code no_step_sound} power: mutes a player's footsteps or swaps them for another sound. */
public final class StepSoundPowers {
    private StepSoundPowers() {
    }

    /** Returns true when vanilla's step sound must not play. */
    public static boolean replace(Player player) {
        JsonObject[] active = {null};
        FormPowerRegistry.visitActive(player, (id, power) -> {
            String type = FormPowerRegistry.typeOf(power);
            if (!"shape-shifter-curse:no_step_sound".equals(type) && !"apoli:no_step_sound".equals(type)
                    || !FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) return;
            // An explicit mute takes precedence over a replacement from another power.
            if (active[0] == null || active[0].has("replacement_sound")) active[0] = power;
        });
        if (active[0] == null) return false;
        ResourceLocation id = ResourceLocation.tryParse(
                FormPowerRuntime.stringValue(active[0], "replacement_sound", ""));
        var sound = id == null ? null : BuiltInRegistries.SOUND_EVENT.get(id);
        if (sound != null) player.playSound(sound, FormPowerRuntime.floatValue(active[0], "volume", 0.15F), 1.0F);
        return true;
    }
}
