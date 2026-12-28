package net.onixary.shapeShifterCurseForge.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.onixary.shapeShifterCurseForge.client.ClientPacketHandlers;

import java.util.function.Supplier;

/** Starts the expanding scan ring at a fixed world position. */
public record WorldDepthPulsePacket(ResourceLocation shader, Vec3 origin, int ticks, float range) {
    public static void encode(WorldDepthPulsePacket packet, FriendlyByteBuf buffer) {
        buffer.writeResourceLocation(packet.shader);
        buffer.writeDouble(packet.origin.x).writeDouble(packet.origin.y).writeDouble(packet.origin.z);
        buffer.writeVarInt(packet.ticks);
        buffer.writeFloat(packet.range);
    }

    public static WorldDepthPulsePacket decode(FriendlyByteBuf buffer) {
        return new WorldDepthPulsePacket(buffer.readResourceLocation(),
                new Vec3(buffer.readDouble(), buffer.readDouble(), buffer.readDouble()), buffer.readVarInt(), buffer.readFloat());
    }

    public static void handle(WorldDepthPulsePacket packet, Supplier<NetworkEvent.Context> supplier) {
        var context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                ClientPacketHandlers.startDepthPulse(packet.shader, packet.origin, packet.ticks, packet.range)));
        context.setPacketHandled(true);
    }
}
