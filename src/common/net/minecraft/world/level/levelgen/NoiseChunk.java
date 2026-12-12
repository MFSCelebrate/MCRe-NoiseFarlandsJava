package net.minecraft.world.level.levelgen;

import com.google.common.collect.Lists;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.MinecraftTools.Math.DynamicAccuracy.BigDecimal;
import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;
import net.minecraft.client.gui.screens.worldselection.WorldMainSettingScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.MathUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.material.MaterialRuleList;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import org.jspecify.annotations.Nullable;

public class NoiseChunk implements DensityFunction.FunctionContext, DensityFunction.ContextProvider {
   private final int cellCountXZ;
   private final NoiseSettings generationNoiseSettings;
   private final int cellCountY;
   private final int cellNoiseMinY;
   private final int firstCellX;
   private final int firstCellZ;
   private final long firstCellBlockX;
   private final long firstCellBlockZ;
   private final long firstNoiseX;
   private final long firstNoiseZ;
   /** 🔧 256bit 坐标链（相位采样，Frost_Nova 方案）：绝对原点 - 相位原点的偏移（块域/quart 域）——
    *  气候采样用「相位 quart + 偏移」还原绝对 quart（气候不折叠，群系正确）。 */
   private final long absoluteOffsetX;
   private final long absoluteOffsetZ;
   private final long absoluteQuartOffsetX;
   private final long absoluteQuartOffsetZ;
   private final List<NoiseChunk.NoiseInterpolator> interpolators;
   private final List<NoiseChunk.CacheAllInCell> cellCaches;
   private final Map<DensityFunction, DensityFunction> wrapped = new HashMap<>();
   private final Map<BlockPos, Integer> preliminarySurfaceLevelCache = new HashMap<>();
   private final Aquifer aquifer;
   private final DensityFunction preliminarySurfaceLevel;
   private final DensityFunction fullNoiseDensity;
   private final NoiseChunk.BlockStateFiller blockStateRule;
   private final Blender blender;
   private final NoiseChunk.@Nullable FlatCache blendAlpha;
   private final NoiseChunk.@Nullable FlatCache blendOffset;
   private final DensityFunctions.BeardifierOrMarker beardifier;
   private BlockPos lastBlendingDataPos;
   private Blender.BlendingOutput lastBlendingOutput = new Blender.BlendingOutput(1.0, 0.0);
   private final int noiseSizeXZ;
   private final int cellWidth;
   private final int cellHeight;
   private boolean interpolating;
   private boolean fillingCell;
   private final @Nullable BigDecimal exactFirstCellBlockX;
   private final @Nullable BigDecimal exactFirstCellBlockZ;
   // 🔧 256bit 坐标链：插值网格起点用 long（int 版在超 2^31 格时溢出 ⇒ 网格整体错位）
   private long cellStartBlockX;
   private int cellStartBlockY;
   private long cellStartBlockZ;
   private int inCellX;
   private int inCellY;
   private int inCellZ;
   private long interpolationCounter;
   private long arrayInterpolationCounter;
   private int arrayIndex;
   private final DensityFunction.ContextProvider sliceFillingContextProvider = new DensityFunction.ContextProvider() {
      @Override
      public DensityFunction.FunctionContext forIndex(final int cellYIndex) {
         NoiseChunk.this.cellStartBlockY = (cellYIndex + NoiseChunk.this.cellNoiseMinY) * NoiseChunk.this.cellHeight;
         NoiseChunk.this.interpolationCounter++;
         NoiseChunk.this.inCellY = 0;
         NoiseChunk.this.arrayIndex = cellYIndex;
         return NoiseChunk.this;
      }

      @Override
      public void fillAllDirectly(final double[] output, final DensityFunction function) {
         for (int cellYIndex = 0; cellYIndex < NoiseChunk.this.cellCountY + 1; cellYIndex++) {
            NoiseChunk.this.cellStartBlockY = (cellYIndex + NoiseChunk.this.cellNoiseMinY) * NoiseChunk.this.cellHeight;
            NoiseChunk.this.interpolationCounter++;
            NoiseChunk.this.inCellY = 0;
            NoiseChunk.this.arrayIndex = cellYIndex;
            output[cellYIndex] = function.compute(NoiseChunk.this);
         }
      }
   };

   private static boolean isEnableSkyGrid() {
      WorldMainSettingScreen.FarLandsConfigData config = WorldMainSettingScreen.FarLandsConfigData.activeConfig;
      return config != null && config.enableSkyGrid;
   }

   public static NoiseChunk forChunk(
      final ChunkAccess chunk,
      final RandomState randomState,
      final DensityFunctions.BeardifierOrMarker beardifier,
      final NoiseGeneratorSettings settings,
      final Aquifer.FluidPicker globalFluidPicker,
      final Blender blender
   ) {
      NoiseSettings noiseSettings = settings.noiseSettings().clampToHeightAccessor(chunk.getHeightAccessorForGeneration());
      ChunkPos pos = chunk.getPos();
      int cellCountXZ = 16 / noiseSettings.getCellWidth();
      IntRefactor256 blockX = pos.getBlockXExact(0);
      IntRefactor256 blockZ = pos.getBlockZExact(0);
      // 🔧 256bit 坐标链（相位采样，Frost_Nova 方案）：绝对原点 → 相位折叠（int 域内）→
      //    NoiseChunk 内部用相位坐标（Perlin 的 (int) 截断不触发），偏移（绝对 - 相位）用于气候采样绝对化。
      final long absoluteX = blockX.toLong();
      final long absoluteZ = blockZ.toLong();
      final int sampleX = auxiliarySampleOrigin(absoluteX, noiseSettings.getCellWidth());
      final int sampleZ = auxiliarySampleOrigin(absoluteZ, noiseSettings.getCellWidth());
      final long absoluteOffsetX = absoluteX - sampleX;
      final long absoluteOffsetZ = absoluteZ - sampleZ;
      return new NoiseChunk(
         cellCountXZ, randomState, sampleX, sampleZ, noiseSettings, beardifier, settings, globalFluidPicker, blender,
         // 🔧 相位采样：exact 坐标也传相位（原传真实 blockX ⇒ exactFirstCellBlockX 优先于相位
         //    ⇒ firstCellBlockX/blockX() 回到真实域 ⇒ 与 Aquifer 的相位 grid 域错位 ⇒ NPE 崩溃）
         IntRefactor256.of(sampleX), IntRefactor256.of(sampleZ),
         absoluteOffsetX, absoluteOffsetZ
      );
   }

