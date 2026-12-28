package net.onixary.shapeShifterCurseForge.power;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Per-player view of the active {@code apoli:modify_attribute} powers, rebuilt once a tick. */
public final class ModifyAttributePowers {
    private final Map<Attribute, List<JsonObject>> powers = new HashMap<>();
    private int builtAt = -1;

    public double apply(Player player, Attribute attribute, double value) {
        if (builtAt != player.tickCount) {
            builtAt = player.tickCount;
            powers.clear();
            FormPowerRegistry.visitActive(player, (id, power) -> {
                if (!"apoli:modify_attribute".equals(FormPowerRegistry.typeOf(power))) return;
                ResourceLocation key = ResourceLocation.tryParse(FormPowerRuntime.stringValue(power, "attribute", ""));
                Attribute target = key == null ? null : BuiltInRegistries.ATTRIBUTE.get(key);
                if (target != null) powers.computeIfAbsent(target, ignored -> new ArrayList<>()).add(power);
            });
        }
        List<JsonObject> active = powers.get(attribute);
        if (active == null) return value;
        // Conditions are read live so that swapping the held weapon counts for the very next hit.
        List<JsonObject> modifiers = new ArrayList<>();
        for (JsonObject power : List.copyOf(active)) {
            if (!FormPowerRuntime.test(player, player, power.getAsJsonObject("condition"))) continue;
            if (power.has("modifier")) modifiers.add(power.getAsJsonObject("modifier"));
            if (power.has("modifiers")) {
                for (JsonElement entry : power.getAsJsonArray("modifiers")) modifiers.add(entry.getAsJsonObject());
            }
        }
        return modifiers.isEmpty() ? value
                : attribute.sanitizeValue(FormPowerRuntime.applyModifierList(player, value, modifiers));
    }
}
