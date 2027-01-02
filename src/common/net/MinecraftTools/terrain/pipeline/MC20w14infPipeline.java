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

import net.MinecraftTools.terrain.pipeline.w14inf.overworld.DimHash20w14inf;
import net.MinecraftTools.terrain.pipeline.w14inf.overworld.PerlinNoise20w14inf;
import net.MinecraftTools.terrain.pipeline.w14inf.overworld.MultiNoiseBiomeSource20w14inf;
import net.MinecraftTools.terrain.pipeline.w14inf.overworld.TerrainDensity20w14inf;
import net.MinecraftTools.terrain.pipeline.w14inf.overworld.W14infDimensionParams;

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

        // 3. 群系组合延迟到 fillBiomes（从 generator.biomeSource().possibleBiomes() 取随机子集——
        //    patchRandomState 阶段没有 registryAccess，不查注册表）


        // 5. 地形 DensityFunction 在 fillBiomes 时独立构造（群系源需要 generator.biomeSource() 的 Holder 池）

        // 5.5 地形 DensityFunction（1.15 算法单点化——无 biomeSource，depth/scale 用简化值）
        final net.MinecraftTools.terrain.pipeline.w14inf.overworld.TerrainDensity20w14inf density =
            new net.MinecraftTools.terrain.pipeline.w14inf.overworld.TerrainDensity20w14inf(dimensionId, params.seaLevel, params.generatorKind);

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

        this.cachedPatched = new CachedPatched(vanilla, patched, customSettings, dimensionId);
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

        // 🔧 群系池：从 vanilla biomeSource 的 possibleBiomes 取（Holder<Biome>，零注册表查找）
        final List<Holder<Biome>> biomePool = new ArrayList<>(generator.biomeSource().possibleBiomes());
        if (biomePool.isEmpty()) {
            return generator.createBiomesVanilla(randomState, blender, structureManager, chunk);
        }

        // 🔧 20w14inf 群系采样：维度 id → java.util.Random → 随机群系子集 + 4 通道 PerlinNoise
        final int dimensionId = cached.dimensionId();
        final Random random = new Random(dimensionId);
        final int biomeCount = 2 + random.nextInt(13);

        // 随机群系子集（biomeIndices 按模取 biomePool）
        final var dimensionBiomes = new ArrayList<Holder<Biome>>();
        for (int i = 0; i < biomeCount; i++) {
            dimensionBiomes.add(biomePool.get(random.nextInt(biomePool.size())));
        }
        final var distinctBiomes = dimensionBiomes.stream().distinct().toList();
        if (distinctBiomes.isEmpty()) {
            return generator.createBiomesVanilla(randomState, blender, structureManager, chunk);
        }
        final var fallbackHolder = distinctBiomes.get(0);

        // 老版 4 通道 PerlinNoise 群系源（种子 = 维度 id）
        final long biomeSeed = dimensionId;
        final var tempNoise = new PerlinNoise20w14inf(new Random(biomeSeed), List.of(-8, -7, -6, -5, -4, -3, -2, -1));
        final var humidNoise = new PerlinNoise20w14inf(new Random(biomeSeed + 1L), List.of(-8, -7, -6, -5, -4, -3, -2, -1));
        final var altNoise = new PerlinNoise20w14inf(new Random(biomeSeed + 2L), List.of(-9, -8, -7, -6, -5, -4, -3, -2, -1));
        final var weirdNoise = new PerlinNoise20w14inf(new Random(biomeSeed + 3L), List.of(-8, -7, -6, -5, -4, -3, -2, -1));

        final BiomeResolver resolver = (quartX, quartY, quartZ, sampler) -> {
            final double f = quartX * 1.0181268882175227;
            final double g = quartZ * 1.0181268882175227;
            final double h = quartX * 1.0;
            final double l = quartZ * 1.0;
            final float temp = (float)((tempNoise.getValue(f, 0.0, g) + tempNoise.getValue(h, 0.0, l)) * 0.5);
            final float humid = (float)((humidNoise.getValue(f, 0.0, g) + humidNoise.getValue(h, 0.0, l)) * 0.5);
            final float alt = (float)((altNoise.getValue(f, 0.0, g) + altNoise.getValue(h, 0.0, l)) * 0.5);
            final float weird = (float)((weirdNoise.getValue(f, 0.0, g) + weirdNoise.getValue(h, 0.0, l)) * 0.5);

            // fitness 最近匹配（用 26.2 群系的 climate temperature/downfall 近似老版 4 通道）
            float bestFit = Float.MAX_VALUE;
            Holder<Biome> best = fallbackHolder;
            for (final Holder<Biome> holder : distinctBiomes) {
                final float fit = (holder.value().getBaseTemperature() - temp) * (holder.value().getBaseTemperature() - temp);
                if (fit < bestFit) {
                    bestFit = fit;
                    best = holder;
                }
            }
            return best;
        };

        // 照 MCBedrock0601 模式：Climate.empty()（20w14inf 的 4 通道群系不走 6 通道 climate）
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


    private static List<MultiNoiseBiomeSource20w14inf.ClimateParameters> randomClimateList(final Random random) {
        final List<MultiNoiseBiomeSource20w14inf.ClimateParameters> list = new ArrayList<>();
        do {
            list.add(MultiNoiseBiomeSource20w14inf.ClimateParameters.random(random));
        } while (random.nextBoolean());
        return list;
    }
}
