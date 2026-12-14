package net.minecraft.network.protocol.game;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.jspecify.annotations.Nullable;

public class ClientboundLightUpdatePacket implements Packet<ClientGamePacketListener> {
    public static final StreamCodec<FriendlyByteBuf, ClientboundLightUpdatePacket> STREAM_CODEC = Packet.codec(
        ClientboundLightUpdatePacket::write, ClientboundLightUpdatePacket::new
    );
    private final long x;
    private final long z;
    private final ClientboundLightUpdatePacketData lightData;

    public ClientboundLightUpdatePacket(
        final ChunkPos pos,
        final LevelLightEngine lightEngine,
        final @Nullable LongOpenHashSet skyChangedLightSections,
        final @Nullable LongOpenHashSet blockChangedLightSections
    ) {
        this.x = pos.x();
        this.z = pos.z();
        this.lightData = new ClientboundLightUpdatePacketData(
            pos, lightEngine, skyChangedLightSections, blockChangedLightSections
        );
    }

    private ClientboundLightUpdatePacket(final FriendlyByteBuf input) {
        this.x = input.readVarLong();
        this.z = input.readVarLong();
        this.lightData = new ClientboundLightUpdatePacketData(input);
    }

    private void write(final FriendlyByteBuf output) {
        output.writeVarLong(this.x);
        output.writeVarLong(this.z);
        this.lightData.write(output);
    }

    @Override
    public PacketType<ClientboundLightUpdatePacket> type() {
        return GamePacketTypes.CLIENTBOUND_LIGHT_UPDATE;
    }

    public void handle(final ClientGamePacketListener listener) {
        listener.handleLightUpdatePacket(this);
    }

    public long getX() {
        return this.x;
    }

    public long getZ() {
        return this.z;
    }

    public ClientboundLightUpdatePacketData getLightData() {
        return this.lightData;
    }
}
