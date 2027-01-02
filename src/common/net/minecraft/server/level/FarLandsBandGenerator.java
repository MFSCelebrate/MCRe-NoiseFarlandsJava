package net.minecraft.server.level;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.carver.CarvingContext;
import net.minecraft.world.level.levelgen.carver.ConfiguredWorldCarver;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.slf4j.Logger;

/**
 * 🔧 MCRe 分带生成（阶段 2+3+4）：玩家竖直窗口触发的按需「带填充 + 分带 surface/carve」。
 *
 * <p><b>解决的问题</b>：超高世界下地形只在固定窗口带生成（{@code getHeightAccessorForGeneration()}
 * 返回的 34 段窗口被 {@code NoiseSettings.clampToHeightAccessor} 钳制），所以天空边境之地
 * 永远不会在理论高度（如 25101648）生成。
 *
 * <p><b>流程</b>：
 * <ol>
 *   <li>每 tick 取玩家所在 sectionY，算出带 {@code [playerSectionY ± VERTICAL_SIMULATION_DISTANCE]}；</li>
 *   <li>扫玩家附近 chunk：该带未生成（{@code ChunkAccess.isBandGenerated}）→ 提交异步带任务；</li>
 *   <li>带任务：{@code setGenerationBand} → fill（NoiseSettings 被钳到该带 → vanilla fill 天然只填该带）
 *       → surface（{@code SurfaceSystem.buildSurface}）→ carve（17×17 起点网格）
 *       → {@code markBandGenerated} → {@code clearGenerationBand}；</li>
 *   <li>fill 在途加 {@link TicketType#FARLANDS_BAND_GEN} 票据防止区块卸载。</li>
 * </ol>
 *
 * <p><b>与 P5（渲染窗口跟随）的区别</b>：本类**只动生成带**（{@code ChunkAccess.generationBand*}），
 * 不触碰显示窗口 / 渲染 / 网络发送窗口，所以不会重蹈 P5 的坑。
 *
 * <p><b>安全网</b>：若目标带内已有非空 section（玩家先放了方块），则跳过填充并直接标记已生成，
 * 避免覆盖玩家建筑。
 */
public final class FarLandsBandGenerator {
    private static final Logger LOGGER = LogUtils.getLogger();

    /** 玩家竖直窗口半径（section，±N）——与 34 段显示窗口的一半对齐。 */
    public static final int VERTICAL_SIMULATION_DISTANCE = 17;

    /** 每 tick 最多提交的带任务数（限流，避免一次性提交海量异步任务）。 */
    // 🔧 MCRe 分带性能修复：2 → 8（每个带任务本身很重，2/tick 时 81 区块的带要 41 tick 才提交完；
    //    8/tick 提交 81 区块只需 ~10 tick；实际并发由后台池线程数兜底）
    private static final int MAX_TASKS_PER_TICK = 8;

    /** 触发半径（chunk，相对玩家所在 chunk）。 */
    private static final int CHUNK_RADIUS = 4;

    /** carver 起点网格半径（vanilla applyCarvers 硬编码 8）。 */
    private static final int CARVER_GRID_RADIUS = 8;

    private final ServerLevel level;

    /**
     * 🔧 MCRe 修复（NegativeArraySizeException -1/-3/-5/-7）：生成域钳制（section）。
     * <p>分带窗口若超出「生成域」，{@code NoiseSettings.clampToHeightAccessor} 会钳出<b>负高度</b>
     * （原版该方法无 max(0) 防护——原版中高度 accessor 恒覆盖 NoiseSettings 故不可达；
     * 分带的自定义 band accessor 打破了此前提）→ {@code NoiseInterpolator.allocateSlice} 拿负数开数组崩溃：
     * <ul>
     *   <li>PE 0.6.1 管线（世界 0..128，NoiseSettings 仍为 vanilla 主世界 -64..320）：玩家 Y≥64 后
     *       带顶进入 section 21+（块 Y 336 &gt; 320），带钳制高度 = 320 − 带起点·16 为负
     *       → cellCountY −2/−4/−6/−8 → 数组尺寸 −1/−3/−5/−7（与实测四种负值按带起点逐一吻合）。</li>
     *   <li>失败带不 markBandGenerated → 每 tick 无限重试 → 日志刷屏（实测 3 分钟 2484 条 / 7.3 万行）拖垮 FPS。</li>
     *   <li>对称地，带整体低于噪声域底（如坠入虚空 Y&lt;−336）也以同款负高度崩溃。</li>
     * </ul>
     * 修复 = 带窗口钳制到生成域内：下限 = max(维度最低 section, 噪声域底 section)；
     * 上限 = min(维度顶 section, 生成器 NoiseSettings 顶 section)。域外不存在可生成地形，直接跳过。
     * 超高世界 NoiseSettings 顶 ≈ 2^31，钳制不生效，分带扩层功能不受影响。
     */
    private final int genMinSectionY;
    private final int genMaxSectionY;