   /** 🔧 256bit 坐标链（相位采样，Frost_Nova 方案）：辅助采样原点——
    *  小坐标（bitLength ≤ 26）直接用（原版行为）；大坐标按「2^20 × cellWidth」周期折叠到 ±period/2
    *  （周期是区块与噪声 cell 的公倍数，相位域内 Perlin 的 (int) 截断不触发）。 */
   private static int auxiliarySampleOrigin(final long absolute, final int cellWidth) {
      if (Math.abs(absolute) <= (1 << 26)) {
         return (int) absolute;
      }
      final long period = (1 << 20) * (long) cellWidth;
      final int phase = (int) Math.floorMod(absolute, period);
      return phase < period / 2 ? phase : (int) (phase - period);
   }

   public NoiseChunk(
      final int cellCountXZ,
      final RandomState randomState,
      final long chunkMinBlockX,
      final long chunkMinBlockZ,
      final NoiseSettings noiseSettings,
      final DensityFunctions.BeardifierOrMarker beardifier,
      final NoiseGeneratorSettings settings,
      final Aquifer.FluidPicker globalFluidPicker,
      final Blender blender,
      final @Nullable IntRefactor256 exactChunkMinBlockX,
      final @Nullable IntRefactor256 exactChunkMinBlockZ,
      final long absoluteOffsetX,
      final long absoluteOffsetZ
   ) {
      this.absoluteOffsetX = absoluteOffsetX;
      this.absoluteOffsetZ = absoluteOffsetZ;
      this.absoluteQuartOffsetX = absoluteOffsetX >> 2;
      this.absoluteQuartOffsetZ = absoluteOffsetZ >> 2;
      this.cellWidth = noiseSettings.getCellWidth();
      this.exactFirstCellBlockX = alignToCell(exactChunkMinBlockX, this.cellWidth);
      this.exactFirstCellBlockZ = alignToCell(exactChunkMinBlockZ, this.cellWidth);
      this.cellHeight = noiseSettings.getCellHeight();
      this.generationNoiseSettings = noiseSettings;
      this.cellCountXZ = cellCountXZ;
      this.cellCountY = Mth.floorDiv(noiseSettings.height(), this.cellHeight);
      this.cellNoiseMinY = Mth.floorDiv(noiseSettings.minY(), this.cellHeight);
      // 🔧 256bit 坐标链：区块原点用 long（原先 int 参数在超 2^31 格时被截断
      //    ⇒ 插值网格原点错位 ⇒ 与精确路径（blockXAsLong）给出两个世界）
      this.firstCellX = (int)Math.floorDiv(chunkMinBlockX, this.cellWidth);
      this.firstCellZ = (int)Math.floorDiv(chunkMinBlockZ, this.cellWidth);
      this.firstCellBlockX = this.exactFirstCellBlockX == null ? (long)this.firstCellX * this.cellWidth : this.exactFirstCellBlockX.longValue();
      this.firstCellBlockZ = this.exactFirstCellBlockZ == null ? (long)this.firstCellZ * this.cellWidth : this.exactFirstCellBlockZ.longValue();
      this.interpolators = Lists.newArrayList();
      this.cellCaches = Lists.newArrayList();
      this.firstNoiseX = QuartPos.fromBlock(exactChunkMinBlockX == null ? chunkMinBlockX : exactChunkMinBlockX.toLong());
      this.firstNoiseZ = QuartPos.fromBlock(exactChunkMinBlockZ == null ? chunkMinBlockZ : exactChunkMinBlockZ.toLong());
      this.noiseSizeXZ = QuartPos.fromBlock(cellCountXZ * this.cellWidth);
      this.blender = blender;
      this.beardifier = beardifier;
      if (!blender.isEmpty()) {
         this.blendAlpha = new NoiseChunk.FlatCache(new NoiseChunk.BlendAlpha(), false);
         this.blendOffset = new NoiseChunk.FlatCache(new NoiseChunk.BlendOffset(), false);

         for (int x = 0; x <= this.noiseSizeXZ; x++) {
            long blockX = QuartPos.toBlock(this.firstNoiseX + x);

            for (int z = 0; z <= this.noiseSizeXZ; z++) {
               long blockZ = QuartPos.toBlock(this.firstNoiseZ + z);
               Blender.BlendingOutput blendingOutput = blender.blendOffsetAndFactor(blockX, blockZ);
               this.blendAlpha.values[x + z * this.blendAlpha.sizeXZ] = blendingOutput.alpha();
               this.blendOffset.values[x + z * this.blendOffset.sizeXZ] = blendingOutput.blendingOffset();
            }
         }
      } else {
         this.blendAlpha = null;
         this.blendOffset = null;
      }

      NoiseRouter router = randomState.router();
      NoiseRouter wrappedRouter = router.mapAll(this::wrap);
      this.preliminarySurfaceLevel = wrappedRouter.preliminarySurfaceLevel();
      if (!settings.isAquifersEnabled()) {
         this.aquifer = Aquifer.createDisabled(globalFluidPicker);
      } else {
         // 🔧 256bit 坐标链：区块坐标用 long（int 版会截断）
         // 🔧 相位采样（Frost_Nova 方案）：aquiferChunk 用【相位区块】（chunkMinBlockX 已是相位）——
         //    Aquifer 的 grid 域与 NoiseChunk 内部的相位域一致（原用真实宽坐标 ⇒ grid 域错位 ⇒
         //    相位域查询算出巨大负 index ⇒ closestIndex1 保持初始 0 ⇒ cache[0] 未填充 ⇒ NPE 崩溃）。
         long chunkX = SectionPos.blockToSectionCoord(chunkMinBlockX);
         long chunkZ = SectionPos.blockToSectionCoord(chunkMinBlockZ);
         ChunkPos aquiferChunk = new ChunkPos(chunkX, chunkZ);
         this.aquifer = Aquifer.create(
            this, aquiferChunk, wrappedRouter, randomState.aquiferRandom(), noiseSettings.minY(), noiseSettings.height(), globalFluidPicker
         );
      }

      List<NoiseChunk.BlockStateFiller> builder = new ArrayList<>();
      DensityFunction fullNoiseValue = DensityFunctions.cacheAllInCell(
            DensityFunctions.add(wrappedRouter.finalDensity(), DensityFunctions.BeardifierMarker.INSTANCE)
         )
         .mapAll(this::wrap);
      this.fullNoiseDensity = fullNoiseValue;
      builder.add(context -> this.aquifer.computeSubstance(context, fullNoiseValue.compute(context)));
      if (settings.oreVeinsEnabled()) {
         builder.add(OreVeinifier.create(wrappedRouter.veinToggle(), wrappedRouter.veinRidged(), wrappedRouter.veinGap(), randomState.oreRandom()));
      }

      this.blockStateRule = new MaterialRuleList(builder.toArray(new NoiseChunk.BlockStateFiller[0]));
   }

