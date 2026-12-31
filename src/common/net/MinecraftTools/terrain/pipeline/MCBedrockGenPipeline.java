package net.MinecraftTools.terrain.pipeline;

import java.util.concurrent.CompletableFuture;

import net.minecraft.client.gui.screens.worldselection.WorldMainSettingScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;


import net.MinecraftTools.terrain.pipeline.bedrockgen.ChunkKey;
import net.MinecraftTools.terrain.pipeline.bedrockgen.feature.BedrockOverworldFeatures;
import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockWrap;
import net.MinecraftTools.terrain.pipeline.bedrockgen.feature.BedrockRegionView;
import net.MinecraftTools.terrain.pipeline.bedrockgen.fill.BedrockProtoChunk;
import net.MinecraftTools.terrain.pipeline.bedrockgen.terrain.BedrockBiomeVolume;
import net.MinecraftTools.terrain.pipeline.bedrockgen.terrain.BedrockOverworldBackend;
import net.MinecraftTools.terrain.pipeline.bedrockgen.terrain.BedrockTerrain;

/**
 * 🔧 MCRe 地形管线：<b>MCBedrockGenPipeline</b>（Bedrock-Edition 风格）——Perlite 逐位移植的
 * 基岩版主世界生成器（bedrockgen 包：Random/Noise/Terrain/Biome/Fill/Surface/Carvers/Spawn/
 * Feature/Decorate，与 Perlite C++ 逐位一致）。
 *
 * <p>接入：fillNoise → {@link BedrockOverworldBackend#build(int, int)}（Biomes → Surfaces →
 * Aquifer → NoiseChunk → fill → surface → carvers 全链）→ 写 ChunkAccess 方块（id 经
 * {@link BedrockBlockStateMapper} 映射 BlockState）。takesOverSurface/Carvers = true（Build 已含
 * 表面与雕刻）。fillBiomes 暂委托原版（biome 接管为后续项）。
 *
 * <p>坐标域：Bedrock 生成器是 int 域（chunkX/chunkZ int）——宽坐标按 Bedrock 语义截断（int 域
 * wrap），与基岩版边境之地语义一致。
 */
public final class MCBedrockGenPipeline implements TerrainPipeline {

    public static final MCBedrockGenPipeline INSTANCE = new MCBedrockGenPipeline();

    private volatile BedrockOverworldBackend backend;
    private volatile long backendSeed = Long.MIN_VALUE;

    private MCBedrockGenPipeline() {
    }

    private BedrockOverworldBackend backend(final long seed) {
        if (this.backend == null || this.backendSeed != seed) {
            this.backend = new BedrockOverworldBackend(seed);
            this.backendSeed = seed;
        }
        return this.backend;
    }

    // 🔧 性能：features 实例缓存（规则表 49 条构造一次；sources 已 ConcurrentHashMap 并发安全）
    private volatile BedrockOverworldFeatures features;
    private volatile long featuresSeed = Long.MIN_VALUE;

    private BedrockOverworldFeatures features(final long seed) {
        if (this.features == null || this.featuresSeed != seed) {
            this.features = new BedrockOverworldFeatures(seed);
            this.featuresSeed = seed;
        }
        return this.features;
    }

    /** 🔧 restoreMCBEFarlands：从 config 同步开关到 bedrockgen（BedrockWrap 静态 volatile；bedrockgen 保持纯 Java 无 MC 依赖）。 */
    private static void syncConfig() {
        final WorldMainSettingScreen.FarLandsConfigData cfg = WorldMainSettingScreen.FarLandsConfigData.activeConfig;
        BedrockWrap.restoreMCBEFarlands = cfg != null && cfg.restoreMCBEFarlands;
    }

    @Override
    public String id() {
        return "Bedrock-Edition";
    }

    @Override
    public String displayName() {
        return "MC Bedrock Gen（Perlite 逐位移植）";
    }

    @Override
    public boolean takesOverSurface() {
        return true;
    }

    @Override
    public boolean takesOverCarvers() {
        return true;
    }

    @Override
    public boolean takesOverDecorate() {
        return true;
    }