    /** 在途 chunk 去重（ChunkPos 是 record，天然可作 map key）。 */
    private final Set<ChunkPos> inFlight = ConcurrentHashMap.newKeySet();

    public FarLandsBandGenerator(final ServerLevel level) {
        this.level = level;
        // 生成域范围（long 域计算防 min_y+height 溢出，对齐 NoiseSettings 校验的 long 比较风格）
        final DimensionType dimension = level.dimensionType();
        int minSection = dimension.minY() >> 4;
        long topSection = ((long) dimension.minY() + dimension.height() - 1) >> 4;
        if (level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator noiseGenerator) {
            // NoiseChunk 只在 NoiseSettings 域内可构造：带起点·16 超过 NoiseSettings 顶（或带整体低于其底），
            // clampToHeightAccessor 必然钳出非正高度——上限/下限各收一道
            final NoiseSettings noiseSettings = noiseGenerator.generatorSettings().value().noiseSettings();
            minSection = Math.max(minSection, noiseSettings.minY() >> 4);
            topSection = Math.min(topSection, ((long) noiseSettings.minY() + noiseSettings.height() - 1) >> 4);
        }
        this.genMinSectionY = minSection;
        this.genMaxSectionY = (int) Math.min(topSection, Integer.MAX_VALUE >> 4);
    }

    /** 主线程每 tick 调用（{@code ServerLevel.tick} 里 chunkSource.tick 之后）。 */
    public void tick() {
        final List<ServerPlayer> players = this.level.players();
        if (players.isEmpty()) {
            return;
        }

        int budget = MAX_TASKS_PER_TICK;
        for (final ServerPlayer player : players) {
            if (budget <= 0) {
                break;
            }

            final int playerSectionY = SectionPos.blockToSectionCoord(player.getBlockY());
            // 🔧 MCRe 修复（NegativeArraySizeException -1/-3/-5/-7）：带窗口钳制到生成域内（见 genMinSectionY 注释）。
            // 域外（维度上/下方虚空）没有可生成地形，此前提交必然在 NoiseChunk 构造期崩溃且永不标记 → 无限重试刷屏。
            final int bandMin = Math.max(playerSectionY - VERTICAL_SIMULATION_DISTANCE, this.genMinSectionY);
            // 🔧 MCRe 分带性能修复：带上沿 17 → 16（与显示窗口 [c-17, c+16] 完全对齐）——
            //    新建区块的窗口被锚定到玩家 sectionY（ChunkMap.createEmptyChunk）后，NOISE 阶段会
            //    markBandGenerated 整个窗口；带对齐后 isBandGenerated 直接命中 → 新区块零带任务
            //    （原来多出 c+17 一段 → 每 chunk 还要跑一次 1 段带任务 + 整包重发）
            final int bandMax = Math.min(playerSectionY + VERTICAL_SIMULATION_DISTANCE - 1, this.genMaxSectionY);
            if (bandMin > bandMax) {
                // 玩家在生成域外的虚空（如飞出 PE 0.6.1 管线世界的 0..128 顶）：无带可生成
                continue;
            }
            final ChunkPos center = player.chunkPosition();

            for (int dx = -CHUNK_RADIUS; dx <= CHUNK_RADIUS && budget > 0; dx++) {
                for (int dz = -CHUNK_RADIUS; dz <= CHUNK_RADIUS && budget > 0; dz++) {
                    final ChunkPos pos = new ChunkPos(center.x() + dx, center.z() + dz);
                    final LevelChunk chunk = this.level.getChunkSource().getChunkNow(pos);
                    if (chunk == null || chunk.isBandGenerated(bandMin, bandMax)) {
                        continue;
                    }

                    // 🔧 MCRe 窗口化审计修复（分层生成 Bug）：原实现的安全网是带级粒度——带内**任一**
                    // 非空 section（初始生成的地形）就把**整带** markBandGenerated 跳过。
                    // 飞行跨越窗口边界时带与初始生成区重叠（如带 [13,47] 与初始 [-4,29] 重叠 13..29），
                    // 重叠段非空 → 整带被标记 → 30..47 永远不生成 → 玩家飞出边界后新层地形缺失；
                    // 而传送跨多带时带与已生成区不重叠 → 安全网不命中 → 正常生成。完美解释实测。
                    // 修复：①非空段（初始地形/玩家建筑）单独 per-section 标记（防 fill 覆盖）；
                    // ②未标记段切成连续子区间，逐区间提交带任务（fill 只填该区间）。
                    final java.util.List<int[]> pendingRanges = this.computePendingRanges(chunk, bandMin, bandMax);
                    if (pendingRanges.isEmpty()) {
                        continue;
                    }

                    for (final int[] range : pendingRanges) {
                        if (budget <= 0) {
                            break;
                        }
                        if (!this.inFlight.add(pos)) {
                            break;
                        }

                        budget--;
                        this.submit(chunk, pos, range[0], range[1]);
                    }
                }
            }
        }
    }