   protected Climate.Sampler cachedClimateSampler(final NoiseRouter noises, final List<Climate.ParameterPoint> spawnTarget) {
      // 🔧 256bit 坐标链（相位采样，Frost_Nova 方案）：气候采样用「相位 quart + 绝对偏移」= 绝对 quart
      //    ——气候不折叠（群系正确）；主地形 Perlin 在相位域内连续（(int) 截断不触发）。
      return new Climate.Sampler(
         new Climate.OffsetDensityFunction(noises.temperature().mapAll(this::wrap), this.absoluteQuartOffsetX, this.absoluteQuartOffsetZ),
         new Climate.OffsetDensityFunction(noises.vegetation().mapAll(this::wrap), this.absoluteQuartOffsetX, this.absoluteQuartOffsetZ),
         new Climate.OffsetDensityFunction(noises.continents().mapAll(this::wrap), this.absoluteQuartOffsetX, this.absoluteQuartOffsetZ),
         new Climate.OffsetDensityFunction(noises.erosion().mapAll(this::wrap), this.absoluteQuartOffsetX, this.absoluteQuartOffsetZ),
         new Climate.OffsetDensityFunction(noises.depth().mapAll(this::wrap), this.absoluteQuartOffsetX, this.absoluteQuartOffsetZ),
         new Climate.OffsetDensityFunction(noises.ridges().mapAll(this::wrap), this.absoluteQuartOffsetX, this.absoluteQuartOffsetZ),
         spawnTarget
      );
   }

   protected @Nullable BlockState getInterpolatedState() {
      return this.blockStateRule.calculate(this);
   }

   protected double getInterpolatedDensity() {
      return this.fullNoiseDensity.compute(this);
   }

   @Override
   public long blockX() {
      // 🔧 256bit 坐标链：采样坐标直接用 long（不再截断）
      return this.cellStartBlockX + this.inCellX;
   }

   @Override
   public int blockY() {
      return this.cellStartBlockY + this.inCellY;
   }

   @Override
   public long blockZ() {
      // 🔧 256bit 坐标链：采样坐标直接用 long（不再截断）
      return this.cellStartBlockZ + this.inCellZ;
   }

   @Override
   public long blockXAsLong() {
      return this.blockX();
   }

   @Override
   public long blockZAsLong() {
      return this.blockZ();
   }

   @Override
   public BigDecimal blockXExact() {
      // 🔧 性能：缓存上一次结果（同一采样点重复调用时零分配）
      final long projected = this.blockX();
      if (projected != this.lastExactX) {
         this.lastExactX = projected;
         this.lastExactXValue = this.exactSample(this.exactFirstCellBlockX, this.firstCellX, projected);
      }

      return this.lastExactXValue;
   }

   @Override
   public BigDecimal blockYExact() {
      // 🔧 性能：缓存上一次结果（原先每次采样都 BigDecimal.valueOf ⇒ 一次分配）
      final int projected = this.blockY();
      if (projected != this.lastExactY) {
         this.lastExactY = projected;
         this.lastExactYValue = BigDecimal.valueOf(projected);
      }

      return this.lastExactYValue;
   }

   @Override
   public BigDecimal blockZExact() {
      // 🔧 性能：缓存上一次结果
      final long projected = this.blockZ();
      if (projected != this.lastExactZ) {
         this.lastExactZ = projected;
         this.lastExactZValue = this.exactSample(this.exactFirstCellBlockZ, this.firstCellZ, projected);
      }

      return this.lastExactZValue;
   }

