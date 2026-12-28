package net.onixary.shapeShifterCurseForge.power;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.event.OnDatapackSyncEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.onixary.shapeShifterCurseForge.ShapeShifterCurseForge;
import net.onixary.shapeShifterCurseForge.api.registry.SscJavaRegistries;
import net.onixary.shapeShifterCurseForge.api.SscApi;
import net.onixary.shapeShifterCurseForge.form.FormManager;
import net.onixary.shapeShifterCurseForge.form.FormRegistry;
import net.onixary.shapeShifterCurseForge.network.ModNetwork;
import net.onixary.shapeShifterCurseForge.network.PowerDefinitionsPacket;
import net.onixary.shapeShifterCurseForge.other.brew.BrewingRecipeReloadListener;
import net.onixary.shapeShifterCurseForge.util.TrinketUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.slf4j.Logger;

/**
 * Replaces Apoli's power registry for this mod only.  It reads the retained JSON directly from
 * the datapack, so normal Forge /reload also refreshes form powers without requiring Apoli.
 */
@Mod.EventBusSubscriber(modid = ShapeShifterCurseForge.MOD_ID)
public final class FormPowerRegistry {
    private static final Gson GSON = new GsonBuilder().create();
    private static final Logger LOGGER = LogUtils.getLogger();
    /** Datapack folders that define powers and who has them, in load order. */
    private static final List<String> SOURCE_FOLDERS =
            List.of("powers", "origins", "ssc_form", "origins_power_extra", "accessory_power");
    private static final Map<String, Map<ResourceLocation, JsonElement>> SOURCES = new ConcurrentHashMap<>();
    private static volatile byte[] networkPayload;
    private static volatile Map<ResourceLocation, FormPowerDefinition> powers = Map.of();
    private static volatile Map<ResourceLocation, List<ResourceLocation>> formPowers = Map.of();
    private static volatile Map<ResourceLocation, FormPowerDefinition> dynamicPowers = Map.of();
    private static volatile Map<ResourceLocation, List<ResourceLocation>> dynamicPowerAdds = Map.of();
    private static volatile Map<ResourceLocation, List<ResourceLocation>> dynamicPowerRemoves = Map.of();
    private static volatile Map<ResourceLocation, List<ResourceLocation>> extraPowerAdds = Map.of();
    /** Server-authoritative base assignments mirrored to clients alongside the current form. */
    private static final Map<java.util.UUID, SyncedPowerSet> CLIENT_SYNCED_POWER_SETS = new java.util.HashMap<>();

    private FormPowerRegistry() {
    }

    @SubscribeEvent
    public static void addReloadListeners(AddReloadListenerEvent event) {
        for (String folder : SOURCE_FOLDERS) event.addListener(new SourceReloadListener(folder));
        event.addListener(new BrewingRecipeReloadListener());
    }

    public static FormPowerDefinition get(ResourceLocation id) {
        FormPowerDefinition dynamic = dynamicPowers.get(id);
        return dynamic == null ? powers.get(id) : dynamic;
    }

    public static Map<ResourceLocation, FormPowerDefinition> all() {
        Map<ResourceLocation, FormPowerDefinition> all = new LinkedHashMap<>(powers);
        all.putAll(dynamicPowers);
        return Collections.unmodifiableMap(all);
    }

    /** Compact server-side view used to diagnose the Forge-native power data pipeline. */
    public static DebugInfo debug(Player player) {
        List<ResourceLocation> assigned = idsFor(player);
        int resolved = (int) assigned.stream().filter(id -> get(id) != null || SscJavaRegistries.power(id).isPresent()).count();
        return new DebugInfo(all().size(), formPowers.size(), FormManager.current(player).id(), assigned, resolved);
    }

    public static List<ResourceLocation> idsFor(Player player) {
        ResourceLocation formId = FormManager.current(player).id();
        List<ResourceLocation> assigned = idsForPlayerBase(player);
        if (player.level().isClientSide) {
            SyncedPowerSet synced = CLIENT_SYNCED_POWER_SETS.get(player.getUUID());
            if (synced != null && synced.formId().equals(formId)) {
                assigned = synced.powerIds();
            }
        }
        return TrinketUtils.effectivePowerIds(player, assigned);
    }

