package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.serialization.Lifecycle;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.shorts.ShortOpenHashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import org.junit.jupiter.api.Test;

class SectionBlockUpdateTests {
    private static final long ABOVE_INT = 1L << 31;
    private static final long BELOW_INT = -ABOVE_INT - 16;

    @Test
    void batchPacketPreservesBlockPositionsAndStates() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var biomes = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        var plains = VanillaRegistries.createLookup().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS);
        Registry.register(biomes, Biomes.PLAINS, plains.value());
        var factory = PalettedContainerFactory.create(new RegistryAccess.ImmutableRegistryAccess(List.of(biomes)).freeze());
        LevelChunkSection section = new LevelChunkSection(factory);
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState stone = Blocks.STONE.defaultBlockState();
        section.setBlockState(15, 4, 0, stone);

        for (long[] origin : new long[][]{{0, 0}, {ABOVE_INT, 0}, {BELOW_INT, 0}, {0, ABOVE_INT}, {0, BELOW_INT}, {ABOVE_INT, BELOW_INT}}) {
            BlockPos broken = BlockPos.of(origin[0], 65, origin[1] + 15);
            BlockPos other = BlockPos.of(origin[0] + 15, 68, origin[1]);
            var changes = new ShortOpenHashSet(new short[]{SectionPos.sectionRelativePos(broken), SectionPos.sectionRelativePos(other)});
            var packet = new ClientboundSectionBlocksUpdatePacket(SectionPos.of(broken), changes, section);
            var buffer = new FriendlyByteBuf(Unpooled.buffer());
            try {
                ClientboundSectionBlocksUpdatePacket.STREAM_CODEC.encode(buffer, packet);
                var decoded = ClientboundSectionBlocksUpdatePacket.STREAM_CODEC.decode(buffer);
                Map<BlockPos, BlockState> updates = new HashMap<>();
                decoded.runUpdates((pos, state) -> updates.put(pos.immutable(), state));
                assertEquals(Map.of(broken, air, other, stone), updates, broken::toString);
            } finally {
                buffer.release();
            }
        }
    }

    @Test
    void blockUpdateDirtiesTouchingRenderSectionsAtWideCoordinates() {
        for (long[] origin : new long[][]{{0, 0}, {ABOVE_INT, BELOW_INT}, {BELOW_INT, ABOVE_INT}}) {
            BlockPos block = BlockPos.of(origin[0], 64, origin[1]);
            SectionPos center = SectionPos.of(block);
            var tracker = new SectionUpdateTracker(3, 5, 2);
            tracker.repositionCamera(center);
            var touching = List.of(
                center, center.offset(-1, 0, 0), center.offset(0, -1, 0), center.offset(0, 0, -1),
                center.offset(-1, -1, 0), center.offset(-1, 0, -1), center.offset(0, -1, -1), center.offset(-1, -1, -1)
            );
            var unrelated = tracker.getDirtyState(center.offset(1, 0, 0));
            unrelated.setNotDirty();
            for (SectionPos section : touching) {
                tracker.getDirtyState(section).setNotDirty();
            }

            for (boolean playerChanged : new boolean[]{false, true}) {
                tracker.setDirty(block, playerChanged);
                for (SectionPos section : touching) {
                    var state = tracker.getDirtyState(section);
                    assertTrue(state.isDirty(), section::toString);
                    assertEquals(playerChanged, state.isDirtyFromPlayer(), section::toString);
                    state.setNotDirty();
                }
                assertFalse(unrelated.isDirty());
            }
        }
    }
}