    /**
     * 🔧 MCRe 窗口化审计修复：计算带内未生成段的连续子区间。
     * <p>已生成的判定 = {@code generatedSectionYs} 标记过，或段非空（初始地形/玩家建筑——安全网，
     * 单独 per-section 标记防止后续 fill 覆盖）。剩余未标记段切成连续区间，每段区间独立提交。
     * <p>主线程调用（tick 内），{@code getSectionAt} 不物化、并发集合写安全。
     */
    private java.util.List<int[]> computePendingRanges(final LevelChunk chunk, final int bandMin, final int bandMax) {
        final java.util.List<int[]> ranges = new java.util.ArrayList<>();
        Integer start = null;
        for (int sy = bandMin; sy <= bandMax; sy++) {
            boolean generated = chunk.isBandGenerated(sy, sy);
            if (!generated) {
                // 安全网（per-section）：非空段 = 初始地形/玩家建筑，标记后跳过（fill 不得覆盖）
                final LevelChunkSection section = chunk.getSectionAt(sy);
                if (section != null && !section.hasOnlyAir()) {
                    chunk.markBandGenerated(sy, sy);
                    generated = true;
                }
            }

            if (!generated) {
                if (start == null) {
                    start = sy;
                }
            } else if (start != null) {
                ranges.add(new int[] {start, sy - 1});
                start = null;
            }
        }

        if (start != null) {
            ranges.add(new int[] {start, bandMax});
        }

        return ranges;
    }

    /** 提交一次异步带任务（fill → surface → carve）。 */
    private void submit(final LevelChunk chunk, final ChunkPos pos, final int bandMin, final int bandMax) {
        // 保加载：任务在途区块不卸载
        this.level.getChunkSource().addTicketWithRadius(TicketType.FARLANDS_BAND_GEN, pos, 0);
        chunk.setLightCorrect(false);
        CompletableFuture<Void> readyToSend = new CompletableFuture<>();
        ChunkHolder holder = this.level.getChunkSource().chunkMap.getVisibleChunkIfPresent(pos);
        if (holder != null) {
            holder.addSendDependency(readyToSend);
        }

        CompletableFuture.runAsync(() -> {
            chunk.setGenerationBand(bandMin, bandMax);
            // 🔧 MCRe：整段填充期间标记「生成式写入」——后续所有写入（fill 本体 + surface + carve）
            // 都走生成式路径，避免 state.onPlace → scheduleTick 从异步线程污染 tick 队列 ✗
            chunk.beginGenerationWrite();
            try {
                // 🔧 MCRe：分带填充必须用「不加 section 锁」的变体——写的是活着的 LevelChunk，
                // 原版 fill 的 acquire/release 会与服务器线程的流体 tick 撞车，
                // 触发 PalettedContainer 的「Accessing ... from multiple threads」硬异常 ✗
                final net.minecraft.world.level.chunk.ChunkGenerator generator = this.level.getChunkSource().getGenerator();
                final net.minecraft.world.level.levelgen.blending.Blender blender = Blender.empty();
                final net.minecraft.world.level.levelgen.RandomState randomState = this.level.getChunkSource().randomState();
                final net.minecraft.world.level.StructureManager structureManager = this.level.structureManager();
                final java.util.concurrent.CompletableFuture<net.minecraft.world.level.chunk.ChunkAccess> fillFuture =
                        generator instanceof NoiseBasedChunkGenerator noiseGenerator
                                ? noiseGenerator.fillFromNoise(blender, randomState, structureManager, chunk, false)
                                : generator.fillFromNoise(blender, randomState, structureManager, chunk);
                fillFuture.join();
                // 🔧 MCRe 分带生成（阶段 4）：surface / carve 紧跟 fill（复用带域 NoiseChunk），
                // 必须在 clearGenerationBand 之前（之后 NoiseChunk 缓存被清空）
                this.applySurface(chunk);
                this.applyCarvers(chunk, bandMin, bandMax);
            } finally {
                chunk.clearGenerationBand();
                chunk.endGenerationWrite();
            }
        }, Util.backgroundExecutor()).thenComposeAsync(ignored -> {
            this.notifySectionEmptiness(chunk, bandMin, bandMax);
            chunk.initializeLightSources();
            return this.level.getChunkSource().getLightEngine().lightGeneratedSections(chunk, bandMin, bandMax);
        }, this.level.getServer()).whenCompleteAsync((lightChanges, throwable) -> {
            try {
                chunk.markUnsaved();
                if (throwable == null) {
                    chunk.markBandGenerated(bandMin, bandMax);
                    chunk.setLightCorrect(true);
                    this.resendChunkWithLight(chunk, lightChanges);
                } else {
                    LOGGER.error("MCRe: 分带生成或光照更新失败 chunk={} band=[{}, {}]", pos, bandMin, bandMax, throwable);
                }
            } finally {
                // 生成式写入不触发逐方块发包。首包和重发都要等光照线程发布后再放行。
                readyToSend.complete(null);
                this.level.getChunkSource().removeTicketWithRadius(TicketType.FARLANDS_BAND_GEN, pos, 0);
                this.inFlight.remove(pos);
            }
        }, this.level.getServer());
    }