    /** Base form powers with unlocked perks applied, before accessory changes. */
    public static List<ResourceLocation> idsForPlayerBase(Player player) {
        ResourceLocation formId = FormManager.current(player).id();
        LinkedHashSet<ResourceLocation> added = new LinkedHashSet<>(idsForForm(formId));
        LinkedHashSet<ResourceLocation> removed = new LinkedHashSet<>();
        SscApi.currentForm(player).ifPresent(data -> data.getUnlockedPerks().stream().sorted().forEach(id -> {
            var tree = SscJavaRegistries.perkTreeFor(id).orElse(null);
            var perk = SscJavaRegistries.perk(id).orElse(null);
            if (tree != null && perk != null && tree.matchesForm(formId)
                    && tree.formGroupId().toString().equals(data.getFormGroupId())) {
                added.addAll(perk.powersAdded());
                removed.addAll(perk.powersRemoved());
            }
        }));
        added.removeAll(removed);
        return List.copyOf(added);
    }

    /** Installs the server's base form-power assignment for a client player. */
    public static boolean applySyncedPowerIds(Player player, ResourceLocation formId,
                                              List<ResourceLocation> powerIds) {
        if (!player.level().isClientSide || formId == null) {
            return false;
        }
        SyncedPowerSet updated = new SyncedPowerSet(formId, List.copyOf(powerIds));
        SyncedPowerSet previous = CLIENT_SYNCED_POWER_SETS.put(player.getUUID(), updated);
        return !updated.equals(previous);
    }

    /** Discards client snapshots when its world changes. */
    public static void clearSyncedClientPowerIds() {
        CLIENT_SYNCED_POWER_SETS.clear();
    }

    private record SyncedPowerSet(ResourceLocation formId, List<ResourceLocation> powerIds) { }

    /** Power assignments for one resolved form, before player-specific accessory changes. */
    public static List<ResourceLocation> idsForForm(ResourceLocation formId) {
        if (FormRegistry.get(formId) == null) {
            return List.of();
        }
        LinkedHashSet<ResourceLocation> originKeys = new LinkedHashSet<>();
        for (ResourceLocation inheritedForm : FormRegistry.lineage(formId)) {
            ResourceLocation legacyOriginId = ResourceLocation.fromNamespaceAndPath(
                    inheritedForm.getNamespace(), "form_" + inheritedForm.getPath());
            ResourceLocation customOriginId = FormRegistry.originIdFor(inheritedForm);
            originKeys.add(inheritedForm);
            originKeys.add(legacyOriginId);
            if (customOriginId != null) originKeys.add(customOriginId);
        }

        LinkedHashSet<ResourceLocation> assigned = new LinkedHashSet<>();
        LinkedHashSet<ResourceLocation> removed = new LinkedHashSet<>();
        for (ResourceLocation originKey : originKeys) {
            addAll(assigned, formPowers.get(originKey));
            addAll(assigned, dynamicPowerAdds.get(originKey));
            addAll(assigned, extraPowerAdds.get(originKey));
            addAll(removed, dynamicPowerRemoves.get(originKey));
        }
        assigned.addAll(SscJavaRegistries.powersForForm(formId));
        // Sub-forms reshape the inherited master set (Fabric ISubForm#afterApplyLayer: add, then remove).
        assigned.addAll(FormRegistry.subFormPowerAdds(formId));
        FormRegistry.subFormPowerRemoves(formId).forEach(assigned::remove);
        assigned.removeAll(removed);
        return List.copyOf(assigned);
    }

    private static void addAll(Set<ResourceLocation> target, List<ResourceLocation> values) {
        if (values != null) target.addAll(values);
    }

    public static boolean has(Player player, ResourceLocation id) {
        return idsFor(player).contains(id);
    }

    /**
     * Finds a power by id. Apoli registers every child of {@code apoli:multiple} as
     * {@code <parent>_<child>}, so those ids resolve to the nested definition here as well.
     */
    public static JsonObject definition(ResourceLocation id) {
        FormPowerDefinition exact = get(id);
        if (exact != null) return exact.data();
        ResourceLocation parent = multipleParent(id);
        return parent == null ? null
                : get(parent).data().getAsJsonObject(id.getPath().substring(parent.getPath().length() + 1));
    }

    /** Like {@link #has}, but also true for a child of an assigned {@code apoli:multiple}. */
    public static boolean hasOrChild(Player player, ResourceLocation id) {
        List<ResourceLocation> ids = idsFor(player);
        if (ids.contains(id)) return true;
        if (get(id) != null) return false;
        ResourceLocation parent = multipleParent(id);
        return parent != null && ids.contains(parent);
    }

