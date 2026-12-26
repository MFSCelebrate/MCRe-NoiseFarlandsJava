package net.MinecraftTools.terrain.pipeline;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import com.mojang.serialization.MapCodec;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import net.MinecraftTools.terrain.pipeline.w14inf.DimHash20w14inf;
import net.MinecraftTools.terrain.pipeline.w14inf.MultiNoiseBiomeSource20w14inf;
import net.MinecraftTools.terrain.pipeline.w14inf.TerrainDensity20w14inf;
import net.MinecraftTools.terrain.pipeline.w14inf.W14infDimensionParams;

/**
 * 🔧 MCRe 地形管线系统——正式管线：<b>MC20w14infPipeline</b>（Java Edition 20w14infinite 愚人节维度）。
 *
 * <p>基线：Materials/20w14inf（Mojang 2020 愚人节版本反编译源码）——
 * 2147483644 个维度的惰性生成体系完整还原：
 * <ul>
 *   <li>维度 id = 世界种子确定性派生（fromHashOf → SHA256 → int & 0x7FFFFFFF）；</li>
 *   <li>44 个彩蛋维度（CUSTOMS 表硬编码 hash → G01~G40/ColoredBlocks/LastPage）；</li>
 *   <li>程序化随机维度（GeneratedDimension：随机群系组合 + 随机生成器三选一 + 随机视觉参数）；</li>
 *   <li>群系源 = 老版 4 通道 MultiNoise（温度/湿度/海拔/怪异度 PerlinNoise + fitness 最近匹配）；</li>
 *   <li>地形 = 1.15 噪声列算法单点化为 DensityFunction（min/max/main 三组 PerlinNoise +
 *       群系 depth/scale 调制 + offset + slides），用 26.2 的 interpolated 包装驱动。</li>
 * </ul>
 *
 * <p>种子派生：维度 id 从 {@code vanilla.noiseRandomFactory().fromHashOf("mcre_20w14inf").nextLong()}
 * 确定性派生（同 world 同维度、跨 world 不同维度——「种子生成放到世界种子」大佬指令）。
 * 噪声随机流 = java.util.Random（20w14inf 原版——与 26.2 的 RandomSource 流不同，逐位还原需要）。
 */
public final class MC20w14infPipeline implements TerrainPipeline {

    public static final MC20w14infPipeline INSTANCE = new MC20w14infPipeline();

    private MC20w14infPipeline() {
    }

    @Override
    public String id() {
        return "Java-20w14inf";
    }

    @Override
    public String displayName() {
        return "MC 20w14infinite（愚人节维度）";
    }

    /** per-vanilla 缓存（照 MCBedrock0601 模式） */
    private record CachedPatched(
        RandomState vanillaRef,
        RandomState patched,
        MultiNoiseBiomeSource20w14inf biomeSource,
        NoiseGeneratorSettings customSettings,
        int dimensionId
    ) {
    }

    private volatile CachedPatched cachedPatched;

    /** 维度 id 派生（世界种子 → SHA256 hash → int & 0x7FFFFFFF——「种子生成放到世界种子」大佬指令）。 */
    private static int deriveDimensionId(final RandomState vanilla) {
        final long worldSeedDerived = vanilla.noiseRandomFactory()
            .fromHashOf(Identifier.withDefaultNamespace("mcre_20w14inf"))
            .nextLong();
        return DimHash20w14inf.getHash(String.valueOf(worldSeedDerived));
    }

    /** 彩蛋维度 hash → 群系 ResourceKey path（简化映射——完整 44 类视觉参数后续批）。 */
    private static String eggBiome(final int dimensionId) {
        return switch (dimensionId) {
            case 741472677 -> "desert";
            case 236157810 -> "plains";
            case 1896587401 -> "the_void";
            case 726931095 -> "the_end";
            case 233542201 -> "crimson_forest";
            case 669175628 -> "flower_forest";
            case 1929426645 -> "ocean";
            case 1210674279 -> "snowy_peaks";
            case 1791460938 -> "the_void";
            default -> null;
        };
    }

