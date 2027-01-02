package net.minecraft.world.level.levelgen;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Suppliers;
import com.google.common.collect.Sets;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.Supplier;
import dev._256bit.IntRefactor256;
import net.MinecraftTools.terrain.pipeline.TerrainPipeline;
import net.MinecraftTools.terrain.pipeline.TerrainPipelineRegistry;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.screens.worldselection.WorldMainSettingScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.carver.CarvingContext;
import net.minecraft.world.level.levelgen.carver.ConfiguredWorldCarver;
import org.apache.commons.lang3.mutable.MutableObject;
import org.jspecify.annotations.Nullable;

public final class NoiseBasedChunkGenerator extends ChunkGenerator {
   public static final MapCodec<NoiseBasedChunkGenerator> CODEC = RecordCodecBuilder.mapCodec(
      i -> i.group(
            BiomeSource.CODEC.fieldOf("biome_source").forGetter(g -> g.biomeSource),
            NoiseGeneratorSettings.CODEC.fieldOf("settings").forGetter(g -> g.settings)
         )
         .apply(i, i.stable(NoiseBasedChunkGenerator::new))
   );
   private static final BlockState AIR = Blocks.AIR.defaultBlockState();
   private final Holder<NoiseGeneratorSettings> settings;
   private final Supplier<Aquifer.FluidPicker> globalFluidPicker;

   public NoiseBasedChunkGenerator(final BiomeSource biomeSource, final Holder<NoiseGeneratorSettings> settings) {
      super(biomeSource);
      this.settings = settings;
      this.globalFluidPicker = Suppliers.memoize(() -> createFluidPicker(settings.value()));
   }

   /**
    * 🔧 维度分派（2027-01-02）：按 NoiseGeneratorSettings 的 key 推维度（默认世界 settings 与维度同名：
    * minecraft:nether → 下界、minecraft:end → 末地、minecraft:overworld → 主世界；其余/未知 → null）。
    * 下界/末地目前没有接管需求 → activePipeline() 返回 null 走原版主线。
    */
   private @Nullable ResourceKey<Level> dimensionKeyForPipeline() {
      return this.settings.unwrapKey().map(key -> {
         final Identifier id = key.identifier();
         if ("minecraft".equals(id.getNamespace())) {
            return switch (id.getPath()) {
               case "overworld" -> Level.OVERWORLD;
               case "nether" -> Level.NETHER;
               case "end" -> Level.END;
               default -> null;
            };
         }
         return null;
      }).orElse(null);
   }

   /** 当前维度生效的地形管线（null = 原版主线；下界/末地恒 null）。 */
   private TerrainPipeline activePipeline() {
      return TerrainPipelineRegistry.active(this.dimensionKeyForPipeline());
   }

   private static Aquifer.FluidPicker createFluidPicker(final NoiseGeneratorSettings settings) {
      int lavaLevelY;
      int seaLevelY;
      if (WorldReposition.isYClampedGradientOffsetEnabled()) {
         lavaLevelY = WorldReposition.inverseY(-54);
         seaLevelY = WorldReposition.inverseY(settings.seaLevel());
      } else {
         lavaLevelY = -54;
         seaLevelY = settings.seaLevel();
      }

      WorldMainSettingScreen.FarLandsConfigData cfg = WorldMainSettingScreen.FarLandsConfigData.activeConfig;
      BlockState lavaBlock;
      if (cfg != null && cfg.replaceUndergroundLava) {
         lavaBlock = BuiltInRegistries.BLOCK
            .getOptional(Identifier.parse(cfg.replaceUndergroundLavaBlock))
            .map(Block::defaultBlockState)
            .orElse(Blocks.LAVA.defaultBlockState());
      } else {
         lavaBlock = Blocks.LAVA.defaultBlockState();
      }

      BlockState fluidBlock;
      if (cfg != null && cfg.replaceDefaultFluid) {
         fluidBlock = BuiltInRegistries.BLOCK
            .getOptional(Identifier.parse(cfg.replaceDefaultFluidBlock))
            .map(Block::defaultBlockState)
            .orElse(settings.defaultFluid());
      } else {
         fluidBlock = settings.defaultFluid();
      }

      Aquifer.FluidStatus lavaStatus = new Aquifer.FluidStatus(lavaLevelY, lavaBlock);
      Aquifer.FluidStatus seaStatus = new Aquifer.FluidStatus(seaLevelY, fluidBlock);
      Aquifer.FluidStatus emptyStatus = new Aquifer.FluidStatus(-2147483632, Blocks.AIR.defaultBlockState());
      return (x, y, z) -> {
         if (SharedConstants.DEBUG_DISABLE_FLUID_GENERATION) {
            return emptyStatus;
         } else {
            return y < Math.min(lavaLevelY, seaLevelY) ? lavaStatus : seaStatus;
         }
      };
   }

