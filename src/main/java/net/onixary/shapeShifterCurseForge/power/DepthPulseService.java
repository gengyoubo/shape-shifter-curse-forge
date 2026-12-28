package net.onixary.shapeShifterCurseForge.power;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import net.onixary.shapeShifterCurseForge.ShapeShifterCurseForge;
import net.onixary.shapeShifterCurseForge.network.EntityMarkerPacket;
import net.onixary.shapeShifterCurseForge.network.ModNetwork;
import net.onixary.shapeShifterCurseForge.network.WorldDepthPulsePacket;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** Expanding scan ring: the client draws it, the server reveals each entity as the ring reaches it. */
@Mod.EventBusSubscriber(modid = ShapeShifterCurseForge.MOD_ID)
public final class DepthPulseService {
    public static final int MAX_MARKER_SLOT = 16;
    private static final Map<UUID, Sweep> SWEEPS = new HashMap<>();

    private DepthPulseService() { }

    private record Sweep(ServerPlayer owner, ServerLevel level, TreeMap<Long, List<UUID>> arrivals, JsonObject action) { }

    static void start(Player actor, JsonObject data) {
        if (!(actor instanceof ServerPlayer owner)) return;
        int ticks = FormPowerRuntime.intValue(data, "duration", 0);
        float range = FormPowerRuntime.floatValue(data, "range", 0.0F);
        ResourceLocation shader = ResourceLocation.tryParse(FormPowerRuntime.stringValue(data, "shader", ""));
        if (shader == null || ticks <= 0 || range <= 0.0F || !Float.isFinite(range)) return;
        SWEEPS.remove(owner.getUUID());
        Vec3 origin = owner.position();
        if (connected(owner)) ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> owner),
                new WorldDepthPulsePacket(shader, origin, ticks, range));
        JsonObject action = data.getAsJsonObject("bientity_action");
        if (action == null) return;

        ServerLevel level = owner.serverLevel();
        double speed = (double) range / ticks;
        TreeMap<Long, List<UUID>> arrivals = new TreeMap<>();
        // Distances are fixed when the pulse starts; walking around must not change the reveal order.
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, new AABB(origin, origin).inflate(range),
                entity -> entity != owner && entity.isAlive() && !entity.isSpectator())) {
            double distance = origin.distanceTo(target.position());
            if (distance > range || !FormPowerRuntime.test(owner, target, data.getAsJsonObject("bientity_condition"))) continue;
            long delay = Math.min(ticks, (long) Math.ceil(distance / speed));
            arrivals.computeIfAbsent(level.getGameTime() + delay, ignored -> new ArrayList<>()).add(target.getUUID());
        }
        if (!arrivals.isEmpty()) SWEEPS.put(owner.getUUID(), new Sweep(owner, level, arrivals, action));
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || SWEEPS.isEmpty()) return;
        for (Sweep sweep : List.copyOf(SWEEPS.values())) {
            if (!advance(sweep)) SWEEPS.remove(sweep.owner().getUUID(), sweep);
        }
    }

    private static boolean advance(Sweep sweep) {
        ServerPlayer owner = sweep.owner();
        while (SWEEPS.get(owner.getUUID()) == sweep && owner.level() == sweep.level() && owner.isAlive() && !owner.isRemoved()) {
            if (sweep.arrivals().isEmpty()) return false;
            if (sweep.arrivals().firstKey() > sweep.level().getGameTime()) return true;
            for (UUID id : sweep.arrivals().pollFirstEntry().getValue()) {
                if (sweep.level().getEntity(id) instanceof LivingEntity target && target.isAlive() && !target.isSpectator()) {
                    FormPowerRuntime.executeBiEntity(owner, target, sweep.action());
                }
            }
        }
        return false;
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        SWEEPS.clear();
    }

    /** Outlines one entity for the actor alone; the actor's resource pack decides what each slot looks like. */
    static void mark(Player actor, Entity target, JsonObject action) {
        if (!(actor instanceof ServerPlayer player) || target == null || target.level() != player.level() || !connected(player)) return;
        int ticks = FormPowerRuntime.intValue(action, "ticks", 0);
        int mask = markerMask(action.get("slot"));
        if (mask != 0 && ticks > 0) ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new EntityMarkerPacket(target.getUUID(), mask, ticks));
    }

    private static int markerMask(JsonElement slots) {
        if (slots == null) return 0;
        int mask = 0;
        if (slots.isJsonArray()) {
            for (JsonElement slot : slots.getAsJsonArray()) mask |= markerMask(slot);
        } else if (slots.getAsInt() >= 1 && slots.getAsInt() <= MAX_MARKER_SLOT) {
            mask = 1 << (slots.getAsInt() - 1);
        }
        return mask;
    }

    private static boolean connected(ServerPlayer player) {
        return player.connection != null && player.connection.connection.isConnected();
    }
}