   private static @Nullable BigDecimal alignToCell(final @Nullable IntRefactor256 origin, final int cellWidth) {
      if (origin == null) {
         return null;
      }

      BigDecimal coordinate;
      int remainder;
      if (origin.fitsInLong()) {
         long value = origin.toLong();
         coordinate = BigDecimal.valueOf(value);
         remainder = Math.floorMod(value, cellWidth);
      } else {
         coordinate = new BigDecimal(origin.toString());
         if ((cellWidth & cellWidth - 1) == 0) {
            remainder = origin.toInt() & cellWidth - 1;
         } else {
            remainder = Math.floorMod(coordinate.remainder(BigDecimal.valueOf(cellWidth)).intValue(), cellWidth);
         }
      }

      return remainder == 0 ? coordinate : coordinate.subtract(BigDecimal.valueOf(remainder));
   }

   /**
    * 🔧 性能：精确采样坐标的 <b>offset 预缓存</b>（cellWidth ≤ 16 ⇒ offset ∈ [0,15]）。
    *
    * <p>原先每次采样都要 {@code BigDecimal.valueOf(offset)} 分配一个临时对象 ⇒
    * 每方块 3 轴各多一次分配 ⇒ 超界后噪声链整体变慢。
    */
   private static final BigDecimal[] OFFSET_BIG_DECIMALS = new BigDecimal[17];

   static {
      for (int k = 0; k < OFFSET_BIG_DECIMALS.length; k++) {
         OFFSET_BIG_DECIMALS[k] = BigDecimal.valueOf(k);
      }
   }

   /** 🔧 性能：精确 X 采样结果缓存（同一采样点复用 BigDecimal 实例）。 */
   private long lastExactX = Long.MIN_VALUE;
   private @Nullable BigDecimal lastExactXValue;
   /** 🔧 性能：精确 Z 采样结果缓存。 */
   private long lastExactZ = Long.MIN_VALUE;
   private @Nullable BigDecimal lastExactZValue;
   /** 🔧 性能：精确 Y 采样结果缓存。 */
   private int lastExactY = Integer.MIN_VALUE;
   private @Nullable BigDecimal lastExactYValue;

   private BigDecimal exactSample(final @Nullable BigDecimal firstCellBlock, final int firstCell, final long projectedSample) {
      if (firstCellBlock == null) {
         return BigDecimal.valueOf(projectedSample);
      }

      int offset = this.offsetFromFirstCell(firstCell, (int) projectedSample);
      if (offset == 0) {
         return firstCellBlock;
      }

      return firstCellBlock.add(offset >= 0 && offset < OFFSET_BIG_DECIMALS.length ? OFFSET_BIG_DECIMALS[offset] : BigDecimal.valueOf(offset));
   }

   private int offsetFromFirstCell(final int firstCell, final int projectedSample) {
      return projectedSample - firstCell * this.cellWidth;
   }

   /** 🔧 256bit 坐标链：long 版区块内偏移（差值恒在 0..cellWidth-1）。 */
   private int offsetFromFirstCell(final int firstCell, final long projectedSample) {
      return (int)(projectedSample - (long)firstCell * this.cellWidth);
   }

   public int maxPreliminarySurfaceLevel(final long minBlockX, final long minBlockZ, final long maxBlockX, final long maxBlockZ) {
      int maxY = Integer.MIN_VALUE;

      for (long blockZ = minBlockZ; blockZ <= maxBlockZ; blockZ += 4L) {
         for (long blockX = minBlockX; blockX <= maxBlockX; blockX += 4L) {
            int surfaceLevel = this.preliminarySurfaceLevel(blockX, blockZ);
            if (surfaceLevel > maxY) {
               maxY = surfaceLevel;
            }
         }
      }

      return maxY;
   }

   public int preliminarySurfaceLevel(final long sampleX, final long sampleZ) {
      long quantizedX = QuartPos.toBlock(QuartPos.fromBlock(sampleX));
      long quantizedZ = QuartPos.toBlock(QuartPos.fromBlock(sampleZ));
      return this.preliminarySurfaceLevelCache.computeIfAbsent(BlockPos.of(quantizedX, 0, quantizedZ), this::computePreliminarySurfaceLevel);
   }

   private int computePreliminarySurfaceLevel(final BlockPos key) {
      return Mth.floor(this.preliminarySurfaceLevel.compute(DensityFunction.SinglePointContext.at(key.getXAsLong(), 0, key.getZAsLong())));
   }

   private void fillSlice(final boolean slice0, final int cellX) {
      this.cellStartBlockX = (long)cellX * this.cellWidth;
      this.inCellX = 0;

      for (int cellZIndex = 0; cellZIndex < this.cellCountXZ + 1; cellZIndex++) {
         int cellZ = this.firstCellZ + cellZIndex;
         this.cellStartBlockZ = (long)cellZ * this.cellWidth;
         this.inCellZ = 0;
         this.arrayInterpolationCounter++;

         for (NoiseChunk.NoiseInterpolator noiseInterpolator : this.interpolators) {
            double[] slice = (slice0 ? noiseInterpolator.slice0 : noiseInterpolator.slice1)[cellZIndex];
            noiseInterpolator.fillArray(slice, this.sliceFillingContextProvider);
         }
      }

      this.arrayInterpolationCounter++;
   }

   public void initializeForFirstCellX() {
      if (this.interpolating) {
         throw new IllegalStateException("Staring interpolation twice");
      }

      this.interpolating = true;
      this.interpolationCounter = 0L;
      this.fillSlice(true, this.firstCellX);
   }

   public void advanceCellX(final int cellXIndex) {
      this.fillSlice(false, this.firstCellX + cellXIndex + 1);
      this.cellStartBlockX = (long)(this.firstCellX + cellXIndex) * this.cellWidth;
   }