   @Override
   public CompletableFuture<ChunkAccess> createBiomes(
      final RandomState randomState, final Blender blender, final StructureManager structureManager, final ChunkAccess protoChunk
   ) {
      TerrainPipeline pipeline = this.activePipeline();
      return pipeline != null
         ? pipeline.fillBiomes(this, randomState, blender, structureManager, protoChunk)
         : this.createBiomesVanilla(randomState, blender, structureManager, protoChunk);
   }

   public CompletableFuture<ChunkAccess> createBiomesVanilla(
      final RandomState randomState, final Blender blender, final StructureManager structureManager, final ChunkAccess protoChunk
   ) {
      this.doCreateBiomes(blender, randomState, structureManager, protoChunk);
      return CompletableFuture.completedFuture(protoChunk);
   }

   private void doCreateBiomes(final Blender blender, final RandomState randomState, final StructureManager structureManager, final ChunkAccess protoChunk) {
      NoiseChunk noiseChunk = protoChunk.getOrCreateNoiseChunk(chunk -> this.createNoiseChunk(chunk, structureManager, blender, randomState));
      BiomeResolver biomeResolver = BelowZeroRetrogen.getBiomeResolver(blender.getBiomeResolver(this.biomeSource), protoChunk);
      protoChunk.fillBiomesFromNoise(biomeResolver, noiseChunk.cachedClimateSampler(randomState.router(), this.settings.value().spawnTarget()));
   }

   private NoiseChunk createNoiseChunk(final ChunkAccess chunk, final StructureManager structureManager, final Blender blender, final RandomState randomState) {
      RandomState effective = randomState;
      TerrainPipeline pipeline = this.activePipeline();
      if (pipeline != null) {
         RandomState patched = pipeline.patchRandomState(this.settings.value(), randomState);
         if (patched != null) {
            effective = patched;
         }
      }

      return NoiseChunk.forChunk(
         chunk, effective, Beardifier.forStructuresInChunk(structureManager, chunk.getPos()), this.settings.value(), this.globalFluidPicker.get(), blender
      );
   }

   @Override
   protected MapCodec<? extends ChunkGenerator> codec() {
      return CODEC;
   }

   public Holder<NoiseGeneratorSettings> generatorSettings() {
      return this.settings;
   }

   public boolean stable(final ResourceKey<NoiseGeneratorSettings> expectedPreset) {
      return this.settings.is(expectedPreset);
   }

   @Override
   public int getBaseHeight(final long x, final long z, final Heightmap.Types type, final LevelHeightAccessor heightAccessor, final RandomState randomState) {
      return this.iterateNoiseColumn(heightAccessor, randomState, x, z, null, type.isOpaque()).orElse(heightAccessor.getMinY());
   }

   @Override
   public NoiseColumn getBaseColumn(final int x, final int z, final LevelHeightAccessor heightAccessor, final RandomState randomState) {
      MutableObject<NoiseColumn> result = new MutableObject();
      this.iterateNoiseColumn(heightAccessor, randomState, x, z, result, null);
      return (NoiseColumn)result.get();
   }

