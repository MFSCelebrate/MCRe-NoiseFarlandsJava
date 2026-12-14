package net.minecraft.world.level.chunk.storage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.serialization.Lifecycle;
import io.netty.buffer.Unpooled;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.lighting.LayerLightSectionStorage.SectionType;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SparseLightLifecycleTests {
    private static final LevelHeightAccessor HEIGHT = LevelHeightAccessor.create(-16_384, 8_016_384);
    private static PalettedContainerFactory factory;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var biomes = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        var plains = VanillaRegistries.createLookup().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS);
        Registry.register(biomes, Biomes.PLAINS, plains.value());
        factory = PalettedContainerFactory.create(new RegistryAccess.ImmutableRegistryAccess(List.of(biomes)).freeze());
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 134_217_729L, -134_217_729L, 2_147_483_649L})
    void fullLightPayloadRestoresSparseRoofAndItsHalo(final long chunkX) {
        ChunkPos pos = new ChunkPos(chunkX, -chunkX);
        ProtoChunk chunk = createChunk(pos);
        putRoof(chunk, 6400);
        assertTrue(chunk.getWindowMaxY() < 400);

        TestLightEngine server = new TestLightEngine(chunk);
        initialize(server, chunk);
        assertEquals(6401, chunk.getSkyLightSources().getLowestSourceY(8, 8));
        BlockPos underRoof = block(pos, 8, 6398, 8);
        assertEquals(0, server.getLayerListener(LightLayer.SKY).getLightValue(underRoof));

        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        ClientboundLightUpdatePacket received;
        try {
            ClientboundLightUpdatePacket.STREAM_CODEC.encode(buffer, new ClientboundLightUpdatePacket(pos, server, null, null));
            received = ClientboundLightUpdatePacket.STREAM_CODEC.decode(buffer);
        } finally {
            buffer.release();
        }
        assertEquals(pos.x(), received.getX());
        assertEquals(pos.z(), received.getZ());
        var payload = received.getLightData();
        assertTrue(payload.getSkySectionYs().contains(400));
        assertTrue(payload.getSkySectionYs().contains(399) || payload.getEmptySkySectionYs().contains(399));
        assertTrue(payload.getEmptyBlockSectionYs().containsAll(List.of(399, 400, 401)));

        TestLightEngine client = new TestLightEngine(createChunk(pos));
        assertEquals(15, client.getLayerListener(LightLayer.SKY).getLightValue(underRoof));
        applyLayer(client, pos, LightLayer.SKY, payload.getSkySectionYs(), payload.getEmptySkySectionYs(), payload.getSkyUpdates());
        applyLayer(client, pos, LightLayer.BLOCK, payload.getBlockSectionYs(), payload.getEmptyBlockSectionYs(), payload.getBlockUpdates());
        client.setLightEnabled(pos, true);
        client.updateSectionStatus(SectionPos.of(pos, 400), false);
        client.runLightUpdates();
        assertEquals(0, client.getLayerListener(LightLayer.SKY).getLightValue(underRoof));
    }

    @Test
    void initialBlockLightFindsSourcesBeyondIntChunkCoordinates() {
        ChunkPos pos = new ChunkPos(2_147_483_649L, -2_147_483_650L);
        ProtoChunk chunk = createChunk(pos);
        BlockPos lamp = block(pos, 8, 82, 8);
        chunk.setBlockState(lamp, Blocks.GLOWSTONE.defaultBlockState());

        TestLightEngine light = new TestLightEngine(chunk);
        initialize(light, chunk);
        assertEquals(15, light.getLayerListener(LightLayer.BLOCK).getLightValue(lamp));
        assertEquals(14, light.getLayerListener(LightLayer.BLOCK).getLightValue(lamp.above()));
    }

    @Test
    void bandRelightRemovesOldSkySourcesAcrossAGapAndSeedsBlockLight() {
        ChunkPos pos = new ChunkPos(134_217_729, -134_217_729);
        ProtoChunk chunk = createChunk(pos);
        chunk.setBlockState(block(pos, 0, 80, 0), Blocks.STONE.defaultBlockState());
        TestLightEngine light = new TestLightEngine(chunk);
        initialize(light, chunk);
        BlockPos below = block(pos, 8, 82, 8);
        assertEquals(15, light.getLayerListener(LightLayer.SKY).getLightValue(below));

        int roofY = 6_400_000;
        int sectionY = SectionPos.blockToSectionCoord(roofY);
        putRoof(chunk, roofY);
        BlockPos lamp = block(pos, 8, roofY + 2, 8);
        chunk.setBlockState(lamp, Blocks.GLOWSTONE.defaultBlockState());
        chunk.initializeLightSources();
        light.updateBand(chunk, sectionY);

        assertEquals(15, light.getLayerListener(LightLayer.SKY).getLightValue(below));
        light.runLightUpdates();
        assertEquals(0, light.getLayerListener(LightLayer.SKY).getLightValue(below));
        assertEquals(15, light.getLayerListener(LightLayer.SKY).getLightValue(block(pos, 4, roofY + 10, 4)));
        assertEquals(15, light.getLayerListener(LightLayer.BLOCK).getLightValue(lamp));
        assertEquals(14, light.getLayerListener(LightLayer.BLOCK).getLightValue(lamp.above()));
    }

    @Test
    void removingHighRoofFindsLowerRoofAcrossSparseGap() {
        ChunkPos pos = new ChunkPos(0, 0);
        ProtoChunk chunk = createChunk(pos);
        BlockPos low = block(pos, 8, -6400, 8);
        BlockPos high = block(pos, 8, 6_400_000, 8);
        chunk.setBlockState(low, Blocks.STONE.defaultBlockState());
        chunk.setBlockState(high, Blocks.STONE.defaultBlockState());
        chunk.initializeLightSources();
        assertEquals(high.getY() + 1, chunk.getSkyLightSources().getLowestSourceY(8, 8));

        chunk.setBlockState(high, Blocks.AIR.defaultBlockState());
        assertTrue(chunk.getSkyLightSources().update(chunk, 8, high.getY(), 8));
        assertEquals(low.getY() + 1, chunk.getSkyLightSources().getLowestSourceY(8, 8));
    }

    @Test
    void bandRelightPublishesChangedLightInTheNeighboringChunk() {
        ChunkPos pos = new ChunkPos(134_217_729, 0);
        ChunkPos neighborPos = pos.offset(1, 0);
        ProtoChunk chunk = createChunk(pos);
        ProtoChunk neighbor = createChunk(neighborPos);
        TestLightEngine light = new TestLightEngine(Map.of(pos, chunk, neighborPos, neighbor));
        initialize(light, chunk);
        initialize(light, neighbor);

        BlockPos lamp = block(pos, 15, 6400, 8);
        chunk.setBlockState(lamp, Blocks.GLOWSTONE.defaultBlockState());
        chunk.initializeLightSources();
        light.updateBand(chunk, 400);
        Set<SectionPos> published = light.publishBlockLightChanges();

        SectionPos neighborSection = SectionPos.of(neighborPos, 400);
        assertTrue(published.contains(neighborSection));
        assertEquals(14, light.getLayerListener(LightLayer.BLOCK).getLightValue(lamp.east()));
    }

    @Test
    void releasePreservesRequiredHaloAndRemovesItWhenTheLastNeighborEmpties() {
        ChunkPos pos = new ChunkPos(0, 0);
        TestLightEngine light = new TestLightEngine(createChunk(pos));
        SectionPos lower = SectionPos.of(pos, -400);
        SectionPos upper = lower.offset(0, 1, 0);
        light.updateSectionStatus(lower, false);
        light.updateSectionStatus(upper, false);
        light.runLightUpdates();

        light.clearSectionLightData(lower);
        light.runLightUpdates();
        for (LightLayer layer : LightLayer.values()) {
            assertEquals(SectionType.LIGHT_ONLY, light.getDebugSectionType(layer, lower));
            assertNotNull(light.getLayerListener(layer).getDataLayerData(lower));
            assertNull(light.getLayerListener(layer).getDataLayerData(lower.offset(0, -1, 0)));
        }

        light.clearColumnLightData(pos);
        light.runLightUpdates();
        for (LightLayer layer : LightLayer.values()) {
            assertEquals(SectionType.EMPTY, light.getDebugSectionType(layer, lower));
            assertTrue(light.getColumnData(layer, pos, true).isEmpty());
        }
    }

    @Test
    void nbtRoundTripKeepsWideSectionYAndLightOnlyRecords() {
        ChunkPos pos = new ChunkPos(-134_217_729, 134_217_729);
        ProtoChunk chunk = createChunk(pos);
        chunk.setBlockState(block(pos, 8, 6400, 8), Blocks.STONE.defaultBlockState());
        TestLightEngine light = new TestLightEngine(chunk);
        light.updateSectionStatus(SectionPos.of(pos, 400), false);
        light.queueSectionData(LightLayer.SKY, SectionPos.of(pos, 399), new DataLayer());
        light.queueSectionData(LightLayer.BLOCK, SectionPos.of(pos, 399), new DataLayer(7));
        light.queueSectionData(LightLayer.SKY, SectionPos.of(pos, -400), new DataLayer(3));
        light.runLightUpdates();

        SerializableChunkData saved = new SerializableChunkData(
            factory, pos, HEIGHT.getMinSectionY(), 0L, 0L, ChunkStatus.LIGHT, null, null, UpgradeData.EMPTY, null, Map.of(),
            new ChunkAccess.PackedTicks(List.of(), List.of()), chunk.getPostProcessing(), true, SerializableChunkData.copySections(chunk, light),
            List.of(), List.of(), new CompoundTag()
        );
        CompoundTag nbt = saved.write();
        CompoundTag legacyLight = new CompoundTag();
        legacyLight.putByte("Y", (byte)-12);
        legacyLight.putByteArray("SkyLight", new DataLayer(5).getData());
        ((ListTag)nbt.get("sections")).add(legacyLight);
        SerializableChunkData loaded = SerializableChunkData.parse(HEIGHT, factory, nbt);
        assertNotNull(loaded);
        assertTrue(loaded.lightCorrect());
        var sections = loaded.sectionData().stream().collect(Collectors.toMap(SerializableChunkData.SectionData::y, entry -> entry));
        assertEquals(Blocks.STONE.defaultBlockState(), sections.get(400).chunkSection().getBlockState(8, 0, 8));
        assertNull(sections.get(399).chunkSection());
        assertEquals(7, sections.get(399).blockLight().get(0, 0, 0));
        assertEquals(0, sections.get(399).skyLight().get(0, 0, 0));
        assertNull(sections.get(-400).chunkSection());
        assertEquals(3, sections.get(-400).skyLight().get(0, 0, 0));
        assertEquals(5, sections.get(-12).skyLight().get(0, 0, 0));

        nbt.remove("MCReLightDataVersion");
        SerializableChunkData legacy = SerializableChunkData.parse(HEIGHT, factory, nbt);
        assertNotNull(legacy);
        assertFalse(legacy.lightCorrect());
    }

    private static ProtoChunk createChunk(final ChunkPos pos) {
        ProtoChunk chunk = new ProtoChunk(pos, UpgradeData.EMPTY, HEIGHT, factory, null);
        chunk.buildWindow(-4, 29);
        return chunk;
    }

    private static void initialize(final TestLightEngine engine, final ProtoChunk chunk) {
        chunk.initializeLightSources();
        chunk.windowedAllSections().forEach((y, section) -> {
            if (!section.hasOnlyAir()) {
                engine.updateSectionStatus(SectionPos.of(chunk.getPos(), y), false);
            }
        });
        engine.propagateLightSources(chunk.getPos());
        engine.runLightUpdates();
    }

    private static void putRoof(final ProtoChunk chunk, final int y) {
        BlockState stone = Blocks.STONE.defaultBlockState();
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                chunk.setBlockState(block(chunk.getPos(), x, y, z), stone);
            }
        }
    }

    private static BlockPos block(final ChunkPos pos, final int x, final int y, final int z) {
        return SectionPos.of(pos, 0).origin().offsetExact(x, y, z);
    }

    private static void applyLayer(
        final LevelLightEngine light, final ChunkPos pos, final LightLayer layer,
        final List<Integer> ys, final List<Integer> emptyYs, final List<byte[]> updates
    ) {
        for (int i = 0; i < ys.size(); i++) {
            light.queueSectionData(layer, SectionPos.of(pos, ys.get(i)), new DataLayer(updates.get(i)));
        }
        for (int y : emptyYs) {
            light.queueSectionData(layer, SectionPos.of(pos, y), new DataLayer());
        }
    }

    private static final class TestLightEngine extends LevelLightEngine {
        private TestLightEngine(final ChunkAccess chunk) {
            this(Map.of(chunk.getPos(), chunk));
        }

        private TestLightEngine(final Map<ChunkPos, ChunkAccess> chunks) {
            super(new LightChunkGetter() {
                @Override
                public LightChunk getChunkForLighting(final int x, final int z) {
                    return this.getChunkForLighting(new ChunkPos(x, z));
                }

                @Override
                public LightChunk getChunkForLighting(final ChunkPos pos) {
                    return chunks.get(pos);
                }

                @Override
                public BlockGetter getLevel() {
                    return EmptyBlockGetter.INSTANCE;
                }
            }, true, true);
        }

        void updateBand(final ChunkAccess chunk, final int sectionY) {
            this.updateGeneratedSectionLight(chunk, sectionY, sectionY);
        }

        Set<SectionPos> publishBlockLightChanges() {
            Set<SectionPos> published = new HashSet<>();
            this.runLightUpdates((layer, section) -> {
                if (layer == LightLayer.BLOCK) {
                    published.add(section);
                }
            });
            return published;
        }
    }
}
