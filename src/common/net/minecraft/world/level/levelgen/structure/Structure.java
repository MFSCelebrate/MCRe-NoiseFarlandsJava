package net.minecraft.world.level.levelgen.structure;

import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.mojang.serialization.codecs.RecordCodecBuilder.Instance;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.QuartPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.RegistryCodecs;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryFileCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.util.profiling.jfr.JvmProfiler;
import net.minecraft.util.profiling.jfr.callback.ProfiledDuration;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.pieces.StructurePiecesBuilder;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

public abstract class Structure {
    /** 🔧 256bit 坐标链：已就「结构超出 int 坐标域」告警过一次（避免刷屏）。 */
    private static final java.util.concurrent.atomic.AtomicBoolean WARNED_OUT_OF_INT_RANGE = new java.util.concurrent.atomic.AtomicBoolean();

    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();
    public static final Codec<Structure> DIRECT_CODEC = BuiltInRegistries.STRUCTURE_TYPE.byNameCodec().dispatch(Structure::type, StructureType::codec);
    public static final Codec<Holder<Structure>> CODEC = RegistryFileCodec.create(Registries.STRUCTURE, DIRECT_CODEC);
    protected final Structure.StructureSettings settings;

    public static <S extends Structure> RecordCodecBuilder<S, Structure.StructureSettings> settingsCodec(final Instance<S> i) {
        return Structure.StructureSettings.CODEC.forGetter(e -> e.settings);
    }

    public static <S extends Structure> MapCodec<S> simpleCodec(final Function<Structure.StructureSettings, S> constructor) {
        return RecordCodecBuilder.mapCodec(i -> i.group(settingsCodec(i)).apply(i, constructor));
    }

    protected Structure(final Structure.StructureSettings settings) {
        this.settings = settings;
    }

    public HolderSet<Biome> biomes() {
        return this.settings.biomes;
    }

    public Map<MobCategory, StructureSpawnOverride> spawnOverrides() {
        return this.settings.spawnOverrides;
    }

    public GenerationStep.Decoration step() {
        return this.settings.step;
    }

    public TerrainAdjustment terrainAdaptation() {
        return this.settings.terrainAdaptation;
    }

    public BoundingBox adjustBoundingBox(final BoundingBox boundingBox) {
        return this.terrainAdaptation() != TerrainAdjustment.NONE ? boundingBox.inflatedBy(12) : boundingBox;
    }

    public StructureStart generate(
        final Holder<Structure> selected,
        final ResourceKey<Level> dimension,
        final RegistryAccess registryAccess,
        final ChunkGenerator chunkGenerator,
        final BiomeSource biomeSource,
        final RandomState randomState,
        final StructureTemplateManager structureTemplateManager,
        final long seed,
        final ChunkPos sourceChunkPos,
        final int references,
        final LevelHeightAccessor heightAccessor,
        final Predicate<Holder<Biome>> validBiome
    ) {
        ProfiledDuration profiled = JvmProfiler.INSTANCE.onStructureGenerate(sourceChunkPos, dimension, selected);

        // 🔧 256bit 坐标链（Structure 锚点平移宽化生成）：
        //    随机数用【真实区块坐标】进种子（存档确定性）；piece 构造用【局部锚点 ChunkPos(0,0)】
        //    （pieces 全局部小数值永不溢出）；偏移 = 真实锚点 - 局部锚点（方块域 long），
        //    由 StructureStart 持有，placeInChunk 经 OffsetWorldGenLevel 把局部写入平移到真实世界域。
        //    （旧版此处是「(int) 截断守卫跳过」——宽化生成后远坐标结构正常生成。）
        final long anchorOffsetX = sourceChunkPos.getMinBlockX();
        final long anchorOffsetZ = sourceChunkPos.getMinBlockZ();
        final ChunkPos localChunkPos = new ChunkPos(0, 0);
        final WorldgenRandom anchoredRandom = Structure.GenerationContext.makeRandom(seed, sourceChunkPos);

        Structure.GenerationContext context = new Structure.GenerationContext(
            registryAccess, chunkGenerator, biomeSource, randomState, structureTemplateManager,
            anchoredRandom, seed, localChunkPos, anchorOffsetX, anchorOffsetZ, heightAccessor, validBiome
        );
        Optional<Structure.GenerationStub> generation = this.findValidGenerationPoint(context);
        if (generation.isPresent()) {
            StructurePiecesBuilder builder = generation.get().getPiecesBuilder();
            StructureStart testStart = new StructureStart(
                this, sourceChunkPos, references, builder.build(), anchorOffsetX, anchorOffsetZ
            );
            if (testStart.isValid()) {
                if (profiled != null) {
                    profiled.finish(true);
                }

                return testStart;
            }
        }

        if (profiled != null) {
            profiled.finish(false);
        }

        return StructureStart.INVALID_START;
    }