   @VisibleForTesting
   public double getInterpolatedNoiseValue(final RandomState randomState, final DensityFunction.FunctionContext context) {
      NoiseSettings noiseSettings = this.settings.value().noiseSettings();
      int cellWidth = noiseSettings.getCellWidth();
      int cellHeight = noiseSettings.getCellHeight();
      int minY = noiseSettings.minY();
      long blockX = context.blockXAsLong();
      int blockY = context.blockY();
      long blockZ = context.blockZAsLong();
      if (blockY >= minY && blockY < minY + noiseSettings.height()) {
         int windowHalf = 64;
         int windowMinY = Mth.floorDiv(blockY - windowHalf, 16) * 16;
         int windowHeight = Mth.floorDiv(windowMinY + 2 * windowHalf, 16) * 16 - windowMinY;
         if (windowHeight < 16) {
            windowHeight = 16;
         }

         NoiseSettings window = new NoiseSettings(windowMinY, windowHeight, noiseSettings.noiseSizeHorizontal(), noiseSettings.noiseSizeVertical());
         int wMinY = window.minY();
         int wCellHeight = window.getCellHeight();
         int wCellWidth = window.getCellWidth();
         int localX = Math.floorMod(blockX, wCellWidth);
         int localZ = Math.floorMod(blockZ, wCellWidth);
         long originX = blockX - localX;
         long originZ = blockZ - localZ;
         // 🔧 256bit 坐标链：投影原点用 long（(int) 强转会截断超界坐标 ⇒ 网格错位）
         long projectedOriginX = Math.floorDiv(originX, wCellWidth) * wCellWidth;
         long projectedOriginZ = Math.floorDiv(originZ, wCellWidth) * wCellWidth;
         NoiseChunk noiseChunk = new NoiseChunk(
            1,
            randomState,
            projectedOriginX,
            projectedOriginZ,
            window,
            DensityFunctions.BeardifierMarker.INSTANCE,
            this.settings.value(),
            this.globalFluidPicker.get(),
            Blender.empty(),
            IntRefactor256.of(originX),
            IntRefactor256.of(originZ)
         );
         noiseChunk.initializeForFirstCellX();
         noiseChunk.advanceCellX(0);
         noiseChunk.selectCellYZ(Math.floorDiv(blockY - wMinY, wCellHeight), 0);
         noiseChunk.updateForY(blockY, (double)Math.floorMod(blockY - wMinY, wCellHeight) / wCellHeight);
         noiseChunk.updateForX(projectedOriginX + localX, (double)localX / wCellWidth);
         noiseChunk.updateForZ(projectedOriginZ + localZ, (double)localZ / wCellWidth);
         return noiseChunk.getInterpolatedDensity();
      } else {
         return Double.NaN;
      }
   }

   @Override
   public void addDebugScreenInfo(final List<String> result, final RandomState randomState, final BlockPos feetPos) {
      DecimalFormat format = new DecimalFormat("0.000", DecimalFormatSymbols.getInstance(Locale.ROOT));
      NoiseRouter router = randomState.router();
      DensityFunction.FunctionContext context = DensityFunction.SinglePointContext.at(feetPos.getXAsLong(), feetPos.getY(), feetPos.getZAsLong());
      double weirdness = router.ridges().compute(context);
      result.add(
         "NoiseRouter N: "
            + formatNoiseRouterValue(format, this.getInterpolatedNoiseValue(randomState, context))
            + " T: "
            + formatNoiseRouterValue(format, router.temperature().compute(context))
            + " V: "
            + formatNoiseRouterValue(format, router.vegetation().compute(context))
            + " C: "
            + formatNoiseRouterValue(format, router.continents().compute(context))
            + " E: "
            + formatNoiseRouterValue(format, router.erosion().compute(context))
            + " D: "
            + formatNoiseRouterValue(format, router.depth().compute(context))
            + " W: "
            + formatNoiseRouterValue(format, weirdness)
            + " PV: "
            + formatNoiseRouterValue(format, NoiseRouterData.peaksAndValleys((float)weirdness))
            + " PS: "
            + formatNoiseRouterValue(format, router.preliminarySurfaceLevel().compute(context))
      );
   }

   /**
    * 🔧 MCRe：NoiseRouter 调试值格式化——数字字符数（不含符号与小数点）超过 12 位时改用科学记数法。
    * <p>超高坐标下噪声值可达 1e100 级，原 {@code 0.000} 格式会输出上百位数字撑爆调试屏幕行。
    */
   private static String formatNoiseRouterValue(final DecimalFormat format, final double value) {
      final String plain = format.format(value);
      int digits = 0;
      for (int i = 0; i < plain.length(); i++) {
         final char c = plain.charAt(i);
         if (c >= '0' && c <= '9') {
            digits++;
         }
      }
      return digits > 12 ? String.format(Locale.ROOT, "%.3E", value) : plain;
   }

