package net.MinecraftTools.terrain.pipeline;

import java.util.concurrent.CompletableFuture;

import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.MinecraftTools.terrain.pipeline.vanilla263.overworld.Vanilla263NoiseSystem;

/**
 * 🔧 MCRe 地形管线系统——正式自定义管线（元老）：移植 Inf's Farlands 的 <b>Vanilla263</b> 密度链。
 *
 * <p>内容（彻底重写，不再超平坦）：
 * <ul>
 *   <li>NOISE 阶段接管：以 26.3 语义<b>逐行移植</b>的密度树（{@link Vanilla263NoiseSystem}——噪声叶、
 *       节点、样条、拓扑全部自实现）替换 vanilla router 的 {@code finalDensity}，其余 router 字段
 *       （气候通道/preliminarySurfaceLevel/矿脉门）照抄 26.2——即"26.3 的密度链 + 26.2 的其余管线"；</li>
 *   <li>通过 {@link RandomState#withRouter} 派生自定义 RandomState，走<b>原版</b>填充路径
 *       （{@code fillFromNoiseVanilla}）——NoiseChunk 插值/aquifer/beardifier/heightmap 全套 26.2
 *       基建照跑，只换密度值来源；</li>
 *   <li>BIOMES/SURFACE/CARVERS 不接管（原版照跑——infs 同语义：26.x 的其余管线照常，
 *       仅 createBiomes 走 vanilla 路径委托）；</li>
 *   <li>多线程/分带生成继承：分带任务同样经此管线（每次调用新建 26.3 系统——树带状态缓存禁共享）。</li>
 * </ul>
 *
 * <p>噪声随机源：直接用 {@code randomState.noiseRandomFactory()}——overworld 类 settings 的默认
 * 随机源即 XOROSHIRO（与 26.3 语义的 {@code WorldgenRandom.Algorithm.XOROSHIRO.newInstance(seed)}
 * 同源同流），与"同 seed 的 26.3 原版"逐位一致；legacy_random_source=true 的 settings 下随机流
 * 不同（测试管线可接受）。
 *
 * <p>参数（infs 同款默认）：enableFarlands=true（wrap 原样返回，边境之地在 32 位边界）、
 * topFadeEnabled=false、enableJagged=true、enableSkyGrid=false。
 */
public final class MCVanilla263Pipeline implements TerrainPipeline {

    public static final MCVanilla263Pipeline INSTANCE = new MCVanilla263Pipeline();

    private MCVanilla263Pipeline() {
    }

    @Override
    public String id() {
        return "Java-26.3+";
    }

    @Override
    public String displayName() {
        return "MC Vanilla 26.3 密度链";
    }

    /**
     * 🔧 管线接管修复：26.3 密度树替换 vanilla router 的 finalDensity（其余字段照抄）。
     * NoiseChunk 缓存收口（createNoiseChunk）与 fillNoise 都走这里。每次调用新建 26.3 系统
     * （树带状态缓存禁跨 chunk 共享）；enableJagged 强制开；enableSkyGrid 跟随 WMS forceSkyGrid。
     */
    @Override
    public RandomState patchRandomState(final NoiseGeneratorSettings settings, final RandomState vanilla) {
        final var cfg = net.minecraft.client.gui.screens.worldselection.WorldMainSettingScreen.FarLandsConfigData.activeConfig;
        final Vanilla263NoiseSystem system = new Vanilla263NoiseSystem(
            0L, true, false, true, cfg != null && cfg.forceSkyGrid);
        final NoiseRouter customRouter = system.createRouterWithNoiseFactory(
            vanilla.router(), vanilla.noiseRandomFactory());
        return vanilla.withRouter(customRouter);
    }

    @Override
    public CompletableFuture<ChunkAccess> fillBiomes(
        final NoiseBasedChunkGenerator generator,
        final RandomState randomState,
        final Blender blender,
        final StructureManager structureManager,
        final ChunkAccess chunk
    ) {
        // 不接管 BIOMES——委托原版路径（263 树只换 finalDensity，气候通道照 vanilla 26.2）
        return generator.createBiomesVanilla(randomState, blender, structureManager, chunk);
    }

    @Override
    public CompletableFuture<ChunkAccess> fillNoise(
        final NoiseBasedChunkGenerator generator,
        final Blender blender,
        final RandomState randomState,
        final StructureManager structureManager,
        final ChunkAccess chunk
    ) {
        // 🔧 性能修复：NOISE 阶段不再重建 263 树。NoiseChunk 在 BIOMES 阶段
        // （createBiomesVanilla → getOrCreateNoiseChunk → createNoiseChunk → patchRandomState 收口）
        // 就已持有管线树；doFill 的 getOrCreateNoiseChunk 命中 chunk 级缓存后完全不碰传入
        // randomState 的 router——此处再 patch 一次 = 每 chunk 白干一次全量树组装
        // （OverworldDensity263.build + 全部 263 噪声 octave 初始化）。
        // 直接传原版 randomState；兜底场景（NoiseChunk 尚不存在）由 createNoiseChunk 内部的
        // patchRandomState 收口，语义不变。走原版 NOISE 填充路径（NoiseChunk/插值/aquifer/heightmap
        // 全套 26.2 基建照跑）。
        return generator.fillFromNoiseVanilla(blender, randomState, structureManager, chunk, !chunk.isGenerationWrite());
    }
}