    protected static Optional<Structure.GenerationStub> onTopOfChunkCenter(
        final Structure.GenerationContext context, final Heightmap.Types heightmap, final Consumer<StructurePiecesBuilder> generator
    ) {
        ChunkPos chunkPos = context.chunkPos();
        // 🔧 2^35 突破：宽区块坐标（原 (int) 强转在 2^31 区块外镜像 ⇒ 结构定位错位）
        long blockX = chunkPos.getMiddleBlockX();
        long blockZ = chunkPos.getMiddleBlockZ();
        int blockY = context.chunkGenerator().getFirstOccupiedHeight(blockX, blockZ, heightmap, context.heightAccessor(), context.randomState());
        return Optional.of(new Structure.GenerationStub(BlockPos.of(blockX, blockY, blockZ), generator));
    }

    private static boolean isValidBiome(final Structure.GenerationStub stub, final Structure.GenerationContext context) {
        // 🔧 256bit 坐标链（锚点平移）：stub.position 是局部锚点域 → 加 offset 还原真实位置再查群系
        BlockPos startPos = BlockPos.of(
            stub.position().getXAsLong() + context.offsetX(),
            stub.position().getY(),
            stub.position().getZAsLong() + context.offsetZ()
        );
        return context.validBiome
            .test(
                context.chunkGenerator
                    .getBiomeSource()
                    .getNoiseBiome(
                        QuartPos.fromBlock(startPos.getXAsLong()),
                        QuartPos.fromBlock(startPos.getY()),
                        QuartPos.fromBlock(startPos.getZAsLong()),
                        context.randomState.sampler()
                    )
            );
    }

    public void afterPlace(
        final WorldGenLevel level,
        final StructureManager structureManager,
        final ChunkGenerator generator,
        final RandomSource random,
        final BoundingBox chunkBB,
        final ChunkPos chunkPos,
        final PiecesContainer pieces
    ) {
    }

    private static int[] getCornerHeights(final Structure.GenerationContext context, final long minX, final int sizeX, final long minZ, final int sizeZ) {
        ChunkGenerator chunkGenerator = context.chunkGenerator();
        LevelHeightAccessor heightAccessor = context.heightAccessor();
        RandomState randomState = context.randomState();
        return new int[]{
            chunkGenerator.getFirstOccupiedHeight(minX, minZ, Heightmap.Types.WORLD_SURFACE_WG, heightAccessor, randomState),
            chunkGenerator.getFirstOccupiedHeight(minX, minZ + sizeZ, Heightmap.Types.WORLD_SURFACE_WG, heightAccessor, randomState),
            chunkGenerator.getFirstOccupiedHeight(minX + sizeX, minZ, Heightmap.Types.WORLD_SURFACE_WG, heightAccessor, randomState),
            chunkGenerator.getFirstOccupiedHeight(minX + sizeX, minZ + sizeZ, Heightmap.Types.WORLD_SURFACE_WG, heightAccessor, randomState)
        };
    }

    public static int getMeanFirstOccupiedHeight(final Structure.GenerationContext context, final long minX, final int sizeX, final long minZ, final int sizeZ) {
        int[] cornerHeights = getCornerHeights(context, minX, sizeX, minZ, sizeZ);
        return (cornerHeights[0] + cornerHeights[1] + cornerHeights[2] + cornerHeights[3]) / 4;
    }

    protected static int getLowestY(final Structure.GenerationContext context, final int sizeX, final int sizeZ) {
        ChunkPos chunkPos = context.chunkPos();
        // 🔧 2^35 突破：宽区块坐标
        long minX = chunkPos.getMinBlockX();
        long minZ = chunkPos.getMinBlockZ();
        return getLowestY(context, minX, minZ, sizeX, sizeZ);
    }

    protected static int getLowestY(final Structure.GenerationContext context, final long minX, final long minZ, final int sizeX, final int sizeZ) {
        int[] cornerHeights = getCornerHeights(context, minX, sizeX, minZ, sizeZ);
        return Math.min(Math.min(cornerHeights[0], cornerHeights[1]), Math.min(cornerHeights[2], cornerHeights[3]));
    }

    @Deprecated
    protected BlockPos getLowestYIn5by5BoxOffset7Blocks(final Structure.GenerationContext context, final Rotation rotation) {
        int offsetX = 5;
        int offsetZ = 5;
        if (rotation == Rotation.CLOCKWISE_90) {
            offsetX = -5;
        } else if (rotation == Rotation.CLOCKWISE_180) {
            offsetX = -5;
            offsetZ = -5;
        } else if (rotation == Rotation.COUNTERCLOCKWISE_90) {
            offsetZ = -5;
        }

        ChunkPos chunkPos = context.chunkPos();
        // 🔧 2^35 突破：宽区块坐标
        long blockX = chunkPos.getBlockX(7);
        long blockZ = chunkPos.getBlockZ(7);
        return BlockPos.of(blockX, getLowestY(context, blockX, blockZ, offsetX, offsetZ), blockZ);
    }

    protected abstract Optional<Structure.GenerationStub> findGenerationPoint(final Structure.GenerationContext context);

    public Optional<Structure.GenerationStub> findValidGenerationPoint(final Structure.GenerationContext context) {
        return this.findGenerationPoint(context).filter(generation -> isValidBiome(generation, context));
    }

    public abstract StructureType<?> type();