   private OptionalInt iterateNoiseColumn(
      final LevelHeightAccessor heightAccessor,
      final RandomState randomState,
      final long blockX,
      final long blockZ,
      final @Nullable MutableObject<NoiseColumn> columnReference,
      final @Nullable Predicate<BlockState> tester
   ) {
      NoiseSettings noiseSettings = this.settings.value().noiseSettings().clampToHeightAccessor(heightAccessor);
      int cellHeight = noiseSettings.getCellHeight();
      int minY = noiseSettings.minY();
      int cellMinY = Mth.floorDiv(minY, cellHeight);
      int cellCountY = Mth.floorDiv(noiseSettings.height(), cellHeight);
      if (cellCountY <= 0) {
         return OptionalInt.empty();
      }

      BlockState[] writeTo;
      if (columnReference == null) {
         writeTo = null;
      } else {
         writeTo = new BlockState[noiseSettings.height()];
         columnReference.setValue(new NoiseColumn(minY, writeTo));
      }

      int cellWidth = noiseSettings.getCellWidth();
      // 🔧 256bit 坐标链：cell 起点用 long（int 截断会让超界区块的插值网格整体错位）
      long noiseChunkX = Math.floorDiv(blockX, cellWidth);
      long noiseChunkZ = Math.floorDiv(blockZ, cellWidth);
      int xInCell = Math.floorMod(blockX, cellWidth);
      int zInCell = Math.floorMod(blockZ, cellWidth);
      long firstBlockX = noiseChunkX * cellWidth;
      long firstBlockZ = noiseChunkZ * cellWidth;
      double factorX = (double)xInCell / cellWidth;
      double factorZ = (double)zInCell / cellWidth;
      NoiseChunk noiseChunk = new NoiseChunk(
         1,
         randomState,
         firstBlockX,
         firstBlockZ,
         noiseSettings,
         DensityFunctions.BeardifierMarker.INSTANCE,
         this.settings.value(),
         this.globalFluidPicker.get(),
         Blender.empty(),
         null,
         null
      );
      noiseChunk.initializeForFirstCellX();
      noiseChunk.advanceCellX(0);

      for (int cellYIndex = cellCountY - 1; cellYIndex >= 0; cellYIndex--) {
         noiseChunk.selectCellYZ(cellYIndex, 0);

         for (int yInCell = cellHeight - 1; yInCell >= 0; yInCell--) {
            int posY = (cellMinY + cellYIndex) * cellHeight + yInCell;
            double factorY = (double)yInCell / cellHeight;
            noiseChunk.updateForY(posY, factorY);
            noiseChunk.updateForX(blockX, factorX);
            noiseChunk.updateForZ(blockZ, factorZ);
            BlockState baseState = noiseChunk.getInterpolatedState();
            BlockState state = baseState == null ? this.settings.value().defaultBlock() : baseState;
            if (writeTo != null) {
               int yIndex = cellYIndex * cellHeight + yInCell;
               writeTo[yIndex] = state;
            }

            if (tester != null && tester.test(state)) {
               noiseChunk.stopInterpolation();
               return OptionalInt.of(posY + 1);
            }
         }
      }

      noiseChunk.stopInterpolation();
      return OptionalInt.empty();
   }

   @Override
   public void buildSurface(final WorldGenRegion region, final StructureManager structureManager, final RandomState randomState, final ChunkAccess protoChunk) {
      TerrainPipeline pipeline = this.activePipeline();
      if (pipeline != null && pipeline.takesOverSurface()) {
         pipeline.buildSurface(this, region, structureManager, randomState, protoChunk);
      } else {
         if (!SharedConstants.debugVoidTerrain(protoChunk.getPos()) && !SharedConstants.DEBUG_DISABLE_SURFACE) {
            WorldGenerationContext context = new WorldGenerationContext(this, region);
            Set<Holder<Biome>> possibleBiomes = collectPossibleBiomes(region, 1);
            this.buildSurface(protoChunk, context, randomState, structureManager, region.getBiomeManager(), Blender.of(region), possibleBiomes);
         }
      }
   }