   public NoiseChunk forIndex(final int cellIndex) {
      int zInCell = Math.floorMod(cellIndex, this.cellWidth);
      int xyIndex = Math.floorDiv(cellIndex, this.cellWidth);
      int xInCell = Math.floorMod(xyIndex, this.cellWidth);
      int yInCell = this.cellHeight - 1 - Math.floorDiv(xyIndex, this.cellWidth);
      this.inCellX = xInCell;
      this.inCellY = yInCell;
      this.inCellZ = zInCell;
      this.arrayIndex = cellIndex;
      return this;
   }

   @Override
   public void fillAllDirectly(final double[] output, final DensityFunction function) {
      this.arrayIndex = 0;

      for (int yInCell = this.cellHeight - 1; yInCell >= 0; yInCell--) {
         this.inCellY = yInCell;

         for (int xInCell = 0; xInCell < this.cellWidth; xInCell++) {
            this.inCellX = xInCell;

            for (int zInCell = 0; zInCell < this.cellWidth; zInCell++) {
               this.inCellZ = zInCell;
               output[this.arrayIndex++] = function.compute(this);
            }
         }
      }
   }

   public void selectCellYZ(final int cellYIndex, final int cellZIndex) {
      for (NoiseChunk.NoiseInterpolator i : this.interpolators) {
         i.selectCellYZ(cellYIndex, cellZIndex);
      }

      this.fillingCell = true;
      this.cellStartBlockY = (cellYIndex + this.cellNoiseMinY) * this.cellHeight;
      this.cellStartBlockZ = (long)(this.firstCellZ + cellZIndex) * this.cellWidth;
      this.arrayInterpolationCounter++;

      for (NoiseChunk.CacheAllInCell cellCache : this.cellCaches) {
         cellCache.noiseFiller.fillArray(cellCache.values, this);
      }

      this.arrayInterpolationCounter++;
      this.fillingCell = false;
   }

   public void updateForY(final int posY, final double factorY) {
      this.inCellY = posY - this.cellStartBlockY;

      for (NoiseChunk.NoiseInterpolator i : this.interpolators) {
         i.updateForY(factorY);
      }
   }

   public void updateForX(final long posX, final double factorX) {
      // 🔧 256bit 坐标链：只取区块内偏移（差值恒在 0..cellWidth-1）
      this.inCellX = (int)(posX - this.cellStartBlockX);

      for (NoiseChunk.NoiseInterpolator i : this.interpolators) {
         i.updateForX(factorX);
      }
   }

   public void updateForZ(final long posZ, final double factorZ) {
      // 🔧 256bit 坐标链：只取区块内偏移
      this.inCellZ = (int)(posZ - this.cellStartBlockZ);
      this.interpolationCounter++;

      for (NoiseChunk.NoiseInterpolator i : this.interpolators) {
         i.updateForZ(factorZ);
      }
   }

   public void stopInterpolation() {
      if (!this.interpolating) {
         throw new IllegalStateException("Staring interpolation twice");
      }

      this.interpolating = false;
   }

   public void swapSlices() {
      this.interpolators.forEach(NoiseChunk.NoiseInterpolator::swapSlices);
   }

   public Aquifer aquifer() {
      return this.aquifer;
   }

   protected int cellWidth() {
      return this.cellWidth;
   }

   protected int cellHeight() {
      return this.cellHeight;
   }

   private Blender.BlendingOutput getOrComputeBlendingOutput(final long blockX, final long blockZ) {
      BlockPos pos2D = BlockPos.of(blockX, 0, blockZ);
      if (pos2D.equals(this.lastBlendingDataPos)) {
         return this.lastBlendingOutput;
      }

      this.lastBlendingDataPos = pos2D;
      Blender.BlendingOutput output = this.blender.blendOffsetAndFactor(blockX, blockZ);
      this.lastBlendingOutput = output;
      return output;
   }

   public NoiseSettings generationNoiseSettings() {
      return this.generationNoiseSettings;
   }

   protected DensityFunction wrap(final DensityFunction function) {
      return this.wrapped.computeIfAbsent(function, this::wrapNew);
   }

   private DensityFunction wrapNew(final DensityFunction function) {
      // 🔧 256bit 坐标链（相位采样）：BlendedNoise 节点跳过——它自己在 compute 里叠加偏移
      //    （避免 wrap 层再包一层导致双重偏移）。
      if (function instanceof BlendedNoise) {
         return function;
      }
      return switch (function) {
         case DensityFunctions.Marker(DensityFunctions.Marker.Type type, DensityFunction wrapped) -> {
            switch (type) {
               case Interpolated:
                  yield new NoiseChunk.NoiseInterpolator(wrapped);
               case FlatCache:
                  yield new NoiseChunk.FlatCache(wrapped, true);
               case Cache2D:
                  yield new NoiseChunk.Cache2D(wrapped);
               case CacheOnce:
                  yield new NoiseChunk.CacheOnce(wrapped);
               case CacheAllInCell:
                  yield new NoiseChunk.CacheAllInCell(wrapped);
               case BlendDensity:
                  yield !this.blender.isEmpty() ? new NoiseChunk.BlendDensity(wrapped) : wrapped;
               default:
                  throw new MatchException(null, null);
            }
         }
         case DensityFunctions.HolderHolder(Holder<DensityFunction> holder) -> (DensityFunction)holder.value();
         // 🔧 256bit 坐标链（相位采样）：普通节点包 Offset（相位域坐标 + 绝对偏移 = 绝对域采样，
         //    打破 Perlin 晶格周期性的网格世界复制）。插值器/缓存类节点不包（cell 内插值连续）。
         default -> function == DensityFunctions.BlendAlpha.INSTANCE && this.blendAlpha != null
            ? this.blendAlpha
            : (
               function == DensityFunctions.BlendOffset.INSTANCE && this.blendOffset != null
                  ? this.blendOffset
                  : (
                     function == DensityFunctions.BeardifierMarker.INSTANCE
                        ? this.beardifier
                        : new Climate.OffsetDensityFunction(function, this.absoluteQuartOffsetX, this.absoluteQuartOffsetZ)
                  )
            );
      };
   }

