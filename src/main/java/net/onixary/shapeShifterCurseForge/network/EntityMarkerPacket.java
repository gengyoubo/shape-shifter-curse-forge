package net.onixary.shapeShifterCurseForge.network;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;
import net.onixary.shapeShifterCurseForge.client.ClientPacketHandlers;

import java.util.UUID;
import java.util.function.Supplier;

/** Marks one entity for the receiving player; bit n of the mask stands for marker slot n + 1. */
public record EntityMarkerPacket(UUID target, int slotMask, int ticks) {
    public static void encode(EntityMarkerPacket packet, FriendlyByteBuf buffer) {
        buffer.writeUUID(packet.target);
        buffer.writeShort(packet.slotMask);
        buffer.writeVarInt(packet.ticks);
    }

    public static EntityMarkerPacket decode(FriendlyByteBuf buffer) {
        return new EntityMarkerPacket(buffer.readUUID(), buffer.readUnsignedShort(), buffer.readVarInt());
    }

    public static void handle(EntityMarkerPacket packet, Supplier<NetworkEvent.Context> supplier) {
        var context = supplier.get();
        context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () ->
                ClientPacketHandlers.markEntity(packet.target, packet.slotMask, packet.ticks)));
        context.setPacketHandled(true);
    }
}