   private static Set<Holder<Biome>> collectPossibleBiomes(final WorldGenRegion region, final int chunkRadius) {
      Set<Holder<Biome>> chunkBiomes = new ReferenceOpenHashSet();
      ChunkPos center = region.getCenter();

      // 🔧 2^35 突破：long 域遍历（原 (int)center.z() + int 循环在 2^31 区块边界溢出 ⇒
      //    getChunk(-2147483648) 镜像 ⇒ "No generation chunk" ⇒ 区块生成失败）
      long centerZ = center.z();
      long centerX = center.x();
      for (long z = centerZ - chunkRadius; z <= centerZ + chunkRadius; z++) {
         for (long x = centerX - chunkRadius; x <= centerX + chunkRadius; x++) {
            region.getChunk(x, z).collectBiomesInPalette(chunkBiomes);
         }
      }

      return chunkBiomes;
   }

   @VisibleForTesting
   public void buildSurface(
      final ChunkAccess protoChunk,
      final WorldGenerationContext context,
      final RandomState randomState,
      final StructureManager structureManager,
      final BiomeManager biomeManager,
      final Blender blender,
      final @Nullable Set<Holder<Biome>> possibleBiomes
   ) {
      NoiseChunk noiseChunk = protoChunk.getOrCreateNoiseChunk(chunk -> this.createNoiseChunk(chunk, structureManager, blender, randomState));
      NoiseGeneratorSettings settings = this.settings.value();
      randomState.surfaceSystem()
         .buildSurface(randomState, biomeManager, settings.useLegacyRandomSource(), context, protoChunk, noiseChunk, settings.surfaceRule(), possibleBiomes);
   }