   private class BlendAlpha implements NoiseChunk.NoiseChunkDensityFunction {
      @Override
      public DensityFunction wrapped() {
         return DensityFunctions.BlendAlpha.INSTANCE;
      }

      @Override
      public DensityFunction mapChildren(final DensityFunction.Visitor visitor) {
         return visitor.apply(this.wrapped());
      }

      @Override
      public double compute(final DensityFunction.FunctionContext context) {
         return NoiseChunk.this.getOrComputeBlendingOutput(context.blockXAsLong(), context.blockZAsLong()).alpha();
      }

      @Override
      public void fillArray(final double[] output, final DensityFunction.ContextProvider contextProvider) {
         contextProvider.fillAllDirectly(output, this);
      }

      @Override
      public double minValue() {
         return 0.0;
      }

      @Override
      public double maxValue() {
         return 1.0;
      }

      @Override
      public KeyDispatchDataCodec<? extends DensityFunction> codec() {
         return DensityFunctions.BlendAlpha.CODEC;
      }
   }

   private class BlendDensity implements NoiseChunk.NoiseChunkDensityFunction, DensityFunctions.MarkerOrMarked {
      private final DensityFunction input;

      private BlendDensity(final DensityFunction input) {
         this.input = input;
      }

      @Override
      public double compute(final DensityFunction.FunctionContext context) {
         return NoiseChunk.this.blender.blendDensity(context, this.input.compute(context));
      }

      @Override
      public void fillArray(final double[] output, final DensityFunction.ContextProvider contextProvider) {
         this.input.fillArray(output, contextProvider);

         for (int i = 0; i < output.length; i++) {
            DensityFunction.FunctionContext context = contextProvider.forIndex(i);
            output[i] = NoiseChunk.this.blender.blendDensity(context, output[i]);
         }
      }

      @Override
      public double minValue() {
         return Double.NEGATIVE_INFINITY;
      }

      @Override
      public double maxValue() {
         return Double.POSITIVE_INFINITY;
      }

      @Override
      public DensityFunction wrapped() {
         return this.input;
      }

      @Override
      public DensityFunctions.Marker.Type type() {
         return DensityFunctions.Marker.Type.BlendDensity;
      }
   }

   private class BlendOffset implements NoiseChunk.NoiseChunkDensityFunction {
      @Override
      public DensityFunction wrapped() {
         return DensityFunctions.BlendOffset.INSTANCE;
      }

      @Override
      public DensityFunction mapChildren(final DensityFunction.Visitor visitor) {
         return visitor.apply(this.wrapped());
      }

      @Override
      public double compute(final DensityFunction.FunctionContext context) {
         return NoiseChunk.this.getOrComputeBlendingOutput(context.blockXAsLong(), context.blockZAsLong()).blendingOffset();
      }

      @Override
      public void fillArray(final double[] output, final DensityFunction.ContextProvider contextProvider) {
         contextProvider.fillAllDirectly(output, this);
      }

      @Override
      public double minValue() {
         return Double.NEGATIVE_INFINITY;
      }

      @Override
      public double maxValue() {
         return Double.POSITIVE_INFINITY;
      }

      @Override
      public KeyDispatchDataCodec<? extends DensityFunction> codec() {
         return DensityFunctions.BlendOffset.CODEC;
      }
   }

   @FunctionalInterface
   public interface BlockStateFiller {
      @Nullable BlockState calculate(final DensityFunction.FunctionContext context);
   }

   private static class Cache2D implements NoiseChunk.NoiseChunkDensityFunction, DensityFunctions.MarkerOrMarked {
      private final DensityFunction function;
      private boolean hasLastValue;
      private long lastX;
      private long lastZ;
      private double lastValue;

      private Cache2D(final DensityFunction function) {
         this.function = function;
      }

      @Override
      public double compute(final DensityFunction.FunctionContext context) {
         long blockX = context.blockXAsLong();
         long blockZ = context.blockZAsLong();
         if (this.hasLastValue && blockX == this.lastX && blockZ == this.lastZ) {
            return this.lastValue;
         }

         double value = this.function.compute(context);
         this.lastX = blockX;
         this.lastZ = blockZ;
         this.lastValue = value;
         this.hasLastValue = true;
         return value;
      }

      @Override
      public void fillArray(final double[] output, final DensityFunction.ContextProvider contextProvider) {
         this.function.fillArray(output, contextProvider);
      }

      @Override
      public DensityFunction wrapped() {
         return this.function;
      }

      @Override
      public DensityFunctions.Marker.Type type() {
         return DensityFunctions.Marker.Type.Cache2D;
      }
   }

   private class CacheAllInCell implements NoiseChunk.NoiseChunkDensityFunction, DensityFunctions.MarkerOrMarked {
      private final DensityFunction noiseFiller;
      private final double[] values;

      private CacheAllInCell(final DensityFunction noiseFiller) {
         this.noiseFiller = noiseFiller;
         this.values = new double[NoiseChunk.this.cellWidth * NoiseChunk.this.cellWidth * NoiseChunk.this.cellHeight];
         NoiseChunk.this.cellCaches.add(this);
      }