    private static ResourceLocation multipleParent(ResourceLocation id) {
        String path = id.getPath();
        for (int cut = path.lastIndexOf('_'); cut > 0; cut = path.lastIndexOf('_', cut - 1)) {
            ResourceLocation parentId = ResourceLocation.fromNamespaceAndPath(id.getNamespace(), path.substring(0, cut));
            FormPowerDefinition parent = get(parentId);
            if (parent != null && "apoli:multiple".equals(typeOf(parent.data()))
                    && parent.data().has(path.substring(cut + 1))
                    && parent.data().get(path.substring(cut + 1)).isJsonObject()) return parentId;
        }
        return null;
    }

    /** Visits active powers with the ids Apoli would give them: {@code <parent>_<child>} for nested ones. */
    public static void visitActiveNamed(Player player, BiConsumer<ResourceLocation, JsonObject> visitor) {
        for (ResourceLocation id : idsFor(player)) {
            FormPowerDefinition definition = get(id);
            if (definition != null) visitNamed(id, definition.data(), visitor);
        }
    }

    private static void visitNamed(ResourceLocation id, JsonObject data, BiConsumer<ResourceLocation, JsonObject> visitor) {
        visitor.accept(id, data);
        if (!"apoli:multiple".equals(typeOf(data))) return;
        for (Map.Entry<String, JsonElement> entry : data.entrySet()) {
            if (entry.getValue().isJsonObject() && entry.getValue().getAsJsonObject().has("type")) {
                visitNamed(id.withSuffix("_" + entry.getKey()), entry.getValue().getAsJsonObject(), visitor);
            }
        }
    }

    /** Whether any active (including nested {@code apoli:multiple}) power has this type. */
    public static boolean hasActiveType(Player player, String type) {
        final boolean[] found = {false};
        visitActive(player, (id, power) -> {
            if (!found[0] && type.equals(typeOf(power))) found[0] = true;
        });
        return found[0];
    }

    public static void visitActive(Player player, BiConsumer<ResourceLocation, JsonObject> visitor) {
        ResourceLocation formId = FormManager.current(player).id();
        List<ResourceLocation> ids = idsFor(player);

        //System.out.println("formId = " + formId);
        //System.out.println("power ids = " + ids);

        for (ResourceLocation id : ids) {
            FormPowerDefinition definition = get(id);
            //System.out.println("power = " + id + ", definition = " + definition);

            if (definition != null) {
                visitDefinition(id, definition.data(), visitor);
            }
        }
    }

    private static void visitDefinition(ResourceLocation id, JsonObject data,
                                        BiConsumer<ResourceLocation, JsonObject> visitor) {
        visitor.accept(id, data);
        if (!"apoli:multiple".equals(typeOf(data))) {
            return;
        }

        for (Map.Entry<String, JsonElement> entry : data.entrySet()) {
            if (entry.getValue().isJsonObject() && entry.getValue().getAsJsonObject().has("type")) {
                visitDefinition(id, entry.getValue().getAsJsonObject(), visitor);
            }
        }
    }

    public static String typeOf(JsonObject data) {
        String type = data.has("type") ? data.get("type").getAsString() : "";
        return switch (type) {
            case "origins:action_over_time" -> "apoli:action_over_time";
            case "apoli:toggle" -> "origins:toggle";
            default -> type;
        };
    }

    private static void replacePowers(Map<ResourceLocation, FormPowerDefinition> loaded) {
        powers = Collections.unmodifiableMap(new LinkedHashMap<>(loaded));
        LOGGER.info("Loaded {} Shape Shifter Curse power definitions", powers.size());
    }

    private static void replaceOrigins(Map<ResourceLocation, List<ResourceLocation>> loaded) {
        Map<ResourceLocation, List<ResourceLocation>> immutable = new LinkedHashMap<>();
        loaded.forEach((id, entries) -> immutable.put(id, List.copyOf(entries)));
        formPowers = Collections.unmodifiableMap(immutable);
        int assignments = formPowers.values().stream().mapToInt(List::size).sum();
        LOGGER.info("Loaded {} form power assignments across {} forms", assignments, formPowers.size());
    }

    private static Map<ResourceLocation, List<ResourceLocation>> immutableLists(
            Map<ResourceLocation, List<ResourceLocation>> loaded) {
        Map<ResourceLocation, List<ResourceLocation>> result = new LinkedHashMap<>();
        loaded.forEach((id, entries) -> result.put(id, List.copyOf(entries)));
        return Collections.unmodifiableMap(result);
    }