    public record GenerationContext(
        RegistryAccess registryAccess,
        ChunkGenerator chunkGenerator,
        BiomeSource biomeSource,
        RandomState randomState,
        StructureTemplateManager structureTemplateManager,
        WorldgenRandom random,
        long seed,
        ChunkPos chunkPos,
        long offsetX,
        long offsetZ,
        LevelHeightAccessor heightAccessor,
        Predicate<Holder<Biome>> validBiome
    ) {
        /** 🔧 256bit 坐标链：兼容构造器（无平移——int 域锚点，offset 恒 0）。 */
        public GenerationContext(
            final RegistryAccess registryAccess,
            final ChunkGenerator chunkGenerator,
            final BiomeSource biomeSource,
            final RandomState randomState,
            final StructureTemplateManager structureTemplateManager,
            final long seed,
            final ChunkPos chunkPos,
            final LevelHeightAccessor heightAccessor,
            final Predicate<Holder<Biome>> validBiome
        ) {
            this(
                registryAccess,
                chunkGenerator,
                biomeSource,
                randomState,
                structureTemplateManager,
                makeRandom(seed, chunkPos),
                seed,
                chunkPos,
                0L,
                0L,
                heightAccessor,
                validBiome
            );
        }

        private static WorldgenRandom makeRandom(final long seed, final ChunkPos chunkPos) {
            WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(0L));
            // 🔧 256bit 坐标链：setLargeFeatureSeed 的 long 版（宽区块坐标不截断——存档确定性）
            random.setLargeFeatureSeed(seed, chunkPos.x(), chunkPos.z());
            return random;
        }
    }

    public record GenerationStub(BlockPos position, Either<Consumer<StructurePiecesBuilder>, StructurePiecesBuilder> generator) {
        public GenerationStub(final BlockPos position, final Consumer<StructurePiecesBuilder> generator) {
            this(position, Either.left(generator));
        }

        public StructurePiecesBuilder getPiecesBuilder() {
            return this.generator.map(pieceGenerator -> {
                StructurePiecesBuilder newBuilder = new StructurePiecesBuilder();
                pieceGenerator.accept(newBuilder);
                return newBuilder;
            }, previousBuilder -> (StructurePiecesBuilder)previousBuilder);
        }
    }

    public record StructureSettings(
        HolderSet<Biome> biomes, Map<MobCategory, StructureSpawnOverride> spawnOverrides, GenerationStep.Decoration step, TerrainAdjustment terrainAdaptation
    ) {
        private static final Structure.StructureSettings DEFAULT = new Structure.StructureSettings(
            HolderSet.empty(), Map.of(), GenerationStep.Decoration.SURFACE_STRUCTURES, TerrainAdjustment.NONE
        );
        public static final MapCodec<Structure.StructureSettings> CODEC = RecordCodecBuilder.mapCodec(
            i -> i.group(
                    RegistryCodecs.homogeneousList(Registries.BIOME).fieldOf("biomes").forGetter(Structure.StructureSettings::biomes),
                    Codec.simpleMap(MobCategory.CODEC, StructureSpawnOverride.CODEC, StringRepresentable.keys(MobCategory.values()))
                        .fieldOf("spawn_overrides")
                        .forGetter(Structure.StructureSettings::spawnOverrides),
                    GenerationStep.Decoration.CODEC.fieldOf("step").forGetter(Structure.StructureSettings::step),
                    TerrainAdjustment.CODEC
                        .optionalFieldOf("terrain_adaptation", DEFAULT.terrainAdaptation)
                        .forGetter(Structure.StructureSettings::terrainAdaptation)
                )
                .apply(i, Structure.StructureSettings::new)
        );

        public StructureSettings(final HolderSet<Biome> biomes) {
            this(biomes, DEFAULT.spawnOverrides, DEFAULT.step, DEFAULT.terrainAdaptation);
        }

        public static class Builder {
            private final HolderSet<Biome> biomes;
            private Map<MobCategory, StructureSpawnOverride> spawnOverrides;
            private GenerationStep.Decoration step;
            private TerrainAdjustment terrainAdaption;

            public Builder(final HolderSet<Biome> biomes) {
                this.spawnOverrides = Structure.StructureSettings.DEFAULT.spawnOverrides;
                this.step = Structure.StructureSettings.DEFAULT.step;
                this.terrainAdaption = Structure.StructureSettings.DEFAULT.terrainAdaptation;
                this.biomes = biomes;
            }

            public Structure.StructureSettings.Builder spawnOverrides(final Map<MobCategory, StructureSpawnOverride> spawnOverrides) {
                this.spawnOverrides = spawnOverrides;
                return this;
            }

            public Structure.StructureSettings.Builder generationStep(final GenerationStep.Decoration step) {
                this.step = step;
                return this;
            }

            public Structure.StructureSettings.Builder terrainAdapation(final TerrainAdjustment terrainAdaption) {
                this.terrainAdaption = terrainAdaption;
                return this;
            }

            public Structure.StructureSettings build() {
                return new Structure.StructureSettings(this.biomes, this.spawnOverrides, this.step, this.terrainAdaption);
            }
        }
    }
}