      @Override
      public double compute(final DensityFunction.FunctionContext context) {
         if (context != NoiseChunk.this) {
            return this.noiseFiller.compute(context);
         }

         if (!NoiseChunk.this.interpolating) {
            throw new IllegalStateException("Trying to sample interpolator outside the interpolation loop");
         }

         int x = NoiseChunk.this.inCellX;
         int y = NoiseChunk.this.inCellY;
         int z = NoiseChunk.this.inCellZ;
         return x >= 0 && y >= 0 && z >= 0 && x < NoiseChunk.this.cellWidth && y < NoiseChunk.this.cellHeight && z < NoiseChunk.this.cellWidth
            ? this.values[((NoiseChunk.this.cellHeight - 1 - y) * NoiseChunk.this.cellWidth + x) * NoiseChunk.this.cellWidth + z]
            : this.noiseFiller.compute(context);
      }

      @Override
      public void fillArray(final double[] output, final DensityFunction.ContextProvider contextProvider) {
         contextProvider.fillAllDirectly(output, this);
      }

      @Override
      public DensityFunction wrapped() {
         return this.noiseFiller;
      }

      @Override
      public DensityFunctions.Marker.Type type() {
         return DensityFunctions.Marker.Type.CacheAllInCell;
      }
   }

   private class CacheOnce implements NoiseChunk.NoiseChunkDensityFunction, DensityFunctions.MarkerOrMarked {
      private final DensityFunction function;
      private long lastCounter;
      private long lastArrayCounter;
      private double lastValue;
      private double @Nullable [] lastArray;

      private CacheOnce(final DensityFunction function) {
         this.function = function;
      }

      @Override
      public double compute(final DensityFunction.FunctionContext context) {
         if (context != NoiseChunk.this) {
            return this.function.compute(context);
         }

         if (this.lastArray != null && this.lastArrayCounter == NoiseChunk.this.arrayInterpolationCounter) {
            return this.lastArray[NoiseChunk.this.arrayIndex];
         }

         if (this.lastCounter == NoiseChunk.this.interpolationCounter) {
            return this.lastValue;
         }

         this.lastCounter = NoiseChunk.this.interpolationCounter;
         double value = this.function.compute(context);
         this.lastValue = value;
         return value;
      }

      @Override
      public void fillArray(final double[] output, final DensityFunction.ContextProvider contextProvider) {
         if (this.lastArray != null && this.lastArrayCounter == NoiseChunk.this.arrayInterpolationCounter) {
            System.arraycopy(this.lastArray, 0, output, 0, output.length);
         } else {
            this.wrapped().fillArray(output, contextProvider);
            if (this.lastArray != null && this.lastArray.length == output.length) {
               System.arraycopy(output, 0, this.lastArray, 0, output.length);
            } else {
               this.lastArray = (double[])output.clone();
            }

            this.lastArrayCounter = NoiseChunk.this.arrayInterpolationCounter;
         }
      }

      @Override
      public DensityFunction wrapped() {
         return this.function;
      }

      @Override
      public DensityFunctions.Marker.Type type() {
         return DensityFunctions.Marker.Type.CacheOnce;
      }
   }

   private class FlatCache implements NoiseChunk.NoiseChunkDensityFunction, DensityFunctions.MarkerOrMarked {
      private final DensityFunction noiseFiller;
      private final double[] values;
      private final int sizeXZ;

      private FlatCache(final DensityFunction noiseFiller, final boolean fill) {
         this.noiseFiller = noiseFiller;
         this.sizeXZ = NoiseChunk.this.noiseSizeXZ + 1;
         this.values = new double[this.sizeXZ * this.sizeXZ];
         if (fill) {
            for (int x = 0; x <= NoiseChunk.this.noiseSizeXZ; x++) {
               long blockX = QuartPos.toBlock(NoiseChunk.this.firstNoiseX + x);

               for (int z = 0; z <= NoiseChunk.this.noiseSizeXZ; z++) {
                  long blockZ = QuartPos.toBlock(NoiseChunk.this.firstNoiseZ + z);
                  this.values[x + z * this.sizeXZ] = noiseFiller.compute(DensityFunction.SinglePointContext.at(blockX, 0, blockZ));
               }
            }
         }
      }

      @Override
      public double compute(final DensityFunction.FunctionContext context) {
         long x = QuartPos.fromBlock(context.blockXAsLong()) - NoiseChunk.this.firstNoiseX;
         long z = QuartPos.fromBlock(context.blockZAsLong()) - NoiseChunk.this.firstNoiseZ;
         return x >= 0L && z >= 0L && x < this.sizeXZ && z < this.sizeXZ ? this.values[(int)x + (int)z * this.sizeXZ] : this.noiseFiller.compute(context);
      }

      @Override
      public void fillArray(final double[] output, final DensityFunction.ContextProvider contextProvider) {
         contextProvider.fillAllDirectly(output, this);
      }

      @Override
      public DensityFunction wrapped() {
         return this.noiseFiller;
      }

      @Override
      public DensityFunctions.Marker.Type type() {
         return DensityFunctions.Marker.Type.FlatCache;
      }
   }

   private interface NoiseChunkDensityFunction extends DensityFunction {
      DensityFunction wrapped();

      @Override
      default double minValue() {
         return this.wrapped().minValue();
      }

      @Override
      default double maxValue() {
         return this.wrapped().maxValue();
      }
   }

   public class NoiseInterpolator implements NoiseChunk.NoiseChunkDensityFunction, DensityFunctions.MarkerOrMarked {
      private double[][] slice0;
      private double[][] slice1;
      private final DensityFunction noiseFiller;
      private double noise000;
      private double noise001;
      private double noise100;
      private double noise101;
      private double noise010;
      private double noise011;
      private double noise110;
      private double noise111;
      private double valueXZ00;
      private double valueXZ10;
      private double valueXZ01;
      private double valueXZ11;
      private double valueZ0;
      private double valueZ1;
      private double value;