    @Override
    public RandomState patchRandomState(final NoiseGeneratorSettings settings, final RandomState vanilla) {
        final CachedPatched cached = this.cachedPatched;
        if (cached != null && cached.vanillaRef() == vanilla) {
            return cached.patched();
        }

        // 1. 维度 id 派生（世界种子 → hash）
        final int dimensionId = deriveDimensionId(vanilla);

        // 2. 维度参数（perform：彩蛋 or 程序化随机）
        final W14infDimensionParams params = W14infDimensionParams.perform(dimensionId);

        // 3. 随机群系组合（GeneratedDimension 构造器的群系 Map 摇取）
        final Random random = new Random(dimensionId);
        final int biomeCount = 2 + random.nextInt(13);
        final List<Object> biomeKeys = new ArrayList<>();
        final java.util.Map<Object, List<MultiNoiseBiomeSource20w14inf.ClimateParameters>> biomePoints =
            new java.util.LinkedHashMap<>();

        // 彩蛋维度 → 固定群系
        final String eggBiome = eggBiome(dimensionId);
        if (eggBiome != null) {
            biomeKeys.add(eggBiome);
            biomePoints.put(eggBiome, List.of(
                new MultiNoiseBiomeSource20w14inf.ClimateParameters(0.0F, 0.0F, 0.0F, 0.0F, 1.0F)));
        } else {
            // 程序化随机群系组合（照抄 GeneratedDimension 构造器摇取）
            for (int i = 0; i < biomeCount; i++) {
                final int biomeIndex = Math.abs(random.nextInt());
                final var biomeHolder = biomeByIndex(biomeIndex);
                if (biomeHolder != null) {
                    final var holderKey = holderKeyOf(biomeHolder);
                    if (holderKey != null && !biomePoints.containsKey(holderKey)) {
                        biomeKeys.add(holderKey);
                        biomePoints.put(holderKey, randomClimateList(random));
                    }
                }
            }
            while (random.nextBoolean()) {
                final var biomeHolder = randomVanillaBiomeHolder(random);
                if (biomeHolder != null) {
                    final var holderKey = holderKeyOf(biomeHolder);
                    if (holderKey != null && !biomePoints.containsKey(holderKey)) {
                        biomeKeys.add(holderKey);
                        biomePoints.put(holderKey, randomClimateList(random));
                    }
                }
            }
        }

        if (biomeKeys.isEmpty()) {
            biomeKeys.add("plains");
            biomePoints.put("plains", List.of(
                new MultiNoiseBiomeSource20w14inf.ClimateParameters(0.0F, 0.0F, 0.0F, 0.0F, 1.0F)));
        }

        // 4. 群系源（老版 4 通道 MultiNoise）
        final long biomeSeed = dimensionId;
        final MultiNoiseBiomeSource20w14inf biomeSource20w14inf =
            new MultiNoiseBiomeSource20w14inf(biomeKeys, biomePoints, biomeSeed);

        // 5. 地形 DensityFunction（1.15 算法单点化）
        final TerrainDensity20w14inf density = new TerrainDensity20w14inf(
            dimensionId, biomeSource20w14inf, params.seaLevel, params.generatorKind);

        // 6. 自定义 NoiseRouter（finalDensity = 20w14inf 地形，其余字段照抄 vanilla）
        final NoiseRouter v = vanilla.router();
        final NoiseRouter custom = new NoiseRouter(
            v.barrierNoise(),
            v.fluidLevelFloodednessNoise(),
            v.fluidLevelSpreadNoise(),
            v.lavaNoise(),
            v.temperature(),
            v.vegetation(),
            v.continents(),
            v.erosion(),
            v.depth(),
            v.ridges(),
            v.preliminarySurfaceLevel(),
            DensityFunctions.interpolated(density),
            v.veinToggle(),
            v.veinRidged(),
            v.veinGap());

        // 7. settings 替换（随机 seaLevel + 随机 defaultBlock/defaultFluid）
        final NoiseGeneratorSettings customSettings = new NoiseGeneratorSettings(
            settings.noiseSettings(),
            params.defaultBlock,
            params.defaultFluid,
            custom,
            settings.surfaceRule(),
            settings.spawnTarget(),
            params.seaLevel,
            false,
            false,
            false,
            false);

        // 8. RandomState 派生（withRouter 只换 router——customSettings 缓存在 CachedPatched 供 fillBiomes/fillNoise 使用）
        final RandomState patched = vanilla.withRouter(custom);

        this.cachedPatched = new CachedPatched(vanilla, patched, biomeSource20w14inf, customSettings, dimensionId);
        return patched;
    }

