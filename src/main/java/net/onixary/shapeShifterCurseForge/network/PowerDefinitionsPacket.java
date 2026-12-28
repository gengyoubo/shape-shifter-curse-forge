package net.onixary.shapeShifterCurseForge.network;

import com.mojang.logging.LogUtils;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;
import net.onixary.shapeShifterCurseForge.power.FormPowerRegistry;
import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;

/**
 * One slice of the server's compressed power data. Datapacks only exist on the server, but movement,
 * vision and rendering powers are evaluated by the client, which needs the definitions as well.
 */
public record PowerDefinitionsPacket(int index, int count, byte[] data) {
    /** A clientbound custom payload may not exceed 1 MiB. */
    private static final int SLICE_SIZE = 512 * 1024;
    private static final int MAX_SLICES = 64;
    private static final Logger LOGGER = LogUtils.getLogger();
    /** Slices received so far; only touched on the client's main thread. */
    private static final ByteArrayOutputStream RECEIVED = new ByteArrayOutputStream();
    private static int expected;

    public static void encode(PowerDefinitionsPacket packet, FriendlyByteBuf buffer) {
        buffer.writeVarInt(packet.index);
        buffer.writeVarInt(packet.count);
        buffer.writeByteArray(packet.data);
    }

    public static PowerDefinitionsPacket decode(FriendlyByteBuf buffer) {
        int index = buffer.readVarInt();
        int count = buffer.readVarInt();
        if (count < 1 || count > MAX_SLICES || index < 0 || index >= count) {
            throw new IllegalArgumentException("Invalid power definition slice " + index + "/" + count);
        }
        return new PowerDefinitionsPacket(index, count, buffer.readByteArray(SLICE_SIZE));
    }

    public static void handle(PowerDefinitionsPacket packet, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> receive(packet));
        context.setPacketHandled(true);
    }

    public static List<PowerDefinitionsPacket> split(byte[] payload) {
        int count = Math.max(1, (payload.length + SLICE_SIZE - 1) / SLICE_SIZE);
        if (count > MAX_SLICES) throw new IllegalStateException("Power data is too large: " + payload.length + " bytes");
        List<PowerDefinitionsPacket> packets = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            packets.add(new PowerDefinitionsPacket(i, count, Arrays.copyOfRange(payload,
                    i * SLICE_SIZE, Math.min(payload.length, (i + 1) * SLICE_SIZE))));
        }
        return packets;
    }

    public static void sendTo(Iterable<ServerPlayer> players) {
        List<PowerDefinitionsPacket> packets = null;
        for (ServerPlayer player : players) {
            // The host of an integrated server already shares these definitions with its client.
            if (player.connection.connection.isMemoryConnection()) continue;
            if (packets == null) packets = split(FormPowerRegistry.networkPayload());
            for (PowerDefinitionsPacket packet : packets) {
                ModNetwork.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
            }
        }
    }

    /** Applies the data once its last slice has arrived. */
    public static void receive(PowerDefinitionsPacket packet) {
        if (packet.index == 0) {
            RECEIVED.reset();
            expected = 0;
        }
        if (packet.index != expected) return;
        expected++;
        RECEIVED.writeBytes(packet.data);
        if (expected < packet.count) return;
        byte[] payload = RECEIVED.toByteArray();
        RECEIVED.reset();
        try {
            FormPowerRegistry.applyNetworkPayload(payload);
        } catch (IOException | RuntimeException exception) {
            LOGGER.error("Could not read the server's power definitions", exception);
        }
    }
}
