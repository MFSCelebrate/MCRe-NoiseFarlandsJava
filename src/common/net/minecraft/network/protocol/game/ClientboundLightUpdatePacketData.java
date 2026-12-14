package net.minecraft.network.protocol.game;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import io.netty.buffer.ByteBuf;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.SectionPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.jspecify.annotations.Nullable;

/**
 * ClientboundLightUpdatePacketData — 光照增量数据（MCRe NoiseFarlands P4b 版）
 *
 * <p>🔧 相对原版核心改动：wire 格式从「BitSet mask + 隐式 getMinLightSection()+index」
 * 改为「绝对 sectionY 直编」——超高世界光照窗口锚定 -1.34 亿，隐式索引全错位且
 * BitSet 差值溢出。现在每层为：
 * <pre>
 *   VarInt dataCount
 *   for each: VarInt sectionY + byte[2048]
 *   VarInt emptyCount
 *   for each: VarInt sectionY            （空层只发 sectionY，不发 2048 字节）
 * </pre>
 * 服务端/客户端同源码整包改造，无协议兼容负担。
 */
public class ClientboundLightUpdatePacketData {
    private static final StreamCodec<ByteBuf, byte[]> DATA_LAYER_STREAM_CODEC = ByteBufCodecs.byteArray(2048);
    /** 有数据的绝对 sectionY 列表（与 skyUpdates 对齐） */
    private final List<Integer> skySectionYs;
    private final List<Integer> blockSectionYs;
    /** 空数据的绝对 sectionY 列表 */
    private final List<Integer> emptySkySectionYs;
    private final List<Integer> emptyBlockSectionYs;
    private final List<byte[]> skyUpdates;
    private final List<byte[]> blockUpdates;

    public ClientboundLightUpdatePacketData(
        final ChunkPos chunkPos,
        final LevelLightEngine lightEngine,
        final @Nullable LongOpenHashSet skyChangedSections,
        final @Nullable LongOpenHashSet blockChangedSections
    ) {
        this.skySectionYs = new ArrayList<>();
        this.blockSectionYs = new ArrayList<>();
        this.emptySkySectionYs = new ArrayList<>();
        this.emptyBlockSectionYs = new ArrayList<>();
        this.skyUpdates = new ArrayList<>();
        this.blockUpdates = new ArrayList<>();

        collectLayer(chunkPos, lightEngine, LightLayer.SKY, skyChangedSections, this.skySectionYs, this.emptySkySectionYs, this.skyUpdates);
        collectLayer(chunkPos, lightEngine, LightLayer.BLOCK, blockChangedSections, this.blockSectionYs, this.emptyBlockSectionYs, this.blockUpdates);
    }

    private static void collectLayer(
        final ChunkPos chunkPos, final LevelLightEngine lightEngine, final LightLayer layer, final @Nullable LongOpenHashSet changedSections,
        final List<Integer> dataSections, final List<Integer> emptySections, final List<byte[]> updates
    ) {
        if (changedSections == null) {
            // 全量包发送这一列已发布的所有层，包括没有地形但参与相邻 section 光照的层。
            Map<Integer, DataLayer> layers = lightEngine.getColumnData(layer, chunkPos, false);
            layers.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> prepareSectionData(entry.getKey(), entry.getValue(), dataSections, emptySections, updates));
        } else {
            var listener = lightEngine.getLayerListener(layer);
            for (long y : changedSections) {
                int sectionY = (int)y;
                prepareSectionData(sectionY, listener.getDataLayerData(SectionPos.of(chunkPos, sectionY)), dataSections, emptySections, updates);
            }
        }
    }

    public ClientboundLightUpdatePacketData(final FriendlyByteBuf input) {
        this.skySectionYs = new ArrayList<>();
        this.blockSectionYs = new ArrayList<>();
        this.emptySkySectionYs = new ArrayList<>();
        this.emptyBlockSectionYs = new ArrayList<>();
        this.skyUpdates = new ArrayList<>();
        this.blockUpdates = new ArrayList<>();

        readLayer(input, this.skySectionYs, this.emptySkySectionYs, this.skyUpdates);
        readLayer(input, this.blockSectionYs, this.emptyBlockSectionYs, this.blockUpdates);
    }

    private static void readLayer(
        final FriendlyByteBuf input,
        final List<Integer> dataSections,
        final List<Integer> emptySections,
        final List<byte[]> updates
    ) {
        int dataCount = input.readVarInt();
        for (int i = 0; i < dataCount; i++) {
            dataSections.add(input.readVarInt());
            updates.add(DATA_LAYER_STREAM_CODEC.decode(input));
        }
        int emptyCount = input.readVarInt();
        for (int i = 0; i < emptyCount; i++) {
            emptySections.add(input.readVarInt());
        }
    }

    public void write(final FriendlyByteBuf output) {
        writeLayer(output, this.skySectionYs, this.emptySkySectionYs, this.skyUpdates);
        writeLayer(output, this.blockSectionYs, this.emptyBlockSectionYs, this.blockUpdates);
    }

    private static void writeLayer(
        final FriendlyByteBuf output,
        final List<Integer> dataSections,
        final List<Integer> emptySections,
        final List<byte[]> updates
    ) {
        output.writeVarInt(dataSections.size());
        for (int i = 0; i < dataSections.size(); i++) {
            output.writeVarInt(dataSections.get(i));
            DATA_LAYER_STREAM_CODEC.encode(output, updates.get(i));
        }
        output.writeVarInt(emptySections.size());
        for (int sectionY : emptySections) {
            output.writeVarInt(sectionY);
        }
    }

    private static void prepareSectionData(
        final int sectionY,
        final @Nullable DataLayer data,
        final List<Integer> dataSections,
        final List<Integer> emptySections,
        final List<byte[]> updates
    ) {
        if (data != null) {
            if (data.isEmpty()) {
                emptySections.add(sectionY);
            } else {
                dataSections.add(sectionY);
                updates.add(data.copy().getData());
            }
        }
    }

    public List<Integer> getSkySectionYs() {
        return this.skySectionYs;
    }

    public List<Integer> getBlockSectionYs() {
        return this.blockSectionYs;
    }

    public List<Integer> getEmptySkySectionYs() {
        return this.emptySkySectionYs;
    }

    public List<Integer> getEmptyBlockSectionYs() {
        return this.emptyBlockSectionYs;
    }

    public List<byte[]> getSkyUpdates() {
        return this.skyUpdates;
    }

    public List<byte[]> getBlockUpdates() {
        return this.blockUpdates;
    }
}