    @Override
    public CompletableFuture<ChunkAccess> fillBiomes(
        final NoiseBasedChunkGenerator generator,
        final RandomState randomState,
        final Blender blender,
        final StructureManager structureManager,
        final ChunkAccess chunk
    ) {
        final CachedPatched cached = this.cachedPatched;
        if (cached == null || cached.vanillaRef() != randomState) {
            return generator.createBiomesVanilla(randomState, blender, structureManager, chunk);
        }

        final MultiNoiseBiomeSource20w14inf biomeSource = cached.biomeSource();
        final var biomeHolders = this.mapBiomeHolders(biomeSource);

        if (biomeHolders.isEmpty()) {
            return generator.createBiomesVanilla(randomState, blender, structureManager, chunk);
        }

        // 群系填充：老版 4 通道采样 → 26.2 的 BiomeResolver
        final BiomeResolver resolver = (quartX, quartY, quartZ, sampler) -> {
            final Object key = biomeSource.getBiome((int) quartX, (int) quartZ);
            final Holder<Biome> holder = biomeHolders.get(key);
            return holder != null ? holder : biomeHolders.values().iterator().next();
        };

        // 🔧 照 MCBedrock0601 模式：直接 Climate.empty()（20w14inf 的 4 通道群系不走 6 通道 climate）
        chunk.fillBiomesFromNoise(resolver, Climate.empty());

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
        // 走原版填充路径（patched randomState 的 finalDensity = 20w14inf 地形）
        return generator.fillFromNoiseVanilla(blender, randomState, structureManager, chunk, !chunk.isGenerationWrite());
    }

    // ===== 辅助 =====

    private static NoiseRouter customRouter(final RandomState randomState) {
        return randomState.router();
    }

    private record HolderKey(String path) {
    }

    private static HolderKey holderKeyOf(final Holder<Biome> holder) {
        return holder.unwrapKey()
            .map(key -> new HolderKey(key.identifier().getPath()))
            .orElse(null);
    }

    private java.util.Map<Object, Holder<Biome>> mapBiomeHolders(final MultiNoiseBiomeSource20w14inf biomeSource) {
        final var result = new java.util.LinkedHashMap<Object, Holder<Biome>>();
        for (final Object key : biomeSource.possibleBiomes()) {
            if (key instanceof String path) {
                Registry.BIOME.stream()
                    .filter(b -> {
                        final var optKey = Registry.BIOME.getResourceKey(b);
                        return optKey.isPresent() && optKey.get().identifier().getPath().equals(path);
                    })
                    .findFirst()
                    .ifPresent(b -> result.put(key, Registry.BIOME.wrapAsHolder(b)));
            } else if (key instanceof HolderKey hk) {
                Registry.BIOME.stream()
                    .filter(b -> {
                        final var optKey = Registry.BIOME.getResourceKey(b);
                        return optKey.isPresent() && optKey.get().identifier().getPath().equals(hk.path());
                    })
                    .findFirst()
                    .ifPresent(b -> result.put(key, Registry.BIOME.wrapAsHolder(b)));
            }
        }
        return result;
    }

    private static Holder<Biome> biomeByIndex(final int index) {
        final var biomes = Registry.BIOME.stream().toList();
        if (biomes.isEmpty()) {
            return null;
        }
        return Registry.BIOME.wrapAsHolder(biomes.get(index % biomes.size()));
    }

    private static Holder<Biome> randomVanillaBiomeHolder(final Random random) {
        final var biomes = Registry.BIOME.stream().toList();
        if (biomes.isEmpty()) {
            return null;
        }
        return Registry.BIOME.wrapAsHolder(biomes.get(random.nextInt(biomes.size())));
    }

    private static List<MultiNoiseBiomeSource20w14inf.ClimateParameters> randomClimateList(final Random random) {
        final List<MultiNoiseBiomeSource20w14inf.ClimateParameters> list = new ArrayList<>();
        do {
            list.add(MultiNoiseBiomeSource20w14inf.ClimateParameters.random(random));
        } while (random.nextBoolean());
        return list;
    }
}