      private NoiseInterpolator(final DensityFunction noiseFiller) {
         this.noiseFiller = noiseFiller;
         this.slice0 = this.allocateSlice(NoiseChunk.this.cellCountY, NoiseChunk.this.cellCountXZ);
         this.slice1 = this.allocateSlice(NoiseChunk.this.cellCountY, NoiseChunk.this.cellCountXZ);
         NoiseChunk.this.interpolators.add(this);
      }

      private double[][] allocateSlice(final int cellCountY, final int cellCountZ) {
         int sizeZ = cellCountZ + 1;
         int sizeY = cellCountY + 1;
         double[][] result = new double[sizeZ][sizeY];

         for (int cellZIndex = 0; cellZIndex < sizeZ; cellZIndex++) {
            result[cellZIndex] = new double[sizeY];
         }

         return result;
      }

      private void selectCellYZ(final int cellYIndex, final int cellZIndex) {
         this.noise000 = this.slice0[cellZIndex][cellYIndex];
         this.noise001 = this.slice0[cellZIndex + 1][cellYIndex];
         this.noise100 = this.slice1[cellZIndex][cellYIndex];
         this.noise101 = this.slice1[cellZIndex + 1][cellYIndex];
         this.noise010 = this.slice0[cellZIndex][cellYIndex + 1];
         this.noise011 = this.slice0[cellZIndex + 1][cellYIndex + 1];
         this.noise110 = this.slice1[cellZIndex][cellYIndex + 1];
         this.noise111 = this.slice1[cellZIndex + 1][cellYIndex + 1];
      }

      private void updateForY(final double factorY) {
         this.valueXZ00 = NoiseChunk.isEnableSkyGrid() ? MathUtil.lerp(factorY, this.noise000, this.noise010) : Mth.lerp(factorY, this.noise000, this.noise010);
         this.valueXZ10 = NoiseChunk.isEnableSkyGrid() ? MathUtil.lerp(factorY, this.noise100, this.noise110) : Mth.lerp(factorY, this.noise100, this.noise110);
         this.valueXZ01 = NoiseChunk.isEnableSkyGrid() ? MathUtil.lerp(factorY, this.noise001, this.noise011) : Mth.lerp(factorY, this.noise001, this.noise011);
         this.valueXZ11 = NoiseChunk.isEnableSkyGrid() ? MathUtil.lerp(factorY, this.noise101, this.noise111) : Mth.lerp(factorY, this.noise101, this.noise111);
      }

      private void updateForX(final double factorX) {
         this.valueZ0 = NoiseChunk.isEnableSkyGrid()
            ? MathUtil.lerp(factorX, this.valueXZ00, this.valueXZ10)
            : Mth.lerp(factorX, this.valueXZ00, this.valueXZ10);
         this.valueZ1 = NoiseChunk.isEnableSkyGrid()
            ? MathUtil.lerp(factorX, this.valueXZ01, this.valueXZ11)
            : Mth.lerp(factorX, this.valueXZ01, this.valueXZ11);
      }

      private void updateForZ(final double factorZ) {
         this.value = NoiseChunk.isEnableSkyGrid() ? MathUtil.lerp(factorZ, this.valueZ0, this.valueZ1) : Mth.lerp(factorZ, this.valueZ0, this.valueZ1);
      }

      @Override
      public double compute(final DensityFunction.FunctionContext context) {
         if (context != NoiseChunk.this) {
            return this.noiseFiller.compute(context);
         } else if (!NoiseChunk.this.interpolating) {
            throw new IllegalStateException("Trying to sample interpolator outside the interpolation loop");
         } else {
            return NoiseChunk.this.fillingCell
               ? (
                  NoiseChunk.isEnableSkyGrid()
                     ? MathUtil.lerp3(
                        (double)NoiseChunk.this.inCellX / NoiseChunk.this.cellWidth,
                        (double)NoiseChunk.this.inCellY / NoiseChunk.this.cellHeight,
                        (double)NoiseChunk.this.inCellZ / NoiseChunk.this.cellWidth,
                        this.noise000,
                        this.noise100,
                        this.noise010,
                        this.noise110,
                        this.noise001,
                        this.noise101,
                        this.noise011,
                        this.noise111
                     )
                     : Mth.lerp3(
                        (double)NoiseChunk.this.inCellX / NoiseChunk.this.cellWidth,
                        (double)NoiseChunk.this.inCellY / NoiseChunk.this.cellHeight,
                        (double)NoiseChunk.this.inCellZ / NoiseChunk.this.cellWidth,
                        this.noise000,
                        this.noise100,
                        this.noise010,
                        this.noise110,
                        this.noise001,
                        this.noise101,
                        this.noise011,
                        this.noise111
                     )
               )
               : this.value;
         }
      }

      @Override
      public void fillArray(final double[] output, final DensityFunction.ContextProvider contextProvider) {
         if (NoiseChunk.this.fillingCell) {
            contextProvider.fillAllDirectly(output, this);
         } else {
            this.wrapped().fillArray(output, contextProvider);
         }
      }

      @Override
      public DensityFunction wrapped() {
         return this.noiseFiller;
      }

      private void swapSlices() {
         double[][] tmp = this.slice0;
         this.slice0 = this.slice1;
         this.slice1 = tmp;
      }

      @Override
      public DensityFunctions.Marker.Type type() {
         return DensityFunctions.Marker.Type.Interpolated;
      }
   }
}