    /** 阶段 5：Decorate 接管——5x5 Build 转 Column → BedrockOverworldFeatures.decorate → 写回 chunk。 */
    @Override
    public void applyDecorate(
        final NoiseBasedChunkGenerator generator,
        final WorldGenRegion region,
        final long seed,
        final RandomState randomState,
        final StructureManager structureManager,
        final ChunkAccess chunk
    ) {
        syncConfig();
        final ChunkPos pos = chunk.getPos();
        final long cx = pos.x();
        final long cz = pos.z();
        final long worldSeed = randomState.seed();
        final BedrockOverworldBackend backend = this.backend(worldSeed);
        final BedrockRegionView.Column[] cols = new BedrockRegionView.Column[25];
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                cols[(dz + 2) * 5 + (dx + 2)] = this.columnOf(backend.build(cx + dx, cz + dz), cx + dx, cz + dz);
            }
        }
        final BedrockRegionView.Column out = copyOf(cols[12]);
        this.features(worldSeed).decorate(cx, cz, cols, out);
        final long minBlockX = pos.getMinBlockX();
        final long minBlockZ = pos.getMinBlockZ();
        final boolean genWrite = !chunk.isGenerationWrite();
        if (genWrite) {
            chunk.beginGenerationWrite();
        }
        try {
            // 🔧 性能：差异写——只写 decorate 改动的方块（out vs cols[12] 的 Build 结果），
            // 不再全量 98304 遍历 setBlockState（decorate 改动通常只有几百个方块）
            final int[] midBlocks = cols[12].blocks;
            for (int i = 0; i < out.blocks.length; i++) {
                final int b = out.blocks[i];
                if (b != midBlocks[i]) {
                    final int y = i / 256 - 64;
                    final int col = i % 256;
                    chunk.setBlockState(BlockPos.of(minBlockX + (col & 15), y, minBlockZ + (col >> 4)), BedrockBlockStateMapper.stateFor(b), 3);
                }
            }
        } finally {
            if (genWrite) {
                chunk.endGenerationWrite();
            }
        }
    }

    // 🔧 性能：Column 缓存（applyDecorate 的 5x5 toColumn 拷贝 → 缓存复用；只读，decorate 写 out 副本）
    private final java.util.Map<ChunkKey, BedrockRegionView.Column> columnCache = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int COLUMN_CACHE_LIMIT = 256;

    private BedrockRegionView.Column columnOf(final BedrockOverworldBackend.Built built, final long cx, final long cz) {
        final ChunkKey key = new ChunkKey(cx, cz);
        final BedrockRegionView.Column cached = this.columnCache.get(key);
        if (cached != null) {
            return cached;
        }
        final BedrockRegionView.Column col = toColumn(built);
        this.columnCache.put(key, col);
        if (this.columnCache.size() > COLUMN_CACHE_LIMIT) {
            this.columnCache.clear();
        }
        return col;
    }

    /** Built → BedrockRegionView.Column（blocks + blockBiomes + netBiomes，照 diag_decorate 的转换）。 */
    private static BedrockRegionView.Column toColumn(final BedrockOverworldBackend.Built built) {
        final BedrockProtoChunk proto = built.blocks();
        final BedrockBiomeVolume biomes = built.biomes();
        final BedrockRegionView.Column col = new BedrockRegionView.Column();
        System.arraycopy(proto.blocks, 0, col.blocks, 0, proto.blocks.length);
        for (int section = 0; section < 24; section++) {
            final int bottom = -64 + section * 16;
            final byte[] ids = biomes.mixedAt(bottom);
            if (ids != null) {
                for (int i = 0; i < 4096; i++) {
                    col.blockBiomes[section * 4096 + i] = ids[i] & 0xFF;
                }
            } else {
                final int id = biomes.idAt(0, bottom, 0);
                for (int i = 0; i < 4096; i++) {
                    col.blockBiomes[section * 4096 + i] = id;
                }
            }
            col.hasBlockBiomes = true;
        }
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                final int top = Math.max(proto.tops[(z << 4) | x], BedrockTerrain.K_SEA_LEVEL);
                col.netBiomes[x * 16 + z] = biomes.idAt(x, top, z);
            }
        }
        return col;
    }

    private static BedrockRegionView.Column copyOf(final BedrockRegionView.Column src) {
        final BedrockRegionView.Column col = new BedrockRegionView.Column();
        System.arraycopy(src.blocks, 0, col.blocks, 0, src.blocks.length);
        System.arraycopy(src.blockBiomes, 0, col.blockBiomes, 0, src.blockBiomes.length);
        System.arraycopy(src.netBiomes, 0, col.netBiomes, 0, src.netBiomes.length);
        col.hasBlockBiomes = src.hasBlockBiomes;
        return col;
    }

    @Override
    public CompletableFuture<ChunkAccess> fillBiomes(
        final NoiseBasedChunkGenerator generator,
        final RandomState randomState,
        final Blender blender,
        final StructureManager structureManager,
        final ChunkAccess chunk
    ) {
        // 🔧 阶段 5：BiomeVolume 接管（Perlite 的 BiomeTree 群系）——fillBiomesFromNoise 按 quart 查 resolver
        syncConfig();
        final BedrockBiomeResolver resolver = new BedrockBiomeResolver(this.backend(randomState.seed()), generator.getBiomeSource());
        chunk.fillBiomesFromNoise(resolver, randomState.sampler());
        return CompletableFuture.completedFuture(chunk);
    }

    @Override
    public CompletableFuture<ChunkAccess> fillNoise(
        final NoiseBasedChunkGenerator generator,
        final Blender blender,
        final RandomState randomState,
        final StructureManager structureManager,
        final ChunkAccess chunk
    ) {
        syncConfig();
        final long seed = randomState.seed();
        final ChunkPos pos = chunk.getPos();
        final long cx = pos.x();
        final long cz = pos.z();
        final BedrockOverworldBackend.Built built = this.backend(seed).build(cx, cz);
        final BedrockProtoChunk proto = built.blocks();
        final long minBlockX = pos.getMinBlockX();
        final long minBlockZ = pos.getMinBlockZ();
        final boolean genWrite = !chunk.isGenerationWrite();
        if (genWrite) {
            chunk.beginGenerationWrite();
        }
        try {
            for (int y = -64; y < 320; y++) {
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        final int b = proto.get(lx, y, lz);
                        if (b != 0) {
                            chunk.setBlockState(BlockPos.of(minBlockX + lx, y, minBlockZ + lz), BedrockBlockStateMapper.stateFor(b), 3);
                        }
                    }
                }
            }
        } finally {
            if (genWrite) {
                chunk.endGenerationWrite();
            }
        }
        return CompletableFuture.completedFuture(chunk);
    }

    @Override
    public void buildSurface(
        final NoiseBasedChunkGenerator generator,
        final WorldGenRegion region,
        final StructureManager structureManager,
        final RandomState randomState,
        final ChunkAccess chunk
    ) {
        // Build 已含 surface（takesOverSurface = true）
    }

    @Override
    public void applyCarvers(
        final NoiseBasedChunkGenerator generator,
        final WorldGenRegion region,
        final long seed,
        final RandomState randomState,
        final BiomeManager biomeManager,
        final StructureManager structureManager,
        final ChunkAccess chunk
    ) {
        // Build 已含 carvers（takesOverCarvers = true）
    }
}