   @Override
   public void applyCarvers(
      final WorldGenRegion region,
      final long seed,
      final RandomState randomState,
      final BiomeManager biomeManager,
      final StructureManager structureManager,
      final ChunkAccess chunk
   ) {
      TerrainPipeline pipeline = this.activePipeline();
      if (pipeline != null && pipeline.takesOverCarvers()) {
         pipeline.applyCarvers(this, region, seed, randomState, biomeManager, structureManager, chunk);
      } else {
         if (!SharedConstants.DEBUG_DISABLE_CARVERS) {
            BiomeManager correctBiomeManager = biomeManager.withDifferentSource(
               (quartX, quartY, quartZ) -> this.biomeSource.getNoiseBiome(quartX, quartY, quartZ, randomState.sampler())
            );
            WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));
            int range = 8;
            ChunkPos pos = chunk.getPos();
            NoiseChunk noiseChunk = chunk.getOrCreateNoiseChunk(c -> this.createNoiseChunk(c, structureManager, Blender.of(region), randomState));
            Aquifer aquifer = noiseChunk.aquifer();
            CarvingContext context = new CarvingContext(
               this, region.registryAccess(), chunk.getHeightAccessorForGeneration(), noiseChunk, randomState, this.settings.value().surfaceRule()
            );
            CarvingMask mask = ((ProtoChunk)chunk).getOrCreateCarvingMask();

            for (int dx = -8; dx <= 8; dx++) {
               for (int dz = -8; dz <= 8; dz++) {
                  ChunkPos sourcePos = new ChunkPos(pos.x() + dx, pos.z() + dz);
                  // 🔧 256bit 坐标链（宽化生成）：区块查询/群系采样走 long 真值（原 saturateToInt 折叠到边界群系）
                  ChunkAccess carverCenterChunk = region.getChunk(sourcePos.x(), sourcePos.z());
                  BiomeGenerationSettings sourceBiomeGenerationSettings = carverCenterChunk.carverBiome(
                     () -> this.getBiomeGenerationSettings(
                        this.biomeSource
                           .getNoiseBiome(
                              QuartPos.fromBlock(sourcePos.getMinBlockX()),
                              0,
                              QuartPos.fromBlock(sourcePos.getMinBlockZ()),
                              randomState.sampler()
                           )
                     )
                  );
                  Iterable<Holder<ConfiguredWorldCarver<?>>> carvers = sourceBiomeGenerationSettings.getCarvers();
                  int index = 0;

                  for (Holder<ConfiguredWorldCarver<?>> carverHolder : carvers) {
                     ConfiguredWorldCarver<?> carver = carverHolder.value();
                     random.setLargeFeatureSeed(seed + index, (int)sourcePos.x(), (int)sourcePos.z());
                     if (carver.isStartChunk(random)) {
                        carver.carve(context, chunk, correctBiomeManager::getBiome, random, aquifer, sourcePos, mask);
                     }

                     index++;
                  }
               }
            }
         }
      }
   }

   @Override
   public CompletableFuture<ChunkAccess> fillFromNoise(
      final Blender blender, final RandomState randomState, final StructureManager structureManager, final ChunkAccess centerChunk
   ) {
      return this.fillFromNoise(blender, randomState, structureManager, centerChunk, true);
   }

   public CompletableFuture<ChunkAccess> fillFromNoise(
      final Blender blender, final RandomState randomState, final StructureManager structureManager, final ChunkAccess centerChunk, final boolean lockSections
   ) {
      TerrainPipeline pipeline = this.activePipeline();
      return pipeline != null
         ? pipeline.fillNoise(this, blender, randomState, structureManager, centerChunk)
         : this.fillFromNoiseVanilla(blender, randomState, structureManager, centerChunk, lockSections);
   }

   public CompletableFuture<ChunkAccess> fillFromNoiseVanilla(
      final Blender blender, final RandomState randomState, final StructureManager structureManager, final ChunkAccess centerChunk, final boolean lockSections
   ) {
      NoiseSettings noiseSettings = this.settings.value().noiseSettings().clampToHeightAccessor(centerChunk.getHeightAccessorForGeneration());
      int minY = noiseSettings.minY();
      int cellYMin = Mth.floorDiv(minY, noiseSettings.getCellHeight());
      int cellCountY = Mth.floorDiv(noiseSettings.height(), noiseSettings.getCellHeight());
      return cellCountY <= 0 ? CompletableFuture.completedFuture(centerChunk) : CompletableFuture.supplyAsync(() -> {
         int topSectionIndex = centerChunk.getSectionIndex(cellCountY * noiseSettings.getCellHeight() - 1 + minY);
         int bottomSectionIndex = centerChunk.getSectionIndex(minY);
         Set<LevelChunkSection> sections = Sets.newHashSet();
         if (lockSections) {
            for (int sectionIndex = topSectionIndex; sectionIndex >= bottomSectionIndex; sectionIndex--) {
               LevelChunkSection section = centerChunk.getSection(sectionIndex);
               section.acquire();
               sections.add(section);
            }
         }

         try {
            ChunkAccess filled = this.doFill(blender, structureManager, randomState, centerChunk, cellYMin, cellCountY);
            filled.markBandGenerated(minY >> 4, minY + noiseSettings.height() - 1 >> 4);
            return filled;
         } finally {
            if (lockSections) {
               for (LevelChunkSection section : sections) {
                  section.release();
               }
            }
         }
      }, Util.backgroundExecutor().forName("wgen_fill_noise"));
   }

   private ChunkAccess doFill(
      final Blender blender,
      final StructureManager structureManager,
      final RandomState randomState,
      final ChunkAccess centerChunk,
      final int cellMinY,
      final int cellCountY
   ) {
      NoiseChunk noiseChunk = centerChunk.getOrCreateNoiseChunk(chunk -> this.createNoiseChunk(chunk, structureManager, blender, randomState));
      Heightmap oceanFloor = centerChunk.getOrCreateHeightmapUnprimed(Heightmap.Types.OCEAN_FLOOR_WG);
      Heightmap worldSurface = centerChunk.getOrCreateHeightmapUnprimed(Heightmap.Types.WORLD_SURFACE_WG);
      ChunkPos chunkPos = centerChunk.getPos();
      long chunkStartBlockX = chunkPos.getMinBlockX();
      long chunkStartBlockZ = chunkPos.getMinBlockZ();
      Aquifer aquifer = noiseChunk.aquifer();
      noiseChunk.initializeForFirstCellX();
      BlockPos.MutableBlockPos blockPos = new BlockPos.MutableBlockPos();
      int cellWidth = noiseChunk.cellWidth();
      int cellHeight = noiseChunk.cellHeight();
      int cellCountX = 16 / cellWidth;
      int cellCountZ = 16 / cellWidth;

      for (int cellXIndex = 0; cellXIndex < cellCountX; cellXIndex++) {
         noiseChunk.advanceCellX(cellXIndex);

         for (int cellZIndex = 0; cellZIndex < cellCountZ; cellZIndex++) {
            int lastSectionIndex = centerChunk.getSectionsCount() - 1;
            LevelChunkSection section = centerChunk.getSection(lastSectionIndex);

            for (int cellYIndex = cellCountY - 1; cellYIndex >= 0; cellYIndex--) {
               noiseChunk.selectCellYZ(cellYIndex, cellZIndex);

               for (int yInCell = cellHeight - 1; yInCell >= 0; yInCell--) {
                  int posY = (cellMinY + cellYIndex) * cellHeight + yInCell;
                  int yInSection = posY & 15;
                  int sectionIndex = centerChunk.getSectionIndex(posY);
                  if (lastSectionIndex != sectionIndex) {
                     lastSectionIndex = sectionIndex;
                     section = centerChunk.getSection(sectionIndex);
                  }

                  double factorY = (double)yInCell / cellHeight;
                  noiseChunk.updateForY(posY, factorY);

                  for (int xInCell = 0; xInCell < cellWidth; xInCell++) {
                     long posX = chunkStartBlockX + cellXIndex * cellWidth + xInCell;
                     int xInSection = (int)(posX & 15);
                     double factorX = (double)xInCell / cellWidth;
                     noiseChunk.updateForX(posX, factorX);

                     for (int zInCell = 0; zInCell < cellWidth; zInCell++) {
                        long posZ = chunkStartBlockZ + cellZIndex * cellWidth + zInCell;
                        int zInSection = (int)(posZ & 15);
                        double factorZ = (double)zInCell / cellWidth;
                        noiseChunk.updateForZ(posZ, factorZ);
                        BlockState state = noiseChunk.getInterpolatedState();
                        if (state == null) {
                           state = this.settings.value().defaultBlock();
                        }

                        if (SharedConstants.DEBUG_AQUIFERS) {
                           state = this.debugPreliminarySurfaceLevel(noiseChunk, noiseChunk.blockXAsLong(), posY, noiseChunk.blockZAsLong(), state);
                        }

                        if (state != AIR && !SharedConstants.debugVoidTerrain(centerChunk.getPos())) {
                           section.setBlockState(xInSection, yInSection, zInSection, state, false);
                           oceanFloor.update(xInSection, posY, zInSection, state);
                           worldSurface.update(xInSection, posY, zInSection, state);
                           if (aquifer.shouldScheduleFluidUpdate() && !state.getFluidState().isEmpty()) {
                              blockPos.set(noiseChunk.blockXAsLong(), posY, noiseChunk.blockZAsLong());
                              centerChunk.markPosForPostProcessing(blockPos);
                           }
                        }
                     }
                  }
               }
            }
         }

         noiseChunk.swapSlices();
      }

      noiseChunk.stopInterpolation();
      return centerChunk;
   }

   private BlockState debugPreliminarySurfaceLevel(final NoiseChunk noiseChunk, final long posX, final int posY, final long posZ, BlockState state) {
      if (posZ >= 0L && posZ % 4L == 0L) {
         int preliminarySurfaceLevel = noiseChunk.preliminarySurfaceLevel(posX, posZ);
         int adjustedSurfaceLevel = preliminarySurfaceLevel + 8;
         if (posY == adjustedSurfaceLevel) {
            state = adjustedSurfaceLevel < this.getSeaLevel() ? Blocks.SLIME_BLOCK.defaultBlockState() : Blocks.HONEY_BLOCK.defaultBlockState();
         }
      }

      return state;
   }

   @Override
   public int getGenDepth() {
      return this.settings.value().noiseSettings().height();
   }

   @Override
   public int getSeaLevel() {
      return this.settings.value().seaLevel();
   }

   @Override
   public int getMinY() {
      return this.settings.value().noiseSettings().minY();
   }

   @Override
   public void spawnOriginalMobs(final WorldGenRegion worldGenRegion) {
      if (!this.settings.value().disableMobGeneration()) {
         ChunkPos center = worldGenRegion.getCenter();
         BlockPos origin = SectionPos.of(center, 0).origin();
         Holder<Biome> biome = worldGenRegion.getBiome(origin.atY(worldGenRegion.getMaxY()));
         WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));
         random.setDecorationSeed(worldGenRegion.getSeed(), origin.getXAsLong(), origin.getZAsLong());
         NaturalSpawner.spawnMobsForChunkGeneration(worldGenRegion, biome, center, random);
      }
   }
}