    /**
     * 🔧 MCRe 分带生成（阶段 4）：分带地表。
     * <p>与 vanilla 同源（{@code SurfaceSystem.buildSurface}），差异：
     * <ul>
     *   <li>NoiseChunk 复用 fill 缓存的**带域**实例（surface 只用 preliminarySurfaceLevel）；</li>
     *   <li>BiomeManager 直查 biomeSource（绕开 chunk section biome 的窗口限制）；</li>
     *   <li>{@code SurfaceSystem.buildSurface} 的列扫描下界已钳制（{@code FarLandsYScan}）。</li>
     * </ul>
     */
    private void applySurface(final LevelChunk chunk) {
        if (!(this.level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator noiseGenerator)) {
            return;
        }
        final NoiseChunk noiseChunk = chunk.getCachedNoiseChunk();
        if (noiseChunk == null) {
            return;
        }

        final RandomState randomState = this.level.getChunkSource().randomState();
        final NoiseGeneratorSettings settings = noiseGenerator.generatorSettings().value();
        final BiomeSource biomeSource = noiseGenerator.getBiomeSource();
        final BiomeManager biomeManager = new BiomeManager(
                (quartX, quartY, quartZ) -> biomeSource.getNoiseBiome(quartX, quartY, quartZ, randomState.sampler()),
                BiomeManager.obfuscateSeed(this.level.getSeed()));
        final WorldGenerationContext generationContext = new WorldGenerationContext(noiseGenerator, chunk);

        randomState.surfaceSystem()
                .buildSurface(
                        randomState,
                        biomeManager,
                        settings.useLegacyRandomSource(),
                        generationContext,
                        chunk,
                        noiseChunk,
                        settings.surfaceRule(),
                        null);
    }

