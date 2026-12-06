package net.minecraft.network.protocol.game;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;

public class ClientboundSetChunkCacheCenterPacket implements Packet<ClientGamePacketListener> {
    public static final StreamCodec<FriendlyByteBuf, ClientboundSetChunkCacheCenterPacket> STREAM_CODEC = Packet.codec(
        ClientboundSetChunkCacheCenterPacket::write, ClientboundSetChunkCacheCenterPacket::new
    );
    // 🔧 256bit 坐标链：区块坐标用 long（int 版在超 ±2^31 区块时截断 ⇒ 客户端视图中心错位）
    private final long x;
    private final long z;

    public ClientboundSetChunkCacheCenterPacket(final long x, final long z) {
        this.x = x;
        this.z = z;
    }

    private ClientboundSetChunkCacheCenterPacket(final FriendlyByteBuf input) {
        // 🔧 协议变更：VarInt → long（区块坐标可超 int 范围）
        this.x = input.readLong();
        this.z = input.readLong();
    }

    private void write(final FriendlyByteBuf output) {
        output.writeLong(this.x);
        output.writeLong(this.z);
    }

    @Override
    public PacketType<ClientboundSetChunkCacheCenterPacket> type() {
        return GamePacketTypes.CLIENTBOUND_SET_CHUNK_CACHE_CENTER;
    }

    public void handle(final ClientGamePacketListener listener) {
        listener.handleSetChunkCacheCenter(this);
    }

    public long getX() {
        return this.x;
    }

    public long getZ() {
        return this.z;
    }
}