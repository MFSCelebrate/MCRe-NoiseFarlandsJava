package net.MinecraftTools.terrain.pipeline;

import java.util.concurrent.CompletableFuture;

import net.minecraft.client.gui.screens.worldselection.WorldMainSettingScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldReposition;
import net.minecraft.world.level.levelgen.blending.Blender;


import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.BedrockReposition;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.ChunkKey;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockOverworldFeatures;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNoiseMath;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockWrap;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockRegionView;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockProtoChunk;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockBiomeVolume;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockOverworldBackend;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockTerrain;
import net.MinecraftTools.terrain.pipeline.bedrockgen.nether.NetherBackend;
import net.MinecraftTools.terrain.pipeline.bedrockgen.nether.NetherDecorate;
import net.MinecraftTools.terrain.pipeline.bedrockgen.nether.NetherView;
import net.MinecraftTools.terrain.pipeline.bedrockgen.the_end.EndBackend;
import net.MinecraftTools.terrain.pipeline.bedrockgen.the_end.EndGen;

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
 *
 * <p>偏移缩放：走 WorldReposition 红线——{@code syncConfig} 把 WorldReposition 的缩放/偏移/开关注入
 * {@link BedrockReposition}（主变换 → 气候/密度/洞穴/含水层/矿脉噪声；surface 变换 → 表面噪声，受
 * surfaceNoiseOffset 开关；梯度 Y / 海平面 inverseY → 受 enabledYClampedGradientOffset 开关）；
 * 恒等时全部走原表达式（逐位不变），配置变化（WorldReposition.generation）时失效全部 chunk 级缓存。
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

    // 🔧 2027-01-02：下界/末地后端（Perlite legacy 生成器；同一管线按维度分流）
    private volatile NetherBackend netherBackend;
    private volatile long netherBackendSeed = Long.MIN_VALUE;
    private volatile EndBackend endBackend;
    private volatile long endBackendSeed = Long.MIN_VALUE;

    private NetherBackend netherBackend(final long seed) {
        if (this.netherBackend == null || this.netherBackendSeed != seed) {
            this.netherBackend = new NetherBackend(seed);
            this.netherBackendSeed = seed;
        }
        return this.netherBackend;
    }

    private EndBackend endBackend(final long seed) {
        if (this.endBackend == null || this.endBackendSeed != seed) {
            this.endBackend = new EndBackend(seed);
            this.endBackendSeed = seed;
        }
        return this.endBackend;
    }

    /** 维度判定：0 = 主世界（默认）、1 = 下界（settings key minecraft:nether）、2 = 末地（minecraft:end）。 */
    private static int dimensionOf(final NoiseBasedChunkGenerator generator) {
        return generator.generatorSettings().unwrapKey().map(key -> {
            final Identifier id = key.identifier();
            if ("minecraft".equals(id.getNamespace())) {
                return switch (id.getPath()) {
                    case "nether" -> 1;
                    case "end" -> 2;
                    default -> 0;
                };
            }
            return 0;
        }).orElse(0);
    }

    @Override
    public boolean handlesDimension(final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension) {
        return true; // 主世界/下界/末地全接管（下界/末地 = Perlite 的 legacy 生成器）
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

    /** 🔧 配置签名（缩放/偏移/开关）——变化时失效 backend/features/columnCache（同 seed 重进世界不复用旧地形）。 */
    private volatile String configSignature;
    /** 🔧 廉价变更检测：WorldReposition 代数 + restoreMCBEFarlands + useDArchitectureMathCalculate（每 chunk 调 syncConfig 三次，不能每次拼字符串）。 */
    private volatile int syncedGeneration = -1;
    private volatile boolean syncedRestore;
    private volatile String syncedArchitecture;

    /**
     * 🔧 restoreMCBEFarlands + WorldReposition 偏移缩放：从 config/WorldReposition 同步到 bedrockgen 静态钩子
     * （BedrockWrap / BedrockReposition 静态 volatile；bedrockgen 保持纯 Java 无 MC 依赖）。
     */
    private void syncConfig() {
        final WorldMainSettingScreen.FarLandsConfigData cfg = WorldMainSettingScreen.FarLandsConfigData.activeConfig;
        final boolean restore = cfg != null && cfg.restoreMCBEFarlands;
        final String architecture = cfg == null || cfg.useDArchitectureMathCalculate == null
                ? BedrockNoiseMath.ARCH_JAVA : cfg.useDArchitectureMathCalculate;
        final int generation = WorldReposition.generation();
        if (generation == this.syncedGeneration && restore == this.syncedRestore
                && architecture.equals(this.syncedArchitecture)) {
            return; // 配置未变（refresh 没发生）→ 静态钩子已是当前值，零开销
        }
        this.syncedGeneration = generation;
        this.syncedRestore = restore;
        this.syncedArchitecture = architecture;
        BedrockWrap.restoreMCBEFarlands = restore;
        // 🔧 模拟架构：噪声层算术模式（BedrockNoiseMath.architectureMode；兼容旧 useARMv7 布尔）
        BedrockNoiseMath.useARMv7 = BedrockNoiseMath.ARCH_ARMV7.equals(architecture);
        BedrockNoiseMath.architectureMode = architecture;
        // 🔧 偏移缩放：WorldReposition → BedrockReposition（恒等轴传 null → bedrockgen 走原表达式，逐位不变）
        final boolean surface = WorldReposition.isSurfaceNoiseOffsetEnabled();
        final boolean yGradient = WorldReposition.isYClampedGradientOffsetEnabled();
        final boolean xActive = !WorldReposition.isIdentity(Direction.Axis.X);
        final boolean yActive = !WorldReposition.isIdentity(Direction.Axis.Y);
        final boolean zActive = !WorldReposition.isIdentity(Direction.Axis.Z);
        BedrockReposition.set(
                xActive ? coord -> WorldReposition.reposition(coord, Direction.Axis.X) : null,
                yActive ? coord -> WorldReposition.reposition(coord, Direction.Axis.Y) : null,
                zActive ? coord -> WorldReposition.reposition(coord, Direction.Axis.Z) : null,
                surface && xActive ? coord -> WorldReposition.repositionSurface(coord, Direction.Axis.X) : null,
                surface && zActive ? coord -> WorldReposition.repositionSurface(coord, Direction.Axis.Z) : null,
                yGradient,
                yGradient ? WorldReposition::inverseY : null);
        // 配置变化 → 失效缓存（backend 的 buildCache/cornersCache/biomeSamplesCache/surfaceTileCache 与 features/columnCache 都是按 chunk 键缓存）
        final String signature = WorldReposition.getScale(Direction.Axis.X).toPlainString() + '|' + WorldReposition.getShift(Direction.Axis.X).toPlainString()
                + '|' + WorldReposition.getScale(Direction.Axis.Y).toPlainString() + '|' + WorldReposition.getShift(Direction.Axis.Y).toPlainString()
                + '|' + WorldReposition.getScale(Direction.Axis.Z).toPlainString() + '|' + WorldReposition.getShift(Direction.Axis.Z).toPlainString()
                + '|' + yGradient + '|' + surface + '|' + restore + '|' + architecture;
        if (!signature.equals(this.configSignature)) {
            this.configSignature = signature;
            this.backend = null;
            this.features = null;
            this.netherBackend = null;
            this.endBackend = null;
            this.columnCache.clear();
        }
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
        final int dimension = dimensionOf(generator);
        if (dimension == 2) {
            this.decorateEnd(randomState.seed(), chunk);
            return;
        }
        if (dimension == 1) {
            this.decorateNether(randomState.seed(), chunk);
            return;
        }
        if (dimension != 0) {
            return;
        }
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

    /** 🔧 2027-01-02：末地装饰（Perlite EndGen.Decorate）——5x5 生成 → decorate → 差量写回。 */
    private void decorateEnd(final long worldSeed, final ChunkAccess chunk) {
        final ChunkPos pos = chunk.getPos();
        final long cx = pos.x();
        final long cz = pos.z();
        final EndBackend backend = this.endBackend(worldSeed);
        final EndGen.Column[] cols = new EndGen.Column[EndGen.K_DECORATION_AREA];
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                cols[EndGen.decorationSlot(dx, dz)] = backend.column(cx + dx, cz + dz);
            }
        }
        final EndGen.Column center = cols[EndGen.decorationSlot(0, 0)];
        final int[] before = center.blocks.clone();
        final EndGen.Column out = new EndGen.Column(before);
        EndGen.decorate(worldSeed, cx, cz, cols, out, backend.density());
        writeDiff(chunk, before, out.blocks, EndGen.K_HEIGHT);
    }

    /** 🔧 2027-01-02：下界装饰（Perlite DecorateNether）——5x5 生成 → decorate → 差量写回。 */
    private void decorateNether(final long worldSeed, final ChunkAccess chunk) {
        final ChunkPos pos = chunk.getPos();
        final long cx = pos.x();
        final long cz = pos.z();
        final NetherBackend backend = this.netherBackend(worldSeed);
        final NetherView.Column[] cols =
                new NetherView.Column[NetherView.K_DECORATION_SIDE * NetherView.K_DECORATION_SIDE];
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                cols[NetherView.decorationSlot(dx, dz)] = backend.column(cx + dx, cz + dz);
            }
        }
        final NetherView.Column center = cols[NetherView.decorationSlot(0, 0)];
        final int[] before = center.blocks.clone();
        final NetherView.Column out = new NetherView.Column(before);
        backend.structures().place(cx, cz, out);
        NetherDecorate.decorateNether(worldSeed, cx, cz, cols, out, backend.sources());
        writeDiff(chunk, before, out.blocks, NetherView.K_HEIGHT);
    }

    /** 差量写回（blocks 布局 (x*16 + z)*height + y；y 从 0 起）。 */
    private static void writeDiff(final ChunkAccess chunk, final int[] before, final int[] after, final int height) {
        final ChunkPos pos = chunk.getPos();
        final long minBlockX = pos.getMinBlockX();
        final long minBlockZ = pos.getMinBlockZ();
        final boolean genWrite = !chunk.isGenerationWrite();
        if (genWrite) {
            chunk.beginGenerationWrite();
        }
        try {
            for (int i = 0; i < after.length; i++) {
                final int b = after[i];
                if (b != before[i]) {
                    final int y = i % height;
                    final int col = i / height;
                    final int lx = col / 16;
                    final int lz = col % 16;
                    chunk.setBlockState(BlockPos.of(minBlockX + lx, y, minBlockZ + lz), BedrockBlockStateMapper.stateFor(b), 3);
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
        final long seed = randomState.seed();
        final int dimension = dimensionOf(generator);
        if (dimension == 1) {
            chunk.fillBiomesFromNoise(new BedrockNetherBiomeResolver(this.netherBackend(seed), generator.getBiomeSource()), randomState.sampler());
            return CompletableFuture.completedFuture(chunk);
        }
        if (dimension == 2) {
            chunk.fillBiomesFromNoise(new BedrockEndBiomeResolver(this.endBackend(seed), generator.getBiomeSource()), randomState.sampler());
            return CompletableFuture.completedFuture(chunk);
        }
        final BedrockBiomeResolver resolver = new BedrockBiomeResolver(this.backend(seed), generator.getBiomeSource());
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
        final int dimension = dimensionOf(generator);
        if (dimension == 1) {
            writeBlocks(chunk, this.netherBackend(seed).generate(cx, cz).blocks(), NetherBackend.K_HEIGHT);
            return CompletableFuture.completedFuture(chunk);
        }
        if (dimension == 2) {
            writeBlocks(chunk, this.endBackend(seed).generate(cx, cz).blocks(), EndBackend.K_TERRAIN_HEIGHT);
            return CompletableFuture.completedFuture(chunk);
        }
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

    /** 🔧 2027-01-02：下界/末地方块写回（布局 (x*16 + z)*height + y，y 从 0 起；空气跳过）。 */
    private static void writeBlocks(final ChunkAccess chunk, final int[] blocks, final int height) {
        final ChunkPos pos = chunk.getPos();
        final long minBlockX = pos.getMinBlockX();
        final long minBlockZ = pos.getMinBlockZ();
        final boolean genWrite = !chunk.isGenerationWrite();
        if (genWrite) {
            chunk.beginGenerationWrite();
        }
        try {
            for (int y = 0; y < height; y++) {
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        final int b = blocks[(lx * 16 + lz) * height + y];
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