    /**
     * 🔧 MCRe 分带生成（阶段 4）：分带雕刻。
     * <p>移植 vanilla {@code NoiseBasedChunkGenerator.applyCarvers} 的 17×17 起点网格，差异：
     * <ul>
     *   <li>mask 用**带限安全 mask**（LevelChunk 没有 vanilla ProtoChunk 的 carving mask；
     *       带外 Y 的写入/查询直接忽略，避免 BitSet 越界）；</li>
     *   <li>biome 直查 biomeSource（起点 chunk 可能未生成）。</li>
     * </ul>
     * <p>注：carver 的 Y 范围由生物群系配置的 HeightProvider 给出（主世界锚定在绝对 Y 附近），
     * 所以极高带（如 2.5e7）天然不会被雕——与 vanilla 语义一致。
     */
    private void applyCarvers(final LevelChunk chunk, final int bandMin, final int bandMax) {
        if (SharedConstants.DEBUG_DISABLE_CARVERS
                || !(this.level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator noiseGenerator)) {
            return;
        }
        final NoiseChunk noiseChunk = chunk.getCachedNoiseChunk();
        if (noiseChunk == null) {
            return;
        }

        final RandomState randomState = this.level.getChunkSource().randomState();
        final NoiseGeneratorSettings settings = noiseGenerator.generatorSettings().value();
        final Aquifer aquifer = noiseChunk.aquifer();
        final CarvingContext carvingContext = new CarvingContext(
                noiseGenerator,
                this.level.registryAccess(),
                chunk.getHeightAccessorForGeneration(),
                noiseChunk,
                randomState,
                settings.surfaceRule());
        final BandCarvingMask mask = new BandCarvingMask((bandMax - bandMin + 1) * 16, bandMin * 16);
        final BiomeSource biomeSource = noiseGenerator.getBiomeSource();
        final Function<BlockPos, Holder<Biome>> biomeGetter = pos -> biomeSource.getNoiseBiome(
                QuartPos.fromBlock(pos.getX()),
                QuartPos.fromBlock(pos.getY()),
                QuartPos.fromBlock(pos.getZ()),
                randomState.sampler());
        final ChunkPos pos = chunk.getPos();
        final WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));

        for (int dx = -CARVER_GRID_RADIUS; dx <= CARVER_GRID_RADIUS; dx++) {
            for (int dz = -CARVER_GRID_RADIUS; dz <= CARVER_GRID_RADIUS; dz++) {
                final ChunkPos sourcePos = new ChunkPos(pos.x() + dx, pos.z() + dz);
                final Holder<Biome> sourceBiome = biomeSource.getNoiseBiome(
                        QuartPos.fromSection((int) sourcePos.x()),
                        0,
                        QuartPos.fromSection((int) sourcePos.z()),
                        randomState.sampler());
                int index = 0;

                for (final Holder<ConfiguredWorldCarver<?>> carverHolder : sourceBiome.value()
                        .getGenerationSettings()
                        .getCarvers()) {
                    final ConfiguredWorldCarver<?> carver = carverHolder.value();
                    random.setLargeFeatureSeed(
                            this.level.getSeed() + index, (int) sourcePos.x(), (int) sourcePos.z());
                    if (carver.isStartChunk(random)) {
                        carver.carve(carvingContext, chunk, biomeGetter, random, aquifer, sourcePos, mask);
                    }
                    index++;
                }
            }
        }
    }

    private void resendChunkWithLight(final LevelChunk chunk, final Map<ChunkPos, ThreadedLevelLightEngine.BandLightChanges> lightChanges) {
        final ChunkPos pos = chunk.getPos();
        ChunkMap chunkMap = this.level.getChunkSource().chunkMap;
        LevelLightEngine lightEngine = this.level.getLightEngine();
        List<ServerPlayer> players = chunkMap.getPlayers(pos, false);
        if (!players.isEmpty()) {
            var packet = new ClientboundLevelChunkWithLightPacket(chunk, lightEngine);
            for (ServerPlayer player : players) {
                player.connection.send(packet);
            }
        }

        // 客户端不会收到分带的逐方块更新。光可以水平传播到相邻 chunk，也要发送它们的结果。
        for (int dz = -1; dz <= 1; dz++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                ChunkPos neighbor = pos.offset(dx, dz);
                ThreadedLevelLightEngine.BandLightChanges changes = lightChanges.get(neighbor);
                if (changes == null) {
                    continue;
                }
                List<ServerPlayer> watchingNeighbor = chunkMap.getPlayers(neighbor, false);
                if (!watchingNeighbor.isEmpty()) {
                    var packet = new ClientboundLightUpdatePacket(neighbor, lightEngine, changes.skySections(), changes.blockSections());
                    for (ServerPlayer player : watchingNeighbor) {
                        player.connection.send(packet);
                    }
                }
            }
        }
    }

    private void notifySectionEmptiness(final LevelChunk chunk, final int bandMin, final int bandMax) {
        for (int sy = bandMin; sy <= bandMax; sy++) {
            final LevelChunkSection section = chunk.getSectionAt(sy);
            final boolean empty = section == null || section.hasOnlyAir();
            this.level.getChunkSource().onSectionEmptinessChanged(chunk.getPos(), sy, empty);
        }
    }

    /** 🔧 MCRe 分带生成：带限安全 carving mask——带外 Y 的写入/查询直接忽略（防 BitSet 越界）。 */
    private static final class BandCarvingMask extends CarvingMask {
        private final int minY;
        private final int maxY;

        private BandCarvingMask(final int height, final int minY) {
            super(height, minY);
            this.minY = minY;
            this.maxY = minY + height - 1;
        }

        @Override
        public void set(final int x, final int y, final int z) {
            if (y < this.minY || y > this.maxY) {
                return;
            }
            super.set(x, y, z);
        }

        @Override
        public boolean get(final int x, final int y, final int z) {
            if (y < this.minY || y > this.maxY) {
                return false;
            }
            return super.get(x, y, z);
        }
    }
}