    /** Loads one of {@link #SOURCE_FOLDERS}, from the datapacks or from the server's copy of them. */
    private static void loadSource(String folder, Map<ResourceLocation, JsonElement> json, ResourceManager manager) {
        switch (folder) {
            case "powers" -> loadPowers(json);
            case "origins" -> loadOrigins(json);
            case "ssc_form" -> loadDynamicForms(json, manager);
            case "origins_power_extra" -> loadExtraPowers(json);
            case "accessory_power" -> loadAccessoryPowers(json);
            default -> throw new IllegalArgumentException("Unknown power data folder " + folder);
        }
    }

    /** Every source folder as gzipped JSON, for clients that cannot read the server's datapacks. */
    public static byte[] networkPayload() {
        byte[] payload = networkPayload;
        if (payload != null) return payload;
        JsonObject root = new JsonObject();
        for (String folder : SOURCE_FOLDERS) {
            JsonObject entries = new JsonObject();
            SOURCES.getOrDefault(folder, Map.of()).forEach((id, json) -> entries.add(id.toString(), json));
            root.add(folder, entries);
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (var writer = new OutputStreamWriter(new GZIPOutputStream(bytes), StandardCharsets.UTF_8)) {
            GSON.toJson(root, writer);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        return networkPayload = bytes.toByteArray();
    }

    /** Installs the definitions of a remote server; call on the client's main thread. */
    public static void applyNetworkPayload(byte[] payload) throws IOException {
        JsonObject root;
        try (var reader = new InputStreamReader(new GZIPInputStream(new ByteArrayInputStream(payload)),
                StandardCharsets.UTF_8)) {
            root = JsonParser.parseReader(reader).getAsJsonObject();
        }
        for (String folder : SOURCE_FOLDERS) {
            Map<ResourceLocation, JsonElement> json = new LinkedHashMap<>();
            root.getAsJsonObject(folder).entrySet()
                    .forEach(entry -> json.put(new ResourceLocation(entry.getKey()), entry.getValue()));
            loadSource(folder, json, null);
        }
    }

    /** Clients evaluate powers too, so they get the definitions on login and after every /reload. */
    @SubscribeEvent
    public static void syncDefinitions(OnDatapackSyncEvent event) {
        PowerDefinitionsPacket.sendTo(event.getPlayers());
        // A joining player receives its form a moment later; after /reload the power ids may have changed.
        if (event.getPlayer() == null) event.getPlayers().forEach(ModNetwork::sendFormSync);
    }

    private static final class SourceReloadListener extends SimpleJsonResourceReloadListener {
        private final String folder;

        private SourceReloadListener(String folder) {
            super(GSON, folder);
            this.folder = folder;
        }

        @Override
        protected void apply(Map<ResourceLocation, JsonElement> json, ResourceManager manager,
                             ProfilerFiller profiler) {
            SOURCES.put(folder, new LinkedHashMap<>(json));
            networkPayload = null;
            loadSource(folder, json, manager);
        }
    }

    private static void loadPowers(Map<ResourceLocation, JsonElement> json) {
        Map<ResourceLocation, FormPowerDefinition> loaded = new LinkedHashMap<>();
        json.forEach((id, element) -> {
            if (element.isJsonObject()) {
                loaded.put(id, FormPowerDefinition.fromJson(id, element.getAsJsonObject()));
            }
        });
        replacePowers(loaded);
    }

    private static void loadOrigins(Map<ResourceLocation, JsonElement> json) {
        Map<ResourceLocation, List<ResourceLocation>> loaded = new LinkedHashMap<>();
        json.forEach((id, element) -> {
            if (!element.isJsonObject()) {
                return;
            }
            JsonObject origin = element.getAsJsonObject();
            JsonArray entries = origin.has("powers") && origin.get("powers").isJsonArray()
                    ? origin.getAsJsonArray("powers") : null;
            if (entries == null) {
                return;
            }

            Set<ResourceLocation> powerIds = new LinkedHashSet<>();
            for (JsonElement entry : entries) {
                if (entry.isJsonPrimitive()) {
                    ResourceLocation powerId = ResourceLocation.tryParse(entry.getAsString());
                    if (powerId != null) {
                        powerIds.add(powerId);
                    }
                }
            }
            loaded.put(id, new ArrayList<>(powerIds));
        });
        replaceOrigins(loaded);
    }

    /** Loads the Fabric mod's non-standard data/ssc_form/*.json files. */
    private static void loadDynamicForms(Map<ResourceLocation, JsonElement> json, ResourceManager manager) {
        FormRegistry.reloadDynamicForms(json, manager);
        Map<ResourceLocation, FormPowerDefinition> loadedPowers = new LinkedHashMap<>();
        Map<ResourceLocation, List<ResourceLocation>> additions = new LinkedHashMap<>();
        Map<ResourceLocation, List<ResourceLocation>> removals = new LinkedHashMap<>();

        json.forEach((resourceId, element) -> {
            if (!element.isJsonObject()) return;
            JsonObject form = element.getAsJsonObject();
            ResourceLocation formId = resourceLocation(form, "FormID", resourceId);
            // FormRegistry has already emitted an ERROR and rejected malformed entries.
            // Never attach their ExtraPower/RemovedPower data to an unrelated form.
            if (formId == null || !FormRegistry.isDynamicForm(formId)) return;
            List<ResourceLocation> add = new ArrayList<>();
            List<ResourceLocation> remove = new ArrayList<>();
            int index = 0;
            JsonArray extra = form.has("ExtraPower") && form.get("ExtraPower").isJsonArray()
                    ? form.getAsJsonArray("ExtraPower") : new JsonArray();
            for (JsonElement power : extra) {
                if (power.isJsonPrimitive()) {
                    ResourceLocation id = ResourceLocation.tryParse(power.getAsString());
                    if (id != null) add.add(id);
                } else if (power.isJsonObject()) {
                    ResourceLocation id = ResourceLocation.fromNamespaceAndPath(
                            formId.getNamespace(), formId.getPath() + "_tpower_" + index++);
                    loadedPowers.put(id, FormPowerDefinition.fromJson(id, power.getAsJsonObject()));
                    add.add(id);
                }
            }
            JsonArray removed = form.has("RemovedPower") && form.get("RemovedPower").isJsonArray()
                    ? form.getAsJsonArray("RemovedPower") : new JsonArray();
            for (JsonElement power : removed) {
                if (power.isJsonPrimitive()) {
                    ResourceLocation id = ResourceLocation.tryParse(power.getAsString());
                    if (id != null) remove.add(id);
                }
            }
            if (!add.isEmpty()) additions.put(formId, add);
            if (!remove.isEmpty()) removals.put(formId, remove);
        });
        dynamicPowers = Collections.unmodifiableMap(loadedPowers);
        dynamicPowerAdds = immutableLists(additions);
        dynamicPowerRemoves = immutableLists(removals);
        LOGGER.info("Loaded {} dynamic forms and {} inline dynamic powers", json.size(), loadedPowers.size());
    }

    /** Loads Fabric's origins_power_extra bridge and applies it to the matching form origin. */
    private static void loadExtraPowers(Map<ResourceLocation, JsonElement> json) {
        Map<ResourceLocation, List<ResourceLocation>> loaded = new LinkedHashMap<>();
        json.forEach((id, element) -> {
            if (!element.isJsonObject()) return;
            JsonObject data = element.getAsJsonObject();
            ResourceLocation target = resourceLocation(data, "TargetOriginsID", null);
            JsonArray entries = data.has("ExtraPowers") && data.get("ExtraPowers").isJsonArray()
                    ? data.getAsJsonArray("ExtraPowers") : null;
            if (target == null || entries == null) return;
            List<ResourceLocation> powers = new ArrayList<>();
            for (JsonElement entry : entries) {
                if (entry.isJsonPrimitive()) {
                    ResourceLocation power = ResourceLocation.tryParse(entry.getAsString());
                    if (power != null) powers.add(power);
                }
            }
            if (!powers.isEmpty()) loaded.computeIfAbsent(target, ignored -> new ArrayList<>()).addAll(powers);
        });
        extraPowerAdds = immutableLists(loaded);
        LOGGER.info("Loaded {} origins_power_extra assignments", extraPowerAdds.size());
    }

    private static ResourceLocation resourceLocation(JsonObject data, String key, ResourceLocation fallback) {
        if (!data.has(key) || !data.get(key).isJsonPrimitive()) return fallback;
        return ResourceLocation.tryParse(data.get(key).getAsString());
    }

    private static void loadAccessoryPowers(Map<ResourceLocation, JsonElement> json) {
        TrinketUtils.clearAccessoryPower();
        json.values().forEach(element -> {
            if (element.isJsonObject()) TrinketUtils.loadAccessoryPowerData(element.getAsJsonObject());
        });
        LOGGER.info("Loaded {} accessory power definitions", TrinketUtils.accessoryPowerRegistry.size());
    }

    public record DebugInfo(int loadedPowers, int assignedForms, ResourceLocation currentForm,
                            List<ResourceLocation> assignedPowers, int resolvedPowers) {
    }
}
